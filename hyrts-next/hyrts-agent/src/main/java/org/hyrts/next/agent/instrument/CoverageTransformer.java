/*
 * ClassFileTransformer registered by HyRtsAgent:
 * consults ClassFilter, applies the configured InstrumentationStrategy via ASM,
 * and isolates per-class failures by logging and returning null (JVM keeps the original bytecode)
 * instead of killing the process.
 */
package org.hyrts.next.agent.instrument;

import org.hyrts.next.agent.AgentLogger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

public class CoverageTransformer implements ClassFileTransformer {

    private final ClassFilter classFilter;
    private final InstrumentationStrategy strategy;

    public CoverageTransformer(ClassFilter classFilter, InstrumentationStrategy strategy) {
        this.classFilter = classFilter;
        this.strategy = strategy;
    }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                             ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (!classFilter.shouldInstrument(className, protectionDomain)) {
            return null;
        }
        try {
            ClassReader reader = new ClassReader(classfileBuffer);
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            reader.accept(strategy.wrap(writer), 0);
            return writer.toByteArray();
        } catch (Throwable t) {
            AgentLogger.warn("failed to instrument " + className + ", leaving original bytecode", t);
            return null;
        }
    }
}
