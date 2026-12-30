package com.getpcpanel.commands.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class CommandValueOutputTest {
    @Test
    void sendsNothingWhereTheFormulaHasNoOutcome() {
        assertEquals(List.of(), sent("log(x - 1)")); // minus infinity: a button is at x = 1
        assertEquals(List.of(), sent("sqrt(0 - x)"));
        assertEquals(List.of(), sent("1 / (x - 1)"));
        assertEquals(List.of(50d), sent("x * 50"));
    }

    private static List<Double> sent(String formula) {
        var values = new ArrayList<Double>();
        new CommandValueOutput(null, null, formula, null, null, null) {
            @Override
            protected void send(double value, boolean immediate) {
                values.add(value);
            }

            @Override
            public String sentKey() {
                return "test";
            }

            @Override
            public String buildLabel() {
                return "";
            }
        }.execute();
        return values;
    }
}
