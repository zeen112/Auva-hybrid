//! Lining up a music video with the song it is a video of.
//!
//! Port of the Kotlin `VersionTimeMap`: stretches both cuts share, and where a
//! position in one lands in the other.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Segment {
    pub from_start_ms: i64,
    pub to_start_ms: i64,
    pub duration_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct VersionTimeMap {
    segments: Vec<Segment>,
}

impl VersionTimeMap {
    /// Sorted by where each stretch starts in the playing cut. Panics on an
    /// empty list, as the Kotlin `require` does.
    pub fn new(segments: Vec<Segment>) -> Self {
        assert!(!segments.is_empty(), "a time map needs at least one segment");
        let mut segments = segments;
        segments.sort_by_key(|s| s.from_start_ms);
        Self { segments }
    }

    pub fn segments(&self) -> &[Segment] {
        &self.segments
    }

    /// Where `position_ms` in the playing cut falls in the other one. Outside
    /// a shared stretch it lands where the music picks up again; past the
    /// last one, at its end.
    pub fn map(&self, position_ms: i64) -> i64 {
        for segment in &self.segments {
            if position_ms < segment.from_start_ms {
                return segment.to_start_ms;
            }
            let into = position_ms - segment.from_start_ms;
            if into < segment.duration_ms {
                return segment.to_start_ms + into;
            }
        }
        let last = self.segments.last().expect("non-empty by construction");
        last.to_start_ms + last.duration_ms
    }

    /// The same pairing read from the other side.
    pub fn inverted(&self) -> Self {
        Self::new(
            self.segments
                .iter()
                .map(|s| Segment {
                    from_start_ms: s.to_start_ms,
                    to_start_ms: s.from_start_ms,
                    duration_ms: s.duration_ms,
                })
                .collect(),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn map() -> VersionTimeMap {
        VersionTimeMap::new(vec![
            Segment {
                from_start_ms: 10_000,
                to_start_ms: 0,
                duration_ms: 5_000,
            },
            Segment {
                from_start_ms: 20_000,
                to_start_ms: 5_000,
                duration_ms: 10_000,
            },
        ])
    }

    #[test]
    fn maps_exactly_inside_a_shared_stretch() {
        let m = map();
        assert_eq!(m.map(12_500), 2_500);
        assert_eq!(m.map(20_000), 5_000);
        assert_eq!(m.map(25_000), 10_000);
    }

    #[test]
    fn clamps_before_the_first_and_past_the_last() {
        let m = map();
        assert_eq!(m.map(0), 0);
        assert_eq!(m.map(9_999), 0);
        assert_eq!(m.map(99_000), 15_000);
    }

    #[test]
    fn inverting_is_its_own_inverse() {
        let m = map();
        assert_eq!(m.inverted().inverted(), m);
        assert_eq!(m.inverted().map(2_500), 12_500);
    }
}
