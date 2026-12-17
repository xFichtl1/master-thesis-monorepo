package com.example.itest;

import org.junit.Test;

public class T6Test {
    @Test
    public void testT6() {
        T6 t6 = new T6();
        Foo foo = new Foo();

        // Test protected method invocation via the T6 dependency driver
        t6.t(foo);
    }
}
