# LO1: Requirements Analysis & Testing Strategy

## System Under Test
The **CampusShop Dispatch Service** (`de.campusshop.dispatch`, `ilp-cw2`) is a Java/Spring Boot REST microservice that ingests carrier dispatch manifests (`POST /dispatch/manifests`), archives the raw JSON payload verbatim in Amazon S3 (LocalStack) as immutable audit evidence, rates each parcel via an external Tariff REST service, and indexes shipment metadata in Amazon DynamoDB with two Global Secondary Indexes (`manifest-index` and `carrier-dispatch-index`) for duplicate detection and chronological per-carrier queries.

---

## 1.1 & 1.2 Requirements Catalogue Across Architectural Levels

| ID | Category | Architectural Level | Requirement Specification                                                                                                                                                                                                          | Primary Verification Approach |
| :--- | :--- | :--- |:-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------| :--- |
| **F1** | Functional | Unit (`ChargeCalculator`) | Compute each parcel's charge as $(\text{baseFee} + \text{pricePerKg} \times \text{weightKg}) \times (1 + \text{fuelSurchargeRate})$ using `BigDecimal` rounded `HALF_UP` to 2 decimal places.                                      | Boundary Value Analysis (BVA) & exact midpoint rounding tests (`ChargeCalculatorTest`). |
| **F2** | Functional | Unit (`ManifestMapper`, `ShipmentRegistrationService`) | Mark parcels with unknown tariff codes or upstream tariff failures as `UNRATED` (`charge = null`), excluding them from `totalCharge` while including all parcels in `parcelCount`.                                                 | Equivalence Partitioning (EP) & Combinatorial pairing of `RATED`/`UNRATED` parcels. |
| **F3** | Functional | Integration (`ManifestReader`, `S3ManifestArchive`) | Archive the incoming manifest request body **byte-for-byte** in S3 under `manifests/{carrierId}/{shipmentRef}.json`, preserving unknown partner fields (e.g., `carrierInternalNotes`).                                             | Raw byte equality assertions on `GET /shipments/{ref}/manifest` and S3 `GetObject`. |
| **F4** | Functional | Integration (`DynamoShipmentRepository`) | Enforce single registration per `manifestNo` via a `Query` on `manifest-index` (HTTP `409 Conflict` on duplicate) without creating orphaned S3 objects or DynamoDB items.                                                          | State-transition & duplicate-submission integration tests (`ShipmentApiIntegrationTest`, `*IT`). |
| **F5** | Functional | Integration (`ShipmentQueryService`, `DynamoShipmentRepository`) | Return a carrier's shipments (`GET /carriers/{carrierId}/shipments`) sorted by `dispatchDate` ascending (oldest first) using GSI `Query` (never table `Scan`).                                                                     | Ordering & pagination integration tests against `carrier-dispatch-index`. |
| **F6** | Functional | Integration / System (`ShipmentQueryService`, `ShipmentController`) | Support shipment lookup (`GET /shipments/{ref}`) and soft-deletion (`DELETE /shipments/{ref}` -> `202 Accepted`), removing the DynamoDB index entry while retaining the S3 audit object and returning `404` on subsequent lookups. | End-to-end lifecycle & state-transition tests (`REGISTERED` -> `DELETED`). |
| **F7** | Functional | System (`Actuator` & Container Runtime) | Expose `GET /actuator/health` returning `200 OK` (`UP`) and bind dynamically to `SERVER_PORT` using environment-injected AWS/Tariff endpoints.                                                                                     | Containerized dry-run smoke test & MockMvc health endpoint check. |
| **NF1** | Measurable Quality | System (End-to-End API) | Maintain low response latency across normal read/write dispatch operations ($p_{50} \le 50\text{ ms}$, $p_{95} \le 500\text{ ms}$ under local containerized execution).                                                            | Repeated request timing instrumentation and percentile distribution analysis ($p_{50}$, $p_{95}$, $\max$). |
| **NF2** | Measurable Quality | Component / Suite Adequacy | Achieve $\ge 85\%$ JaCoCo instruction/branch coverage and $\ge 80\%$ PIT mutation score across core business logic (`service`, `mapper`, `client`, `controller`).                                                                  | Automated JaCoCo bytecode instrumentation and PIT mutation testing (`pom.xml`). |
| **NF3** | Qualitative / Architectural | Integration (`DynamoShipmentRepository`) | Enforce strict storage separation and query efficiency: raw JSON only in S3, queryable metadata only in DynamoDB (`BigDecimal.toPlainString()`), zero DynamoDB `Scan` calls.                                                       | Static code inspection (LO5) + LocalStack GSI schema verification. |
| **R1** | Robustness | Unit / Integration (`ManifestReader`, `ProblemReportAdvice`) | Reject malformed JSON (`400 MALFORMED_MANIFEST`) and constraint violations (blank `carrierId`, invalid email, empty `parcels`, `weightKg <= 0`) before touching S3 or DynamoDB.                                                    | Negative EP & BVA test cases verifying HTTP `400` `ProblemReport` payloads and zero storage side effects. |
| **R2** | Robustness | Unit / Integration (`ShipmentRegistrationService`) | Guarantee transactional compensation: if DynamoDB `PutItem` fails after S3 `PutObject` succeeds, delete the newly written S3 object and return HTTP `500` (`ProblemReport`).                                                       | Fault-injection tests using Mockito `doThrow` and LocalStack failure simulation. |
| **R3** | Robustness | Unit / Integration (`RestTariffClient`) | Degrade gracefully when the external Tariff service returns HTTP `404`, `500`, or times out by returning `Optional.empty()` (`UNRATED` fallback) rather than failing registration.                                                 | HTTP stubbing with `MockRestServiceServer` (`404`, `500`, `503`, timeouts). |

---

## 1.3 Baseline Coverage Mapping & Strategy Selection

Evaluating the **8 existing test files** (29 tests) against the requirements 
above showed how early testing was distributed before systematic portfolio expansion:

* **Partially Covered at Baseline:**
    * **F1:** Covered by 2 tests in `ChargeCalculatorTest` (standard calculation + one `HALF_UP` rounding case), missing boundary weights (`0.00`, `0.01`) and zero surcharge rates.
    * **F2 & R3:** Covered by `ShipmentRegistrationServiceTest` (1 `UNRATED` test), `ManifestMapperTest` (1 unrated mapping test), `SimulationTariffClientTest` (2 catalog tests), and `RestTariffClientTest` (3 tests for `200`, `404`, `500`), missing timeouts and `201` API responses containing unrated parcels.
    * **F3, F4, F6, F7, R1:** Exercised at a high level by 4 tests in `ShipmentApiIntegrationTest` using `@ActiveProfiles("inmemory")`, leaving real AWS SDK serialization/query logic (`DynamoShipmentRepository`, `S3ManifestArchive`) and `ProblemReport` JSON fields unverified.
    * **R2:** Covered by 1 Mockito fault-injection test in `ShipmentRegistrationServiceTest` (`failedIndexWriteRemovesTheArchivedManifest`).
* **Uncovered at Baseline (0% Direct Unit Coverage):**
    * **F5 (`ShipmentQueryService`):** No dedicated unit test class existed for service-level query/delete orchestration.
    * **R1 (`ManifestReader` & `ProblemReportAdvice`):** No unit tests existed for raw-byte parsing errors (`MALFORMED_MANIFEST`) or RFC-style `ProblemReport` field mapping (`errorCode`, `detail`, `occurredAt`, `path`).

---

## 1.4 Appropriateness and Limitations of the Chosen Testing Approach

* **Layered Test Pyramid Alignment:** Isolating financial arithmetic (**F1**), mapping (**F2**), and compensation logic (**R2**) in fast JUnit 5 + Mockito unit tests keeps feedback sub-second, while reserving Testcontainers LocalStack (`*IT.java`) for AWS-specific contracts (**F3–F6**, **NF3**) where in-memory maps cannot catch DynamoDB GSI key mismatches or `BigDecimal` formatting bugs.
* **Key Limitations:**
    * **Simulated vs. Real Upstream Concurrency:** `MockRestServiceServer` and Mockito verify deterministic HTTP error codes (**R3**), but cannot fully replicate production network jitter, connection pool exhaustion, or simultaneous race conditions between two identical `manifestNo` POST requests arriving within the same millisecond (**F4**).
    * **Local Latency Environment (**NF1**):** Measuring response times against local Docker/LocalStack containers captures application serialization and SDK overhead, but underestimates real AWS network round-trip latency across availability zones.