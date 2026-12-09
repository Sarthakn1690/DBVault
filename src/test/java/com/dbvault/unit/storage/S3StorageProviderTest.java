package com.dbvault.unit.storage;

import com.dbvault.adapters.storage.s3.S3StorageProvider;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.StorageException;
import com.dbvault.persistence.BackupManifestJsonSerializer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.model.UploadPartResponse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class S3StorageProviderTest {

    @Test
    void usesSinglePutObjectForSmallArtifactsAndHandlesExistsLoadDelete() throws Exception {
        S3Client s3 = mock(S3Client.class);
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().eTag("etag-1").build());

        S3StorageProvider provider = new S3StorageProvider(
                s3, "dbvault-bucket", "prod/backups", 1024, new BackupManifestJsonSerializer()
        );

        byte[] small = "small-dump".getBytes(StandardCharsets.UTF_8);
        StorageLocation loc = provider.store("orders/b1.sql.gz", new ByteArrayInputStream(small), small.length);

        assertThat(loc).isEqualTo(new StorageLocation(StorageType.S3, "dbvault-bucket", "prod/backups/orders/b1.sql.gz"));

        ArgumentCaptor<PutObjectRequest> putCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3).putObject(putCaptor.capture(), any(RequestBody.class));
        assertThat(putCaptor.getValue().bucket()).isEqualTo("dbvault-bucket");
        assertThat(putCaptor.getValue().key()).isEqualTo("prod/backups/orders/b1.sql.gz");

        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(NoSuchKeyException.builder().message("not found").build());
        assertThat(provider.exists(loc)).isFalse();

        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(
                new ResponseInputStream<>(
                        GetObjectResponse.builder().build(),
                        AbortableInputStream.create(new ByteArrayInputStream(small))
                )
        );
        try (var loaded = provider.load(loc)) {
            assertThat(loaded.readAllBytes()).isEqualTo(small);
        }

        provider.delete(loc);
        ArgumentCaptor<DeleteObjectRequest> delCaptor = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3, times(2)).deleteObject(delCaptor.capture());
        assertThat(delCaptor.getAllValues())
                .extracting(DeleteObjectRequest::key)
                .containsExactly("prod/backups/orders/b1.sql.gz", "prod/backups/orders/b1.sql.gz.meta.json");
    }

    @Test
    void usesMultipartUploadForLargeStreamsAndCompletesAllParts() {
        S3Client s3 = mock(S3Client.class);
        when(s3.createMultipartUpload(any(CreateMultipartUploadRequest.class)))
                .thenReturn(CreateMultipartUploadResponse.builder().uploadId("upload-123").build());
        when(s3.uploadPart(any(UploadPartRequest.class), any(RequestBody.class)))
                .thenReturn(UploadPartResponse.builder().eTag("part-etag").build());
        when(s3.completeMultipartUpload(any(CompleteMultipartUploadRequest.class)))
                .thenReturn(CompleteMultipartUploadResponse.builder().build());

        // Use 100-byte part threshold for fast unit verification of 3-part upload (250 bytes)
        S3StorageProvider provider = new S3StorageProvider(
                s3, "dbvault-bucket", "", 100, new BackupManifestJsonSerializer()
        );
        byte[] large = new byte[250];
        StorageLocation loc = provider.store("pg/b2.dump.gz", new ByteArrayInputStream(large), large.length);

        assertThat(loc.objectKey()).isEqualTo("pg/b2.dump.gz");
        verify(s3, times(3)).uploadPart(any(UploadPartRequest.class), any(RequestBody.class));

        ArgumentCaptor<CompleteMultipartUploadRequest> completeCaptor =
                ArgumentCaptor.forClass(CompleteMultipartUploadRequest.class);
        verify(s3).completeMultipartUpload(completeCaptor.capture());
        assertThat(completeCaptor.getValue().multipartUpload().parts()).hasSize(3);
    }

    @Test
    void abortsMultipartUploadWhenPartUploadFails() {
        S3Client s3 = mock(S3Client.class);
        when(s3.createMultipartUpload(any(CreateMultipartUploadRequest.class)))
                .thenReturn(CreateMultipartUploadResponse.builder().uploadId("upload-abort-1").build());
        when(s3.uploadPart(any(UploadPartRequest.class), any(RequestBody.class)))
                .thenReturn(UploadPartResponse.builder().eTag("etag-1").build())
                .thenThrow(S3Exception.builder().message("Network failure").statusCode(500).build());

        S3StorageProvider provider = new S3StorageProvider(
                s3, "dbvault-bucket", "dbvault", 100, new BackupManifestJsonSerializer()
        );

        assertThatThrownBy(() -> provider.store("mongo/b3.archive.gz", new ByteArrayInputStream(new byte[250]), 250))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("Failed to upload backup artifact");

        ArgumentCaptor<AbortMultipartUploadRequest> abortCaptor =
                ArgumentCaptor.forClass(AbortMultipartUploadRequest.class);
        verify(s3).abortMultipartUpload(abortCaptor.capture());
        assertThat(abortCaptor.getValue().uploadId()).isEqualTo("upload-abort-1");
        assertThat(abortCaptor.getValue().key()).isEqualTo("dbvault/mongo/b3.archive.gz");
    }

    @Test
    void storesAndLoadsJsonManifestFromS3() {
        S3Client s3 = mock(S3Client.class);
        BackupManifestJsonSerializer serializer = new BackupManifestJsonSerializer();
        S3StorageProvider provider = new S3StorageProvider(s3, "dbvault-bucket", "dbvault", 1024, serializer);

        StorageLocation loc = new StorageLocation(StorageType.S3, "dbvault-bucket", "dbvault/orders/b1.sql.gz");
        BackupMetadata meta = new BackupMetadata(
                "b1", "orders", DatabaseType.MYSQL, "orders", BackupFormat.SQL_PLAIN, true,
                100, 50, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                loc, BackupStatus.VERIFIED, Instant.parse("2026-12-09T10:00:00Z"),
                Instant.parse("2026-12-09T10:00:01Z"), Map.of()
        );

        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());
        provider.storeManifest(loc, meta);

        byte[] jsonBytes = serializer.toJson(meta).getBytes(StandardCharsets.UTF_8);
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(
                new ResponseInputStream<>(
                        GetObjectResponse.builder().build(),
                        AbortableInputStream.create(new ByteArrayInputStream(jsonBytes))
                )
        );
        assertThat(provider.loadManifest(loc)).contains(meta);

        // Missing manifest returns Optional.empty()
        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(NoSuchKeyException.builder().message("404").build());
        assertThat(provider.loadManifest(loc)).isEmpty();
    }
}
