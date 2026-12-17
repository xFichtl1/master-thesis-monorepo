package com.example.itest;

public class T5 {
    // Method dependency: T5.t(), Foo.staticMethod(), Bar.staticMethod()
    // File dependency: T5, Foo, Bar
    public void t() {
        Foo.staticMethod();
        Bar.staticMethod();
    }
}
