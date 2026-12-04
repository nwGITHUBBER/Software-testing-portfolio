package de.campusshop.dispatch.client;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Optional;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fault-injection tests for {@link RestTariffClient} over real HTTP sockets using WireMock,
 * verifying graceful fallback to {@link Optional#empty()} (driving UNRATED parcels) on 404,
 * 503, network read timeouts, and malformed JSON responses.
 */
@WireMockTest
class RestTariffClientFaultInjectionTest {

    private RestTariffClient client;

    @BeforeEach
    void setUp(WireMockRuntimeInfo wmInfo) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(2));
        requestFactory.setReadTimeout(Duration.ofMillis(500));

        RestClient restClient = RestClient.builder()
                .baseUrl(wmInfo.getHttpBaseUrl())
                .requestFactory(requestFactory)
                .build();

        client = new RestTariffClient(restClient, new ManifestMapper());
    }

    @Test
    void findTariffMapsAllTariffFieldsAccurately() {
        stubFor(get(urlEqualTo("/tariffs/TRF-1"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "tariffCode": "TRF-1",
                                  "serviceName": "Standard",
                                  "baseFee": 4.50,
                                  "pricePerKg": 1.20,
                                  "fuelSurchargeRate": 0.10,
                                  "transitDays": 2
                                }
                                """)));

        Optional<Tariff> result = client.findTariff("TRF-1");

        assertThat(result).isPresent();
        Tariff tariff = result.orElseThrow();

        // Validate that returned tariff fields are the same as stubbed response
        assertThat(tariff.code()).isEqualTo("TRF-1");
        assertThat(tariff.serviceName()).isEqualTo("Standard");
        assertThat(tariff.baseFee()).isEqualByComparingTo("4.50");
        assertThat(tariff.pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(tariff.fuelSurchargeRate()).isEqualByComparingTo("0.10");
    }

    @Test
    void findTariffOnUnknownTariffCodeReturnsEmptyOptionalWithoutThrowing() {
        // Stub (valid) empty response
        stubFor(get(urlEqualTo("/tariffs/TRF-350"))
                .willReturn(aResponse().withStatus(404)));

        // Checks if client throws an error
        assertThat(client.findTariff("TRF-350")).isEmpty();
    }

    @Test
    void findTariffReceivesClientFaultAndReturnsEmptyOptionalWithoutThrowing() {
        // Stub (valid) client error response
        stubFor(get(urlEqualTo("/tariffs/TRF-503"))
                .willReturn(aResponse().withStatus(503).withBody("Service Unavailable")));

        // Checks if client throws an error
        assertThat(client.findTariff("TRF-503")).isEmpty();
    }

    @Test
    void findTariffSocketReadTimeoutReturnsEmptyWithoutThrowing() {
        // Stub (valid) slow response
        stubFor(get(urlEqualTo("/tariffs/TRF-SLOW"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(1200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"tariffCode\":\"TRF-SLOW\"}")));

        // Checks if client still accepts payload after timeout
        assertThat(client.findTariff("TRF-SLOW")).isEmpty();
    }

    @Test
    void findTariffReceivesCorruptJsonBodyAndReturnsEmptyOptionalWithoutThrowing() {
        // Stubs corrupted response
        stubFor(get(urlEqualTo("/tariffs/TRF-CORRUPT"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{ \"tariffCode\": \"TRF-CORRUPT\", \"baseFee\": ")));

        // Checks if client rejects corrupted responses without throwing an error
        assertThat(client.findTariff("TRF-CORRUPT")).isEmpty();
    }
}