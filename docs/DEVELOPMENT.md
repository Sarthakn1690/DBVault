# DBVault Development Guide

## Prerequisites

- **JDK 21** (e.g., `C:\Program Files\Java\jdk-21.0.10`)
- **Apache Maven 3.9+** (`mvn`)
- **Git**
- **Docker** (required in Phase 3+ for Testcontainers integration tests and local database stacks)

> **Windows Note:** If `JAVA_HOME` is not set globally or multiple JDKs are installed, explicitly set `JAVA_HOME` to JDK 21 before running Maven.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
mvn -version
```

## Building and Running Tests

Compile, execute unit tests, and build the runnable shaded JAR (`target/dbvault.jar`):

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
mvn clean package
```

Run unit tests only:

```powershell
mvn test
```

## Running the CLI Locally

```powershell
& 'C:\Program Files\Java\jdk-21.0.10\bin\java.exe' -jar target\dbvault.jar --help
& 'C:\Program Files\Java\jdk-21.0.10\bin\java.exe' -jar target\dbvault.jar -c config\dbvault.example.yaml config validate
```

## Configuration & Secrets

- Start from [config/dbvault.example.yaml](../config/dbvault.example.yaml).
- Supply database passwords and cloud credentials via environment variables (`${VAR}` or `${VAR:default}`) rather than committing plaintext credentials.
