package com.getpcpanel.device.provider.midi.platform.windows;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;

/**
 * Test-only binding of the teVirtualMIDI driver's DLL (installed with loopMIDI), which creates a virtual MIDI device
 * the way a USB controller appears: its port is an input and an output of WinMM. The loopback tests use it to stand in
 * for a controller without opening any window.
 */
interface TeVirtualMidi extends StdCallLibrary {
    int TE_VM_FLAGS_PARSE_RX = 1;
    int TE_VM_FLAGS_INSTANTIATE_BOTH = 12;

    static TeVirtualMidi load() {
        return Native.load("teVirtualMIDI64", TeVirtualMidi.class);
    }

    Pointer virtualMIDICreatePortEx2(char[] portName, Pointer callback, Pointer instance, int maxSysexLength, int flags);

    void virtualMIDIClosePort(Pointer port);

    boolean virtualMIDISendData(Pointer port, byte[] data, int length);

    /** Blocks until the port receives a message (whole, with {@code TE_VM_FLAGS_PARSE_RX}). */
    boolean virtualMIDIGetData(Pointer port, byte[] data, IntByReference length);

    boolean virtualMIDIShutdown(Pointer port);
}
