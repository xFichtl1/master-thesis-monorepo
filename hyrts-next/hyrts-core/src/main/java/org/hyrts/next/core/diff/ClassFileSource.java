/*
 * Abstraction over one readable class file:
 * its logical class name plus access to its bytes, regardless of whether it lives in a directory tree or inside a jar entry.
 */
package org.hyrts.next.core.diff;

import java.io.IOException;

public interface ClassFileSource {

    /** Fully-qualified class name in dotted form, e.g. {@code org.hyrts.next.Foo}. */
    String className();

    /** Reads the raw class-file bytes. Called lazily, only when a caller needs them. */
    byte[] bytes() throws IOException;
}
