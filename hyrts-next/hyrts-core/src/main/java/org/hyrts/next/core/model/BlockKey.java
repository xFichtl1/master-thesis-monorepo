/*
 * Identity of one basic block: the method that owns it plus its BlockIdentifier id. The unit HyRTSb
 * intersects on - block CHANGES (ChangeSet.blockChanges) against block COVERAGE (TestCoverage).
 */
package org.hyrts.next.core.model;

public final class BlockKey {

    private final MethodKey method;
    private final int blockId;

    public BlockKey(MethodKey method, int blockId) {
        this.method = method;
        this.blockId = blockId;
    }

    public MethodKey method() {
        return method;
    }

    public int blockId() {
        return blockId;
    }

    /** Inverse of {@link #toString()}. Parses the canonical {@code pkg.Owner#name(desc)@id} form. */
    public static BlockKey parse(String canonical) {
        int at = canonical.lastIndexOf('@');
        return new BlockKey(MethodKey.parse(canonical.substring(0, at)),
                Integer.parseInt(canonical.substring(at + 1)));
    }

    @Override
    public String toString() {
        return method + "@" + blockId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BlockKey)) return false;
        BlockKey that = (BlockKey) o;
        return blockId == that.blockId && method.equals(that.method);
    }

    @Override
    public int hashCode() {
        return method.hashCode() * 31 + blockId;
    }
}
