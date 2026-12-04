package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link ChargeCalculator}
 */
class ChargeCalculatorTest {

    private final ChargeCalculator calculator = new ChargeCalculator();

    @Test
    void calculatesChargeFromTariffAndWeightToTwoDecimalPlacesTRF1() {
        // (4.50 + 1.20 * 2.5) * (1 + 0.10) = 7.50 * 1.10 = 8.250 -> 8.25
        Tariff tariff = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"),
                new BigDecimal("1.20"), new BigDecimal("0.10"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("2.50"));

        assertThat(charge).isEqualByComparingTo("8.25");
        assertThat(charge.scale()).isEqualTo(2);
    }

    @Test
    void calculatesChargeFromTariffAndWeightToTwoDecimalPlacesTRF2() {
        // (6.00 + 2.00 * 0.8) * (1 + 0.15) = 7.60 * 1.15 = 8.740 -> 8.74
        Tariff tariff = new Tariff("TRF-2", "Express", new BigDecimal("6.00"),
                new BigDecimal("2.00"), new BigDecimal("0.15"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("0.8"));

        assertThat(charge).isEqualByComparingTo("8.74");
        assertThat(charge.scale()).isEqualTo(2);
    }

    @Test
    void roundsHalfUpAtExactMidpointBoundary() {
        // Tests an unrounded parcel ending in .005 (6.325)
        Tariff tariff = new Tariff("TRF-3", "Standard", new BigDecimal("5.00"),
                new BigDecimal("1.00"), new BigDecimal("0.15"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("0.50"));

        assertThat(charge).isEqualByComparingTo("6.33"); // Half up from 6.325
    }

    @Test
    void handlesMinimumPositiveWeightBoundaryNearZero() {
        // Checks BigDecimal preserves precision at converts 0.001 -> 0.1 instead of 0
        Tariff tariff = new Tariff("TRF-5", "Micro", BigDecimal.ZERO,
                new BigDecimal("10.00"), BigDecimal.ZERO);

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("0.001"));

        assertThat(charge).isEqualByComparingTo("0.01");
    }

    @Test
    void handlesLargeWeightWithoutFloatingPointDrift() {
        // Checks BigDecimal is able to handle large numbers whilst maintaining 2 decimal point precision
        Tariff tariff = new Tariff("TRF-6", "Macro", new BigDecimal("12.50"),
                new BigDecimal("3.45"), new BigDecimal("0.125"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("999.99"));

        assertThat(charge).isEqualByComparingTo("3895.27");
    }
}