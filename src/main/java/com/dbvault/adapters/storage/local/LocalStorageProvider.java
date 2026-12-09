package com.dbvault.adapters.storage.local;

import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.StorageException;
import com.dbvault.core.spi.StorageProvider;
import com.dbvault.persistence.BackupManifestJsonSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.Optional;

/**
 * Local filesystem {@link StorageProvider} with path-traversal protection,
 * atomic temp-file publishing, and {@code .meta.json} sidecar manifests.
 */
public final class LocalStorageProvider implements StorageProvider {

    private static final Logger log = LoggerFactory.getLogger(LocalStorageProvider.class);
    private static final int BUFFER_SIZE = 65_536;
    private static final String MANIFEST_SUFFIX = ".meta.json";

    private final Path baseDir;
    private final BackupManifestJsonSerializer serializer;

    public LocalStorageProvider(Path baseDir) {
        this(baseDir, new BackupManifestJsonSerializer());
    }

    public LocalStorageProvider(Path baseDir, BackupManifestJsonSerializer serializer) {
        Objects.requireNonNull(baseDir, "baseDir must not be null");
        this.baseDir = baseDir.toAbsolutePath().normalize();
        this.serializer = Objects.requireNonNull(serializer, "serializer must not be null");
        try {
            Files.createDirectories(this.baseDir);
        } catch (IOException ex) {
            throw new StorageException("Failed to initialize local storage directory: " + this.baseDir, ex);
        }
    }

    @Override
    public StorageType supportedType() {
        return StorageType.LOCAL;
    }

    @Override
    public StorageLocation store(String objectKey, InputStream dataStream, long contentLengthHint) {
        Objects.requireNonNull(dataStream, "dataStream must not be null");
        String sanitizedKey = normalizeObjectKey(objectKey);
        Path targetFile = resolveSafePath(sanitizedKey);
        Path parentDir = targetFile.getParent();
        Path tempFile = null;

        try {
            Files.createDirectories(parentDir);
            tempFile = Files.createTempFile(parentDir, ".dbvault-", ".part");
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(tempFile), BUFFER_SIZE)) {
                dataStream.transferTo(out);
                out.flush();
            }
            moveAtomically(tempFile, targetFile);
            tempFile = null;
            return new StorageLocation(StorageType.LOCAL, baseDir.toString(), sanitizedKey);
        } catch (IOException ex) {
            throw new StorageException("Failed to store local backup artifact at " + sanitizedKey, ex);
        } finally {
            deleteTempQuietly(tempFile);
        }
    }

    @Override
    public InputStream load(StorageLocation location) {
        Path targetFile = resolveLocation(location);
        if (!Files.isRegularFile(targetFile)) {
            throw new StorageException("Local backup artifact not found: " + location.objectKey());
        }
        try {
            return new BufferedInputStream(Files.newInputStream(targetFile), BUFFER_SIZE);
        } catch (IOException ex) {
            throw new StorageException("Failed to open local backup artifact: " + location.objectKey(), ex);
        }
    }

    @Override
    public void delete(StorageLocation location) {
        Path targetFile = resolveLocation(location);
        Path manifestFile = resolveSafePath(location.objectKey() + MANIFEST_SUFFIX);
        try {
            Files.deleteIfExists(targetFile);
            Files.deleteIfExists(manifestFile);
        } catch (IOException ex) {
            throw new StorageException("Failed to delete local backup artifact: " + location.objectKey(), ex);
        }
    }

    @Override
    public boolean exists(StorageLocation location) {
        Path targetFile = resolveLocation(location);
        return Files.isRegularFile(targetFile);
    }

    @Override
    public void storeManifest(StorageLocation backupLocation, BackupMetadata metadata) {
        Objects.requireNonNull(metadata, "metadata must not be null");
        Path backupPath = resolveLocation(backupLocation);
        Path manifestPath = resolveSafePath(backupLocation.objectKey() + MANIFEST_SUFFIX);
        Path tempFile = null;
        try {
            Files.createDirectories(backupPath.getParent());
            tempFile = Files.createTempFile(manifestPath.getParent(), ".dbvault-meta-", ".part");
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(tempFile), BUFFER_SIZE)) {
                serializer.writeToStream(out, metadata);
                out.flush();
            }
            moveAtomically(tempFile, manifestPath);
            tempFile = null;
        } catch (IOException ex) {
            throw new StorageException("Failed to store local backup manifest for " + backupLocation.objectKey(), ex);
        } finally {
            deleteTempQuietly(tempFile);
        }
    }

    @Override
    public Optional<BackupMetadata> loadManifest(StorageLocation backupLocation) {
        resolveLocation(backupLocation);
        Path manifestPath = resolveSafePath(backupLocation.objectKey() + MANIFEST_SUFFIX);
        if (!Files.isRegularFile(manifestPath)) {
            return Optional.empty();
        }
        try (InputStream in = new BufferedInputStream(Files.newInputStream(manifestPath), BUFFER_SIZE)) {
            return Optional.of(serializer.fromStream(in));
        } catch (IOException ex) {
            throw new StorageException("Failed to read local backup manifest: " + manifestPath, ex);
        }
    }

    private Path resolveLocation(StorageLocation location) {
        Objects.requireNonNull(location, "location must not be null");
        if (location.type() != StorageType.LOCAL) {
            throw new StorageException("LocalStorageProvider cannot access location of type " + location.type());
        }
        return resolveSafePath(location.objectKey());
    }

    private Path resolveSafePath(String objectKey) {
        String normalizedKey = normalizeObjectKey(objectKey);
        Path candidate = baseDir.resolve(normalizedKey).normalize();
        if (!candidate.startsWith(baseDir) || candidate.equals(baseDir)) {
            throw new StorageException("Unsafe storage object key escapes base directory: " + objectKey);
        }
        return candidate;
    }

    private static String normalizeObjectKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new StorageException("Storage object key must not be blank");
        }
        String forward = objectKey.trim().replace('\\', '/');
        if (forward.startsWith("/") || forward.contains(":")) {
            throw new StorageException("Storage object key must be relative: " + objectKey);
        }
        Path relative = Path.of(forward);
        if (relative.isAbsolute()) {
            throw new StorageException("Storage object key must not be absolute: " + objectKey);
        }
        for (Path segment : relative) {
            if ("..".equals(segment.toString())) {
                throw new StorageException("Storage object key must not contain parent traversal '..': " + objectKey);
            }
        }
        return forward;
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            log.debug("Atomic move not supported for {} -> {}; falling back to standard replace move", source, target);
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteTempQuietly(Path tempFile) {
        if (tempFile == null) {
            return;
        }
        try {
            Files.deleteIfExists(tempFile);
        } catch (IOException ex) {
            log.warn("Failed to clean up temporary local storage file {}: {}", tempFile, ex.getMessage());
        }
    }
}
