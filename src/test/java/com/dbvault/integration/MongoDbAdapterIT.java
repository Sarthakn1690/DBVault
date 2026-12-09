package com.dbvault.integration;

import com.dbvault.adapters.database.ToolLocator;
import com.dbvault.adapters.database.mongodb.MongoDbAdapter;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.process.SafeProcessRunner;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.bson.Document;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real containerized MongoDB backup integration test using Testcontainers.
 * Automatically skipped when Docker is unavailable or {@code mongodump} is not installed locally.
 */
@Testcontainers(disabledWithoutDocker = true)
class MongoDbAdapterIT {

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7.0");

    @Test
    void executesRealMongodumpAgainstContainerizedMongoDb() {
        String mongodumpPath = ToolLocator.resolveExecutable(null, "mongodump");
        Assumptions.assumeTrue(
                Files.isRegularFile(Path.of(mongodumpPath)),
                "Local mongodump client binary not installed on host PATH"
        );

        try (MongoClient client = MongoClients.create(MONGO.getConnectionString())) {
            client.getDatabase("catalog")
                    .getCollection("products")
                    .insertOne(new Document("_id", 1).append("sku", "SKU-MONGO-1"));
        }

        DatabaseTarget target = new DatabaseTarget(
                "it-mongo",
                DatabaseType.MONGODB,
                MONGO.getHost(),
                MONGO.getMappedPort(27017),
                "catalog",
                null,
                null,
                mongodumpPath,
                null,
                Map.of()
        );

        ByteArrayOutputStream dumpOut = new ByteArrayOutputStream();
        new MongoDbAdapter().executeBackup(target, BackupFormat.MONGODB_ARCHIVE, dumpOut, new SafeProcessRunner());

        assertThat(dumpOut.size()).isGreaterThan(0);
    }
}
