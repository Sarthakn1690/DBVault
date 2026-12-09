package com.dbvault.persistence;

import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.MetadataPersistenceException;
import com.dbvault.core.spi.MetadataRepository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * H2-backed {@link MetadataRepository} serving as DBVault's single authoritative metadata store.
 */
public final class H2MetadataRepository implements MetadataRepository {

    private final DataSource dataSource;
    private final BackupManifestJsonSerializer serializer;

    public H2MetadataRepository(DataSource dataSource) {
        this(dataSource, new BackupManifestJsonSerializer());
    }

    public H2MetadataRepository(DataSource dataSource, BackupManifestJsonSerializer serializer) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
        this.serializer = Objects.requireNonNull(serializer, "serializer must not be null");
    }

    @Override
    public void save(BackupMetadata metadata) {
        Objects.requireNonNull(metadata, "metadata must not be null");
        String sql = """
                MERGE INTO backups (
                    backup_id, target_name, database_type, database_name, format, compressed,
                    raw_size_bytes, stored_size_bytes, sha256_checksum,
                    storage_type, storage_bucket_or_root, storage_object_key,
                    status, created_at, completed_at, engine_metadata_json
                ) KEY (backup_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, metadata.backupId());
            ps.setString(2, metadata.targetName());
            ps.setString(3, metadata.databaseType().name());
            ps.setString(4, metadata.databaseName());
            ps.setString(5, metadata.format().name());
            ps.setBoolean(6, metadata.compressed());
            ps.setLong(7, metadata.rawSizeBytes());
            ps.setLong(8, metadata.storedSizeBytes());
            ps.setString(9, metadata.sha256Checksum());
            ps.setString(10, metadata.storageLocation().type().name());
            ps.setString(11, metadata.storageLocation().bucketOrRoot());
            ps.setString(12, metadata.storageLocation().objectKey());
            ps.setString(13, metadata.status().name());
            ps.setObject(14, toUtcOffset(metadata.createdAt()));
            if (metadata.completedAt() != null) {
                ps.setObject(15, toUtcOffset(metadata.completedAt()));
            } else {
                ps.setNull(15, Types.TIMESTAMP_WITH_TIMEZONE);
            }
            ps.setString(16, serializer.serializeMap(metadata.engineMetadata()));
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new MetadataPersistenceException("Failed to persist backup metadata " + metadata.backupId(), ex);
        }
    }

    @Override
    public void updateStatus(String backupId, BackupStatus status) {
        Objects.requireNonNull(backupId, "backupId must not be null");
        Objects.requireNonNull(status, "status must not be null");
        String sql = "UPDATE backups SET status = ? WHERE backup_id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status.name());
            ps.setString(2, backupId);
            int updated = ps.executeUpdate();
            if (updated == 0) {
                throw new MetadataPersistenceException("Backup metadata not found for id: " + backupId);
            }
        } catch (SQLException ex) {
            throw new MetadataPersistenceException("Failed to update status for backup " + backupId, ex);
        }
    }

    @Override
    public Optional<BackupMetadata> findById(String backupId) {
        Objects.requireNonNull(backupId, "backupId must not be null");
        String sql = "SELECT * FROM backups WHERE backup_id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, backupId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new MetadataPersistenceException("Failed to query backup " + backupId, ex);
        }
    }

    @Override
    public List<BackupMetadata> findByTarget(String targetName) {
        Objects.requireNonNull(targetName, "targetName must not be null");
        String sql = "SELECT * FROM backups WHERE target_name = ? ORDER BY created_at DESC";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, targetName);
            return readList(ps);
        } catch (SQLException ex) {
            throw new MetadataPersistenceException("Failed to list backups for target " + targetName, ex);
        }
    }

    @Override
    public List<BackupMetadata> findAll() {
        String sql = "SELECT * FROM backups ORDER BY created_at DESC";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            return readList(ps);
        } catch (SQLException ex) {
            throw new MetadataPersistenceException("Failed to list all backups", ex);
        }
    }

    @Override
    public void deleteById(String backupId) {
        Objects.requireNonNull(backupId, "backupId must not be null");
        String sql = "DELETE FROM backups WHERE backup_id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, backupId);
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new MetadataPersistenceException("Failed to delete backup metadata " + backupId, ex);
        }
    }

    private List<BackupMetadata> readList(PreparedStatement ps) throws SQLException {
        List<BackupMetadata> results = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                results.add(mapRow(rs));
            }
        }
        return List.copyOf(results);
    }

    private BackupMetadata mapRow(ResultSet rs) throws SQLException {
        OffsetDateTime created = rs.getObject("created_at", OffsetDateTime.class);
        OffsetDateTime completed = rs.getObject("completed_at", OffsetDateTime.class);
        Map<String, String> engineMeta = serializer.deserializeMap(rs.getString("engine_metadata_json"));

        return new BackupMetadata(
                rs.getString("backup_id"),
                rs.getString("target_name"),
                DatabaseType.valueOf(rs.getString("database_type")),
                rs.getString("database_name"),
                BackupFormat.valueOf(rs.getString("format")),
                rs.getBoolean("compressed"),
                rs.getLong("raw_size_bytes"),
                rs.getLong("stored_size_bytes"),
                rs.getString("sha256_checksum"),
                new StorageLocation(
                        StorageType.valueOf(rs.getString("storage_type")),
                        rs.getString("storage_bucket_or_root"),
                        rs.getString("storage_object_key")
                ),
                BackupStatus.valueOf(rs.getString("status")),
                created.toInstant(),
                completed != null ? completed.toInstant() : null,
                engineMeta
        );
    }

    private static OffsetDateTime toUtcOffset(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
