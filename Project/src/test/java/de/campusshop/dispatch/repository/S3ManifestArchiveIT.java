package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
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
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration tests for {@link S3ManifestArchive} against a real LocalStack S3 bucket, verifying
 * byte-for-byte preservation of unknown fields, Content-Type metadata, NoSuchKey handling, and deletion.
 */
@Testcontainers
class S3ManifestArchiveIT {

    private static final String bucket = "campusshop-dispatch-manifests";
    private static final String carrierId = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final String shipmentRef = "1f2e3d4c-5b6a-4789-8abc-def012345678";

    @Container
    static LocalStackContainer localstack = new LocalStackContainer(
            DockerImageName.parse("localstack/localstack:3.8.1"))
            .withServices(Service.S3);

    private static S3Client s3Client;
    private S3ManifestArchive archive;

    @BeforeAll
    static void initS3Bucket() {
        s3Client = S3Client.builder()
                .endpointOverride(localstack.getEndpointOverride(Service.S3))
                .region(Region.of(localstack.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(localstack.getAccessKey(), localstack.getSecretKey())))
                .forcePathStyle(true)
                .build();

        // Pre-create bucket matching CW2 §4.1 / Appendix A.1
        s3Client.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
    }

    @BeforeEach
    void setUp() {
        DispatchProperties properties = mock(DispatchProperties.class, Answers.RETURNS_DEEP_STUBS);
        when(properties.archive().bucket()).thenReturn(bucket);
        archive = new S3ManifestArchive(s3Client, properties);
    }

    @Test
    void archiveAndFetchPreservesRawBytes() {
        String key = ManifestKeys.keyFor(carrierId, shipmentRef);
        byte[] raw = """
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

        archive.archive(key, raw);

        // Checks if the payload is stored as a json file
        HeadObjectResponse head = s3Client.headObject(HeadObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .build());
        assertThat(head.contentType()).isEqualTo("application/json");

        Optional<byte[]> fetched = archive.fetch(key);
        assertThat(fetched).isPresent();
        assertThat(fetched.orElseThrow()).isEqualTo(raw);
        // Checks if the "carrierInternalNotes" field is maintained
        assertThat(new String(fetched.orElseThrow(), StandardCharsets.UTF_8))
                .contains("\"carrierInternalNotes\": \"must be preserved in the archived manifest\"");
    }

    @Test
    void fetchMissingManifestKeyReturnsEmptyOptional() {
        String missingKey = ManifestKeys.keyFor(carrierId, "00000000-0000-4000-8000-000000000000");

        Optional<byte[]> fetched = archive.fetch(missingKey);

        assertThat(fetched).isEmpty();
    }

    @Test
    void removeDeletesArchivedObjectSuccessfully() {
        String key = ManifestKeys.keyFor(carrierId, "rollback-test-ref");
        archive.archive(key, "{\"manifestNo\":\"rollback\"}".getBytes(StandardCharsets.UTF_8));
        // Show that the object is present before deleting
        assertThat(archive.fetch(key)).isPresent();

        archive.remove(key);

        assertThat(archive.fetch(key)).isEmpty();
    }
}