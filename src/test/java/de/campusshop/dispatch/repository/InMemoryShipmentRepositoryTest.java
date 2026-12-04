package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;

/**
 * Unit tests for {@link InMemoryShipmentRepository} and {@link InMemoryManifestArchive}.
 */
class InMemoryShipmentRepositoryTest {

    private InMemoryShipmentRepository shipments;

    private ShipmentItem item(String shipmentRef, String manifestNo, String date) {
        return new ShipmentItem(shipmentRef, manifestNo, "carrierId", LocalDate.parse(date),
                Instant.parse("2026-11-20T09:15:00Z"), ShipmentState.REGISTERED, 1, new BigDecimal("16.99"),
                "manifests/9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b/1f2e3d4c-5b6a-4789-8abc-def012345678.json");
    }

    private final ShipmentItem item1 = item ("ref1", "manifest1", "2026-11-22");

    @BeforeEach
    void setUp() {
        shipments = new InMemoryShipmentRepository();
    }

    @Test
    void putsAndGetsShipmentByShipmentRef() {
        shipments.put(item1);

        Optional<ShipmentItem> response = shipments.get("ref1");

        assertThat(response).isPresent();
        ShipmentItem shipmentItem = response.get();
        assertThat(shipmentItem).isEqualTo(item1);
    }

    @Test
    void getReturnsEmptyForUnknownShipmentRef() {
        shipments.put(item1);

        Optional<ShipmentItem> response = shipments.get("ref2");
        assertThat(response).isEmpty();
    }

    @Test
    void manifestExistsReturnsTrue() {
        shipments.put(item1);

        Boolean response = shipments.manifestExists("manifest1");

        assertThat(response).isEqualTo(true);
    }

    @Test
    void manifestExistsReturnsFalse() {
        shipments.put(item1);

        Boolean response = shipments.manifestExists("manifest2");

        assertThat(response).isEqualTo(false);
    }

    @Test
    void listsByCarrierReturnsListReturnsSortedList() {
        ShipmentItem item2 = item("ref2", "manifest2", "2026-11-21");
        ShipmentItem item3 = item("ref3", "manifest3", "2026-11-20");

        shipments.put(item1);
        shipments.put(item2);
        shipments.put(item3);

        List<ShipmentItem> list = shipments.listByCarrier("carrierId");

        assertThat(list).isNotEmpty();
        assertThat(list.getFirst()).isEqualTo(item3); //Check that the oldest dispatchDate comes first
        assertThat(list.getLast()).isEqualTo(item1);
    }

    @Test
    void removeShipmentItemSuccessfully() {
        shipments.put(item1);

        Optional<ShipmentItem> responseFirst = shipments.get("ref1");
        assertThat(responseFirst).isPresent();

        shipments.remove("ref1");

        Optional<ShipmentItem> responseLast = shipments.get("ref1");
        assertThat(responseLast).isEmpty();
    }
}