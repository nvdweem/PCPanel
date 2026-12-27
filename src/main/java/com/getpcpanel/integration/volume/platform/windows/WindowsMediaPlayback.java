package com.getpcpanel.integration.volume.platform.windows;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.media.PolledMediaPlayback;
import com.getpcpanel.platform.WindowsBuild;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Guid.GUID;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import jakarta.enterprise.context.ApplicationScoped;

/**
 * The media sessions Windows shows in its media flyout ({@code GlobalSystemMediaTransportControlsSessionManager}),
 * through raw WinRT vtable calls on the polling thread, which it initializes as a multithreaded apartment. The manager
 * is asked for once and kept while it answers; its sessions are read on every poll.
 */
@WindowsBuild
@ApplicationScoped
class WindowsMediaPlayback extends PolledMediaPlayback {
    private static final String MANAGER_CLASS = "Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager";
    private static final int ASYNC_STARTED = 0;
    private static final int ASYNC_COMPLETED = 1;
    private static final long ASYNC_TIMEOUT_MS = 5_000;
    /** What a player plays is worth no long wait: it is asked again a second later. */
    private static final long SONG_TIMEOUT_MS = 500;
    // Playback status: Closed 0, Opened 1, Changing 2, Stopped 3, Playing 4, Paused 5.
    private static final int STATUS_CLOSED = 0;
    private static final int STATUS_PLAYING = 4;
    private static final int STATUS_PAUSED = 5;

    // Created per instance (at run time): a static GUID would be folded into the native image heap.
    private final GUID iidManagerStatics = new GUID("2050C4EE-11A0-57DE-AED7-C97C70338245");
    private final GUID iidAsyncInfo = new GUID("00000036-0000-0000-C000-000000000046");

    @Nullable private ComPtr manager;

    @Override
    @Nullable
    protected List<Session> read() throws Exception {
        if (manager == null) {
            manager = requestManager();
            if (manager == null) {
                return null;
            }
        }
        var vector = new PointerByReference();
        if (manager.call(7, vector) < 0) { // GetSessions; a manager that fails is asked for anew
            manager.Release();
            manager = null;
            return null;
        }
        var view = new ComPtr(vector.getValue());
        try {
            var size = new IntByReference();
            if (view.call(7, size) < 0) { // IVectorView::get_Size
                return List.of();
            }
            var sessions = new ArrayList<Session>();
            for (var i = 0; i < size.getValue(); i++) {
                var item = new PointerByReference();
                if (view.call(6, i, item) < 0 || item.getValue() == null) { // IVectorView::GetAt
                    continue;
                }
                var session = new ComPtr(item.getValue());
                try {
                    var status = status(session);
                    if (status != null) {
                        sessions.add(new Session(appId(session), status, songsWanted() ? song(session) : null));
                    }
                } finally {
                    session.Release();
                }
            }
            return sessions;
        } finally {
            view.Release();
        }
    }

    @Nullable
    private ComPtr requestManager() throws InterruptedException {
        var lib = WinCombase.INSTANCE;
        if (lib.RoInitialize(WinCombase.RO_INIT_MULTITHREADED) < 0) {
            throw new IllegalStateException("RoInitialize failed");
        }
        var className = new PointerByReference();
        if (lib.WindowsCreateString(new WString(MANAGER_CLASS), MANAGER_CLASS.length(), className) < 0) {
            return null;
        }
        var factory = new PointerByReference();
        try {
            iidManagerStatics.write();
            var hr = lib.RoGetActivationFactory(className.getValue(), iidManagerStatics.getPointer(), factory);
            if (hr < 0) {
                throw new IllegalStateException("No media session manager: " + Integer.toHexString(hr));
            }
        } finally {
            lib.WindowsDeleteString(className.getValue());
        }
        var statics = new ComPtr(factory.getValue());
        var operation = new PointerByReference();
        try {
            if (statics.call(6, operation) < 0) { // RequestAsync
                return null;
            }
        } finally {
            statics.Release();
        }
        var async = new ComPtr(operation.getValue());
        try {
            if (!completed(async, ASYNC_TIMEOUT_MS)) {
                return null;
            }
            var result = new PointerByReference();
            return async.call(8, result) < 0 ? null : new ComPtr(result.getValue()); // IAsyncOperation::GetResults
        } finally {
            async.Release();
        }
    }

    /** Waits for the operation through its {@code IAsyncInfo}; false when it failed or took too long. */
    private boolean completed(ComPtr async, long timeoutMs) throws InterruptedException {
        var infoPtr = new PointerByReference();
        if (async.call(0, iidAsyncInfo, infoPtr) < 0) { // QueryInterface
            return false;
        }
        var info = new ComPtr(infoPtr.getValue());
        try {
            var deadline = System.currentTimeMillis() + timeoutMs;
            var status = new IntByReference();
            while (true) {
                if (info.call(7, status) < 0) { // IAsyncInfo::get_Status
                    return false;
                }
                if (status.getValue() != ASYNC_STARTED) {
                    return status.getValue() == ASYNC_COMPLETED;
                }
                if (System.currentTimeMillis() > deadline) {
                    return false;
                }
                Thread.sleep(20);
            }
        } finally {
            info.Release();
        }
    }

    @Nullable
    private Song song(ComPtr session) throws InterruptedException {
        var operation = new PointerByReference();
        if (session.call(7, operation) < 0 || operation.getValue() == null) { // TryGetMediaPropertiesAsync
            return null;
        }
        var async = new ComPtr(operation.getValue());
        try {
            var result = new PointerByReference();
            if (!completed(async, SONG_TIMEOUT_MS) || async.call(8, result) < 0 || result.getValue() == null) { // IAsyncOperation::GetResults
                return null;
            }
            var properties = new ComPtr(result.getValue());
            try {
                return new Song(StringUtils.trimToNull(text(properties, 6)), StringUtils.trimToNull(text(properties, 9))); // get_Title, get_Artist
            } finally {
                properties.Release();
            }
        } finally {
            async.Release();
        }
    }

    @Nullable
    private static Status status(ComPtr session) {
        var infoPtr = new PointerByReference();
        if (session.call(9, infoPtr) < 0 || infoPtr.getValue() == null) { // GetPlaybackInfo
            return null;
        }
        var info = new ComPtr(infoPtr.getValue());
        try {
            var status = new IntByReference();
            if (info.call(7, status) < 0) { // get_PlaybackStatus
                return null;
            }
            return switch (status.getValue()) {
                case STATUS_CLOSED -> null;
                case STATUS_PLAYING -> Status.playing;
                case STATUS_PAUSED -> Status.paused;
                default -> Status.stopped;
            };
        } finally {
            info.Release();
        }
    }

    /** The session's app: an executable name such as {@code Spotify.exe}, or a store app's id. */
    private static String appId(ComPtr session) {
        return text(session, 6); // get_SourceAppUserModelId
    }

    /** A property that is text, read through its getter at {@code index} of the vtable; "" without one. */
    private static String text(ComPtr object, int index) {
        var hstring = new PointerByReference();
        if (object.call(index, hstring) < 0 || hstring.getValue() == null) {
            return "";
        }
        try {
            Pointer raw = WinCombase.INSTANCE.WindowsGetStringRawBuffer(hstring.getValue(), new IntByReference());
            return raw == null ? "" : raw.getWideString(0);
        } finally {
            WinCombase.INSTANCE.WindowsDeleteString(hstring.getValue());
        }
    }
}
