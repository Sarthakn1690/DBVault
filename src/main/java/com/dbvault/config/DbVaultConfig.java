package com.dbvault.config;

import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.RetentionPolicy;
import com.dbvault.core.domain.ScheduleDefinition;
import com.dbvault.core.domain.StorageType;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Root configuration model bound from dbvault.yaml.
 */
public class DbVaultConfig {

    private MetadataConfig metadata = new MetadataConfig();
    private StorageConfig storage = new StorageConfig();
    private Map<String, DatabaseEntry> databases = new LinkedHashMap<>();
    private RetentionEntry retention = new RetentionEntry();
    private Map<String, ScheduleEntry> schedules = new LinkedHashMap<>();

    public MetadataConfig getMetadata() {
        return metadata;
    }

    public void setMetadata(MetadataConfig metadata) {
        this.metadata = metadata != null ? metadata : new MetadataConfig();
    }

    public StorageConfig getStorage() {
        return storage;
    }

    public void setStorage(StorageConfig storage) {
        this.storage = storage != null ? storage : new StorageConfig();
    }

    public Map<String, DatabaseEntry> getDatabases() {
        return databases;
    }

    public void setDatabases(Map<String, DatabaseEntry> databases) {
        this.databases = databases != null ? databases : new LinkedHashMap<>();
    }

    public RetentionEntry getRetention() {
        return retention;
    }

    public void setRetention(RetentionEntry retention) {
        this.retention = retention != null ? retention : new RetentionEntry();
    }

    public Map<String, ScheduleEntry> getSchedules() {
        return schedules;
    }

    public void setSchedules(Map<String, ScheduleEntry> schedules) {
        this.schedules = schedules != null ? schedules : new LinkedHashMap<>();
    }

    public DatabaseTarget toDatabaseTarget(String name) {
        DatabaseEntry entry = databases.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown database target: " + name);
        }
        return entry.toDomain(name);
    }

    public static class MetadataConfig {
        private String h2Path = System.getProperty("user.home") + "/.dbvault/dbvault";
        private boolean writeJsonManifests = true;

        public String getH2Path() {
            return h2Path;
        }

        public void setH2Path(String h2Path) {
            this.h2Path = h2Path;
        }

        public boolean isWriteJsonManifests() {
            return writeJsonManifests;
        }

        public void setWriteJsonManifests(boolean writeJsonManifests) {
            this.writeJsonManifests = writeJsonManifests;
        }
    }

    public static class StorageConfig {
        private StorageType defaultProvider = StorageType.LOCAL;
        private LocalStorageConfig local = new LocalStorageConfig();
        private S3StorageConfig s3;

        public StorageType getDefaultProvider() {
            return defaultProvider;
        }

        public void setDefaultProvider(StorageType defaultProvider) {
            this.defaultProvider = defaultProvider;
        }

        public LocalStorageConfig getLocal() {
            return local;
        }

        public void setLocal(LocalStorageConfig local) {
            this.local = local;
        }

        public S3StorageConfig getS3() {
            return s3;
        }

        public void setS3(S3StorageConfig s3) {
            this.s3 = s3;
        }
    }

    public static class LocalStorageConfig {
        private String baseDir = System.getProperty("user.home") + "/.dbvault/backups";

        public String getBaseDir() {
            return baseDir;
        }

        public void setBaseDir(String baseDir) {
            this.baseDir = baseDir;
        }
    }

    public static class S3StorageConfig {
        private String bucket;
        private String region;
        private String prefix = "dbvault";
        private String endpointOverride;
        private boolean pathStyleAccess = false;
        private String accessKeyId;
        private String secretAccessKey;

        public String getBucket() {
            return bucket;
        }

        public void setBucket(String bucket) {
            this.bucket = bucket;
        }

        public String getRegion() {
            return region;
        }

        public void setRegion(String region) {
            this.region = region;
        }

        public String getPrefix() {
            return prefix;
        }

        public void setPrefix(String prefix) {
            this.prefix = prefix;
        }

        public String getEndpointOverride() {
            return endpointOverride;
        }

        public void setEndpointOverride(String endpointOverride) {
            this.endpointOverride = endpointOverride;
        }

        public boolean isPathStyleAccess() {
            return pathStyleAccess;
        }

        public void setPathStyleAccess(boolean pathStyleAccess) {
            this.pathStyleAccess = pathStyleAccess;
        }

        public String getAccessKeyId() {
            return accessKeyId;
        }

        public void setAccessKeyId(String accessKeyId) {
            this.accessKeyId = accessKeyId;
        }

        public String getSecretAccessKey() {
            return secretAccessKey;
        }

        public void setSecretAccessKey(String secretAccessKey) {
            this.secretAccessKey = secretAccessKey;
        }
    }

    public static class DatabaseEntry {
        private DatabaseType type;
        private String host;
        private int port;
        private String database;
        private String username;
        private String password;
        private String backupToolPath;
        private String restoreToolPath;
        private Map<String, String> options = new LinkedHashMap<>();

        public DatabaseType getType() {
            return type;
        }

        public void setType(DatabaseType type) {
            this.type = type;
        }

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getDatabase() {
            return database;
        }

        public void setDatabase(String database) {
            this.database = database;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getBackupToolPath() {
            return backupToolPath;
        }

        public void setBackupToolPath(String backupToolPath) {
            this.backupToolPath = backupToolPath;
        }

        public String getRestoreToolPath() {
            return restoreToolPath;
        }

        public void setRestoreToolPath(String restoreToolPath) {
            this.restoreToolPath = restoreToolPath;
        }

        public Map<String, String> getOptions() {
            return options;
        }

        public void setOptions(Map<String, String> options) {
            this.options = options != null ? options : new LinkedHashMap<>();
        }

        public DatabaseTarget toDomain(String targetName) {
            return new DatabaseTarget(
                    targetName,
                    type,
                    host,
                    port,
                    database,
                    username,
                    password,
                    backupToolPath,
                    restoreToolPath,
                    options
            );
        }
    }

    public static class RetentionEntry {
        private Integer maxBackups;
        private Integer maxAgeDays;

        public Integer getMaxBackups() {
            return maxBackups;
        }

        public void setMaxBackups(Integer maxBackups) {
            this.maxBackups = maxBackups;
        }

        public Integer getMaxAgeDays() {
            return maxAgeDays;
        }

        public void setMaxAgeDays(Integer maxAgeDays) {
            this.maxAgeDays = maxAgeDays;
        }

        public RetentionPolicy toDomain() {
            return new RetentionPolicy(maxBackups, maxAgeDays);
        }
    }

    public static class ScheduleEntry {
        private String target;
        private String cron;
        private boolean enabled = true;
        private int maxRetries = 2;
        private long retryBackoffSeconds = 30;
        private RetentionEntry retention;

        public String getTarget() {
            return target;
        }

        public void setTarget(String target) {
            this.target = target;
        }

        public String getCron() {
            return cron;
        }

        public void setCron(String cron) {
            this.cron = cron;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getMaxRetries() {
            return maxRetries;
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }

        public long getRetryBackoffSeconds() {
            return retryBackoffSeconds;
        }

        public void setRetryBackoffSeconds(long retryBackoffSeconds) {
            this.retryBackoffSeconds = retryBackoffSeconds;
        }

        public RetentionEntry getRetention() {
            return retention;
        }

        public void setRetention(RetentionEntry retention) {
            this.retention = retention;
        }

        public ScheduleDefinition toDomain(String scheduleName, RetentionPolicy defaultRetention) {
            RetentionPolicy effectiveRetention = retention != null ? retention.toDomain() : defaultRetention;
            return new ScheduleDefinition(
                    scheduleName,
                    target,
                    cron,
                    enabled,
                    maxRetries,
                    retryBackoffSeconds,
                    effectiveRetention
            );
        }
    }
}
