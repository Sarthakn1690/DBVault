package com.dbvault.core.domain;

import java.util.Map;
import java.util.Objects;

/**
 * Engine-specific options controlling restoration safety and overwrite behavior.
 */
public record RestoreOptions(
        boolean forceOverwrite,
        boolean dropExisting,
        Map<String, String> engineOptions
) {
    public RestoreOptions {
        engineOptions = engineOptions == null ? Map.of() : Map.copyOf(engineOptions);
    }

    public static RestoreOptions safeDefaults() {
        return new RestoreOptions(false, false, Map.of());
    }
}
