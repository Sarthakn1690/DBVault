package com.dbvault.unit.config;

import com.dbvault.config.EnvInterpolator;
import com.dbvault.core.exception.ConfigurationException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnvInterpolatorTest {

    @Test
    void resolvesRequiredAndDefaultPlaceholders() {
        Map<String, String> env = Map.of(
                "DB_PASS", "s3cr3t:with#chars",
                "DB_HOST", "db.internal"
        );
        EnvInterpolator interpolator = new EnvInterpolator(env::get);

        assertThat(interpolator.resolveString("postgres://${DB_HOST}:5432/${DB_PORT:5432}"))
                .isEqualTo("postgres://db.internal:5432/5432");
        assertThat(interpolator.resolveString("${DB_PASS}"))
                .isEqualTo("s3cr3t:with#chars");
    }

    @Test
    void throwsWhenRequiredEnvVarIsMissing() {
        EnvInterpolator interpolator = new EnvInterpolator(key -> null);

        assertThatThrownBy(() -> interpolator.resolveString("${MISSING_SECRET}"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("MISSING_SECRET");
    }
}
