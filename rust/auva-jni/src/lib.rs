//! JNI surface for the Android app.
//!
//! `RustChordAnalyzer.kt` owns one handle per instance and calls these from
//! the single chord-analysis thread. Handles are raw boxed pointers; the
//! Kotlin side is responsible for calling `nativeDestroy` exactly once.

use auva_core::{ChordAnalyzer, ChordSegment};
use jni::objects::{JObject, JPrimitiveArray};
use jni::sys::{jdouble, jfloat, jint, jlong, jstring};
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

#[no_mangle]
pub extern "system" fn Java_com_music_bitchord_playback_smart_RustWaveform_nativeProcess<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    samples: JPrimitiveArray<'local, jfloat>,
    rate: jint,
    position_start: jdouble,
    bin_step: jdouble,
    bins: jint,
    state: JPrimitiveArray<'local, jfloat>,
    peaks: JPrimitiveArray<'local, jfloat>,
) {
    if rate <= 0 || bins <= 0 {
        return;
    }
    let bins = bins as usize;
    let Ok(count) = env.get_array_length(&samples) else {
        return;
    };
    let mut sample_buffer = vec![0f32; count.max(0) as usize];
    if env
        .get_float_array_region(&samples, 0, &mut sample_buffer)
        .is_err()
    {
        return;
    }
    let mut filter_state = [0f32; 4];
    if env
        .get_float_array_region(&state, 0, &mut filter_state)
        .is_err()
    {
        return;
    }
    let mut peak_buffer = vec![0f32; bins * 3];
    if env
        .get_float_array_region(&peaks, 0, &mut peak_buffer)
        .is_err()
    {
        return;
    }

    let rate = rate as f64;
    let low_a = (1.0 - (-2.0 * std::f64::consts::PI * 200.0 / rate).exp()) as f32;
    let high_a = (1.0 - (-2.0 * std::f64::consts::PI * 2_500.0 / rate).exp()) as f32;
    let (mut l1, mut l2, mut h1, mut h2) =
        (filter_state[0], filter_state[1], filter_state[2], filter_state[3]);
    let mut position = position_start;

    for &x in &sample_buffer {
        l1 += low_a * (x - l1);
        l2 += low_a * (l1 - l2);
        h1 += high_a * (x - h1);
        h2 += high_a * (h1 - h2);
        if position >= 0.0 {
            let bin = position as usize;
            if bin >= bins {
                break;
            }
            let lo = l2.abs();
            let mi = (h2 - l2).abs();
            let hi = (x - h2).abs();
            if lo > peak_buffer[bin] {
                peak_buffer[bin] = lo;
            }
            if mi > peak_buffer[bins + bin] {
                peak_buffer[bins + bin] = mi;
            }
            if hi > peak_buffer[2 * bins + bin] {
                peak_buffer[2 * bins + bin] = hi;
            }
        }
        position += bin_step;
    }

    let _ = env.set_float_array_region(&state, 0, &[l1, l2, h1, h2]);
    let _ = env.set_float_array_region(&peaks, 0, &peak_buffer);
}
