package com.dbvault.core.spi;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * Streaming SHA-256 digest computation and verification contract.
 */
public interface ChecksumService {

    String computeSha256(InputStream source);

    HashingOutputStream wrapForHashing(OutputStream destination);

    /**
     * Output stream wrapper that computes a SHA-256 digest and byte count as bytes flow through.
     */
    abstract class HashingOutputStream extends OutputStream {
        public abstract String sha256Hex();

        public abstract long bytesWritten();
    }
}
