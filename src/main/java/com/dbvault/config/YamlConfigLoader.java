package com.dbvault.config;

import com.dbvault.core.exception.ConfigurationException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Loads and deserializes {@link DbVaultConfig} from YAML files with environment interpolation.
 */
public final class YamlConfigLoader {

    private final ObjectMapper yamlMapper;
    private final EnvInterpolator interpolator;

    public YamlConfigLoader() {
        this(new EnvInterpolator());
    }

    public YamlConfigLoader(EnvInterpolator interpolator) {
        this.interpolator = interpolator;
        this.yamlMapper = new ObjectMapper(new YAMLFactory())
                .registerModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
    }

    public DbVaultConfig load(Path configPath) {
        if (configPath == null) {
            throw new ConfigurationException("Configuration file path must not be null");
        }
        if (!Files.exists(configPath) || !Files.isRegularFile(configPath)) {
            throw new ConfigurationException("Configuration file not found: " + configPath);
        }
        try {
            JsonNode tree = yamlMapper.readTree(configPath.toFile());
            if (tree == null || tree.isNull()) {
                throw new ConfigurationException("Configuration file is empty: " + configPath);
            }
            JsonNode resolvedTree = interpolator.interpolate(tree);
            return yamlMapper.treeToValue(resolvedTree, DbVaultConfig.class);
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to parse YAML configuration at " + configPath + ": " + ex.getMessage(), ex);
        }
    }
}
