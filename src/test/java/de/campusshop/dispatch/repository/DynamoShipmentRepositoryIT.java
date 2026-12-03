package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.containers.localstack.LocalStackContainer.Service;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.Projection;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration tests for {@link DynamoShipmentRepository} against a real LocalStack DynamoDB instance
 * provisioned with the CW2 §4.2 table schema and both GSIs (manifest-index, carrier-dispatch-index).
 */
@Testcontainers
class DynamoShipmentRepositoryIT {

    private static final String tableName = "campusshop-shipments";
    private static final String carrierId = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";

    private static final Clock clock = Clock.fixed(Instant.parse("2026-11-20T09:15:00Z"), ZoneOffset.UTC);

    private ShipmentItem item(String carrierId, LocalDate dispatchDate) {
        String ref = UUID.randomUUID().toString();
        return new ShipmentItem(
                ref,
                UUID.randomUUID().toString(),
                carrierId,
                dispatchDate,
                Instant.now(clock),
                ShipmentState.REGISTERED,
                1,
                new BigDecimal("10.15"),
                "manifests/" + carrierId + "/" + ref + ".json"
                );
    }

    @Container
    static LocalStackContainer localstack = new LocalStackContainer(
            DockerImageName.parse("localstack/localstack:3.8.1"))
            .withServices(Service.DYNAMODB);

    private static DynamoDbClient dynamoDbClient;
    private DynamoShipmentRepository repository;

    @BeforeAll
    static void initDynamoTableAndGsis(){
        dynamoDbClient = DynamoDbClient.builder()
                .endpointOverride(localstack.getEndpointOverride(Service.DYNAMODB))
                .region(Region.of(localstack.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(localstack.getAccessKey(), localstack.getSecretKey())))
                .build();
        dynamoDbClient.createTable(CreateTableRequest.builder()
                .tableName(tableName)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(
                        AttributeDefinition.builder().attributeName("shipmentRef").attributeType(ScalarAttributeType.S).build(),
                        AttributeDefinition.builder().attributeName("manifestNo").attributeType(ScalarAttributeType.S).build(),
                        AttributeDefinition.builder().attributeName("carrierId").attributeType(ScalarAttributeType.S).build(),
                        AttributeDefinition.builder().attributeName("dispatchDate").attributeType(ScalarAttributeType.S).build()
                )
                .keySchema(KeySchemaElement.builder().attributeName("shipmentRef").keyType(KeyType.HASH).build())
                .globalSecondaryIndexes(
                        GlobalSecondaryIndex.builder()
                                .indexName(DynamoShipmentRepository.MANIFEST_INDEX)
                                .keySchema(KeySchemaElement.builder().attributeName("manifestNo").keyType(KeyType.HASH).build())
                                .projection(Projection.builder().projectionType(ProjectionType.ALL).build())
                                .build(),
                        GlobalSecondaryIndex.builder()
                                .indexName(DynamoShipmentRepository.CARRIER_DISPATCH_INDEX)
                                .keySchema(
                                        KeySchemaElement.builder().attributeName("carrierId").keyType(KeyType.HASH).build(),
                                        KeySchemaElement.builder().attributeName("dispatchDate").keyType(KeyType.RANGE).build()
                                )
                                .projection(Projection.builder().projectionType(ProjectionType.ALL).build())
                                .build()
                )
                .build());

    }

    @BeforeEach
    void setUp() {
        DispatchProperties properties = mock (DispatchProperties.class, Answers.RETURNS_DEEP_STUBS);
        when(properties.shipments().table()).thenReturn(tableName);
        repository = new DynamoShipmentRepository(dynamoDbClient, properties);
    }

    @Test
    void putAndGetSuccessfullyStoresShipment() {
        String shipmentRef = "1f2e3d4c-5b6a-4789-8abc-def012345678";
        String manifestNo = "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8";
        String manifestKey = ManifestKeys.keyFor(carrierId, shipmentRef);
        ShipmentItem item = new ShipmentItem(
                shipmentRef, manifestNo, carrierId, LocalDate.now(clock), Instant.now(clock),
                ShipmentState.REGISTERED, 2, new BigDecimal("16.99"), manifestKey
        );

        repository.put(item);

        Optional<ShipmentItem> loaded = repository.get(shipmentRef);
        assertThat(loaded).contains(item);

        Map<String, AttributeValue> raw = dynamoDbClient.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("shipmentRef", AttributeValue.fromS(shipmentRef)))
                .build()).item();

        // Checks shipment item's fields were assigned appropriate data types in DynamoDB (N/S)
        assertThat(raw.get("parcelCount").n()).isEqualTo("2");
        assertThat(raw.get("totalCharge").n()).isEqualTo("16.99");
        assertThat(raw.get("state").s()).isEqualTo("REGISTERED");
    }

    @Test
    void getUnknownShipmentRefReturnsEmptyOptional() {
        Optional<ShipmentItem> result = repository.get("00000000-0000-4000-8000-000000000000");
        assertThat(result).isEmpty();
    }

    @Test
    void manifestExistsQueriesGSIAccurately(){
        String manifestNo = "6d5c4b3a-2f1e-4d0c-9b8a-7f6e5d4c3b2a";
        String shipmentRef = UUID.randomUUID().toString();
        String manifestKey = ManifestKeys.keyFor(carrierId, shipmentRef);

        assertThat(repository.manifestExists(manifestNo)).isFalse();

        ShipmentItem item = new ShipmentItem(
                shipmentRef, manifestNo, carrierId, LocalDate.now(clock), Instant.now(clock),
                ShipmentState.REGISTERED, 2, new BigDecimal("16.99"), manifestKey
        );

        repository.put(item);

        assertThat(repository.manifestExists(manifestNo)).isTrue();
        assertThat(repository.manifestExists(UUID.randomUUID().toString())).isFalse();
    }

    @Test
    void listByCarrierReturnsSortedShipmentsOldestDispatchDateFirst() {
        String testCarrierId = UUID.randomUUID().toString();
        String extraCarrierId = UUID.randomUUID().toString();

        ShipmentItem nov22 = item(testCarrierId, LocalDate.of(2026, 11, 22));
        ShipmentItem nov18 = item(testCarrierId, LocalDate.of(2026, 11, 18));
        ShipmentItem nov20 = item(testCarrierId, LocalDate.of(2026, 11, 20));
        ShipmentItem otherCarrierItem = item(extraCarrierId, LocalDate.of(2026, 11, 15));

        repository.put(nov22);
        repository.put(nov18);
        repository.put(nov20);
        repository.put(otherCarrierItem);

        List<ShipmentItem> results = repository.listByCarrier(testCarrierId);

        assertThat(results).extracting(ShipmentItem::shipmentRef)
                .containsExactly(nov18.shipmentRef(), nov20.shipmentRef(), nov22.shipmentRef());
    }

    @Test
    void removeDeletesShipmentFromDynamoDb() {
        String manifestNo = UUID.randomUUID().toString();
        String shipmentRef = UUID.randomUUID().toString();
        String manifestKey = ManifestKeys.keyFor(carrierId, shipmentRef);

        ShipmentItem item = new ShipmentItem(
                shipmentRef, manifestNo, carrierId, LocalDate.now(clock), Instant.now(clock),
                ShipmentState.REGISTERED, 1, new BigDecimal("5.00"), manifestKey
        );

        repository.put(item);

        repository.remove(shipmentRef);

        assertThat(repository.get(shipmentRef)).isEmpty();
        assertThat(repository.manifestExists(manifestNo)).isFalse();
    }
}