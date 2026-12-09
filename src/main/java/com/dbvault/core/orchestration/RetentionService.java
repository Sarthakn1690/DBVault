package com.dbvault.core.orchestration;

import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.ExecutionRecord;
import com.dbvault.core.domain.ExecutionStatus;
import com.dbvault.core.domain.ExecutionType;
import com.dbvault.core.domain.RetentionPolicy;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.spi.ExecutionHistoryRepository;
import com.dbvault.core.spi.MetadataRepository;
import com.dbvault.core.spi.StorageProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Enforces configured count-based ({@code maxBackups}) and age-based ({@code maxAgeDays})
 * backup retention policies per target.
 */
public final class RetentionService {

    private static final Logger log = LoggerFactory.getLogger(RetentionService.class);

    private final MetadataRepository metadataRepository;
    private final ExecutionHistoryRepository executionHistoryRepository;
    private final Map<StorageType, StorageProvider> storageProviders;
    private final Clock clock;

    public RetentionService(
            MetadataRepository metadataRepository,
            ExecutionHistoryRepository executionHistoryRepository,
            Map<StorageType, StorageProvider> storageProviders
    ) {
        this(metadataRepository, executionHistoryRepository, storageProviders, Clock.systemUTC());
    }

    public RetentionService(
            MetadataRepository metadataRepository,
            ExecutionHistoryRepository executionHistoryRepository,
            Map<StorageType, StorageProvider> storageProviders,
            Clock clock
    ) {
        this.metadataRepository = Objects.requireNonNull(metadataRepository, "metadataRepository must not be null");
        this.executionHistoryRepository = Objects.requireNonNull(
                executionHistoryRepository, "executionHistoryRepository must not be null"
        );
        this.storageProviders = Map.copyOf(Objects.requireNonNull(storageProviders, "storageProviders must not be null"));
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public RetentionResult applyRetention(String targetName, RetentionPolicy policy) {
        Objects.requireNonNull(targetName, "targetName must not be null");
        if (policy == null || policy.isDisabled()) {
            return new RetentionResult(targetName, List.of(), List.of());
        }

        Instant now = clock.instant();
        Instant ageCutoff = policy.maxAgeDays() != null
                ? now.minus(policy.maxAgeDays(), ChronoUnit.DAYS)
                : null;

        List<BackupMetadata> candidates = metadataRepository.findByTarget(targetName).stream()
                .filter(b -> b.status() != BackupStatus.IN_PROGRESS && b.status() != BackupStatus.DELETED)
                .sorted(Comparator.comparing(BackupMetadata::createdAt).reversed())
                .toList();

        List<String> prunedIds = new ArrayList<>();
        List<String> failedIds = new ArrayList<>();

        for (int i = 0; i < candidates.size(); i++) {
            BackupMetadata backup = candidates.get(i);
            boolean exceedsCount = policy.maxBackups() != null && i >= policy.maxBackups();
            boolean exceedsAge = ageCutoff != null && backup.createdAt().isBefore(ageCutoff);
            if (!exceedsCount && !exceedsAge) {
                continue;
            }

            StorageProvider provider = storageProviders.get(backup.storageLocation().type());
            if (provider == null) {
                failedIds.add(backup.backupId());
                recordRetentionAudit(targetName, backup.backupId(), ExecutionStatus.FAILED, now,
                        "Retention skipped: missing storage provider " + backup.storageLocation().type());
                continue;
            }

            try {
                provider.delete(backup.storageLocation());
                metadataRepository.deleteById(backup.backupId());
                prunedIds.add(backup.backupId());
                recordRetentionAudit(targetName, backup.backupId(), ExecutionStatus.SUCCEEDED, now,
                        "Pruned expired backup " + backup.backupId());
            } catch (Exception ex) {
                log.warn("Failed pruning backup {} for target {}: {}", backup.backupId(), targetName, ex.getMessage());
                failedIds.add(backup.backupId());
                recordRetentionAudit(targetName, backup.backupId(), ExecutionStatus.FAILED, now,
                        "Failed pruning backup " + backup.backupId() + ": " + ex.getMessage());
            }
        }

        return new RetentionResult(targetName, List.copyOf(prunedIds), List.copyOf(failedIds));
    }

    private void recordRetentionAudit(
            String targetName,
            String backupId,
            ExecutionStatus status,
            Instant startedAt,
            String message
    ) {
        executionHistoryRepository.save(new ExecutionRecord(
                UUID.randomUUID().toString(),
                ExecutionType.RETENTION,
                targetName,
                backupId,
                status,
                startedAt,
                clock.instant(),
                message,
                status == ExecutionStatus.FAILED ? message : null
        ));
    }

    public record RetentionResult(
            String targetName,
            List<String> prunedBackupIds,
            List<String> failedBackupIds
    ) {
    }
}
