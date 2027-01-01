package com.getpcpanel.rest.model.ws;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonSubTypes.Type;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeInfo.As;
import com.fasterxml.jackson.annotation.JsonTypeInfo.Id;
import com.getpcpanel.rest.model.dto.DeviceSnapshotDto;

@JsonTypeInfo(use = Id.NAME, include = As.PROPERTY, property = "type")
@JsonSubTypes({
        @Type(value = WsAssignmentChangedEvent.class, name = "assignment_changed"),
        @Type(value = WsBanksChangedEvent.class, name = "banks_changed"),
        @Type(value = WsBrightnessOwnerEvent.class, name = "brightness_owner"),
        @Type(value = WsOutputChangedEvent.class, name = "output_changed"),
        @Type(value = WsOutputLevelsEvent.class, name = "output_levels"),
        @Type(value = WsOutputFollowingEvent.class, name = "output_following"),
        @Type(value = WsBankChangedEvent.class, name = "bank_changed"),
        @Type(value = WsButtonEvent.class, name = "button_press"),
        @Type(value = WsDeviceConnectedEvent.class, name = "device_connected"),
        @Type(value = WsDeviceDisconnectedEvent.class, name = "device_disconnected"),
        @Type(value = WsDeviceRemovedEvent.class, name = "device_removed"),
        @Type(value = WsDeviceOrderEvent.class, name = "device_order"),
        @Type(value = WsDeviceRenamedEvent.class, name = "device_renamed"),
        @Type(value = WsKnobEvent.class, name = "knob_rotate"),
        @Type(value = WsControlPositionEvent.class, name = "control_position"),
        @Type(value = WsVirtualFunctionEvent.class, name = "virtual_function"),
        @Type(value = WsLightingChangedEvent.class, name = "lighting_changed"),
        @Type(value = WsProfileSwitchedEvent.class, name = "profile_switched"),
        @Type(value = WsVisualColorsChangedEvent.class, name = "visual_colors_changed"),
        @Type(value = DeviceSnapshotDto.class, name = "device_snapshot"),
        @Type(value = WsControlSettingChangedEvent.class, name = "control_setting_changed"),
        @Type(value = WsNewVersionAvailableEvent.class, name = "new_version_available"),
        @Type(value = WsHistoryChangedEvent.class, name = "history_changed"),
        @Type(value = WsAlertsLitEvent.class, name = "alerts_lit"),
        @Type(value = WsIntegrationStatusEvent.class, name = "integration_status"),
        @Type(value = WsAgentRequestsEvent.class, name = "agent_requests"),
        @Type(value = WsSettingsChangedEvent.class, name = "settings_changed")
})
public interface WsEvent {
}
