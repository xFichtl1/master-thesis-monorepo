package org.hyrts.next.core.checksum;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.store.BinaryChecksumStore;
import org.hyrts.next.core.store.StateDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockChecksumTest {

    private static final MethodKey BRANCH = new MethodKey("Sample", "branch", "(I)I");
    private static final MethodKey ROUTE = new MethodKey("Sample", "route", "(I)I");

    @Test
    void noBlockFingerprintsAreComputedBelowBlockLevel() {
        Map<MethodKey, MethodChecksum> checksums =
                new ClassFileParser(CoverageLevel.METH).parse(branchSample(Opcodes.ICONST_1))
                        .methodChecksums();

        assertTrue(checksums.values().stream().allMatch(c -> c.blockChecksums().length == 0),
                "a HyRTS/HyRTSf/FRTS snapshot must not grow block data");
    }

    @Test
    void blockFingerprintsAppearAtBlockLevel() {
        assertEquals(3, blocksOf(branchSample(Opcodes.ICONST_1), BRANCH).length,
                "entry + two arms, matching BlockIdentifier's partition");
    }

    @Test
    void anEditInsideOneBlockChangesOnlyThatBlocksFingerprint() {
        long[] before = blocksOf(branchSample(Opcodes.ICONST_1), BRANCH);
        long[] after = blocksOf(branchSample(Opcodes.ICONST_3), BRANCH);

        assertEquals(before.length, after.length, "the edit did not change the CFG shape");
        assertEquals(before[0], after[0], "the entry block is untouched");
        assertNotEquals(before[1], after[1], "the edited arm must differ");
        assertEquals(before[2], after[2], "the other arm is untouched");
    }

    @Test
    void aRetargetedJumpChangesTheBlockEvenThoughItsInstructionsAreIdentical() {
        long[] before = blocksOf(routeSample(false), ROUTE);
        long[] after = blocksOf(routeSample(true), ROUTE);

        assertEquals(before.length, after.length);
        assertEquals(before[0], after[0]);
        assertNotEquals(before[1], after[1], "this block's only edit is where its GOTO points");
        assertNotEquals(before[2], after[2], "and the other GOTO was swapped with it");
        assertEquals(before[3], after[3], "the jump TARGETS are untouched");
        assertEquals(before[4], after[4]);
    }

    @Test
    void fingerprintsAreStableAcrossParsesOfTheSameBytes() {
        assertArrayEquals(blocksOf(branchSample(Opcodes.ICONST_1), BRANCH),
                blocksOf(branchSample(Opcodes.ICONST_1), BRANCH));
    }

    @Test
    void fingerprintsSurviveTheBinaryChecksumStoreRoundTrip(@TempDir Path dir) throws IOException {
        ClassSummary summary = new ClassFileParser(CoverageLevel.BLOCK).parse(branchSample(Opcodes.ICONST_1));
        BinaryChecksumStore store = new BinaryChecksumStore(new StateDirectory(dir));

        store.save(Collections.singletonMap(summary.className(), summary));
        Map<String, ClassSummary> loaded = store.load().orElseThrow(AssertionError::new);

        assertArrayEquals(summary.methodChecksums().get(BRANCH).blockChecksums(),
                loaded.get("Sample").methodChecksums().get(BRANCH).blockChecksums());
    }

    private static long[] blocksOf(byte[] classBytes, MethodKey method) {
        MethodChecksum checksum =
                new ClassFileParser(CoverageLevel.BLOCK).parse(classBytes).methodChecksums().get(method);
        if (checksum == null) {
            throw new AssertionError("no checksum for " + method);
        }
        return checksum.blockChecksums();
    }

    private static byte[] branchSample(int constant) {
        ClassWriter cw = newClass();
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "branch", "(I)I",
                null, null);
        mv.visitCode();
        Label elseArm = new Label();
        mv.visitVarInsn(Opcodes.ILOAD, 0);
        mv.visitJumpInsn(Opcodes.IFLE, elseArm);
        mv.visitInsn(constant);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitLabel(elseArm);
        mv.visitInsn(Opcodes.ICONST_2);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    /**
     * Two GOTO blocks pointing at two IDENTICAL return blocks
     */
    private static byte[] routeSample(boolean swapped) {
        ClassWriter cw = newClass();
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "route", "(I)I",
                null, null);
        mv.visitCode();
        Label second = new Label();
        Label first = new Label();
        Label x = new Label();
        Label y = new Label();
        mv.visitVarInsn(Opcodes.ILOAD, 0);
        mv.visitJumpInsn(Opcodes.IFLE, second);
        mv.visitLabel(first);
        mv.visitJumpInsn(Opcodes.GOTO, swapped ? y : x);
        mv.visitLabel(second);
        mv.visitJumpInsn(Opcodes.GOTO, swapped ? x : y);
        mv.visitLabel(x);
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitLabel(y);
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static ClassWriter newClass() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "Sample", null, "java/lang/Object", null);
        return cw;
    }
}
