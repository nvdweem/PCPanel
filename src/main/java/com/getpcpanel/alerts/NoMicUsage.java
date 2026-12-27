package com.getpcpanel.alerts;

import java.util.Set;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Reserve;

@Reserve
@Priority(0)
@ApplicationScoped
class NoMicUsage implements MicUsage {
    @Override
    public Set<String> appsUsingMic() {
        return Set.of();
    }
}
