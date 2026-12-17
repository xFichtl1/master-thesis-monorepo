package org.hyrts.next.core.util;

public class HyRtsException extends RuntimeException {

    public enum Category { CONFIG, STATE_FORMAT, ANALYSIS, IO }

    private final Category category;

    public HyRtsException(Category category, String message) {
        super(message);
        this.category = category;
    }

    public HyRtsException(Category category, String message, Throwable cause) {
        super(message, cause);
        this.category = category;
    }

    public Category category() {
        return category;
    }
}
