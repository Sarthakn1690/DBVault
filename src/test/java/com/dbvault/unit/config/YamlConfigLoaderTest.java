package com.dbvault.unit.config;

import com.dbvault.config.ConfigValidator;
import com.dbvault.config.DbVaultConfig;
import com.dbvault.config.EnvInterpolator;
import com.dbvault.config.YamlConfigLoader;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.ConfigurationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class YamlConfigLoaderTest {

    @TempDir
    Path tempDir;

    @Test
    void loadsExampleConfigAndValidatesSuccessfully() {
        Path examplePath = Path.of("config/dbvault.example.yaml");
        YamlConfigLoader loader = new YamlConfigLoader(new EnvInterpolator(key -> null));

        DbVaultConfig config = loader.load(examplePath);
        ConfigValidator.ValidationResult result = new ConfigValidator().validate(config);

        assertThat(result.isValid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(config.getStorage().getDefaultProvider()).isEqualTo(StorageType.LOCAL);
        assertThat(config.getDatabases()).containsKeys("orders-mysql", "analytics-pg", "catalog-mongo");
        assertThat(config.toDatabaseTarget("orders-mysql").type()).isEqualTo(DatabaseType.MYSQL);
    }

    @Test
    void rejectsUnknownYamlProperties() throws Exception {
        Path badConfig = tempDir.resolve("bad.yaml");
        Files.writeString(badConfig, """
                storage:
                  defaultProvider: LOCAL
                unknownField: true
                """);

        YamlConfigLoader loader = new YamlConfigLoader();
        assertThatThrownBy(() -> loader.load(badConfig))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Failed to parse YAML");
    }

    @Test
    void rejectsMissingConfigFile() {
        YamlConfigLoader loader = new YamlConfigLoader();
        assertThatThrownBy(() -> loader.load(tempDir.resolve("nonexistent.yaml")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("not found");
    }
}
