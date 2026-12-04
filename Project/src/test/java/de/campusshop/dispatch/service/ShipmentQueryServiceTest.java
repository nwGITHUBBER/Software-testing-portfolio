package de.campusshop.dispatch.service;

import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShipmentQueryServiceTest {

    private static final String shipmentRef = "1f2e3d4c-5b6a-4789-8abc-def012345678";
    private static final String unknownRef = "000-0000-0000-0000-0000000000";
    private static final String carrierId = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final String manifestKey =
            "manifests/9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b/1f2e3d4c-5b6a-4789-8abc-def012345678.json";

    @Mock
    private ShipmentRepository shipments;

    @Mock
    private ManifestArchive archive;

    @Mock
    private ManifestMapper mapper;

    private ShipmentQueryService query;

    @BeforeEach
    void setUp() {
        query = new ShipmentQueryService(shipments, archive, mapper);
    }

    @Test
    void findExistingShipmentReturnsShipmentSummary() {
        ShipmentItem item = mock(ShipmentItem.class);
        ShipmentSummary expectedSummary = mock(ShipmentSummary.class);
        when(shipments.get(shipmentRef)).thenReturn(Optional.of(item));
        when(mapper.toSummary(item)).thenReturn(expectedSummary);

        ShipmentSummary actual = query.find(shipmentRef);

        assertThat(actual).isSameAs(expectedSummary);
        verifyNoInteractions(archive);
    }

    @Test
    void findUnknownShipmentThrowsShipmentNotFoundException() {
        when(shipments.get(unknownRef)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> query.find(unknownRef))
                        .isInstanceOf(ShipmentNotFoundException.class);
        verifyNoInteractions(archive);
    }

    @Test
    void listByCarrierReturnsListOfShipmentSummaryAndPreservesOldestFirst() {
        ShipmentItem olderItem = mock(ShipmentItem.class);
        ShipmentItem newerItem = mock(ShipmentItem.class);
        ShipmentSummary olderSummary = mock(ShipmentSummary.class);
        ShipmentSummary newerSummary = mock(ShipmentSummary.class);

        when(shipments.listByCarrier(carrierId)).thenReturn(List.of(olderItem, newerItem));
        when(mapper.toSummary(olderItem)).thenReturn(olderSummary);
        when(mapper.toSummary(newerItem)).thenReturn(newerSummary);

        List<ShipmentSummary> results = query.listByCarrier(carrierId);

        assertThat(results).containsExactly(olderSummary, newerSummary);
        verifyNoInteractions(archive);
    }

    @Test
    void manifestExistingShipmentReturnsRawBytes() {
        // Check manifest() uses find() and returns exact raw bytes from S3 without re-serializing
        byte[] rawBytes = """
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

        ShipmentItem item = mock(ShipmentItem.class);
        ShipmentSummary summary = mock(ShipmentSummary.class);
        when(shipments.get(shipmentRef)).thenReturn(Optional.of(item));
        when(mapper.toSummary(item)).thenReturn(summary);
        when(summary.manifestKey()).thenReturn(manifestKey);
        when(archive.fetch(manifestKey)).thenReturn(Optional.of(rawBytes));

        byte[] result = query.manifest(shipmentRef);

        assertThat(result).isEqualTo(rawBytes);
    }


    @Test
    void manifestMissingShipmentReturnsShipmentNotFoundException() {
        // Branch A: DynamoDB throws ShipmentNotFoundException
        when(shipments.get(unknownRef)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> query.manifest(unknownRef))
                .isInstanceOf(ShipmentNotFoundException.class);
        verify(archive, never()).fetch(any());

        // Branch B: DynamoDB succeeds but S3 throws ShipmentNotFoundException
        ShipmentItem item = mock(ShipmentItem.class);
        ShipmentSummary summary = mock(ShipmentSummary.class);
        when(shipments.get(shipmentRef)).thenReturn(Optional.of(item));
        when(mapper.toSummary(item)).thenReturn(summary);
        when(summary.manifestKey()).thenReturn(manifestKey);
        when(archive.fetch(manifestKey)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> query.manifest(shipmentRef))
                .isInstanceOf(ShipmentNotFoundException.class);
    }

    @Test
    void deleteExistingShipmentRetainsArchivedManifest() {
        ShipmentItem item = mock(ShipmentItem.class);
        ShipmentSummary summary = mock(ShipmentSummary.class);
        when(shipments.get(shipmentRef)).thenReturn(Optional.of(item));
        when(mapper.toSummary(item)).thenReturn(summary);

        query.delete(shipmentRef);

        verify(shipments).remove(shipmentRef);
        verifyNoInteractions(archive);
    }

    @Test
    void deleteUnknownShipmentThrowsShipmentNotFoundException() {
        when(shipments.get(unknownRef)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> query.delete(unknownRef))
                .isInstanceOf(ShipmentNotFoundException.class);
        verify(shipments, never()).remove(any());
    }
}