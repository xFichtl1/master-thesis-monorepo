package com.example.itest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

public class T3Test {
    @Test
    void testT3() {
        T3 t3 = new T3();

        // Verify that the multiple instantiations (Foo, Bar) and method calls execute successfully
        assertDoesNotThrow(t3::t, "Execution of T3.t() should not throw any exceptions");
    }
}
