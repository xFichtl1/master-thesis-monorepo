/*
 * The four file-level change kinds from the paper:
 * ADDED_FILE (AF), DELETED_FILE (DF),
 * CLASS_HEADER_CHANGE (CH, e.g. superclass/interface change or recompilation for a newer JDK),
 * and CHANGED_FILE (CF, body changed).
 */
package org.hyrts.next.core.model;

public enum FileChangeType {
    ADDED_FILE("AF"),
    DELETED_FILE("DF"),
    CLASS_HEADER_CHANGE("CH"),
    CHANGED_FILE("CF");

    private final String mnemonic;

    FileChangeType(String mnemonic) {
        this.mnemonic = mnemonic;
    }

    public String mnemonic() {
        return mnemonic;
    }
}
