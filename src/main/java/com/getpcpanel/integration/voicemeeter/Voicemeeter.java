package com.getpcpanel.integration.voicemeeter;

import static com.getpcpanel.util.Util.map;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import javax.annotation.Nonnull;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;
import org.jetbrains.annotations.Contract;

import javax.annotation.Nullable;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.concurrent.AppThreads;

import io.quarkus.scheduler.Scheduled;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.Getter;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

@Log4j2
@ApplicationScoped
public final class Voicemeeter {
    /** How often changes are looked for while something shows them. */
    static final long SHOWN_CHECK_MILLIS = 100;
    /** How long after the last question something still counts as showing them; whatever does asks every second. */
    static final long SHOWN_MILLIS = 5_000;
    @Inject
    SaveService save;
    @Inject
    VoicemeeterAPI api;
    @Inject
    Event<Object> eventBus;

    private volatile int version = -1; // written by the scheduled poll thread, read by command/REST threads
    private volatile boolean hasFinishedConnection;
    private static final long LABEL_MS = 5_000;
    private final Map<String, Label> labels = new ConcurrentHashMap<>();
    private volatile boolean hasLoggedIn;
    /** VoiceMeeter only exists on Windows. */
    boolean windows = SystemUtils.IS_OS_WINDOWS;
    LongSupplier clock = () -> System.nanoTime() / 1_000_000;
    private volatile long askedAt;
    private final AtomicBoolean checkingOften = new AtomicBoolean();
    private final ScheduledExecutorService often;
    private final VoicemeeterVersion[] versions = { VoicemeeterVersion.VOICEMEETER, VoicemeeterVersion.BANANA, VoicemeeterVersion.POTATO };

    public Voicemeeter() {
        this(Executors.newSingleThreadScheduledExecutor(AppThreads.factory("voicemeeter-changes", true)));
    }

    Voicemeeter(ScheduledExecutorService often) {
        this.often = often;
    }

    @Getter
    public enum ControlType {
        STRIP("Input"),
        BUS("Output");

        private final String dn;

        ControlType(String dn) {
            this.dn = dn;
        }

        public String getName() {
            return name().charAt(0) + name().substring(1).toLowerCase(Locale.ROOT);
        }

        public String toString() {
            return dn;
        }

        @Nullable
        public static ControlType fromDn(@Nonnull String in) {
            return switch (in.toLowerCase(Locale.ROOT)) {
                case "input" -> STRIP;
                case "output" -> BUS;
                default -> null;
            };
        }
    }

    public enum DialControlMode {
        NEG_12_TO_12("-12 to 12"),
        ZERO_TO_10("0 to 12"),
        NEG_40_TO_12("-40 to 12"),
        NEG_60_TO_12("-60 to 12"),
        NEG_INF_TO_12("-Inf to 12"),
        NEG_INF_TO_ZERO("-Inf to 0");

        private final String dn;

        DialControlMode(String dn) {
            this.dn = dn;
        }

        public String toString() {
            return dn;
        }
    }

    public enum ButtonControlMode {
        ENABLE("Enable"),
        DISABLE("Disable"),
        TOGGLE("Toggle"),
        STRING("String");

        private final String dn;

        ButtonControlMode(String dn) {
            this.dn = dn;
        }

        public String toString() {
            return dn;
        }
    }

    public enum ButtonType {
        MONO("Mono", "mono"),
        MUTE("Mute", "Mute"),
        SOLO("Solo", "solo"),
        MC("MC", "M.C"),
        EQ("EQ.on", "EQ"),
        A1("A1", "A1"),
        A2("A2", "A2"),
        A3("A3", "A3"),
        A4("A4", "A4"),
        A5("A5", "A5"),
        B1("B1", "B1"),
        B2("B2", "B2"),
        B3("B3", "B3"),
        SEL("Sel", "SEL"),
        MIXA("mode.Amix", "MIXA"),
        MIXB("mode.Bmix", "MIXB"),
        REPEAT("mode.Repeat", "Repeat"),
        COMPOSITE("mode.Composite", "Composite");

        @SuppressWarnings("MapReplaceableByEnumMap")
        private static final Map<VoicemeeterVersion, List<ButtonType>> stateButtons = new HashMap<>();
        private static final List<ButtonType> muteList = List.of(MUTE);

        @Getter private final String parameterName;
        private final String dn;

        ButtonType(String parameterName, String dn) {
            this.parameterName = parameterName;
            this.dn = dn;
        }

        public String toString() {
            return dn;
        }

        private static Map<VoicemeeterVersion, List<ButtonType>> getStateButtons() {
            if (stateButtons.isEmpty()) {
                stateButtons.putAll(Map.of(
                        VoicemeeterVersion.VOICEMEETER, List.of(MUTE, A1, B1),
                        VoicemeeterVersion.BANANA, List.of(MUTE, A1, A2, A3, B1, B2),
                        VoicemeeterVersion.POTATO, List.of(MUTE, A1, A2, A3, A4, A5, B1, B2, B3)
                ));
            }
            return stateButtons;
        }

        public static List<ButtonType> stateButtonsFor(ControlType type, VoicemeeterVersion version) {
            return type == ControlType.BUS ? muteList : getStateButtons().get(version);
        }

        @Nullable
        public static ButtonType fromName(String name) {
            return StreamEx.of(values()).findFirst(value -> StringUtils.equalsIgnoreCase(value.getParameterName(), name)).orElse(null);
        }
    }

    public enum DialType {
        GAIN("Gain", "Gain", DialControlMode.NEG_60_TO_12),
        AUDIBILITY("Audibility", "Audibility", DialControlMode.ZERO_TO_10),
        COMP("Comp", "Comp", DialControlMode.ZERO_TO_10),
        GATE("Gate", "Gate", DialControlMode.ZERO_TO_10),
        LIMIT("Limit", "Limit", DialControlMode.NEG_40_TO_12),
        EQGAIN1("EQGain1", "EQ Gain 1", DialControlMode.NEG_12_TO_12),
        EQGAIN2("EQGain2", "EQ Gain 2", DialControlMode.NEG_12_TO_12),
        EQGAIN3("EQGain3", "EQ Gain 3", DialControlMode.NEG_12_TO_12),
        REVERB("Reverb", "Reverb", DialControlMode.ZERO_TO_10),
        DELAY("Delay", "Delay", DialControlMode.ZERO_TO_10),
        FX1("Fx1", "FX 1", DialControlMode.ZERO_TO_10),
        FX2("Fx2", "FX 2", DialControlMode.ZERO_TO_10),
        RETURNREVERB("ReturnReverb", "Return Reverb", DialControlMode.ZERO_TO_10),
        RETURNDELAY("ReturnDelay", "Return Delay", DialControlMode.ZERO_TO_10),
        RETURNFX1("ReturnFx1", "Return FX 1", DialControlMode.ZERO_TO_10),
        RETURNFX2("ReturnFx2", "Return FX 2", DialControlMode.ZERO_TO_10);

        private final String param;

        private final String dn;

        @Inject
        DialControlMode dcm;

        DialType(String param, String dn, DialControlMode dcm) {
            this.param = param;
            this.dn = dn;
            this.dcm = dcm;
        }

        public String toString() {
            return dn;
        }

        public DialControlMode getDialControlMode() {
            return dcm;
        }

        public String getParameterName() {
            return param;
        }
    }

    public boolean login() {
        return disconnectIfDisconnectError(() -> {
            if (!save.get().isVoicemeeterEnabled())
                return false;
            if (hasFinishedConnection) {
                checkParamsDirty();
                return true;
            }
            try {
                if (!hasLoggedIn) {
                    api.init(true);
                    api.login();
                    hasLoggedIn = true;
                }
                checkParamsDirty();
                version = api.getVoicemeeterType();
                hasFinishedConnection = true;
                eventBus.fire(new VoiceMeeterConnectedEvent());
                return true;
            } catch (Exception e) {
                log.debug("Voicemeeter login failed: {}", e.getMessage());
                return false;
            }
        }, false);
    }

    private void disconnectIfDisconnectError(VoiceMeeterExceptionThrowingRunnable r) {
        disconnectIfDisconnectError(() -> {
            r.run();
            return null;
        }, null);
    }

    @Contract("_, !null -> !null")
    private <T> @Nullable T disconnectIfDisconnectError(VoiceMeeterExceptionThrowingSupplier<T> r, @Nullable T defaultValue) {
        try {
            return r.get();
        } catch (VoicemeeterException vme) {
            if (vme.isDisconnected() && hasFinishedConnection) {
                hasFinishedConnection = false;
                eventBus.fire(new StateChangedEvent(Source.voicemeeter));
            }
            return defaultValue;
        }
    }

    public int getNum(ControlType ct) {
        if (ct == ControlType.STRIP)
            return getNumStrips();
        if (ct == ControlType.BUS)
            return getNumBuses();
        throw new IllegalArgumentException("invalid control type");
    }

    public int getNumStrips() {
        if (version < 1 || version > 3)
            return 0;
        return versions[version - 1].getStripDials().length;
    }

    public int getNumBuses() {
        if (version < 1 || version > 3)
            return 0;
        return versions[version - 1].getBusDials().length;
    }

    public boolean getButtonState(ControlType ct, int idx, @Nonnull ButtonType type) {
        var paramName = makeParameterString(ct, idx, type.getParameterName());
        return disconnectIfDisconnectError(() -> api.getParameterFloat(paramName) > 0, false);
    }

    @Nullable
    public VoicemeeterVersion getVersion() {
        if (version < 1 || version > 3)
            return null;
        return versions[version - 1];
    }

    public List<ButtonType> getButtonTypes(ControlType ct, int index) {
        var version = getVersion();
        if (version == null || ct == null) {
            throw new IllegalArgumentException("Invalid input control type (" + ct + ") or version");
        }

        return switch (ct) {
            case STRIP -> Arrays.asList(getVersion().getStripButtons()[index >= getNumStrips() ? 0 : index]);
            case BUS -> Arrays.asList(getVersion().getBusButtons()[index >= getNumBuses() ? 0 : index]);
        };
    }

    public List<DialType> getDialTypes(ControlType ct, int index) {
        var version = getVersion();
        if (version == null) {
            throw new IllegalArgumentException("invalid version or control type (" + ct + ")");
        }

        return switch (ct) {
            case STRIP -> Arrays.asList(getVersion().getStripDials()[index >= getNumStrips() ? 0 : index]);
            case BUS -> Arrays.asList(getVersion().getBusDials()[index >= getNumBuses() ? 0 : index]);
        };
    }

    public void controlButton(ControlType ct, int index, ButtonType bt, @Nullable String stringValue) {
        disconnectIfDisconnectError(() -> controlButton(makeParameterString(ct, index, bt.getParameterName()), ButtonControlMode.TOGGLE, stringValue));
    }

    public void setMute(ControlType ct, int index, boolean mute) {
        controlButton(makeParameterString(ct, index, ButtonType.MUTE.getParameterName()), mute ? ButtonControlMode.ENABLE : ButtonControlMode.DISABLE, null);
    }

    public void controlButton(String fullParam, ButtonControlMode bt, @Nullable String stringValue) {
        if (bt == null) {
            log.warn("VoiceMeeter button action with empty button control mode");
            return;
        }
        disconnectIfDisconnectError(() -> {
            // Ignored switch result to force exhaustive switch
            var ignored = switch (bt) {
                case TOGGLE -> {
                    checkParamsDirty();
                    var status = api.getParameterFloat(fullParam) > 0F;
                    api.setParameterFloat(fullParam, status ? 0.0F : 1.0F);
                    checkParamsDirty();
                    yield 0;
                }
                case ENABLE -> {
                    api.setParameterFloat(fullParam, 1.0F);
                    yield 0;
                }
                case DISABLE -> {
                    api.setParameterFloat(fullParam, 0.0F);
                    yield 0;
                }
                case STRING -> {
                    api.setParameterStringA(fullParam, StringUtils.defaultString(stringValue));
                    yield 0;
                }
            };
        });
    }

    @Scheduled(every = "1s")
    void checkParamsDirtyScheduled() {
        if (!windows) {
            return;
        }
        disconnectIfDisconnectError(() -> {
            if (login()) {
                checkParamsDirty();
            }
        });
    }

    /**
     * Something shows what VoiceMeeter reports: changes are looked for every {@link #SHOWN_CHECK_MILLIS} from now, until
     * nothing asked for {@link #SHOWN_MILLIS}. VoiceMeeter tells of no change by itself. Never blocks.
     */
    void asked() {
        askedAt = clock.getAsLong();
        if (hasFinishedConnection && checkingOften.compareAndSet(false, true)) {
            schedule(this::checkOften, SHOWN_CHECK_MILLIS);
        }
    }

    private void checkOften() {
        if (!hasFinishedConnection || clock.getAsLong() - askedAt > SHOWN_MILLIS) {
            checkingOften.set(false); // the next question starts it again
            return;
        }
        try {
            checkParamsDirty();
        } catch (RuntimeException e) {
            log.debug("Looking for VoiceMeeter changes failed", e);
        }
        schedule(this::checkOften, SHOWN_CHECK_MILLIS);
    }

    private void schedule(Runnable task, long millis) {
        try {
            often.schedule(task, millis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            log.debug("Not looking for VoiceMeeter changes any more, closing down");
        }
    }

    @PreDestroy
    void stop() {
        often.shutdownNow();
    }

    private void checkParamsDirty() {
        disconnectIfDisconnectError(() -> {
            if (api.areParametersDirty()) {
                eventBus.fire(new VoiceMeeterDirtyEvent());
            }
        });
    }

    public void controlLevel(ControlType ct, int index, DialType dt, int level) {
        controlLevel(makeParameterString(ct, index, dt.getParameterName()), dt.getDialControlMode(), level);
    }

    public void controlLevel(String fullParam, DialControlMode ct, int level) {
        disconnectIfDisconnectError(() -> api.setParameterFloat(fullParam, convertLevel(ct, level)));
    }

    public boolean isConnected() {
        return hasFinishedConnection;
    }

    /** A parameter's current value (e.g. {@code Strip[0].Gain}), or null while VoiceMeeter is not connected. */
    @Nullable
    public Float readFloat(String fullParam) {
        asked();
        return hasFinishedConnection ? disconnectIfDisconnectError(() -> api.getParameterFloat(fullParam), null) : null;
    }

    /** A text parameter's current value (e.g. {@code Strip[0].Label}), or null while VoiceMeeter is not connected. */
    @Nullable
    public String readString(String fullParam) {
        asked();
        return hasFinishedConnection ? disconnectIfDisconnectError(() -> api.getParameterStringW(fullParam), null) : null;
    }

    /**
     * What the user called a strip or bus in VoiceMeeter; blank without a name, null while it is not connected. Kept for
     * {@link #LABEL_MS}, as displays ask for it many times a second.
     */
    @Nullable
    public String labelOf(ControlType ct, int index) {
        var parameter = makeParameterString(ct, index, "Label");
        var known = labels.get(parameter);
        if (known == null || System.currentTimeMillis() - known.readAt() > LABEL_MS) {
            known = new Label(readString(parameter), System.currentTimeMillis());
            labels.put(parameter, known);
        }
        return known.text();
    }

    private record Label(@Nullable String text, long readAt) {
    }

    public String makeParameterString(ControlType ct, int index, String parameter) {
        return ct.getName() + "[" + index + "]." + parameter;
    }

    private float convertLevel(@Nonnull DialControlMode ct, int level) {
        Objects.requireNonNull(ct);
        return switch (ct) {
            case NEG_12_TO_12 -> map(level, 0.0F, 100.0F, -12.0F, 12.0F);
            case ZERO_TO_10 -> map(level, 0.0F, 100.0F, 0.0F, 10.0F);
            case NEG_40_TO_12 -> map(level, 0.0F, 100.0F, -40.0F, 12.0F);
            case NEG_60_TO_12 -> map(level, 0.0F, 100.0F, -60.0F, 12.0F);
            case NEG_INF_TO_12 -> (level == 0) ? Float.NEGATIVE_INFINITY : map(level, 0.0F, 100.0F, -60.0F, 12.0F);
            case NEG_INF_TO_ZERO -> (level == 0) ? Float.NEGATIVE_INFINITY : map(level, 0.0F, 100.0F, -60.0F, 0.0F);
        };
    }

    private interface VoiceMeeterExceptionThrowingSupplier<T> {
        T get() throws VoicemeeterException;
    }

    private interface VoiceMeeterExceptionThrowingRunnable {
        void run() throws VoicemeeterException;
    }
}
