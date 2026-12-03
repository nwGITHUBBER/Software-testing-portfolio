# LO3: Testing Techniques, Adequacy Criteria, and Results

## 3.1 Applied Testing Techniques

The final suite comprises **14 JUnit 5 test classes** and **79 automated tests** (**71 Surefire unit/API tests** + **8 Failsafe LocalStack integration tests**):

| Technique | Concrete Test Cases | Test Suites (Count) |
| :--- | :--- | :--- |
| **Equivalence Partitioning (EP)** | Valid manifests, omitted optional `originWarehouse`, missing/blank fields, invalid emails, valid/unknown tariff codes, and HTTP error mappings (`400`, `404`, `405`, `409`, `415`, `500`). | `ChargeCalculatorTest` (2), `ManifestReaderTest` (10), `ShipmentQueryServiceTest` (7), `ProblemReportAdviceTest` (7) |
| **Boundary Value Analysis (BVA)** | Exact `.005` `HALF_UP` midpoint (`6.325` $\rightarrow$ `6.33`), minimum positive weight (`0.001 kg` $\rightarrow$ `0.01`), zero/negative weights (`0`, `-1.5`), and large weight precision (`999.99 kg` $\rightarrow$ `3895.27`). | `ChargeCalculatorTest` (3), `ManifestReaderTest` (5) |
| **Combinatorial Testing** | All parcels `RATED`, mixed `RATED` + `UNRATED` (summing rated charges only), all `UNRATED` (`totalCharge = 0`), duplicate `manifestNo`, and DynamoDB failure triggering S3 `DeleteObject` rollback. | `ShipmentRegistrationServiceTest` (5), `ManifestMapperTest` (5), `InMemory*Test` (9) |
| **HTTP Fault Injection** | HTTP `200`, `404`, `500`, `503`, socket read timeout (`1200 ms` delay vs. `500 ms` timeout), and truncated JSON over real sockets. | `RestTariffClientTest` (3), `RestTariffClientFaultInjectionTest` (5), `SimulationTariffClientTest` (2) |
| **Cloud Adapter Integration** | LocalStack S3 byte-for-byte preservation (`carrierInternalNotes`), `Content-Type: application/json`, `NoSuchKey`, deletion, and DynamoDB `PutItem`/`GetItem`/`DeleteItem` + GSI `Query` sorting (`manifest-index`, `carrier-dispatch-index`). | `DynamoShipmentRepositoryIT` (5), `S3ManifestArchiveIT` (3) |
| **System & Concurrency Testing** | Full REST lifecycle (`POST` $\rightarrow$ `GET` $\rightarrow$ `GET /manifest` $\rightarrow$ `DELETE` $\rightarrow$ `404` with S3 retention), invalid payloads leaving zero stored records, $n=25$ concurrent load, and $n=10$ duplicate race. | `ShipmentApiIntegrationTest` (8) |

---

## 3.2 Adequacy Criteria

1. **Requirement Traceability:** Every requirement (**REQ-F1–F4, REQ-Q1–Q2, REQ-R1–R3, REQ-L1**) verified by automated positive and negative assertions.
2. **JaCoCo Instruction & Branch Coverage:** Structural coverage across all business logic, validation, and exception-mapping packages.
3. **PIT Mutation Coverage & Test Strength:** Fault-based oracle adequacy (`Killed / Total` and `Killed / Covered` mutants).
4. **Concurrency Latency & Race Safety:** Empirical latency percentiles ($p_{50}$, $p_{95}$, $\max$) and zero `500` errors under contention.

---

## 3.3 Before vs. After Quantitative Results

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

*\*`DynamoShipmentRepositoryIT` and `S3ManifestArchiveIT` execute in Failsafe (`verify`), after JaCoCo's `test`-phase report and outside PIT's `*Test` filter.*

### Report Screenshots
![JaCoCo Coverage Before](images/jacoco-before.png)
![JaCoCo Coverage After](images/jacoco-after.png)
![PIT Mutation Report Before](images/pit-before.png)
![PIT Mutation Report After](images/pit-after.png)

---

## 3.4 Evaluation of Results

* **Controller & Service Gains:** Adding `ProblemReportAdviceTest`, `ManifestReaderTest`, and `ShipmentQueryServiceTest` raised `controller` instruction coverage from **63% to 100%** and mutation score from **69% to 100%**, while lifting `service` mutation coverage from **89% to 95%** (18/19 mutants killed).
* **Protocol Confidence:** Passing all 8 LocalStack integration tests and 5 WireMock fault-injection tests confirms AWS SDK serialization, GSI ordering, raw byte retention, and HTTP timeout isolation work against real wire protocols.