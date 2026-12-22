package com.getpcpanel.rest;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.StepReadings;
import com.getpcpanel.commands.ValueSteps;
import com.getpcpanel.rest.model.dto.StepNowDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

/** The NOW line of an action on a control that sends steps (an MQTT, OSC or Home Assistant action on a jog wheel). */
@Path("/api/steps")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
public class StepsResource {
    @Inject StepReadings readings;

    /**
     * {@code reading}: where the action reads (as {@link StepReadings} names it), empty when nothing is filled in;
     * {@code sent}: what it sends to, for the value it sent last from control {@code control} of {@code device}.
     */
    @GET
    @Path("/now")
    public StepNowDto now(@QueryParam("device") String device, @QueryParam("control") int control,
            @QueryParam("sent") @Nullable String sent, @QueryParam("reading") @Nullable String reading) {
        if (StringUtils.isNotBlank(reading)) {
            return new StepNowDto(readings.latest(reading), true);
        }
        return new StepNowDto(sent == null ? null : ValueSteps.lastSent(device, control, sent), false);
    }
}
