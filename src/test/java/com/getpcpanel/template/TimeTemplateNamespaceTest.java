package com.getpcpanel.template;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TimeTemplateNamespaceTest {
    /** Sunday 27 December 2026. */
    private static String render(String expression, String time) {
        var clock = Clock.fixed(Instant.parse("2026-12-27T" + time + ":00Z"), ZoneOffset.UTC);
        return TestTemplates.render("{{ " + expression + " }}", Map.of("time", new TimeTemplateNamespace.Root(clock)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "time.clock | 07:05 | 07:05", "time.clockWithSeconds | 07:05 | 07:05:00", "time.hour | 07:05 | 07", "time.minute | 07:05 | 05",
            "time.second | 07:05 | 00", "time.digits | 07:05 | ' 070500   '", "time.pattern.get('HH.mm.ss') | 07:05 | 07.05.00",
            "time.pattern.get('EEE d MMM yyyy') | 22:15 | Sun 27 Dec 2026", "time.pattern.get('nope') | 22:15 | ''", "time.hour >= 7 | 07:05 | true",
            "time.date | 22:15 | 27 Dec", "time.weekday | 22:15 | Sunday", "time.minutes | 22:15 | 1335",
            "time.between.get('22:00-06:00') | 22:00 | true", "time.between.get('22:00-06:00') | 05:59 | true", "time.between.get('22:00-06:00') | 06:00 | false",
            "time.between.get('9:00-17:00') | 12:00 | true", "time.between.get('09:00-17:00') | 17:00 | false", "time.between.get('soon') | 12:00 | false",
            "time.on.get('sat,sun') | 12:00 | true", "time.on.get('mon,tue') | 12:00 | false", "time.on.sun && time.between.get('10:00-13:00') | 12:00 | true" })
    void tellsTheTime(String expression, String time, String expected) {
        assertEquals(expected, render(expression, time));
    }
}
