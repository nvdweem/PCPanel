package com.getpcpanel.device.provider.midi.platform.windows;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.Structure.FieldOrder;
import com.sun.jna.platform.win32.BaseTSD.DWORD_PTR;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

/**
 * JNA binding of the WinMM MIDI functions {@link WinMidiTransport} uses. Input is opened with {@link #CALLBACK_THREAD},
 * so WinMM posts what arrives to a thread's message queue and no JNA callback is involved.
 *
 * <p>Must be {@code --initialize-at-run-time} in the native image (it calls {@code Native.load}), listed in
 * proxy-config.json, and its structures registered for reflection.
 */
public interface WinMM extends StdCallLibrary {
    WinMM INSTANCE = Native.load("winmm", WinMM.class, W32APIOptions.UNICODE_OPTIONS);

    int MMSYSERR_NOERROR = 0;
    int MMSYSERR_ALLOCATED = 4;
    int CALLBACK_NULL = 0;
    int CALLBACK_THREAD = 0x0002_0000;
    int MHDR_DONE = 1;

    int MM_MIM_OPEN = 0x3C1;
    int MM_MIM_CLOSE = 0x3C2;
    int MM_MIM_DATA = 0x3C3;
    int MM_MIM_LONGDATA = 0x3C4;
    int MM_MIM_LONGERROR = 0x3C6;

    int midiInGetNumDevs();

    int midiInGetDevCapsW(DWORD_PTR deviceId, MIDIINCAPS caps, int size);

    int midiInOpen(PointerByReference handle, int deviceId, DWORD_PTR callback, DWORD_PTR instance, int flags);

    int midiInStart(Pointer handle);

    int midiInStop(Pointer handle);

    int midiInReset(Pointer handle);

    int midiInClose(Pointer handle);

    int midiInPrepareHeader(Pointer handle, MIDIHDR header, int size);

    int midiInUnprepareHeader(Pointer handle, MIDIHDR header, int size);

    int midiInAddBuffer(Pointer handle, MIDIHDR header, int size);

    int midiOutGetNumDevs();

    int midiOutGetDevCapsW(DWORD_PTR deviceId, MIDIOUTCAPS caps, int size);

    int midiOutOpen(PointerByReference handle, int deviceId, DWORD_PTR callback, DWORD_PTR instance, int flags);

    int midiOutShortMsg(Pointer handle, int message);

    int midiOutLongMsg(Pointer handle, MIDIHDR header, int size);

    int midiOutPrepareHeader(Pointer handle, MIDIHDR header, int size);

    int midiOutUnprepareHeader(Pointer handle, MIDIHDR header, int size);

    int midiOutReset(Pointer handle);

    int midiOutClose(Pointer handle);

    @FieldOrder({ "wMid", "wPid", "vDriverVersion", "szPname", "dwSupport" })
    class MIDIINCAPS extends Structure {
        public short wMid;
        public short wPid;
        public int vDriverVersion;
        public char[] szPname = new char[32];
        public int dwSupport;

        public String name() {
            return Native.toString(szPname);
        }
    }

    @FieldOrder({ "wMid", "wPid", "vDriverVersion", "szPname", "wTechnology", "wVoices", "wNotes", "wChannelMask", "dwSupport" })
    class MIDIOUTCAPS extends Structure {
        public short wMid;
        public short wPid;
        public int vDriverVersion;
        public char[] szPname = new char[32];
        public short wTechnology;
        public short wVoices;
        public short wNotes;
        public short wChannelMask;
        public int dwSupport;

        public String name() {
            return Native.toString(szPname);
        }
    }

    @FieldOrder({ "lpData", "dwBufferLength", "dwBytesRecorded", "dwUser", "dwFlags", "lpNext", "reserved", "dwOffset", "dwReserved" })
    class MIDIHDR extends Structure {
        public Pointer lpData;
        public int dwBufferLength;
        public int dwBytesRecorded;
        public Pointer dwUser;
        public int dwFlags;
        public Pointer lpNext;
        public Pointer reserved;
        public int dwOffset;
        public Pointer[] dwReserved = new Pointer[8];
    }
}
