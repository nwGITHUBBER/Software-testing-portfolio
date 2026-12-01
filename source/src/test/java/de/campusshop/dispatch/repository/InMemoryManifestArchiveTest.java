package de.campusshop.dispatch.repository;


import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;

class InMemoryManifestArchiveTest {
    private InMemoryManifestArchive archive;

    private final String manifestKey = "manifests/9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b/1f2e3d4c-5b6a-4789-8abc-def012345678.json";
    private final byte[] rawManifest = "sample-manifest-bytes".getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void setUp() {
        archive = new InMemoryManifestArchive();
    }

    @Test
    void archiveAndFetchManifestByManifestKey() {
        archive.archive(manifestKey, rawManifest);
        Optional<byte[]> response= archive.fetch(manifestKey);

        assertThat(response).isPresent();
        byte[] responseBytes = response.get();
        assertThat(responseBytes).isEqualTo(rawManifest);
    }

    @Test
    void fetchReturnsEmptyForUnknownManifestKey() {
        archive.archive(manifestKey, rawManifest);

        Optional<byte[]> response= archive.fetch("manifestKey");
        assertThat(response).isEmpty();
    }

    @Test
    void removeRawManifestSuccessfully() {
        archive.archive(manifestKey, rawManifest);
        Optional<byte[]> response= archive.fetch(manifestKey);

        assertThat(response).isPresent();

        archive.remove(manifestKey);

        Optional<byte[]> checkRemove = archive.fetch(manifestKey);
        assertThat(checkRemove).isEmpty();
    }
}