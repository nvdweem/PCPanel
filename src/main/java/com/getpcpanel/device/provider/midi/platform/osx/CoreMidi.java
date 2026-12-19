package com.getpcpanel.device.provider.midi.platform.osx;

import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * JNA binding of the CoreMIDI functions {@link OsxMidiTransport} uses, plus the virtual-endpoint functions its test
 * needs. Object references ({@code MIDIClientRef}, {@code MIDIEndpointRef}, …) are 32-bit ints.
 *
 * <p>Packet lists are raw memory, read and written by {@link MidiPacketList}.
 *
 * <p>Must be {@code --initialize-at-run-time} in the native image (it calls {@code Native.load}), listed in
 * proxy-config.json, and {@link MIDIReadProc} registered for the callback.
 */
public interface CoreMidi extends Library {
    String FRAMEWORK = "/System/Library/Frameworks/CoreMIDI.framework/CoreMIDI";
    CoreMidi INSTANCE = Native.load(FRAMEWORK, CoreMidi.class);

    /** CoreFoundation's run loop, which delivers CoreMIDI's setup changes (devices plugged in and out) to a client. */
    interface RunLoop extends Library {
        RunLoop INSTANCE = Native.load("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation", RunLoop.class);

        /** Runs the current thread's run loop; returns only when it is stopped. */
        void CFRunLoopRun();
    }

    /** Called on CoreMIDI's own thread with what a connected source sent. */
    interface MIDIReadProc extends Callback {
        @SuppressWarnings("unused") // Arguments dictated by CoreMIDI
        void invoke(Pointer packetList, Pointer readProcRefCon, Pointer srcConnRefCon);
    }

    int MIDIClientCreate(CFStringRef name, Pointer notifyProc, Pointer notifyRefCon, IntByReference client);

    int MIDIClientDispose(int client);

    int MIDIInputPortCreate(int client, CFStringRef portName, MIDIReadProc readProc, Pointer refCon, IntByReference port);

    int MIDIOutputPortCreate(int client, CFStringRef portName, IntByReference port);

    int MIDIPortDispose(int port);

    int MIDIPortConnectSource(int port, int source, Pointer connRefCon);

    int MIDIPortDisconnectSource(int port, int source);

    long MIDIGetNumberOfSources();

    int MIDIGetSource(long index);

    long MIDIGetNumberOfDestinations();

    int MIDIGetDestination(long index);

    int MIDIEndpointGetEntity(int endpoint, IntByReference entity);

    int MIDIObjectGetStringProperty(int object, CFStringRef property, PointerByReference value);

    int MIDISend(int port, int destination, Pointer packetList);

    int MIDISourceCreate(int client, CFStringRef name, IntByReference source);

    int MIDIDestinationCreate(int client, CFStringRef name, MIDIReadProc readProc, Pointer refCon, IntByReference destination);

    int MIDIReceived(int source, Pointer packetList);

    int MIDIEndpointDispose(int endpoint);

    /** {@code kMIDIPropertyDisplayName}: the name CoreMIDI shows for an endpoint. */
    static CFStringRef displayNameProperty() {
        return new CFStringRef(NativeLibrary.getInstance(FRAMEWORK).getGlobalVariableAddress("kMIDIPropertyDisplayName").getPointer(0));
    }
}
