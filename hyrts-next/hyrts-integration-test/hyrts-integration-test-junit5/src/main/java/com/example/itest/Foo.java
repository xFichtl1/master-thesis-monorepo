package com.example.itest;

public class Foo {
    public Foo() {}

    public String publicMethod() {
        return "Foo_public";
    }

    public String publicMethodToOverride() {
        return "Foo_to_override";
    }

    protected String protectedMethod() {
        return "Foo_protected";
    }

    private String privateMethod() {
        return "Foo_private";
    }

    public static String staticMethod() {
        return "Foo_static";
    }

    // New instance method: added here to exercise AIM (added instance method) + LC (lookup
    // change) detection
    public String anotherMethod() {
        return "Foo_another";
    }
}
