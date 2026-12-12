//! Building the station that plays on after a one-off song.
//!
//! Port of the Kotlin `QueueBuilder`: de-duplication across the audio and
//! video cuts of one recording, and per-artist caps. The caller's song type is
//! flattened to [SongMeta] so this crate stays free of Android model types.

use std::collections::{BTreeMap, BTreeSet};

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SongMeta {
    pub video_id: String,
    pub title: String,
    pub artist: String,
    pub is_video: bool,
}

pub const PER_ARTIST_LIMIT: usize = 2;
pub const SEED_ARTIST_LIMIT: usize = 4;
pub const MIN_VIDEO_STATION: usize = 3;

/// The subset of `candidates` worth appending after `existing`: nothing
/// already queued, nothing repeated, at most `limit` tracks.
pub fn extend(
    existing: &[SongMeta],
    candidates: &[SongMeta],
    limit: usize,
    prefer_videos: bool,
) -> Vec<SongMeta> {
    let mut taken: Vec<SongMeta> = existing.to_vec();
    let mut per_artist: BTreeMap<String, usize> = BTreeMap::new();
    let seed_artists = existing
        .last()
        .map(|song| artist_set(&song.artist))
        .unwrap_or_default();
    let mut out = Vec::new();

    let songs_only: Vec<&SongMeta> = candidates.iter().filter(|s| !s.is_video).collect();
    let videos_only: Vec<&SongMeta> = candidates.iter().filter(|s| s.is_video).collect();
    let ordered: Vec<&SongMeta> = if prefer_videos && videos_only.len() >= MIN_VIDEO_STATION {
        videos_only
    } else if prefer_videos {
        candidates.iter().collect()
    } else if songs_only.is_empty() {
        candidates.iter().collect()
    } else {
        songs_only
    };

    for candidate in ordered {
        if out.len() >= limit {
            break;
        }
        if taken.iter().any(|song| is_same_recording(song, candidate)) {
            continue;
        }
        let artists = artist_set(&candidate.artist);
        if let Some(key) = artists.first() {
            let cap = if artists.iter().any(|a| seed_artists.contains(a)) {
                SEED_ARTIST_LIMIT
            } else {
                PER_ARTIST_LIMIT
            };
            let played = per_artist.get(key).copied().unwrap_or(0);
            if played >= cap {
                continue;
            }
            per_artist.insert(key.clone(), played + 1);
        }
        taken.push(candidate.clone());
        out.push(candidate.clone());
    }
    out
}

/// Whether two entries are the same recording. Ids differ between the audio
/// and video cuts of a track, which is exactly the case id equality misses.
pub fn is_same_recording(a: &SongMeta, b: &SongMeta) -> bool {
    if a.video_id == b.video_id {
        return true;
    }
    let title = normalized_title(&a.title);
    if title.is_empty() || title != normalized_title(&b.title) {
        return false;
    }
    let left = artist_set(&a.artist);
    let right = artist_set(&b.artist);
    left.is_empty() || right.is_empty() || left.iter().any(|a| right.contains(a))
}

/// `Kesariya (From "Brahmastra") | Official Video` and `Kesariya` are one
/// recording as far as a queue is concerned. Remix and cover markers stay in.
pub fn normalized_title(raw: &str) -> String {
    let lower = raw.to_lowercase();
    let base = lower.split(" | ").next().unwrap_or("");
    let mut without_brackets = String::with_capacity(base.len());
    let mut chars = base.chars().peekable();
    while let Some(c) = chars.next() {
        match c {
            '(' => {
                let mut inner = String::new();
                for d in chars.by_ref() {
                    if d == ')' {
                        break;
                    }
                    inner.push(d);
                }
                let noise = ["official", "lyric", "audio", "video", "visuali", "full song", "hd", "4k", "from"]
                    .iter()
                    .any(|p| inner.trim_start().starts_with(p));
                if !noise {
                    without_brackets.push(' ');
                    without_brackets.push_str(&inner);
                    without_brackets.push(' ');
                }
            }
            '[' => {
                for d in chars.by_ref() {
                    if d == ']' {
                        break;
                    }
                }
                without_brackets.push(' ');
            }
            _ => without_brackets.push(c),
        }
    }
    let mut text = without_brackets;
    for phrase in [
        "official music video",
        "official video",
        "official audio",
        "lyrical video",
        "full video",
        "4k video",
    ] {
        text = text.replace(phrase, " ");
    }
    let cleaned: String = text
        .chars()
        .map(|c| if c.is_alphanumeric() { c } else { ' ' })
        .collect();
    cleaned.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// The cast behind a credit, split out so billing order stops mattering.
pub fn artist_set(raw: &str) -> Vec<String> {
    let mut text = raw.to_lowercase();
    if let Some(pos) = text.find("- topic") {
        let before = &text[..pos];
        let after = &text[pos + "- topic".len()..];
        text = format!("{} {}", before, after);
    }
    for separator in [",", "&", "·", "•", ";", " feat", " ft.", " ft ", " x ", " with "] {
        text = text.replace(separator, "|");
    }
    let mut out = BTreeSet::new();
    for part in text.split('|') {
        let cleaned: String = part
            .chars()
            .map(|c| if c.is_alphanumeric() { c } else { ' ' })
            .collect();
        let name = cleaned.split_whitespace().collect::<Vec<_>>().join(" ");
        if !name.is_empty() {
            out.insert(name);
        }
    }
    out.into_iter().collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(id: &str, title: &str, artist: &str, is_video: bool) -> SongMeta {
        SongMeta {
            video_id: id.to_string(),
            title: title.to_string(),
            artist: artist.to_string(),
            is_video,
        }
    }

    #[test]
    fn normalises_titles_before_comparing() {
        assert_eq!(
            normalized_title("Kesariya (From \"Brahmastra\") | Official Video"),
            "kesariya"
        );
        assert_eq!(normalized_title("Song [Lyrics]"), "song");
        assert_eq!(normalized_title("Track (Live)"), "track live");
    }

    #[test]
    fn extracts_the_cast_in_any_billing_order() {
        let a = artist_set("Pritam, Arijit Singh & Shilpa Rao");
        let b = artist_set("Shilpa Rao, Arijit Singh, & Pritam");
        assert!(a.iter().any(|x| b.contains(x)));
        assert!(artist_set("A - Topic").contains(&"a".to_string()));
    }

    #[test]
    fn recognises_the_audio_and_video_cut_as_one_recording() {
        let audio = song("1", "Kesariya", "Pritam, Arijit Singh", false);
        let video = song("2", "Kesariya | Official Video", "Arijit Singh", true);
        assert!(is_same_recording(&audio, &video));
        assert!(!is_same_recording(&audio, &song("3", "Other", "Someone", false)));
        assert!(is_same_recording(&audio, &song("1", "Anything", "Anyone", false)));
    }

    #[test]
    fn caps_one_artist_and_skips_what_is_already_queued() {
        let existing = vec![song("seed", "Seed", "Seed Artist", false)];
        let candidates = vec![
            song("a1", "One", "Same Artist", false),
            song("a2", "Two", "Same Artist", false),
            song("a3", "Three", "Same Artist", false),
            song("seed", "Seed", "Seed Artist", false),
        ];
        let out = extend(&existing, &candidates, 10, false);
        assert_eq!(out.len(), 2);
        assert!(out.iter().all(|s| s.artist == "Same Artist"));
    }

    #[test]
    fn prefers_videos_for_a_video_station_with_enough_of_them() {
        let candidates = vec![
            song("s1", "Song", "A", false),
            song("v1", "Song", "A", true),
            song("v2", "Song 2", "B", true),
            song("v3", "Song 3", "C", true),
        ];
        let out = extend(&[], &candidates, 10, true);
        assert!(out.iter().all(|s| s.is_video));
        assert_eq!(out.len(), 3);
    }
}
