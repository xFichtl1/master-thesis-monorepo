/*
 * consume() method touches three other classes WITHOUT invoking any of their own instrumented methods:
 *   - INVOKEINTERFACE AccessService.perform()
 *   - GETSTATIC AccessField.VALUE
 *   - LDC AccessLiteral.class
 * plus a GETSTATIC of java.lang.System
 */
package com.example.fixture;

public class AccessConsumer {

    public String consume(AccessService service) {
        service.perform();
        Object value = AccessField.VALUE;
        Class<?> literal = AccessLiteral.class;
        java.io.PrintStream stream = System.out;
        return "" + value + literal.getName() + (stream != null);
    }
}
