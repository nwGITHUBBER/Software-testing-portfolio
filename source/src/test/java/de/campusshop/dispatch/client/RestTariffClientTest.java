package de.campusshop.dispatch.client;

import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/**
 * Client tests for {@link RestTariffClient} using {@link MockRestServiceServer}
 * to verify HTTP 200 deserialization and empty response on 404 and 500 errors.
 */
class RestTariffClientTest {

    private MockRestServiceServer server;
    private RestTariffClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://tariff.test");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestTariffClient(builder.build(), new ManifestMapper());
    }

    @Test
    void returnsMappedTariffOn200() {
        String VALID_BODY = """
            {
                "tariffCode": "TRF-1",
                "serviceName": "Standard",
                "baseFee": 4.50,
                "pricePerKg": 1.20,
                "fuelSurchargeRate": 0.10,
                "transitDays": 2
            }
            """;

        server.expect(requestTo("http://tariff.test/tariffs/TRF-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(VALID_BODY, MediaType.APPLICATION_JSON));

        Optional<Tariff> response = client.findTariff("TRF-1");

        assertThat(response).isPresent();

        Tariff tariff = response.orElseThrow();
        assertThat(tariff.code()).isEqualTo("TRF-1");
        assertThat(tariff.serviceName()).isEqualTo("Standard");
        assertThat(tariff.baseFee()).isEqualByComparingTo("4.50");
        assertThat(tariff.pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(tariff.fuelSurchargeRate()).isEqualByComparingTo("0.10");
    }

    @Test
    void returnsEmptyOn404NotFound() {
        server.expect(requestTo("http://tariff.test/tariffs/TRF-3"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withResourceNotFound());

        Optional<Tariff> response = client.findTariff("TRF-3");

        assertThat(response).isEmpty();
    }

    @Test
    void returnsEmptyOn505ServerError() {
        server.expect(requestTo("http://tariff.test/tariffs/TRF-4"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withServerError());

        Optional<Tariff> response = client.findTariff("TRF-4");

        assertThat(response).isEmpty();
    }

    @AfterEach
    void verify() {
        server.verify();
    }
}