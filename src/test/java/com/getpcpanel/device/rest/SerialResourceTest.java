package com.getpcpanel.device.rest;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import jakarta.ws.rs.BadRequestException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.DeviceProviderRegistry;
import com.getpcpanel.device.provider.deej.DeejSerialProvider;
import com.getpcpanel.device.provider.deej.SerialTransport;
import com.getpcpanel.device.provider.maple.MapleSerialProvider;
import com.getpcpanel.rest.model.dto.AddDeejDeviceDto;
import com.getpcpanel.rest.model.dto.AddMapleDeviceDto;

class SerialResourceTest {
    private SerialResource resource;
    private DeejSerialProvider deej;
    private MapleSerialProvider maple;

    @BeforeEach
    void setUp() {
        deej = mock(DeejSerialProvider.class);
        maple = mock(MapleSerialProvider.class);
        when(deej.listPorts()).thenReturn(List.of(new SerialTransport.PortInfo("COM3", "Arduino")));
        resource = new SerialResource();
        resource.registry = mock(DeviceProviderRegistry.class);
        when(resource.registry.find(DeejSerialProvider.PROVIDER_ID, DeejSerialProvider.class)).thenReturn(Optional.of(deej));
        when(resource.registry.find(MapleSerialProvider.PROVIDER_ID, MapleSerialProvider.class)).thenReturn(Optional.of(maple));
    }

    @Test
    void onlyAListedPortIsOpened() {
        assertThrows(BadRequestException.class, () -> resource.addDeej(new AddDeejDeviceDto("\\\\host\\pipe\\x", 9600, null, null)));
        assertThrows(BadRequestException.class, () -> resource.addMaple(new AddMapleDeviceDto("/dev/null", null)));
        verify(deej, never()).addManual(any(), any(), any(), any());
        verify(maple, never()).addManual(any(), any());

        resource.addMaple(new AddMapleDeviceDto("COM3", null));
        verify(maple).addManual("COM3", null);
    }
}
