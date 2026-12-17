package org.hyrts.next.core.diff;

import org.hyrts.next.core.checksum.ClassFileParser;
import org.hyrts.next.core.checksum.ClassSummary;
import org.hyrts.next.core.checksum.MethodChecksum;
import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.model.BlockKey;
import org.hyrts.next.core.model.ChangeSet;
import org.hyrts.next.core.model.MethodChangeClassifier;
import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockLevelDiffTest {

    private static final MethodKey PICK = new MethodKey("Foo", "pick", "(I)I");

    @Test
    void anInBlockEditIsLocalizedToThatBlock() {
        BlockLevelDiff.Result result = diff(pickClass(Opcodes.ICONST_1, false),
                pickClass(Opcodes.ICONST_3, false));

        assertTrue(result.refined());
        assertEquals(Collections.singleton(1), result.changedBlockIds());
    }

    /** Different block count: the ids no longer correspond, so nothing may be localized */
    @Test
    void aShapeChangeReportsTheWholeMethod() {
        BlockLevelDiff.Result result = diff(pickClass(Opcodes.ICONST_1, false),
                pickClass(Opcodes.ICONST_1, true));

        assertFalse(result.refined());
        assertTrue(result.changedBlockIds().isEmpty());
    }

    /** A baseline written before block collection, not an error */
    @Test
    void aMethodWithoutStoredBlocksReportsTheWholeMethod() {
        MethodChecksum withoutBlocks = new MethodChecksum("abc", false, false);
        MethodChecksum withBlocks = new MethodChecksum("def", false, false, new long[] {1L, 2L});

        assertFalse(BlockLevelDiff.diff(withoutBlocks, withBlocks).refined());
        assertFalse(BlockLevelDiff.diff(withBlocks, withoutBlocks).refined());
    }

    /**
     * The method checksum changed but no block did, so the change lives where blocks cannot see it.
     * The whole method has to be reported instead.
     */
    @Test
    void aChangeOutsideEveryBlockReportsTheWholeMethod() {
        MethodChecksum before = new MethodChecksum("abc", false, false, new long[] {7L, 8L});
        MethodChecksum after = new MethodChecksum("CHANGED", false, false, new long[] {7L, 8L});

        assertFalse(BlockLevelDiff.diff(before, after).refined());
    }

    @Test
    void theEngineEmitsBlockChangesAtBlockLevel(@TempDir Path base) throws Exception {
        ChangeSet changes = diffThroughEngine(base, CoverageLevel.BLOCK, false);

        assertEquals(Collections.singleton(PICK),
                changes.methodChanges(MethodChangeType.CHANGED_STATIC_METHOD),
                "the method-level change is still reported - blocks refine it, they do not replace it");
        assertEquals(Collections.singleton(new BlockKey(PICK, 1)), changes.blockChanges());
        assertEquals(Collections.singleton(PICK), changes.refinedMethods());
    }

    /** A shape change leaves the method unrefined, so selection falls back to method level. */
    @Test
    void theEngineLeavesAShapeChangeUnrefined(@TempDir Path base) throws Exception {
        ChangeSet changes = diffThroughEngine(base, CoverageLevel.BLOCK, true);

        assertEquals(Collections.singleton(PICK),
                changes.methodChanges(MethodChangeType.CHANGED_STATIC_METHOD));
        assertTrue(changes.blockChanges().isEmpty());
        assertTrue(changes.refinedMethods().isEmpty());
    }

    /** Every other variant must be untouched: no block work, no block entries. */
    @Test
    void theEngineEmitsNoBlockChangesBelowBlockLevel(@TempDir Path base) throws Exception {
        ChangeSet changes = diffThroughEngine(base, CoverageLevel.METH, false);

        assertEquals(Collections.singleton(PICK),
                changes.methodChanges(MethodChangeType.CHANGED_STATIC_METHOD));
        assertTrue(changes.blockChanges().isEmpty());
    }

    private static BlockLevelDiff.Result diff(byte[] oldBytes, byte[] newBytes) {
        ClassFileParser parser = new ClassFileParser(CoverageLevel.BLOCK);
        return BlockLevelDiff.diff(parser.parse(oldBytes).methodChecksums().get(PICK),
                parser.parse(newBytes).methodChecksums().get(PICK));
    }

    private static ChangeSet diffThroughEngine(Path base, CoverageLevel level, boolean shapeChange)
            throws IOException {
        Path oldRoot = base.resolve("old");
        Path newRoot = base.resolve("new");
        Files.createDirectories(oldRoot);
        Files.createDirectories(newRoot);
        writeClass(oldRoot, pickClass(Opcodes.ICONST_1, false));
        writeClass(newRoot, shapeChange ? pickClass(Opcodes.ICONST_1, true)
                : pickClass(Opcodes.ICONST_3, false));

        ClassFileParser parser = new ClassFileParser(level);
        Map<String, ClassSummary> oldSnapshot = new LinkedHashMap<>();
        for (ClassFileSource source : new ClasspathScanner().scan(oldRoot)) {
            ClassSummary summary = parser.parse(source.bytes());
            oldSnapshot.put(summary.className(), summary);
        }

        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(base).coverageLevel(level).build();
        VersionDiffEngine engine = new VersionDiffEngine(new ClasspathScanner(), parser,
                new MethodChangeClassifier(), new LookupChangeComputer(), new HybridLevelTransformer(),
                config);
        return engine.diff(oldSnapshot, newRoot).changeSet();
    }

    private static void writeClass(Path root, byte[] bytes) throws IOException {
        Files.write(root.resolve("Foo.class"), bytes);
    }

    /**
     * {@code static int pick(int x)}: {@code x <= 0 ? 2 : <constant>}. {@code extraBranch} inserts a
     * second conditional, which ADDS blocks - the shape change the refinement must refuse to
     * localize.
     */
    private static byte[] pickClass(int constant, boolean extraBranch) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "Foo", null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "pick", "(I)I",
                null, null);
        mv.visitCode();
        Label elseArm = new Label();
        mv.visitVarInsn(Opcodes.ILOAD, 0);
        mv.visitJumpInsn(Opcodes.IFLE, elseArm);
        if (extraBranch) {
            Label secondArm = new Label();
            mv.visitVarInsn(Opcodes.ILOAD, 0);
            mv.visitJumpInsn(Opcodes.IFEQ, secondArm);
            mv.visitInsn(constant);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitLabel(secondArm);
        }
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
}
