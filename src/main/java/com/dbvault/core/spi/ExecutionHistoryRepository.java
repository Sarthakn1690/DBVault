package com.dbvault.core.spi;

import com.dbvault.core.domain.ExecutionRecord;

import java.util.List;

/**
 * Audit repository for backup, restore, verification, and retention executions backed by embedded H2.
 */
public interface ExecutionHistoryRepository {

    void save(ExecutionRecord record);

    List<ExecutionRecord> findRecent(int limit);

    List<ExecutionRecord> findByTarget(String targetName, int limit);
}
