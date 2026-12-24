// Runs a program and prints its peak working set and peak commit charge.
#include <windows.h>
#include <psapi.h>
#include <stdio.h>
#include <string.h>
int main(int argc, char **argv) {
    char cmd[4096] = ""; for (int i = 1; i < argc; i++) { strcat(cmd, argv[i]); strcat(cmd, " "); }
    SECURITY_ATTRIBUTES sa = { sizeof sa, NULL, TRUE };
    HANDLE nul = CreateFileA("NUL", GENERIC_WRITE, 3, &sa, OPEN_EXISTING, 0, NULL);
    STARTUPINFOA si = { sizeof si }; PROCESS_INFORMATION pi;
    si.dwFlags = STARTF_USESTDHANDLES; si.hStdOutput = nul; si.hStdError = GetStdHandle(STD_ERROR_HANDLE); si.hStdInput = GetStdHandle(STD_INPUT_HANDLE);
    if (!CreateProcessA(NULL, cmd, NULL, NULL, TRUE, 0, NULL, NULL, &si, &pi)) return 3;
    WaitForSingleObject(pi.hProcess, INFINITE);
    PROCESS_MEMORY_COUNTERS pmc; DWORD code; GetExitCodeProcess(pi.hProcess, &code);
    GetProcessMemoryInfo(pi.hProcess, &pmc, sizeof pmc);
    printf("exit=%lu working=%.1f MB commit=%.1f MB\n", code, pmc.PeakWorkingSetSize / 1048576.0, pmc.PeakPagefileUsage / 1048576.0);
    return 0;
}
