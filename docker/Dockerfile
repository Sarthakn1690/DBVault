# Stage 1: Build DBVault shaded CLI JAR
FROM maven:3.9.9-eclipse-temurin-21 AS builder
WORKDIR /build
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean package -DskipTests

# Stage 2: Runtime image with Java 21 + native database client utilities
FROM eclipse-temurin:21-jre-jammy AS runtime


RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates \
    curl \
    gnupg \
    default-mysql-client \
    && install -d /usr/share/postgresql-common/pgdg \
    && curl -fsSL https://www.postgresql.org/media/keys/ACCC4CF8.asc \
       | gpg --dearmor -o /usr/share/postgresql-common/pgdg/apt.postgresql.org.gpg \
    && echo "deb [signed-by=/usr/share/postgresql-common/pgdg/apt.postgresql.org.gpg] https://apt.postgresql.org/pub/repos/apt jammy-pgdg main" \
       > /etc/apt/sources.list.d/pgdg.list \
    && curl -fsSL https://pgp.mongodb.com/server-7.0.asc \
       | gpg --dearmor -o /usr/share/keyrings/mongodb-server-7.0.gpg \
    && echo "deb [signed-by=/usr/share/keyrings/mongodb-server-7.0.gpg] https://repo.mongodb.org/apt/ubuntu jammy/mongodb-org/7.0 multiverse" \
       > /etc/apt/sources.list.d/mongodb-org-7.0.list \
    && apt-get update \
    && apt-get install -y --no-install-recommends \
       postgresql-client-16 \
       mongodb-database-tools \
    && rm -rf /var/lib/apt/lists/*


RUN useradd --create-home --shell /bin/bash dbvault \
    && mkdir -p /var/lib/dbvault/backups /var/lib/dbvault/logs /etc/dbvault \
    && chown -R dbvault:dbvault /var/lib/dbvault /etc/dbvault

USER dbvault
WORKDIR /app
COPY --from=builder /build/target/dbvault.jar /app/dbvault.jar

ENV DBVAULT_HOME=/var/lib/dbvault
ENV DBVAULT_LOG_DIR=/var/lib/dbvault/logs

ENTRYPOINT ["java", "-jar", "/app/dbvault.jar"]
CMD ["--help"]
