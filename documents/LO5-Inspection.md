# Software Testing LO5: Code Reviews, Inspections & CI/CD Automation


## 5.1 Code Reviews and Inspections

For these reviews, I focused on three key criteria: **Data Error Consideration**, **Explicit Exception Handling**, and **Type Consistency**. I inspected the highest-risk functions in the codebase directly against those three checks:

#### 1. Data Error Consideration — `ManifestReader.read()` & `DispatchManifest` (`F3`, `QL3`)
Checking that malformed payloads are rejected cleanly while valid partner manifests with extra fields are accepted without losing data showed that `ManifestReader` already isolates JSON parsing and `MalformedManifestException` translation out of `DispatchController`, preventing invalid syntax from reaching storage. However, carrier partner payloads often include extra metadata fields (such as `carrierInternalNotes`). Re-serializing a parsed `DispatchManifest` DTO for S3 archiving would strip unknown fields (`F3`), while strict Jackson settings would reject valid manifests with `400`. To fix this, I annotated `DispatchManifest` with `@JsonIgnoreProperties(ignoreUnknown = true)` and verified that `ManifestReader` passes the untouched inbound `byte[]` directly to `ManifestArchive.archive(...)`, backed by 15 tests across `ManifestReaderTest` and `S3ManifestArchiveIT`.

#### 2. Explicit Exception Handling — `ShipmentRegistrationService.register()`, `RestTariffClient` & `ProblemReportAdvice` (`F4`, `QL3`, `QL4`, `QL5`)
Reviewing how checked and runtime errors are handled across S3, DynamoDB, HTTP clients, and REST controllers showed that `RestTariffClient` catches `HttpClientErrorException.NotFound` and `RestClientException` (including socket read timeouts) and falls back to `Optional.empty()` (`QL5`), while `ProblemReportAdvice` maps domain and framework exceptions into consistent `ProblemReport` payloads (`QL3`). The gap was in `ShipmentRegistrationService.register()`: S3 `PutObject` and DynamoDB `PutItem` do not share an atomic transaction, so an unchecked `RuntimeException` from `shipments.put(item)` after `archive.archive(...)` succeeds would leave an orphaned JSON object in S3 (`QL4`). I wrapped `shipments.put(item)` in an explicit `try/catch (RuntimeException ex)` block that calls `archive.remove(manifestKey)` and logs `shipmentRef` and `manifestNo` before rethrowing, verified by `failedIndexWriteRemovesTheArchivedManifest` in `ShipmentRegistrationServiceTest`.

#### 3. Type Consistency — `ChargeCalculator.charge()` & `DynamoShipmentRepository` (`F1`, `Q3`)
Checking that exact decimal types and consistent string formats are used across monetary calculations and storage mappings confirmed that `ChargeCalculator.charge()` performs all arithmetic—$(\text{baseFee} + \text{pricePerKg} \times \text{weightKg}) \times (1 + \text{fuelSurchargeRate})$—in `BigDecimal` and applies `.setScale(2, RoundingMode.HALF_UP)` at the end, avoiding `double`/`float` rounding drift (`F1`). However, in `DynamoShipmentRepository`, converting `BigDecimal` fields with `toString()` could emit scientific notation (such as `1E+2`) for large round numbers, breaking consistent numeric formatting in DynamoDB. I enforced `BigDecimal.toPlainString()` across all numeric `AttributeValue` mappings and verified plain-string storage in `DynamoShipmentRepositoryIT` and `ChargeCalculatorTest`.

---

## 5.2 Construction of CI Pipeline

To prevent regressions on every commit and pull request, an automated CI pipeline is implemented in `.github/workflows/ci.yml` (`Java CI with Maven & Testcontainers`):

* **Trigger:** Runs automatically on every `push` and `pull_request` targeting `main` or `master`.
* **Environment:** Provisions GitHub's `ubuntu-latest` Linux runner with Eclipse Temurin **JDK 21** and Maven dependency caching (`actions/setup-java@v6`, `cache: 'maven'`).
* **Build, Verification & Coverage Execution:** Runs `./mvnw -B clean verify`, executing compilation, all **71 Surefire unit/API tests**, all **8 Failsafe Testcontainers LocalStack integration tests**, and **JaCoCo** bytecode coverage report generation in a single automated lifecycle.
* **Diagnostic Artifact Archiving:** Publishes `target/site/jacoco/`, `target/surefire-reports/`, and `target/failsafe-reports/` via `actions/upload-artifact@v7` (`if: always()`) so test and coverage reports remain inspectable on both passing and failing builds.

---

## 5.3 Automation of Testing Processes

Embedding `./mvnw -B clean verify` into GitHub Actions removes the need for manual regression runs and enforces two automated verification tiers on every change:

* **Maven Surefire (`mvn test` phase):** Executes **71 unit, reliability, and API tests** across 12 test classes (`ChargeCalculatorTest`, `ManifestMapperTest`, `ManifestReaderTest`, `ShipmentRegistrationServiceTest`, `ShipmentQueryServiceTest`, `ProblemReportAdviceTest`, `RestTariffClientTest`, `RestTariffClientFaultInjectionTest`, `SimulationTariffClientTest`, `InMemoryManifestArchiveTest`, `InMemoryShipmentRepositoryTest`, `ShipmentApiIntegrationTest`) in seconds, catching arithmetic, validation, mapping, HTTP fault-handling, and concurrency regressions immediately.
* **Maven Failsafe (`mvn verify` phase):** Spins up Testcontainers LocalStack Docker containers and executes all **8 AWS adapter integration tests** (`DynamoShipmentRepositoryIT` [5 tests] and `S3ManifestArchiveIT` [3 tests]) before allowing a pull request to pass.
* **Automated Coverage Reporting:** Generates `target/site/jacoco/index.html` automatically during the build and archives it with `if: always()` so even a failed build preserves diagnostic logs.

---

## 5.4 Demonstration of CI Pipeline Functionality

The pipeline acts as an automated quality gate blocking broken builds or regressions from merging into `main`:

* **Scenario 1 — Removal of S3 Rollback Compensation (`QL4`):** If a developer removes `archive.remove(manifestKey)` from the `catch` block in `ShipmentRegistrationService.register()`, `failedIndexWriteRemovesTheArchivedManifest` in `ShipmentRegistrationServiceTest` fails during Surefire execution, failing `./mvnw -B clean verify` with a red `X`.
* **Scenario 2 — Breaking Byte-for-Byte Archiving (`F3`):** If a change serializes a parsed `DispatchManifest` DTO instead of archiving raw request bytes, `ManifestReaderTest`, `S3ManifestArchiveIT`, and `ShipmentApiIntegrationTest` detect the missing `carrierInternalNotes` field and block the pull request.
* **Scenario 3 — Tariff Timeout or `503` Propagation (`QL5`):** If `RestTariffClient` is modified to rethrow `RestClientException` instead of returning `Optional.empty()`, `RestTariffClientFaultInjectionTest` fails immediately in CI.
* **Scenario 4 — Green Build Verification:** When all **71 Surefire tests** and **8 Failsafe tests** pass, GitHub Actions displays a green checkmark (captured in `/images/ci-green-run.png`) and archives the `test-and-coverage-reports` artifact.

![GitHub Actions CI Green Checkmark (images/ci-green-run.png)](images/ci-green-run.png)

### Critical Evaluation of the CI Pipeline
* **Strengths:** Running `./mvnw -B clean verify` ensures fast unit suites, Testcontainers LocalStack adapter tests, and multi-threaded concurrency tests gate every commit, while `if: always()` artifact uploads preserve Surefire, Failsafe, and JaCoCo evidence even on failures.
* **Trade-Offs & Improvements:** PIT mutation testing (`pitest-maven`) is run on demand rather than on every push to keep CI runtime fast (~45–60s). Configuring `jacoco:prepare-agent-integration` / `jacoco:merge` and a `jacoco:check` minimum coverage gate in `pom.xml` would unify Failsafe coverage and enforce thresholds automatically in CI.

---

## Conclusion
Combining checklist-driven code review with an automated Maven/GitHub Actions CI pipeline protects the CampusShop DataHub from both sides: static review resolved unknown-field preservation, S3 cleanup on failed DynamoDB writes, and consistent `BigDecimal.toPlainString()` formatting early, while `./mvnw -B clean verify` continuously guards those behaviours against regressions on every commit.