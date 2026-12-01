package de.campusshop.dispatch.dto;

import de.campusshop.dispatch.model.ShipmentState;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Response of a successful registration ({@code 201}): the stored summary plus every priced parcel.
 */
public record ShipmentRecord(
        String shipmentRef,//ship
        String manifestNo, //ship
        String carrierId, //ship
        LocalDate dispatchDate, //ship
        Instant registeredAt, //ship
        ShipmentState state, //ship
        int parcelCount, //ship
        BigDecimal totalCharge, //ship
        String manifestKey,
        List<ParcelCharge> parcels) {
}
