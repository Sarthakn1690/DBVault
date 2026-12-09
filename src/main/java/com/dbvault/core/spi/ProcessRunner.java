package com.dbvault.core.spi;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * Safe external process execution contract supporting streaming I/O, concurrent stderr/stdout
 * draining, timeouts, credential protection, and descendant process tree cleanup.
 */
public interface ProcessRunner {

    ProcessResult runCapture(ProcessSpec spec);

    ProcessResult runStreamOutput(ProcessSpec spec, OutputStream stdoutSink);

    ProcessResult runStreamInput(ProcessSpec spec, InputStream stdinSource);
}
