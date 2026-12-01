package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.RatedParcel;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ManifestKeys;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Registers a validated manifest. Dependencies are wired for you through constructor injection.
 *
 * <p>TODO (student): implement {@link #register} in the order of CW2 spec §4.0 — duplicate check,
 * archive in S3, price every parcel, index in DynamoDB, and remove the archived object again if the
 * DynamoDB write fails.
 */
@Service
public class ShipmentRegistrationService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentRegistrationService.class);

    private final ShipmentRepository shipments;
    private final ManifestArchive archive;
    private final TariffClient tariffClient;
    private final ChargeCalculator calculator;
    private final ManifestMapper mapper;
    private final Clock clock;

    public ShipmentRegistrationService(ShipmentRepository shipments, ManifestArchive archive, TariffClient tariffClient,
                                       ChargeCalculator calculator, ManifestMapper mapper, Clock clock) {
        this.shipments = shipments;
        this.archive = archive;
        this.tariffClient = tariffClient;
        this.calculator = calculator;
        this.mapper = mapper;
        this.clock = clock;
    }

//    Log registrations, unpriced parcels, the clean-up after a failed DynamoDB write

    /**
     * @param manifest    the parsed and validated manifest
     * @param rawManifest the request body exactly as received; this is what goes to S3
     */
    public ShipmentRecord register(DispatchManifest manifest, byte[] rawManifest) {
        // Check duplicate manifest
        if (shipments.manifestExists(manifest.manifestNo())){
            throw new DuplicateManifestException(manifest.manifestNo());
        }
        // Generate shipmentRef
        String shipmentRef = UUID.randomUUID().toString();
        // PutObject
        String manifestKey = ManifestKeys.keyFor(manifest.carrier().carrierId(), shipmentRef);
        archive.archive(manifestKey, rawManifest);

        // Rate each parcel and store them
        List<RatedParcel> parcels = new ArrayList<>();
        for (int i = 0; i < manifest.parcels().size(); i++){
            String tariffCode = manifest.parcels().get(i).tariffCode();
            Tariff tariff = tariffClient.findTariff(tariffCode).orElse(null);
            BigDecimal weightKg = manifest.parcels().get(i).weightKg();
            BigDecimal charge;
            if (tariff == null){
                charge = null;
                log.warn("Shipment {} contains an unpriced parcel", shipmentRef);
            }
            else{
                charge = calculator.charge(tariff, weightKg);
            }
            parcels.add(new RatedParcel(i+1, tariffCode, weightKg, tariff, charge));
        }

        // Put ShipmentItem
        BigDecimal totalCharge = parcels.stream()
                .map(RatedParcel::charge)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        ShipmentItem item = new ShipmentItem(shipmentRef, manifest.manifestNo(), manifest.carrier().carrierId(),
                manifest.dispatchDate(), Instant.now(clock), ShipmentState.REGISTERED, parcels.size(),
                totalCharge, manifestKey);
        try {
            shipments.put(item);
            log.info("Registered shipment {}", shipmentRef);
            return mapper.toRecord(item, parcels); // Return ShipmentRecord
        }catch (RuntimeException e){
            archive.remove(manifestKey); // Delete archived manifest
            log.error("Failed to register shipment {}", shipmentRef, e);
            throw e; // throw internal error
        }
    }
}
