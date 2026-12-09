package com.dbvault.core.spi;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * Streaming compression and decompression contract (GZIP).
 */
public interface CompressionService {

    OutputStream wrapForCompression(OutputStream destination);

    InputStream wrapForDecompression(InputStream source);
}
