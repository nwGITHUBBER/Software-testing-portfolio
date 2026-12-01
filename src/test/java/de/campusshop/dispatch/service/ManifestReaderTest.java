package de.campusshop.dispatch.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.exception.ManifestValidationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManifestReaderTest {

    private ManifestReader reader;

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

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper()
                .findAndRegisterModules()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        reader = new ManifestReader(objectMapper, validator);
    }

    @Test
    void readValidManifestAndParsesAllFields() throws IOException {
        DispatchManifest manifest = reader.read(VALID_BODY.getBytes(StandardCharsets.UTF_8));

        assertThat(manifest.manifestNo()).isEqualTo("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8");
        assertThat(manifest.carrier().carrierId()).isEqualTo("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b");
        assertThat(manifest.carrier().name()).isEqualTo("Campus Couriers");
        assertThat(manifest.carrier().contactEmail()).isEqualTo("ops@campus-couriers.example");
        assertThat(manifest.dispatchDate()).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(manifest.originWarehouse()).isEqualTo("EDI-01");
        assertThat(manifest.parcels()).hasSize(2);
        assertThat(manifest.parcels().get(0).tariffCode()).isEqualTo("TRF-1");
        assertThat(manifest.parcels().get(0).weightKg()).isEqualByComparingTo(new BigDecimal("2.5"));
    }

    @Test
    void missingOriginWarehouseParsesSuccessfully() throws IOException {
        String missingWare = VALID_BODY.replace("\"originWarehouse\": \"EDI-01\",", "");

        DispatchManifest manifest = reader.read(missingWare.getBytes(StandardCharsets.UTF_8));

        assertThat(manifest).isNotNull();
        assertThat(manifest.manifestNo()).isEqualTo("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8");
    }

    @Test
    void truncatedJsonBodyThrowsException(){
        String truncatedJson = """
                {
                "mainfestNo": "x",
                "parcels": [
                    {
                    "tariffCode": "TRF-1",
                    "weightKg": 1,
                """;
        assertThatThrownBy(() -> reader.read(truncatedJson.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(JsonProcessingException.class);
    }

    @Test
    void missingFieldThrowsManifestValidationException(){
        String invalid = VALID_BODY.replace("\"carrierId\": \"9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b\",", "");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void blankManifestNoThrowsManifestValidationException() {
        String invalid = VALID_BODY.replace("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8", "");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void nullCarrierThrowsManifestValidationException(){
        String invalid = VALID_BODY.replaceFirst(
                "\"carrier\": \\{[^}]*}",
                "\"carrier\": null"
        );

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void blankCarrierIdThrowsManifestValidationException(){
        String invalid = VALID_BODY.replace("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void blankContactEmailThrowsException(){
        String invalid = VALID_BODY.replace("ops@campus-couriers.example", "");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void invalidContactEmailThrowsException(){
        String invalid = VALID_BODY.replace("ops@campus-couriers.example", "invalidEmail");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void invalidDispatchDateThrowsException(){
        String invalid = VALID_BODY.replace("2026-11-20", "invalid");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(MismatchedInputException.class);
    }

    @Test
    void nullDispatchDateThrowsManifestValidationException() {
        String invalid = VALID_BODY.replace("\"2026-11-20\"", "null");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void emptyParcelsThrowsManifestValidationException(){
        String invalid = VALID_BODY.replaceFirst(
                "\"parcels\": \\[[^\\]]*\\]",
                "\"parcels\": []"
        );

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void blankTariffCodeThrowsManifestValidationException(){
        String invalid = VALID_BODY.replace("TRF-1", "")
                .replace("TRF-2", "");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void nullWeightKgThrowsManifestValidationException(){
        String invalid = VALID_BODY.replace("2.5", "null");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

    @Test
    void invalidParcelWeightThrowsManifestValidationException(){
        String invalid = VALID_BODY.replace("2.5", "0")
                .replace("0.8", "-1.5");

        assertThatThrownBy(() -> reader.read(invalid.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ManifestValidationException.class);
    }

}