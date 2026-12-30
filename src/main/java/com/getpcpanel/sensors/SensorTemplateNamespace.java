package com.getpcpanel.sensors;

import java.util.Map;

import javax.annotation.Nullable;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.sensors.dto.Sensor;
import com.getpcpanel.template.LazyMap;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.util.concurrent.AskedReader;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

/** {@code {{ sensor.… }}}: the hardware readings a Sensor light can show, read about once a second while a text or condition asks. */
@ApplicationScoped
public class SensorTemplateNamespace implements TemplateNamespace {
    private static final long EVERY_MS = 1_000;
    private static final long FIRST_MS = 2_000;

    @Inject SensorService sensors;
    @Inject @Nullable Event<StateChangedEvent> changed;
    private final AskedReader<Map<String, Sensor>> readings = new AskedReader<>("sensor-values", EVERY_MS, Map.of(), () -> sensors.current(), this::fireChanged);

    private void fireChanged() {
        if (changed != null) {
            changed.fire(new StateChangedEvent(Source.sensors));
        }
    }

    @Override
    public String name() {
        return "sensor";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Override
    public void prepare(java.util.List<String> path) {
        readings.get();
        readings.awaitFirst(FIRST_MS);
    }

    @Override
    public boolean awaitAsked() {
        return readings.awaitFirst(FIRST_MS);
    }

    @Override
    public Object root(TemplateScope scope) {
        return new Root(readings);
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("Hardware sensors")
    public static final class Root {
        private final AskedReader<Map<String, Sensor>> readings;

        Root(AskedReader<Map<String, Sensor>> readings) {
            this.readings = readings;
        }

        @TemplateDoc("The readings, by id")
        public LazyMap<ReadingView> getReading() {
            var now = readings.get();
            return LazyMap.of(now, id -> ReadingView.of(now.get(id)));
        }
    }

    @TemplateData
    @RegisterForReflection
    public record ReadingView(@TemplateDoc("Name") String name, @TemplateDoc("The number") double value, @TemplateDoc("Unit") String unit) {
        static ReadingView of(Sensor sensor) {
            return new ReadingView(sensor.name(), Math.round(sensor.value() * 10) / 10d, StringUtils.defaultString(sensor.unit()));
        }

        @TemplateDoc("The number with its unit, such as 45 °C")
        public String getText() {
            var number = Math.abs(value) >= 10 || value == Math.rint(value) ? String.valueOf(Math.round(value)) : String.valueOf(value);
            return unit.isBlank() ? number : number + ("%".equals(unit) ? "" : " ") + unit;
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
