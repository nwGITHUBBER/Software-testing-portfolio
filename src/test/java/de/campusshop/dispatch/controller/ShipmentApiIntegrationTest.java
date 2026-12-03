package de.campusshop.dispatch.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full-stack API and system tests driving the HTTP layer via {@link MockMvc} with the
 * {@code inmemory} storage profile and {@code simulation} tariff client.
 */
@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
class ShipmentApiIntegrationTest {

    private static final String VALID_BODY = """
            {
              "manifestNo": "%s",
              "carrier": {
                "carrierId": "%s",
                "name": "Campus Couriers",
                "contactEmail": "ops@campus-couriers.example"
              },
              "dispatchDate": "%s",
              "originWarehouse": "EDI-01",
              "parcels": [
                { "tariffCode": "TRF-1", "weightKg": 2.5 },
                { "tariffCode": "TRF-2", "weightKg": 0.8 }
              ],
              "carrierInternalNotes": "must be preserved in the archived manifest"
            }
            """;

    private static final String carrierId = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ShipmentRepository shipments;

    @Autowired
    private ManifestArchive archive;

    private static String raw(String manifestNo, String carrierId, String dispatchDate) {
        return VALID_BODY.formatted(manifestNo, carrierId, dispatchDate);
    }

    @Test
    void healthEndpointReportsUp() throws Exception {
        // Verifies /actuator/health returns 200 OK with {"status":"UP"}
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void fullLifeCycleRegisterReadVerifyRawArchiveAndDeleteWithRetention() throws Exception {
        // POST /dispatch/manifests -> 201 Created with rated parcels (8.25 + 8.74 = 16.99)
        String manifestNo = "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8";
        String requestBody = raw(manifestNo, carrierId, "2026-11-20");

        MvcResult result = mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.manifestNo").value(manifestNo))
                .andExpect(jsonPath("$.carrierId").value(carrierId))
                .andExpect(jsonPath("$.state").value("REGISTERED"))
                .andExpect(jsonPath("$.parcelCount").value(2))
                .andExpect(jsonPath("$.totalCharge").value(16.99))
                .andExpect(jsonPath("$.parcels[0].rating").value("RATED"))
                .andExpect(jsonPath("$.parcels[0].charge").value(8.25))
                .andExpect(jsonPath("$.parcels[1].rating").value("RATED"))
                .andExpect(jsonPath("$.parcels[1].charge").value(8.74))
                .andReturn();

        JsonNode responseJson = mapper.readTree(result.getResponse().getContentAsString());
        String shipmentRef = responseJson.get("shipmentRef").asText();
        String manifestKey = responseJson.get("manifestKey").asText();

        // Verifies S3 archive holds exact raw bytes (including carrierInternalNotes)
        byte[] archivedBytes = archive.fetch(manifestKey).orElseThrow();
        assertThat(archivedBytes).isEqualTo(requestBody.getBytes(StandardCharsets.UTF_8));

        // Check if DynamoDB holds item
        ShipmentItem storedItem = shipments.get(shipmentRef).orElseThrow();
        assertThat(storedItem.manifestNo()).isEqualTo(manifestNo);
        assertThat(storedItem.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(storedItem.totalCharge()).isEqualByComparingTo("16.99");

        // GET /shipments/{ref} -> 200 ShipmentSummary
        mvc.perform(get("/shipments/{ref}", shipmentRef))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipmentRef").value(shipmentRef))
                .andExpect(jsonPath("$.manifestKey").value(manifestKey))
                .andExpect(jsonPath("$.parcels").doesNotExist());

        // GET /shipments/{ref}/manifest -> exact raw JSON
        mvc.perform(get("/shipments/{ref}/manifest", shipmentRef))
                .andExpect(status().isOk())
                .andExpect(content().bytes(requestBody.getBytes(StandardCharsets.UTF_8)));

        // DELETE /shipments/{ref} -> 202 Accepted
        mvc.perform(delete("/shipments/{ref}", shipmentRef))
                .andExpect(status().isAccepted());

        // Subsequent GET returns 404
        mvc.perform(get("/shipments/{ref}", shipmentRef))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));

        // S3 archive is retained
        assertThat(archive.fetch(manifestKey)).isPresent();
    }

    @Test
    void listShipmentsReturnsShipmentsSortedOldestDispatchDateFirst() throws Exception {
        String carrierId = UUID.randomUUID().toString();
        String newerManifestNo = UUID.randomUUID().toString();
        String olderManifestNo = UUID.randomUUID().toString();

        // Register item with earlier date
        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(raw(newerManifestNo, carrierId, "2026-11-25")))
                .andExpect(status().isCreated());

        // Register item with later date
        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(raw(olderManifestNo, carrierId, "2026-11-18")))
                .andExpect(status().isCreated());

        // Checks if GET /carriers/{carrierId}/shipments returns Nov 18 first and Nov 25 second
        mvc.perform(get("/carriers/{carrierId}/shipments", carrierId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].manifestNo").value(olderManifestNo))
                .andExpect(jsonPath("$[0].dispatchDate").value("2026-11-18"))
                .andExpect(jsonPath("$[1].manifestNo").value(newerManifestNo))
                .andExpect(jsonPath("$[1].dispatchDate").value("2026-11-25"));
    }

    @Test
    void unknownTariffCodeKeepsParcelAsUnratedAndSumsOnlyRatedParcels() throws Exception {
        String manifestNo = "6d5c4b3a-2f1e-4d0c-9b8a-7f6e5d4c3b2a";
        String mixedPayload = """
                {
                  "manifestNo": "%s",
                  "carrier": {
                    "carrierId": "%s",
                    "name": "Campus Couriers",
                    "contactEmail": "ops@campus-couriers.example"
                  },
                  "dispatchDate": "2026-11-20",
                  "parcels": [
                    { "tariffCode": "TRF-1", "weightKg": 2.5 },
                    { "tariffCode": "TRF-501", "weightKg": 1.0 }
                  ]
                }
                """.formatted(manifestNo, carrierId);

        // Checks if returned ShipmentRecord only sums on Rated parcels
        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mixedPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parcelCount").value(2))
                .andExpect(jsonPath("$.totalCharge").value(8.25))
                .andExpect(jsonPath("$.parcels[0].rating").value("RATED"))
                .andExpect(jsonPath("$.parcels[1].rating").value("UNRATED"))
                .andExpect(jsonPath("$.parcels[1].charge").doesNotExist());
    }

    @Test
    void corruptedAndInvalidManifestsReturn400ProblemReportAndStoresNothing() throws Exception {
        String truncatedJson = "{ \"manifestNo\": \"x\", \"parcels\": [ { \"tariffCode\": \"TRF-1\", \"weightKg\": 1, ";
        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(truncatedJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_MANIFEST"))
                .andExpect(jsonPath("$.path").value("/dispatch/manifests"))
                .andExpect(jsonPath("$.occurredAt").isNotEmpty());

        // Tests missing blank carrierId field
        String m2 = UUID.randomUUID().toString();
        String missingCarrierId = raw(m2, "", "2026-11-20");

        // Tests invalid email
        String m3 = UUID.randomUUID().toString();
        String invalidEmail = raw(m3, carrierId, "2026-11-20")
                .replace("ops@campus-couriers.example", "not-an-email");

        // Tests empty parcels
        String m4 = UUID.randomUUID().toString();
        String emptyParcels = raw(m4, carrierId, "2026-11-20")
                .replaceFirst("\"parcels\": \\[[^\\]]*\\]", "\"parcels\": []");

        // Tests invalid parcel weight
        String m5 = UUID.randomUUID().toString();
        String nonPositiveWeight = raw(m5, carrierId, "2026-11-20")
                .replace("\"weightKg\": 0.8", "\"weightKg\": 0");

        // Checks if the appropriate error code  and an array of violations are shown
        for (String invalidPayload : List.of(missingCarrierId, invalidEmail, emptyParcels, nonPositiveWeight)) {
            mvc.perform(post("/dispatch/manifests")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(invalidPayload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.violations").isArray());
        }

        // Checks whether any items were stored into the repository
        assertThat(shipments.manifestExists(m2)).isFalse();
        assertThat(shipments.manifestExists(m3)).isFalse();
        assertThat(shipments.manifestExists(m4)).isFalse();
        assertThat(shipments.manifestExists(m5)).isFalse();
    }

    @Test
    void unknownShipmentEndpoints_return404ProblemReport() throws Exception {
        String unknownRef = "00000000-0000-4000-8000-000000000000";

        // Verifies GET /shipments/{id} returns SHIPMENT_NOT_FOUND
        mvc.perform(get("/shipments/{ref}", unknownRef))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));

        // Verifies GET /shipments/{id}/manifest returns SHIPMENT_NOT_FOUND
        mvc.perform(get("/shipments/{ref}/manifest", unknownRef))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));

        // Verifies DELETE /shipments/{id} returns SHIPMENT_NOT_FOUND
        mvc.perform(delete("/shipments/{ref}", unknownRef))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
    }

    @Test
    void duplicateManifestReturns409ConflictWithoutOverwritingOriginalShipment() throws Exception {
        String manifestNo = UUID.randomUUID().toString();
        String carrierId = UUID.randomUUID().toString();
        String payload = raw(manifestNo, carrierId, "2026-11-20");

        // Registers an item
        MvcResult first = mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();
        String originalRef = mapper.readTree(first.getResponse().getContentAsString())
                .get("shipmentRef").asText();

        // Re-registering an item should produce a DUPLICATE_MANIFEST error
        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_MANIFEST"))
                .andExpect(jsonPath("$.path").value("/dispatch/manifests"));

        // Verifies the original shipmentRef remains in repository with no duplicate record created
        assertThat(shipments.listByCarrier(carrierId))
                .extracting(ShipmentItem::shipmentRef)
                .containsExactly(originalRef);
    }

    @Test
    void concurrentRequestsToMeasureLatencyAndEnforceManifestUniqueness() throws Exception {
        int concurrentRequests = 25;
        String loadCarrierId = UUID.randomUUID().toString();
        ExecutorService pool = Executors.newFixedThreadPool(10); // 10 threads to send requests simultaneously
        CountDownLatch startGate = new CountDownLatch(1);
        List<Long> latenciesMs = Collections.synchronizedList(new ArrayList<>()); // Safely stores latency w/o threads overwriting each other's data

        try {
            // Create 25 unique manifest registrations (same carrierId) and record response latencies
            List<Callable<Integer>> uniqueTasks = new ArrayList<>();
            for (int i = 0; i < concurrentRequests; i++) {
                String body = raw(UUID.randomUUID().toString(), loadCarrierId, "2026-11-20");
                uniqueTasks.add(() -> {
                    startGate.await();
                    long startNs = System.nanoTime();
                    int status = mvc.perform(post("/dispatch/manifests")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                    latenciesMs.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs));
                    return status;
                });
            }

            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> task : uniqueTasks) {
                futures.add(pool.submit(task));
            }
            startGate.countDown(); // Start execution of 25 registrations over 10 threads

            for (Future<Integer> future : futures) {
                assertThat(future.get(10, TimeUnit.SECONDS)).isEqualTo(201); // Checks all registrations passed
            }
            assertThat(shipments.listByCarrier(loadCarrierId)).hasSize(concurrentRequests); // Checks all items are stored in repository

            // Report latencies
            Collections.sort(latenciesMs);
            long p50 = latenciesMs.get((int) (latenciesMs.size() * 0.50));
            long p95 = latenciesMs.get((int) Math.ceil(latenciesMs.size() * 0.95) - 1);
            long max = latenciesMs.get(latenciesMs.size() - 1);
            System.out.printf("Concurrent API Load (n=%d): p50=%dms, p95=%dms, max=%dms%n",
                    concurrentRequests, p50, p95, max);
            assertThat(p95).isLessThan(1000L); // Check that the 95th interval is under 1000ms

            // Race-condition check: 10 simultaneous submissions with identical manifestNo (different carrierId)
            String sharedManifestNo = UUID.randomUUID().toString();
            String sharedBody = raw(sharedManifestNo, UUID.randomUUID().toString(), "2026-11-20");
            CountDownLatch raceGate = new CountDownLatch(1);
            List<Future<Integer>> raceFutures = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                raceFutures.add(pool.submit(() -> {
                    raceGate.await();
                    return mvc.perform(post("/dispatch/manifests")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(sharedBody))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                }));
            }
            raceGate.countDown(); // Start execution of 10 registrations over 10 threads

            List<Integer> raceStatuses = new ArrayList<>();
            // Loops through all 10 threads waits for all to finish (10 second limit)
            for (Future<Integer> f : raceFutures) {
                raceStatuses.add(f.get(10, TimeUnit.SECONDS));
            }
            assertThat(raceStatuses)
                    .contains(201, 409) // Checks that only one request is accepted
                    .containsOnly(201,409); // Checks that only 201 and 409 are present (no 500)
        } finally {
            pool.shutdownNow();
        }
    }
}