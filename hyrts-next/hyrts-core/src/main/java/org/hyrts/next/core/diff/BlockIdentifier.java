/*
 * definition of "what is a basic block and what is its id", shared by core's BlockLevelDiff and
 * the agent's BlockCovInstrumenter.
 */
package org.hyrts.next.core.diff;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;

public final class BlockIdentifier {

    /** One basic block: its id, where it starts, and the ids it can transfer control to. */
    public static final class BasicBlock {

        private final int id;
        private final int firstInstruction;
        private final Set<Integer> successorIds;

        BasicBlock(int id, int firstInstruction, Set<Integer> successorIds) {
            this.id = id;
            this.firstInstruction = firstInstruction;
            this.successorIds = Collections.unmodifiableSet(successorIds);
        }

        /** Ordinal in bytecode order */
        public int id() {
            return id;
        }

        /** Index into {@code MethodNode.instructions} of this block's head */
        public int firstInstruction() {
            return firstInstruction;
        }

        public Set<Integer> successorIds() {
            return successorIds;
        }

        @Override
        public String toString() {
            return id + "->" + successorIds;
        }
    }

    private BlockIdentifier() {
    }

    /**
     * Partitions {@code method} into basic blocks. Abstract and native methods (no instructions)
     * yield an empty list, so they are simply never probed and never diffed at block level.
     */
    public static List<BasicBlock> identify(MethodNode method) {
        InsnList insns = method.instructions;
        if (insns.size() == 0) {
            return Collections.emptyList();
        }

        NavigableSet<Integer> heads = new TreeSet<>();
        addHead(insns, heads, 0);
        for (int i = 0; i < insns.size(); i++) {
            AbstractInsnNode insn = insns.get(i);
            int opcode = insn.getOpcode();
            if (insn instanceof JumpInsnNode) {
                addHead(insns, heads, insns.indexOf(((JumpInsnNode) insn).label));
                addHead(insns, heads, i + 1);
            } else if (insn instanceof TableSwitchInsnNode) {
                TableSwitchInsnNode sw = (TableSwitchInsnNode) insn;
                addHead(insns, heads, insns.indexOf(sw.dflt));
                for (AbstractInsnNode target : sw.labels) {
                    addHead(insns, heads, insns.indexOf(target));
                }
                addHead(insns, heads, i + 1);
            } else if (insn instanceof LookupSwitchInsnNode) {
                LookupSwitchInsnNode sw = (LookupSwitchInsnNode) insn;
                addHead(insns, heads, insns.indexOf(sw.dflt));
                for (AbstractInsnNode target : sw.labels) {
                    addHead(insns, heads, insns.indexOf(target));
                }
                addHead(insns, heads, i + 1);
            } else if (isReturn(opcode) || opcode == Opcodes.ATHROW) {
                addHead(insns, heads, i + 1);
            }
        }

        if (method.tryCatchBlocks != null) {
            for (TryCatchBlockNode handler : method.tryCatchBlocks) {
                addHead(insns, heads, insns.indexOf(handler.handler));
            }
        }

        List<Integer> ordered = new ArrayList<>(heads);
        Map<Integer, Integer> idByHead = new LinkedHashMap<>();
        for (int id = 0; id < ordered.size(); id++) {
            idByHead.put(ordered.get(id), id);
        }

        List<BasicBlock> blocks = new ArrayList<>(ordered.size());
        for (int id = 0; id < ordered.size(); id++) {
            int from = ordered.get(id);
            int to = id + 1 < ordered.size() ? ordered.get(id + 1) : insns.size();
            blocks.add(new BasicBlock(id, from, successorsOf(insns, from, to, id, ordered.size(), idByHead)));
        }
        return blocks;
    }

    /**
     * Control-flow edges out of the block spanning {@code [from, to)}, derived from its last real
     * instruction
     */
    private static Set<Integer> successorsOf(InsnList insns, int from, int to, int id, int blockCount,
                                              Map<Integer, Integer> idByHead) {
        AbstractInsnNode last = null;
        for (int i = to - 1; i >= from; i--) {
            if (insns.get(i).getOpcode() >= 0) {
                last = insns.get(i);
                break;
            }
        }
        Set<Integer> successors = new LinkedHashSet<>();
        int fallThrough = id + 1 < blockCount ? id + 1 : -1;
        if (last == null) {
            addSuccessor(successors, fallThrough);
            return successors;
        }
        int opcode = last.getOpcode();
        if (last instanceof JumpInsnNode) {
            addSuccessor(successors, idByHead.get(normalize(insns, insns.indexOf(((JumpInsnNode) last).label))));
            if (opcode != Opcodes.GOTO) {
                addSuccessor(successors, fallThrough);
            }
        } else if (last instanceof TableSwitchInsnNode) {
            TableSwitchInsnNode sw = (TableSwitchInsnNode) last;
            addSuccessor(successors, idByHead.get(normalize(insns, insns.indexOf(sw.dflt))));
            for (AbstractInsnNode target : sw.labels) {
                addSuccessor(successors, idByHead.get(normalize(insns, insns.indexOf(target))));
            }
        } else if (last instanceof LookupSwitchInsnNode) {
            LookupSwitchInsnNode sw = (LookupSwitchInsnNode) last;
            addSuccessor(successors, idByHead.get(normalize(insns, insns.indexOf(sw.dflt))));
            for (AbstractInsnNode target : sw.labels) {
                addSuccessor(successors, idByHead.get(normalize(insns, insns.indexOf(target))));
            }
        } else if (!isReturn(opcode) && opcode != Opcodes.ATHROW) {
            addSuccessor(successors, fallThrough);
        }
        return successors;
    }

    private static void addSuccessor(Set<Integer> successors, Integer id) {
        if (id != null && id >= 0) {
            successors.add(id);
        }
    }

    /** Records the real instruction at or after {@code index} as a block head, if there is one. */
    private static void addHead(InsnList insns, Set<Integer> heads, int index) {
        int normalized = normalize(insns, index);
        if (normalized >= 0) {
            heads.add(normalized);
        }
    }

    /** The index of the first REAL instruction at or after {@code index}, or -1 past the end. */
    private static int normalize(InsnList insns, int index) {
        for (int i = Math.max(index, 0); i < insns.size(); i++) {
            if (insns.get(i).getOpcode() >= 0) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isReturn(int opcode) {
        return opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN;
    }
}
