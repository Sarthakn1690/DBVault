# DBVault Architecture

## 1. Architectural Style

DBVault is designed as a **modular monolithic Java 21 CLI application** structured around clean hexagonal boundaries (Ports and Adapters). Core domain models and orchestration depend strictly on Service Provider Interfaces (`com.dbvault.core.spi`) rather than concrete database, storage, process, or persistence implementations.

## 2. Approved Architectural Decisions

1. **Single Metadata Persistence (H2) + JSON Manifests/Export Only**
   - Embedded **H2** (`metadata.h2Path`) is the single authoritative metadata and execution history store for backup records, verification statuses, retention tracking, and audit logs.
   - **JSON** is used exclusively for:
     - Portable backup sidecar manifests (`<artifact>.meta.json`) written alongside stored backup files for self-describing portability.
     - Explicit CLI `--json` output/export (`list --json`, `inspect --json`).
   - Dual local index files are intentionally avoided.

2. **Persistent Scheduling via Quartz JDBC JobStore**
   - Recurring schedules are managed via **Quartz** configured with **`JobStoreTX`** backed by the same embedded H2 database.
   - Jobs survive process restarts, enforce misfire policies, and use `@DisallowConcurrentExecution` plus per-target coordination to prevent overlapping backup executions.
   - CLI commands (`schedule list`, `schedule sync`) mutate/query the persistent Quartz H2 tables, while `schedule start` runs the foreground scheduler daemon.

3. **Hardened External Process Execution (`SafeProcessRunner`)**
   - Invokes native database utilities (`mysqldump`, `mysql`, `pg_dump`, `pg_restore`, `psql`, `mongodump`, `mongorestore`) via `ProcessBuilder` with explicit argument lists (never shell interpolation).
   - **Secure credential handling**: passes credentials via process environment variables (`PGPASSWORD`), ephemeral `0600` / Windows owner-ACL option files (`--defaults-extra-file` for MySQL, `--config` YAML for MongoDB) deleted in `finally`, and redacts sensitive tokens from command logs and error messages.
   - **Concurrent stream draining**: pumps `stdout`, `stderr`, and optional `stdin` concurrently using Java 21 virtual threads so large dumps or diagnostic output cannot deadlock OS pipe buffers.
   - **Timeouts and process cleanup**: enforces configurable execution timeouts and performs `destroyForcibly()` plus descendant process tree termination (`ProcessHandle.descendants()`) on timeout, cancellation, or shutdown hook.

4. **Independent Backup and Restore Orchestration**
   - `DefaultBackupOrchestrator` and `RestoreOrchestrator` are independent components with dedicated request/result contracts (`BackupRequest`/`BackupResult` and `RestoreRequest`/`RestoreResult`).
   - **Backup pipeline**: per-target `ReentrantLock` overlap guard -> engine-specific `DatabaseAdapter.executeBackup(...)` -> streaming GZIP (`GzipCompressionService`) + SHA-256 (`Sha256ChecksumService`) into a temporary staging file (preventing partial/corrupt uploads on dump failure and computing exact `contentLengthHint`) -> `StorageProvider.store(...)` -> `exists(...)` + end-to-end SHA-256 read-back verification (`VERIFIED`) -> optional `.meta.json` manifest -> H2 `MetadataRepository` -> `ExecutionHistoryRepository` (with rollback deletion of only the newly uploaded failed artifact, never touching previously existing valid backups).
   - **Verification & Retention**: `VerificationService` streams stored artifacts through `Sha256ChecksumService` and updates H2 status (`VERIFIED` / `CORRUPTED`). `RetentionService` applies count-based (`maxBackups`) and age-based (`maxAgeDays`) policies per target, deleting from storage before removing H2 metadata and logging `RETENTION` audit records.
   - **Restore pipeline**: load metadata & artifact -> mandatory `ChecksumService` SHA-256 verification before touching the database -> overwrite safety guard (`RestoreOptions.forceOverwrite()` / `dropExisting()`) -> decompress stream -> engine-specific `DatabaseAdapter.executeRestore(...)` -> `ExecutionHistoryRepository`.

5. **Engine-Specific Database Adapter Capabilities**
   - `DatabaseAdapter` exposes `DatabaseCapabilities`, describing supported `BackupFormat`s (`SQL_PLAIN`, `PG_CUSTOM`, `MONGODB_ARCHIVE`), consistent-snapshot support, native compression support, drop-before-restore support, and required native client binaries.
   - Each adapter implements engine-appropriate flags and restore semantics rather than forcing lowest-common-denominator SQL behavior.

## 3. Package Layout

```text
com.dbvault
├── DbVaultApplication          # CLI bootstrap and deterministic exit-code mapping
├── cli                         # Picocli commands (no business logic)
├── config                      # YAML parsing, ${ENV_VAR} interpolation, semantic validation
├── core
│   ├── domain                  # Immutable Java 21 records & enums
│   ├── exception               # Typed operational & safety exceptions
│   ├── orchestration           # Independent DefaultBackupOrchestrator, VerificationService, RetentionService, RestoreOrchestrator (Phase 6)
│   └── spi                     # Ports: DatabaseAdapter, StorageProvider, ProcessRunner, Repositories
├── process                     # SafeProcessRunner implementation (Phase 3)
├── processing                  # GzipCompressionService & Sha256ChecksumService (Phase 3/4)
├── adapters
│   ├── database                # ToolLocator, DatabaseAdapterRegistry, MySQL/PostgreSQL/MongoDB adapters (Phase 3)
│   └── storage                 # StorageProviderRegistry, LocalStorageProvider, S3StorageProvider (Phase 5)
├── persistence                 # H2DataSourceFactory, SchemaMigrator (V1 + V2 Quartz), H2 repositories, BackupManifestJsonSerializer (Phase 4/6)
└── scheduler                   # QuartzScheduleManager, BackupQuartzJob, DataSourceConnectionProvider (Phase 6)
```
## 4. Deployment Architecture

DBVault supports both direct JVM execution and containerized deployment.

### 4.1 Local JVM Deployment

In local deployment, DBVault runs as a Java 21 CLI application on the host machine. Native database utilities must be installed and accessible through the system environment.

### 4.2 Docker Deployment

The Docker deployment uses a multi-stage Dockerfile:

1. **Build stage:** Maven and Eclipse Temurin Java 21 compile and package the application.
2. **Runtime stage:** A lightweight Eclipse Temurin Java 21 JRE image executes the packaged application.
3. **Native utilities:** The runtime image includes MySQL, PostgreSQL 16, and MongoDB database client tools.
4. **Runtime security:** The application executes under a dedicated non-root `dbvault` user.

Docker Compose coordinates the following services:

| Service | Responsibility |
|---|---|
| DBVault | Backup, restore, verification, and scheduling |
| MySQL | MySQL database operations |
| PostgreSQL | PostgreSQL database operations |
| MongoDB | MongoDB database operations |
| LocalStack | Local AWS-compatible service for S3 development and testing |

### 4.3 Container Networking

Database adapters communicate with their respective database services using Docker Compose service names rather than host-local addresses.

- MySQL: `mysql:3306`
- PostgreSQL: `postgres:5432`
- MongoDB: `mongo:27017`
- LocalStack: `localstack:4566`

### 4.4 Persistent Runtime Data

The DBVault container uses a persistent Docker volume mounted at `/var/lib/dbvault`.

The application data directory contains:

- Local backup artifacts
- H2 metadata and scheduling database
- JSON backup manifests
- Application logs

This separates persistent application data from the lifecycle of the DBVault container.

## 5. Configuration Architecture

DBVault uses YAML-based configuration to define storage providers, database targets, retention policies, and recurring schedules.

Two configuration profiles are provided:

- `config/dbvault.example.yaml` — host-based development configuration.
- `config/dbvault.docker.yaml` — Docker-specific configuration using service hostnames and container paths.

Environment variable interpolation supports externalizing credentials and environment-specific values.

The Docker configuration currently selects `LOCAL` as its default storage provider. Although LocalStack is included in the Compose environment, S3 must be explicitly configured before Docker-based S3 operations are enabled.

## 6. Operational Execution Model

DBVault supports two primary execution modes:

### CLI Execution

Individual operations such as backup, restore, list, inspect, verify, and schedule management are invoked through Picocli.

### Scheduler Daemon

The `schedule start` command launches the Quartz scheduler in the foreground. The scheduler loads persisted jobs from H2 and executes recurring backup operations according to their configured schedules.

The Docker Compose DBVault service uses the scheduler daemon as its primary process.

## 7. Architectural Boundaries

The modular monolithic architecture keeps orchestration independent from infrastructure implementations.

- **Core:** Domain models, orchestration contracts, and service interfaces.
- **Adapters:** Database engines and storage providers.
- **Process layer:** Secure execution of external database utilities.
- **Persistence:** H2 metadata, execution history, and Quartz job persistence.
- **Scheduler:** Recurring job coordination and execution.
- **CLI:** User-facing command interface.
- **Deployment:** Docker image construction and Compose-based service coordination.

These boundaries allow database engines and storage implementations to evolve without coupling core orchestration to infrastructure-specific details.
