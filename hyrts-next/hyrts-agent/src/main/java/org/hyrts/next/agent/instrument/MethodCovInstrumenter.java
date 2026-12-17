/*
 * METH-level strategy:
 * entry probe in every method/constructor/static-initializer
 * when traceRTInfo is on, instance non-initializer methods additionally report the runtime receiver
 * type (needed for safe LC matching in basic HyRTS).
 */
package org.hyrts.next.agent.instrument;

import org.hyrts.next.agent.rt.Tracer;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

public class MethodCovInstrumenter extends AbstractCovInstrumenter {

    /** How an accessed-but-not-entered class is recorded */
    private static final String CLINIT_SUFFIX = "#<clinit>()V";

    private static final String RT_PROBE_OWNER =
            Type.getInternalName(Tracer.TRACE_METH_COV_RT.getDeclaringClass());
    private static final String RT_PROBE_NAME = Tracer.TRACE_METH_COV_RT.getName();
    private static final String RT_PROBE_DESCRIPTOR = Type.getMethodDescriptor(Tracer.TRACE_METH_COV_RT);

    private final boolean traceRTInfo;

    public MethodCovInstrumenter(ClassVisitor next, ClassFilter classFilter) {
        this(next, classFilter, false);
    }

    public MethodCovInstrumenter(ClassVisitor next, ClassFilter classFilter, boolean traceRTInfo) {
        super(next, classFilter, Tracer.TRACE_METH_COV);
        this.traceRTInfo = traceRTInfo;
    }

    @Override
    protected void emitExtraEntryProbes(MethodVisitor mv, int access, String name, String descriptor) {
        if (!traceRTInfo || (access & Opcodes.ACC_STATIC) != 0 || "<init>".equals(name)) {
            return;
        }
        mv.visitLdcInsn(dottedClassName);
        mv.visitLdcInsn(name + descriptor);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, RT_PROBE_OWNER, RT_PROBE_NAME, RT_PROBE_DESCRIPTOR,
                false);
    }

    @Override
    protected String bodyProbePayload(int access, String name, String descriptor) {
        return dottedClassName + "#" + name + descriptor;
    }

    @Override
    protected String accessProbePayload(String dottedOwner) {
        return dottedOwner + CLINIT_SUFFIX;
    }
}
