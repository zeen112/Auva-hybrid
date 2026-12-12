//! Auva's Rust core.
//!
//! The Android UI stays Kotlin/Compose; the parts that are pure computation
//! move here and are reached over JNI (see the `auva-jni` crate). This crate
//! has no Android dependency, so `cargo test` runs it on the host.

pub mod chord;
pub mod color;
pub mod eq;
pub mod lyric_clock;
pub mod playlist;
pub mod queue_window;
pub mod queue;
pub mod syllables;
pub mod theory;
pub mod timeline;
pub mod version_map;

pub use chord::{ChordAnalyzer, ChordSegment};
pub use lyric_clock::{LyricClock, LyricClockReading};
pub use theory::{ChordQuality, ChordTone};
pub use timeline::{chord_at, chords_in_range, for_lines, for_words};
