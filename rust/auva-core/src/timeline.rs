//! Chord lookup over a song's timeline.
//!
//! Port of the Kotlin `ChordTimeline` helpers: binary search for the chord
//! under a moment, range queries, and the batch word/line mapping the lyric
//! panel uses to label every word at once.

use crate::chord::ChordSegment;

/// The chord active at `time_ms`, or `None` when no segment matches.
pub fn chord_at(segments: &[ChordSegment], time_ms: i64) -> Option<&str> {
    if segments.is_empty() || time_ms < 0 {
        return None;
    }
    let mut lo: isize = 0;
    let mut hi: isize = segments.len() as isize - 1;
    while lo <= hi {
        let mid = ((lo + hi) / 2) as usize;
        let seg = &segments[mid];
        if time_ms < seg.start_ms {
            hi = mid as isize - 1;
        } else if time_ms >= seg.end_ms {
            if time_ms == seg.end_ms {
                return Some(&seg.name);
            }
            lo = mid as isize + 1;
        } else {
            return Some(&seg.name);
        }
    }
    if let Some(prev) = segments.get((lo - 1).clamp(0, segments.len() as isize - 1) as usize) {
        if time_ms >= prev.start_ms && time_ms < prev.end_ms {
            return Some(&prev.name);
        }
    }
    segments
        .get(lo.clamp(0, segments.len() as isize - 1) as usize)
        .filter(|candidate| (candidate.start_ms - time_ms).abs() <= 120)
        .map(|candidate| candidate.name.as_str())
}

/// Every segment overlapping `[start_ms, end_ms)`.
pub fn chords_in_range<'a>(
    segments: &'a [ChordSegment],
    start_ms: i64,
    end_ms: i64,
) -> Vec<&'a ChordSegment> {
    if segments.is_empty() {
        return Vec::new();
    }
    let from = start_ms.min(end_ms);
    let to = start_ms.max(end_ms);
    if to < 0 {
        return Vec::new();
    }
    let mut lo: isize = 0;
    let mut hi: isize = segments.len() as isize - 1;
    let mut first = segments.len();
    while lo <= hi {
        let mid = ((lo + hi) / 2) as usize;
        if segments[mid].end_ms <= from {
            lo = mid as isize + 1;
        } else {
            first = mid;
            hi = mid as isize - 1;
        }
    }
    if first >= segments.len() {
        return Vec::new();
    }
    let mut out = Vec::with_capacity(4);
    for seg in &segments[first..] {
        if seg.start_ms >= to && !out.is_empty() {
            break;
        }
        if seg.end_ms > from && seg.start_ms < to {
            out.push(seg);
        }
        if seg.start_ms >= to && out.is_empty() {
            break;
        }
    }
    out
}

/// The chord under each word, in one pass. A word takes the chord at its
/// start, or the one covering its middle when it starts in a gap.
pub fn for_words<'a>(segments: &'a [ChordSegment], words: &[(i64, i64)]) -> Vec<Option<&'a str>> {
    words
        .iter()
        .map(|(start_ms, end_ms)| {
            chord_at(segments, *start_ms).or_else(|| chord_at(segments, (start_ms + end_ms) / 2))
        })
        .collect()
}

/// [`for_words`] for every line of a song.
pub fn for_lines<'a>(
    segments: &'a [ChordSegment],
    lines: &[Vec<(i64, i64)>],
) -> Vec<Vec<Option<&'a str>>> {
    lines.iter().map(|line| for_words(segments, line)).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn seg(start: i64, end: i64, name: &str) -> ChordSegment {
        ChordSegment {
            start_ms: start,
            end_ms: end,
            name: name.to_string(),
        }
    }

    fn sample() -> Vec<ChordSegment> {
        vec![
            seg(0, 1000, "C"),
            seg(1000, 2500, "Am"),
            seg(2500, 4000, "F"),
            seg(4000, 5200, "G"),
        ]
    }

    #[test]
    fn finds_the_chord_under_a_moment() {
        let chords = sample();
        assert_eq!(chord_at(&chords, 0), Some("C"));
        assert_eq!(chord_at(&chords, 999), Some("C"));
        assert_eq!(chord_at(&chords, 1000), Some("Am"));
        assert_eq!(chord_at(&chords, 3999), Some("F"));
        assert_eq!(chord_at(&chords, 6500), None);
        assert_eq!(chord_at(&chords, -1), None);
    }

    #[test]
    fn lists_overlapping_segments() {
        let chords = sample();
        let hits = chords_in_range(&chords, 900, 2600);
        assert_eq!(hits.iter().map(|s| s.name.as_str()).collect::<Vec<_>>(), vec!["C", "Am", "F"]);
        assert!(chords_in_range(&chords, 6000, 7000).is_empty());
    }

    #[test]
    fn maps_words_and_lines_in_one_pass() {
        let chords = sample();
        let words = [(0, 400), (400, 900), (1000, 1400), (2600, 3000)];
        let mapped = for_words(&chords, &words);
        assert_eq!(mapped, vec![Some("C"), Some("C"), Some("Am"), Some("F")]);
        let lines = vec![words[..2].to_vec(), words[2..].to_vec()];
        let by_line = for_lines(&chords, &lines);
        assert_eq!(by_line[0], vec![Some("C"), Some("C")]);
        assert_eq!(by_line[1], vec![Some("Am"), Some("F")]);
    }

    #[test]
    fn a_word_starting_in_a_gap_takes_the_chord_covering_its_middle() {
        let chords = vec![seg(0, 1000, "C"), seg(2000, 3000, "G")];
        let mapped = for_words(&chords, &[(1200, 2800)]);
        assert_eq!(mapped, vec![Some("G")]);
    }
}
