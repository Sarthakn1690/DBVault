package com.dbvault.core.domain;

/**
 * Engine-specific backup artifact formats produced and consumed by database adapters.
 */
public enum BackupFormat {
    SQL_PLAIN(".sql"),
    PG_CUSTOM(".dump"),
    MONGODB_ARCHIVE(".archive");

    private final String fileExtension;

    BackupFormat(String fileExtension) {
        this.fileExtension = fileExtension;
    }

    public String fileExtension() {
        return fileExtension;
    }
}
