package com.dbvault.unit.adapters;

import com.dbvault.adapters.database.mongodb.MongoDbAdapter;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.RestoreOptions;
import com.dbvault.core.exception.DatabaseAdapterException;
import com.dbvault.core.spi.ProcessResult;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.core.spi.ProcessSpec;
import com.dbvault.process.SafeProcessRunner;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MongoDbAdapterTest {

    @Test
    void buildsArchiveCommandWithEphemeralPasswordConfigAndNoSecretInArgs() throws Exception {
        ProcessRunner mockRunner = mock(ProcessRunner.class);
        when(mockRunner.runStreamOutput(any(), any())).thenAnswer(inv -> {
            ProcessSpec spec = inv.getArgument(0);
            ByteArrayOutputStream out = inv.getArgument(1);
            Path cfg = spec.ephemeralFilesToCleanup().getFirst();
            assertThat(Files.exists(cfg)).isTrue();
            assertThat(Files.readString(cfg)).contains("password: \"M0ngo\\\"Pass\\\\1\"");
            out.write("BSON_ARCHIVE_DATA".getBytes(StandardCharsets.UTF_8));
            return new ProcessResult(0, "", "", Duration.ofMillis(25));
        });

        MongoDbAdapter adapter = new MongoDbAdapter();
        DatabaseTarget target = new DatabaseTarget(
                "catalog-mongo",
                DatabaseType.MONGODB,
                "mongo.internal",
                27017,
                "catalog",
                "admin",
                "M0ngo\"Pass\\1",
                "/usr/bin/mongodump",
                null,
                Map.of("authSource", "admin", "oplog", "true", "readPreference", "secondaryPreferred")
        );

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        adapter.executeBackup(target, BackupFormat.MONGODB_ARCHIVE, output, mockRunner);

        ArgumentCaptor<ProcessSpec> captor = ArgumentCaptor.forClass(ProcessSpec.class);
        verify(mockRunner).runStreamOutput(captor.capture(), eq(output));
        ProcessSpec spec = captor.getValue();

        assertThat(spec.command())
                .contains("/usr/bin/mongodump", "--host=mongo.internal", "--port=27017",
                        "--db=catalog", "--username=admin", "--authenticationDatabase=admin",
                        "--oplog", "--readPreference=secondaryPreferred", "--archive")
                .anyMatch(arg -> arg.startsWith("--config="))
                .noneMatch(arg -> arg.contains("M0ngo"));
        assertThat(spec.sensitiveValues()).contains("M0ngo\"Pass\\1");
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("BSON_ARCHIVE_DATA");

        for (Path p : spec.ephemeralFilesToCleanup()) {
            Files.deleteIfExists(p);
        }
    }

    @Test
    void rejectsUnsupportedFormatOrWrongEngineType() {
        MongoDbAdapter adapter = new MongoDbAdapter();
        ProcessRunner runner = new SafeProcessRunner();

        DatabaseTarget mongoTarget = new DatabaseTarget(
                "mongo", DatabaseType.MONGODB, "localhost", 27017, "app",
                "user", "pass", null, null, Map.of()
        );
        DatabaseTarget mysqlTarget = new DatabaseTarget(
                "mysql", DatabaseType.MYSQL, "localhost", 3306, "app",
                "user", "pass", null, null, Map.of()
        );

        assertThatThrownBy(() -> adapter.executeBackup(
                mongoTarget, BackupFormat.SQL_PLAIN, new ByteArrayOutputStream(), runner
        )).isInstanceOf(DatabaseAdapterException.class);

        assertThatThrownBy(() -> adapter.executeBackup(
                mysqlTarget, BackupFormat.MONGODB_ARCHIVE, new ByteArrayOutputStream(), runner
        )).isInstanceOf(DatabaseAdapterException.class);
    }

    @Test
    void buildsSecureMongorestoreArchiveCommandWithDropFlag() throws Exception {
        ProcessRunner mockRunner = mock(ProcessRunner.class);
        when(mockRunner.runStreamInput(any(), any()))
                .thenReturn(new ProcessResult(0, "", "", Duration.ofMillis(10)));

        MongoDbAdapter adapter = new MongoDbAdapter();
        DatabaseTarget target = new DatabaseTarget(
                "catalog-mongo", DatabaseType.MONGODB, "mongo.internal", 27017, "catalog",
                "admin", "MongoRestorePass", null, "/usr/bin/mongorestore", Map.of("authSource", "admin")
        );

        ByteArrayInputStream archiveIn = new ByteArrayInputStream("BSON".getBytes(StandardCharsets.UTF_8));
        adapter.executeRestore(target, BackupFormat.MONGODB_ARCHIVE, archiveIn, new RestoreOptions(true, true, Map.of()), mockRunner);

        ArgumentCaptor<ProcessSpec> captor = ArgumentCaptor.forClass(ProcessSpec.class);
        verify(mockRunner).runStreamInput(captor.capture(), eq(archiveIn));
        ProcessSpec spec = captor.getValue();

        assertThat(spec.command())
                .contains("/usr/bin/mongorestore", "--host=mongo.internal", "--port=27017",
                        "--username=admin", "--authenticationDatabase=admin", "--drop",
                        "--nsInclude=catalog.*", "--archive")
                .anyMatch(arg -> arg.startsWith("--config="))
                .noneMatch(arg -> arg.contains("MongoRestorePass"));

        for (Path p : spec.ephemeralFilesToCleanup()) {
            Files.deleteIfExists(p);
        }
    }

    @Test
    void remapsMongoNamespaceWhenSourceDatabaseDiffersFromRestoreTarget() throws Exception {
        ProcessRunner mockRunner = mock(ProcessRunner.class);
        when(mockRunner.runStreamInput(any(), any()))
                .thenReturn(new ProcessResult(0, "", "", Duration.ofMillis(10)));

        MongoDbAdapter adapter = new MongoDbAdapter();
        DatabaseTarget target = new DatabaseTarget(
                "catalog-restore", DatabaseType.MONGODB, "mongo.internal", 27017, "catalog_restore_test",
                null, null, null, "/usr/bin/mongorestore", Map.of()
        );

        ByteArrayInputStream archiveIn = new ByteArrayInputStream("BSON".getBytes(StandardCharsets.UTF_8));
        adapter.executeRestore(
                target,
                BackupFormat.MONGODB_ARCHIVE,
                archiveIn,
                new RestoreOptions(true, false, Map.of("sourceDatabase", "catalog")),
                mockRunner
        );

        ArgumentCaptor<ProcessSpec> captor = ArgumentCaptor.forClass(ProcessSpec.class);
        verify(mockRunner).runStreamInput(captor.capture(), eq(archiveIn));
        assertThat(captor.getValue().command())
                .contains("--nsFrom=catalog.*", "--nsTo=catalog_restore_test.*", "--archive")
                .doesNotContain("--nsInclude=catalog_restore_test.*");
    }
}
