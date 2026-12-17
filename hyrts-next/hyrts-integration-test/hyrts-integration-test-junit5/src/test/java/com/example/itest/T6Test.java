package com.example.itest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

public class T6Test {
    @Test
    void testT6() {
        T6 t6 = new T6();
        Foo foo = new Foo();

        // Test protected method invocation via the T6 dependency driver
        assertDoesNotThrow(() -> t6.t(foo), "Execution of T6.t(foo) should not throw any exceptions");
    }
}
