package com.example.itest;

public class T2 {
    // Method dependency: T2.t(), Foo.publicMethodToOverride()
    // File dependency: T2, Foo
    public void t(Foo foo) {
        foo.publicMethodToOverride();
    }
}
