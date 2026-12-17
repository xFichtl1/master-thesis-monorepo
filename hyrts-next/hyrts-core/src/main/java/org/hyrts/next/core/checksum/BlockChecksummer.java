/* Per-method BLOCK fingerprints: one 64-bit checksum per basic block, in BlockIdentifier's id order. */
package org.hyrts.next.core.checksum;

import org.hyrts.next.core.diff.BlockIdentifier;
import org.hyrts.next.core.diff.BlockIdentifier.BasicBlock;
import org.hyrts.next.core.model.MethodKey;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class BlockChecksummer {

    private final ChecksumFunction.Factory checksumFunctionFactory;

    public BlockChecksummer(ChecksumFunction.Factory checksumFunctionFactory) {
        this.checksumFunctionFactory = checksumFunctionFactory;
    }

    /** Block checksums for every method with a body. */
    public Map<MethodKey, long[]> compute(byte[] classBytes) {
        ClassNode node = new ClassNode();
        new ClassReader(classBytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        String owner = node.name.replace('/', '.');

        Map<MethodKey, long[]> result = new LinkedHashMap<>();
        for (MethodNode method : node.methods) {
            List<BasicBlock> blocks = BlockIdentifier.identify(method);
            if (blocks.isEmpty()) {
                continue;
            }
            long[] checksums = new long[blocks.size()];
            for (int i = 0; i < blocks.size(); i++) {
                int end = i + 1 < blocks.size()
                        ? blocks.get(i + 1).firstInstruction()
                        : method.instructions.size();
                checksums[i] = checksum(method.instructions, blocks.get(i), end);
            }
            result.put(new MethodKey(owner, method.name, method.desc), checksums);
        }
        return result;
    }

    private long checksum(InsnList insns, BasicBlock block, int endExclusive) {
        ChecksumFunction function = checksumFunctionFactory.newInstance();
        for (Integer successor : block.successorIds()) {
            function.update(successor);
        }
        for (int i = block.firstInstruction(); i < endExclusive; i++) {
            update(function, insns.get(i));
        }
        return truncate(function.digest());
    }

    private static void update(ChecksumFunction function, AbstractInsnNode insn) {
        int opcode = insn.getOpcode();
        if (opcode < 0) {
            return; // label / line number / frame
        }
        function.update(opcode);
        if (insn instanceof MethodInsnNode) {
            MethodInsnNode node = (MethodInsnNode) insn;
            function.update(node.owner);
            function.update(node.name);
            function.update(node.desc);
        } else if (insn instanceof FieldInsnNode) {
            FieldInsnNode node = (FieldInsnNode) insn;
            function.update(node.owner);
            function.update(node.name);
            function.update(node.desc);
        } else if (insn instanceof TypeInsnNode) {
            function.update(((TypeInsnNode) insn).desc);
        } else if (insn instanceof LdcInsnNode) {
            function.update(String.valueOf(((LdcInsnNode) insn).cst));
        } else if (insn instanceof VarInsnNode) {
            function.update(((VarInsnNode) insn).var);
        } else if (insn instanceof IntInsnNode) {
            function.update(((IntInsnNode) insn).operand);
        } else if (insn instanceof IincInsnNode) {
            function.update(((IincInsnNode) insn).var);
            function.update(((IincInsnNode) insn).incr);
        } else if (insn instanceof MultiANewArrayInsnNode) {
            function.update(((MultiANewArrayInsnNode) insn).desc);
            function.update(((MultiANewArrayInsnNode) insn).dims);
        } else if (insn instanceof InvokeDynamicInsnNode) {
            InvokeDynamicInsnNode node = (InvokeDynamicInsnNode) insn;
            function.update(node.name);
            function.update(node.desc);
        }
    }

    private static long truncate(byte[] digest) {
        long value = 0;
        for (int i = 0; i < 8 && i < digest.length; i++) {
            value = (value << 8) | (digest[i] & 0xffL);
        }
        return value;
    }
}
