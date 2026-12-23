# DBVault

DBVault is a production-oriented Java 21 CLI utility for backing up, verifying, scheduling, and restoring MySQL, PostgreSQL, and MongoDB databases.

## Features

- **Database Engines:** Native utility adapters for MySQL (`mysqldump`/`mysql`), PostgreSQL (`pg_dump`/`pg_restore`/`psql` with `PG_CUSTOM` and `SQL_PLAIN`), and MongoDB (`mongodump`/`mongorestore` archive support).
- **Processing & Integrity:** Streaming GZIP compression, SHA-256 digest computation, and mandatory pre-restore integrity verification.
- **Metadata & History:** Embedded H2 (`AUTO_SERVER=TRUE`) as the metadata/history store, portable `.meta.json` sidecar manifests, and `--json` CLI export.
- **Storage Providers:** Atomic local storage with path-traversal protection and S3 storage using AWS SDK v2, streaming multipart uploads, and `DefaultCredentialsProvider`.
- **Scheduling & Retention:** Persistent Quartz JDBC JobStore on H2, concurrent-execution protection, transient-failure retries, and `maxBackups`/`maxAgeDays` retention policies.
- **Security:** Environment variable interpolation, masked logs, `PGPASSWORD` environment injection, and temporary owner-restricted credential files.
- **Containerization:** Multi-stage Docker build with Java 21 runtime and database-specific native client utilities.

## Prerequisites

For local development:

- Java 21
- Maven 3.9+
- Native database client utilities for the database engines being used

For Docker deployment:

- Docker Desktop or Docker Engine
- Docker Compose v2

## Quick Start

Clone the repository and build the project:

```powershell
git clone https://github.com/Sarthakn1690/DBVault.git
cd DBVault

mvn clean verify
```

Run the CLI:

```powershell
java -jar target\dbvault.jar --help
```

Validate the example configuration:

```powershell
java -jar target\dbvault.jar -c config\dbvault.example.yaml config validate
```

## CLI Command Reference

```text
dbvault [-hvV] [-c=<configPath>] <command>

config validate
    Validate YAML configuration and environment placeholders

backup   -t <target> [-f <format>] [-s LOCAL|S3] [--no-compress]

restore  -b <backupId> -t <target> --force [--drop-existing] [--skip-verify]

list     [-t <target>] [--json]

inspect  <backupId> [--json]

verify   <backupId>

schedule sync | list | pause <name> | resume <name> |
         delete <name> | start [--no-sync]
```

Use `dbvault <command> --help` for command-specific options.

## Docker Compose

DBVault includes a Docker environment for testing backups and restores against multiple database engines.

### Included services

| Service | Image | Purpose |
|---|---|---|
| DBVault | Custom Java 21 image | Backup CLI and scheduler |
| MySQL | `mysql:8.0` | MySQL backup and restore testing |
| PostgreSQL | `postgres:16-alpine` | PostgreSQL backup and restore testing |
| MongoDB | `mongo:7.0` | MongoDB backup and restore testing |
| LocalStack | `localstack/localstack:3.8` | Local AWS-compatible service for S3 testing |

### Start the environment

From the repository root:

```powershell
docker compose -f docker\docker-compose.yml up --build -d
```

Check running services:

```powershell
docker compose -f docker\docker-compose.yml ps
```

View DBVault logs:

```powershell
docker compose -f docker\docker-compose.yml logs -f dbvault
```

### Docker configuration

The Docker environment uses:

```text
docker/
    Dockerfile
    docker-compose.yml

config/
    dbvault.docker.yaml
```

The Dockerfile uses a multi-stage build:

1. Builds the application using Maven and Eclipse Temurin Java 21.
2. Creates a Java 21 runtime image.
3. Installs the native database utilities required by DBVault.
4. Runs the application as a non-root user.

The Docker-specific configuration uses Docker service hostnames (`mysql`, `postgres`, and `mongo`) instead of localhost.

### Database targets

The included Docker configuration provides these targets:

| Target | Database engine |
|---|---|
| `orders-mysql` | MySQL |
| `analytics-pg` | PostgreSQL |
| `catalog-mongo` | MongoDB |
| `orders-restore-test` | MySQL restore target |
| `analytics-restore-test` | PostgreSQL restore target |
| `catalog-restore-test` | MongoDB restore target |

### Run DBVault commands inside Docker

Create a MySQL backup:

```powershell
docker compose -f docker\docker-compose.yml exec dbvault java -jar /app/dbvault.jar -c /etc/dbvault/dbvault.yaml backup --target orders-mysql
```

List backups:

```powershell
docker compose -f docker\docker-compose.yml exec dbvault java -jar /app/dbvault.jar -c /etc/dbvault/dbvault.yaml list
```

Verify a backup:

```powershell
docker compose -f docker\docker-compose.yml exec dbvault java -jar /app/dbvault.jar -c /etc/dbvault/dbvault.yaml verify --backup-id <backup-id>
```

Restore a backup:

```powershell
docker compose -f docker\docker-compose.yml exec dbvault java -jar /app/dbvault.jar -c /etc/dbvault/dbvault.yaml restore --backup-id <backup-id> --target orders-restore-test --force
```

For an existing PostgreSQL restore target, use `--drop-existing` when replacing existing objects is intended.

### Persistent data

The Compose environment uses a named Docker volume:

```text
dbvault_data
```

DBVault stores its local backups, H2 metadata, and logs under its configured application data directory:

```text
/var/lib/dbvault
```

This allows data to persist across container recreation.

### Environment variables

The Compose configuration supports environment-based database credentials, including:

- `MYSQL_BACKUP_PASSWORD`
- `PG_BACKUP_PASSWORD`
- `MONGO_BACKUP_PASSWORD`

Development defaults are provided for local testing. Replace them with securely managed credentials before using the environment outside development.

**S3 note:** LocalStack is included in Docker Compose, but the supplied Docker configuration currently defaults to local storage. Enable and configure the S3 provider and bucket before using the Docker environment for S3 backups.

### Stop the environment

```powershell
docker compose -f docker\docker-compose.yml down
```

To remove the containers and persistent volumes:

```powershell
docker compose -f docker\docker-compose.yml down -v
```

**Warning:** The `-v` option deletes persistent Docker volume data, including DBVault's stored backups and metadata.

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Development Guide](docs/DEVELOPMENT.md)
- [Progress Tracker](docs/PROGRESS.md)
- [Requirements Specification](DBVault_REQUIREMENTS.md)

