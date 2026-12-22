package com.dbvault.adapters.storage.s3;

import com.dbvault.config.DbVaultConfig;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.StorageException;
import com.dbvault.core.spi.StorageProvider;
import com.dbvault.persistence.BackupManifestJsonSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.model.UploadPartResponse;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * AWS S3 {@link StorageProvider} built on AWS SDK v2.
 * Uses single {@code PutObject} for smaller backups and streaming multipart uploads with
 * automatic {@code AbortMultipartUpload} cleanup for large backups.
 */
public final class S3StorageProvider implements StorageProvider, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(S3StorageProvider.class);
    public static final int DEFAULT_PART_SIZE_BYTES = 8 * 1024 * 1024; // 8 MiB (>= S3 5 MiB minimum)
    private static final String MANIFEST_SUFFIX = ".meta.json";

    private final S3Client s3Client;
    private final boolean ownsClient;
    private final String bucket;
    private final String prefix;
    private final int partSizeBytes;
    private final BackupManifestJsonSerializer serializer;

    public S3StorageProvider(DbVaultConfig.S3StorageConfig config) {
        this(buildClient(config), true, config.getBucket(), config.getPrefix(),
                DEFAULT_PART_SIZE_BYTES, new BackupManifestJsonSerializer());
    }

    public S3StorageProvider(
            S3Client s3Client,
            String bucket,
            String prefix,
            int partSizeBytes,
            BackupManifestJsonSerializer serializer
    ) {
        this(s3Client, false, bucket, prefix, partSizeBytes, serializer);
    }

    private S3StorageProvider(
            S3Client s3Client,
            boolean ownsClient,
            String bucket,
            String prefix,
            int partSizeBytes,
            BackupManifestJsonSerializer serializer
    ) {
        this.s3Client = Objects.requireNonNull(s3Client, "s3Client must not be null");
        this.ownsClient = ownsClient;
        if (bucket == null || bucket.isBlank()) {
            throw new StorageException("S3 bucket must not be blank");
        }
        this.bucket = bucket.trim();
        this.prefix = normalizePrefix(prefix);
        if (partSizeBytes <= 0) {
            throw new IllegalArgumentException("partSizeBytes must be positive");
        }
        this.partSizeBytes = partSizeBytes;
        this.serializer = Objects.requireNonNull(serializer, "serializer must not be null");
    }

    @Override
    public StorageType supportedType() {
        return StorageType.S3;
    }

    @Override
    public StorageLocation store(String objectKey, InputStream dataStream, long contentLengthHint) {
        Objects.requireNonNull(dataStream, "dataStream must not be null");
        String fullKey = buildFullKey(objectKey);

        try {
            byte[] firstChunk = readUpTo(dataStream, partSizeBytes);
            if (firstChunk.length < partSizeBytes) {
                s3Client.putObject(
                        PutObjectRequest.builder()
                                .bucket(bucket)
                                .key(fullKey)
                                .contentLength((long) firstChunk.length)
                                .build(),
                        RequestBody.fromBytes(firstChunk)
                );
            } else {
                // Peek if there is more data beyond the first chunk; if empty, single PutObject suffices.
                byte[] secondChunk = readUpTo(dataStream, partSizeBytes);
                if (secondChunk.length == 0) {
                    s3Client.putObject(
                            PutObjectRequest.builder()
                                    .bucket(bucket)
                                    .key(fullKey)
                                    .contentLength((long) firstChunk.length)
                                    .build(),
                            RequestBody.fromBytes(firstChunk)
                    );
                } else {
                    uploadMultipart(fullKey, firstChunk, secondChunk, dataStream);
                }
            }
            return new StorageLocation(StorageType.S3, bucket, fullKey);
        } catch (StorageException ex) {
            throw ex;
        } catch (IOException | SdkException ex) {
            throw new StorageException("Failed to upload backup artifact to s3://" + bucket + "/" + fullKey, ex);
        }
    }

    @Override
    public InputStream load(StorageLocation location) {
        validateLocation(location);
        try {
            return s3Client.getObject(GetObjectRequest.builder()
                    .bucket(location.bucketOrRoot())
                    .key(location.objectKey())
                    .build());
        } catch (NoSuchKeyException ex) {
            throw new StorageException("S3 backup artifact not found: s3://" + location.bucketOrRoot() + "/" + location.objectKey(), ex);
        } catch (SdkException ex) {
            throw new StorageException("Failed to download S3 backup artifact: " + location.objectKey(), ex);
        }
    }

    @Override
    public void delete(StorageLocation location) {
        validateLocation(location);
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(location.bucketOrRoot())
                    .key(location.objectKey())
                    .build());
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(location.bucketOrRoot())
                    .key(location.objectKey() + MANIFEST_SUFFIX)
                    .build());
        } catch (SdkException ex) {
            throw new StorageException("Failed to delete S3 backup artifact: " + location.objectKey(), ex);
        }
    }

    @Override
    public boolean exists(StorageLocation location) {
        validateLocation(location);
        try {
            s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(location.bucketOrRoot())
                    .key(location.objectKey())
                    .build());
            return true;
        } catch (NoSuchKeyException ex) {
            return false;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }
            throw new StorageException("Failed to check existence of S3 object: " + location.objectKey(), ex);
        } catch (SdkException ex) {
            throw new StorageException("Failed to check existence of S3 object: " + location.objectKey(), ex);
        }
    }

    @Override
    public void storeManifest(StorageLocation backupLocation, BackupMetadata metadata) {
        validateLocation(backupLocation);
        Objects.requireNonNull(metadata, "metadata must not be null");
        byte[] jsonBytes = serializer.toJson(metadata).getBytes(StandardCharsets.UTF_8);
        String manifestKey = backupLocation.objectKey() + MANIFEST_SUFFIX;
        try {
            s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(backupLocation.bucketOrRoot())
                            .key(manifestKey)
                            .contentType("application/json")
                            .contentLength((long) jsonBytes.length)
                            .build(),
                    RequestBody.fromBytes(jsonBytes)
            );
        } catch (SdkException ex) {
            throw new StorageException("Failed to upload backup manifest to s3://" + backupLocation.bucketOrRoot() + "/" + manifestKey, ex);
        }
    }

    @Override
    public Optional<BackupMetadata> loadManifest(StorageLocation backupLocation) {
        validateLocation(backupLocation);
        String manifestKey = backupLocation.objectKey() + MANIFEST_SUFFIX;
        try (InputStream in = s3Client.getObject(GetObjectRequest.builder()
                .bucket(backupLocation.bucketOrRoot())
                .key(manifestKey)
                .build())) {
            return Optional.of(serializer.fromStream(in));
        } catch (NoSuchKeyException ex) {
            return Optional.empty();
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return Optional.empty();
            }
            throw new StorageException("Failed to load S3 backup manifest: " + manifestKey, ex);
        } catch (IOException | SdkException ex) {
            throw new StorageException("Failed to load S3 backup manifest: " + manifestKey, ex);
        }
    }

    @Override
    public void close() {
        if (ownsClient) {
            s3Client.close();
        }
    }

    private void uploadMultipart(
            String fullKey,
            byte[] firstChunk,
            byte[] secondChunk,
            InputStream remainingStream
    ) throws IOException {
        String uploadId = s3Client.createMultipartUpload(CreateMultipartUploadRequest.builder()
                .bucket(bucket)
                .key(fullKey)
                .build()).uploadId();

        List<CompletedPart> completedParts = new ArrayList<>();
        try {
            int partNumber = 1;
            completedParts.add(uploadSinglePart(fullKey, uploadId, partNumber++, firstChunk));
            completedParts.add(uploadSinglePart(fullKey, uploadId, partNumber++, secondChunk));

            byte[] nextChunk = readUpTo(remainingStream, partSizeBytes);
                while (nextChunk.length > 0) {
            completedParts.add(uploadSinglePart(fullKey, uploadId, partNumber++, nextChunk));
            nextChunk = readUpTo(remainingStream, partSizeBytes);
                }

            s3Client.completeMultipartUpload(CompleteMultipartUploadRequest.builder()
                    .bucket(bucket)
                    .key(fullKey)
                    .uploadId(uploadId)
                    .multipartUpload(CompletedMultipartUpload.builder().parts(completedParts).build())
                    .build());
        } catch (Exception ex) {
            abortMultipartQuietly(fullKey, uploadId);
            if (ex instanceof IOException ioEx) {
                throw ioEx;
            }
            if (ex instanceof SdkException sdkEx) {
                throw sdkEx;
            }
            throw new StorageException("Multipart upload failed for " + fullKey, ex);
        }
    }

    private CompletedPart uploadSinglePart(String fullKey, String uploadId, int partNumber, byte[] data) {
        UploadPartResponse response = s3Client.uploadPart(
                UploadPartRequest.builder()
                        .bucket(bucket)
                        .key(fullKey)
                        .uploadId(uploadId)
                        .partNumber(partNumber)
                        .contentLength((long) data.length)
                        .build(),
                RequestBody.fromBytes(data)
        );
        return CompletedPart.builder()
                .partNumber(partNumber)
                .eTag(response.eTag())
                .build();
    }

    private void abortMultipartQuietly(String fullKey, String uploadId) {
        try {
            s3Client.abortMultipartUpload(AbortMultipartUploadRequest.builder()
                    .bucket(bucket)
                    .key(fullKey)
                    .uploadId(uploadId)
                    .build());
        } catch (Exception abortEx) {
            log.warn("Failed to abort S3 multipart upload {} for key {}: {}", uploadId, fullKey, abortEx.getMessage());
        }
    }

    private static byte[] readUpTo(InputStream stream, int maxBytes) throws IOException {
        byte[] buffer = new byte[maxBytes];
        int offset = 0;
        while (offset < maxBytes) {
            int read = stream.read(buffer, offset, maxBytes - offset);
            if (read == -1) {
                break;
            }
            offset += read;
        }
        return offset == maxBytes ? buffer : Arrays.copyOf(buffer, offset);
    }

    private String buildFullKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new StorageException("Storage object key must not be blank");
        }
        String cleanKey = objectKey.trim().replace('\\', '/');
        while (cleanKey.startsWith("/")) {
            cleanKey = cleanKey.substring(1);
        }
        if (prefix.isEmpty()) {
            return cleanKey;
        }
        return prefix + "/" + cleanKey;
    }

    private static String normalizePrefix(String rawPrefix) {
        if (rawPrefix == null || rawPrefix.isBlank()) {
            return "";
        }
        String clean = rawPrefix.trim().replace('\\', '/');
        while (clean.startsWith("/")) {
            clean = clean.substring(1);
        }
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        return clean;
    }

    private static void validateLocation(StorageLocation location) {
        Objects.requireNonNull(location, "location must not be null");
        if (location.type() != StorageType.S3) {
            throw new StorageException("S3StorageProvider cannot access location of type " + location.type());
        }
    }

    private static S3Client buildClient(DbVaultConfig.S3StorageConfig config) {
        Objects.requireNonNull(config, "S3 storage config must not be null");
        if (config.getRegion() == null || config.getRegion().isBlank()) {
            throw new StorageException("S3 region must not be blank");
        }

        AwsCredentialsProvider credentialsProvider;
        if (config.getAccessKeyId() != null && !config.getAccessKeyId().isBlank()
                && config.getSecretAccessKey() != null && !config.getSecretAccessKey().isBlank()) {
            credentialsProvider = StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(config.getAccessKeyId().trim(), config.getSecretAccessKey())
            );
        } else {
            credentialsProvider = DefaultCredentialsProvider.create();
        }

        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(config.getRegion().trim()))
                .credentialsProvider(credentialsProvider)
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(config.isPathStyleAccess())
                        .build());

        if (config.getEndpointOverride() != null && !config.getEndpointOverride().isBlank()) {
            builder.endpointOverride(URI.create(config.getEndpointOverride().trim()));
        }
        return builder.build();
    }
}
