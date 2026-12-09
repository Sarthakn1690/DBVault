package com.dbvault.config;

import com.dbvault.core.domain.StorageType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Semantic validator for {@link DbVaultConfig}.
 */
public final class ConfigValidator {

    public ValidationResult validate(DbVaultConfig config) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (config == null) {
            errors.add("Configuration must not be null");
            return new ValidationResult(errors, warnings);
        }

        validateMetadata(config.getMetadata(), errors);
        validateStorage(config.getStorage(), errors);
        validateDatabases(config.getDatabases(), errors, warnings);
        validateRetention(config.getRetention(), "retention", errors);
        validateSchedules(config, errors);

        return new ValidationResult(errors, warnings);
    }

    private void validateMetadata(DbVaultConfig.MetadataConfig metadata, List<String> errors) {
        if (metadata == null || isBlank(metadata.getH2Path())) {
            errors.add("metadata.h2Path must not be blank");
        }
    }

    private void validateStorage(DbVaultConfig.StorageConfig storage, List<String> errors) {
        if (storage == null) {
            errors.add("storage section must be configured");
            return;
        }
        if (storage.getDefaultProvider() == null) {
            errors.add("storage.defaultProvider must be specified (LOCAL or S3)");
            return;
        }
        if (storage.getDefaultProvider() == StorageType.LOCAL) {
            if (storage.getLocal() == null || isBlank(storage.getLocal().getBaseDir())) {
                errors.add("storage.local.baseDir must not be blank when defaultProvider is LOCAL");
            }
        }
        if (storage.getDefaultProvider() == StorageType.S3 || storage.getS3() != null) {
            DbVaultConfig.S3StorageConfig s3 = storage.getS3();
            if (s3 == null) {
                errors.add("storage.s3 must be configured when defaultProvider is S3");
            } else {
                if (isBlank(s3.getBucket())) {
                    errors.add("storage.s3.bucket must not be blank");
                }
                if (isBlank(s3.getRegion())) {
                    errors.add("storage.s3.region must not be blank");
                }
            }
        }
    }

    private void validateDatabases(
            Map<String, DbVaultConfig.DatabaseEntry> databases,
            List<String> errors,
            List<String> warnings
    ) {
        if (databases == null || databases.isEmpty()) {
            warnings.add("No database targets are configured under 'databases'");
            return;
        }
        for (Map.Entry<String, DbVaultConfig.DatabaseEntry> entry : databases.entrySet()) {
            String name = entry.getKey();
            DbVaultConfig.DatabaseEntry db = entry.getValue();
            if (isBlank(name)) {
                errors.add("Database target name must not be blank");
                continue;
            }
            if (db == null) {
                errors.add("Database target '" + name + "' configuration is empty");
                continue;
            }
            if (db.getType() == null) {
                errors.add("databases." + name + ".type must be MYSQL, POSTGRESQL, or MONGODB");
            }
            if (isBlank(db.getHost())) {
                errors.add("databases." + name + ".host must not be blank");
            }
            if (db.getPort() <= 0 || db.getPort() > 65535) {
                errors.add("databases." + name + ".port must be between 1 and 65535");
            }
            if (isBlank(db.getDatabase())) {
                errors.add("databases." + name + ".database must not be blank");
            }
            if (isBlank(db.getPassword())) {
                warnings.add("databases." + name + ".password is empty; ensure auth is intentionally passwordless");
            }
        }
    }

    private void validateRetention(DbVaultConfig.RetentionEntry retention, String prefix, List<String> errors) {
        if (retention == null) {
            return;
        }
        if (retention.getMaxBackups() != null && retention.getMaxBackups() < 1) {
            errors.add(prefix + ".maxBackups must be >= 1");
        }
        if (retention.getMaxAgeDays() != null && retention.getMaxAgeDays() < 1) {
            errors.add(prefix + ".maxAgeDays must be >= 1");
        }
    }

    private void validateSchedules(DbVaultConfig config, List<String> errors) {
        Map<String, DbVaultConfig.ScheduleEntry> schedules = config.getSchedules();
        if (schedules == null || schedules.isEmpty()) {
            return;
        }
        for (Map.Entry<String, DbVaultConfig.ScheduleEntry> entry : schedules.entrySet()) {
            String name = entry.getKey();
            DbVaultConfig.ScheduleEntry schedule = entry.getValue();
            if (isBlank(name) || schedule == null) {
                errors.add("Schedule entry '" + name + "' must not be empty");
                continue;
            }
            if (isBlank(schedule.getTarget())) {
                errors.add("schedules." + name + ".target must not be blank");
            } else if (!config.getDatabases().containsKey(schedule.getTarget())) {
                errors.add("schedules." + name + ".target references unknown database '" + schedule.getTarget() + "'");
            }
            if (isBlank(schedule.getCron())) {
                errors.add("schedules." + name + ".cron must not be blank");
            } else {
                String[] fields = schedule.getCron().trim().split("\\s+");
                if (fields.length < 6 || fields.length > 7) {
                    errors.add("schedules." + name + ".cron must be a valid Quartz cron expression (6 or 7 fields)");
                }
            }
            if (schedule.getMaxRetries() < 0) {
                errors.add("schedules." + name + ".maxRetries must be >= 0");
            }
            if (schedule.getRetryBackoffSeconds() < 0) {
                errors.add("schedules." + name + ".retryBackoffSeconds must be >= 0");
            }
            validateRetention(schedule.getRetention(), "schedules." + name + ".retention", errors);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    public record ValidationResult(List<String> errors, List<String> warnings) {
        public ValidationResult {
            errors = errors == null ? List.of() : List.copyOf(errors);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        public boolean isValid() {
            return errors.isEmpty();
        }
    }
}
