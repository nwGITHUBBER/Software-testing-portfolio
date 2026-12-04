# Software Testing LO2: Test Plan, Baseline Audit & Code Instrumentation

## 2.1 Construction of the Test Plan

Following an iterative, risk-driven test process, test development is structured into four incremental phases aligned with system risk:

1. **Phase 0 — Existing Baseline Suite (8 Test Classes, 29 Tests):**
    * Establishes the initial functional baseline covering core pricing (`ChargeCalculatorTest`), DTO mapping (`ManifestMapperTest`), tariff lookups (`RestTariffClientTest`, `SimulationTariffClientTest`), in-memory storage doubles (`InMemoryManifestArchiveTest`, `InMemoryShipmentRepositoryTest`), service compensation (`ShipmentRegistrationServiceTest`), and a 4-test `MockMvc` smoke suite (`ShipmentApiIntegrationTest`).
2. **Phase 1 — Unit & Reliability Expansion:**
    * Plans to add dedicated unit test classes for currently untested components (`ManifestReaderTest`, `ShipmentQueryServiceTest`, `ProblemReportAdviceTest`) and expand existing suites with Equivalence Partitioning (EP), Boundary Value Analysis (BVA) (`0.001 kg` minimum weight, `999.99 kg` precision, exact `.005` `HALF_UP` rounding), combinatorial rating combinations (`RATED` + `UNRATED` and all-`UNRATED`), and HTTP `503`/read-timeout reliability tests (`RestTariffClientFaultInjectionTest`).
3. **Phase 2 — Containerized AWS Adapter & System Concurrency Testing:**
    * Aims to add containerized integration test suites (`DynamoShipmentRepositoryIT` and `S3ManifestArchiveIT` running under Maven Failsafe against Testcontainers LocalStack) to verify real AWS SDK v2 persistence, while expanding `ShipmentApiIntegrationTest` to verify full `ProblemReport` error contracts (`QL3`), zero storage side effects on rejected payloads, `404` edge cases after soft-deletion (`F6`), and multi-threaded concurrent burst ($n=25$) and duplicate-manifest race ($n=10$) safety (`Q1`, `F4`).
4. **Phase 3 — CI Pipeline Automation & Coverage Gatekeeping:**
    * Plans to automate Maven Surefire, Failsafe, and JaCoCo execution on every push and pull request via GitHub Actions (`.github/workflows/ci.yml`) and run PIT mutation analysis to evaluate assertion strength (`Q2`).

### Scope Boundaries
* **Requirements Covered (In Scope):** Functional requirements **F1–F7**, measurable quality attributes **Q1–Q3**, and qualitative/robustness requirements **QL1–QL5**.
* **Requirements Not Covered (Out of Scope):** Live AWS IAM/VPC infrastructure provisioning, multi-region DynamoDB replication, and human-subject User Acceptance Testing (UAT).

---

## 2.2 Evaluation of the Quality of the Test Plan

Before executing the expanded test plan, I will evaluate the existing 8 test 
classes currently in the repository to establish a baseline of what is 
already verified and identify the gaps that the planned phases must address.

### Brief Audit of the 8 Existing Test Classes (29 Tests)

| Existing Test Class | Tests | Baseline Verification | Key Omissions Addressed by Plan |
| :--- | :---: | :--- | :--- |
| `ChargeCalculatorTest` | 2 | Standard tariff math (`8.25`) and `HALF_UP` rounding (`6.325` $\rightarrow$ `6.33`) (`F1`). | Lacks boundary weights (`0.001 kg`, `999.99 kg`) and unused import cleanup. |
| `ManifestMapperTest` | 5 | Mapping of `TariffResponse`, `RATED`/`UNRATED` `ParcelCharge`, `ShipmentRecord`, and `ShipmentSummary` (`F2`). | Verified at baseline; supplemented by service-level combinatorial rating tests. |
| `RestTariffClientTest` | 3 | HTTP `200` deserialization and `Optional.empty()` on `404` and `500` (`QL5`). | Missing `503`, truncated JSON, and socket read-timeout tests. |
| `SimulationTariffClientTest` | 2 | Reference catalog lookup (`TRF-1`, `TRF-4`) and unknown code handling. | Verified at baseline for simulation profile usage. |
| `ShipmentRegistrationServiceTest` | 4 | Happy-path registration, `UNRATED` handling (`F2`), duplicate rejection (`F4`), and S3 cleanup on DB error (`QL4`). | Missing all-parcels-unrated (`totalCharge = 0`) and S3 write-failure paths. |
| `InMemoryManifestArchiveTest` | 3 | `archive()`, `fetch()`, unknown key lookup, and `remove()` on in-memory archive. | Tests only the in-memory double rather than AWS S3 SDK calls. |
| `InMemoryShipmentRepositoryTest` | 6 | `put()`, `get()`, `manifestExists()`, ascending `dispatchDate` sort (`F5`), and `remove()`. | Tests only the in-memory double rather than AWS DynamoDB GSI queries. |
| `ShipmentApiIntegrationTest` | 4 | `/actuator/health` (`F7`), basic CRUD + `/manifest` lifecycle (`F6`), 4 invalid payloads (`QL3`), and duplicate `409` (`F4`). | Reuses a hardcoded `manifestNo` across tests (order-dependence risk), omits `ProblemReport` body assertions, and lacks concurrency/latency tests. |

### Strengths of the Plan
* **Layered Robustness Built on the Baseline:** Rather than discarding the existing 29 tests, Phases 1–3 systematically close every blind spot identified above—adding isolated unit tests for `ManifestReader`, `ShipmentQueryService`, and `ProblemReportAdvice`, testing wire-level timeouts (`RestTariffClientFaultInjectionTest`), verifying real AWS SDK persistence (`DynamoShipmentRepositoryIT`, `S3ManifestArchiveIT`), isolating `manifestNo` keys per test, and stress-testing concurrent bursts ($n=25$) and duplicate races ($n=10$).
* **Combined Structural and Fault-Based Verification:** Pairing JaCoCo coverage with PIT mutation testing (`Q2`) ensures tests do not merely execute lines, but actively assert arithmetic, boundary, and rollback side effects.

### Weaknesses & Residual Vulnerabilities
* **Absence of User Acceptance Testing (UAT):** All planned tests are developer-authored verification suites; no real warehouse operators or carrier partners validate end-to-end usability or operational workflows.
* **Split Between Adapter Integration Tests and In-Memory System Tests:** While `DynamoShipmentRepositoryIT` and `S3ManifestArchiveIT` test the AWS adapters directly against LocalStack, `ShipmentApiIntegrationTest` runs in-process with `MockMvc` and `@ActiveProfiles("inmemory")`, leaving full-stack HTTP-to-LocalStack end-to-end system flows unexercised.
* **Feasibility Limits on High-Scale Concurrency:** Running thousands of concurrent requests locally is infeasible within the coursework environment because `MockMvc` shares the single test JVM's CPU/memory without distributed load generators, limiting concurrency verification to small bursts ($n=25$).

### Planned Improvements Across All Phases
* **Introduce Lightweight UAT Walkthroughs:** Conduct structured usability walkthroughs with representative carrier manifest payloads and error responses (`ProblemReport`) to validate operational clarity alongside automated verification.
* **Extend Containerized AWS Adapter Tests to Full-Stack System Tests:** Building on `DynamoShipmentRepositoryIT` and `S3ManifestArchiveIT`—which already verify real AWS SDK v2 `AttributeValue` marshalling, GSI `Query` sorting (`carrier-dispatch-index`), `manifest-index` uniqueness queries, and verbatim S3 byte archiving against LocalStack—the testing process would benefit further from running the full Spring Boot HTTP layer directly against LocalStack S3/DynamoDB containers (removing `@ActiveProfiles("inmemory")` in a full-stack `*IT` suite) so end-to-end serialization, rollback compensation, and real AWS I/O latency are verified together.
* **Schedule Operational-Envelope Stress & Statistical Sampling Tests:** Run off-CI stress tests varying request rates near and beyond normal bounds alongside statistical sampling driven by a realistic carrier operational profile to evaluate sustained throughput and memory stability beyond local $n=25$ burst limits.

---

## 2.3 Instrumentation of Code and Test Scaffolding

Instrumentation and scaffolding are integrated across build configuration, application classes, and test harnesses to make internal state observable and external dependencies controllable:

* **Bytecode Coverage Instrumentation (`jacoco-maven-plugin`):** Configured in `pom.xml` to instrument compiled classes during `mvn test` and generate instruction and branch coverage reports (`target/site/jacoco/index.html`).
* **Mutation Testing Instrumentation (`pitest-maven` + `pitest-junit5-plugin`):** Configured in `pom.xml` to inject bytecode mutations (boundary shifts, arithmetic replacements, void-call removals) across `de.campusshop.dispatch.*` and report killed vs. surviving mutants (`target/pit-reports/index.html`).
* **Test-Observability Hooks in Application Code:**
    * Bean Validation annotations (`@NotBlank`, `@Email`, `@NotEmpty`, `@Positive`) on `DispatchManifest` and `ParcelDto` paired with centralized exception mapping in `ProblemReportAdvice` (`QL3`).
    * Structured SLF4J log points recording `shipmentRef` and `manifestNo` at registration, `UNRATED` fallback, S3 rollback compensation (`archive.remove`), and deletion boundaries so test runs emit verifiable execution traces.
    * `System.nanoTime()` request-timing probes inside `ShipmentApiIntegrationTest` to capture per-request latency distributions ($p_{50}$, $p_{95}$, $\max$) (`Q1`).
* **Test Scaffolding & Doubles:**
    * *Unit-level isolation:* Mockito mocks (`@Mock` / `@ExtendWith(MockitoExtension.class)`) for `ShipmentRepository`, `ManifestArchive`, and `TariffClient`; `MockRestServiceServer` and WireMock for deterministic HTTP status/timeout stubbing; and an injected `java.time.Clock` (`2026-11-20T09:15:00Z`) for reproducible timestamps.
    * *Adapter & in-process system scaffolding:* Testcontainers LocalStack (`localstack/localstack:3.8.1`) provisioning isolated S3 buckets and DynamoDB tables/GSIs for `DynamoShipmentRepositoryIT` and `S3ManifestArchiveIT`; Spring `MockMvc` with `@ActiveProfiles("inmemory")` (`InMemoryShipmentRepository`, `InMemoryManifestArchive`); and a 10-thread `ExecutorService` with `CountDownLatch` synchronization to induce true concurrent contention.

---

## 2.4 Evaluation of Instrumentation

### Strengths
* **Dual Structural & Mutation Feedback:** Combining JaCoCo with PIT exposes weak test assertions that line coverage alone misses—flagging surviving mutants in `controller` and `service` so test assertions can be tightened.
* **Deterministic Time & High-Resolution Latency Telemetry:** Injecting `java.time.Clock` eliminates flaky timestamp assertions across mapper and service tests, while `System.nanoTime()` provides nanosecond-resolution latency distributions ($p_{50}$, $p_{95}$, $\max$) for `Q1`.
* **Controlled Fault & Container Scaffolding:** WireMock timeout delays and Testcontainers LocalStack harnesses allow repeatable simulation of network timeouts (`QL5`) and AWS SDK queries without external cloud dependencies.

### Weaknesses
* **Surefire vs. Failsafe JaCoCo Execution Split:** Because JaCoCo's `report` goal is bound to the `test` phase (`maven-surefire-plugin`), execution data from the 8 Failsafe integration tests (`DynamoShipmentRepositoryIT`, `S3ManifestArchiveIT`) run during `verify` (`maven-failsafe-plugin`) is not merged into `target/site/jacoco/index.html` by default, leaving `repository` reported at `23%`.
* **PIT `*Test` Filter Excludes `*IT` Classes:** PIT's default test filter targets `*Test` unit suites rather than `*IT` integration suites, leaving `DynamoShipmentRepository` and `S3ManifestArchive` mutants unexercised during mutation runs.
* **Cold-Start Distortion in Local Timing:** Measuring `System.nanoTime()` on the very first `MockMvc` burst inside a fresh JVM captures JIT compilation and Jackson initialization overhead alongside steady-state request latency.

### Improvements
* Configure `jacoco:prepare-agent-integration` and `jacoco:merge` in `pom.xml` to unify Surefire and Failsafe coverage reports, include `*IT` classes in PIT's `targetTests` configuration, and execute a warm-up request batch before recording latency percentiles.