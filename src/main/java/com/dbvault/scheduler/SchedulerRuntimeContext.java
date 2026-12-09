package com.dbvault.scheduler;

import com.dbvault.config.DbVaultConfig;
import com.dbvault.core.orchestration.RetentionService;
import com.dbvault.core.spi.BackupOrchestrator;

import java.util.Objects;

/**
 * Runtime dependencies injected into Quartz {@code SchedulerContext} for {@link BackupQuartzJob}.
 */
public record SchedulerRuntimeContext(
        DbVaultConfig config,
        BackupOrchestrator backupOrchestrator,
        RetentionService retentionService
) {
    public static final String CONTEXT_KEY = "dbvault.scheduler.runtime";

    public SchedulerRuntimeContext {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(backupOrchestrator, "backupOrchestrator must not be null");
        Objects.requireNonNull(retentionService, "retentionService must not be null");
    }
}
