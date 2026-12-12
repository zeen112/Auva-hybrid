# Auva Rust core

Hybrid layout: the Android UI stays Kotlin/Compose, and computation that is
pure and hot moves here.

```
rust/
  auva-core/   pure Rust, no Android dependency, tested with `cargo test`
  auva-jni/    cdylib exposing auva-core over JNI as libauva_core.so
```

## What is ported now

| Rust module | Kotlin source | What it is |
|---|---|---|
| `chord` | `ChordAnalyzer.kt` | streaming chroma chord estimation |
| `timeline` | `ChordTimeline.kt` | chord lookup, ranges, batch word/line mapping |
| `theory` | `ChordLibrary.kt` (theory half) | note names, parse, transpose, simplify, pitch classes |
| `eq` | `EqualizerCurve.kt`, `PeakLimiter.kt` | ten EQ slots, tone pad, preamp, peak catcher |
| `color` | `ColorUtils.kt` | HSL both ways and relative luminance |
| `version_map` | `VersionTimeMap.kt` | song/music-video position mapping |
| `queue` | `QueueBuilder.kt` | de-duplication and per-artist caps for radio |
| `syllables` | `SyllableRuns.kt` | glue timed runs into words, keep syllables |
| `lyric_clock` | `LyricClock.kt` | frame-steered lyric playhead (rate learning, glides, holds) |
| `playlist` | `PlaylistOrder.kt` | fewest reorder moves for a playlist |
| `queue_window` | `QueueWindow.kt` | bounded queue window, cycles, shuffle, exclusions |

`cargo test -p auva-core` covers all of them (60 tests).

On the app side, `RustChordEngine.kt` tries to load `auva_core` once. If the
library is present it is used by `TrackAnalyzer.chordTimeline`; if not, the
Kotlin engine takes over, so a build without the native module still works.
The other modules are ported and tested but not yet wired through JNI.

## What cannot be converted, and the way around it

The rest of the app is not "logic that happens to be written in Kotlin" but
Android itself:

- **Compose UI** (`sharedUi`, screens, animation) has no mechanical Rust
  equivalent. Keep it as the thin shell and put every decision it reads behind
  a Rust call. A fully Rust UI is a rewrite, not a conversion: Slint or Dioxus
  on Android are the realistic options if that is ever wanted.
- **Android framework surfaces** (Activity, media session, notifications,
  widgets, Dynamic Island overlay, WebView) must stay Kotlin/Java; Rust can own
  their state machines through JNI callbacks.
- **Media3 playback and audio I/O** stay on the Android side; Rust can own
  queue policy, DSP and analysis (the EQ math is already here).

So the plan is: move pure computation into `auva-core`, wire it through
`auva-jni` one module at a time (chord analysis is wired), and keep the Android
shell as small as possible.

## Test the core

```bash
cargo test -p auva-core
# or, from the repo root:
./gradlew cargoTestRustCore
```

## Host JNI smoke test

Proves the symbol names and array/string marshalling on a real JVM, no Android
needed (run after `cargo build -p auva-jni`):

```bash
javac -d /tmp/auva-jni-test \
  rust/auva-jni/jvmtest/com/music/bitchord/playback/smart/RustChordAnalyzer.java
java -Djava.library.path=rust/target/debug \
  -cp /tmp/auva-jni-test com.music.bitchord.playback.smart.RustChordAnalyzer
# JNI OK: 0|3018|C
```

## Build for Android

Needs an Android NDK:

```bash
export ANDROID_NDK_HOME=/path/to/ndk
./rust/build-android.sh
```

That writes `libauva_core.so` for arm64-v8a, armeabi-v7a and x86_64 into
`app/src/main/jniLibs/<abi>/`, which Gradle packages into the APK. On a host
whose architecture does not match the NDK's prebuilt toolchain (an aarch64
machine with the usual linux-x86_64 NDK), the script detects that clang cannot
run and links with Rust's own `rust-lld` instead. The
libraries are build output and are git-ignored.

## Adding the next module

Keep `auva-core` free of Android types so its tests keep running on the host.
Put JNI glue in `auva-jni`, one `Java_..._nativeX` function per Kotlin
`external fun`, and mirror the Kotlin-side fallback in `RustChordEngine.kt`.
