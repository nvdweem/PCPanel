package com.getpcpanel.sensors;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.getpcpanel.sensors.SensorTemplateNamespace.ReadingView;
import com.getpcpanel.sensors.dto.Sensor;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.template.TestTemplates;

class SensorTemplateNamespaceTest {
    private static String text(double value, String unit) {
        return ReadingView.of(new Sensor("id", "CPU", "System", unit, value)).getText();
    }

    @Test
    void aReadingWithItsUnit() {
        assertEquals("45 °C", text(45.04, "°C"));
        assertEquals("83%", text(82.7, "%"));
        assertEquals("3.4 GHz", text(3.42, "GHz"));
        assertEquals("7", text(7, ""));
    }

    @Test
    void readingsAreFoundByIdOnceRead() {
        var namespace = new SensorTemplateNamespace();
        namespace.sensors = new SensorService() {
            @Override
            public Map<String, Sensor> current() {
                return Map.of("hwinfo:1:2", new Sensor("hwinfo:1:2", "CPU", "System", "°C", 81.2));
            }
        };
        namespace.prepare(java.util.List.of("sensor"));
        var roots = Map.of("sensor", namespace.root(TemplateScope.EMPTY));
        assertEquals("true", TestTemplates.render("{{ sensor.reading.get('hwinfo:1:2').value > 80 }}", roots));
        assertEquals("81.2 CPU", TestTemplates.render("{{ sensor.reading.get('hwinfo:1:2').value }} {{ sensor.reading.get('hwinfo:1:2') }}", roots));
        assertEquals("false", TestTemplates.render("{{ sensor.reading.get('gone').value > 80 }}", roots));
    }
}
