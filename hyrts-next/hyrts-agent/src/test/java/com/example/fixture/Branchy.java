/* Fixture for the BLOCK-level instrumenter. */
package com.example.fixture;

public class Branchy {

    public String pick(int input) {
        if (input > 0) {
            return "positive";
        }
        return "negative";
    }

    public String guarded(boolean fail) {
        try {
            if (fail) {
                throw new IllegalStateException("boom");
            }
            return "ok";
        } catch (IllegalStateException e) {
            return "caught";
        }
    }
}
