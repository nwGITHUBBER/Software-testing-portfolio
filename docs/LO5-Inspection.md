# LO5: Code Reviews, Inspections & CI/CD Automation

## 5.1 Checklist-Based Code Inspection & Findings

To complement dynamic testing (which cannot easily detect subtle structural coupling, missing annotations, or log leakage), a checklist-based static inspection (Young & Pezzè, Ch. 18) was conducted across critical production classes and the 8 pre-portfolio test files.

### Inspection Checklist Criteria
1. **Layered Separation:** Controllers delegate strictly to services; AWS SDK (`S3Client`, `DynamoDbClient`) and HTTP calls remain encapsulated behind `ManifestArchive`, `ShipmentRepository`, and `TariffClient`.
2. **Transactional Compensation (**R2**):** If DynamoDB `PutItem` fails after S3 `PutObject` succeeds, the orphaned S3 manifest is deleted before returning HTTP `500`.
3. **DynamoDB Access Efficiency (**NF3**):** All lookups use `GetItem` or GSI `Query` (`manifest-index`, `carrier-dispatch-index`); zero `Scan` operations exist, and monetary values serialize via `BigDecimal.toPlainString()`.
4. **Payload Preservation & Schema Tolerance (**F3**):** Raw request bytes are archived verbatim to S3 without DTO re-serialization, while DTO parsing ignores unknown partner fields.
5. **Security & Test Hygiene:** Structured logs include `shipmentRef`/`manifestNo` without credentials or environment dumps; test method names accurately match stubbed behaviour.

### Logged Inspection Findings & Resolutions

| ID | Inspected Artifact | Defect / Risk Identified | Resolution Applied |
| :--- | :--- | :--- | :--- |
| **INSP-1** | `DispatchManifest.java` | Missing `@JsonIgnoreProperties(ignoreUnknown = true)` risked rejecting partner manifests containing extra fields (e.g., `carrierInternalNotes`) if strict Jackson deserialization is enabled (**F3**). | Added `@JsonIgnoreProperties(ignoreUnknown = true)` and verified raw byte preservation in S3 via `ShipmentApiIntegrationTest` and `S3ManifestArchiveIT`. |
| **INSP-2** | `ShipmentRegistrationService.java` | Verified exception handling around `shipments.put(...)`: confirmed `catch` block invokes `archive.remove(manifestKey)` before rethrowing so failed registrations never leave orphaned S3 files (**R2**). | Confirmed compliant; locked behaviour with `failedIndexWriteRemovesTheArchivedManifest` in `ShipmentRegistrationServiceTest`. |
| **INSP-3** | `DynamoShipmentRepository.java` | Inspected query implementations for `manifestExists` and `listByCarrier` to ensure no table `Scan` calls were introduced (**NF3**). | Confirmed `QueryRequest` targets `manifest-index` and `carrier-dispatch-index` with `scanIndexForward(true)` and `LastEvaluatedKey` pagination. |
| **INSP-4** | `ShipmentQueryService.java` | Verified `manifest(shipmentRef)` resolves `manifestKey` via `find(shipmentRef)` (`GetItem`) before `archive.fetch(...)`, ensuring deleted shipments (`DELETE` -> `202`) return `404` even though S3 retains the audit object (**F6**). | Confirmed compliant; removed leftover student `TODO` comment in Javadoc and added `ShipmentQueryServiceTest`. |
| **INSP-5** | `RestTariffClientTest.java` & `ChargeCalculatorTest.java` | Baseline test review found `returnsEmptyOn505ServerError` stubbing HTTP `500` (`withServerError()`), and an unused `ManifestMapper` import in `ChargeCalculatorTest`. | Renamed the test to accurately reflect HTTP `500`, added `503` and timeout tests, and removed the unused import. |

---

## 5.2 CI/CD Pipeline Architecture

Automated regression verification (Young & Pezzè, Ch. 23) is implemented via GitHub Actions in `.github/workflows/ci.yml`:

* **Trigger Conditions:** Runs automatically on every `push` and `pull_request` targeting `main`, preventing unverified changes from entering the submission branch.
* **Build & Runtime Environment:** Provisions `ubuntu-latest` with JDK 21 (Temurin) and Maven dependency caching (`actions/setup-java` with `cache: maven`) for fast, reproducible builds.

---

## 5.3 Embedding Automated Testing & Quality Gates in CI

The CI workflow executes multi-stage verification on every commit:

1. **Unit & In-Memory Test Execution:** Runs `./mvnw -B clean test`, executing all **71 unit/in-memory tests** across Surefire.
2. **Coverage Instrumentation Generation:** Generates the JaCoCo coverage report (`target/site/jacoco/`) automatically during the test lifecycle.
3. **Artifact Archiving:** Uploads `target/surefire-reports` and `target/site/jacoco` via `actions/upload-artifact` so test logs and coverage reports remain inspectable after each run.

---

## 5.4 Pipeline Execution Evidence & Evaluation

* **Execution Evidence:** All pushes to `main` complete with a green GitHub Actions checkmark, confirming all **71 unit tests** pass in CI alongside the **8 integration tests** verified locally against Docker/LocalStack.
  ![GitHub Actions CI Green Checkmark](images/ci-green-run.png)
* **Critical Evaluation of the CI Pipeline:**
    * *Strengths:* Eliminates manual regression drift and preserves auditable JaCoCo/Surefire build artifacts for every commit.
    * *Limitation & Improvement:* Currently, CI runs `./mvnw test` (Surefire) rather than `./mvnw verify` (Failsafe + Testcontainers LocalStack) and does not run PIT mutation testing on every push due to execution time (~30–40s). Adding a scheduled or PR-gated `verify` job with LocalStack and a `jacoco:check` minimum branch threshold would enforce full end-to-end quality gates automatically.