package de.campusshop.dispatch.mapper;

import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.model.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Unit tests for {@link ManifestMapper}
 */
class ManifestMapperTest {

    private final ManifestMapper mapper = new ManifestMapper();

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-20T09:15:00Z"), ZoneOffset.UTC);

    private final Tariff tariff = new Tariff( "TRF-1", "Standard", new BigDecimal("4.50"),
            new BigDecimal("1.20"), new BigDecimal ("0.10"));

    private final ShipmentItem item = new ShipmentItem("1f2e3d4c-5b6a-4789-8abc-def012345678",
            "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8", "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b",
            LocalDate.now(clock), Instant.parse("2026-11-20T09:15:00Z"), ShipmentState.REGISTERED, 1, new BigDecimal("16.99"),
            "manifests/9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b/1f2e3d4c-5b6a-4789-8abc-def012345678.json");

    @Test
    void mapsTariffResponseToTariff() {
        TariffResponse response = new TariffResponse( "TRF-1", "Standard",
                new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal ("0.10"), 2);

        Tariff tariff = mapper.toTariff(response);

        assertThat(tariff.code()).isEqualTo("TRF-1");
        assertThat(tariff.serviceName()).isEqualTo("Standard");
        assertThat(tariff.baseFee()).isEqualByComparingTo("4.50");
        assertThat(tariff.pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(tariff.fuelSurchargeRate()).isEqualByComparingTo("0.10");
    }

    @Test
    void mapsRatedParcelToParcelCharge() {
        RatedParcel ratedParcel = new RatedParcel(1, "TRF-1", new BigDecimal("2.5"),
                tariff, new BigDecimal("8.25"));

        ParcelCharge parcelCharge = mapper.toParcelCharge(ratedParcel);

        assertThat(parcelCharge.parcelNo()).isEqualTo(1);
        assertThat(parcelCharge.tariffCode()).isEqualTo("TRF-1");
        assertThat(parcelCharge.serviceName()).isEqualTo("Standard");
        assertThat(parcelCharge.weightKg()).isEqualByComparingTo("2.5");
        assertThat(parcelCharge.baseFee()).isEqualByComparingTo("4.50");
        assertThat(parcelCharge.pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(parcelCharge.fuelSurchargeRate()).isEqualByComparingTo("0.10");
        assertThat(parcelCharge.charge()).isEqualByComparingTo("8.25");
        assertThat(parcelCharge.rating()).isEqualTo(Rating.RATED);
    }

    @Test
    void mapsUnratedParcelToParcelCharge() {
        RatedParcel ratedParcel = new RatedParcel(1, "TRF-3", new BigDecimal("3.5"),
                null, null);

        ParcelCharge parcelCharge = mapper.toParcelCharge(ratedParcel);

        assertThat(parcelCharge.parcelNo()).isEqualTo(1);
        assertThat(parcelCharge.tariffCode()).isEqualTo("TRF-3");
        assertThat(parcelCharge.serviceName()).isNull();
        assertThat(parcelCharge.weightKg()).isEqualByComparingTo("3.5");
        assertThat(parcelCharge.baseFee()).isNull();
        assertThat(parcelCharge.pricePerKg()).isNull();
        assertThat(parcelCharge.fuelSurchargeRate()).isNull();
        assertThat(parcelCharge.charge()).isNull();
        assertThat(parcelCharge.rating()).isEqualTo(Rating.UNRATED);
    }

    @Test
    void mapsShipmentItemToShipmentRecord() {
        List<RatedParcel> parcels = List.of(
                new RatedParcel(1, "TRF-1", new BigDecimal("2.5"),
                        tariff, new BigDecimal("8.25"))
        );

        ShipmentRecord record = mapper.toRecord(item, parcels);

        assertThat(record.shipmentRef()).isEqualTo("1f2e3d4c-5b6a-4789-8abc-def012345678");
        assertThat(record.manifestNo()).isEqualTo("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8");
        assertThat(record.carrierId()).isEqualTo("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b");
        assertThat(record.dispatchDate()).isEqualTo("2026-11-20");
        assertThat(record.registeredAt()).isEqualTo("2026-11-20T09:15:00Z");
        assertThat(record.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(record.parcelCount()).isEqualTo(1);
        assertThat(record.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(record.manifestKey()).isEqualTo("manifests/9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b/1f2e3d4c-5b6a-4789-8abc-def012345678.json");

        ParcelCharge parcelConvert = new ParcelCharge(1, "TRF-1", "Standard",
                new BigDecimal("2.5"), new BigDecimal("4.50"), new BigDecimal("1.20"),
                new BigDecimal("0.10"), new BigDecimal("8.25"), Rating.RATED);
        assertThat(record.parcels()).containsExactly(parcelConvert);
    }

    @Test
    void mapsShipmentItemToShipmentSummary() {
        ShipmentSummary summary = mapper.toSummary(item);

        assertThat(summary.shipmentRef()).isEqualTo("1f2e3d4c-5b6a-4789-8abc-def012345678");
        assertThat(summary.manifestNo()).isEqualTo("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8");
        assertThat(summary.carrierId()).isEqualTo("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b");
        assertThat(summary.dispatchDate()).isEqualTo("2026-11-20");
        assertThat(summary.registeredAt()).isEqualTo("2026-11-20T09:15:00Z");
        assertThat(summary.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(summary.parcelCount()).isEqualTo(1);
        assertThat(summary.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(summary.manifestKey()).isEqualTo("manifests/9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b/1f2e3d4c-5b6a-4789-8abc-def012345678.json");
    }
}