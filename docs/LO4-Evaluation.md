# Software Testing LO4: Evaluation of Testing Process Limitations & Statistical Summary


## 4.1 Identifying Gaps and Omissions in the Testing Process

While all **79 automated tests** (**71 Surefire `*Test.java` tests** + **8 Failsafe `*IT.java` tests**) pass with a 100% pass rate, examining metrics that barely increased or remained flat exposes five concrete deficiencies:

### 1. Unmerged Failsafe Instrumentation & Flat Configuration Coverage (`repository` at 23%, `config` at 39%)
* **Deficiency:** Across the expansion from 29 to 79 tests, reported JaCoCo instruction coverage in `de.campusshop.dispatch.repository` remained flat at **23%** (**0%** branch coverage, **75/95** lines missed), and `de.campusshop.dispatch.config` remained flat at **39%** (**21/28** lines missed).
* **Cause & Impact:** Although `DynamoShipmentRepositoryIT` and `S3ManifestArchiveIT` execute 8 tests against LocalStack S3 and DynamoDB, they run in Maven Failsafe's `verify` phase after Surefire's `jacoco:report` goal has already generated its report, and outside PIT's `*Test` unit filter. Furthermore, `@Configuration` AWS client bean factories (`AwsClientConfig`) are bypassed in `@ActiveProfiles("inmemory")` tests, leaving production bean wiring unverified.

### 2. Surviving Mutant Despite 100% Branch Coverage in `service` (`89%` $\rightarrow$ `95%`)
* **Deficiency:** Although `de.campusshop.dispatch.service` reached **100%** instruction and **100%** branch coverage, its PIT mutation score increased only modestly from **89%** (`17/19`) to **95%** (`18/19`), leaving **1 surviving mutant**.
* **Cause & Impact:** Executing 100% of control-flow branches does not 
  guarantee that every side effect or boundary condition is checked by 
  assertions—exposing a subtle assertion gap even in the most thoroughly 
  tested package.

### 3. Single-Burst In-Process Concurrency vs. Operational Profiles (`Q1`, `F4`)
* **Deficiency:** Concurrency testing consists of a single burst of $n=25$ parallel `POST /dispatch/manifests` requests (across 10 threads) and $n=10$ simultaneous duplicate requests executed via `MockMvc` against in-memory maps.
* **Cause & Impact:** In-process `MockMvc` bypasses Tomcat's HTTP connector thread pool, TCP socket queueing, and real AWS/Tariff network round-trips, and cannot model sustained multi-minute arrival rates, operational envelopes near/beyond system bounds, or statistical reliability across a real carrier traffic profile.

### 4. Absence of Full-Stack Containerized System Testing (`F3–F7`, `QL4`)
* **Deficiency:** While adapter-level persistence is verified in `DynamoShipmentRepositoryIT` and `S3ManifestArchiveIT`, no system test runs the full Spring Boot REST server wired simultaneously to LocalStack S3, LocalStack DynamoDB, and a Tariff stub without `@ActiveProfiles("inmemory")`.

### 5. Absence of Usability & User Acceptance Validation
* **Deficiency:** No validation was conducted with external logistics operators or carrier API consumers to verify whether `ProblemReport` error diagnostics and endpoint workflows meet real-world operational expectations.

---

## 4.2 Identifying Target Coverage and Performance Levels

Risk-based target benchmarks were established to evaluate both core logic and production readiness:

| Quality Dimension | Target Benchmark | Motivation |
| :--- | :--- | :--- |
| **Core Business Logic Instruction Coverage** (`service`, `controller`, `client`, `mapper`, `model`, `dto`, `exception`) | **$\ge 95\%$** | Core pricing, validation, rating fallback, and compensation logic carry the highest financial and data-integrity risk. |
| **Core Business Logic Branch Coverage** | **$\ge 90\%$** | Ensures conditional guards (`RATED` vs. `UNRATED`, duplicate checks, exception mapping) are exercised on both `true` and `false` outcomes. |
| **Cloud Adapter & Config Instruction Coverage** (`repository`, `config`) | **$\ge 80\%$** | Production readiness requires verifying merged AWS SDK serialization, GSI pagination, and Spring bean wiring rather than only in-memory doubles. |
| **Overall PIT Mutation Score / `service` PIT Score** | **$\ge 80\%$** / **$\ge 95\%$** | Verifies strong test assertions capable of catching subtle arithmetic, boundary, and rollback faults. |
| **API Latency Distribution (`Q1`)** | **$p_{50} \le 50\text{ ms}$**, **$p_{95} \le 500\text{ ms}$** | Ensures manifest ingestion, rating, and indexing add minimal interactive overhead under concurrent requests. |
| **Concurrency & Race Reliability (`F4`)** | **0% HTTP `500` errors** | Guarantees duplicate submissions and parallel registrations never corrupt state or trigger unhandled server exceptions. |

---

## 4.3 Discussion of Current Testing vs. Target Levels

### Quantitative Comparison Against Targets

| Metric | Baseline (29 Tests) | Target | Achieved (79 Tests) | Status |
| :--- | :---: | :---: | :---: | :--- |
| Core Logic Instruction Coverage (7 packages) | 63%–100% | $\ge 95\%$ | **100%** (all 7 packages) | **Exceeded (+5%)** |
| Core Logic Branch Coverage (`service`, `client`, `mapper`, `model`) | 100% | $\ge 90\%$ | **100%** | **Exceeded (+10%)** |
| Overall JaCoCo Instruction Coverage | 71% | $\ge 75\%$ | **75%** (1,251/1,664) | **Met** |
| Overall PIT Mutation Coverage | 77% (54/70) | $\ge 80\%$ | **84%** (59/70) | **Exceeded (+4%)** |
| `service` PIT Mutation Coverage | 89% (17/19) | $\ge 95\%$ | **95%** (18/19) | **Met (1 mutant left)** |
| PIT Test Strength (Covered Mutants) | 98% | $\ge 95\%$ | **98%** (59/60) | **Exceeded (+3%)** |
| `repository` JaCoCo Instruction Coverage | 23% | $\ge 80\%$ | **23%** (20/95) | **Below Target (-57%)** |
| `config` JaCoCo Instruction Coverage | 39% | $\ge 80\%$ | **39%** (7/28) | **Below Target (-41%)** |
| Concurrent Latency ($n=25$) & Race Safety ($n=10$) | Untested | $p_{50}\le 50\text{ ms}, p_{95}\le 500\text{ ms}$, `0` `500`s | **$p_{50}=5\text{ ms}, p_{95}=321\text{ ms}, \max=321\text{ ms}$**, `0` `500`s | **Met** |

### Statistical Latency & Concurrency Summary (`Q1`, `F4`)
In `ShipmentApiIntegrationTest`, a burst of **$n=25$** concurrent `POST /dispatch/manifests` requests was dispatched across a **10-thread** `ExecutorService` (`Executors.newFixedThreadPool(10)`) synchronized via `CountDownLatch`:
* **Throughput & Functional Correctness:** **25/25** requests succeeded with `201 Created`, and a separate **$n=10$** concurrent duplicate-manifest race test resolved deterministically (**1** `201 Created` + **9** `409 Conflict`, **0** HTTP `500` errors).
* **Latency Distribution:** Median latency **$p_{50} = 5\text{ ms}$**, 95th-percentile latency **$p_{95} = 321\text{ ms}$**, and maximum latency **$\max = 321\text{ ms}$**.
* **Statistical Interpretation:** The wide spread between $p_{50}$ ($5\text{ ms}$) and $p_{95}$ / $\max$ ($321\text{ ms}$) reflects **initial JVM JIT warm-up, Jackson reflection caching, and thread-pool queueing** (25 tasks scheduled onto 10 worker threads) rather than external network I/O. Once warmed up, steady-state request handling completes in ~5 ms.

---

## 4.4 Discussion of Necessary Steps to Achieve Target Levels

To close the remaining gaps—specifically raising reported `repository` 
(`23%`) and `config` (`39%`) coverage above the `80%` target, eliminating 
the final surviving mutant in `service`, and validating production 
operational conditions—the following **additional steps** beyond the original test plan are required:

1. **Merge Failsafe JaCoCo Execution Data & Add `@Configuration` Context Tests:**
   * Configure `jacoco:prepare-agent-integration` and `jacoco:merge` in `pom.xml` so the 8 existing Failsafe integration tests (`DynamoShipmentRepositoryIT`, `S3ManifestArchiveIT`) are unified with Surefire's coverage report, and add Spring context-loading tests for `@Configuration` AWS client bean factories so `repository` and `config` exceed the **80%** target.
2. **Full-Stack Containerized System Testing:**
   * Add a full-stack system integration suite that boots the Spring Boot HTTP server against LocalStack S3, LocalStack DynamoDB, and a Tariff stub without `@ActiveProfiles("inmemory")`, verifying end-to-end HTTP serialization, S3 rollback compensation (`QL4`), and real AWS I/O latency together.
3. **Eliminate the Surviving `service` Mutant (`18/19` $\rightarrow$ `19/19`) & Include `*IT` in PIT:**
   * Inspect the single surviving mutant in `/images/pit-after.png` (`target/pit-reports/`) for `ShipmentRegistrationService`, strengthen the corresponding state assertion so `service` mutation coverage reaches **100%**, and configure PIT's `targetTests` to include `*IT` classes.
4. **Operational-Envelope Stress Testing & Statistical Operational-Profile Sampling:**
   * Conduct stress testing across the system's operational envelope—systematically varying concurrent request rates and DynamoDB item counts near and beyond expected bounds—combined with statistical sampling based on a realistic carrier traffic distribution (mix of valid, unknown-tariff, and duplicate manifests) to bound tail latency ($p_{95}$, $p_{99}$) and reliability under sustained load.
5. **Carrier API Consumer Acceptance Trials (UAT):**
   * Conduct structured usability walkthroughs with sample carrier partner teams using real manifest exports to validate `ProblemReport` error clarity and end-to-end workflow usability before production launch.

---

## Overall Summary
The testing process achieved **100% instruction coverage across all seven core application packages**, **84% overall PIT mutation coverage**, and **sub-10 ms median concurrent latency** ($p_{50} = 5\text{ ms}$, $p_{95} = 321\text{ ms}$). Explicitly diagnosing the unmerged Failsafe coverage in `repository` (`23%`), untested `@Configuration` factories (`39%`), and in-process concurrency limits provides a clear roadmap—spanning JaCoCo execution merging, full-stack containerized system tests, operational-envelope stress testing, and UAT—to achieve full production readiness.