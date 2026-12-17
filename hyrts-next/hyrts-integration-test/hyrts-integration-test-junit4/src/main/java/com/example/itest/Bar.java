package com.example.itest;

public class Bar extends Foo {
    public Bar() {}

    @Override
    public String publicMethodToOverride() {
        return "Bar_to_override";
    }

    private String privateMethod() {
        return "Bar_private";
    }

    public static String staticMethod() {
        return "Bar_static";
    }
}
