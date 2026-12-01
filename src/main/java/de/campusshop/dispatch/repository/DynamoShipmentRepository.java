package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * DynamoDB implementation of {@link ShipmentRepository}. The table and both GSIs are pre-created by
 * the environment; never create them here. Use {@code GetItem} and {@code Query} only — no
 * {@code Scan}.
 *
 * <ul>
 *   <li>partition key {@code shipmentRef};</li>
 *   <li>{@code manifest-index}: partition key {@code manifestNo} (duplicate check);</li>
 *   <li>{@code carrier-dispatch-index}: partition key {@code carrierId}, sort key {@code dispatchDate}.</li>
 * </ul>
 *
 * <p>TODO (student): implement the five methods — see CW2 spec §4.2 and Appendix D.
 */
@Repository
@Profile("!inmemory")
public class DynamoShipmentRepository implements ShipmentRepository {

    static final String MANIFEST_INDEX = "manifest-index";
    static final String CARRIER_DISPATCH_INDEX = "carrier-dispatch-index";

    private final DynamoDbClient dynamo;
    private final String table;

    public DynamoShipmentRepository(DynamoDbClient dynamo, DispatchProperties properties) {
        this.dynamo = dynamo;
        this.table = properties.shipments().table();
    }

    @Override
    public void put(ShipmentItem item) {
        dynamo.putItem(PutItemRequest.builder().tableName(table).item(toItem(item)).build());
    }

    @Override
    public Optional<ShipmentItem> get(String shipmentRef) {
        Map<String, AttributeValue> item = dynamo.getItem(GetItemRequest.builder()
                .tableName(table)
                .key(Map.of("shipmentRef", AttributeValue.fromS(shipmentRef)))
                .consistentRead(true)
                .build()).item();
        return (item == null || item.isEmpty()) ? Optional.empty() : Optional.of(fromItem(item));
    }

    @Override
    public boolean manifestExists(String manifestNo) {
        return dynamo.query(QueryRequest.builder()
                        .tableName(table)
                        .indexName(MANIFEST_INDEX)
                        .keyConditionExpression("manifestNo = :m")
                        .expressionAttributeValues(Map.of(":m", AttributeValue.fromS(manifestNo)))
                        .limit(1)
                        .build())
                .count() > 0;
    }

    @Override
    public List<ShipmentItem> listByCarrier(String carrierId) {
        QueryRequest request = QueryRequest.builder()
                        .tableName(table)
                        .indexName(CARRIER_DISPATCH_INDEX)
                        .keyConditionExpression("carrierId = :c")
                        .expressionAttributeValues(Map.of(":c", AttributeValue.fromS(carrierId)))
                        .scanIndexForward(true)
                        .build();

        return dynamo.queryPaginator(request).items().stream()
                .map(this::fromItem)
                .toList();
    }

    @Override
    public void remove(String shipmentRef) {
        dynamo.deleteItem(DeleteItemRequest.builder()
                .tableName(table)
                .key(Map.of("shipmentRef", AttributeValue.fromS(shipmentRef)))
                .build());
    }

    private Map<String, AttributeValue> toItem(ShipmentItem shipItem) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put("shipmentRef", AttributeValue.fromS(shipItem.shipmentRef()));
        item.put("manifestNo", AttributeValue.fromS(shipItem.manifestNo()));
        item.put("carrierId", AttributeValue.fromS(shipItem.carrierId()));
        item.put("dispatchDate", AttributeValue.fromS(shipItem.dispatchDate().toString()));
        item.put("registeredAt", AttributeValue.fromS(shipItem.registeredAt().toString()));
        item.put("state", AttributeValue.fromS(shipItem.state().name()));
        item.put("parcelCount", AttributeValue.fromN(String.valueOf(shipItem.parcelCount())));
        item.put("totalCharge", AttributeValue.fromN(shipItem.totalCharge().toPlainString()));
        item.put("manifestKey", AttributeValue.fromS(shipItem.manifestKey()));
        return item;
    }

    private ShipmentItem fromItem(Map<String, AttributeValue> item) {
        return new ShipmentItem(
                item.get("shipmentRef").s(),
                item.get("manifestNo").s(),
                item.get("carrierId").s(),
                LocalDate.parse(item.get("dispatchDate").s()),
                Instant.parse(item.get("registeredAt").s()),
                ShipmentState.valueOf(item.get("state").s()),
                Integer.parseInt(item.get("parcelCount").n()),
                new BigDecimal(item.get("totalCharge").n()),
                item.get("manifestKey").s()
        );
    }
}
