package com.dbvault.adapters.storage;

import com.dbvault.adapters.storage.local.LocalStorageProvider;
import com.dbvault.adapters.storage.s3.S3StorageProvider;
import com.dbvault.config.DbVaultConfig;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.spi.StorageProvider;
import com.dbvault.persistence.BackupManifestJsonSerializer;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Builds configured {@link StorageProvider} instances from {@link DbVaultConfig}.
 */
public final class StorageProviderRegistry {

    private StorageProviderRegistry() {
    }

    public static Map<StorageType, StorageProvider> fromConfig(
            DbVaultConfig config,
            BackupManifestJsonSerializer serializer
    ) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(serializer, "serializer must not be null");

        Map<StorageType, StorageProvider> providers = new EnumMap<>(StorageType.class);
        DbVaultConfig.StorageConfig storage = config.getStorage();
        if (storage == null) {
            return Map.of();
        }

        if (storage.getLocal() != null && !isBlank(storage.getLocal().getBaseDir())) {
            providers.put(
                    StorageType.LOCAL,
                    new LocalStorageProvider(Path.of(storage.getLocal().getBaseDir()), serializer)
            );
        }

        DbVaultConfig.S3StorageConfig s3 = storage.getS3();
        if (s3 != null && !isBlank(s3.getBucket()) && !isBlank(s3.getRegion())) {
            providers.put(StorageType.S3, new S3StorageProvider(s3));
        }

        return Map.copyOf(providers);
    }

    private static boolean isBlank(String val) {
        return val == null || val.isBlank();
    }
}
