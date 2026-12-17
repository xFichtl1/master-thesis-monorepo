/*
 * Default ChecksumFunction-based computation of the three checksum kinds for a class:
 * header checksum, whole-file smart checksum, and per-method checksums
 */
package org.hyrts.next.core.checksum;

import org.hyrts.next.core.model.MethodKey;
import org.objectweb.asm.ClassReader;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class SmartChecksum {

    private final ChecksumFunction.Factory checksumFunctionFactory;
    private final boolean withBlockChecksums;

    public SmartChecksum() {
        this(Sha256ChecksumFunction.FACTORY);
    }

    public SmartChecksum(ChecksumFunction.Factory checksumFunctionFactory) {
        this(checksumFunctionFactory, false);
    }

    /**
     * @param withBlockChecksums whether to also fingerprint every method's basic blocks (HyRTSb).
     */
    public SmartChecksum(ChecksumFunction.Factory checksumFunctionFactory, boolean withBlockChecksums) {
        this.checksumFunctionFactory = checksumFunctionFactory;
        this.withBlockChecksums = withBlockChecksums;
    }

    public Result compute(byte[] classBytes) {
        CanonicalizingClassVisitor visitor = new CanonicalizingClassVisitor(checksumFunctionFactory);
        new ClassReader(classBytes).accept(visitor, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        Map<MethodKey, MethodChecksum> methodChecksums = withBlockChecksums
                ? withBlocks(visitor.methodChecksums(), classBytes)
                : visitor.methodChecksums();
        return new Result(visitor.className(), visitor.superName(), visitor.interfaces(),
                visitor.headerChecksumHex(), visitor.wholeFileChecksumHex(), methodChecksums);
    }

    /**
     * Attaches BlockChecksummer's fingerprints to the methods the canonical pass found.
     */
    private Map<MethodKey, MethodChecksum> withBlocks(Map<MethodKey, MethodChecksum> methodChecksums,
                                                        byte[] classBytes) {
        Map<MethodKey, long[]> blocks = new BlockChecksummer(checksumFunctionFactory).compute(classBytes);
        Map<MethodKey, MethodChecksum> merged = new LinkedHashMap<>(methodChecksums.size());
        for (Map.Entry<MethodKey, MethodChecksum> entry : methodChecksums.entrySet()) {
            MethodChecksum checksum = entry.getValue();
            long[] methodBlocks = blocks.get(entry.getKey());
            merged.put(entry.getKey(), methodBlocks == null ? checksum
                    : new MethodChecksum(checksum.checksumHex(), checksum.isStatic(),
                            checksum.isPrivate(), methodBlocks));
        }
        return merged;
    }

    public static final class Result {
        private final String className;
        private final String superName;
        private final List<String> interfaces;
        private final String headerChecksumHex;
        private final String wholeFileChecksumHex;
        private final Map<MethodKey, MethodChecksum> methodChecksums;

        Result(String className, String superName, List<String> interfaces, String headerChecksumHex,
               String wholeFileChecksumHex, Map<MethodKey, MethodChecksum> methodChecksums) {
            this.className = className;
            this.superName = superName;
            this.interfaces = interfaces;
            this.headerChecksumHex = headerChecksumHex;
            this.wholeFileChecksumHex = wholeFileChecksumHex;
            this.methodChecksums = methodChecksums;
        }

        public String className() {
            return className;
        }

        public String superName() {
            return superName;
        }

        public List<String> interfaces() {
            return interfaces;
        }

        public String headerChecksumHex() {
            return headerChecksumHex;
        }

        public String wholeFileChecksumHex() {
            return wholeFileChecksumHex;
        }

        public Map<MethodKey, MethodChecksum> methodChecksums() {
            return methodChecksums;
        }
    }
}
