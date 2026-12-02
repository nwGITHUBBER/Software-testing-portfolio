package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.*;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link ShipmentRegistrationService} with <b>mocked</b> repository, archive and
 * tariff client. Cover the success path, the UNRATED path, the duplicate path and the clean-up when
 * the DynamoDB write fails. The mocks are wired for you below.
 */
@ExtendWith(MockitoExtension.class)
class ShipmentRegistrationServiceTest {

    private static final String manifestNo = "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8";
    private static final String carrierId = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final Instant now = Instant.parse("2026-11-20T09:15:00Z");

    @Mock
    private ShipmentRepository shipments;
    @Mock
    private ManifestArchive archive;
    @Mock
    private TariffClient tariffClient;

    private ShipmentRegistrationService service;

    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    private final byte[] rawManifest = """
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
                """.getBytes(StandardCharsets.UTF_8);

    private final Tariff tariff1 = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"),
            new BigDecimal("1.20"), new BigDecimal("0.10"));

    private final Tariff tariff2 = new Tariff("TRF-2", "Express", new BigDecimal("6.00"),
            new BigDecimal("2.00"), new BigDecimal("0.15"));

    private DispatchManifest manifest(ParcelDto... parcels) {
        return new DispatchManifest(
                manifestNo,
                new CarrierDto(carrierId, "Campus Couriers", "ops@campus-couriers.example"),
                LocalDate.now(clock),
                "EDI-01",
                List.of(parcels));
    }

    @BeforeEach
    void setUp() {
        service = new ShipmentRegistrationService(
                shipments,
                archive,
                tariffClient,
                new ChargeCalculator(),
                new ManifestMapper(), clock);
    }

    @Test
    void registersAllRatedParcelsInOrderAndStoresInS3AndDynamodb() {
        when(shipments.manifestExists(manifestNo)).thenReturn(false);
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(tariff1));
        when(tariffClient.findTariff("TRF-2")).thenReturn(Optional.of(tariff2));

        DispatchManifest manifest = manifest(
                new ParcelDto("TRF-1", new BigDecimal("2.5")),
                new ParcelDto("TRF-2", new BigDecimal("0.8"))
        );

        ShipmentRecord record = service.register(manifest, rawManifest);

        assertThat(record.shipmentRef()).isNotBlank();
        assertThat(record.manifestNo()).isEqualTo(manifestNo);
        assertThat(record.carrierId()).isEqualTo(carrierId);
        assertThat(record.registeredAt()).isEqualTo(now);
        assertThat(record.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(record.manifestKey()).isEqualTo("manifests/" + carrierId + "/" + record.shipmentRef() + ".json");
        assertThat(record.parcels()).hasSize(2);
        assertThat(record.parcels().get(0).parcelNo()).isEqualByComparingTo(1);
        assertThat(record.parcels().get(0).rating()).isEqualByComparingTo(Rating.RATED);
        assertThat(record.parcels().get(0).charge()).isEqualByComparingTo("8.25");
        assertThat(record.parcels().get(1).parcelNo()).isEqualByComparingTo(2);
        assertThat(record.parcels().get(1).rating()).isEqualByComparingTo(Rating.RATED);
        assertThat(record.parcels().get(1).charge()).isEqualByComparingTo("8.74");

        ArgumentCaptor<ShipmentItem> itemCaptor = ArgumentCaptor.forClass(ShipmentItem.class);
        InOrder order = inOrder(shipments, archive);
        order.verify(shipments).manifestExists(manifestNo);
        order.verify(archive).archive(record.manifestKey(), rawManifest);
        order.verify(shipments).put(itemCaptor.capture());

        ShipmentItem registered = itemCaptor.getValue();
        assertThat(registered.shipmentRef()).isEqualTo(record.shipmentRef());
        assertThat(registered.manifestNo()).isEqualTo(manifestNo);
        assertThat(registered.carrierId()).isEqualTo(carrierId);
        assertThat(registered.registeredAt()).isEqualTo(now);
        assertThat(registered.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(registered.parcelCount()).isEqualTo(2);
        assertThat(registered.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(registered.manifestKey()).isEqualTo(record.manifestKey());
    }

    @Test
    void manifestWithRatedAndUnratedParcelsAreKeptAndSumsOnlyOnRated() {
        when(shipments.manifestExists(manifestNo)).thenReturn(false);
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(tariff1));
        when(tariffClient.findTariff("TRF-350")).thenReturn(Optional.empty());

        DispatchManifest manifest = manifest(
                new ParcelDto("TRF-1", new BigDecimal("2.5")),
                new ParcelDto("TRF-350", new BigDecimal("1.0"))
        );

        ShipmentRecord record = service.register(manifest, rawManifest);

        assertThat(record.totalCharge()).isEqualByComparingTo("8.25"); // Only charge from tariff1
        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.parcels().get(1).parcelNo()).isEqualByComparingTo(2);
        assertThat(record.parcels().get(1).rating()).isEqualByComparingTo(Rating.UNRATED);
        assertThat(record.parcels().get(1).serviceName()).isNull();
        assertThat(record.parcels().get(1).baseFee()).isNull();
        assertThat(record.parcels().get(1).pricePerKg()).isNull();
        assertThat(record.parcels().get(1).fuelSurchargeRate()).isNull();
        assertThat(record.parcels().get(1).charge()).isNull();
    }

    @Test
    void allParcelsUnratedManifestIsRegisteredWithZeroTotalCharge() {
        when(shipments.manifestExists(manifestNo)).thenReturn(false);
        when(tariffClient.findTariff("TRF-350")).thenReturn(Optional.empty());
        when(tariffClient.findTariff("TRF-351")).thenReturn(Optional.empty());

        DispatchManifest manifest = manifest(
                new ParcelDto("TRF-350", new BigDecimal("2.5")),
                new ParcelDto("TRF-351", new BigDecimal("1.0"))
        );

        ShipmentRecord record = service.register(manifest, rawManifest);

        assertThat(record.totalCharge()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.parcels()).allMatch(p -> p.rating() == Rating.UNRATED && p.charge() == null);
        verify(shipments).put(any(ShipmentItem.class));
    }

    @Test
    void duplicateManifestThrowsDuplicateManifestException() {
        when(shipments.manifestExists(manifestNo)).thenReturn(true);

        DispatchManifest manifest = manifest(
                new ParcelDto("TRF-1", new BigDecimal("2.5"))
        );

        assertThatThrownBy(() -> service.register(manifest, rawManifest))
                .isInstanceOf(DuplicateManifestException.class);

        verifyNoInteractions(archive, tariffClient);
        verify(shipments, never()).put(any(ShipmentItem.class));
    }

    @Test
    void dynamoDbWriteFailureRemovesS3ObjectAndThrowsException() {
        when(shipments.manifestExists(manifestNo)).thenReturn(false);
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(tariff1));
        RuntimeException dynamoFailure = new RuntimeException("Simulated DynamoDB PutItem Error");
        doThrow(dynamoFailure).when(shipments).put(any(ShipmentItem.class));

        DispatchManifest manifest = manifest(
                new ParcelDto("TRF-1", new BigDecimal("2.5"))
        );

        assertThatThrownBy(() -> service.register(manifest, rawManifest))
                .isSameAs(dynamoFailure);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        InOrder order = inOrder(archive, shipments);
        order.verify(archive).archive(captor.capture(), eq(rawManifest));
        order.verify(shipments).put(any(ShipmentItem.class));
        order.verify(archive).remove(captor.getValue());
    }
}
