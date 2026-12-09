package com.dbvault.core.domain;

import java.util.Objects;

/**
 * Persistent schedule configuration managed through Quartz JDBC JobStore.
 */
public record ScheduleDefinition(
        String name,
        String targetName,
        String cronExpression,
        boolean enabled,
        int maxRetries,
        long retryBackoffSeconds,
        RetentionPolicy retentionPolicy
) {
    public ScheduleDefinition {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Schedule name must not be blank");
        }
        if (targetName == null || targetName.isBlank()) {
            throw new IllegalArgumentException("Schedule targetName must not be blank");
        }
        if (cronExpression == null || cronExpression.isBlank()) {
            throw new IllegalArgumentException("Schedule cronExpression must not be blank");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be >= 0");
        }
        if (retryBackoffSeconds < 0) {
            throw new IllegalArgumentException("retryBackoffSeconds must be >= 0");
        }
        Objects.requireNonNull(retentionPolicy, "retentionPolicy must not be null");
    }
}
