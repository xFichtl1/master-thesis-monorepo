package com.example.itest;

import org.junit.Test;

public class T5Test {
    @Test
    public void testT5() {
        T5 t5 = new T5();

        // Verify that calling the static methods from both Foo and Bar succeeds
        t5.t();
    }
}
