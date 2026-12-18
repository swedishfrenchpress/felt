//! The core for Android: one JNI function, as `shrincs_call` is for the
//! iPhone. It takes a request in JSON and returns the answer in JSON.
//! Android's app loads it as `libshrincs_core.so` and calls it from
//! `com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsCore`.

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde_json::json;

#[no_mangle]
pub extern "system" fn Java_com_swedishfrenchpress_felt_Core_Bitcoin_ShrincsCore_call<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    request: JString<'local>,
) -> jstring {
    let answer = match env.get_string(&request) {
        Ok(text) => {
            let text: String = text.into();
            std::panic::catch_unwind(|| crate::handle(&text))
                .unwrap_or_else(|_| json!({ "error": "the SHRINCS core stopped unexpectedly" }))
        }
        Err(_) => json!({ "error": "no request" }),
    };
    match env.new_string(answer.to_string()) {
        Ok(text) => text.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
