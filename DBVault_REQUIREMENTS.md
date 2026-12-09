# DBVault — Database Backup & Recovery CLI

**Project Type:** Production-oriented Java application  
**Language:** Java 21  
**Build Tool:** Maven  
**Development Approach:** AI-assisted Vibe Coding

## 1. Project Vision

DBVault is an extensible command-line utility that provides a unified workflow for backing up, restoring, verifying, scheduling and managing databases.

The goal is to build a genuinely functional, production-oriented developer tool with reliable backup operations, secure storage, fault handling and an extensible architecture.

## 2. Core Features

### Database Support
- MySQL
- PostgreSQL
- MongoDB

Each database must have an independent adapter implementing a common backup and restore contract. Use appropriate native database utilities rather than implementing unreliable generic backup mechanisms.

### Backup Management
- Full database backups.
- Automated backup execution.
- Compression using GZIP.
- SHA-256 integrity verification.
- Backup metadata and history.
- Configurable retention policies.

### Storage
- Local filesystem storage.
- AWS S3 cloud storage.
- Extensible storage-provider architecture.

### Automation
- Recurring backup schedules.
- Scheduling and execution history.
- Failure handling and retry mechanisms where safe.
- Prevention of unintended overlapping jobs.

### Restoration
- Restore backups to supported databases.
- Verify backup integrity before restoration.
- Protect against accidental data overwrites.

### CLI
Provide intuitive commands for:
- Backup
- Restore
- List backups
- Inspect backup metadata
- Verify backups
- Manage schedules
- Validate configuration

## 3. Technology Stack

| Component | Technology |
|---|---|
| Language | Java 21 |
| Build | Maven |
| CLI | Picocli |
| Configuration | YAML |
| Logging | SLF4J + Logback |
| Scheduling | Quartz |
| Compression | GZIP |
| Cloud Storage | AWS SDK v2 (S3) |
| Testing | JUnit 5, Mockito |
| Integration Testing | Testcontainers |
| Containerization | Docker Compose |
| CI/CD | GitHub Actions |

Dependencies can be adjusted when justified by technical requirements.

## 4. Architecture and Engineering Standards

Build DBVault as a modular monolithic application.

Maintain clear separation between:
- CLI and command handling.
- Backup orchestration.
- Database adapters.
- Storage providers.
- Compression and integrity services.
- Scheduling and retention.
- Configuration and metadata management.

Engineering principles:
- SOLID and clean architecture.
- Dependency inversion and appropriate abstractions.
- Low coupling and high cohesion.
- Secure credential management.
- Safe external process execution.
- Streaming support for large backups.
- Proper exception handling and structured logging.
- Cross-platform compatibility where supported.

Do not introduce microservices, Kafka, Redis or Kubernetes without a genuine requirement. Avoid unnecessary abstractions and overengineering.

## 5. AI-Assisted Development Rules

The entire project will be developed through Antigravity using AI-assisted vibe coding.

Act as a senior software engineering team responsible for architecture, implementation, debugging, testing, refactoring and documentation.

Strict rules:

1. Inspect the existing workspace before making changes.
2. Implement the project in small, independently verifiable milestones.
3. Generate and maintain all source code autonomously.
4. Do not ask the user to manually write code.
5. Make reasonable engineering decisions independently.
6. Ask for approval only for significant architectural, security or destructive decisions.
7. Compile and execute relevant tests after every meaningful implementation.
8. Fix errors rather than hiding them or weakening tests.
9. Never use fake implementations or claim unverified functionality as complete.
10. Never overwrite or delete existing work without approval.
11. Maintain meaningful Git commits.
12. Keep technical documentation synchronized with implementation.
13. Prioritize correctness, security and maintainability over development speed.

AI-generated code must meet production-oriented engineering standards.

## 6. Development Milestones

**Phase 1 — Architecture**
- Requirements analysis.
- System architecture.
- Component design.
- Project structure and dependency selection.

**Phase 2 — Foundation**
- Maven project.
- CLI framework.
- Configuration and logging.
- Core domain models and interfaces.

**Phase 3 — Database Backup Engine**
- MySQL adapter.
- PostgreSQL adapter.
- MongoDB adapter.
- Unified backup orchestration.

**Phase 4 — Backup Processing**
- Compression.
- Checksums and verification.
- Metadata and backup history.

**Phase 5 — Storage**
- Local filesystem.
- AWS S3 integration.

**Phase 6 — Recovery and Automation**
- Database restoration.
- Quartz scheduling.
- Retention policies.
- Failure handling.

**Phase 7 — Production Readiness**
- Unit and integration testing.
- Docker integration.
- Security and performance improvements.
- GitHub Actions.
- Documentation and release preparation.

## 7. Quality and Acceptance Criteria

The project is not complete merely because it compiles.

It must demonstrate:

- Successful real backups of MySQL, PostgreSQL and MongoDB.
- Successful restoration of those backups.
- Backup integrity verification.
- Functional local and AWS S3 storage.
- Persistent scheduled jobs.
- Reliable failure handling.
- Secure credential management.
- Automated tests and reproducible setup instructions.

Maintain the following documentation throughout development:

- `README.md` — project overview and usage.
- `docs/ARCHITECTURE.md` — architecture and design decisions.
- `docs/PROGRESS.md` — completed work, current milestone and next tasks.
- `docs/DEVELOPMENT.md` — setup, build and testing instructions.

## 8. First Instruction

Read this specification completely and treat it as the permanent source of truth for DBVault.

Inspect the existing workspace and begin with Phase 1 only.

Present the proposed architecture, component responsibilities, project structure, technology decisions and implementation roadmap.

Identify technical risks and questionable assumptions.

Do not generate application source code or modify existing files until the user approves the architecture.

After approval, implement the project milestone by milestone, maintaining progress documentation throughout development.
