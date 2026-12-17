/*
 * CLASS-level strategy:
 * emits one probe per class (constructor/clinit/first-touch) recording that the class was exercised by the current test.
 */
package org.hyrts.next.agent.instrument;

import org.hyrts.next.agent.rt.Tracer;
import org.objectweb.asm.ClassVisitor;

public class ClassCovInstrumenter extends AbstractCovInstrumenter {

    public ClassCovInstrumenter(ClassVisitor next, ClassFilter classFilter) {
        super(next, classFilter, Tracer.TRACE_CLASS_COV);
    }

    @Override
    protected String bodyProbePayload(int access, String name, String descriptor) {
        return dottedClassName;
    }

    @Override
    protected String accessProbePayload(String dottedOwner) {
        return dottedOwner;
    }
}
