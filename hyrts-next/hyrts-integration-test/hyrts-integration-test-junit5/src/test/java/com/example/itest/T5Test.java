package com.example.itest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

public class T5Test {
    @Test
    void testT5() {
        T5 t5 = new T5();

        // Verify that calling the static methods from both Foo and Bar succeeds
        assertDoesNotThrow(t5::t, "Execution of T5.t() should not throw any exceptions");
    }
}
