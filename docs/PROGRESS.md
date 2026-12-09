# DBVault Implementation Progress

## Current Status

- **Completed:** Phase 1 (Architecture), Phase 2 (Project Foundation), Phase 3 (Database Backup Engine)
- **Active Milestone:** Phase 3 verified; ready for Phase 4 (Persistence, Verification & Metadata CLI)

## Milestone Checklist

### Phase 1 — Architecture (Done)
- [x] Requirements analysis from `DBVault_REQUIREMENTS.md`
- [x] Workspace and toolchain inspection
- [x] Architecture proposal approved with 5 modifications:
  - H2 single metadata persistence + JSON only for manifests/export
  - Quartz JDBC JobStore for persistent scheduling
  - Hardened `SafeProcessRunner` (credentials, concurrent draining, timeouts, process cleanup)
  - Independent backup and restore orchestration
  - Engine-specific database adapter capabilities

### Phase 2 — Foundation (Done)
- [x] Git repository initialization & `.gitignore`
- [x] `pom.xml` configured for Java 21, Picocli, Jackson YAML/JSON, SLF4J + Logback, JUnit 5, Mockito, AssertJ, `maven-shade-plugin`
- [x] `logback.xml` and `logback-test.xml`
- [x] Core domain records & enums (`com.dbvault.core.domain`)
- [x] Typed exception hierarchy (`com.dbvault.core.exception`)
- [x] Core SPI contracts (`DatabaseAdapter`, `StorageProvider`, `CompressionService`, `ChecksumService`, `MetadataRepository`, `ExecutionHistoryRepository`, `BackupOrchestrator`, `RestoreOrchestrator`, `ProcessRunner` / `ProcessSpec`)
- [x] YAML loader, `${VAR}` interpolator, `ConfigValidator`, and `config/dbvault.example.yaml`
- [x] Picocli CLI skeleton (`DbVaultApplication`, `DbVaultCommand`, `ConfigCommand` + subcommand placeholders)
- [x] Unit tests for env interpolation, YAML config loading, validation, domain redaction/invariants, and CLI execution
- [x] Documentation (`README.md`, `docs/ARCHITECTURE.md`, `docs/DEVELOPMENT.md`, `docs/PROGRESS.md`)

### Phase 3 — Database Backup Engine (Done)
- [x] Implement hardened `SafeProcessRunner` and cross-platform process tests
- [x] Implement `MySqlAdapter` (`mysqldump`, `ToolLocator`, unit tests, and Testcontainers `MySqlAdapterIT`)
- [x] Implement `PostgresAdapter` (`pg_dump` custom/plain SQL, unit tests, and Testcontainers `PostgresAdapterIT`)
- [x] Implement `MongoDbAdapter` (`mongodump --archive`, unit tests, and Testcontainers `MongoDbAdapterIT`)
- [x] Implement `DatabaseAdapterRegistry`
- [x] Implement `GzipCompressionService`, `Sha256ChecksumService`, and `DefaultBackupOrchestrator` with unit tests verifying compressed artifacts, SHA-256 checksums, rollback on failure, and overlap prevention

### Next: Phase 4 — Backup Processing & H2 Persistence
- [ ] Implement embedded H2 schema, `H2MetadataRepository`, `H2ExecutionHistoryRepository`, and JSON manifest exporter
- [ ] Implement `VerificationService`
- [ ] Wire `list`, `inspect`, and `verify` CLI commands
