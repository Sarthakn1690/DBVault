package com.dbvault.persistence;

import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.exception.MetadataPersistenceException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * JSON serializer exclusively for portable backup sidecar manifests ({@code .meta.json})
 * and CLI {@code --json} export output.
 */
public final class BackupManifestJsonSerializer {

    private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper mapper;

    public BackupManifestJsonSerializer() {
        this.mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(SerializationFeature.INDENT_OUTPUT);
    }

    public String toJson(BackupMetadata metadata) {
        Objects.requireNonNull(metadata, "metadata must not be null");
        try {
            return mapper.writeValueAsString(metadata);
        } catch (IOException ex) {
            throw new MetadataPersistenceException("Failed to serialize backup manifest to JSON", ex);
        }
    }

    public String toJsonList(List<BackupMetadata> backups) {
        Objects.requireNonNull(backups, "backups must not be null");
        try {
            return mapper.writeValueAsString(backups);
        } catch (IOException ex) {
            throw new MetadataPersistenceException("Failed to serialize backup list to JSON", ex);
        }
    }

    public void writeToStream(OutputStream out, BackupMetadata metadata) {
        Objects.requireNonNull(out, "out must not be null");
        Objects.requireNonNull(metadata, "metadata must not be null");
        try {
            mapper.writeValue(out, metadata);
        } catch (IOException ex) {
            throw new MetadataPersistenceException("Failed to write backup manifest JSON", ex);
        }
    }

    public BackupMetadata fromJson(String json) {
        try {
            return mapper.readValue(json, BackupMetadata.class);
        } catch (IOException ex) {
            throw new MetadataPersistenceException("Failed to deserialize backup manifest JSON", ex);
        }
    }

    public BackupMetadata fromStream(InputStream in) {
        Objects.requireNonNull(in, "in must not be null");
        try {
            return mapper.readValue(in, BackupMetadata.class);
        } catch (IOException ex) {
            throw new MetadataPersistenceException("Failed to read backup manifest JSON stream", ex);
        }
    }

    public String serializeMap(Map<String, String> values) {
        try {
            return mapper.writeValueAsString(values == null ? Map.of() : values);
        } catch (IOException ex) {
            throw new MetadataPersistenceException("Failed to serialize engine metadata map", ex);
        }
    }

    public Map<String, String> deserializeMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return mapper.readValue(json, STRING_MAP_TYPE);
        } catch (IOException ex) {
            throw new MetadataPersistenceException("Failed to deserialize engine metadata map", ex);
        }
    }
}
