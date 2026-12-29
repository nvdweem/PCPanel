#include "pch.h"
#include "helpers.h"

std::recursive_timed_mutex g_audioMutex;

DWORD GetFocusProcessId() {
    DWORD procId = 0;
    GetWindowThreadProcessId(GetForegroundWindow(), &procId);
    return procId;
}

wstring GetProcessName(DWORD procId) {
    DWORD buffSize = MAX_PATH;
    WCHAR buffer[MAX_PATH] = { 0 };
    HANDLE hProc = OpenProcess(PROCESS_QUERY_INFORMATION, FALSE, procId);
    if (!hProc) {
        return wstring();
    }
    QueryFullProcessImageName(hProc, NULL, buffer, &buffSize);
    CloseHandle(hProc);
    return wstring(buffer);
}
