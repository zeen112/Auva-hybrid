package com.music.bitchord.playback.smart;

/**
 * Host-side smoke test for the JNI bridge. Mirrors the native declarations of
 * the Kotlin RustChordAnalyzer, loads the host build of libauva_core.so and
 * runs a synthetic C major triad through it.
 *
 * Run from the repo root after `cargo build -p auva-jni`:
 *
 *   javac -d /tmp/auva-jni-test rust/auva-jni/jvmtest/com/music/bitchord/playback/smart/RustChordAnalyzer.java
 *   java -Djava.library.path=rust/target/debug -cp /tmp/auva-jni-test com.music.bitchord.playback.smart.RustChordAnalyzer
 */
public final class RustChordAnalyzer {
    private long handle;

    private native long nativeCreate();

    private native void nativeFeed(long handle, float[] samples, int sampleRate);

    private native String nativeSnapshot(long handle);

    private native String nativeFinish(long handle);

    private native void nativeDestroy(long handle);

    public static void main(String[] args) {
        System.loadLibrary("auva_core");
        RustChordAnalyzer analyzer = new RustChordAnalyzer();
        analyzer.handle = analyzer.nativeCreate();
        if (analyzer.handle == 0L) {
            throw new AssertionError("nativeCreate returned 0");
        }
        int sampleRate = 44100;
        float[] samples = new float[sampleRate * 3];
        double[] freqs = {261.63, 329.63, 392.00};
        for (int i = 0; i < samples.length; i++) {
            double t = i / (double) sampleRate;
            double v = 0.0;
            for (double f : freqs) v += Math.sin(2.0 * Math.PI * f * t);
            samples[i] = (float) (v * 0.8 / freqs.length);
        }
        analyzer.nativeFeed(analyzer.handle, samples, sampleRate);
        String encoded = analyzer.nativeFinish(analyzer.handle);
        analyzer.nativeDestroy(analyzer.handle);
        analyzer.handle = 0L;
        if (encoded == null || encoded.isEmpty()) {
            throw new AssertionError("nativeFinish returned nothing");
        }
        boolean sawC = false;
        for (String part : encoded.split(";")) {
            String[] fields = part.split("\\|", 3);
            if (fields.length == 3 && fields[2].equals("C")) sawC = true;
        }
        if (!sawC) throw new AssertionError("expected C chord, got " + encoded);
        System.out.println("JNI OK: " + encoded);
    }
}
