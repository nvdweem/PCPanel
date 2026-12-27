package com.getpcpanel.template;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What isn't there reads as no in a condition, and numbers in text compare as numbers. */
class TemplateAbsentValuesTest {
    public record App(boolean muted, Long volume) {
    }

    private static String render(String expression) {
        var messages = Map.of("temp", "21.5", "door", "open");
        var roots = new HashMap<String, Object>();
        roots.put("app", LazyMap.of(Map.of("spotify", 1), k -> new App(true, null)));
        roots.put("topic", LazyMap.open(List::of, messages::get));
        roots.put("banks", List.of("Music", "Games"));
        roots.put("nothing", null);
        return TestTemplates.render("{{ " + expression + " }}", roots);
    }

    @ParameterizedTest
    @ValueSource(strings = { "app.get('x').muted && true", "app.get('x').muted == true", "app.get('spotify').volume > 5", "app.get('x').volume > 5", "app.get('x').volume <= 5",
            "topic.get('none') > 5", "topic.get('none') == 'on'", "nothing > 3", "topic.get('door') > 3" })
    void whatIsNotThereIsNo(String condition) {
        assertEquals("false", render(condition));
    }

    @Test
    void aValueThatIsNotThereIsEmpty() {
        assertEquals("", render("app.get('x').muted"));
        assertEquals("true", render("!app.get('x').muted"));
    }

    @ParameterizedTest
    @CsvSource({ "topic.get('temp') > 20,true", "topic.get('temp') < 20,false", "topic.get('temp') <= 21.5,true", "topic.get('temp') == 21.5,true" })
    void aNumberInTextIsComparedAsANumber(String condition, String expected) {
        assertEquals(expected, render(condition));
    }

    @Test
    void aListReadsAsText() {
        assertEquals("Music, Games", render("banks"));
    }
}
