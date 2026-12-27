package com.getpcpanel.alerts;

import java.util.Set;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Reserve;

@Reserve
@Priority(0)
@ApplicationScoped
class NoNotificationWatch implements NotificationWatch {
    @Override
    public Set<String> appsWithNotifications() {
        return Set.of();
    }
}
