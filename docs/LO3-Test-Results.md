# Software Testing LO3: Testing Techniques, Adequacy Criteria & Results

## 3.1 Range of Techniques

Each testing technique was matched to specific architectural layers and requirements based on the nature of the logic under test:

### 1. Equivalence Partitioning (EP) — Specification-Based Unit & Controller Testing
* **Target Components & Suites:** `ManifestReaderTest` (10 tests), `ShipmentQueryServiceTest` (7 tests), `ProblemReportAdviceTest` (7 tests), `ChargeCalculatorTest` (2 tests), `SimulationTariffClientTest` (2 tests).
* **Scenarios Tested:** Valid manifests vs. omitted optional `originWarehouse`, malformed JSON payloads (`400 MALFORMED_MANIFEST`), unknown vs. existing `shipmentRef` lookups (`200` vs. `404`), valid catalog tariff codes (`TRF-1..4`) vs. unknown codes (`TRF-0`, `TRF-3`, `TRF-501`, `PKG-1`), and framework exception mappings (`400`, `404`, `405`, `409`, `415`, `500`).
* **Why Appropriate:** Input domains for manifest schemas, tariff codes, and HTTP exception types partition cleanly into distinct valid and invalid equivalence classes (`F2`, `F3`, `F5`, `F6`, `QL3`), allowing representative cases to verify error contracts without exhaustive input enumeration.

### 2. Boundary Value Analysis (BVA) — Precision & Validation Edge Testing
* **Target Components & Suites:** `ChargeCalculatorTest` (3 tests), `ManifestReaderTest` (5 tests).
* **Scenarios Tested:** Exact `.005` `HALF_UP` rounding midpoint (`6.325` $\rightarrow$ `6.33`), minimum positive parcel weight (`0.001 kg` $\rightarrow$ `0.01`), zero and negative weights (`0`, `-1.5`), large weight precision (`999.99 kg` $\rightarrow$ `3895.27`), and empty vs. single-element parcel lists.
* **Why Appropriate:** Off-by-one comparison faults (`<` vs. `<=`) and rounding discrepancies cluster at domain boundaries (`F1`, `Q3`, `QL3`); testing directly on and immediately adjacent to those thresholds exposes subtle arithmetic and validation bugs.

### 3. Combinatorial Testing — Multi-Factor Rating & Persistence Orchestration
* **Target Components & Suites:** `ShipmentRegistrationServiceTest` (5 tests), `ManifestMapperTest` (5 tests), `InMemoryManifestArchiveTest` (3 tests), `InMemoryShipmentRepositoryTest` (6 tests).
* **Scenarios Tested:** Combinations of parcel rating outcomes—all parcels `RATED` (`TRF-1` + `TRF-2` = `16.99`), mixed `RATED` + `UNRATED` (`TRF-1` + `TRF-3` = `8.25`, `parcelCount = 2`), and all parcels `UNRATED` (`totalCharge = 0.00`)—paired with unique vs. duplicate `manifestNo` checks (`F4`) and DynamoDB `put()` failure triggering S3 `DeleteObject` rollback (`QL4`).
* **Why Appropriate:** Registration behaviour depends on the interaction between tariff lookup results, duplicate index state, and dual-store write outcomes (`F2`, `F4`, `QL4`); testing factor combinations ensures partial failures and mixed ratings interact safely.

### 4. Wire-Level Reliability & Error-Guessing Testing — Upstream Tariff Fault Isolation
* **Target Components & Suites:** `RestTariffClientTest` (3 tests), `RestTariffClientFaultInjectionTest` (5 tests).
* **Scenarios Tested:** HTTP `200` JSON deserialization alongside simulated HTTP `404`, `500`, `503 Service Unavailable`, truncated JSON responses, and socket read timeouts (`1200 ms` server delay against a `500 ms` client timeout) over loopback sockets.
* **Why Appropriate:** External REST dependencies fail unpredictably in production (`QL5`); deterministic HTTP stubbing (`MockRestServiceServer` and WireMock) proves that `RestTariffClient` isolates network and server errors into `Optional.empty()` (`UNRATED`) rather than crashing manifest ingestion.

### 5. Containerized Cloud Adapter Integration Testing — AWS SDK & GSI Verification
* **Target Components & Suites:** `DynamoShipmentRepositoryIT` (5 Failsafe tests), `S3ManifestArchiveIT` (3 Failsafe tests).
* **Scenarios Tested:** Real AWS SDK v2 `PutItem`, `GetItem`, `DeleteItem`, GSI `Query` on `manifest-index` and `carrier-dispatch-index` (verifying ascending `dispatchDate` order), plain decimal numeric attribute serialization (`BigDecimal.toPlainString()`), S3 `PutObject`/`GetObject`/`DeleteObject`, `application/json` content-type metadata, and verbatim preservation of `carrierInternalNotes` against Testcontainers LocalStack.
* **Why Appropriate:** In-memory test doubles cannot verify AWS SDK marshalling, DynamoDB GSI key schemas, or S3 exception mapping (`NoSuchKeyException`); containerized LocalStack testing validates true adapter behaviour (`F3–F6`, `Q3`, `QL1`).

### 6. System State-Transition & Concurrent Load Testing — End-to-End REST Verification
* **Target Components & Suites:** `ShipmentApiIntegrationTest` (8 Surefire tests).
* **Scenarios Tested:** `/actuator/health` liveness (`F7`), full REST state transitions (`POST` `201` $\rightarrow$ `GET` `200` $\rightarrow$ `GET /manifest` `200` preserving `carrierInternalNotes` $\rightarrow$ `GET /carriers/{id}/shipments` ascending sort $\rightarrow$ `DELETE` `202` $\rightarrow$ `GET` `404` with S3 retention), invalid payloads leaving zero stored records, a $n=25$ concurrent `POST` burst across 10 worker threads measuring $p_{50}$/$p_{95}$ latency (`Q1`), and a $n=10$ simultaneous duplicate `manifestNo` race test (`F4`).
* **Why Appropriate:** End-to-end `MockMvc` execution validates Spring Boot routing, Bean Validation, Jackson serialization, and multi-threaded synchronization across the entire application stack (`F3–F7`, `Q1`, `QL3`).

---

## 3.2 Evaluation Criteria for the Adequacy of the Testing

Adequacy criteria define concrete **test obligations** paired with quantifiable **pass/fail benchmarks** across functional, structural, fault-based, and operational dimensions:

| Criterion & Related LO1 Requirements | What It Measures (Test Obligations) | Quantifiable Benchmark | Motivation & Confidence Built |
| :--- | :--- | :--- | :--- |
| **1. Functional Specification Adequacy** (**F1–F7**, **Q3**, **QL1–QL5**) | Black-box obligation mapping every functional, precision, and robustness requirement in LO1 to automated positive and negative test cases. | **100% requirement coverage** (`15/15` LO1 requirements verified; **100% test pass rate**, `79/79` passing). | Structural coverage alone cannot detect omitted specification features (such as S3 byte preservation or `UNRATED` fallback); traceability guarantees every specified behaviour is exercised. |
| **2. Structural Coverage Adequacy** (**Q2**) | White-box JaCoCo bytecode obligation measuring executed instructions and conditional decision outcomes (`true`/`false` branches). | **$\ge 85\%$ instruction & branch coverage** across core business logic (`service`, `controller`, `client`, `mapper`, `model`, `dto`, `exception`), and **$\ge 75\%$ overall** Surefire coverage. | Branch coverage is stronger than statement coverage and exposes untested defensive guards, validation rejections, and exception-mapping paths. |
| **3. Fault-Based Mutation Adequacy** (**Q2**) | PIT bytecode mutation obligation seeding arithmetic, boundary, conditional, and void-call faults to evaluate assertion effectiveness. | **$\ge 80\%$ overall mutation score** ($\text{Killed} / \text{Total}$) and **$\ge 95\%$ Test Strength** ($\text{Killed} / \text{Covered}$ mutants). | High line/branch coverage is optimistic if assertions are weak; killing mutants proves tests detect altered pricing formulas, `HALF_UP` rounding bugs, or removed S3 rollback calls. |
| **4. Operational Latency & Concurrency Adequacy** (**Q1**, **F4**) | System-level statistical obligation measuring response-time percentiles and race safety under multi-threaded API contention. | **$p_{50} \le 50\text{ ms}$**, **$p_{95} \le 500\text{ ms}$**, and **0% HTTP `500` errors** under $n=25$ concurrent requests and $n=10$ duplicate-manifest races. | Single-threaded functional tests cannot expose thread-pool queueing delays or race-induced server crashes under concurrent load. |

---

## 3.3 Results of Testing

### JaCoCo Coverage (`target/site/jacoco/index.html`)

| Package | Before Inst. | After Inst. | Before Branch | After Branch | Missed Lines (Before $\rightarrow$ After) |
| :--- | :---: | :---: | :---: | :---: | :---: |
| `de.campusshop.dispatch.service` | 98% | **100%** | 100% | **100%** | 1/72 $\rightarrow$ **0/72** |
| `de.campusshop.dispatch.controller` | 63% | **100%** | n/a | n/a | 7/30 $\rightarrow$ **0/30** |
| `de.campusshop.dispatch.client` | 100% | **100%** | 100% | **100%** | 0/30 $\rightarrow$ **0/30** |
| `de.campusshop.dispatch.mapper` | 100% | **100%** | 100% | **100%** | 0/18 $\rightarrow$ **0/18** |
| `de.campusshop.dispatch.model` | 100% | **100%** | 100% | **100%** | 0/9 $\rightarrow$ **0/9** |
| `de.campusshop.dispatch.dto` | 100% | **100%** | n/a | n/a | 0/8 $\rightarrow$ **0/8** |
| `de.campusshop.dispatch.exception` | 100% | **100%** | n/a | n/a | 0/8 $\rightarrow$ **0/8** |
| `de.campusshop.dispatch.repository`* | 23% | 23% | 0% | 0% | 75/95 $\rightarrow$ 75/95 |
| `de.campusshop.dispatch.config` | 39% | 39% | n/a | n/a | 21/28 $\rightarrow$ 21/28 |
| `de.campusshop.dispatch` | 37% | 37% | n/a | n/a | 2/3 $\rightarrow$ 2/3 |
| **Total** | **71%** | **75%** | **75%** | **75%** | 105/301 $\rightarrow$ **98/301** |

### PIT Mutation Coverage (`target/pit-reports/index.html`)

| Package | Before Line | After Line | Before Mutation | After Mutation | Before Strength | After Strength |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| `de.campusshop.dispatch.client` | 100% | **100%** | 100% (11/11) | **100%** (11/11) | 100% | **100%** |
| `de.campusshop.dispatch.controller` | 77% | **100%** | 69% (9/13) | **100%** (13/13) | 100% | **100%** |
| `de.campusshop.dispatch.mapper` | 100% | **100%** | 100% (6/6) | **100%** (6/6) | 100% | **100%** |
| `de.campusshop.dispatch.service` | 100% | **100%** | 89% (17/19) | **95%** (18/19) | 94% | **95%** |
| `de.campusshop.dispatch.repository`* | 21% | 21% | 52% (11/21) | 52% (11/21) | 100% | **100%** |
| **Total** | **66%** | **69%** | **77%** (54/70) | **84%** (59/70) | **98%** | **98%** (59/60) |

*\*`DynamoShipmentRepository` and `S3ManifestArchive` are exercised by the 8 Failsafe `*IT.java` tests (`DynamoShipmentRepositoryIT`, `S3ManifestArchiveIT`), which run after Surefire's `jacoco:report` phase and outside PIT's `*Test` filter; `InMemory*` doubles achieve 100% Test Strength.*

Raw HTML report screenshots captured before and after test expansion are stored in the `/images` folder (`/images/jacoco-before.png`, `/images/jacoco-after.png`, `/images/pit-before.png`, and `/images/pit-after.png`):

---

## 3.4 Evaluation of the Results

### Strengths
* **Full Verification of Core Business & API Requirements:** Achieving **100% JaCoCo instruction and branch coverage** across all seven core packages (`service`, `controller`, `client`, `mapper`, `model`, `dto`, `exception`) and **84% overall PIT mutation coverage** (**98% Test Strength**) proves that pricing formulas (`F1`, `Q3`), `UNRATED` degradation (`F2`), `ProblemReport` error contracts (`QL3`), and S3 rollback compensation (`QL4`) behave accurately and are guarded by strong assertions.
* **Protocol, Adapter & Concurrency Assurance:** Passing all 8 WireMock/stubbed HTTP tests (`RestTariffClientFaultInjectionTest`, `RestTariffClientTest`), all 8 LocalStack AWS adapter tests (`DynamoShipmentRepositoryIT`, `S3ManifestArchiveIT`), and all 8 `ShipmentApiIntegrationTest` flows confirms that upstream timeouts (`QL5`), AWS persistence (`F3–F6`), duplicate manifest races ($n=10$, `F4`), and concurrent bursts ($n=25$, `Q1`: $p_{50}=5\text{ ms}$, $p_{95}=321\text{ ms}$) execute without unhandled server exceptions.

### Weaknesses
* **Mocked & In-Memory Divergence from Real Cloud Environments:** Because `ShipmentApiIntegrationTest` executes against `@ActiveProfiles("inmemory")` and `MockMvc` while external tariff failures are simulated via local WireMock/`MockRestServiceServer` stubs, real-world production conditions could affect the system differently—specifically AWS IAM permission errors, DynamoDB provisioned throughput throttling (`ProvisionedThroughputExceededException`), S3 network latency, and sustained multi-second network jitter across availability zones.
* **Unmerged Failsafe Adapter Coverage:** Reported JaCoCo coverage in `repository` (`23%` instruction, `0%` branch) and `config` (`39%` instruction) remained flat because the 8 Failsafe `*IT.java` runs were not merged into Surefire's JaCoCo report.

### Conclusion
The testing results confirm that the CampusShop DataHub satisfies all 
functional, precision, fault-isolation, and concurrency adequacy criteria defined in Section 3.2. Combining white-box coverage and mutation analysis with black-box lifecycle, containerized adapter, and concurrency tests provides high confidence in the application's core logic, while clearly delineating the boundary where full-stack cloud environment testing is still required.