# Auva Rust core

Hybrid layout: the Android UI stays Kotlin/Compose, and computation that is
pure and hot moves here.

```
rust/
  auva-core/   pure Rust, no Android dependency, tested with `cargo test`
  auva-jni/    cdylib exposing auva-core over JNI as libauva_core.so
```

## What is ported now

`auva-core::chord` is the Rust port of the Kotlin `ChordAnalyzer`
(`app/src/main/java/com/music/bitchord/playback/smart/ChordAnalyzer.kt`):
FFT chroma, major/minor template matching, smoothing and segment merging.
The block-based `feed` is the same optimization the Kotlin side uses.

On the app side, `RustChordEngine.kt` tries to load `auva_core` once. If the
library is present it is used by `TrackAnalyzer.chordTimeline`; if not, the
Kotlin engine takes over, so a build without the native module still works.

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
