package com.dbvault.unit.config;

import com.dbvault.config.ConfigValidator;
import com.dbvault.config.DbVaultConfig;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.StorageType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigValidatorTest {

    @Test
    void reportsErrorsForInvalidScheduleTargetAndMissingS3Bucket() {
        DbVaultConfig config = new DbVaultConfig();
        config.getStorage().setDefaultProvider(StorageType.S3);
        DbVaultConfig.S3StorageConfig s3 = new DbVaultConfig.S3StorageConfig();
        s3.setRegion("us-east-1");
        config.getStorage().setS3(s3);

        DbVaultConfig.DatabaseEntry db = new DbVaultConfig.DatabaseEntry();
        db.setType(DatabaseType.POSTGRESQL);
        db.setHost("localhost");
        db.setPort(5432);
        db.setDatabase("app");
        config.getDatabases().put("app-pg", db);

        DbVaultConfig.ScheduleEntry schedule = new DbVaultConfig.ScheduleEntry();
        schedule.setTarget("missing-target");
        schedule.setCron("invalid cron");
        config.getSchedules().put("nightly", schedule);

        ConfigValidator.ValidationResult result = new ConfigValidator().validate(config);

        assertThat(result.isValid()).isFalse();
        assertThat(result.errors())
                .anyMatch(err -> err.contains("storage.s3.bucket"))
                .anyMatch(err -> err.contains("unknown database 'missing-target'"))
                .anyMatch(err -> err.contains("Quartz cron expression"));
        assertThat(result.warnings())
                .anyMatch(warn -> warn.contains("password is empty"));
    }
}
