package com.getpcpanel.template;

import java.util.Collection;
import java.util.stream.Collectors;

import io.quarkus.qute.EngineBuilder;
import io.quarkus.qute.Expression;
import io.quarkus.qute.ResultMapper;
import io.quarkus.qute.TemplateNode.Origin;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;

/** Has a list in a text read as "a, b". */
@Singleton
public class ListText implements ResultMapper {
    void addTo(@Observes EngineBuilder builder) {
        builder.addResultMapper(new ListText());
    }

    @Override
    public boolean appliesTo(Origin origin, Object result) {
        return result instanceof Collection;
    }

    @Override
    public String map(Object result, Expression expression) {
        return ((Collection<?>) result).stream().map(String::valueOf).collect(Collectors.joining(", "));
    }
}
