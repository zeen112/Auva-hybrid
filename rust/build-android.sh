#!/usr/bin/env bash
# Builds the Rust core as libauva_core.so for every Android ABI the app ships
# and drops it into app/src/main/jniLibs, where Gradle packages it.
#
# Needs an Android NDK. cargo-ndk is used when installed; otherwise the NDK's
# clang is wired up as the cargo linker. When the NDK's prebuilt toolchain
# cannot run on this host (an aarch64 machine with the usual linux-x86_64 NDK),
# the script falls back to Rust's own rust-lld, which is native to the host.
set -euo pipefail
cd "$(dirname "$0")"

: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the NDK directory}"
API="${ANDROID_MIN_SDK:-26}"
OUT="../app/src/main/jniLibs"

if command -v cargo-ndk >/dev/null 2>&1; then
    cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o "$OUT" build --release -p auva-jni
    echo "Built with cargo-ndk into $OUT"
    exit 0
fi

HOST_TAG="linux-x86_64"
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG/bin"
SYSROOT="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG/sysroot"
CLANG_LIBS="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG/lib/clang"
CLANG_LIB_DIR="$(find "$CLANG_LIBS" -mindepth 3 -maxdepth 3 -type d -name 'linux' 2>/dev/null | head -1 || true)"

install_target() {
    rustup target add "$1" >/dev/null
    mkdir -p "$OUT/$2"
}

if [ -x "$TOOLCHAIN/aarch64-linux-android$API-clang" ] &&
    "$TOOLCHAIN/aarch64-linux-android$API-clang" --version >/dev/null 2>&1; then
    build_one() {
        local abi="$1" target="$2" clang="$3"
        install_target "$target" "$abi"
        local env_key
        env_key="CARGO_TARGET_$(echo "$target" | tr '[:lower:]-' '[:upper:]_')_LINKER"
        env "$env_key=$TOOLCHAIN/$clang$API-clang" \
            cargo build --release -p auva-jni --target "$target"
        cp "target/$target/release/libauva_core.so" "$OUT/$abi/libauva_core.so"
        echo "Built $abi -> $OUT/$abi/libauva_core.so"
    }

    build_one arm64-v8a aarch64-linux-android aarch64-linux-android
    build_one armeabi-v7a armv7-linux-androideabi armv7a-linux-androideabi
    build_one x86_64 x86_64-linux-android x86_64-linux-android
    exit 0
fi

echo "NDK clang cannot run on this host; linking with Rust's rust-lld instead."
HOST="$(rustc -vV | sed -n 's/^host: //p')"
RUST_SYSROOT="$(rustc --print sysroot)"
RUST_LLD="$RUST_SYSROOT/lib/rustlib/$HOST/bin/rust-lld"
[ -x "$RUST_LLD" ] || { echo "rust-lld not found at $RUST_LLD" >&2; exit 1; }

LINKER="$(mktemp /tmp/auva-android-linker.XXXXXX.py)"
trap 'rm -f "$LINKER"' EXIT
cat > "$LINKER" <<'PY'
#!/usr/bin/env python3
import os, sys
lld = os.environ["AUVA_RUST_LLD"]
out = []
for a in sys.argv[1:]:
    if a in ("-nodefaultlibs", "-m64", "-m32") or a.startswith("-march="):
        continue
    if a.startswith("-Wl,"):
        out.extend(a[4:].split(","))
    else:
        out.append(a)
os.execv(lld, [lld, "-flavor", "gnu"] + out)
PY
chmod +x "$LINKER"

build_lld() {
    local abi="$1" target="$2" sysroot_arch="$3" clang_arch="$4"
    install_target "$target" "$abi"
    local env_key
    env_key="CARGO_TARGET_$(echo "$target" | tr '[:lower:]-' '[:upper:]_')_LINKER"
    env "$env_key=$LINKER" AUVA_RUST_LLD="$RUST_LLD" \
        RUSTFLAGS="-L $SYSROOT/usr/lib/$sysroot_arch/$API -L $SYSROOT/usr/lib/$sysroot_arch -L $RUST_SYSROOT/lib/rustlib/$target/lib -L $CLANG_LIB_DIR/$clang_arch" \
        cargo build --release -p auva-jni --target "$target"
    cp "target/$target/release/libauva_core.so" "$OUT/$abi/libauva_core.so"
    echo "Built $abi -> $OUT/$abi/libauva_core.so"
}

build_lld arm64-v8a aarch64-linux-android aarch64-linux-android aarch64
build_lld armeabi-v7a armv7-linux-androideabi arm-linux-androideabi arm
build_lld x86_64 x86_64-linux-android x86_64-linux-android x86_64
