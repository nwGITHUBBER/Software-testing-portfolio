# LO2: Test Plan, Baseline Audit & Code Instrumentation

## 2.1 Iterative Test Plan (Aligned with Project Lifecycle)

Following an iterative, risk-driven test process, test development progressed across four structured phases:

1. **Phase 0 — Existing Baseline Suite (8 Test Classes, 29 Tests):**
    * Implemented core unit tests for pricing, mapping, tariff clients, in-memory repositories, and service compensation, plus an in-memory Spring Boot API smoke suite (`ShipmentApiIntegrationTest`).
2. **Phase 1 — Unit & Fault-Path Expansion (71 Unit Tests Total):**
    * Added dedicated unit test classes for previously untested components (`ManifestReaderTest`, `ShipmentQueryServiceTest`, `ProblemReportAdviceTest`) and expanded existing classes with Equivalence Partitioning (EP), Boundary Value Analysis (BVA), combinatorial rating cases, and HTTP timeout/503 fault injection.
3. **Phase 2 — AWS Persistence & GSI Integration Testing (8 `*IT.java` Tests):**
    * Replaced reliance on in-memory fakes for persistence verification by running `DynamoShipmentRepositoryIT`, `S3ManifestArchiveIT`, and end-to-end API integration tests against real DynamoDB and S3 containers via Testcontainers LocalStack.
4. **Phase 3 — System Dry-Run, Latency Profiling & CI Automation:**
    * Executed the containerized marker dry-run (`./dry_run.sh`) with latency percentile logging (**NF1**) and automated regression execution on every push via GitHub Actions (`.github/workflows/ci.yml`).

---

## 2.2 Evaluation of Existing Baseline Tests & Plan Quality

### Audit of the 8 Existing Test Classes (29 Tests)

| Baseline Test Class | Tests | What It Verified Well | Identified Omissions & Vulnerabilities |
| :--- | :---: | :--- | :--- |
| `ChargeCalculatorTest` | 2 | Standard tariff calculation (`8.25`) and `HALF_UP` rounding (`6.325` -> `6.33`) (**F1**). | No boundary tests for `weightKg = 0` or `0.01`, `fuelSurchargeRate = 0`, large values, or rounding down (`6.324` -> `6.32`); contains an unused `ManifestMapper` import. |
| `ManifestMapperTest` | 5 | Mapping of `TariffResponse`, `RATED` vs. `UNRATED` `ParcelCharge`, `ShipmentRecord`, and `ShipmentSummary` (**F2**). | Does not test mixed lists (`RATED` + `UNRATED` parcels together) or empty parcel lists. |
| `RestTariffClientTest` | 3 | `MockRestServiceServer` verification of HTTP `200` deserialization and `Optional.empty()` on `404` and `500` (**R3**). | Missing socket/read timeout handling, `503`/`429` responses, and malformed JSON responses; method `returnsEmptyOn505ServerError` actually stubs HTTP `500`. |
| `SimulationTariffClientTest` | 2 | Reference catalog lookup for `TRF-1` and `TRF-4`, and empty return for unknown codes (`TRF-0`, `TRF-501`, `PKG-1`). | Does not verify `TRF-2` (Express) or `TRF-3` (Freight), nor null/blank/lowercase codes. |
| `ShipmentRegistrationServiceTest` | 4 | Full registration happy path, `UNRATED` parcel handling (**F2**), duplicate `manifestNo` rejection before S3/DynamoDB writes (**F4**), and S3 cleanup when `shipments.put()` throws (**R2**). | Does not test failure when `archive.archive()` itself throws (verifying `shipments.put()` is skipped), all-parcels-unrated (`totalCharge = 0.00`), or field-level assertions on the saved `ShipmentItem`. |
| `InMemoryManifestArchiveTest` | 3 | `archive()`, `fetch()`, unknown key lookup, and `remove()` on `InMemoryManifestArchive`. | Tests only the in-memory test double; provides 0% confidence in AWS SDK S3 calls (`S3ManifestArchive`). |
| `InMemoryShipmentRepositoryTest` | 6 | `put()`, `get()`, `manifestExists()`, `listByCarrier()` ascending `dispatchDate` sort (**F5**), and `remove()` on `InMemoryShipmentRepository`. | Tests only the in-memory map fake; does not test `DynamoShipmentRepository` GSI queries or `BigDecimal.toPlainString()` serialization. |
| `ShipmentApiIntegrationTest` | 4 | `GET /actuator/health` (**F7**), full POST -> GET -> GET `/manifest` -> GET `/carriers/{id}/shipments` -> DELETE -> 404 lifecycle (**F6**), 4 invalid manifest cases (**R1**), and duplicate `409` (**F4**). | Runs with `@ActiveProfiles("inmemory")`, bypassing real S3/DynamoDB; does not assert `ProblemReport` error response fields, `201` responses with unrated parcels, or `404` on unknown `GET`/`DELETE`. |

### Residual Plan Vulnerabilities
* **In-Memory Profile Blind Spot:** Relying solely on `@ActiveProfiles("inmemory")` in `ShipmentApiIntegrationTest` masks AWS SDK marshalling bugs (such as DynamoDB number formatting or missing GSI projections), requiring dedicated LocalStack `*IT.java` tests.
* **Single-Node Concurrency Limit:** The plan validates sequential duplicate rejection (**F4**), but cannot verify optimistic locking under high-concurrency distributed writes without load-testing infrastructure.

---

## 2.3 Code Instrumentation and Test Scaffolding

* **Bytecode Coverage Instrumentation (`jacoco-maven-plugin`):** Configured in `pom.xml` to instrument compiled classes during `mvn test` and generate line, instruction, and branch coverage reports (`target/site/jacoco/`).
* **Mutation Testing Instrumentation (`pitest-maven` + `pitest-junit5-plugin`):** Configured to inject bytecode mutations (conditionals boundary, math, return values, void method calls) across `de.campusshop.dispatch.*` and measure killed vs. surviving mutants (`target/pit-reports/`).
* **Test Scaffolding & Doubles:**
    * *Unit-level isolation:* Mockito mocks (`@Mock` / `@ExtendWith(MockitoExtension.class)`) for `ShipmentRepository`, `ManifestArchive`, and `TariffClient`; `MockRestServiceServer` for `RestTariffClient`; fixed `java.time.Clock` (`2026-11-20T09:15:00Z`) for deterministic timestamps.
    * *In-process & containerized integration:* Spring `MockMvc` with `@ActiveProfiles("inmemory")` for fast controller/validation testing, paired with Testcontainers LocalStack (`S3Client`, `DynamoDbClient`) for real AWS API verification.
* **Structured Diagnostic Logging:** SLF4J event logs recording `shipmentRef` / `manifestNo` across registration, unrated parcel fallbacks, S3 rollback compensation, and deletions without exposing credentials.

---

## 2.4 Evaluation of the Instrumentation

* **Strengths:** Combining JaCoCo with PIT exposed assertion weaknesses that line coverage alone missed—for example, lines executed in `controller` and `service` without verifying state transitions or return values were flagged as surviving mutants by PIT and subsequently strengthened.
* **Identified Instrumentation Limitation (Surefire vs. Failsafe Split):** JaCoCo runs bound to `maven-surefire-plugin` (`mvn test`), which executes `*Test.java` unit/in-memory suites. Because AWS LocalStack integration tests (`*IT.java`) run later under `maven-failsafe-plugin` (`mvn verify`), `DynamoShipmentRepository` and `S3ManifestArchive` show only **23%** instruction coverage in the `mvn test` JaCoCo report despite passing 8 integration tests. Merging Surefire and Failsafe `.exec` files via `jacoco:merge` would unify total coverage reporting.