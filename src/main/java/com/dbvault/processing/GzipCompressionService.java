package com.dbvault.processing;

import com.dbvault.core.exception.DbVaultException;
import com.dbvault.core.spi.CompressionService;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Streaming GZIP implementation of {@link CompressionService}.
 */
public final class GzipCompressionService implements CompressionService {

    private static final int BUFFER_SIZE = 65_536;

    @Override
    public OutputStream wrapForCompression(OutputStream destination) {
        Objects.requireNonNull(destination, "destination must not be null");
        try {
            return new GZIPOutputStream(destination, BUFFER_SIZE);
        } catch (IOException ex) {
            throw new DbVaultException("Failed to initialize GZIP compression stream", ex);
        }
    }

    @Override
    public InputStream wrapForDecompression(InputStream source) {
        Objects.requireNonNull(source, "source must not be null");
        try {
            return new GZIPInputStream(source, BUFFER_SIZE);
        } catch (IOException ex) {
            throw new DbVaultException("Failed to initialize GZIP decompression stream", ex);
        }
    }
}
