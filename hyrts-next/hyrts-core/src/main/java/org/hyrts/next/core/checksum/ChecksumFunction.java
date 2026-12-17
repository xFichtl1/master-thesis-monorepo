/*
 * Pluggable hash function over byte streams used for header/file/method smart checksums, so the
 * algorithm (e.g. CRC64, SHA-256, xxHash-like) can change without touching parser or store
 * code.
 */
package org.hyrts.next.core.checksum;

import java.nio.charset.StandardCharsets;

public interface ChecksumFunction {

    void update(byte[] data, int offset, int length);

    byte[] digest();

    default void update(byte[] data) {
        update(data, 0, data.length);
    }

    default void update(String value) {
        update(value.getBytes(StandardCharsets.UTF_8));
    }

    default void update(int value) {
        update(new byte[] {(byte) (value >>> 24), (byte) (value >>> 16), (byte) (value >>> 8), (byte) value});
    }

    /** Hex-encodes {@link #digest()}. Consumes the underlying digest's state. */
    default String digestHex() {
        byte[] digest = digest();
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            hex.append(Character.forDigit((b >> 4) & 0xF, 16));
            hex.append(Character.forDigit(b & 0xF, 16));
        }
        return hex.toString();
    }

    interface Factory {
        ChecksumFunction newInstance();
    }
}
