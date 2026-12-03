use crate::models::{AddTorrentRequestDto, JniEnvelope, SessionConfigDto};
use crate::session::IrqEngineManager;
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde::Serialize;
use std::panic;

fn jstring_to_rust(env: &mut JNIEnv, input: JString) -> Result<String, String> {
    env.get_string(&input)
        .map(|s| s.into())
        .map_err(|e| format!("Invalid JNI UTF-8 string: {e}"))
}

fn to_jstring<T: Serialize>(env: &mut JNIEnv, envelope: JniEnvelope<T>) -> jstring {
    let json = serde_json::to_string(&envelope)
        .unwrap_or_else(|e| format!("{{\"ok\":false,\"error\":\"Serialization error: {e}\"}}"));
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn run_guarded<T, F>(env: &mut JNIEnv, f: F) -> jstring
where
    T: Serialize,
    F: FnOnce() -> Result<T, String> + panic::UnwindSafe,
{
    let result = panic::catch_unwind(f);
    match result {
        Ok(Ok(val)) => to_jstring(env, JniEnvelope::success(val)),
        Ok(Err(msg)) => to_jstring::<serde_json::Value>(env, JniEnvelope::failure(msg)),
        Err(_) => to_jstring::<serde_json::Value>(env, JniEnvelope::failure("Native engine panic intercepted")),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeGetVersion<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    run_guarded(&mut env, || Ok("irq_engine/0.1.0 (librqbit 9.1.0)"))
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeInitSession<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    config_json: JString<'local>,
) -> jstring {
    let raw_cfg = jstring_to_rust(&mut env, config_json);
    run_guarded(&mut env, || {
        let cfg_str = raw_cfg?;
        let cfg: SessionConfigDto =
            serde_json::from_str(&cfg_str).map_err(|e| format!("Invalid config JSON: {e}"))?;
        IrqEngineManager::global()
            .init_session(cfg)
            .map_err(|e| e.to_string())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeStopSession<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    run_guarded(&mut env, || {
        IrqEngineManager::global()
            .stop_session()
            .map(|_| true)
            .map_err(|e| e.to_string())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeParseMetadata<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    source: JString<'local>,
    torrent_hex: JString<'local>,
) -> jstring {
    let source_res = jstring_to_rust(&mut env, source);
    let hex_res = jstring_to_rust(&mut env, torrent_hex);
    run_guarded(&mut env, || {
        let src = source_res?;
        let hex_payload = hex_res?;
        let bytes = if hex_payload.trim().is_empty() {
            None
        } else {
            Some(hex::decode(hex_payload.trim()).map_err(|e| format!("Invalid hex: {e}"))?)
        };
        IrqEngineManager::global()
            .parse_metadata_preview(&src, bytes.as_deref())
            .map_err(|e| e.to_string())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeAddTorrent<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    request_json: JString<'local>,
) -> jstring {
    let raw_req = jstring_to_rust(&mut env, request_json);
    run_guarded(&mut env, || {
        let req_str = raw_req?;
        let req: AddTorrentRequestDto =
            serde_json::from_str(&req_str).map_err(|e| format!("Invalid request JSON: {e}"))?;
        IrqEngineManager::global()
            .add_torrent(req)
            .map_err(|e| e.to_string())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativePauseTorrent<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    info_hash: JString<'local>,
) -> jstring {
    let hash_res = jstring_to_rust(&mut env, info_hash);
    run_guarded(&mut env, || {
        let hash = hash_res?;
        IrqEngineManager::global()
            .pause_torrent(&hash)
            .map(|_| true)
            .map_err(|e| e.to_string())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeResumeTorrent<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    info_hash: JString<'local>,
) -> jstring {
    let hash_res = jstring_to_rust(&mut env, info_hash);
    run_guarded(&mut env, || {
        let hash = hash_res?;
        IrqEngineManager::global()
            .resume_torrent(&hash)
            .map(|_| true)
            .map_err(|e| e.to_string())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeRemoveTorrent<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    info_hash: JString<'local>,
    delete_files: jni::sys::jboolean,
) -> jstring {
    let hash_res = jstring_to_rust(&mut env, info_hash);
    let del = delete_files != 0;
    run_guarded(&mut env, || {
        let hash = hash_res?;
        IrqEngineManager::global()
            .remove_torrent(&hash, del)
            .map(|_| true)
            .map_err(|e| e.to_string())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeGetAllSnapshots<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    run_guarded(&mut env, || Ok(IrqEngineManager::global().get_all_snapshots()))
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeGetSessionHealth<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    run_guarded(&mut env, || Ok(IrqEngineManager::global().get_session_health()))
}

#[no_mangle]
pub extern "system" fn Java_com_irq_torrent_core_rust_RustJniBridge_nativeSetNetworkAvailable<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    available: jni::sys::jboolean,
) -> jstring {
    let avail = available != 0;
    run_guarded(&mut env, || {
        IrqEngineManager::global().set_network_available(avail);
        Ok(true)
    })
}
