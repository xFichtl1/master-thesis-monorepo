/* Strategy producing the probe-inserting ASM visitor chain for one class at one CoverageLevel. */
package org.hyrts.next.agent.instrument;

import org.objectweb.asm.ClassVisitor;

public interface InstrumentationStrategy {

    /** A new, per-class probe-inserting visitor delegating to {@code next}. */
    ClassVisitor wrap(ClassVisitor next);
}
