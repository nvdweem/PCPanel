package com.getpcpanel.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;

import org.junit.jupiter.api.Test;

class TemplateServiceTest {
    private static TemplateService service() {
        var service = new TemplateService();
        service.engine = TemplateRendererTest.engine();
        service.core = new CoreTemplateVariables();
        service.namespaces = List.of();
        service.init();
        return service;
    }

    private final TemplateService service = service();

    @Test
    void theAutomaticNameIsOnlyResolvedWhenUsed() {
        var scope = TemplateScope.EMPTY.withValue(42L).withName(() -> fail("name must not be resolved"));
        assertEquals("42%", service.render("{{ value }}%", scope, () -> "fallback"));

        var named = TemplateScope.EMPTY.withValue(42L).withName(() -> "Spotify");
        assertEquals("Spotify 42%", service.render("{{ name }} {{ value }}%", named, () -> "fallback"));
    }

    @Test
    void plainTextIsReturnedAsIs() {
        assertEquals("Music", service.render("Music", TemplateScope.EMPTY, () -> fail("no render for plain text")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theFocusedAppGivesItsNameAndItsVolume() {
        var app = new java.io.File("apps", "Spotify.exe");
        var snd = org.mockito.Mockito.mock(com.getpcpanel.integration.volume.platform.ISndCtrl.class);
        org.mockito.Mockito.when(snd.getFocusApplication()).thenReturn(app.getPath());
        org.mockito.Mockito.when(snd.getAllSessions()).thenReturn(List.of(
                new com.getpcpanel.integration.volume.platform.AudioSession(null, 7, app, "Spotify", null, 0.45f, true)));
        var instance = (jakarta.enterprise.inject.Instance<com.getpcpanel.integration.volume.platform.ISndCtrl>) org.mockito.Mockito.mock(jakarta.enterprise.inject.Instance.class);
        org.mockito.Mockito.when(instance.isResolvable()).thenReturn(true);
        org.mockito.Mockito.when(instance.get()).thenReturn(snd);
        service.core.sndCtrl = instance;

        assertEquals("Spotify", service.render("{{ focusApp }}", TemplateScope.EMPTY, () -> "fallback"));
        var focus = (CoreTemplateVariables.FocusAppView) service.core.get("focusApp", TemplateScope.EMPTY);
        assertEquals(45L, focus.getVolume());
        assertEquals(true, focus.getMuted());

        org.mockito.Mockito.when(snd.getAllSessions()).thenReturn(List.of());
        var silent = (CoreTemplateVariables.FocusAppView) service.core.get("focusApp", TemplateScope.EMPTY);
        assertEquals(null, silent.getVolume(), "no audio: no volume");
    }
}
