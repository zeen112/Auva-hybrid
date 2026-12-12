//! Streaming chroma-based chord estimator.
//!
//! A line-for-line port of the Kotlin `ChordAnalyzer`: FFT magnitudes become
//! twelve pitch classes, matched against major and minor triad templates. It
//! is a lightweight real-time approximation, not a music-transcription model.

/// A stable chord label over a playback interval, in milliseconds.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ChordSegment {
    pub start_ms: i64,
    pub end_ms: i64,
    pub name: String,
}

const DEFAULT_FRAME_SIZE: usize = 4096;
const DEFAULT_HOP_SIZE: usize = 2048;
const MIN_FREQ: f64 = 55.0;
const MAX_FREQ: f64 = 2000.0;
const MIN_ENERGY: f32 = 0.05;
const MIN_SCORE: f32 = 0.22;
const MIN_SEGMENT_MS: i64 = 600;
const NOTE_NAMES: [&str; 12] = [
    "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B",
];
const MAJOR_INTERVALS: [usize; 3] = [0, 4, 7];
const MINOR_INTERVALS: [usize; 3] = [0, 3, 7];

#[derive(Clone, Debug)]
struct FrameVote {
    center_sec: f64,
    name: String,
    score: f32,
}

pub struct ChordAnalyzer {
    frame_size: usize,
    hop_size: usize,
    ring: Vec<f32>,
    ring_size: usize,
    ring_pos: usize,
    total_samples: u64,
    frames: Vec<FrameVote>,
    frame_scratch: Vec<f32>,
    windowed_scratch: Vec<f32>,
    fft_re: Vec<f32>,
    fft_im: Vec<f32>,
    mag_scratch: Vec<f32>,
}

impl Default for ChordAnalyzer {
    fn default() -> Self {
        Self::new(DEFAULT_FRAME_SIZE, DEFAULT_HOP_SIZE)
    }
}

impl ChordAnalyzer {
    pub fn new(frame_size: usize, hop_size: usize) -> Self {
        assert!(
            frame_size.is_power_of_two(),
            "frame size must be a power of two"
        );
        assert!(
            hop_size > 0 && hop_size <= frame_size,
            "hop must fit a frame"
        );
        Self {
            frame_size,
            hop_size,
            ring: vec![0.0; frame_size],
            ring_size: 0,
            ring_pos: 0,
            total_samples: 0,
            frames: Vec::with_capacity(256),
            frame_scratch: vec![0.0; frame_size],
            windowed_scratch: vec![0.0; frame_size],
            fft_re: vec![0.0; frame_size],
            fft_im: vec![0.0; frame_size],
            mag_scratch: vec![0.0; frame_size / 2],
        }
    }

    /// Feeds a decoded chunk. `_at_seconds` is kept for parity with the
    /// Kotlin call site; timing comes from the monotonic sample count.
    pub fn feed(&mut self, samples: &[f32], _at_seconds: f64, sample_rate: u32) {
        if samples.is_empty() || sample_rate == 0 {
            return;
        }
        let mut read = 0usize;
        while read < samples.len() {
            // While the ring fills, take as much as fits. Once it is full, stop
            // exactly on the next hop boundary so an analysis point is never
            // skipped just because the caller's chunks are not hop-aligned.
            let chunk = if self.ring_size < self.frame_size {
                (self.frame_size - self.ring_size).min(samples.len() - read)
            } else {
                let elapsed = self.total_samples - self.frame_size as u64;
                let remainder = elapsed % self.hop_size as u64;
                let to_boundary = if remainder == 0 {
                    self.hop_size as u64
                } else {
                    self.hop_size as u64 - remainder
                };
                (to_boundary.min((samples.len() - read) as u64)) as usize
            };
            let chunk = chunk.max(1);
            let mut written = 0usize;
            while written < chunk {
                let run = (chunk - written).min(self.frame_size - self.ring_pos);
                self.ring[self.ring_pos..self.ring_pos + run]
                    .copy_from_slice(&samples[read + written..read + written + run]);
                self.ring_pos = if self.ring_pos + run == self.frame_size {
                    0
                } else {
                    self.ring_pos + run
                };
                written += run;
            }
            read += chunk;
            self.ring_size = self.frame_size.min(self.ring_size + chunk);
            self.total_samples += chunk as u64;
            if self.ring_size == self.frame_size
                && (self.total_samples - self.frame_size as u64) % self.hop_size as u64 == 0
            {
                read_frame(
                    &self.ring,
                    self.ring_size,
                    self.ring_pos,
                    &mut self.frame_scratch,
                );
                let center_sec =
                    (self.total_samples as f64 - self.frame_size as f64 / 2.0) / sample_rate as f64;
                let frame = std::mem::take(&mut self.frame_scratch);
                let vote = self.analyze_frame(&frame, center_sec, sample_rate);
                self.frame_scratch = frame;
                if let Some(vote) = vote {
                    self.frames.push(vote);
                }
            }
        }
    }

    pub fn snapshot(&self) -> Vec<ChordSegment> {
        if self.frames.is_empty() {
            return Vec::new();
        }
        let smoothed = smooth(&self.frames, 3);
        merge(&smoothed, self.frame_size, true)
    }

    pub fn finish(&self) -> Vec<ChordSegment> {
        self.snapshot()
    }

    fn analyze_frame(
        &mut self,
        frame: &[f32],
        center_sec: f64,
        sample_rate: u32,
    ) -> Option<FrameVote> {
        if frame.iter().all(|v| *v == 0.0) {
            return None;
        }
        let denom = (self.frame_size - 1).max(1) as f64;
        for i in 0..self.frame_size {
            let w = 0.5 - 0.5 * (2.0 * std::f64::consts::PI * i as f64 / denom).cos();
            self.windowed_scratch[i] = frame[i] * w as f32;
        }
        let Self {
            windowed_scratch,
            fft_re,
            fft_im,
            mag_scratch,
            frame_size,
            ..
        } = self;
        fft_re.copy_from_slice(&windowed_scratch[..]);
        fft_im.fill(0.0);
        fft_in_place(&mut fft_re[..], &mut fft_im[..]);
        for (k, mag) in mag_scratch.iter_mut().enumerate() {
            let rk = fft_re[k];
            let ik = fft_im[k];
            *mag = (rk * rk + ik * ik).sqrt();
        }
        let chroma = chroma_from_spectrum(&mag_scratch[..], sample_rate, *frame_size);
        let sum: f32 = chroma.iter().sum();
        if sum < MIN_ENERGY {
            return None;
        }
        let (name, score) = best_chord(&chroma)?;
        if score < MIN_SCORE {
            return None;
        }
        Some(FrameVote {
            center_sec,
            name,
            score,
        })
    }
}

fn read_frame(ring: &[f32], ring_size: usize, ring_pos: usize, out: &mut [f32]) {
    let start = if ring_size < ring.len() { 0 } else { ring_pos };
    for (i, slot) in out.iter_mut().enumerate() {
        *slot = ring[(start + i) % ring.len()];
    }
}

fn fft_in_place(re: &mut [f32], im: &mut [f32]) {
    let n = re.len();
    let mut j = 0usize;
    for i in 1..n {
        let mut bit = n >> 1;
        while j & bit != 0 {
            j ^= bit;
            bit >>= 1;
        }
        j ^= bit;
        if i < j {
            re.swap(i, j);
            im.swap(i, j);
        }
    }
    let mut len = 2usize;
    while len <= n {
        let half = len / 2;
        let angle = -2.0 * std::f64::consts::PI / len as f64;
        let w_len_cos = angle.cos() as f32;
        let w_len_sin = angle.sin() as f32;
        let mut i = 0usize;
        while i < n {
            let mut w_cos = 1.0f32;
            let mut w_sin = 0.0f32;
            for k in 0..half {
                let u_re = re[i + k];
                let u_im = im[i + k];
                let v_re = re[i + k + half] * w_cos - im[i + k + half] * w_sin;
                let v_im = re[i + k + half] * w_sin + im[i + k + half] * w_cos;
                re[i + k] = u_re + v_re;
                im[i + k] = u_im + v_im;
                re[i + k + half] = u_re - v_re;
                im[i + k + half] = u_im - v_im;
                let next_cos = w_cos * w_len_cos - w_sin * w_len_sin;
                let next_sin = w_cos * w_len_sin + w_sin * w_len_cos;
                w_cos = next_cos;
                w_sin = next_sin;
            }
            i += len;
        }
        len *= 2;
    }
}

fn chroma_from_spectrum(mags: &[f32], sample_rate: u32, frame_size: usize) -> [f32; 12] {
    let mut chroma = [0.0f32; 12];
    let mut bass = [0.0f32; 12];
    for k in 1..mags.len() {
        let freq = k as f64 * sample_rate as f64 / frame_size as f64;
        if !(MIN_FREQ..=MAX_FREQ).contains(&freq) {
            continue;
        }
        let mag = mags[k];
        let vocal_band_weight = if (300.0..=3000.0).contains(&freq) {
            0.65
        } else if freq < 120.0 {
            1.15
        } else {
            1.0
        };
        let pc = pitch_class(freq);
        let weighted = mag * vocal_band_weight;
        chroma[pc] += weighted;
        if freq <= 220.0 {
            bass[pc] += weighted;
        }
    }
    let max_v = chroma.iter().cloned().fold(0.0f32, f32::max);
    if max_v > 0.0 {
        for v in chroma.iter_mut() {
            *v /= max_v;
        }
    }
    let max_bass = bass.iter().cloned().fold(0.0f32, f32::max);
    if max_bass > 0.0 {
        for v in bass.iter_mut() {
            *v /= max_bass;
        }
    }
    for i in 0..12 {
        chroma[i] = chroma[i] * 0.82 + bass[i] * 0.18;
    }
    let max2 = chroma.iter().cloned().fold(0.0f32, f32::max);
    if max2 > 0.0 {
        for v in chroma.iter_mut() {
            *v /= max2;
        }
    }
    chroma
}

fn pitch_class(freq: f64) -> usize {
    let midi = 69.0 + 12.0 * (freq / 440.0).ln() / 2.0f64.ln();
    let note = midi.round() as i32;
    (((note % 12) + 12) % 12) as usize
}

fn best_chord(chroma: &[f32; 12]) -> Option<(String, f32)> {
    let mut best_name: Option<String> = None;
    let mut best_score = f32::NEG_INFINITY;
    let mut second = f32::NEG_INFINITY;
    for root in 0..12 {
        let major = score_template(chroma, root, &MAJOR_INTERVALS) + bass_bias(chroma, root) * 0.18;
        let minor = score_template(chroma, root, &MINOR_INTERVALS) + bass_bias(chroma, root) * 0.18;
        let major_name = NOTE_NAMES[root].to_string();
        let minor_name = format!("{}m", NOTE_NAMES[root]);
        if major > best_score {
            second = second.max(best_score);
            best_score = major;
            best_name = Some(major_name);
        } else if major > second {
            second = major;
        }
        if minor > best_score {
            second = second.max(best_score);
            best_score = minor;
            best_name = Some(minor_name);
        } else if minor > second {
            second = minor;
        }
    }
    let name = best_name?;
    let confidence = if second.is_finite() {
        best_score - second * 0.85
    } else {
        best_score
    };
    Some((name, confidence))
}

fn bass_bias(chroma: &[f32; 12], root: usize) -> f32 {
    chroma[root] + chroma[(root + 7) % 12] * 0.5
}

fn score_template(chroma: &[f32; 12], root: usize, intervals: &[usize]) -> f32 {
    let mut score = 0.0f32;
    for pc in 0..12 {
        let in_chord = intervals.iter().any(|it| (root + it) % 12 == pc);
        let weight = if pc == root {
            1.0
        } else if in_chord {
            0.8
        } else {
            -0.35
        };
        score += weight * chroma[pc];
    }
    score
}

fn smooth(votes: &[FrameVote], window: usize) -> Vec<FrameVote> {
    if votes.len() < 2 {
        return votes.to_vec();
    }
    let radius = window / 2;
    let mut out = Vec::with_capacity(votes.len());
    for i in 0..votes.len() {
        let mut counts: Vec<(String, f32)> = Vec::new();
        for j in i.saturating_sub(radius)..=(i + radius).min(votes.len() - 1) {
            let v = &votes[j];
            let distance = i.abs_diff(j);
            let w = (radius + 1 - distance) as f32;
            if let Some(entry) = counts.iter_mut().find(|(name, _)| *name == v.name) {
                entry.1 += v.score * w;
            } else {
                counts.push((v.name.clone(), v.score * w));
            }
        }
        let mut winner = votes[i].name.clone();
        let mut best = f32::NEG_INFINITY;
        for (name, value) in &counts {
            if *value > best {
                best = *value;
                winner = name.clone();
            }
        }
        out.push(FrameVote {
            name: winner,
            ..votes[i].clone()
        });
    }
    out
}

fn flush(
    segments: &mut Vec<ChordSegment>,
    name: &str,
    start_sec: f64,
    end_sec: f64,
    frame_duration_sec: f64,
) {
    let start_ms = ((start_sec - frame_duration_sec).max(0.0) * 1000.0) as i64;
    let end_ms = (end_sec * 1000.0) as i64;
    let end_ms = end_ms.max(start_ms + 1);
    let seg = ChordSegment {
        start_ms,
        end_ms,
        name: name.to_string(),
    };
    if let Some(last) = segments.last() {
        if last.name == seg.name {
            let last_end = seg.end_ms;
            if let Some(last) = segments.last_mut() {
                last.end_ms = last_end;
            }
            return;
        }
    }
    segments.push(seg);
}

fn merge(votes: &[FrameVote], frame_size: usize, flush_tail: bool) -> Vec<ChordSegment> {
    if votes.is_empty() {
        return Vec::new();
    }
    let frame_duration = frame_size as f64 / 44100.0;
    let mut segments: Vec<ChordSegment> = Vec::new();
    let mut current_name = votes[0].name.clone();
    let mut start_sec = votes[0].center_sec;
    let mut last_sec = votes[0].center_sec;
    for v in &votes[1..] {
        if v.name == current_name {
            last_sec = v.center_sec;
        } else {
            flush(
                &mut segments,
                &current_name,
                start_sec,
                last_sec,
                frame_duration,
            );
            current_name = v.name.clone();
            start_sec = v.center_sec;
            last_sec = v.center_sec;
        }
    }
    if flush_tail {
        flush(
            &mut segments,
            &current_name,
            start_sec,
            last_sec + frame_duration,
            frame_duration,
        );
    } else if votes.len() > 1 {
        flush(
            &mut segments,
            &current_name,
            start_sec,
            last_sec,
            frame_duration,
        );
    }
    coalesce_short(segments)
}

fn coalesce_short(input: Vec<ChordSegment>) -> Vec<ChordSegment> {
    if input.is_empty() {
        return input;
    }
    let mut out: Vec<ChordSegment> = Vec::new();
    for seg in input {
        let duration = seg.end_ms - seg.start_ms;
        if duration < MIN_SEGMENT_MS {
            if let Some(prev) = out.last().cloned() {
                out.pop();
                out.push(ChordSegment {
                    end_ms: seg.end_ms,
                    ..prev
                });
            } else {
                out.push(seg);
            }
        } else {
            out.push(seg);
        }
    }
    if out.len() >= 2 && out[0].end_ms - out[0].start_ms < MIN_SEGMENT_MS {
        let first = out.remove(0);
        if let Some(second) = out.first_mut() {
            second.start_ms = first.start_ms;
        }
    }
    let single = out.len() == 1;
    out.into_iter()
        .filter(|s| s.end_ms - s.start_ms >= MIN_SEGMENT_MS || single)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::f64::consts::PI;

    fn synth_chord(sample_rate: u32, seconds: f64, freqs: &[f64]) -> Vec<f32> {
        let n = (sample_rate as f64 * seconds) as usize;
        let amp = 0.8f32 / freqs.len() as f32;
        (0..n)
            .map(|i| {
                let t = i as f64 / sample_rate as f64;
                let v: f64 = freqs.iter().map(|f| (2.0 * PI * f * t).sin()).sum();
                (v as f32) * amp
            })
            .collect()
    }

    #[test]
    fn detects_c_major_triad() {
        let mut analyzer = ChordAnalyzer::default();
        let sample_rate = 44100;
        let samples = synth_chord(sample_rate, 3.0, &[261.63, 329.63, 392.00]);
        analyzer.feed(&samples, 0.0, sample_rate);
        let segments = analyzer.finish();
        assert!(
            segments.iter().any(|s| s.name == "C"),
            "expected C chord, got {:?}",
            segments.iter().map(|s| &s.name).collect::<Vec<_>>()
        );
    }

    #[test]
    fn detects_a_minor_triad() {
        let mut analyzer = ChordAnalyzer::default();
        let sample_rate = 44100;
        let samples = synth_chord(sample_rate, 3.0, &[220.00, 261.63, 329.63]);
        analyzer.feed(&samples, 0.0, sample_rate);
        let segments = analyzer.finish();
        assert!(
            segments.iter().any(|s| s.name == "Am"),
            "expected Am chord, got {:?}",
            segments.iter().map(|s| &s.name).collect::<Vec<_>>()
        );
    }

    #[test]
    fn silence_produces_no_segments() {
        let mut analyzer = ChordAnalyzer::default();
        analyzer.feed(&vec![0.0; 44100], 0.0, 44100);
        assert!(analyzer.finish().is_empty());
    }

    #[test]
    fn block_feeding_matches_one_shot_feeding() {
        let samples = synth_chord(44100, 1.5, &[261.63, 329.63, 392.00]);
        let mut whole = ChordAnalyzer::default();
        whole.feed(&samples, 0.0, 44100);
        let mut split = ChordAnalyzer::default();
        for chunk in samples.chunks(777) {
            split.feed(chunk, 0.0, 44100);
        }
        assert_eq!(whole.finish(), split.finish());
    }
}
