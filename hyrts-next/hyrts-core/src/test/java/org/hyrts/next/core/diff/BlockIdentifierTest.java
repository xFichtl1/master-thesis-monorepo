package org.hyrts.next.core.diff;

import org.hyrts.next.core.diff.BlockIdentifier.BasicBlock;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockIdentifierTest {

    @Test
    void aStraightLineMethodIsOneBlock() {
        List<BasicBlock> blocks = blocksOf("straight");

        assertEquals(1, blocks.size(), () -> "expected a single block, got " + blocks);
        assertEquals(new HashSet<>(), blocks.get(0).successorIds(), "a returning block leaves nowhere");
    }

    @Test
    void aConditionalSplitsIntoThreeBlocksWithBothArmsAsSuccessors() {
        List<BasicBlock> blocks = blocksOf("branch");

        assertEquals(3, blocks.size(), () -> "expected entry + two arms, got " + blocks);
        assertEquals(new HashSet<>(Arrays.asList(1, 2)), blocks.get(0).successorIds(),
                "a conditional jump leaves to its target AND falls through");
        assertEquals(new HashSet<>(), blocks.get(1).successorIds());
        assertEquals(new HashSet<>(), blocks.get(2).successorIds());
    }

    /** A backward edge must resolve to an EARLIER id, not to a fresh one. */
    @Test
    void aLoopsBackEdgeTargetsAnAlreadyNumberedBlock() {
        List<BasicBlock> blocks = blocksOf("loop");

        Set<Integer> ids = blocks.stream().map(BasicBlock::id).collect(Collectors.toSet());
        boolean hasBackEdge = blocks.stream()
                .anyMatch(b -> b.successorIds().stream().anyMatch(s -> s <= b.id()));
        assertTrue(hasBackEdge, () -> "no back edge among " + blocks);
        for (BasicBlock block : blocks) {
            assertTrue(ids.containsAll(block.successorIds()),
                    () -> "block " + block + " names a successor that is not a block");
        }
    }

    @Test
    void anAbstractMethodHasNoBlocks() {
        assertEquals(0, blocksOf("abstractMethod").size());
    }

    @Test
    void idsAndShapeSurviveTheAgentVsDiffReaderMismatch() {
        byte[] bytes = sample();
        for (String method : Arrays.asList("straight", "branch", "loop")) {
            List<BasicBlock> withDebug = blocksOf(bytes, method, 0);
            List<BasicBlock> withoutDebug =
                    blocksOf(bytes, method, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

            assertEquals(withDebug.size(), withoutDebug.size(),
                    () -> method + ": block COUNT differs between the two readers");
            for (int i = 0; i < withDebug.size(); i++) {
                assertEquals(withDebug.get(i).id(), withoutDebug.get(i).id(),
                        () -> method + ": block ids differ between the two readers");
                assertEquals(withDebug.get(i).successorIds(), withoutDebug.get(i).successorIds(),
                        () -> method + ": block shape differs between the two readers");
            }
        }
    }

    @Test
    void theTwoReadersDoSeeDifferentInstructionStreams() {
        byte[] bytes = sample();
        int withDebug = methodNode(bytes, "branch", 0).instructions.size();
        int withoutDebug = methodNode(bytes, "branch",
                ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES).instructions.size();

        assertTrue(withDebug > withoutDebug,
                "expected debug info to add instruction nodes: " + withDebug + " vs " + withoutDebug);
    }

    private static List<BasicBlock> blocksOf(String method) {
        return blocksOf(sample(), method, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private static List<BasicBlock> blocksOf(byte[] bytes, String method, int flags) {
        return BlockIdentifier.identify(methodNode(bytes, method, flags));
    }

    private static MethodNode methodNode(byte[] bytes, String method, int flags) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, flags);
        for (MethodNode candidate : node.methods) {
            if (candidate.name.equals(method)) {
                return candidate;
            }
        }
        throw new AssertionError("no method " + method + " in " + names(node));
    }

    private static List<String> names(ClassNode node) {
        List<String> names = new ArrayList<>();
        for (MethodNode m : node.methods) {
            names.add(m.name);
        }
        return names;
    }

    /** An abstract class with one straight-line, one branching and one looping method, WITH debug info. */
    private static byte[] sample() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "Sample", null,
                "java/lang/Object", null);

        MethodVisitor straight = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "straight",
                "()I", null, null);
        straight.visitCode();
        Label start = new Label();
        straight.visitLabel(start);
        straight.visitLineNumber(10, start);
        straight.visitInsn(Opcodes.ICONST_1);
        straight.visitInsn(Opcodes.IRETURN);
        straight.visitMaxs(0, 0);
        straight.visitEnd();

        MethodVisitor branch = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "branch",
                "(I)I", null, null);
        branch.visitCode();
        Label entry = new Label();
        Label elseArm = new Label();
        Label end = new Label();
        branch.visitLabel(entry);
        branch.visitLineNumber(20, entry);
        branch.visitVarInsn(Opcodes.ILOAD, 0);
        branch.visitJumpInsn(Opcodes.IFLE, elseArm);
        branch.visitInsn(Opcodes.ICONST_1);
        branch.visitInsn(Opcodes.IRETURN);
        branch.visitLabel(elseArm);
        branch.visitLineNumber(23, elseArm);
        branch.visitInsn(Opcodes.ICONST_2);
        branch.visitInsn(Opcodes.IRETURN);
        branch.visitLabel(end);
        branch.visitLocalVariable("x", "I", null, entry, end, 0);
        branch.visitMaxs(0, 0);
        branch.visitEnd();

        MethodVisitor loop = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "loop", "(I)I",
                null, null);
        loop.visitCode();
        Label head = new Label();
        Label exit = new Label();
        Label done = new Label();
        loop.visitLabel(head);
        loop.visitLineNumber(30, head);
        loop.visitVarInsn(Opcodes.ILOAD, 0);
        loop.visitJumpInsn(Opcodes.IFLE, exit);
        loop.visitIincInsn(0, -1);
        loop.visitJumpInsn(Opcodes.GOTO, head);
        loop.visitLabel(exit);
        loop.visitLineNumber(34, exit);
        loop.visitVarInsn(Opcodes.ILOAD, 0);
        loop.visitInsn(Opcodes.IRETURN);
        loop.visitLabel(done);
        loop.visitLocalVariable("n", "I", null, head, done, 0);
        loop.visitMaxs(0, 0);
        loop.visitEnd();

        cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "abstractMethod", "()V", null, null)
                .visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }
}
