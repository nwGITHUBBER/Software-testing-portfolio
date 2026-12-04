# CampusShop DataHub: Dispatch Manifest Hub

**CampusShop DataHub** (Dispatch Manifest Hub) is a Java 21 / Spring Boot 3.4.1 REST microservice that ingests parcel dispatch manifests from logistics partners, archives the original payloads byte-for-byte in Amazon S3, prices parcels against an external Tariff Service, and indexes shipment records in Amazon DynamoDB.

---

## System Architecture & Responsibilities

The service follows a layered package structure under `de.campusshop.dispatch`:

* **`controller/` (`ManifestController`, `ShipmentController`, `ProblemReportAdvice`):** Exposes the REST API and translates domain/validation/infrastructure exceptions into structured JSON `ProblemReport` payloads (`errorCode`, `detail`, `occurredAt`, `path`, `violations`)[cite: 1, 11].
* **`service/` (`ManifestReader`, `ShipmentRegistrationService`, `ShipmentQueryService`, `ChargeCalculator`):** Parses and validates inbound manifests, orchestrates registration and compensation rollback, computes parcel charges, and handles shipment queries and deletion[cite: 1, 9].
* **`client/` (`TariffClient`, `RestTariffClient`, `SimulationTariffClient`):** Integrates with the external Tariff Service over HTTP (or deterministic local simulation) with graceful degradation to `UNRATED` on unknown tariff codes, 5xx errors, or timeouts[cite: 1, 14, 22].
* **`mapper/` (`ManifestMapper`):** Maps external tariff responses and internal domain models (`ShipmentItem`, `RatedParcel`) to API DTOs (`ShipmentRecord`, `ShipmentSummary`)[cite: 1, 22].
* **`repository/` (`ManifestArchive`, `S3ManifestArchive`, `ShipmentRepository`, `DynamoShipmentRepository`, and `InMemory*` doubles):** Encapsulates S3 object persistence and DynamoDB `GetItem`/`PutItem`/`DeleteItem`/`Query` operations (using the `manifest-index` and `carrier-dispatch-index` GSIs without table scans)[cite: 1, 10, 22].

---

## Key Functional & Quality Requirements

| Endpoint / Capability | Expected Behavior & Invariants |
| :--- | :--- |
| **`POST /dispatch/manifests`** | Validates JSON syntax and Bean Validation constraints (`400 MALFORMED_MANIFEST` / `400 VALIDATION_FAILED`)[cite: 11, 22]; rejects duplicate `manifestNo` via `manifest-index` (`409 DUPLICATE_MANIFEST`)[cite: 9, 10, 11]; stores exact raw request bytes in S3 (`manifests/{carrierId}/{shipmentRef}.json`) preserving unknown partner fields[cite: 9, 13, 22]; prices each parcel and writes the `ShipmentItem` to DynamoDB (`201 Created`)[cite: 9, 22]. |
| **Transactional Rollback** | If the DynamoDB write fails after S3 upload succeeds, the service deletes the archived S3 object before returning `500 INTERNAL_ERROR` so failed registrations leave no orphaned artifacts[cite: 9, 11, 22]. |
| **Tariff Pricing & Resilience** | Computes `(baseFee + pricePerKg × weightKg) × (1 + fuelSurchargeRate)` using `BigDecimal` (`RoundingMode.HALF_UP`, scale 2)[cite: 12, 22]. If a tariff code is missing (`404`) or the external tariff service errors/times out, the parcel is retained as `UNRATED` (`charge = null`) and excluded from `totalCharge`[cite: 9, 13, 14, 22]. |
| **`GET /shipments/{shipmentRef}`** | Retrieves a shipment summary by reference (`200 OK`) or returns `404 SHIPMENT_NOT_FOUND`[cite: 11, 22]. |
| **`GET /shipments/{shipmentRef}/manifest`** | Fetches the verbatim archived manifest JSON from S3 (`200 OK`) or returns `404 SHIPMENT_NOT_FOUND`[cite: 11, 22]. |
| **`GET /carriers/{carrierId}/shipments`** | Queries `carrier-dispatch-index` and returns a carrier's shipments ordered oldest `dispatchDate` first[cite: 10, 22]. |
| **`DELETE /shipments/{shipmentRef}`** | Removes the shipment index record from DynamoDB while retaining the raw S3 manifest for auditability (`404` if not found)[cite: 10, 11, 22]. |
| **`GET /actuator/health`** | Exposes service health status (`UP`) for container orchestration[cite: 6, 8]. |

---

## Tech Stack & Test Tooling

* **Runtime:** Java 21, Spring Boot 3.4.1 (`web`, `validation`, `actuator`), AWS SDK for Java v2 (`2.29.52` — S3 & DynamoDB)[cite: 8]
* **Test Frameworks & Scaffolding:** JUnit 5, AssertJ, Mockito, Spring `MockMvc`, WireMock `3.9.2` (HTTP fault injection), Testcontainers `localstack:3.8.1` (S3 & DynamoDB integration testing)[cite: 8, 13, 14, 15]
* **Instrumentation & Adequacy:** JaCoCo `0.8.12` (instruction & branch coverage) and PIT `1.17.1` (bytecode mutation testing)[cite: 8]
* **CI Automation:** GitHub Actions (`.github/workflows/ci.yml`) running `./mvnw -B clean verify` and archiving JaCoCo, Surefire, and Failsafe reports on every push/PR

---

## Running Locally & Executing Tests

```bash
# Run the application locally without Docker (in-memory repositories + simulated tariffs)
./mvnw spring-boot:run \
  -Dspring-boot.run.profiles=inmemory \
  -Dspring-boot.run.arguments=--tariff-service.mode=simulation

# Run all unit tests (*Test.java via Surefire) and generate the JaCoCo coverage report
./mvnw clean test

# Run full verification including Testcontainers LocalStack integration tests (*IT.java via Failsafe)
# Note: Requires a running Docker daemon
./mvnw -B clean verify

# Run PIT mutation analysis (outputs HTML/XML reports to target/pit-reports/)
./mvnw test-compile org.pitest:pitest-maven:mutationCoverage