package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.device.provider.DeviceProviderRegistry;
import com.getpcpanel.device.provider.midi.MidiLearnService;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.TemplatePicture;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.rest.MidiResource;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.image.PngDecoder;

import jakarta.enterprise.event.Event;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class AgentMidiTest {
    private static final ObjectMapper MAPPER = JsonMapper.builderWithJackson2Defaults().build();
    private static final String BUILT_IN = "behringer-x-touch-one-mc";
    private static final String PIXEL =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==";

    @TempDir Path tmp;
    private MidiTemplateRegistry templates;
    private MidiProvider midi;
    private MidiLearnService learning;
    private AgentEditor editor;
    private AgentMidi sut;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        templates = new MidiTemplateRegistry("midi-templates", tmp.resolve("templates"));
        midi = mock(MidiProvider.class);
        learning = mock(MidiLearnService.class);
        var providers = mock(DeviceProviderRegistry.class);
        when(providers.find(MidiProvider.PROVIDER_ID, MidiProvider.class)).thenReturn(Optional.of(midi));
        var resource = new MidiResource();
        set(resource, "registry", providers);
        set(resource, "templates", templates);
        set(resource, "learn", learning);
        editor = new AgentEditor();
        editor.saveService = mock(SaveService.class);
        editor.settingsChanged = mock(Event.class);
        sut = new AgentMidi();
        sut.editor = editor;
        sut.resource = resource;
        sut.templates = templates;
        sut.learning = learning;
        sut.providers = providers;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static ObjectNode json(String text) {
        try {
            return (ObjectNode) MAPPER.readTree(text.replace('\'', '"'));
        } catch (Exception e) {
            throw new IllegalArgumentException(text, e);
        }
    }

    private static String fails(Executable work) {
        return assertThrows(AgentException.class, work).getMessage();
    }

    /** A template of a fader and a button, and its id. */
    private String made() {
        var result = sut.create("Mine", null, json("""
                {'layout':{'width':100,'height':50},'controls':[
                 {'id':'fader','kind':'fader','label':'Volume','rect':{'x':5,'y':5,'w':10,'h':40},'input':{'type':'cc','channel':0,'number':7}},
                 {'id':'mute','kind':'button','rect':{'x':30,'y':5,'w':20,'h':10},'input':{'type':'note','channel':0,'number':16},'outputs':[{'recipe':'noteLed'}]}]}""")).result();
        return result.replaceAll(".* with id (\\S+);.*", "$1");
    }

    private MidiTemplate template(String id) {
        return templates.find(id).orElseThrow();
    }

    @Test
    void makesAndChangesATemplateControlByControl() {
        var id = made();
        assertEquals(2, template(id).controls().size());

        sut.change(id, json("{'controls':[{'id':'fader','rect':{'x':8}},{'id':'pad','kind':'pad','rect':{'x':60,'y':5,'w':10,'h':10},'input':{'type':'note','channel':0,'number':36}}]}"),
                List.of("mute"), null);

        var next = template(id);
        assertEquals(List.of("fader", "pad"), next.controls().stream().map(MidiTemplate.TemplateControl::id).toList());
        assertEquals(new MidiTemplate.Rect(8, 5, 10, 40, null), next.controls().getFirst().rect(), "what isn't named stays");
        assertEquals("Volume", next.controls().getFirst().label());

        sut.change(id, json("{'controls':[{'id':'fader','label':null}]}"), null, null);
        assertEquals(null, template(id).controls().getFirst().label());
    }

    @Test
    void aRenamedControlIsStillTheOneOthersName() {
        var id = made();
        sut.change(id, json("{'controls':[{'id':'level','kind':'meter','follows':'fader','rect':{'x':20,'y':5,'w':4,'h':40},'outputs':[{'recipe':'mackieMeter'}]}]}"), null, null);

        sut.change(id, json("{}"), null, Map.of("fader", "mute", "mute", "fader"));

        var controls = template(id).controls();
        assertEquals(MidiTemplate.ControlKind.fader, controls.getFirst().kind());
        assertEquals("mute", controls.getFirst().id());
        assertEquals("mute", controls.get(2).follows());
        org.mockito.Mockito.verify(midi).renameControls(id, Map.of("fader", "mute", "mute", "fader"));
        assertTrue(fails(() -> sut.change(id, json("{}"), null, Map.of("fader", "mute"))).contains("already"));
        assertTrue(fails(() -> sut.change(id, json("{}"), null, Map.of("fader", "a:b"))).contains("can't be an id"));
    }

    @Test
    void refusesWhatIsWrongAndSaysWhere() {
        var id = made();
        var before = template(id);

        assertTrue(fails(() -> sut.change(id, json("{'controls':[{'id':'fader','colour':'#FF0000'}]}"), null, null)).contains("controls[0].colour"));
        assertTrue(fails(() -> sut.change(id, json("{'controls':[{'id':'fader','kind':'slider'}]}"), null, null)).contains("controls[0].kind"));
        assertTrue(fails(() -> sut.change(id, json("{'controls':[{'id':'fader','rect':{'x':95}}]}"), null, null)).contains("outside the layout"));
        assertTrue(fails(() -> sut.change(id, json("{'controls':[{'id':'new','kind':'button','input':{'type':'note'}}]}"), null, null)).contains("number"));
        assertTrue(fails(() -> sut.change(id, json("{'controls':[{'id':'mute','icon':'rocket'}]}"), null, null)).contains("rocket"));
        assertTrue(fails(() -> sut.change(id, json("{'id':'other'}"), null, null)).contains("id"));
        assertTrue(fails(() -> sut.change(id, json("{'setups':[]}"), null, null)).contains("setups"));
        assertTrue(fails(() -> sut.change(id, json("{}"), List.of("nope"), null)).contains("nope"));
        assertEquals(before, template(id));
    }

    @Test
    void whatComesWithPcPanelIsOnlyCopied() {
        assertTrue(fails(() -> sut.change(BUILT_IN, json("{'name':'Mine'}"), null, null)).contains("copy"));
        assertTrue(fails(() -> sut.delete(BUILT_IN)).contains("can't be deleted"));

        var id = sut.create("My X-Touch", BUILT_IN, json("{'description':'Changed'}")).result().replaceAll(".* with id (\\S+);.*", "$1");

        assertEquals(template(BUILT_IN).controls(), template(id).controls());
        assertEquals("My X-Touch", template(id).name());
        assertEquals("Changed", template(id).description());
    }

    @Test
    void aPictureIsNamedAndKeptByItsName() {
        var id = made();
        sut.change(id, json("{'layout':{'decorations':[{'kind':'image','rect':{'x':60,'y':20,'w':10,'h':10},'image':'" + PIXEL + "'}]}}"), null, null);

        var shown = sut.show(id);
        var decorations = shown.path("layout").path("decorations");
        assertTrue(decorations.path(0).path("image").asString("").startsWith("picture:" + id));

        ((ObjectNode) decorations.get(0)).withObject("rect").put("x", 70);
        sut.change(id, MAPPER.createObjectNode().set("layout", shown.path("layout")), null, null);
        assertEquals(PIXEL, template(id).layout().decorations().getFirst().image());
        assertEquals(70, template(id).layout().decorations().getFirst().rect().x());
    }

    @Test
    void takesBackItsChangesInTurn() {
        var id = made();
        var first = template(id);
        sut.change(id, json("{'name':'Other'}"), null, null);
        sut.delete(id);

        editor.undo();
        assertEquals("Other", template(id).name());
        editor.undo();
        assertEquals(first, template(id));
        editor.undo();
        assertTrue(templates.find(id).isEmpty());
    }

    @Test
    void doesNotTakeBackWhatTheUserChangedSince() {
        var id = made();
        sut.change(id, json("{'name':'Other'}"), null, null);
        var t = template(id);
        templates.saveUser(new MidiTemplate(1, id, "The user's", null, null, null, t.controls(), t.layout(), null));

        assertTrue(fails(() -> editor.undo()).contains("changed meanwhile"));
        assertEquals("The user's", template(id).name());
    }

    @Test
    void aTemplateInUseStays() {
        var id = made();
        when(midi.devicesUsing(id)).thenReturn(List.of("X-Touch"));

        assertTrue(fails(() -> sut.delete(id)).contains("X-Touch"));
        assertTrue(fails(() -> editor.undo()).contains("runs this template"));
        assertTrue(templates.find(id).isPresent());
    }

    @Test
    void doesNotInterruptTheTemplateEditorsLearning() {
        when(learning.isLearning("midi:x")).thenReturn(true);

        assertTrue(fails(() -> sut.learn("midi:x", 1)).contains("already"));
        org.mockito.Mockito.verify(learning, org.mockito.Mockito.never()).start(any());
    }

    @Test
    void drawsEveryBuiltInTemplate() {
        for (var template : templates.all()) {
            for (var function : Stream.concat(Stream.of("normal"), template.functions().stream()).toList()) {
                var image = PngDecoder.decode(TemplatePicture.png(template, function, true));
                assertNotNull(image, template.id());
                assertEquals(1200, Math.max(image.width(), image.height()));
                assertTrue(Arrays.stream(image.argb()).distinct().count() > 50, "more than an empty device");
            }
        }
        assertTrue(fails(() -> sut.picture(BUILT_IN, "nope", false)).contains("master"));
    }

    @Test
    void thePicturesHaveEveryIconTheTemplateEditorOffers() throws Exception {
        var source = Files.readString(Path.of("src/main/webui/src/app/pages/template-builder/template-builder.component.ts"));
        var offered = java.util.regex.Pattern.compile("\\['([a-z0-9-]+)', '").matcher(source.split("const TEMPLATE_ICONS")[1].split("];")[0])
                                             .results().map(m -> m.group(1)).toList();
        assertFalse(offered.isEmpty());
        assertEquals(offered, TemplatePicture.icons(), "run tools/generate-agent-glyphs.py");
    }

    @Test
    void theGuideNamesEverythingATemplateHas() {
        var guide = AgentMidi.guide();
        var words = List.of(guide.split("[^A-Za-z0-9]+"));
        Stream.of(MidiTemplate.TemplateControl.class, MidiTemplate.InputBinding.class, MidiTemplate.OutputBinding.class, MidiTemplate.Layout.class,
                      MidiTemplate.Decoration.class, MidiTemplate.Rect.class, MidiTemplate.MatchRule.class)
              .flatMap(type -> Arrays.stream(type.getRecordComponents())).map(RecordComponent::getName)
              .forEach(name -> assertTrue(words.contains(name), "agent/midi-template.md doesn't tell about " + name));
        Stream.of(MidiTemplate.ControlKind.values(), MidiTemplate.InputType.values(), MidiTemplate.RelativeEncoding.values(), MidiTemplate.OutputRecipe.values(),
                      MidiTemplate.DecorationKind.values())
              .flatMap(Arrays::stream).map(Enum::name)
              .forEach(name -> assertTrue(words.contains(name), "agent/midi-template.md doesn't tell about " + name));
        assertTrue(guide.contains("skip-forward"));
    }

    /** Leaves the pictures in target, to look at. */
    @Test
    void writesThePicturesToLookAt() throws Exception {
        Files.createDirectories(Path.of("target/template-pictures"));
        Files.write(Path.of("target/template-pictures/built-in.png"), TemplatePicture.png(template(BUILT_IN), "normal", false));
        Files.write(Path.of("target/template-pictures/ids.png"), TemplatePicture.png(template(BUILT_IN), "normal", true));
    }
}
