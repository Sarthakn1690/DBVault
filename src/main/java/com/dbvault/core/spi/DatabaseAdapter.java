package com.dbvault.core.spi;

import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.DatabaseCapabilities;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.RestoreOptions;
import com.dbvault.core.domain.ToolCheckResult;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * Engine-specific database backup and restoration contract backed by native utilities.
 */
public interface DatabaseAdapter {

    DatabaseType supportedType();

    DatabaseCapabilities capabilities();

    ToolCheckResult verifyTools(DatabaseTarget target, ProcessRunner processRunner);

    void executeBackup(
            DatabaseTarget target,
            BackupFormat format,
            OutputStream dumpOutput,
            ProcessRunner processRunner
    );

    void executeRestore(
            DatabaseTarget target,
            BackupFormat format,
            InputStream dumpInput,
            RestoreOptions options,
            ProcessRunner processRunner
    );
}
