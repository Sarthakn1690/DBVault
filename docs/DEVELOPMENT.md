# DBVault Development Guide

## Prerequisites

- **JDK 21** (Eclipse Temurin or another compatible distribution)
- **Apache Maven 3.9+**
- **Git**
- **Docker Desktop / Docker Engine**
- **Docker Compose v2**

Docker is required for running the containerized integration tests and the local multi-database environment.

### Windows Configuration

If `JAVA_HOME` is not configured globally or multiple JDK versions are installed, explicitly select JDK 21 before building.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
mvn -version
java -version
```

Confirm that Maven uses Java 21.

## Building and Testing

Run the complete Maven validation lifecycle:

```powershell
mvn clean verify
```

This performs compilation, unit testing, integration testing, and package verification.

Build the runnable shaded JAR without running the full verification lifecycle:

```powershell
mvn clean package
```

Run unit tests independently:

```powershell
mvn test
```

The packaged application is generated at:

```text
target/dbvault.jar
```

### Integration Tests

Integration tests use Testcontainers to validate database and storage integrations.

The integration test classes include:

- `MySqlAdapterIT`
- `PostgresAdapterIT`
- `MongoDbAdapterIT`
- `S3StorageProviderIT`

Docker must be available for Testcontainers to execute the container-dependent tests. Tests configured with `disabledWithoutDocker` can be skipped when Docker is unavailable.

The GitHub Actions workflow is located at:

[.github/workflows/ci.yml](../.github/workflows/ci.yml)

It runs the Maven verification lifecycle in CI.

## Running the CLI Locally

Display available commands:

```powershell
java -jar target\dbvault.jar --help
```

Validate the example configuration:

```powershell
java -jar target\dbvault.jar -c config\dbvault.example.yaml config validate
```

For command-specific options:

```powershell
java -jar target\dbvault.jar backup --help
java -jar target\dbvault.jar restore --help
java -jar target\dbvault.jar schedule --help
```

## Configuration and Secrets

DBVault uses YAML configuration files to define:

- Database connection targets
- Storage providers
- Retention policies
- Scheduling configuration
- Metadata persistence

Available configuration profiles:

| File | Purpose |
|---|---|
| `config/dbvault.example.yaml` | Local host-based development |
| `config/dbvault.docker.yaml` | Docker Compose environment |

### Environment Variables

Database passwords and cloud credentials should be supplied through environment variables rather than committed as plaintext secrets.

Supported interpolation formats include:

```yaml
password: "${DB_PASSWORD}"
```

and:

```yaml
password: "${DB_PASSWORD:development-default}"
```

Development defaults should never be treated as production credentials.

## Docker Development Environment

The repository includes a multi-stage Dockerfile and a Docker Compose configuration for local multi-database testing.

### Build and Start

From the repository root:

```powershell
docker compose -f docker\docker-compose.yml up --build -d
```

This builds the DBVault image and starts the configured services.

### Check Service Status

```powershell
docker compose -f docker\docker-compose.yml ps
```

### View DBVault Logs

```powershell
docker compose -f docker\docker-compose.yml logs -f dbvault
```

### Execute DBVault Commands

Run a backup inside the DBVault container:

```powershell
docker compose -f docker\docker-compose.yml exec dbvault java -jar /app/dbvault.jar -c /etc/dbvault/dbvault.yaml backup --target orders-mysql
```

List available backups:

```powershell
docker compose -f docker\docker-compose.yml exec dbvault java -jar /app/dbvault.jar -c /etc/dbvault/dbvault.yaml list
```

Verify a backup:

```powershell
docker compose -f docker\docker-compose.yml exec dbvault java -jar /app/dbvault.jar -c /etc/dbvault/dbvault.yaml verify --backup-id <backup-id>
```

### Persistent Storage

The DBVault container stores application data under:

```text
/var/lib/dbvault
```

The named Docker volume `dbvault_data` persists backups, metadata, and application data across container recreation.

### Stop Services

Stop and remove the Compose containers:

```powershell
docker compose -f docker\docker-compose.yml down
```

Remove containers and persistent volumes:

```powershell
docker compose -f docker\docker-compose.yml down -v
```

**Warning:** Removing volumes permanently deletes the persisted DBVault data and database contents stored in Docker volumes.

### LocalStack and S3

LocalStack is included in the Compose environment for local AWS-compatible service testing.

The supplied Docker configuration currently uses local storage by default. S3 operations require explicit provider configuration and bucket setup.

## Development Workflow

A recommended development workflow:

1. Pull the latest repository changes.
2. Make changes within the appropriate application module.
3. Run relevant unit tests.
4. Run `mvn clean verify`.
5. Validate Docker-related changes using Docker Compose where applicable.
6. Review the Git diff and commit changes with descriptive messages.

Keep generated build artifacts, local credentials, temporary files, and environment-specific configuration out of version control.

## Related Documentation

- [Architecture](ARCHITECTURE.md)
- [Progress Tracker](PROGRESS.md)
- [Requirements Specification](../DBVault_REQUIREMENTS.md)
- [Main README](../README.md)