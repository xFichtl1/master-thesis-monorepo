package com.example.itest;

import org.junit.Test;

public class T4Test {
    @Test
    public void testT4() {
        T4 t4 = new T4();
        Bar bar = new Bar();

        // Pass a valid Bar instance to verify the overridden method call works
        t4.t(bar);
    }
}
