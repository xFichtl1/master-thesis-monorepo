/* Thin streaming wrapper overjava.security.MessageDigest("SHA-256"). */
package org.hyrts.next.core.checksum;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class Sha256ChecksumFunction implements ChecksumFunction {

    public static final Factory FACTORY = Sha256ChecksumFunction::new;

    private final MessageDigest digest;

    public Sha256ChecksumFunction() {
        try {
            this.digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    @Override
    public void update(byte[] data, int offset, int length) {
        digest.update(data, offset, length);
    }

    @Override
    public byte[] digest() {
        return digest.digest();
    }
}
