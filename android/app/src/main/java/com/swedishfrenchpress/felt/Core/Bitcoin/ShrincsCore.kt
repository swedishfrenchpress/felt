package com.swedishfrenchpress.felt.Core.Bitcoin

/**
 * SHRINCSnet's engine: the iPhone's Rust core (ios/ShrincsKit/RustCore),
 * built for Android as libshrincs_core.so. One call takes a request in JSON
 * and returns the answer in JSON: `{"ok": ...}` or `{"error": "..."}`.
 *
 * The call blocks for as long as the core works, and for as long as the
 * server takes when the request asks it something, so it is never made on
 * the main thread. [ShrincsAccount] is how the app uses it.
 */
object ShrincsCore {
    init {
        System.loadLibrary("shrincs_core")
    }

    @JvmStatic
    external fun call(request: String): String
}
