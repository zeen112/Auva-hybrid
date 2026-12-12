//! JNI surface for the Android app.
//!
//! `RustChordAnalyzer.kt` owns one handle per instance and calls these from
//! the single chord-analysis thread. Handles are raw boxed pointers; the
//! Kotlin side is responsible for calling `nativeDestroy` exactly once.

use auva_core::{ChordAnalyzer, ChordSegment};
use jni::objects::{JObject, JPrimitiveArray};
use jni::sys::{jfloat, jint, jlong, jstring};
use jni::JNIEnv;

fn analyzer(handle: jlong) -> Option<&'static mut ChordAnalyzer> {
    if handle == 0 {
        None
    } else {
        // SAFETY: the handle came from Box::into_raw in nativeCreate and is
        // only freed in nativeDestroy; callers use one thread per instance.
        Some(unsafe { &mut *(handle as *mut ChordAnalyzer) })
    }
}

#[no_mangle]
pub extern "system" fn Java_com_music_bitchord_playback_smart_RustChordAnalyzer_nativeCreate(
    _env: JNIEnv,
    _this: JObject,
) -> jlong {
    Box::into_raw(Box::new(ChordAnalyzer::default())) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_music_bitchord_playback_smart_RustChordAnalyzer_nativeFeed<
    'local,
>(
    env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    samples: JPrimitiveArray<'local, jfloat>,
    sample_rate: jint,
) {
    let Some(analyzer) = analyzer(handle) else {
        return;
    };
    let Ok(len) = env.get_array_length(&samples) else {
        return;
    };
    let mut buffer = vec![0f32; len.max(0) as usize];
    if env
        .get_float_array_region(&samples, 0, &mut buffer)
        .is_err()
    {
        return;
    }
    analyzer.feed(&buffer, 0.0, sample_rate.max(0) as u32);
}

fn encode(segments: Vec<ChordSegment>) -> String {
    segments
        .iter()
        .map(|segment| format!("{}|{}|{}", segment.start_ms, segment.end_ms, segment.name))
        .collect::<Vec<_>>()
        .join(";")
}

fn to_java(env: &mut JNIEnv, segments: Vec<ChordSegment>) -> jstring {
    env.new_string(encode(segments))
        .map(|value| value.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_music_bitchord_playback_smart_RustChordAnalyzer_nativeSnapshot<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jstring {
    match analyzer(handle) {
        Some(analyzer) => to_java(&mut env, analyzer.snapshot()),
        None => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_music_bitchord_playback_smart_RustChordAnalyzer_nativeFinish<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jstring {
    match analyzer(handle) {
        Some(analyzer) => to_java(&mut env, analyzer.finish()),
        None => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_music_bitchord_playback_smart_RustChordAnalyzer_nativeDestroy(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) {
    if handle == 0 {
        return;
    }
    // SAFETY: matches the single Box::into_raw in nativeCreate.
    drop(unsafe { Box::from_raw(handle as *mut ChordAnalyzer) });
}
