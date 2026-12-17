package com.example.itest;

public class T7 {
    // Method dependency: T7.t(), Foo.anotherMethod()
    // File dependency: T7, Foo
    public void t() {
        Foo foo = new Foo();
        foo.anotherMethod();
    }
}
