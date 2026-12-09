# DBVault

DBVault is a production-oriented Java 21 CLI utility for backing up, verifying, scheduling, and restoring MySQL, PostgreSQL, and MongoDB databases.

## Features

- **Database Engines:** Native utility adapters for MySQL (`mysqldump`/`mysql`), PostgreSQL (`pg_dump`/`pg_restore`/`psql` with `PG_CUSTOM` & `SQL_PLAIN`), and MongoDB (`mongodump`/`mongorestore` `--archive`).
- **Processing & Integrity:** Streaming GZIP compression, SHA-256 digest computation, and mandatory pre-restore integrity verification.
- **Metadata & History:** Embedded H2 (`AUTO_SERVER=TRUE`) as the single metadata/history store, with portable `.meta.json` sidecar manifests and `--json` CLI export.
- **Storage Providers:** Atomic `LocalStorageProvider` (with path-traversal protection) and `S3StorageProvider` (AWS SDK v2 with streaming multipart uploads and `DefaultCredentialsProvider`).
- **Scheduling & Retention:** Persistent Quartz JDBC JobStore on H2 (`@DisallowConcurrentExecution`, transient-failure retries, and `maxBackups`/`maxAgeDays` retention policies).
- **Security:** Environment variable interpolation (`${VAR}`), masked `toString()`/`ProcessSpec` logs, `PGPASSWORD` env injection, and ephemeral owner-only ACL / `0600` credential files deleted in `finally`.

## Quick Start

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
mvn clean verify
& 'C:\Program Files\Java\jdk-21.0.10\bin\java.exe' -jar target\dbvault.jar --help
& 'C:\Program Files\Java\jdk-21.0.10\bin\java.exe' -jar target\dbvault.jar -c config\dbvault.example.yaml config validate
```

## CLI Command Reference

```text
dbvault [-hvV] [-c=<configPath>] <command>
  config validate                  Validate YAML config and env placeholders
  backup   -t <target> [-f <fmt>] [-s LOCAL|S3] [--no-compress]
  restore  -b <id> -t <target> --force [--drop-existing] [--skip-verify]
  list     [-t <target>] [--json]
  inspect  <backupId> [--json]
  verify   <backupId>
  schedule sync | list | pause <name> | resume <name> | delete <name> | start [--no-sync]
```

## Docker Compose

Start MySQL, PostgreSQL, MongoDB, LocalStack (S3), and the DBVault scheduler daemon:

```bash
docker compose -f docker/docker-compose.yml up --build
```

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Development Guide](docs/DEVELOPMENT.md)
- [Progress Tracker](docs/PROGRESS.md)
- [Requirements Specification](DBVault_REQUIREMENTS.md)
