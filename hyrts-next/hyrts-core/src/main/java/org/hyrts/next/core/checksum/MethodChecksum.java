/* One method's smart checksum plus the static/instance tag needed to classify it.*/
package org.hyrts.next.core.checksum;

public final class MethodChecksum {

    private static final long[] NO_BLOCKS = new long[0];

    private final String checksumHex;
    private final boolean isStatic;
    private final boolean isPrivate;
    private final long[] blockChecksums;

    /** A method checksummed without block fingerprints, i.e. anything below CoverageLevel.BLOCK. */
    public MethodChecksum(String checksumHex, boolean isStatic, boolean isPrivate) {
        this(checksumHex, isStatic, isPrivate, NO_BLOCKS);
    }

    public MethodChecksum(String checksumHex, boolean isStatic, boolean isPrivate, long[] blockChecksums) {
        this.checksumHex = checksumHex;
        this.isStatic = isStatic;
        this.isPrivate = isPrivate;
        this.blockChecksums = blockChecksums.length == 0 ? NO_BLOCKS : blockChecksums.clone();
    }

    /**
     * One checksum per basic block, in BlockIdentifier's id order, or EMPTY when this method was
     * checksummed without block fingerprints (see BlockChecksummer).
     */
    public long[] blockChecksums() {
        return blockChecksums.length == 0 ? NO_BLOCKS : blockChecksums.clone();
    }

    public String checksumHex() {
        return checksumHex;
    }

    public boolean isStatic() {
        return isStatic;
    }

    public boolean isPrivate() {
        return isPrivate;
    }
}
