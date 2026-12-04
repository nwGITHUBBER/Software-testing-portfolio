# Software Testing LO1: Requirements Analysis & Testing Strategy

## 1.1 Range of Requirements

### Functional Requirements

**Manifest Ingestion & Parcel Pricing (`F1`, `F2`)**
* **F1 (Parcel Charge Calculation):** The service must compute each parcel's charge using exact decimal arithmetic (`BigDecimal`, `RoundingMode.HALF_UP` to 2 decimal places) according to:
  $$\text{charge} = (\text{baseFee} + \text{pricePerKg} \times \text{weightKg}) \times (1 + \text{fuelSurchargeRate})$$
* **F2 (Unrated Parcel Degradation & Aggregation):** When a parcel's `tariffCode` is unknown or cannot be rated, the service must mark that parcel as `UNRATED` (`charge = null`), exclude it from `totalCharge`, include all submitted parcels in `parcelCount`, and still return `201 Created`.

**Audit Archiving & Query Indexing (`F3`, `F4`, `F5`)**
* **F3 (Byte-for-Byte Manifest Archiving):** The service must archive the raw inbound JSON request body **byte-for-byte** in S3 under `manifests/{carrierId}/{shipmentRef}.json`, preserving unknown partner fields (such as `carrierInternalNotes`) without re-serializing DTOs.
* **F4 (Duplicate Manifest Prevention):** Each `manifestNo` may be registered at most once. Subsequent submissions with an already registered `manifestNo` must be rejected with HTTP `409 Conflict` (`DUPLICATE_MANIFEST`) via a `Query` on `manifest-index` without writing orphaned S3 objects or DynamoDB items.
* **F5 (Chronological Per-Carrier Queries):** `GET /carriers/{carrierId}/shipments` must return shipment summaries for a carrier sorted by `dispatchDate` ascending (oldest first) using a GSI `Query` on `carrier-dispatch-index`.

**Shipment Lifecycle & Operational Endpoints (`F6`, `F7`)**
* **F6 (Shipment Lookup & Soft-Deletion):** `GET /shipments/{shipmentRef}` must return the full `ShipmentRecord` (`200 OK`), `GET /shipments/{shipmentRef}/manifest` must return the raw archived JSON (`200 OK`), and `DELETE /shipments/{shipmentRef}` must remove the DynamoDB index record (`202 Accepted`) while retaining the S3 audit object, causing subsequent `GET` lookups for that `shipmentRef` to return `404 Not Found`.
* **F7 (Health & Container Runtime):** `GET /actuator/health` must return `200 OK` (`UP`), and the service must bind dynamically to `SERVER_PORT` using environment-injected AWS and Tariff service endpoints without hard-coded credentials or URLs.

### Measurable Quality Attributes
* **Q1 (API Response Latency):** Under local containerized/in-process execution, normal API operations must maintain low latency with median response time $p_{50} \le 50\text{ ms}$ and 95th-percentile tail latency $p_{95} \le 500\text{ ms}$.
* **Q2 (Test Suite Adequacy Benchmarks):** Automated verification must achieve $\ge 85\%$ JaCoCo instruction and branch coverage across core business-logic packages (`service`, `controller`, `client`, `mapper`, `model`, `dto`, `exception`), $\ge 80\%$ overall PIT mutation coverage, and $\ge 95\%$ PIT Test Strength.
* **Q3 (Numeric Precision & Formatting):** All monetary charges must avoid binary floating-point rounding drift by using `BigDecimal` rounded `HALF_UP` to 2 decimal places, and DynamoDB numeric attributes must serialize via `BigDecimal.toPlainString()`.

### Qualitative Requirements
* **QL1 (Storage Separation & Query Efficiency):** Raw JSON manifests must reside exclusively in S3 while queryable metadata resides in DynamoDB, using `GetItem` or GSI `Query` operations with zero DynamoDB table `Scan` calls.
* **QL2 (Maintainability & Layered Separation):** Responsibilities must be cleanly separated across `controller`, `service`, `client`, `mapper`, `repository`, and `exception` layers behind explicit interfaces (`ManifestArchive`, `ShipmentRepository`, `TariffClient`).
* **QL3 (Input & Schema Robustness):** Malformed JSON (`400 MALFORMED_MANIFEST`) and bean-validation violations (blank `carrierId`, malformed `contactEmail`, empty `parcels`, `weightKg <= 0`) must return structured `ProblemReport` payloads without leaking internal stack traces or writing to storage.
* **QL4 (Transactional Compensation Rollback):** If DynamoDB `PutItem` fails after S3 `PutObject` succeeds, the service must delete the newly written S3 object (`archive.remove(manifestKey)`) before returning HTTP `500`.
* **QL5 (Upstream Tariff Fault Isolation):** HTTP `404`, `500`, or socket 
  read timeouts from the external Tariff REST service must degrade gracefully to `Optional.empty()` (`UNRATED` parcel) rather than failing manifest registration.

---

## 1.2 Level of Requirements

**Unit Level (testing isolated logic)**
* `ChargeCalculator` must accurately compute parcel charges and round exact `.005` midpoints `HALF_UP` (`F1`, `Q3`).
* `ManifestMapper` must map `TariffResponse` and `RatedParcel` objects into `ParcelCharge`, `ShipmentRecord`, and `ShipmentSummary` DTOs for both `RATED` and `UNRATED` states (`F2`).
* `ManifestReader` must capture raw request bytes verbatim and reject syntactically invalid JSON (`F3`, `QL3`).
* `ShipmentRegistrationService` must orchestrate duplicate checks, S3 archiving, parcel rating, DynamoDB indexing, and S3 compensation cleanup on index write failure (`F2`, `F4`, `QL4`).
* `ShipmentQueryService` must enforce `404` behaviour when shipment index entries are absent or deleted (`F5`, `F6`).
* `ProblemReportAdvice` must translate domain and framework exceptions into consistent `ProblemReport` payloads (`QL3`).

**Integration Level (between components & external adapters)**
* Controllers (`DispatchController`, `ShipmentController`, `CarrierController`) must integrate with validation, services, and `ProblemReportAdvice` across HTTP request/response serialization boundaries (`F3–F6`, `QL3`).
* Jackson deserialization of `DispatchManifest` must tolerate unknown partner properties (`@JsonIgnoreProperties(ignoreUnknown = true)`) while `ManifestReader` preserves the original byte array (`F3`).
* `RestTariffClient` must deserialize HTTP `200` tariff JSON responses and convert HTTP `404`, `500`, `503`, and timeouts into `Optional.empty()` (`QL5`).
* `DynamoShipmentRepository` and `S3ManifestArchive` must interact accurately with S3 buckets and DynamoDB tables/GSIs (`manifest-index`, `carrier-dispatch-index`), preserving raw JSON bytes and `BigDecimal.toPlainString()` numeric formatting (`F3–F6`, `Q3`, `QL1`, `QL2`).

**System Level (end-to-end, attributes)**
* The full REST API must support the complete shipment lifecycle (`POST` $\rightarrow$ `GET` $\rightarrow$ `GET /manifest` $\rightarrow$ `GET /carriers/{id}/shipments` $\rightarrow$ `DELETE` $\rightarrow$ `404` with S3 retention) and expose `/actuator/health` (`F3–F7`).
* Concurrent bursts of `POST /dispatch/manifests` requests (including simultaneous duplicate `manifestNo` submissions) must complete within latency targets ($p_{50} \le 50\text{ ms}$, $p_{95} \le 500\text{ ms}$) with zero HTTP `500` errors (`Q1`, `F4`).

---

## 1.3 Testing Approaches

| What is being tested | Requirements | Level & Type | Testing approach |
| :--- | :--- | :--- | :--- |
| **Parcel Charge Math** (`ChargeCalculator.charge`) | **F1**, **Q3** | Unit — Specification-Based (EP & BVA) | Verify standard formulas (e.g., `TRF-1` at `2.50 kg` $\rightarrow$ `8.25`), boundary weights (`0.001 kg` $\rightarrow$ `0.01`, `999.99 kg` $\rightarrow$ `3895.27`), and exact `.005` `HALF_UP` midpoints (`6.325` $\rightarrow$ `6.33`). |
| **DTO & Rating Mapping** (`ManifestMapper`) | **F2** | Unit — Specification-Based (EP) | Test `RATED` vs. `UNRATED` `ParcelCharge` fields, `ShipmentRecord` assembly, and `ShipmentSummary` projection. |
| **Raw Byte & JSON Parsing** (`ManifestReader`) | **F3**, **QL3** | Unit — Specification-Based (EP & BVA) | Verify valid JSON preserves exact raw bytes (including `carrierInternalNotes`) and malformed JSON throws `MalformedManifestException`. |
| **Registration & Rollback** (`ShipmentRegistrationService`) | **F2**, **F4**, **QL4** | Unit — Combinatorial & Experience-Based | Mock `ShipmentRepository`, `ManifestArchive`, and `TariffClient` to verify all-rated, mixed `RATED`/`UNRATED`, all-unrated (`totalCharge = 0`), duplicate rejection before S3 write, and `archive.remove()` when `shipments.put()` throws. |
| **Lookup & Soft-Delete Logic** (`ShipmentQueryService`) | **F5**, **F6** | Unit — Specification-Based (EP) | Verify `find`, `manifest` (returning `404` when index entry is deleted even if S3 object exists), `listByCarrier`, and `delete`. |
| **Error Mapping** (`ProblemReportAdvice`) | **QL3** | Unit — Specification-Based (EP) | Verify HTTP status codes (`400`, `404`, `405`, `409`, `415`, `500`) and `ProblemReport` fields (`errorCode`, `detail`, `occurredAt`, `path`). |
| **Tariff Client Resilience** (`RestTariffClient`, `SimulationTariffClient`) | **F2**, **QL5** | Unit / Integration — Reliability & Error Guessing | Stub HTTP responses (`200`, `404`, `500`, `503`, truncated JSON, and socket read timeouts via `MockRestServiceServer` / WireMock) to confirm `Optional.empty()` degradation. |
| **AWS Storage Adapters** (`DynamoShipmentRepositoryIT`, `S3ManifestArchiveIT`) | **F3–F6**, **Q3**, **QL1** | Integration — Functional & Persistence | Run real AWS SDK v2 clients against Testcontainers LocalStack S3 and DynamoDB instances to verify `PutItem`/`GetItem`, GSI `Query` sorting (`carrier-dispatch-index`), `manifest-index` uniqueness, `BigDecimal.toPlainString()`, and verbatim S3 byte archiving. |
| **End-to-End REST & Concurrency** (`ShipmentApiIntegrationTest`) | **F3–F7**, **Q1**, **QL3** | System — Functional, State-Transition & Load | Drive the Spring Boot REST stack via `MockMvc` (`@ActiveProfiles("inmemory")`) to test `/actuator/health`, full CRUD + `/manifest` lifecycle, invalid payload rejections leaving zero stored records, $n=25$ concurrent throughput/latency percentiles, and $n=10$ duplicate-manifest race safety. |

---

## 1.4 Assess Appropriateness of Chosen Approaches

**Justification for Unit Testing with JUnit 5**
* Deterministic components such as `ChargeCalculator`, `ManifestMapper`, and `ManifestReader` have pure input/output contracts with no external I/O. Unit tests execute in milliseconds, making Equivalence Partitioning and Boundary Value Analysis (such as exact `.005` `HALF_UP` midpoints and minimum positive weights) fast and repeatable.

**Justification and Limitation of Mockito and HTTP Stubbing (`MockRestServiceServer` / WireMock)**
* Isolating `ShipmentRegistrationService` and `RestTariffClient` with Mockito and HTTP stubs makes failure modes—such as a mid-transaction DynamoDB write exception (`QL4`) or an upstream `503`/read timeout (`QL5`)—deterministic and reproducible without relying on live external servers.
* *Limitation:* Stubbed interfaces verify contract adherence against my 
  assumptions, but cannot detect unexpected schema changes in a live external Tariff service.

**Justification and Limitation of Containerized Adapter Tests & `MockMvc` System Tests**
* Running `DynamoShipmentRepositoryIT` and `S3ManifestArchiveIT` against Testcontainers LocalStack verifies real AWS SDK v2 marshalling, GSI definitions, and S3 object metadata (`application/json`). Meanwhile, running `ShipmentApiIntegrationTest` with `MockMvc` and `@ActiveProfiles("inmemory")` exercises the full Spring MVC routing, validation, and multi-threaded concurrency stack rapidly.
* *Limitation:* Because `ShipmentApiIntegrationTest` uses the `inmemory` profile rather than wiring the full HTTP API directly to LocalStack containers, real AWS network latency is not included in the in-process `MockMvc` latency measurements—a limitation explicitly evaluated in **LO4**.