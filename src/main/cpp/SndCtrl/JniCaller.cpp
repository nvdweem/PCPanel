#include "pch.h"
#include "JniCaller.h"

JavaVM* pJvm;
std::string name("JNI Callback");
JavaVMAttachArgs JThread::attachArgs{ JNI_VERSION_10, &name[0] };

#ifndef NO_JNI
jstring JThread::jstr(const WCHAR* str) {
    return jstr(wstring(str ? str : L""));
}

jstring JThread::jstr(const wstring& str) {
    // Both are UTF-16, so every name arrives as Windows has it.
    return pEnv->NewString(reinterpret_cast<const jchar*>(str.data()), static_cast<jsize>(str.length()));
}

void JThread::jstr(jstring str) {
    DoneWith(str);
}

void JThread::DoneWith(jobject obj) {
    pEnv->DeleteLocalRef(obj);
}

void JniCaller::CheckException(JThread& env) const {
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
}
#else
jstring JThread::jstr(const wstring& str) {
    return nullptr;
}

jstring JThread::jstr(const WCHAR* str) {
    return nullptr;
}

void JThread::jstr(jstring str) {}

void JThread::DoneWith(jobject obj) {}
#endif
