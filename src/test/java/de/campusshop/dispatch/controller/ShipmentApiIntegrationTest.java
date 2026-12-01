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

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Drives the whole API in-process with the {@code inmemory} profile (in-memory S3 and DynamoDB
 * replacements) and simulated tariffs, so no Docker is needed.
 */
@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
class ShipmentApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ShipmentRepository shipments;

    @Autowired
    private ManifestArchive archive;

    private final String VALID_BODY = """
            {
                "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                "carrier": {
                    "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b",
                    "name": "Campus Couriers",
                    "contactEmail": "ops@campus-couriers.example"
                },
                "dispatchDate": "2026-11-20",
                "originWarehouse": "EDI-01",
                "parcels": [
                    { "tariffCode": "TRF-1", "weightKg": 2.5 },
                    { "tariffCode": "TRF-2", "weightKg": 0.8 }
                ],
                "carrierInternalNotes": "must be preserved in the archived manifest"
            }
            """;

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void registerReadListAndDelete() throws Exception {
        MvcResult result = mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode responseJson = mapper.readTree(result.getResponse().getContentAsString());
        String shipmentRef = responseJson.get("shipmentRef").asText();
        String manifestKey = responseJson.get("manifestKey").asText();
        String carrierId = responseJson.get("carrierId").asText();

        byte[] archivedBytes = archive.fetch(manifestKey).orElseThrow();
        assertThat(archivedBytes).isEqualTo(VALID_BODY.getBytes(StandardCharsets.UTF_8));

        ShipmentItem storedItem = shipments.get(shipmentRef).orElseThrow();
        assertThat(storedItem.manifestNo()).isEqualTo("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8");
        assertThat(storedItem.carrierId()).isEqualTo(carrierId);
        assertThat(storedItem.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(storedItem.parcelCount()).isEqualTo(2);
        assertThat(storedItem.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(storedItem.manifestKey()).isEqualTo(manifestKey);

        mvc.perform(get("/shipments/{ref}", shipmentRef))
                .andExpect(status().isOk());

        mvc.perform(get("/shipments/{ref}/manifest", shipmentRef))
                .andExpect(status().isOk());

        mvc.perform(get("/carriers/{carrierId}/shipments", carrierId))
                .andExpect(status().isOk());

        mvc.perform(delete("/shipments/{ref}", shipmentRef))
                .andExpect(status().isAccepted());

        mvc.perform(get("/shipments/{ref}", shipmentRef))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidManifestsAreRejected() throws Exception{
        String MISSING_CARRIER_ID = """
            {
                "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                "carrier": {
                    "carrierId": "",
                    "name": "Campus Couriers",
                    "contactEmail": "ops@campus-couriers.example"
                },
                "dispatchDate": "2026-11-20",
                "originWarehouse": "EDI-01",
                "parcels": [
                    { "tariffCode": "TRF-1", "weightKg": 2.5 },
                    { "tariffCode": "TRF-2", "weightKg": 0.8 }
                ],
                "carrierInternalNotes": "must be preserved in the archived manifest"
            }
            """;

        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MISSING_CARRIER_ID))
                .andExpect(status().isBadRequest());

        String INVALID_EMAIL = """
            {
                "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                "carrier": {
                    "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b",
                    "name": "Campus Couriers",
                    "contactEmail": "campus-couriers.example"
                },
                "dispatchDate": "2026-11-20",
                "originWarehouse": "EDI-01",
                "parcels": [
                    { "tariffCode": "TRF-1", "weightKg": 2.5 },
                    { "tariffCode": "TRF-2", "weightKg": 0.8 }
                ],
                "carrierInternalNotes": "must be preserved in the archived manifest"
            }
            """;

        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INVALID_EMAIL))
                .andExpect(status().isBadRequest());

        String EMPTY_PARCELS = """
            {
                "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                "carrier": {
                    "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b",
                    "name": "Campus Couriers",
                    "contactEmail": "ops@campus-couriers.example"
                },
                "dispatchDate": "2026-11-20",
                "originWarehouse": "EDI-01",
                "parcels": [],
                "carrierInternalNotes": "must be preserved in the archived manifest"
            }
            """;

        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EMPTY_PARCELS))
                .andExpect(status().isBadRequest());

        String INVALID_WEIGHT = """
            {
                "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                "carrier": {
                    "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b",
                    "name": "Campus Couriers",
                    "contactEmail": "ops@campus-couriers.example"
                },
                "dispatchDate": "2026-11-20",
                "originWarehouse": "EDI-01",
                "parcels": [
                    { "tariffCode": "TRF-1", "weightKg": 2.5 },
                    { "tariffCode": "TRF-2", "weightKg": -1 }
                ],
                "carrierInternalNotes": "must be preserved in the archived manifest"
            }
            """;

        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INVALID_WEIGHT))
                .andExpect(status().isBadRequest());
    }

    @Test
    void duplicateManifestIsAConflict() throws Exception{
        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isCreated());

        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isConflict());
    }
}
