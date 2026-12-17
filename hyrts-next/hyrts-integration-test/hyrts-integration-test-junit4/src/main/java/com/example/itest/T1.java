package com.example.itest;

public class T1 {
    // Method dependency: T1.t(), Foo.Foo(), Foo.publicMethod()
    // File dependency: T1, Foo
    public void t() {
        Foo foo = new Foo();
        foo.publicMethod();
    }
}
