import os
import Foundation
import Darwin

/// Structured logging using os.Logger for diagnostics and debugging
enum AppLogger {
    static let wallet = Logger(subsystem: "com.swedishfrenchpress.felt", category: "wallet")
    static let network = Logger(subsystem: "com.swedishfrenchpress.felt", category: "network")
    static let security = Logger(subsystem: "com.swedishfrenchpress.felt", category: "security")
    static let ui = Logger(subsystem: "com.swedishfrenchpress.felt", category: "ui")

    /// Point the process's stdout/stderr at a valid writable target before any
    /// BDK call so native writes never fail with EIO. Debug builds write to a
    /// bounded cache log; release builds discard output to `/dev/null`.
    /// Skipped when a debugger is attached so Xcode's console keeps working.
    static func redirectStandardStreamsIfNeeded() {
        guard !isDebuggerAttached() else { return }
        #if DEBUG
        guard let dir = FileManager.default
            .urls(for: .cachesDirectory, in: .userDomainMask).first else { return }
        let logPath = dir.appendingPathComponent("felt.log").path
        // Truncate stdout per launch so the file stays bounded; stderr shares the same file.
        freopen(logPath, "w", stdout)
        freopen(logPath, "a", stderr)
        setvbuf(stdout, nil, _IOLBF, 0)
        setvbuf(stderr, nil, _IOLBF, 0)
        #else
        freopen("/dev/null", "w", stdout)
        freopen("/dev/null", "w", stderr)
        #endif
    }

    /// Whether a debugger is currently attached (used to keep the Xcode console live in dev).
    private static func isDebuggerAttached() -> Bool {
        var info = kinfo_proc()
        var size = MemoryLayout<kinfo_proc>.stride
        var mib: [Int32] = [CTL_KERN, KERN_PROC, KERN_PROC_PID, getpid()]
        let rc = sysctl(&mib, u_int(mib.count), &info, &size, nil, 0)
        return rc == 0 && (info.kp_proc.p_flag & P_TRACED) != 0
    }
}
