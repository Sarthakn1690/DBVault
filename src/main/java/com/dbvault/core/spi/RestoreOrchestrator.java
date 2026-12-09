package com.dbvault.core.spi;

import com.dbvault.core.domain.RestoreRequest;
import com.dbvault.core.domain.RestoreResult;

/**
 * Independent restore orchestration contract.
 */
public interface RestoreOrchestrator {

    RestoreResult executeRestore(RestoreRequest request);
}
