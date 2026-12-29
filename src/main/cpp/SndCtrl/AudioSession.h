#pragma once
#include "JniCaller.h"
#include "Listeners.h"

class AudioSession : public std::enable_shared_from_this<AudioSession>
{
private:
    CComPtr<IAudioSessionControl> cpSession;
    CComQIPtr<ISimpleAudioVolume> cpVolumeControl;

    int pid;
    wstring name;

    StoppingHandle<AudioSessionListener> cpListener;

    AudioSession(CComPtr<IAudioSessionControl> ctrl);
public:
    // The pid of a session Windows does not tell the process of. Not 0, which is the system sounds.
    static constexpr int UNKNOWN_PID = -1;

    // Guarded by g_audioMutex: the session expired before it reached its device's map, so it must not be put there.
    bool expired = false;

    static shared_ptr<AudioSession> Create(CComPtr<IAudioSessionControl> ctrl) {
        return ReleasedOffThread(new AudioSession(ctrl));
    }
    AudioSession(const AudioSession&) = delete;

    void Init(JniCaller& audioDevice, weak_ptr<AudioSessionListenerCB> callback);
    // The HRESULT Windows answered: AUDCLNT_E_DEVICE_INVALIDATED means this handle no longer reaches the session.
    HRESULT SetVolume(float volume);
    HRESULT Mute(bool muted);

    int GetPid() const {
        return pid;
    }
    const wstring& GetName() const {
        return name;
    }

private:
    basic_string<TCHAR> GetProductName();
};
