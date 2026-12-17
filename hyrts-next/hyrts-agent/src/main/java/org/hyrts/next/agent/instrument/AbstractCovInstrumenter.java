/*
 * Shared ASM plumbing for the probe-inserting instrumenters:
 * where a probe goes and which class accesses count as a dependency.
 * Only the probe's target method and its String payload differ per CoverageLevel, and those are the two hooks subclasses fill in.
 */
package org.hyrts.next.agent.instrument;

import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.lang.reflect.Method;

abstract class AbstractCovInstrumenter extends ClassVisitor {

    private final ClassFilter classFilter;
    private final String probeOwner;
    private final String probeName;
    private final String probeDescriptor;

    /** Internal ('pkg/Owner') name of the class being instrumented. Set by {@link #visit}. */
    protected String internalClassName;
    /** Dotted ('pkg.Owner') name of the class being instrumented. set by {@link #visit}. */
    protected String dottedClassName;

    AbstractCovInstrumenter(ClassVisitor next, ClassFilter classFilter, Method probe) {
        super(Opcodes.ASM9, next);
        this.classFilter = classFilter;
        this.probeOwner = Type.getInternalName(probe.getDeclaringClass());
        this.probeName = probe.getName();
        this.probeDescriptor = Type.getMethodDescriptor(probe);
    }

    /** The payload recorded when this method's body runs. */
    protected abstract String bodyProbePayload(int access, String name, String descriptor);

    /** The payload recorded where this class merely accesses {@code dottedOwner} without entering it. */
    protected abstract String accessProbePayload(String dottedOwner);

    /**
     * Hook for a level that needs a SECOND probe at method entry, emitted right after the body
     * probe. Only traceRTInfo uses it today (see MethodCovInstrumenter)
     */
    protected void emitExtraEntryProbes(MethodVisitor mv, int access, String name, String descriptor) {
    }

    @Override
    public void visit(int version, int access, String name, String signature, String superName,
                       String[] interfaces) {
        this.internalClassName = name;
        this.dottedClassName = name.replace('/', '.');
        super.visit(version, access, name, signature, superName, interfaces);
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                                      String[] exceptions) {
        MethodVisitor next = super.visitMethod(access, name, descriptor, signature, exceptions);
        if (next == null) {
            return null;
        }
        return new CovMethodVisitor(next, bodyProbePayload(access, name, descriptor), access, name,
                descriptor);
    }

    private final class CovMethodVisitor extends MethodVisitor {

        private final String bodyPayload;
        private final int access;
        private final String name;
        private final String descriptor;

        CovMethodVisitor(MethodVisitor next, String bodyPayload, int access, String name,
                          String descriptor) {
            super(Opcodes.ASM9, next);
            this.bodyPayload = bodyPayload;
            this.access = access;
            this.name = name;
            this.descriptor = descriptor;
        }

        @Override
        public void visitCode() {
            super.visitCode();
            emitProbe(bodyPayload);
            emitExtraEntryProbes(mv, access, name, descriptor);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            super.visitFieldInsn(opcode, owner, name, descriptor);
            if (opcode == Opcodes.GETSTATIC) {
                traceAccess(owner);
            }
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor,
                                     boolean isInterface) {
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
            if (opcode == Opcodes.INVOKEINTERFACE) {
                traceAccess(owner);
            }
        }

        @Override
        public void visitLdcInsn(Object value) {
            super.visitLdcInsn(value);
            if (value instanceof Type) {
                Type type = (Type) value;
                if (type.getSort() == Type.OBJECT) {
                    traceAccess(type.getInternalName());
                }
            }
        }

        /** Record an access to another class, skipping self-references and filtered classes. */
        private void traceAccess(String internalOwner) {
            if (internalOwner == null
                    || internalOwner.startsWith("[")
                    || internalOwner.equals(internalClassName)
                    || !classFilter.shouldInstrument(internalOwner)) {
                return;
            }
            emitProbe(accessProbePayload(internalOwner.replace('/', '.')));
        }

        private void emitProbe(String payload) {
            mv.visitLdcInsn(payload);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, probeOwner, probeName, probeDescriptor, false);
        }
    }
}
