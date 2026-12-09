package com.dbvault.integration;

import com.dbvault.adapters.storage.s3.S3StorageProvider;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.persistence.BackupManifestJsonSerializer;
import com.dbvault.processing.Sha256ChecksumService;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * LocalStack-backed S3 integration test covering small PutObject, >5 MiB multipart upload,
 * SHA-256 verification, manifest persistence, and deletion.
 * Automatically skipped when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class S3StorageProviderIT {

    @Container
    static final LocalStackContainer LOCALSTACK = new LocalStackContainer(
            DockerImageName.parse("localstack/localstack:3.8")
    ).withServices(LocalStackContainer.Service.S3);

    @Test
    void uploadsVerifiesAndDeletesMultipartBackupAndManifestInLocalStackS3() throws Exception {
        try (S3Client s3 = S3Client.builder()
                .endpointOverride(LOCALSTACK.getEndpointOverride(LocalStackContainer.Service.S3))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey())
                ))
                .region(Region.of(LOCALSTACK.getRegion()))
                .forcePathStyle(true)
                .build()) {

            s3.createBucket(CreateBucketRequest.builder().bucket("dbvault-it-bucket").build());

            int partSize = 5 * 1024 * 1024; // 5 MiB S3 multipart minimum
            S3StorageProvider provider = new S3StorageProvider(
                    s3, "dbvault-it-bucket", "it", partSize, new BackupManifestJsonSerializer()
            );

            // 6 MiB payload forces real 2-part S3 multipart upload
            byte[] payload = new byte[6 * 1024 * 1024];
            for (int i = 0; i < payload.length; i++) {
                payload[i] = (byte) ((i * 31) & 0xFF);
            }
            Sha256ChecksumService checksumService = new Sha256ChecksumService();
            String expectedSha = checksumService.computeSha256(new ByteArrayInputStream(payload));

            StorageLocation loc = provider.store("pg/multi.dump.gz", new ByteArrayInputStream(payload), payload.length);
            assertThat(provider.exists(loc)).isTrue();

            try (InputStream downloaded = provider.load(loc)) {
                assertThat(checksumService.computeSha256(downloaded)).isEqualTo(expectedSha);
            }

            BackupMetadata meta = new BackupMetadata(
                    "it-s3-1", "analytics-pg", DatabaseType.POSTGRESQL, "analytics",
                    BackupFormat.PG_CUSTOM, true, payload.length, payload.length,
                    expectedSha, loc, BackupStatus.VERIFIED,
                    Instant.parse("2026-12-09T10:00:00Z"), Instant.parse("2026-12-09T10:00:10Z"), Map.of()
            );
            provider.storeManifest(loc, meta);
            assertThat(provider.loadManifest(loc)).contains(meta);

            provider.delete(loc);
            assertThat(provider.exists(loc)).isFalse();
            assertThat(provider.loadManifest(loc)).isEmpty();
        }
    }
}
