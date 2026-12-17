package com.example.itest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

public class T7Test {
    @Test
    void testT7() {
        T7 t7 = new T7();

        // Ensure that calling the newly added Foo.anotherMethod() works without errors
        assertDoesNotThrow(t7::t, "Execution of T7.t() should not throw any exceptions");
    }
}
