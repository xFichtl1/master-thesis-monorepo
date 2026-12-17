package com.example.itest;

public class T4 {
    // Method dependency: T4.t(), Bar.publicMethodToOverride()
    // File dependency: T4, Bar
    public void t(Bar bar) {
        bar.publicMethodToOverride();
    }
}
