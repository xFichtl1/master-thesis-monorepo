/*
 * The 12 method-level atomic change types
 * (DSI ASI CSI / DI AI CI / DSM ASM CSM / DIM AIM CIM)
 * plus the derived LOOKUP_CHANGE (LC) for dynamic-dispatch impact of instance method
 * additions/deletions.
 */
package org.hyrts.next.core.model;

public enum MethodChangeType {
    DELETED_STATIC_INITIALIZER(Operation.DELETE, Scope.STATIC_INITIALIZER, 'a'),
    ADDED_STATIC_INITIALIZER(Operation.ADD, Scope.STATIC_INITIALIZER, 'b'),
    CHANGED_STATIC_INITIALIZER(Operation.CHANGE, Scope.STATIC_INITIALIZER, 'c'),
    DELETED_INSTANCE_INITIALIZER(Operation.DELETE, Scope.INSTANCE_INITIALIZER, 'd'),
    ADDED_INSTANCE_INITIALIZER(Operation.ADD, Scope.INSTANCE_INITIALIZER, 'e'),
    CHANGED_INSTANCE_INITIALIZER(Operation.CHANGE, Scope.INSTANCE_INITIALIZER, 'f'),
    DELETED_STATIC_METHOD(Operation.DELETE, Scope.STATIC_METHOD, 'g'),
    ADDED_STATIC_METHOD(Operation.ADD, Scope.STATIC_METHOD, 'h'),
    CHANGED_STATIC_METHOD(Operation.CHANGE, Scope.STATIC_METHOD, 'i'),
    DELETED_INSTANCE_METHOD(Operation.DELETE, Scope.INSTANCE_METHOD, 'j'),
    ADDED_INSTANCE_METHOD(Operation.ADD, Scope.INSTANCE_METHOD, 'k'),
    CHANGED_INSTANCE_METHOD(Operation.CHANGE, Scope.INSTANCE_METHOD, 'l'),
    /**
     * Derived, not directly classified (which is why it doesn't have a letter).
     * For dynamic-dispatch impact of an AIM/DIM.
     */
    LOOKUP_CHANGE(Operation.CHANGE, Scope.INSTANCE_METHOD, '\0');

    public enum Operation { ADD, DELETE, CHANGE }

    public enum Scope { STATIC_INITIALIZER, INSTANCE_INITIALIZER, STATIC_METHOD, INSTANCE_METHOD }

    private final Operation operation;
    private final Scope scope;
    private final char letter;

    MethodChangeType(Operation operation, Scope scope, char letter) {
        this.operation = operation;
        this.scope = scope;
        this.letter = letter;
    }

    public Operation operation() {
        return operation;
    }

    public Scope scope() {
        return scope;
    }

    public char letter() {
        return letter;
    }
}
