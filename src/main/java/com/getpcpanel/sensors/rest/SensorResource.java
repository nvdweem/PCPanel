package com.getpcpanel.sensors.rest;

import java.util.List;

import com.getpcpanel.sensors.SensorService;
import com.getpcpanel.sensors.dto.Sensor;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

@Path("/api/sensors")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
public class SensorResource {
    @Inject SensorService sensors;

    /** Every reading a sensor light can show right now, with its current value. */
    @GET
    public List<Sensor> list() {
        return sensors.list();
    }
}
