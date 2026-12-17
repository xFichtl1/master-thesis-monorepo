package com.example.itest;

public class T6 {
    // Method dependency: T6.t(), Foo.protectedMethod()
    // File dependency: T6, Foo
    public void t(Foo foo) {
        foo.protectedMethod();
    }
}
