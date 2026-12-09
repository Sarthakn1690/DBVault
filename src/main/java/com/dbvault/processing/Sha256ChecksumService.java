package com.dbvault.processing;

import com.dbvault.core.exception.IntegrityVerificationException;
import com.dbvault.core.spi.ChecksumService;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Streaming SHA-256 implementation of {@link ChecksumService}.
 */
public final class Sha256ChecksumService implements ChecksumService {

    private static final int BUFFER_SIZE = 65_536;

    @Override
    public String computeSha256(InputStream source) {
        Objects.requireNonNull(source, "source must not be null");
        MessageDigest digest = newSha256Digest();
        byte[] buffer = new byte[BUFFER_SIZE];
        try {
            int read;
            while ((read = source.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException ex) {
            throw new IntegrityVerificationException("Failed to compute SHA-256 checksum", ex);
        }
    }

    @Override
    public HashingOutputStream wrapForHashing(OutputStream destination) {
        Objects.requireNonNull(destination, "destination must not be null");
        return new Sha256HashingOutputStream(destination, newSha256Digest());
    }

    private static MessageDigest newSha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable in JVM", ex);
        }
    }

    private static final class Sha256HashingOutputStream extends HashingOutputStream {
        private final DigestOutputStream delegate;
        private final MessageDigest digest;
        private long count;
        private String cachedHex;

        private Sha256HashingOutputStream(OutputStream destination, MessageDigest digest) {
            this.digest = digest;
            this.delegate = new DigestOutputStream(destination, digest);
        }

        @Override
        public void write(int b) throws IOException {
            delegate.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            delegate.write(b, off, len);
            count += len;
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
            if (cachedHex == null) {
                cachedHex = HexFormat.of().formatHex(digest.digest());
            }
        }

        @Override
        public String sha256Hex() {
            if (cachedHex == null) {
                cachedHex = HexFormat.of().formatHex(digest.digest());
            }
            return cachedHex;
        }

        @Override
        public long bytesWritten() {
            return count;
        }
    }
}
