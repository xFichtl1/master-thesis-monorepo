/*
 * Immutable identity of a method:
 * owner class internal name + method name + descriptor.
 * The canonical string form ('pkg/Owner#name(desc)') is the key used in checksum maps, coverage
 * records and change sets.
 */
package org.hyrts.next.core.model;

import java.util.Objects;

public final class MethodKey implements Comparable<MethodKey> {

    private final String ownerClassName;
    private final String name;
    private final String descriptor;

    public MethodKey(String ownerClassName, String name, String descriptor) {
        this.ownerClassName = ownerClassName;
        this.name = name;
        this.descriptor = descriptor;
    }

    public String ownerClassName() {
        return ownerClassName;
    }

    public String name() {
        return name;
    }

    public String descriptor() {
        return descriptor;
    }

    /** Same method signature (name + descriptor), ignoring owner. */
    public boolean sameSignature(MethodKey other) {
        return name.equals(other.name) && descriptor.equals(other.descriptor);
    }

    public static MethodKey parse(String canonical) {
        int hash = canonical.indexOf('#');
        int paren = canonical.indexOf('(', hash);
        return new MethodKey(canonical.substring(0, hash), canonical.substring(hash + 1, paren),
                canonical.substring(paren));
    }

    @Override
    public String toString() {
        return ownerClassName + "#" + name + descriptor;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MethodKey)) return false;
        MethodKey that = (MethodKey) o;
        return ownerClassName.equals(that.ownerClassName) && name.equals(that.name)
                && descriptor.equals(that.descriptor);
    }

    @Override
    public int hashCode() {
        return Objects.hash(ownerClassName, name, descriptor);
    }

    @Override
    public int compareTo(MethodKey other) {
        return toString().compareTo(other.toString());
    }
}
