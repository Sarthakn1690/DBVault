package com.dbvault.core.spi;

import com.dbvault.core.domain.BackupRequest;
import com.dbvault.core.domain.BackupResult;

/**
 * Independent backup orchestration contract.
 */
public interface BackupOrchestrator {

    BackupResult executeBackup(BackupRequest request);
}
