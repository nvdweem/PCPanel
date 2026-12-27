package com.getpcpanel.alerts;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.profile.SaveService;
import com.getpcpanel.rest.EventBroadcaster;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.NotificationShow;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/** The notifications of a control, for the web UI. */
@Path("/api/alerts")
@ApplicationScoped
public class AlertResource {
    @Inject AlertService alerts;
    @Inject SaveService saveService;
    @Inject EventBroadcaster broadcaster;

    /** Notification senders seen (Windows handler ids, Linux app names), sorted, for the source picker. */
    @GET
    @Path("/notification-sources")
    public List<String> notificationSources() {
        return alerts.notificationSources().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    /** Shows the saved notification {@code id} for a few seconds. */
    @POST
    @Path("/preview/{id}")
    public Response preview(@PathParam("id") String id) {
        return alerts.preview(id) ? Response.noContent().build() : Response.status(Response.Status.NOT_FOUND).build();
    }

    /**
     * The notifications of {@code control} on device {@code serial}: those of profile {@code profile} only, those of every
     * profile, and how the control shows them, saved together so one can move from one block to the other.
     */
    @PUT
    @Path("/{serial}/profiles/{profile}/controls/{control}")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response setNotifications(@PathParam("serial") String serial, @PathParam("profile") String profileName, @PathParam("control") String control,
            ControlNotificationsDto update) {
        var deviceSave = saveService.get().getDevices().get(serial);
        if (deviceSave == null) {
            throw new NotFoundException("Device not found: " + serial);
        }
        var profile = deviceSave.getProfile(profileName).orElseThrow(() -> new NotFoundException("Profile not found: " + profileName));
        if (StringUtils.isBlank(control)) {
            return Response.status(Response.Status.BAD_REQUEST).build();
        }
        var own = new HashMap<>(profile.getNotifications());
        put(own, control, update.profile());
        profile.setNotifications(own);
        var every = deviceSave.getNotifications() == null ? new HashMap<String, List<NotificationAlert>>() : new HashMap<>(deviceSave.getNotifications());
        // "Is muted" is about the action, which belongs to the profile
        put(every, control, update.every() == null ? null : update.every().stream().filter(a -> a.trigger() != AlertTrigger.MUTED).toList());
        deviceSave.setNotifications(every);
        var shows = deviceSave.getNotificationShow() == null ? new HashMap<String, NotificationShow>() : new HashMap<>(deviceSave.getNotificationShow());
        if (update.show() == null || update.show().isDefault()) {
            shows.remove(control);
        } else {
            shows.put(control, update.show());
        }
        deviceSave.setNotificationShow(shows);
        saveService.save();
        broadcaster.resend(serial);
        return Response.noContent().build();
    }

    private static void put(java.util.Map<String, List<NotificationAlert>> byControl, String control, @Nullable List<NotificationAlert> list) {
        if (list == null || list.isEmpty()) {
            byControl.remove(control);
            return;
        }
        byControl.put(control, list.stream().map(a -> (StringUtils.isBlank(a.id()) ? a.withId(UUID.randomUUID().toString()) : a).withTarget(null)).toList());
    }

    /**
     * A control's notifications.
     *
     * @param profile those of the profile only, top first
     * @param every   those of every profile, top first
     * @param show    how the control shows more than one; null is the top one
     */
    public record ControlNotificationsDto(@Nullable List<NotificationAlert> profile, @Nullable List<NotificationAlert> every, @Nullable NotificationShow show) {
    }
}
