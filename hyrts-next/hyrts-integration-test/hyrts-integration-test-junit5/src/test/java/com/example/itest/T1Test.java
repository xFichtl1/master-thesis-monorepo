package com.example.itest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

public class T1Test {
    @Test
    void testT1() {
        T1 t1 = new T1();

        // Ensure that instantiating Foo and calling its public method works without errors
        assertDoesNotThrow(t1::t, "Execution of T1.t() should not throw any exceptions");
    }
}
