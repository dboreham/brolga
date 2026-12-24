// Starts a program in a hidden console of its own, sends it a console event after a delay,
// and reports how it ended. Usage: ctl MODE DELAY_MS OUTFILE STDIN(nul|pipe) COMMAND
#include <windows.h>
#include <stdio.h>
#include <string.h>
int main(int argc, char **argv) {
    if (argc < 6) return 2;
    const char *mode = argv[1]; int delay = atoi(argv[2]);
    SECURITY_ATTRIBUTES sa = { sizeof sa, NULL, TRUE };
    HANDLE out = CreateFileA(argv[3], GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE, &sa, CREATE_ALWAYS, 0, NULL);
    HANDLE in, keep = NULL;
    if (!strcmp(argv[4], "pipe")) CreatePipe(&in, &keep, &sa, 0);
    else in = CreateFileA("NUL", GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE, &sa, OPEN_EXISTING, 0, NULL);
    STARTUPINFOA si = { sizeof si }; PROCESS_INFORMATION pi;
    si.dwFlags = STARTF_USESTDHANDLES | STARTF_USESHOWWINDOW; si.wShowWindow = SW_HIDE;
    si.hStdInput = in; si.hStdOutput = out; si.hStdError = out;
    char cmd[4096] = ""; for (int i = 5; i < argc; i++) { strcat(cmd, argv[i]); strcat(cmd, " "); }
    if (!CreateProcessA(NULL, cmd, NULL, NULL, TRUE, CREATE_NEW_CONSOLE, NULL, NULL, &si, &pi)) { printf("spawn failed %lu\n", GetLastError()); return 3; }
    Sleep(delay);
    DWORD t0 = GetTickCount();
    if (strcmp(mode, "none")) {
        FreeConsole();
        if (!AttachConsole(pi.dwProcessId)) { printf("attach failed %lu\n", GetLastError()); }
        SetConsoleCtrlHandler(NULL, TRUE);
        if (!strcmp(mode, "c")) GenerateConsoleCtrlEvent(CTRL_C_EVENT, 0);
        else if (!strcmp(mode, "break")) GenerateConsoleCtrlEvent(CTRL_BREAK_EVENT, 0);
        else if (!strcmp(mode, "close")) { HWND w = GetConsoleWindow(); FreeConsole(); PostMessage(w, WM_CLOSE, 0, 0); }
    }
    DWORD waited = WaitForSingleObject(pi.hProcess, 15000);
    DWORD code = 0;
    if (waited != WAIT_OBJECT_0) { TerminateProcess(pi.hProcess, 99); printf("TIMEOUT, killed\n"); return 1; }
    GetExitCodeProcess(pi.hProcess, &code);
    printf("exit=%lu after %lu ms\n", code, GetTickCount() - t0);
    return 0;
}
