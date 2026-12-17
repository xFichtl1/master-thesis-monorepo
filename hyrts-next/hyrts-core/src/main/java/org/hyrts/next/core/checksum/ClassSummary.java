/*
 * Immutable parsed summary of one class file:
 * internal name, superclass, interfaces, header checksum, whole-file smart checksum,
 * and per-method checksums (with a static/instance flag per method).
 * This is the unit persisted in the checksum store and diffed by the engine.
 */
package org.hyrts.next.core.checksum;

import org.hyrts.next.core.model.MethodKey;

import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class ClassSummary {

    private final String className;
    private final String superName;
    private final List<String> interfaces;
    private final List<MethodKey> overridableInstanceMethods;
    private final String headerChecksum;
    private final String contentHash;
    private final Map<MethodKey, MethodChecksum> methodChecksums;

    public ClassSummary(String className, String superName, List<String> interfaces,
                         List<MethodKey> overridableInstanceMethods, String headerChecksum, String contentHash,
                         Map<MethodKey, MethodChecksum> methodChecksums) {
        this.className = className;
        this.superName = superName;
        this.interfaces = Collections.unmodifiableList(interfaces);
        this.overridableInstanceMethods = Collections.unmodifiableList(overridableInstanceMethods);
        this.headerChecksum = headerChecksum;
        this.contentHash = contentHash;
        this.methodChecksums = Collections.unmodifiableMap(methodChecksums);
    }

    /** Dotted class name, e.g. {@code org.hyrts.next.Bar}. */
    public String className() {
        return className;
    }

    /** Dotted superclass name, or {@code null} for {@code java.lang.Object} and interfaces. */
    public String superName() {
        return superName;
    }

    /** Dotted interface names this class directly implements. Empty if none. */
    public List<String> interfaces() {
        return interfaces;
    }

    /**
     * Instance methods declared directly in this class that can be overridden or can override a
     * supertype method. Excludes static methods, private methods and {@code <init>}/
     * {@code <clinit>}.
     */
    public List<MethodKey> overridableInstanceMethods() {
        return overridableInstanceMethods;
    }

    /**
     * Smart checksum of the class-level shape only (access, name, signature, superclass,
     * interfaces, class-level annotation descriptors and their element values).
     */
    public String headerChecksum() {
        return headerChecksum;
    }

    /** Whole-file smart checksum. */
    public String contentHash() {
        return contentHash;
    }

    /**
     * Per-method smart checksum plus static/instance tag, for every method SmartChecksum tracks.
     */
    public Map<MethodKey, MethodChecksum> methodChecksums() {
        return methodChecksums;
    }
}
