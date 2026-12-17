package com.example.itest;

import org.junit.Test;

public class T2Test {
    @Test
    public void testT2() {
        T2 t2 = new T2();
        Foo foo = new Foo();

        // Pass a valid Foo instance to satisfy the dependency and test execution
        t2.t(foo);
    }
}
