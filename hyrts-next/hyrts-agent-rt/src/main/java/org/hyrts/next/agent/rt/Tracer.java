/*
 * The static probe facade whose method names and descriptors are baked into instrumented
 * bytecode:
 * traceClassCov, traceMethCov, traceMethCovWithRT, traceBlockCov, traceBranchCov, traceStmtCov
 * Static ONLY at this boundary - every call delegates to the installed
 * CoverageCollector instance, keeping the actual logic swappable and testable.
 */
package org.hyrts.next.agent.rt;

import java.lang.reflect.Method;

public final class Tracer {

    /** Reflective handle to traceClassCov */
    public static final Method TRACE_CLASS_COV = probeMethod("traceClassCov", String.class);

    /** Reflective handle to traceMethCov, */
    public static final Method TRACE_METH_COV = probeMethod("traceMethCov", String.class);

    /** Reflective handle to traceMethCovRT */
    public static final Method TRACE_METH_COV_RT =
            probeMethod("traceMethCovRT", String.class, String.class, Object.class);

    /** Reflective handle to traceBlockCov */
    public static final Method TRACE_BLOCK_COV = probeMethod("traceBlockCov", String.class);

    private static volatile CoverageCollector collector;

    private Tracer() {
    }

    private static Method probeMethod(String name, Class<?>... paramTypes) {
        try {
            return Tracer.class.getDeclaredMethod(name, paramTypes);
        } catch (NoSuchMethodException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public static void install(CoverageCollector installed) {
        collector = installed;
    }

    public static void uninstall() {
        collector = null;
    }

    /** Package-visible so TestLifecycleBridge can forward test-boundary events to the same collector. */
    static CoverageCollector installed() {
        return collector;
    }

    public static void traceClassCov(String className) {
        CoverageCollector c = collector;
        if (c != null) {
            c.classCovered(className);
        }
    }

    /** @param methodKey canonical MethodKey form, {@code pkg.Owner#name(desc)}. */
    public static void traceMethCov(String methodKey) {
        CoverageCollector c = collector;
        if (c != null) {
            c.methodCovered(methodKey);
        }
    }

    /**
     * @param blockKey canonical BlockKey form, {@code pkg.Owner#name(desc)@id}
     */
    public static void traceBlockCov(String blockKey) {
        CoverageCollector c = collector;
        if (c != null) {
            c.blockCovered(blockKey);
        }
    }

    /**
     * @param declaringClassName dotted name of the class declaring the running method
     * @param nameAndDescriptor  the running method's {@code name(desc)}, i.e. a MethodKey minus its owner
     * @param receiver           the running method's {@code this}
     */
    public static void traceMethCovRT(String declaringClassName, String nameAndDescriptor, Object receiver) {
        CoverageCollector c = collector;
        if (c == null) {
            return;
        }
        String runtimeType = receiver.getClass().getName();
        if (runtimeType.equals(declaringClassName)) {
            return;
        }
        c.methodCovered(runtimeType + "#" + nameAndDescriptor);
    }
}
