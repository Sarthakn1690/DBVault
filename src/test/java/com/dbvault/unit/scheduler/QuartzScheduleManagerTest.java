package com.dbvault.unit.scheduler;

import com.dbvault.config.DbVaultConfig;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupResult;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.RetentionPolicy;
import com.dbvault.core.domain.ScheduleDefinition;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.StorageException;
import com.dbvault.core.orchestration.RetentionService;
import com.dbvault.core.spi.BackupOrchestrator;
import com.dbvault.persistence.H2DataSourceFactory;
import com.dbvault.persistence.H2ExecutionHistoryRepository;
import com.dbvault.persistence.H2MetadataRepository;
import com.dbvault.persistence.SchemaMigrator;
import com.dbvault.scheduler.QuartzScheduleManager;
import com.dbvault.scheduler.SchedulerRuntimeContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class QuartzScheduleManagerTest {

    @TempDir
    Path tempDir;

    @Test
    void persistsSchedulesAcrossSchedulerRestartsOnH2JdbcJobStore() {
        String h2Path = tempDir.resolve("quartz-restart/dbvault").toString();
        DataSource ds1 = H2DataSourceFactory.createFileDataSource(h2Path);
        new SchemaMigrator(ds1).migrate();

        List<ScheduleDefinition> definitions = List.of(
                new ScheduleDefinition("nightly-mysql", "orders-mysql", "0 0 2 * * ?", true, 2, 10, new RetentionPolicy(14, 30)),
                new ScheduleDefinition("paused-pg", "analytics-pg", "0 30 3 * * ?", false, 1, 5, new RetentionPolicy(7, null))
        );

        try (QuartzScheduleManager firstRun = new QuartzScheduleManager(ds1, null, "RestartTestScheduler")) {
            firstRun.syncSchedules(definitions);
        }

        // Re-open against the exact same H2 file database after full shutdown
        DataSource ds2 = H2DataSourceFactory.createFileDataSource(h2Path);
        try (QuartzScheduleManager secondRun = new QuartzScheduleManager(ds2, null, "RestartTestScheduler")) {
            List<QuartzScheduleManager.PersistedScheduleInfo> persisted = secondRun.listSchedules();
            assertThat(persisted).hasSize(2);
            assertThat(persisted)
                    .anySatisfy(s -> {
                        assertThat(s.name()).isEqualTo("nightly-mysql");
                        assertThat(s.targetName()).isEqualTo("orders-mysql");
                        assertThat(s.cronExpression()).isEqualTo("0 0 2 * * ?");
                        assertThat(s.state()).isEqualTo("NORMAL");
                    })
                    .anySatisfy(s -> {
                        assertThat(s.name()).isEqualTo("paused-pg");
                        assertThat(s.state()).isEqualTo("PAUSED");
                    });
        }
    }

    @Test
    void retriesTransientBackupFailuresInQuartzJobExecution() throws Exception {
        DataSource ds = H2DataSourceFactory.createInMemoryDataSource("quartz-retry-" + System.nanoTime());
        new SchemaMigrator(ds).migrate();

        DbVaultConfig config = new DbVaultConfig();
        DbVaultConfig.DatabaseEntry db = new DbVaultConfig.DatabaseEntry();
        db.setType(DatabaseType.MYSQL);
        db.setHost("localhost");
        db.setPort(3306);
        db.setDatabase("orders");
        config.getDatabases().put("orders-mysql", db);

        AtomicInteger attempts = new AtomicInteger(0);
        CountDownLatch succeeded = new CountDownLatch(1);

        BackupOrchestrator flakyOrchestrator = request -> {
            int attempt = attempts.incrementAndGet();
            if (attempt == 1) {
                throw new StorageException("Transient S3 503 error");
            }
            succeeded.countDown();
            return new BackupResult(
                    "exec-1",
                    new BackupMetadata(
                            "b-1", "orders-mysql", DatabaseType.MYSQL, "orders", BackupFormat.SQL_PLAIN,
                            true, 100, 50, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                            new StorageLocation(StorageType.LOCAL, "/tmp", "orders/b-1.sql.gz"),
                            BackupStatus.VERIFIED, Instant.now(), Instant.now(), Map.of()
                    ),
                    Duration.ofMillis(50),
                    0
            );
        };

        RetentionService retentionService = new RetentionService(
                new H2MetadataRepository(ds),
                new H2ExecutionHistoryRepository(ds),
                Map.of()
        );
        SchedulerRuntimeContext runtimeContext = new SchedulerRuntimeContext(config, flakyOrchestrator, retentionService);

        try (QuartzScheduleManager manager = new QuartzScheduleManager(ds, runtimeContext, "RetryTestScheduler")) {
            manager.syncSchedules(List.of(
                    new ScheduleDefinition("retry-job", "orders-mysql", "0 0 2 * * ?", true, 2, 0, new RetentionPolicy(null, null))
            ));
            manager.start();
            manager.triggerNow("retry-job");

            assertThat(succeeded.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(attempts.get()).isEqualTo(2);
        }
    }
}
