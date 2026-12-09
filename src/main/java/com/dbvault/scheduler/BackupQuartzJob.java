package com.dbvault.scheduler;

import com.dbvault.core.domain.BackupRequest;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.RetentionPolicy;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.ConfigurationException;
import com.dbvault.core.exception.IntegrityVerificationException;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.PersistJobDataAfterExecution;
import org.quartz.SchedulerException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * Quartz job executing scheduled database backups with overlap prevention
 * ({@link DisallowConcurrentExecution}), bounded transient-failure retries, and retention enforcement.
 */
@DisallowConcurrentExecution
@PersistJobDataAfterExecution
public final class BackupQuartzJob implements Job {

    private static final Logger log = LoggerFactory.getLogger(BackupQuartzJob.class);

    public static final String KEY_TARGET_NAME = "targetName";
    public static final String KEY_MAX_RETRIES = "maxRetries";
    public static final String KEY_RETRY_BACKOFF_SECONDS = "retryBackoffSeconds";
    public static final String KEY_RETENTION_MAX_BACKUPS = "retentionMaxBackups";
    public static final String KEY_RETENTION_MAX_AGE_DAYS = "retentionMaxAgeDays";

    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        JobDataMap data = context.getMergedJobDataMap();
        String targetName = data.getString(KEY_TARGET_NAME);
        int maxRetries = data.containsKey(KEY_MAX_RETRIES) ? data.getInt(KEY_MAX_RETRIES) : 0;
        long backoffSeconds = data.containsKey(KEY_RETRY_BACKOFF_SECONDS) ? data.getLong(KEY_RETRY_BACKOFF_SECONDS) : 0L;

        SchedulerRuntimeContext runtime;
        try {
            Object raw = context.getScheduler().getContext().get(SchedulerRuntimeContext.CONTEXT_KEY);
            if (!(raw instanceof SchedulerRuntimeContext ctx)) {
                throw new JobExecutionException("SchedulerRuntimeContext missing from Quartz SchedulerContext");
            }
            runtime = ctx;
        } catch (SchedulerException ex) {
            throw new JobExecutionException("Failed to access Quartz SchedulerContext", ex);
        }

        if (!runtime.config().getDatabases().containsKey(targetName)) {
            throw new JobExecutionException("Scheduled target '" + targetName + "' not found in configuration");
        }

        DatabaseTarget target = runtime.config().toDatabaseTarget(targetName);
        StorageType storageType = runtime.config().getStorage().getDefaultProvider();
        BackupRequest request = new BackupRequest(target, null, true, storageType, Map.of());

        Exception lastFailure = null;
        int maxAttempts = Math.max(1, maxRetries + 1);

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                log.info("Executing scheduled backup for target '{}' (attempt {}/{})",
                        targetName, attempt, maxAttempts);
                runtime.backupOrchestrator().executeBackup(request);

                RetentionPolicy policy = resolveRetentionPolicy(data, runtime);
                if (policy != null && !policy.isDisabled()) {
                    runtime.retentionService().applyRetention(targetName, policy);
                }
                return;
            } catch (Exception ex) {
                lastFailure = ex;
                if (!isRetryable(ex) || attempt >= maxAttempts) {
                    break;
                }
                log.warn("Scheduled backup attempt {}/{} failed for '{}': {}. Retrying in {}s",
                        attempt, maxAttempts, targetName, ex.getMessage(), backoffSeconds);
                if (backoffSeconds > 0) {
                    try {
                        Thread.sleep(backoffSeconds * 1000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new JobExecutionException("Scheduled backup retry interrupted for " + targetName, ie);
                    }
                }
            }
        }

        throw new JobExecutionException(
                "Scheduled backup failed for target '" + targetName + "' after " + maxAttempts + " attempt(s)",
                lastFailure
        );
    }

    static boolean isRetryable(Exception ex) {
        if (ex instanceof ConfigurationException || ex instanceof IntegrityVerificationException) {
            return false;
        }
        String msg = ex.getMessage();
        return msg == null || !msg.contains("already in progress");
    }

    private static RetentionPolicy resolveRetentionPolicy(JobDataMap data, SchedulerRuntimeContext runtime) {
        Integer maxBackups = data.containsKey(KEY_RETENTION_MAX_BACKUPS)
                ? data.getInt(KEY_RETENTION_MAX_BACKUPS)
                : null;
        Integer maxAgeDays = data.containsKey(KEY_RETENTION_MAX_AGE_DAYS)
                ? data.getInt(KEY_RETENTION_MAX_AGE_DAYS)
                : null;
        if (maxBackups != null || maxAgeDays != null) {
            return new RetentionPolicy(maxBackups, maxAgeDays);
        }
        return runtime.config().getRetention().toDomain();
    }
}
