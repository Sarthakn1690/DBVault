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
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * AWS S3 StorageProvider built on AWS SDK v2.
 *
 * Uses a single PutObject for small backups and disk-backed multipart
 * uploads for large backups. Multipart parts are staged in temporary
 * files to avoid allocating large byte arrays on the JVM heap.
 */
public final class S3StorageProvider implements StorageProvider, AutoCloseable {

    private static final Logger log =
            LoggerFactory.getLogger(S3StorageProvider.class);

    public static final int DEFAULT_PART_SIZE_BYTES = 8 * 1024 * 1024;

    private static final int MIN_PART_SIZE_BYTES = 5 * 1024 * 1024;
    private static final int MAX_MULTIPART_PARTS = 10_000;

    private static final long MAX_OBJECT_SIZE_BYTES =
            5L * 1024 * 1024 * 1024 * 1024;

    private static final int TEMP_COPY_BUFFER_SIZE = 64 * 1024;

    private static final String MANIFEST_SUFFIX = ".meta.json";

    private final S3Client s3Client;
    private final boolean ownsClient;
    private final String bucket;
    private final String prefix;
    private final int partSizeBytes;
    private final BackupManifestJsonSerializer serializer;

    public S3StorageProvider(DbVaultConfig.S3StorageConfig config) {
        this(
                buildClient(config),
                true,
                config.getBucket(),
                config.getPrefix(),
                DEFAULT_PART_SIZE_BYTES,
                new BackupManifestJsonSerializer()
        );
    }

    public S3StorageProvider(
            S3Client s3Client,
            String bucket,
            String prefix,
            int partSizeBytes,
            BackupManifestJsonSerializer serializer
    ) {
        this(
                s3Client,
                false,
                bucket,
                prefix,
                partSizeBytes,
                serializer
        );
    }

    private S3StorageProvider(
            S3Client s3Client,
            boolean ownsClient,
            String bucket,
            String prefix,
            int partSizeBytes,
            BackupManifestJsonSerializer serializer
    ) {
        this.s3Client = Objects.requireNonNull(
                s3Client,
                "s3Client must not be null"
        );

        this.ownsClient = ownsClient;

        if (bucket == null || bucket.isBlank()) {
            throw new StorageException("S3 bucket must not be blank");
        }

        this.bucket = bucket.trim();
        this.prefix = normalizePrefix(prefix);

        if (partSizeBytes <= 0) {
            throw new IllegalArgumentException(
                    "partSizeBytes must be positive"
            );
        }

        // Production configuration must respect S3's minimum multipart
        // part size. The public constructor intentionally permits smaller
        // values for unit tests.
        if (ownsClient && partSizeBytes < MIN_PART_SIZE_BYTES) {
            throw new IllegalArgumentException(
                    "Production S3 multipart part size must be at least 5 MiB"
            );
        }

        this.partSizeBytes = partSizeBytes;

        this.serializer = Objects.requireNonNull(
                serializer,
                "serializer must not be null"
        );
    }

    @Override
    public StorageType supportedType() {
        return StorageType.S3;
    }

    @Override
    public StorageLocation store(
            String objectKey,
            InputStream dataStream,
            long contentLengthHint
    ) {
        Objects.requireNonNull(
                dataStream,
                "dataStream must not be null"
        );

        String fullKey = buildFullKey(objectKey);

        PartFile firstPart = null;
        PartFile secondPart = null;

        try {
            int effectivePartSize =
                    calculatePartSize(contentLengthHint);

            firstPart = readPartToTempFile(
                    dataStream,
                    effectivePartSize
            );

            // The complete object fits into one part.
            if (firstPart.size() < effectivePartSize) {
                putSingleObject(fullKey, firstPart);
            } else {
                secondPart = readPartToTempFile(
                        dataStream,
                        effectivePartSize
                );

                // Exactly one full part: no multipart upload is needed.
                if (secondPart.size() == 0) {
                    putSingleObject(fullKey, firstPart);
                } else {
                    uploadMultipart(
                            fullKey,
                            firstPart,
                            secondPart,
                            dataStream,
                            effectivePartSize
                    );
                }
            }

            return new StorageLocation(
                    StorageType.S3,
                    bucket,
                    fullKey
            );

        } catch (StorageException ex) {
            throw ex;
        } catch (IOException | SdkException ex) {
            throw new StorageException(
                    "Failed to upload backup artifact to s3://"
                            + bucket + "/" + fullKey,
                    ex
            );
        } finally {
            deleteTempFileQuietly(firstPart);
            deleteTempFileQuietly(secondPart);
        }
    }

    /**
     * Calculates a part size that keeps the expected upload within
     * S3's 10,000-part limit.
     *
     * Unknown or non-positive length hints use the configured part size.
     */
    private int calculatePartSize(long contentLengthHint) {
        if (contentLengthHint > MAX_OBJECT_SIZE_BYTES) {
            throw new StorageException(
                    "S3 object exceeds the maximum supported size of 5 TiB"
            );
        }

        if (contentLengthHint <= 0) {
            return partSizeBytes;
        }

        // Overflow-safe ceiling division.
        long requiredPartSize =
                1 + (contentLengthHint - 1) / MAX_MULTIPART_PARTS;

        long effectivePartSize = Math.max(
                partSizeBytes,
                requiredPartSize
        );

        if (effectivePartSize > Integer.MAX_VALUE) {
            throw new StorageException(
                    "Required S3 multipart part size exceeds "
                            + "the supported Java buffer size"
            );
        }

        return (int) effectivePartSize;
    }

    /**
     * Copies at most maxBytes from the input stream into a temporary file.
     *
     * Memory usage is bounded by TEMP_COPY_BUFFER_SIZE, independently
     * of the configured multipart part size.
     */
    private PartFile readPartToTempFile(
            InputStream input,
            int maxBytes
    ) throws IOException {

        Path tempFile = Files.createTempFile(
                "dbvault-s3-part-",
                ".tmp"
        );

        long bytesWritten = 0;

        try {
            byte[] buffer = new byte[TEMP_COPY_BUFFER_SIZE];

            try (OutputStream output = Files.newOutputStream(
                    tempFile,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING
            )) {
                while (bytesWritten < maxBytes) {
                    int bytesToRead = (int) Math.min(
                            buffer.length,
                            maxBytes - bytesWritten
                    );

                    int read = input.read(
                            buffer,
                            0,
                            bytesToRead
                    );

                    if (read == -1) {
                        break;
                    }

                    // Protect against unusual InputStreams returning zero.
                    if (read == 0) {
                        int singleByte = input.read();

                        if (singleByte == -1) {
                            break;
                        }

                        output.write(singleByte);
                        bytesWritten++;
                        continue;
                    }

                    output.write(buffer, 0, read);
                    bytesWritten += read;
                }
            }

            return new PartFile(tempFile, bytesWritten);

        } catch (IOException | RuntimeException ex) {
            deleteTempFileQuietly(tempFile);
            throw ex;
        }
    }

    private void putSingleObject(
            String fullKey,
            PartFile part
    ) {
        try {
            s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(bucket)
                            .key(fullKey)
                            .contentLength(part.size())
                            .build(),
                    RequestBody.fromFile(part.path())
            );
        } catch (SdkException ex) {
            throw new StorageException(
                    "Failed to upload S3 object: " + fullKey,
                    ex
            );
        }
    }

    private void uploadMultipart(
            String fullKey,
            PartFile firstPart,
            PartFile secondPart,
            InputStream remainingStream,
            int effectivePartSize
    ) throws IOException {

        String uploadId = s3Client.createMultipartUpload(
                CreateMultipartUploadRequest.builder()
                        .bucket(bucket)
                        .key(fullKey)
                        .build()
        ).uploadId();

        List<CompletedPart> completedParts = new ArrayList<>();

        // Tracks only files that have not yet been deleted.
        Set<Path> outstandingTempFiles = new HashSet<>();

        outstandingTempFiles.add(firstPart.path());
        outstandingTempFiles.add(secondPart.path());

        try {
            int partNumber = 1;
            long totalBytes = 0;

            PartFile currentPart = firstPart;
            PartFile pendingPart = secondPart;

            while (currentPart != null && currentPart.size() > 0) {

                if (partNumber > MAX_MULTIPART_PARTS) {
                    throw new StorageException(
                            "S3 multipart upload exceeds the maximum "
                                    + "of 10,000 parts"
                    );
                }

                if (totalBytes >
                        MAX_OBJECT_SIZE_BYTES - currentPart.size()) {
                    throw new StorageException(
                            "S3 object exceeds the maximum "
                                    + "supported size of 5 TiB"
                    );
                }

                CompletedPart completedPart = uploadSinglePart(
                        fullKey,
                        uploadId,
                        partNumber,
                        currentPart
                );

                completedParts.add(completedPart);

                totalBytes += currentPart.size();
                partNumber++;

                // Delete each uploaded part immediately to bound disk use.
                deleteTempFileQuietly(currentPart.path());
                outstandingTempFiles.remove(currentPart.path());

                currentPart = null;

                if (pendingPart != null) {
                    currentPart = pendingPart;
                    pendingPart = null;
                } else {
                    PartFile nextPart = readPartToTempFile(
                            remainingStream,
                            effectivePartSize
                    );

                    if (nextPart.size() > 0) {
                        currentPart = nextPart;
                        outstandingTempFiles.add(nextPart.path());
                    } else {
                        deleteTempFileQuietly(nextPart.path());
                    }
                }
            }

            s3Client.completeMultipartUpload(
                    CompleteMultipartUploadRequest.builder()
                            .bucket(bucket)
                            .key(fullKey)
                            .uploadId(uploadId)
                            .multipartUpload(
                                    CompletedMultipartUpload.builder()
                                            .parts(completedParts)
                                            .build()
                            )
                            .build()
            );

        } catch (Exception ex) {
            abortMultipartQuietly(fullKey, uploadId);

            if (ex instanceof IOException ioEx) {
                throw ioEx;
            }

            if (ex instanceof SdkException sdkEx) {
                throw sdkEx;
            }

            if (ex instanceof StorageException storageEx) {
                throw storageEx;
            }

            throw new StorageException(
                    "Multipart upload failed for " + fullKey,
                    ex
            );

        } finally {
            for (Path tempFile : outstandingTempFiles) {
                deleteTempFileQuietly(tempFile);
            }
        }
    }

    private CompletedPart uploadSinglePart(
            String fullKey,
            String uploadId,
            int partNumber,
            PartFile part
    ) {
        UploadPartResponse response = s3Client.uploadPart(
                UploadPartRequest.builder()
                        .bucket(bucket)
                        .key(fullKey)
                        .uploadId(uploadId)
                        .partNumber(partNumber)
                        .contentLength(part.size())
                        .build(),
                RequestBody.fromFile(part.path())
        );

        return CompletedPart.builder()
                .partNumber(partNumber)
                .eTag(response.eTag())
                .build();
    }

    private void abortMultipartQuietly(
            String fullKey,
            String uploadId
    ) {
        try {
            s3Client.abortMultipartUpload(
                    AbortMultipartUploadRequest.builder()
                            .bucket(bucket)
                            .key(fullKey)
                            .uploadId(uploadId)
                            .build()
            );
        } catch (Exception abortEx) {
            log.warn(
                    "Failed to abort S3 multipart upload {} for key {}: {}",
                    uploadId,
                    fullKey,
                    abortEx.getMessage()
            );
        }
    }

    private void deleteTempFileQuietly(PartFile part) {
        if (part != null) {
            deleteTempFileQuietly(part.path());
        }
    }

    private void deleteTempFileQuietly(Path path) {
        if (path == null) {
            return;
        }

        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.warn(
                    "Failed to delete temporary S3 part file {}: {}",
                    path,
                    ex.getMessage()
            );
        }
    }

    private record PartFile(Path path, long size) {
    }

    @Override
    public InputStream load(StorageLocation location) {
        validateLocation(location);

        try {
            return s3Client.getObject(
                    GetObjectRequest.builder()
                            .bucket(location.bucketOrRoot())
                            .key(location.objectKey())
                            .build()
            );
        } catch (NoSuchKeyException ex) {
            throw new StorageException(
                    "S3 backup artifact not found: s3://"
                            + location.bucketOrRoot()
                            + "/" + location.objectKey(),
                    ex
            );
        } catch (SdkException ex) {
            throw new StorageException(
                    "Failed to download S3 backup artifact: "
                            + location.objectKey(),
                    ex
            );
        }
    }

    @Override
    public void delete(StorageLocation location) {
        validateLocation(location);

        try {
            s3Client.deleteObject(
                    DeleteObjectRequest.builder()
                            .bucket(location.bucketOrRoot())
                            .key(location.objectKey())
                            .build()
            );

            s3Client.deleteObject(
                    DeleteObjectRequest.builder()
                            .bucket(location.bucketOrRoot())
                            .key(location.objectKey() + MANIFEST_SUFFIX)
                            .build()
            );

        } catch (SdkException ex) {
            throw new StorageException(
                    "Failed to delete S3 backup artifact: "
                            + location.objectKey(),
                    ex
            );
        }
    }

    @Override
    public boolean exists(StorageLocation location) {
        validateLocation(location);

        try {
            s3Client.headObject(
                    HeadObjectRequest.builder()
                            .bucket(location.bucketOrRoot())
                            .key(location.objectKey())
                            .build()
            );

            return true;

        } catch (NoSuchKeyException ex) {
            return false;

        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }

            throw new StorageException(
                    "Failed to check existence of S3 object: "
                            + location.objectKey(),
                    ex
            );

        } catch (SdkException ex) {
            throw new StorageException(
                    "Failed to check existence of S3 object: "
                            + location.objectKey(),
                    ex
            );
        }
    }

    @Override
    public void storeManifest(
            StorageLocation backupLocation,
            BackupMetadata metadata
    ) {
        validateLocation(backupLocation);

        Objects.requireNonNull(
                metadata,
                "metadata must not be null"
        );

        byte[] jsonBytes = serializer.toJson(metadata)
                .getBytes(StandardCharsets.UTF_8);

        String manifestKey =
                backupLocation.objectKey() + MANIFEST_SUFFIX;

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
            throw new StorageException(
                    "Failed to upload backup manifest to s3://"
                            + backupLocation.bucketOrRoot()
                            + "/" + manifestKey,
                    ex
            );
        }
    }

    @Override
    public Optional<BackupMetadata> loadManifest(
            StorageLocation backupLocation
    ) {
        validateLocation(backupLocation);

        String manifestKey =
                backupLocation.objectKey() + MANIFEST_SUFFIX;

        try (InputStream in = s3Client.getObject(
                GetObjectRequest.builder()
                        .bucket(backupLocation.bucketOrRoot())
                        .key(manifestKey)
                        .build()
        )) {
            return Optional.of(serializer.fromStream(in));

        } catch (NoSuchKeyException ex) {
            return Optional.empty();

        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return Optional.empty();
            }

            throw new StorageException(
                    "Failed to load S3 backup manifest: " + manifestKey,
                    ex
            );

        } catch (IOException | SdkException ex) {
            throw new StorageException(
                    "Failed to load S3 backup manifest: " + manifestKey,
                    ex
            );
        }
    }

    @Override
    public void close() {
        if (ownsClient) {
            s3Client.close();
        }
    }

    private String buildFullKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new StorageException(
                    "Storage object key must not be blank"
            );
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
        Objects.requireNonNull(
                location,
                "location must not be null"
        );

        if (location.type() != StorageType.S3) {
            throw new StorageException(
                    "S3StorageProvider cannot access location of type "
                            + location.type()
            );
        }
    }

    private static S3Client buildClient(
            DbVaultConfig.S3StorageConfig config
    ) {
        Objects.requireNonNull(
                config,
                "S3 storage config must not be null"
        );

        if (config.getRegion() == null
                || config.getRegion().isBlank()) {
            throw new StorageException(
                    "S3 region must not be blank"
            );
        }

        AwsCredentialsProvider credentialsProvider;

        if (config.getAccessKeyId() != null
                && !config.getAccessKeyId().isBlank()
                && config.getSecretAccessKey() != null
                && !config.getSecretAccessKey().isBlank()) {

            credentialsProvider = StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(
                            config.getAccessKeyId().trim(),
                            config.getSecretAccessKey()
                    )
            );

        } else {
            credentialsProvider = DefaultCredentialsProvider.create();
        }

        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(config.getRegion().trim()))
                .credentialsProvider(credentialsProvider)
                .serviceConfiguration(
                        S3Configuration.builder()
                                .pathStyleAccessEnabled(
                                        config.isPathStyleAccess()
                                )
                                .build()
                );

        if (config.getEndpointOverride() != null
                && !config.getEndpointOverride().isBlank()) {
            builder.endpointOverride(
                    URI.create(config.getEndpointOverride().trim())
            );
        }

        return builder.build();
    }
}
