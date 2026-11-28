package com.brumeh.ayaperf.shell;

// Runs inside the Shizuku user-service process (uid shell).
interface IShellService {
    // Transaction code reserved by Shizuku for destroying the service.
    void destroy() = 16777114;

    // Runs `sh -c command` and returns stdout+stderr (the caller adds the exit-code marker).
    String exec(String command, long timeoutMs) = 1;
}
