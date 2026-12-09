package com.dbvault.unit.core;

import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.DatabaseCapabilities;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.spi.ProcessSpec;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DomainModelsTest {

    @Test
    void databaseTargetMasksPasswordInToString() {
        DatabaseTarget target = new DatabaseTarget(
                "prod-pg",
                DatabaseType.POSTGRESQL,
                "db.internal",
                5432,
                "appdb",
                "backup",
                "SuperSecretPassword!",
                null,
                null,
                Map.of("sslmode", "require")
        );

        assertThat(target.toString())
                .doesNotContain("SuperSecretPassword!")
                .contains("password=******");
    }

    @Test
    void processSpecRedactsSensitiveCommandValues() {
        ProcessSpec spec = new ProcessSpec(
                List.of("mongodump", "--uri=mongodb://user:TopSecret123@localhost:27017/app", "--archive"),
                Map.of(),
                null,
                Duration.ofMinutes(5),
                Set.of("TopSecret123"),
                List.of()
        );

        assertThat(spec.redactedCommandLine())
                .doesNotContain("TopSecret123")
                .contains("mongodb://user:******@localhost:27017/app");
    }

    @Test
    void databaseCapabilitiesRequiresDefaultFormatInSupportedSet() {
        assertThatThrownBy(() -> new DatabaseCapabilities(
                DatabaseType.MYSQL,
                Set.of(BackupFormat.SQL_PLAIN),
                BackupFormat.PG_CUSTOM,
                true,
                false,
                true,
                "mysqldump",
                "mysql"
        )).isInstanceOf(IllegalArgumentException.class);
    }
}
