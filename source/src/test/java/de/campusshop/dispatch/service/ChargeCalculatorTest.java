package de.campusshop.dispatch.service;

import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.*;

/**
 * Unit tests for {@link ChargeCalculator}
 */
class ChargeCalculatorTest {

    private final ChargeCalculator calculator = new ChargeCalculator();

    @Test
    void calculatesChargeFromTariffAndWeight() {
        Tariff tariff = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"),
                new BigDecimal("1.20"), new BigDecimal("0.10"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("2.50"));

        assertThat(charge).isEqualByComparingTo("8.25");
    }

    @Test
    void roundsHalfUpToTwoDecimalPlaces() {
        Tariff tariff = new Tariff("TRF-3", "Standard", new BigDecimal("5.00"),
                new BigDecimal("1.00"), new BigDecimal("0.15"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("0.50"));

        assertThat(charge).isEqualByComparingTo("6.33"); // Half up from 6.325
    }
}