package com.getpcpanel.alerts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.alerts.ConditionText.Branch;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;

class ConditionTextTest {
    @Test
    void anExpressionIsReadWithoutSigns() {
        assertEquals("{{ obs.streaming }}", ConditionText.template(" obs.streaming "));
        assertEquals("{{#if a}}true{{/if}}", ConditionText.template("{{#if a}}true{{/if}}"));
        assertEquals("a && b", ConditionText.withoutSigns("{{ a && b }}"));
        assertEquals("{{ a }}{{ b }}", ConditionText.withoutSigns("{{ a }}{{ b }}"));
    }

    @Test
    void yesAndBlinkCount() {
        assertEquals(AlertEffect.STEADY, ConditionText.verdict(" True "));
        assertEquals(AlertEffect.BLINK, ConditionText.verdict("blink"));
        assertNull(ConditionText.verdict("false"));
        assertNull(ConditionText.verdict("50"));
        assertNull(ConditionText.verdict(null));
    }

    @Test
    void aSingleTagBecomesOneCondition() {
        var split = ConditionText.split("{{ ha.entity.get('light.desk').percent > 50 }}");
        assertEquals(List.of(new Branch("ha.entity.get('light.desk').percent > 50", AlertEffect.STEADY)), split.branches());
        assertNull(split.otherwise());
    }

    @Test
    void sectionsBecomeConditionsInOrder() {
        var split = ConditionText.split("{{#if muted}}blink{{#else if bank.name == 'Music'}}off{{#else}}true{{/if}}");
        assertEquals(List.of(new Branch("muted", AlertEffect.BLINK), new Branch("bank.name == 'Music'", AlertEffect.OFF)), split.branches());
        assertEquals("on", split.otherwise());
    }

    @Test
    void anIfOnAValueThatIsNoYesOrNoKeepsCountingAnyValue() {
        assertEquals("bank.name ? true : false", ConditionText.split("{{#if bank.name}}true{{/if}}").branches().getFirst().condition());
    }

    @Test
    void whatCannotBeTakenApartStaysWhole() {
        var template = "{{#for a in audio.apps}}{{ a.muted }}{{/for}}";
        assertEquals(List.of(new Branch(template, AlertEffect.STEADY)), ConditionText.split(template).branches());
    }

    @Test
    void aFixedWordIsWhatItIsOtherwise() {
        assertEquals("on", ConditionText.split("true").otherwise());
        assertEquals("blink", ConditionText.split("blink").otherwise());
        assertEquals("off", ConditionText.split("no").otherwise());
    }
}
