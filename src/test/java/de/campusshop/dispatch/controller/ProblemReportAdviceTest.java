package de.campusshop.dispatch.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ProblemReport;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.exception.ManifestValidationException;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.model.ShipmentItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class ProblemReportAdviceTest {

    private static final Instant time = Instant.parse("2026-11-20T09:15:00Z");

    private ProblemReportAdvice advice;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        advice = new ProblemReportAdvice(Clock.fixed(time, ZoneOffset.UTC));
        mapper = new ObjectMapper().findAndRegisterModules();
    }

    @Test
    void manifestValidationExceptionReturnsError400() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/dispatch/manifests");
        var ex = new ManifestValidationException(List.of("carrier.carrierId: must not be blank"));

        ResponseEntity<ProblemReport> response = advice.invalid(ex,request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.getBody().occurredAt()).isEqualTo(time);
        assertThat(response.getBody().path()).isEqualTo("/dispatch/manifests");
        assertThat(response.getBody().violations()).containsExactly("carrier.carrierId: must not be blank");
    }

    @Test
    void mismatchedInputExceptionReturnsError400() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/dispatch/manifests");
        String inavlid = """
                {
                  "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                  "dispatchDate": "20-11-2026"
                }
                """;
        MismatchedInputException ex = catchThrowableOfType(
                () -> mapper.readValue(inavlid.getBytes(StandardCharsets.UTF_8), DispatchManifest.class),
                MismatchedInputException.class
        );

        ResponseEntity<ProblemReport> response = advice.mismatched(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.getBody().detail()).isEqualTo("Manifest field has the wrong type");
        assertThat(response.getBody().violations()).hasSize(1);
    }

    @Test
    void jsonProcessingExceptionReturnsError400() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/dispatch/manifests");
        String truncatedJson = """
                {
                "mainfestNo": "x",
                "parcels": [
                    {
                    "tariffCode": "TRF-1",
                    "weightKg": 1,
                """;
        JsonProcessingException ex = catchThrowableOfType(
                () -> mapper.readValue(truncatedJson.getBytes(StandardCharsets.UTF_8), DispatchManifest.class),
                JsonProcessingException.class
        );

        ResponseEntity<ProblemReport> response = advice.malformed(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo("MALFORMED_MANIFEST");
        assertThat(response.getBody().detail()).isEqualTo("Manifest is not valid JSON");
        assertThat(response.getBody().violations()).isEmpty();
    }

    @Test
    void duplicateManifestExceptionReturnsError409() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/dispatch/manifests");
        var ex = new DuplicateManifestException("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8");

        ResponseEntity<ProblemReport> response = advice.duplicate(ex,request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo("DUPLICATE_MANIFEST");
        assertThat(response.getBody().path()).isEqualTo("/dispatch/manifests");
    }

    @Test
    void shipmentNotFoundReturnsError404() {
        String path = "/shipments/000-0000-0000-0000-0000000000";
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        var ex = new ShipmentNotFoundException("000-0000-0000-0000-0000000000");

        ResponseEntity<ProblemReport> response = advice.notFound(ex,request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo("SHIPMENT_NOT_FOUND");
        assertThat(response.getBody().path()).isEqualTo(path);
    }

    @Test
    void noResourceFoundExceptionReturnsError404() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/dispatch/manifests");

        ResponseEntity<ProblemReport>
                methodRejected = advice.rejected(new HttpRequestMethodNotSupportedException("PATCH"), request);
        ResponseEntity<ProblemReport>
                mediaRejected = advice.rejected(new HttpMediaTypeNotSupportedException("text/plain"), request);

        assertThat(methodRejected.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(methodRejected.getBody()).isNotNull();
        assertThat(methodRejected.getBody().errorCode()).isEqualTo("REQUEST_REJECTED");

        assertThat(mediaRejected.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(mediaRejected.getBody()).isNotNull();
        assertThat(mediaRejected.getBody().errorCode()).isEqualTo("REQUEST_REJECTED");
    }

    @Test
    void runtimeExceptionReturnsError500() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/dispatch/manifests");
        var ex = new RuntimeException("DynamoDB PutItem timeout");

        ResponseEntity<ProblemReport> response = advice.unexpected(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.getBody().detail()).isEqualTo("Unexpected server error");
        assertThat(response.getBody().violations()).isEmpty();
    }
}