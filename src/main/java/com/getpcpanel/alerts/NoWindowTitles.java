package com.getpcpanel.alerts;

import java.util.List;
import java.util.Map;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Reserve;

@Reserve
@Priority(0)
@ApplicationScoped
class NoWindowTitles implements WindowTitles {
    @Override
    public Map<String, List<String>> titles() {
        return Map.of();
    }
}
