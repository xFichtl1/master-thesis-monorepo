package com.example.itest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

public class T4Test {
    @Test
    void testT4() {
        T4 t4 = new T4();
        Bar bar = new Bar();

        // Pass a valid Bar instance to verify the overridden method call works
        assertDoesNotThrow(() -> t4.t(bar), "Execution of T4.t(bar) should not throw any exceptions");
    }
}
