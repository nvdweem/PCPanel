package com.getpcpanel.device.feedback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.getpcpanel.alerts.ConditionStates;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.template.CoreTemplateVariables;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.template.TestTemplates;

import jakarta.enterprise.inject.Instance;

class PanelTemplateNamespaceTest {
    private static final String SERIAL = "S1";
    private AtomicLong now;
    private PanelTemplateNamespace panel;
    private FeedbackService feedback;
    private CoreTemplateVariables core;

    @BeforeEach
    void setUp() {
        now = new AtomicLong(5_000);
        panel = new PanelTemplateNamespace();
        panel.moved = new MovedControls();
        panel.moved.clock = now::get;
        var device = Mockito.mock(Device.class);
        Mockito.when(device.getSerialNumber()).thenReturn(SERIAL);
        Mockito.when(device.descriptor()).thenReturn(DescriptorFactory.forType(DeviceType.PCPANEL_PRO));
        panel.devices = Mockito.mock(DeviceHolder.class);
        Mockito.when(panel.devices.getDevice(SERIAL)).thenReturn(Optional.of(device));
        var conditions = Mockito.mock(ConditionStates.class);
        Mockito.when(conditions.scope(any(), anyString())).thenAnswer(i -> scope(Integer.parseInt(i.<String>getArgument(1).substring("control:".length()))));
        core = Mockito.mock(CoreTemplateVariables.class);
        Mockito.when(core.level(any())).thenAnswer(i -> i.<TemplateScope>getArgument(0).control() * 10L);
        feedback = Mockito.mock(FeedbackService.class);
        panel.core = core;
        panel.conditions = instance(conditions);
        panel.feedback = instance(feedback);
    }

    @SuppressWarnings("unchecked")
    private static <T> Instance<T> instance(T bean) {
        Instance<T> instance = Mockito.mock(Instance.class);
        Mockito.when(instance.get()).thenReturn(bean);
        return instance;
    }

    private static TemplateScope scope(int control) {
        return new TemplateScope(SERIAL, control, false, null, null, null, null);
    }

    private String render(String expression) {
        var root = panel.root(scope(1));
        return TestTemplates.render("{{ " + expression + " }}", Map.of("panel", root));
    }

    @Test
    void eachControlHasItsOwnValues() {
        Mockito.when(feedback.actionState(eq(SERIAL), any(), eq(5))).thenReturn(true);
        Mockito.when(feedback.isHeld(SERIAL, 1)).thenReturn(true);

        assertEquals("10", render("panel.target.level"));
        assertEquals("50", render("panel.control.get('slider0').level"));
        assertEquals("true", render("panel.control.slider0.on && panel.target.held"));
        assertEquals("", render("panel.control.get('gone').level"));
        assertEquals("false", render("panel.control.get('gone').muted == true"));
    }

    @Test
    void aControlIsMovedUntilASecondAfterItsLastTurn() {
        assertEquals("", render("panel.last.name"));
        panel.moved.onTurn(new KnobRotateEvent(SERIAL, 5, 100, true));
        assertEquals("false", render("panel.control.slider0.moved"), "the positions read at start are no turn");
        panel.moved.onTurn(new KnobRotateEvent(SERIAL, 5, 100, false));
        now.addAndGet(999);
        assertEquals("true", render("panel.control.slider0.moved"));
        assertEquals("false", render("panel.target.moved"));
        now.addAndGet(1);
        assertEquals("false", render("panel.control.slider0.moved"));
        assertEquals("50", render("panel.last.level"), "it stays the last one");
    }

    @Test
    void aControlWhoseLevelAsksForItselfHasNone() {
        Mockito.doAnswer(i -> render("panel.target.level").isEmpty() ? 7L : 0L).when(core).level(any());
        assertEquals("7", render("panel.target.level"));
    }

    @Test
    void theListNamesTheControls() {
        var ids = ((PanelTemplateNamespace.Root) panel.root(scope(1))).getControl();
        assertEquals(List.of("knob0", "knob1"), ids.keySet().stream().limit(2).toList());
        assertEquals(9, ids.size());
    }
}
