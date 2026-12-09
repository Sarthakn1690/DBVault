package com.dbvault.persistence;

import com.dbvault.core.domain.ExecutionRecord;
import com.dbvault.core.domain.ExecutionStatus;
import com.dbvault.core.domain.ExecutionType;
import com.dbvault.core.exception.MetadataPersistenceException;
import com.dbvault.core.spi.ExecutionHistoryRepository;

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
import java.util.Objects;

/**
 * H2-backed {@link ExecutionHistoryRepository} storing operational audit records.
 */
public final class H2ExecutionHistoryRepository implements ExecutionHistoryRepository {

    private final DataSource dataSource;

    public H2ExecutionHistoryRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
    }

    @Override
    public void save(ExecutionRecord record) {
        Objects.requireNonNull(record, "record must not be null");
        String sql = """
                MERGE INTO execution_history (
                    execution_id, execution_type, target_name, backup_id, status,
                    started_at, finished_at, message, error_details
                ) KEY (execution_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, record.executionId());
            ps.setString(2, record.executionType().name());
            ps.setString(3, record.targetName());
            if (record.backupId() != null) {
                ps.setString(4, record.backupId());
            } else {
                ps.setNull(4, Types.VARCHAR);
            }
            ps.setString(5, record.status().name());
            ps.setObject(6, toUtcOffset(record.startedAt()));
            if (record.finishedAt() != null) {
                ps.setObject(7, toUtcOffset(record.finishedAt()));
            } else {
                ps.setNull(7, Types.TIMESTAMP_WITH_TIMEZONE);
            }
            ps.setString(8, truncateMessage(record.message()));
            if (record.errorDetails() != null) {
                ps.setString(9, record.errorDetails());
            } else {
                ps.setNull(9, Types.CLOB);
            }
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new MetadataPersistenceException("Failed to persist execution record " + record.executionId(), ex);
        }
    }

    @Override
    public List<ExecutionRecord> findRecent(int limit) {
        int safeLimit = Math.max(1, limit);
        String sql = "SELECT * FROM execution_history ORDER BY started_at DESC LIMIT ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, safeLimit);
            return readList(ps);
        } catch (SQLException ex) {
            throw new MetadataPersistenceException("Failed to query recent execution history", ex);
        }
    }

    @Override
    public List<ExecutionRecord> findByTarget(String targetName, int limit) {
        Objects.requireNonNull(targetName, "targetName must not be null");
        int safeLimit = Math.max(1, limit);
        String sql = "SELECT * FROM execution_history WHERE target_name = ? ORDER BY started_at DESC LIMIT ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, targetName);
            ps.setInt(2, safeLimit);
            return readList(ps);
        } catch (SQLException ex) {
            throw new MetadataPersistenceException("Failed to query execution history for target " + targetName, ex);
        }
    }

    private List<ExecutionRecord> readList(PreparedStatement ps) throws SQLException {
        List<ExecutionRecord> records = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                OffsetDateTime started = rs.getObject("started_at", OffsetDateTime.class);
                OffsetDateTime finished = rs.getObject("finished_at", OffsetDateTime.class);
                records.add(new ExecutionRecord(
                        rs.getString("execution_id"),
                        ExecutionType.valueOf(rs.getString("execution_type")),
                        rs.getString("target_name"),
                        rs.getString("backup_id"),
                        ExecutionStatus.valueOf(rs.getString("status")),
                        started.toInstant(),
                        finished != null ? finished.toInstant() : null,
                        rs.getString("message"),
                        rs.getString("error_details")
                ));
            }
        }
        return List.copyOf(records);
    }

    private static OffsetDateTime toUtcOffset(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static String truncateMessage(String message) {
        if (message == null || message.length() <= 1024) {
            return message;
        }
        return message.substring(0, 1024);
    }
}
