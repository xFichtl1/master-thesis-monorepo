package com.example.itest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

public class T2Test {
    @Test
    void testT2() {
        T2 t2 = new T2();
        Foo foo = new Foo();

        // Pass a valid Foo instance to satisfy the dependency and test execution
        assertDoesNotThrow(() -> t2.t(foo), "Execution of T2.t(foo) should not throw any exceptions");
    }
}
