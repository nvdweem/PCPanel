#include "pch.h"
#include "AudioDevice.h"
#include "policyconfig.h"

AudioDevice::AudioDevice(wstring id, CComPtr<IMMDevice> cpDevice, EDataFlow dataFlow, jobject obj) :
    id(id),
    cpDevice(cpDevice),
    dataFlow(dataFlow),
    jni(JniCaller::CreateShared(obj)),
    cpVolume(GetVolumeControl(*cpDevice)),
    cpDeviceVolumeListener(new DeviceVolumeListener(cpVolume, jni)),
    cpSessionListener() {
}

shared_ptr<AudioDevice> AudioDevice::Create(wstring id, CComPtr<IMMDevice> cpDevice, EDataFlow dataFlow, jobject obj) {
    auto device = ReleasedOffThread(new AudioDevice(id, cpDevice, dataFlow, obj));
    auto cpSessionManager = device->Activate(*cpDevice);
    if (cpSessionManager) {
        device->AttachSessions(cpSessionManager);
    }
    return device;
}

void AudioDevice::AttachSessions(CComPtr<IAudioSessionManager2> cpSessionManager) {
    cpSessionListener.Set(new SessionListener(weak_from_this(), cpSessionManager));

    auto cpSessionList = GetSessionEnumerator(*cpSessionManager);
    if (cpSessionList) {
        auto sessionCount = GetCount(*cpSessionList);
        for (int index = 0; index < sessionCount; index++) {
            auto session = GetSession(*cpSessionList, index);
            NULLCONTINUE(session)
            SessionAdded(session);
        }
    }
}

void AudioDevice::RebuildSessions() {
    std::lock_guard<std::mutex> rebuilding(rebuildMutex);
    auto cpSessionManager = Activate(*cpDevice);
    NULLRETURN(cpSessionManager)

    vector<shared_ptr<AudioSession>> stale;
    {
        std::lock_guard<std::recursive_timed_mutex> lock(g_audioMutex);
        for (auto& entry : sessions) {
            stale.insert(stale.end(), entry.second.begin(), entry.second.end());
        }
    }

    // The fresh handles are in place before the stale ones go. A volume call in between then finds a stale handle, which
    // makes it wait for a rebuild and try again, rather than no session at all. And Java keeps an app's session for as
    // long as one of its handles is registered, so it stays there rather than disappearing and coming back.
    AttachSessions(cpSessionManager);
    JThread thread; // attached once for all of them
    for (auto& session : stale) {
        if (Forget(*session)) { // else it expired meanwhile, which told Java
            TellJavaRemoved(*session);
        }
    }
}

shared_ptr<AudioSession> AudioDevice::Forget(const AudioSession& session) {
    std::lock_guard<std::recursive_timed_mutex> lock(g_audioMutex);
    shared_ptr<AudioSession> forgotten;
    auto entry = sessions.find(session.GetPid());
    if (entry == sessions.end()) {
        return forgotten;
    }
    auto& list = entry->second;
    for (auto it = list.begin(); it != list.end(); ++it) {
        if (it->get() == &session) {
            forgotten = std::move(*it);
            list.erase(it);
            break;
        }
    }
    if (list.empty()) {
        sessions.erase(entry);
    }
    return forgotten;
}

void AudioDevice::TellJavaRemoved(const AudioSession& session) {
    JThread thread;
    jlong pointer = reinterpret_cast<std::uintptr_t>(&session);
    jni->CallVoid(thread, "removeSession", "(JI)V", pointer, session.GetPid());
}

void AudioDevice::SessionDisconnected(AudioSessionDisconnectReason reason) {
    // An endpoint that went away is handled where it is removed, which also releases this device.
    if (reason == DisconnectReasonDeviceRemoval) {
        return;
    }
    RequestSessionRebuild(id);
}

void AudioDevice::SetVolume(float volume) {
    NULLRETURN(cpVolume)
    cpVolume->SetMasterVolumeLevelScalar(volume, nullptr);
}

void AudioDevice::Mute(bool muted) {
    NULLRETURN(cpVolume)
    cpVolume->SetMute(muted, nullptr);
}

template<typename Call> SessionCall AudioDevice::ForEachSessionOf(int pid, Call call) {
    std::lock_guard<std::recursive_timed_mutex> lock(g_audioMutex);
    auto entry = sessions.find(pid);
    if (entry == sessions.end()) {
        return SessionCall::NotFound;
    }
    auto result = SessionCall::Applied;
    for (auto& sess : entry->second) {
        if (call(*sess) == AUDCLNT_E_DEVICE_INVALIDATED) {
            result = SessionCall::Invalidated;
        }
    }
    return result;
}

SessionCall AudioDevice::SetProcessVolume(int pid, float volume) {
    return ForEachSessionOf(pid, [volume](AudioSession& sess) { return sess.SetVolume(volume); });
}

SessionCall AudioDevice::MuteProcess(int pid, bool muted) {
    return ForEachSessionOf(pid, [muted](AudioSession& sess) { return sess.Mute(muted); });
}

void AudioDevice::SetDefault(EDataFlow dataFlow, ERole role) {
    CComPtr<IPolicyConfigVista> cpPolicyConfig;
    ERole reserved = (ERole)role;

    HRESULT hr = CoCreateInstance(__uuidof(CPolicyConfigVistaClient), NULL, CLSCTX_ALL, __uuidof(IPolicyConfigVista), (LPVOID*)&cpPolicyConfig);
    if (SUCCEEDED(hr)) {
        NULLRETURN(cpPolicyConfig);
        cpPolicyConfig->SetDefaultEndpoint(id.c_str(), reserved);
    }
}

void AudioDevice::SessionRemoved(AudioSession& session) {
    shared_ptr<AudioSession> removed;
    {
        std::lock_guard<std::recursive_timed_mutex> lock(g_audioMutex);
        removed = Forget(session);
        if (!removed) {
            // Either still on its way in, where SessionAdded finds this and drops it, or replaced by a rebuild, which
            // told Java already.
            session.expired = true;
            return;
        }
    }

    // Told outside the mutex, because the callback runs application code and this mutex is the one
    // every volume call has to take.
    TellJavaRemoved(session);
}

void AudioDevice::SessionAdded(CComPtr<IAudioSessionControl> session) {
    // Init reads COM properties, registers the session sink and calls up into Java, which runs
    // application code -- so it happens before the mutex is taken. That mutex is the one every volume
    // call needs, and this is a notification callback that may not block.
    auto added = AudioSession::Create(session);
    if (added->GetPid() == AudioSession::UNKNOWN_PID) {
        return; // every call names a session by its process, so nothing could reach this one
    }
    added->Init(*jni, weak_from_this());
    {
        std::lock_guard<std::recursive_timed_mutex> lock(g_audioMutex);
        if (!added->expired) {
            sessions[added->GetPid()].push_back(added);
            return;
        }
    }
    TellJavaRemoved(*added);
}

CComPtr<IAudioSessionManager2> AudioDevice::Activate(IMMDevice& device) {
    CComPtr<IAudioSessionManager2> cpSessionManager;
    device.Activate(__uuidof(IAudioSessionManager2), CLSCTX_ALL, NULL, (void**)&cpSessionManager);
    return cpSessionManager;
}

CComPtr<IAudioSessionEnumerator> AudioDevice::GetSessionEnumerator(IAudioSessionManager2& sessionManager) {
    CComPtr<IAudioSessionEnumerator> cpSessionList;
    sessionManager.GetSessionEnumerator(&cpSessionList);
    return cpSessionList;
}

int AudioDevice::GetCount(IAudioSessionEnumerator& collection) {
    int sessionCount = 0;
    if (FAILED(collection.GetCount(&sessionCount))) {
        return 0;
    }
    return sessionCount;
}

CComPtr<IAudioSessionControl> AudioDevice::GetSession(IAudioSessionEnumerator& collection, int idx) {
    CComPtr<IAudioSessionControl> cpSessionControl;
    collection.GetSession(idx, &cpSessionControl);
    return cpSessionControl;
}
