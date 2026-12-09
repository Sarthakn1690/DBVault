package com.dbvault.scheduler;

import com.dbvault.core.domain.RetentionPolicy;
import com.dbvault.core.domain.ScheduleDefinition;
import com.dbvault.core.exception.DbVaultException;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.StdSchedulerFactory;
import org.quartz.impl.matchers.GroupMatcher;
import org.quartz.utils.DBConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;

/**
 * Manages persistent Quartz schedules backed by H2 {@code JobStoreTX}.
 */
public final class QuartzScheduleManager implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(QuartzScheduleManager.class);
    public static final String GROUP_NAME = "dbvault";

    private final Scheduler scheduler;
    private final String dataSourceName;

    public QuartzScheduleManager(DataSource dataSource, SchedulerRuntimeContext runtimeContext) {
        this(dataSource, runtimeContext, "DBVaultScheduler");
    }

    public QuartzScheduleManager(DataSource dataSource, SchedulerRuntimeContext runtimeContext, String schedulerName) {
        Objects.requireNonNull(dataSource, "dataSource must not be null");
        this.dataSourceName = "dbvaultH2-" + UUID.randomUUID();
        DBConnectionManager.getInstance().addConnectionProvider(
                dataSourceName,
                new DataSourceConnectionProvider(dataSource)
        );

        Properties props = new Properties();
        props.setProperty("org.quartz.scheduler.instanceName", schedulerName);
        props.setProperty("org.quartz.scheduler.instanceId", "AUTO");
        props.setProperty("org.quartz.threadPool.threadCount", "4");
        props.setProperty("org.quartz.jobStore.class", "org.quartz.impl.jdbcjobstore.JobStoreTX");
        props.setProperty("org.quartz.jobStore.driverDelegateClass", "org.quartz.impl.jdbcjobstore.StdJDBCDelegate");
        props.setProperty("org.quartz.jobStore.tablePrefix", "QRTZ_");
        props.setProperty("org.quartz.jobStore.dataSource", dataSourceName);
        props.setProperty("org.quartz.jobStore.isClustered", "false");

        try {
            StdSchedulerFactory factory = new StdSchedulerFactory(props);
            this.scheduler = factory.getScheduler();
            if (runtimeContext != null) {
                this.scheduler.getContext().put(SchedulerRuntimeContext.CONTEXT_KEY, runtimeContext);
            }
        } catch (SchedulerException ex) {
            throw new DbVaultException("Failed to initialize Quartz JDBC scheduler", ex);
        }
    }

    public void syncSchedules(List<ScheduleDefinition> schedules) {
        Objects.requireNonNull(schedules, "schedules must not be null");
        try {
            for (ScheduleDefinition def : schedules) {
                JobKey jobKey = JobKey.jobKey(def.name(), GROUP_NAME);
                TriggerKey triggerKey = TriggerKey.triggerKey(def.name(), GROUP_NAME);

                JobDataMap dataMap = new JobDataMap();
                dataMap.put(BackupQuartzJob.KEY_TARGET_NAME, def.targetName());
                dataMap.put(BackupQuartzJob.KEY_MAX_RETRIES, def.maxRetries());
                dataMap.put(BackupQuartzJob.KEY_RETRY_BACKOFF_SECONDS, def.retryBackoffSeconds());
                RetentionPolicy retention = def.retentionPolicy();
                if (retention.maxBackups() != null) {
                    dataMap.put(BackupQuartzJob.KEY_RETENTION_MAX_BACKUPS, retention.maxBackups());
                }
                if (retention.maxAgeDays() != null) {
                    dataMap.put(BackupQuartzJob.KEY_RETENTION_MAX_AGE_DAYS, retention.maxAgeDays());
                }

                JobDetail job = JobBuilder.newJob(BackupQuartzJob.class)
                        .withIdentity(jobKey)
                        .withDescription("Scheduled backup for target " + def.targetName())
                        .usingJobData(dataMap)
                        .storeDurably(true)
                        .build();

                CronTrigger trigger = TriggerBuilder.newTrigger()
                        .withIdentity(triggerKey)
                        .forJob(jobKey)
                        .withSchedule(CronScheduleBuilder.cronSchedule(def.cronExpression())
                                .withMisfireHandlingInstructionDoNothing())
                        .build();

                scheduler.addJob(job, true);
                if (scheduler.checkExists(triggerKey)) {
                    scheduler.rescheduleJob(triggerKey, trigger);
                } else {
                    scheduler.scheduleJob(trigger);
                }

                if (def.enabled()) {
                    scheduler.resumeTrigger(triggerKey);
                } else {
                    scheduler.pauseTrigger(triggerKey);
                }
                log.info("Synced schedule '{}' (target={}, cron='{}', enabled={})",
                        def.name(), def.targetName(), def.cronExpression(), def.enabled());
            }
        } catch (SchedulerException ex) {
            throw new DbVaultException("Failed to synchronize Quartz schedules", ex);
        }
    }

    public List<PersistedScheduleInfo> listSchedules() {
        try {
            List<PersistedScheduleInfo> results = new ArrayList<>();
            for (JobKey jobKey : scheduler.getJobKeys(GroupMatcher.jobGroupEquals(GROUP_NAME))) {
                JobDetail detail = scheduler.getJobDetail(jobKey);
                String targetName = detail.getJobDataMap().getString(BackupQuartzJob.KEY_TARGET_NAME);
                List<? extends Trigger> triggers = scheduler.getTriggersOfJob(jobKey);
                if (triggers.isEmpty()) {
                    results.add(new PersistedScheduleInfo(
                            jobKey.getName(), targetName, "-", "UNSCHEDULED", null, null
                    ));
                    continue;
                }
                for (Trigger trigger : triggers) {
                    String cron = trigger instanceof CronTrigger ct ? ct.getCronExpression() : "-";
                    Trigger.TriggerState state = scheduler.getTriggerState(trigger.getKey());
                    results.add(new PersistedScheduleInfo(
                            jobKey.getName(),
                            targetName,
                            cron,
                            state.name(),
                            toInstant(trigger.getNextFireTime()),
                            toInstant(trigger.getPreviousFireTime())
                    ));
                }
            }
            results.sort(Comparator.comparing(PersistedScheduleInfo::name));
            return List.copyOf(results);
        } catch (SchedulerException ex) {
            throw new DbVaultException("Failed to list Quartz schedules", ex);
        }
    }

    public void pauseSchedule(String name) {
        try {
            scheduler.pauseTrigger(TriggerKey.triggerKey(name, GROUP_NAME));
        } catch (SchedulerException ex) {
            throw new DbVaultException("Failed to pause schedule: " + name, ex);
        }
    }

    public void resumeSchedule(String name) {
        try {
            scheduler.resumeTrigger(TriggerKey.triggerKey(name, GROUP_NAME));
        } catch (SchedulerException ex) {
            throw new DbVaultException("Failed to resume schedule: " + name, ex);
        }
    }

    public boolean deleteSchedule(String name) {
        try {
            return scheduler.deleteJob(JobKey.jobKey(name, GROUP_NAME));
        } catch (SchedulerException ex) {
            throw new DbVaultException("Failed to delete schedule: " + name, ex);
        }
    }

    public void triggerNow(String name) {
        try {
            scheduler.triggerJob(JobKey.jobKey(name, GROUP_NAME));
        } catch (SchedulerException ex) {
            throw new DbVaultException("Failed to trigger schedule: " + name, ex);
        }
    }

    public void start() {
        try {
            if (!scheduler.isStarted()) {
                scheduler.start();
            }
        } catch (SchedulerException ex) {
            throw new DbVaultException("Failed to start Quartz scheduler", ex);
        }
    }

    public void shutdown(boolean waitForJobsToComplete) {
        try {
            if (!scheduler.isShutdown()) {
                scheduler.shutdown(waitForJobsToComplete);
            }
        } catch (SchedulerException ex) {
            throw new DbVaultException("Failed to shut down Quartz scheduler", ex);
        }
    }

    @Override
    public void close() {
        shutdown(true);
    }

    private static Instant toInstant(Date date) {
        return date != null ? date.toInstant() : null;
    }

    public record PersistedScheduleInfo(
            String name,
            String targetName,
            String cronExpression,
            String state,
            Instant nextFireTime,
            Instant previousFireTime
    ) {
    }
}
