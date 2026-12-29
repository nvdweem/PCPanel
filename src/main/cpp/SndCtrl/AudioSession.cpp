#include "pch.h"
#include "AudioSession.h"
#include "helpers.h"
#include <winver.h>
#include <wchar.h>


CComPtr<IAudioSessionControl2> GetSession2(IAudioSessionControl& control) {
    CComPtr<IAudioSessionControl2> cpSessionControl2 = NULL;
    control.QueryInterface(__uuidof(IAudioSessionControl2), (void**)&cpSessionControl2);
    return cpSessionControl2;
}

int GetProcessId(IAudioSessionControl2& control2) {
    DWORD procID = 0;
    // A success code other than S_OK (AUDCLNT_S_NO_SINGLE_PROCESS) still comes with a process id.
    return SUCCEEDED(control2.GetProcessId(&procID)) ? (int)procID : AudioSession::UNKNOWN_PID;
}

AudioSession::AudioSession(CComPtr<IAudioSessionControl> session) :
    cpSession(session),
    cpListener(nullptr),
    cpVolumeControl(session),
    pid(UNKNOWN_PID),
    name() {
    auto cpSession2 = GetSession2(*session);
    NULLRETURN(cpSession2)
    pid = GetProcessId(*cpSession2);
    if (pid > 0) {
        name = GetProcessName(pid);
    }
}

void AudioSession::Init(JniCaller& audioDevice, weak_ptr<AudioSessionListenerCB> callback) {
    NULLRETURN(cpSession)

    LPWSTR icon = NULL;
    cpSession->GetIconPath(&icon);
    co_ptr<WCHAR> pIcon(icon);

    BOOL muted = false;
    CComQIPtr<ISimpleAudioVolume> cc(cpSession);
    float level = 0;
    if (cc) {
        cc->GetMasterVolume(&level);
        cc->GetMute(&muted);
    }

    auto pname = GetProductName();
    JThread thread;
    if (*thread) {
        auto nameStr = thread.jstr(name.c_str());
        auto pNameStr = thread.jstr(pname.c_str());
        auto iconStr = thread.jstr(icon);
        jlong pointer = reinterpret_cast<std::uintptr_t>(this);
        auto jObj = audioDevice.CallObject(thread, "addSession", "(JILjava/lang/String;Ljava/lang/String;Ljava/lang/String;FZ)Lcom/getpcpanel/integration/volume/platform/AudioSession;",
            pointer, pid, nameStr, pNameStr, iconStr, level, muted
        );
        thread.jstr(nameStr);
        thread.jstr(pNameStr);
        thread.jstr(iconStr);

        if (jObj) {
            cpListener.Set(new AudioSessionListener(cpSession, weak_from_this(), std::move(callback), jObj));
            thread.DoneWith(jObj);
        }
    }
}

HRESULT AudioSession::SetVolume(float volume) {
    NULLRETURNVAL(cpVolumeControl, E_POINTER)
    return cpVolumeControl->SetMasterVolume(volume, nullptr);
}

HRESULT AudioSession::Mute(bool muted) {
    NULLRETURNVAL(cpVolumeControl, E_POINTER)
    return cpVolumeControl->SetMute(muted, nullptr);
}

basic_string<TCHAR> AudioSession::GetProductName() {
    DWORD dwHandle = 0;
    DWORD dwFileVersionInfoSize = GetFileVersionInfoSize(name.c_str(), &dwHandle);
    if (dwFileVersionInfoSize == 0) {
        return _T(""); // No version info (or name is not a readable file path).
    }
    std::vector<BYTE> data(dwFileVersionInfoSize);
    LPVOID lpInfo = nullptr;
    UINT unInfoLen = 0;
    if (GetFileVersionInfo(name.c_str(), dwHandle, dwFileVersionInfoSize, data.data())) {
        if (VerQueryValue(data.data(), _T("\\StringFileInfo\\040904B0\\ProductName"), &lpInfo, &unInfoLen) && lpInfo && unInfoLen > 0) {
            // The value is raw resource content from an arbitrary executable: it need not hold a
            // terminator, and the length (in characters, terminator included when present) is the
            // resource's own claim. So the read ends with the version block at the latest.
            auto* chars = static_cast<LPCTSTR>(lpInfo);
            auto offset = static_cast<BYTE*>(lpInfo) - data.data();
            if (offset < 0 || static_cast<size_t>(offset) >= data.size()) {
                return _T("");
            }
            size_t available = (data.size() - offset) / sizeof(WCHAR);
            return wstring(chars, wcsnlen(chars, min<size_t>(unInfoLen, available)));
        }
    }
    return _T("");
}
