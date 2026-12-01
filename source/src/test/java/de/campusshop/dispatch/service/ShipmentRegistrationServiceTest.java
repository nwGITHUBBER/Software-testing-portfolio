package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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

    @Mock
    private ShipmentRepository shipments;
    @Mock
    private ManifestArchive archive;
    @Mock
    private TariffClient tariffClient;

    private ShipmentRegistrationService service;

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-20T09:15:00Z"), ZoneOffset.UTC);

    private final byte[] rawManifest = "sample-manifest-bytes".getBytes(StandardCharsets.UTF_8);

    private final Tariff tariff1 = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"),
            new BigDecimal("1.20"), new BigDecimal("0.10"));

    private final Tariff tariff2 = new Tariff("TRF-2", "Express", new BigDecimal("6.00"),
            new BigDecimal("2.00"), new BigDecimal("0.15"));

    private DispatchManifest manifest(String code1, String code2) {
        return new DispatchManifest("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                new CarrierDto("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "Test", "test@gmail.com"),
                LocalDate.now(clock), "EDI-01",
                List.of(
                        new ParcelDto(code1, new BigDecimal("2.5")),
                        new ParcelDto(code2, new BigDecimal("0.8"))
                ));
    }

    @BeforeEach
    void setUp() {
        service = new ShipmentRegistrationService(shipments, archive, tariffClient, new ChargeCalculator(),
                new ManifestMapper(), clock);
    }

    @Test
    void registersArchivesAndIndexesAShipment() {
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(tariff1));
        when(tariffClient.findTariff("TRF-2")).thenReturn(Optional.of(tariff2));

        ShipmentRecord record = service.register(manifest("TRF-1", "TRF-2"), rawManifest);

        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(record.parcels().get(0).charge()).isEqualByComparingTo("8.25");
        assertThat(record.parcels().get(1).charge()).isEqualByComparingTo("8.74");

        verify(archive).archive(record.manifestKey(), rawManifest);
        verify(shipments).put(any(ShipmentItem.class));
    }

    @Test
    void unknownTariffLeavesTheParcelUnrated() {
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(tariff1));
        when(tariffClient.findTariff("TRF-3")).thenReturn(Optional.empty());

        ShipmentRecord record = service.register(manifest("TRF-1", "TRF-3"), rawManifest);

        assertThat(record.parcels().get(1).rating()).isEqualTo(Rating.UNRATED);
        assertThat(record.parcels().get(1).charge()).isNull();
        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.totalCharge()).isEqualByComparingTo("8.25");
    }

    @Test
    void duplicateManifestIsRejectedBeforeAnythingIsWritten() {
        when(shipments.manifestExists("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8")).thenReturn(true);

        assertThatThrownBy(() -> service.register(manifest("TRF-1", "TRF-2"), rawManifest))
                .isInstanceOf(DuplicateManifestException.class);

        verify(archive, never()).archive(anyString(), any(byte[].class));
        verify(shipments, never()).put(any(ShipmentItem.class));
    }

    @Test
    void failedIndexWriteRemovesTheArchivedManifest() {
        doThrow(new RuntimeException()).when(shipments).put(any(ShipmentItem.class));

        assertThatThrownBy(() -> service.register(manifest("TRF-1", "TRF-2"), rawManifest))
                .isInstanceOf(RuntimeException.class);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(archive).archive(captor.capture(), eq(rawManifest));
        String manifestKey = captor.getValue();

        verify(archive).remove(manifestKey);
    }
}
