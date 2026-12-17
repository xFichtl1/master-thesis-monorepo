/*
 * BLOCK-level strategy:
 * probe per CFG basic block (block ids shared with core's BlockLevelDiff) on top of method-entry probes
 */
package org.hyrts.next.agent.instrument;

import org.hyrts.next.agent.rt.Tracer;
import org.hyrts.next.core.diff.BlockIdentifier;
import org.hyrts.next.core.diff.BlockIdentifier.BasicBlock;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;

public class BlockCovInstrumenter extends MethodCovInstrumenter {

    private static final String PROBE_OWNER =
            Type.getInternalName(Tracer.TRACE_BLOCK_COV.getDeclaringClass());
    private static final String PROBE_NAME = Tracer.TRACE_BLOCK_COV.getName();
    private static final String PROBE_DESCRIPTOR = Type.getMethodDescriptor(Tracer.TRACE_BLOCK_COV);

    public BlockCovInstrumenter(ClassVisitor next, ClassFilter classFilter) {
        this(next, classFilter, false);
    }

    public BlockCovInstrumenter(ClassVisitor next, ClassFilter classFilter, boolean traceRTInfo) {
        super(next, classFilter, traceRTInfo);
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                                      String[] exceptions) {
        MethodVisitor shared = super.visitMethod(access, name, descriptor, signature, exceptions);
        if (shared == null) {
            return null;
        }
        return new BlockProbeInserter(access, name, descriptor, signature, exceptions, shared,
                dottedClassName + "#" + name + descriptor);
    }

    /**
     * Buffers one method, inserts a probe at every block head, then replays it into the shared
     * visitor. An abstract or native method never reaches {@code visitCode}, so its instruction list
     * is empty, {@link BlockIdentifier#identify} returns no blocks and {@code accept} emits no body -
     * the same silent no-op the streaming instrumenters get for free.
     */
    private static final class BlockProbeInserter extends MethodNode {

        private final MethodVisitor shared;
        private final String methodKey;

        BlockProbeInserter(int access, String name, String descriptor, String signature,
                            String[] exceptions, MethodVisitor shared, String methodKey) {
            super(Opcodes.ASM9, access, name, descriptor, signature, exceptions);
            this.shared = shared;
            this.methodKey = methodKey;
        }

        @Override
        public void visitEnd() {
            super.visitEnd();
            insertBlockProbes();
            accept(shared);
        }

        private void insertBlockProbes() {
            List<BasicBlock> blocks = BlockIdentifier.identify(this);
            // Resolve every head to its NODE before inserting anything
            List<AbstractInsnNode> heads = new ArrayList<>(blocks.size());
            for (BasicBlock block : blocks) {
                heads.add(instructions.get(block.firstInstruction()));
            }
            for (int i = 0; i < blocks.size(); i++) {
                InsnList probe = new InsnList();
                probe.add(new LdcInsnNode(methodKey + "@" + blocks.get(i).id()));
                probe.add(new MethodInsnNode(Opcodes.INVOKESTATIC, PROBE_OWNER, PROBE_NAME,
                        PROBE_DESCRIPTOR, false));

                instructions.insertBefore(heads.get(i), probe);
            }
        }
    }
}
