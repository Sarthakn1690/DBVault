package com.dbvault.unit.storage;

import com.dbvault.adapters.storage.local.LocalStorageProvider;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.StorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalStorageProviderTest {

    @TempDir
    Path tempDir;

    @Test
    void storesLoadsExistsAndDeletesArtifactAndManifestAtomically() throws Exception {
        LocalStorageProvider provider = new LocalStorageProvider(tempDir.resolve("backups"));
        byte[] payload = new byte[2 * 1024 * 1024]; // 2 MiB
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (i & 0xFF);
        }

        StorageLocation loc = provider.store(
                "orders-mysql/20261209_b1.sql.gz",
                new ByteArrayInputStream(payload),
                payload.length
        );

        assertThat(provider.exists(loc)).isTrue();
        try (InputStream in = provider.load(loc)) {
            assertThat(in.readAllBytes()).isEqualTo(payload);
        }

        BackupMetadata meta = new BackupMetadata(
                "b1", "orders-mysql", DatabaseType.MYSQL, "orders",
                BackupFormat.SQL_PLAIN, true, payload.length, payload.length,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                loc, BackupStatus.VERIFIED, Instant.parse("2026-12-09T10:00:00Z"),
                Instant.parse("2026-12-09T10:00:05Z"), Map.of()
        );
        provider.storeManifest(loc, meta);
        assertThat(provider.loadManifest(loc)).contains(meta);

        // No leftover .part staging files
        try (var files = Files.walk(tempDir.resolve("backups"))) {
            assertThat(files.filter(p -> p.getFileName().toString().endsWith(".part")).toList()).isEmpty();
        }

        provider.delete(loc);
        assertThat(provider.exists(loc)).isFalse();
        assertThat(provider.loadManifest(loc)).isEmpty();
    }

    @Test
    void rejectsPathTraversalAndMissingObjectsAndCleansUpOnStreamFailure() throws Exception {
        LocalStorageProvider provider = new LocalStorageProvider(tempDir.resolve("backups"));

        assertThatThrownBy(() -> provider.store("../escape.sql.gz", new ByteArrayInputStream(new byte[]{1}), 1))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("traversal");

        assertThatThrownBy(() -> provider.store("/abs/path.sql.gz", new ByteArrayInputStream(new byte[]{1}), 1))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("relative");

        StorageLocation missing = new StorageLocation(StorageType.LOCAL, tempDir.toString(), "missing/file.sql.gz");
        assertThat(provider.exists(missing)).isFalse();
        assertThatThrownBy(() -> provider.load(missing))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("not found");

        InputStream failingStream = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("Simulated stream failure");
            }
        };
        assertThatThrownBy(() -> provider.store("orders/broken.sql.gz", failingStream, -1))
                .isInstanceOf(StorageException.class);

        try (var files = Files.walk(tempDir.resolve("backups"))) {
            assertThat(files.filter(Files::isRegularFile).toList()).isEmpty();
        }
    }
}
