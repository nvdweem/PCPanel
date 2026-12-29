// Runs the DLL's own sources against audio endpoints and a JVM that exist only in this file, so what Windows decides in
// production (when a notification arrives, and on which side of a teardown) is decided by the test. Built with
// AddressSanitizer under MSVC, which turns a notification reaching released memory into a failure.
//
// The fakes promise as little as Windows documents: unregistering a sink does not wait for a notification that is
// already running, which here is one the test still delivers through a sink it kept a reference to.

#include "pch.h"
#include "sndctrl.h"
#include <chrono>
#include <cstdarg>
#include <cstring>
#include <map>
#include <set>

// ---------------------------------------------------------------------------------------------------------------------
// Test plumbing
// ---------------------------------------------------------------------------------------------------------------------

static int failures = 0;

static void Check(bool ok, const char* what) {
    cout << (ok ? "    ok    " : "    FAIL  ") << what << endl;
    if (!ok) {
        failures++;
    }
}

template<typename Condition> static bool WaitFor(Condition condition, std::chrono::milliseconds timeout = std::chrono::seconds(5)) {
    auto end = std::chrono::steady_clock::now() + timeout;
    while (!condition()) {
        if (std::chrono::steady_clock::now() > end) {
            return false;
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    return true;
}

// ---------------------------------------------------------------------------------------------------------------------
// The JVM: strings are real, every other object is a bare local reference, and references are counted.
// ---------------------------------------------------------------------------------------------------------------------

namespace java {
struct Ref { wstring text; };
struct Method { string name; };

std::mutex mutex;
std::set<Ref*> locals;
std::multiset<pair<jlong, jint>> sessions; // added and not removed
vector<wstring> deviceNames;
std::atomic<int> unknownRemovals{ 0 };
std::function<void(jint pid)> onAddSession; // runs inside addSession, as application code does

jobject NewLocal(const wstring& text = L"") {
    auto* ref = new Ref{ text };
    std::lock_guard<std::mutex> lock(mutex);
    locals.insert(ref);
    return reinterpret_cast<jobject>(ref);
}

size_t LocalCount() {
    std::lock_guard<std::mutex> lock(mutex);
    return locals.size();
}

size_t SessionCount() {
    std::lock_guard<std::mutex> lock(mutex);
    return sessions.size();
}

jobject Call(const string& name, va_list args) {
    if (name == "deviceAdded") {
        auto deviceName = reinterpret_cast<Ref*>(va_arg(args, jobject))->text;
        auto id = reinterpret_cast<Ref*>(va_arg(args, jobject))->text;
        if (id.rfind(L"fake", 0) != 0) {
            return nullptr; // an endpoint of this computer: left alone
        }
        std::lock_guard<std::mutex> lock(mutex);
        deviceNames.push_back(deviceName);
    } else if (name == "addSession") {
        auto pointer = va_arg(args, jlong);
        auto pid = va_arg(args, jint);
        {
            std::lock_guard<std::mutex> lock(mutex);
            sessions.insert({ pointer, pid });
        }
        if (onAddSession) {
            onAddSession(pid);
        }
    } else if (name == "removeSession") {
        auto pointer = va_arg(args, jlong);
        auto pid = va_arg(args, jint);
        std::lock_guard<std::mutex> lock(mutex);
        auto found = sessions.find({ pointer, pid });
        if (found == sessions.end()) {
            unknownRemovals++;
        } else {
            sessions.erase(found);
        }
    }
    return NewLocal();
}

void JNICALL DeleteLocalRef(JNIEnv*, jobject obj) {
    auto* ref = reinterpret_cast<Ref*>(obj);
    std::lock_guard<std::mutex> lock(mutex);
    if (locals.erase(ref)) {
        delete ref;
    }
}
void JNICALL CallVoidMethodV(JNIEnv* env, jobject, jmethodID method, va_list args) {
    DeleteLocalRef(env, Call(reinterpret_cast<Method*>(method)->name, args));
}
jobject JNICALL CallObjectMethodV(JNIEnv*, jobject, jmethodID method, va_list args) {
    return Call(reinterpret_cast<Method*>(method)->name, args);
}
jmethodID JNICALL GetMethodID(JNIEnv*, jclass, const char* name, const char*) {
    static std::map<string, unique_ptr<Method>> methods;
    std::lock_guard<std::mutex> lock(mutex);
    auto& method = methods[name];
    if (!method) {
        method = make_unique<Method>(Method{ name });
    }
    return reinterpret_cast<jmethodID>(method.get());
}
jclass JNICALL GetObjectClass(JNIEnv*, jobject) { return reinterpret_cast<jclass>(NewLocal()); }
jobject JNICALL NewGlobalRef(JNIEnv*, jobject) { return reinterpret_cast<jobject>(new Ref()); }
void JNICALL DeleteGlobalRef(JNIEnv*, jobject obj) { delete reinterpret_cast<Ref*>(obj); }
jboolean JNICALL ExceptionCheck(JNIEnv*) { return JNI_FALSE; }
jstring JNICALL NewString(JNIEnv*, const jchar* chars, jsize length) {
    return reinterpret_cast<jstring>(NewLocal(wstring(chars, chars + length)));
}
// What a JVM makes of bytes that are not modified UTF-8 is its own business; here they stay one character each.
jstring JNICALL NewStringUTF(JNIEnv*, const char* bytes) {
    wstring text;
    for (; *bytes; bytes++) {
        text.push_back(static_cast<unsigned char>(*bytes));
    }
    return reinterpret_cast<jstring>(NewLocal(text));
}

JNIEnv env;
jint JNICALL GetEnv(JavaVM*, void** result, jint) {
    *result = &env;
    return JNI_OK;
}

void Start() {
    static JNINativeInterface_ functions{};
    functions.DeleteLocalRef = DeleteLocalRef;
    functions.CallVoidMethodV = CallVoidMethodV;
    functions.CallObjectMethodV = CallObjectMethodV;
    functions.GetMethodID = GetMethodID;
    functions.GetObjectClass = GetObjectClass;
    functions.NewGlobalRef = NewGlobalRef;
    functions.DeleteGlobalRef = DeleteGlobalRef;
    functions.ExceptionCheck = ExceptionCheck;
    functions.NewString = NewString;
    functions.NewStringUTF = NewStringUTF;
    env.functions = &functions;

    static JNIInvokeInterface_ invoke{};
    invoke.GetEnv = GetEnv;
    static JavaVM vm;
    vm.functions = &invoke;
    pJvm = &vm;
}
}

// ---------------------------------------------------------------------------------------------------------------------
// The audio endpoint
// ---------------------------------------------------------------------------------------------------------------------

template<class... Interfaces> class Fake : public Interfaces... {
public:
    std::atomic<ULONG> refs{ 0 };
    virtual ~Fake() {}
    ULONG STDMETHODCALLTYPE AddRef() override { return ++refs; }
    ULONG STDMETHODCALLTYPE Release() override {
        auto left = --refs;
        if (left == 0) {
            delete this;
        }
        return left;
    }
protected:
    template<class I> bool Answer(REFIID riid, void** ppv) {
        if (riid != __uuidof(I)) {
            return false;
        }
        AddRef();
        *ppv = static_cast<I*>(this);
        return true;
    }
};

class FakeSession : public Fake<IAudioSessionControl2, ISimpleAudioVolume> {
public:
    const DWORD pid;
    const HRESULT pidResult;
    bool expiresWhileRegistering = false;
    // Kept for the whole test, so the test can deliver a notification that was under way when the sink was unregistered.
    CComPtr<IAudioSessionEvents> sink;
    std::atomic<bool> unregistered{ false };
    std::atomic<DWORD> unregisteredOn{ 0 };
    std::atomic<int> volumeCalls{ 0 };
    std::atomic<bool> invalidated{ false }; // as Windows leaves a handle when the endpoint's format changes

    explicit FakeSession(DWORD pid, HRESULT pidResult = S_OK) : pid(pid), pidResult(pidResult) {}

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppv) override {
        return Answer<IAudioSessionControl2>(riid, ppv) || Answer<ISimpleAudioVolume>(riid, ppv) ? S_OK : E_NOINTERFACE;
    }
    HRESULT STDMETHODCALLTYPE RegisterAudioSessionNotification(IAudioSessionEvents* events) override {
        sink = events;
        if (expiresWhileRegistering) {
            events->OnStateChanged(AudioSessionStateExpired);
        }
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE UnregisterAudioSessionNotification(IAudioSessionEvents*) override {
        unregisteredOn = GetCurrentThreadId();
        unregistered = true;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetProcessId(DWORD* result) override {
        if (SUCCEEDED(pidResult)) {
            *result = pid;
        }
        return pidResult;
    }
    HRESULT STDMETHODCALLTYPE SetMasterVolume(float, LPCGUID) override {
        if (invalidated) {
            return AUDCLNT_E_DEVICE_INVALIDATED;
        }
        volumeCalls++;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetMasterVolume(float* level) override { *level = 1; return S_OK; }
    HRESULT STDMETHODCALLTYPE SetMute(BOOL, LPCGUID) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE GetMute(BOOL* muted) override { *muted = FALSE; return S_OK; }
    HRESULT STDMETHODCALLTYPE GetIconPath(LPWSTR* path) override { *path = nullptr; return S_OK; }

    HRESULT STDMETHODCALLTYPE GetState(AudioSessionState*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetDisplayName(LPWSTR*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetDisplayName(LPCWSTR, LPCGUID) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetIconPath(LPCWSTR, LPCGUID) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetGroupingParam(GUID*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetGroupingParam(LPCGUID, LPCGUID) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetSessionIdentifier(LPWSTR*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetSessionInstanceIdentifier(LPWSTR*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE IsSystemSoundsSession() override { return S_FALSE; }
    HRESULT STDMETHODCALLTYPE SetDuckingPreference(BOOL) override { return E_NOTIMPL; }
};

class FakeSessions : public Fake<IAudioSessionEnumerator> {
    vector<CComPtr<FakeSession>> sessions;
public:
    explicit FakeSessions(vector<CComPtr<FakeSession>> sessions) : sessions(std::move(sessions)) {}
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID, void**) override { return E_NOINTERFACE; }
    HRESULT STDMETHODCALLTYPE GetCount(int* count) override { *count = static_cast<int>(sessions.size()); return S_OK; }
    HRESULT STDMETHODCALLTYPE GetSession(int index, IAudioSessionControl** session) override {
        *session = sessions[index].p;
        (*session)->AddRef();
        return S_OK;
    }
};

class FakeEndpoint : public Fake<IMMDevice, IMMEndpoint, IPropertyStore, IAudioSessionManager2, IAudioEndpointVolume> {
public:
    const wstring id;
    const wstring name;
    std::mutex mutex;
    vector<CComPtr<FakeSession>> sessions; // what the next enumeration finds
    CComPtr<IAudioSessionNotification> sessionSink;
    CComPtr<IAudioEndpointVolumeCallback> volumeSink;
    std::atomic<int> sessionSinks{ 0 };
    std::atomic<int> enumerations{ 0 };
    std::atomic<DWORD> releasedOn{ 0 };

    FakeEndpoint(wstring id, wstring name) : id(std::move(id)), name(std::move(name)) {}

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppv) override {
        return Answer<IMMEndpoint>(riid, ppv) ? S_OK : E_NOINTERFACE;
    }
    static LPWSTR Copy(const wstring& text) {
        auto bytes = (text.size() + 1) * sizeof(WCHAR);
        auto* copy = static_cast<LPWSTR>(CoTaskMemAlloc(bytes));
        memcpy(copy, text.c_str(), bytes);
        return copy;
    }
    // IMMDevice, IMMEndpoint, IPropertyStore
    HRESULT STDMETHODCALLTYPE Activate(REFIID riid, DWORD, PROPVARIANT*, void** ppv) override {
        return Answer<IAudioSessionManager2>(riid, ppv) || Answer<IAudioEndpointVolume>(riid, ppv) ? S_OK : E_NOINTERFACE;
    }
    HRESULT STDMETHODCALLTYPE OpenPropertyStore(DWORD, IPropertyStore** store) override { AddRef(); *store = this; return S_OK; }
    HRESULT STDMETHODCALLTYPE GetId(LPWSTR* result) override { *result = Copy(id); return S_OK; }
    HRESULT STDMETHODCALLTYPE GetState(DWORD* state) override { *state = DEVICE_STATE_ACTIVE; return S_OK; }
    HRESULT STDMETHODCALLTYPE GetDataFlow(EDataFlow* flow) override { *flow = eRender; return S_OK; }
    HRESULT STDMETHODCALLTYPE GetValue(REFPROPERTYKEY, PROPVARIANT* value) override {
        value->vt = VT_LPWSTR;
        value->pwszVal = Copy(name);
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetCount(DWORD*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetAt(DWORD, PROPERTYKEY*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetValue(REFPROPERTYKEY, REFPROPVARIANT) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE Commit() override { return E_NOTIMPL; }
    // IAudioSessionManager2
    HRESULT STDMETHODCALLTYPE GetSessionEnumerator(IAudioSessionEnumerator** result) override {
        enumerations++;
        std::lock_guard<std::mutex> lock(mutex);
        *result = new FakeSessions(sessions);
        (*result)->AddRef();
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE RegisterSessionNotification(IAudioSessionNotification* sink) override {
        sessionSink = sink;
        sessionSinks++;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE UnregisterSessionNotification(IAudioSessionNotification*) override {
        releasedOn = GetCurrentThreadId();
        sessionSinks--;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetAudioSessionControl(LPCGUID, DWORD, IAudioSessionControl**) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetSimpleAudioVolume(LPCGUID, DWORD, ISimpleAudioVolume**) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE RegisterDuckNotification(LPCWSTR, IAudioVolumeDuckNotification*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE UnregisterDuckNotification(IAudioVolumeDuckNotification*) override { return E_NOTIMPL; }
    // IAudioEndpointVolume
    HRESULT STDMETHODCALLTYPE RegisterControlChangeNotify(IAudioEndpointVolumeCallback* sink) override { volumeSink = sink; return S_OK; }
    HRESULT STDMETHODCALLTYPE UnregisterControlChangeNotify(IAudioEndpointVolumeCallback*) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE GetMasterVolumeLevelScalar(float* level) override { *level = 1; return S_OK; }
    HRESULT STDMETHODCALLTYPE SetMasterVolumeLevelScalar(float, LPCGUID) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE GetMute(BOOL* muted) override { *muted = FALSE; return S_OK; }
    HRESULT STDMETHODCALLTYPE SetMute(BOOL, LPCGUID) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE GetChannelCount(UINT*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetMasterVolumeLevel(float, LPCGUID) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetMasterVolumeLevel(float*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetChannelVolumeLevel(UINT, float, LPCGUID) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetChannelVolumeLevelScalar(UINT, float, LPCGUID) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetChannelVolumeLevel(UINT, float*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetChannelVolumeLevelScalar(UINT, float*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetVolumeStepInfo(UINT*, UINT*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE VolumeStepUp(LPCGUID) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE VolumeStepDown(LPCGUID) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE QueryHardwareSupport(DWORD*) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetVolumeRange(float*, float*, float*) override { return E_NOTIMPL; }
};

// ---------------------------------------------------------------------------------------------------------------------
// The tests
// ---------------------------------------------------------------------------------------------------------------------

static SndCtrl* ctrl;

static CComPtr<FakeEndpoint> Plug(const wchar_t* id, vector<CComPtr<FakeSession>> sessions, const wchar_t* name = L"Headset") {
    CComPtr<FakeEndpoint> endpoint(new FakeEndpoint(id, name));
    endpoint->sessions = std::move(sessions);
    ctrl->DeviceAdded(CComPtr<IMMDevice>(endpoint.p));
    return endpoint;
}

static bool Released(FakeEndpoint& endpoint) {
    return endpoint.sessionSinks == 0;
}

// The device's members go after its session sink is unregistered, so give the releasing thread a moment to finish.
static void AwaitRelease(FakeEndpoint& endpoint) {
    Check(WaitFor([&]() { return Released(endpoint); }), "the device was released");
    std::this_thread::sleep_for(std::chrono::milliseconds(200));
}

static void EndpointGoesWhileASessionIsAdded() {
    auto endpoint = Plug(L"fake-1", {});
    java::onAddSession = [&](jint) {
        ctrl->DeviceRemoved(L"fake-1");
        WaitFor([&]() { return Released(*endpoint); }, std::chrono::milliseconds(300));
        std::this_thread::sleep_for(std::chrono::milliseconds(200));
    };
    CComPtr<FakeSession> session(new FakeSession(101));
    endpoint->sessionSink->OnSessionCreated(static_cast<IAudioSessionControl2*>(session.p));
    java::onAddSession = nullptr;
    AwaitRelease(*endpoint);
    Check(endpoint->releasedOn != GetCurrentThreadId(), "not on the notification's own thread, where it would wait for itself");
    Check(WaitFor([&]() { return session->unregistered.load(); }), "the session was released with it");
}

static void NotificationsAfterTheEndpointWent() {
    CComPtr<FakeSession> session(new FakeSession(102));
    auto endpoint = Plug(L"fake-2", { session });
    ctrl->DeviceRemoved(L"fake-2");
    AwaitRelease(*endpoint);
    session->sink->OnSessionDisconnected(DisconnectReasonFormatChanged);
    session->sink->OnSimpleVolumeChanged(0.5f, FALSE, nullptr);
    session->sink->OnStateChanged(AudioSessionStateExpired);
    CComPtr<FakeSession> late(new FakeSession(103));
    endpoint->sessionSink->OnSessionCreated(static_cast<IAudioSessionControl2*>(late.p));
    Check(!late->sink, "a session of an endpoint that went is not added");
}

static void StaleSessionExpiresAfterARebuild() {
    CComPtr<FakeSession> stale(new FakeSession(104));
    CComPtr<FakeSession> fresh(new FakeSession(104));
    auto endpoint = Plug(L"fake-3", { stale });
    {
        std::lock_guard<std::mutex> lock(endpoint->mutex);
        endpoint->sessions = { fresh };
    }
    ctrl->RebuildSessions(L"fake-3");
    Check(WaitFor([&]() { return stale->unregistered.load(); }), "the rebuild released the stale session");
    std::this_thread::sleep_for(std::chrono::milliseconds(200));
    stale->sink->OnStateChanged(AudioSessionStateExpired);
    ctrl->SetProcessVolume(L"fake-3", 104, 0.5f);
    Check(fresh->volumeCalls == 1 && stale->volumeCalls == 0, "the volume reaches the fresh session only");
    Check(java::SessionCount() == 1, "Java still has the fresh session");

    ctrl->DeviceRemoved(L"fake-3");
    AwaitRelease(*endpoint);
    stale->sink->OnStateChanged(AudioSessionStateExpired);
    java::sessions.clear();
}

// The dial turns while the sessions are being read again: the volume has to reach the session, not fall in between.
static void VolumeDuringARebuild() {
    CComPtr<FakeSession> stale(new FakeSession(109));
    CComPtr<FakeSession> fresh(new FakeSession(109));
    auto endpoint = Plug(L"fake-10", { stale });
    stale->invalidated = true;
    {
        std::lock_guard<std::mutex> lock(endpoint->mutex);
        endpoint->sessions = { fresh };
    }
    std::atomic<bool> reading{ false };
    std::atomic<bool> readOn{ false };
    java::onAddSession = [&](jint) {
        reading = true;
        WaitFor([&]() { return readOn.load(); });
    };
    ctrl->RebuildSessions(L"fake-10");
    Check(WaitFor([&]() { return reading.load(); }), "the rebuild is under way");
    std::atomic<bool> done{ false };
    std::thread dial([&]() {
        ctrl->SetProcessVolume(L"fake-10", 109, 0.5f);
        done = true;
    });
    WaitFor([&]() { return done.load(); }, std::chrono::milliseconds(300));
    readOn = true;
    dial.join();
    Check(fresh->volumeCalls == 1, "the volume reaches the fresh session");
    Check(endpoint->enumerations == 2, "it waited for the rebuild under way, without another one");
    Check(WaitFor([&]() { return stale->unregistered.load() && java::SessionCount() == 1; }), "Java has the fresh session only");
    java::onAddSession = nullptr;
    ctrl->DeviceRemoved(L"fake-10");
    AwaitRelease(*endpoint);
}

static void SessionExpires() {
    CComPtr<FakeSession> session(new FakeSession(105));
    auto endpoint = Plug(L"fake-4", { session });
    Check(java::SessionCount() == 1, "Java knows the session");
    session->sink->OnStateChanged(AudioSessionStateExpired);
    Check(java::SessionCount() == 0, "Java is told that it went");
    Check(WaitFor([&]() { return session->unregistered.load(); }), "the session is released");
    Check(session->unregisteredOn != GetCurrentThreadId(), "not on the notification's own thread");
    ctrl->DeviceRemoved(L"fake-4");
    AwaitRelease(*endpoint);
}

static void SessionExpiresWhileItIsAdded() {
    CComPtr<FakeSession> session(new FakeSession(106));
    session->expiresWhileRegistering = true;
    auto endpoint = Plug(L"fake-5", { session });
    Check(java::SessionCount() == 0, "Java is told that it went");
    ctrl->SetProcessVolume(L"fake-5", 106, 0.5f);
    Check(session->volumeCalls == 0, "nothing keeps it");
    Check(WaitFor([&]() { return session->unregistered.load(); }), "the session is released");
    ctrl->DeviceRemoved(L"fake-5");
    AwaitRelease(*endpoint);
}

static void SessionWithoutAProcessId() {
    CComPtr<FakeSession> session(new FakeSession(0, AUDCLNT_E_DEVICE_INVALIDATED));
    CComPtr<FakeSession> systemSounds(new FakeSession(0));
    auto endpoint = Plug(L"fake-6", { session, systemSounds });
    Check(java::SessionCount() == 1, "only the system sounds are known as process 0");
    ctrl->SetProcessVolume(L"fake-6", 0, 0.5f);
    Check(session->volumeCalls == 0 && systemSounds->volumeCalls == 1, "a volume for process 0 reaches the system sounds only");
    ctrl->DeviceRemoved(L"fake-6");
    AwaitRelease(*endpoint);
    java::sessions.clear();
}

static void LocalReferences() {
    auto before = java::LocalCount();
    CComPtr<FakeSession> session(new FakeSession(107));
    auto endpoint = Plug(L"fake-7", { session });
    Check(java::LocalCount() == before, "adding a device and its session leaves no local reference");
    session->sink->OnSimpleVolumeChanged(0.5f, FALSE, nullptr);
    session->sink->OnDisplayNameChanged(L"name", nullptr);
    session->sink->OnIconPathChanged(L"icon", nullptr);
    Check(java::LocalCount() == before, "nor do its notifications");
    Plug(L"none", {});
    Check(java::LocalCount() == before, "nor does a device Java does not take");
    ctrl->DeviceRemoved(L"fake-7");
    AwaitRelease(*endpoint);
    java::sessions.clear();
}

static void NamesArriveWhole() {
    const wchar_t* name = L"Lautsprecher \u00e4\u65e5\u672c";
    java::deviceNames.clear();
    auto endpoint = Plug(L"fake-8", {}, name);
    Check(java::deviceNames.size() == 1 && java::deviceNames[0] == name, "Java gets the name as Windows has it");
    ctrl->DeviceRemoved(L"fake-8");
    AwaitRelease(*endpoint);
}

template<class I> static void CheckInterfaces(I* sink, const char* what) {
    CComPtr<I> same;
    sink->QueryInterface(__uuidof(I), reinterpret_cast<void**>(&same));
    CComPtr<IUnknown> unknown;
    sink->QueryInterface(IID_IUnknown, reinterpret_cast<void**>(&unknown));
    // Compared as addresses: that is all a COM caller has of the void* it was given.
    Check(same.p == sink && unknown.p == static_cast<IUnknown*>(sink), what);
    if (unknown.p != static_cast<IUnknown*>(sink)) {
        unknown.p = nullptr; // not an IUnknown, so not one to Release
    }
    if (same.p != sink) {
        same.p = nullptr;
    }
}

static void SinksAnswerQueryInterface() {
    CComPtr<FakeSession> session(new FakeSession(108));
    auto endpoint = Plug(L"fake-9", { session });
    CheckInterfaces(session->sink.p, "session events");
    CheckInterfaces(endpoint->sessionSink.p, "session notification");
    CheckInterfaces(endpoint->volumeSink.p, "endpoint volume callback");
    ctrl->DeviceRemoved(L"fake-9");
    AwaitRelease(*endpoint);
    java::sessions.clear();
}

int main(int argc, char** argv) {
    java::Start();
    java::Ref self;
    ctrl = new SndCtrl(&java::env, reinterpret_cast<jobject>(&self));
    pSndCtrl.store(ctrl);

    const vector<pair<const char*, void (*)()>> tests = {
        { "EndpointGoesWhileASessionIsAdded", EndpointGoesWhileASessionIsAdded },
        { "NotificationsAfterTheEndpointWent", NotificationsAfterTheEndpointWent },
        { "StaleSessionExpiresAfterARebuild", StaleSessionExpiresAfterARebuild },
        { "VolumeDuringARebuild", VolumeDuringARebuild },
        { "SessionExpires", SessionExpires },
        { "SessionExpiresWhileItIsAdded", SessionExpiresWhileItIsAdded },
        { "SessionWithoutAProcessId", SessionWithoutAProcessId },
        { "LocalReferences", LocalReferences },
        { "NamesArriveWhole", NamesArriveWhole },
        { "SinksAnswerQueryInterface", SinksAnswerQueryInterface },
    };
    for (auto& test : tests) {
        if (argc > 1 && strcmp(argv[1], test.first) != 0) {
            continue;
        }
        cout << test.first << endl;
        test.second();
        Check(java::unknownRemovals.exchange(0) == 0, "Java was told of no removal it had no session for");
        java::sessions.clear();
    }
    cout << (failures ? "FAILED" : "PASSED") << endl;
    cout.flush();
    // The hook, rebuild and COM threads live as long as the process, so leave without tearing down under them.
    _exit(failures ? 1 : 0);
}
