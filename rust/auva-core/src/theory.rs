//! Chord names and intervals.
//!
//! Port of the pure part of the Kotlin `ChordLibrary`: note names, parsing
//! ("F#m7/A"), transposition, simplification and pitch-class sets. Instrument
//! shapes stay in the UI layer.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ChordQuality {
    Major,
    Minor,
    Seven,
    Maj7,
    Min7,
    Sus2,
    Sus4,
    Dim,
    Aug,
    Six,
    Min6,
    Nine,
    Add9,
    Power,
}

impl ChordQuality {
    pub fn label(self) -> &'static str {
        match self {
            Self::Major => "",
            Self::Minor => "m",
            Self::Seven => "7",
            Self::Maj7 => "maj7",
            Self::Min7 => "m7",
            Self::Sus2 => "sus2",
            Self::Sus4 => "sus4",
            Self::Dim => "dim",
            Self::Aug => "aug",
            Self::Six => "6",
            Self::Min6 => "m6",
            Self::Nine => "9",
            Self::Add9 => "add9",
            Self::Power => "5",
        }
    }

    pub fn intervals(self) -> &'static [u8] {
        match self {
            Self::Major => &[0, 4, 7],
            Self::Minor => &[0, 3, 7],
            Self::Seven => &[0, 4, 7, 10],
            Self::Maj7 => &[0, 4, 7, 11],
            Self::Min7 => &[0, 3, 7, 10],
            Self::Sus2 => &[0, 2, 7],
            Self::Sus4 => &[0, 5, 7],
            Self::Dim => &[0, 3, 6],
            Self::Aug => &[0, 4, 8],
            Self::Six => &[0, 4, 7, 9],
            Self::Min6 => &[0, 3, 7, 9],
            Self::Nine => &[0, 4, 7, 10, 2],
            Self::Add9 => &[0, 4, 7, 2],
            Self::Power => &[0, 7],
        }
    }

    fn from_suffix(raw: &str) -> Self {
        let q = raw.trim();
        match q {
            "" => return Self::Major,
            "m" | "min" | "-" => return Self::Minor,
            "maj7" | "M7" | "Δ7" | "Maj7" => return Self::Maj7,
            "m7" | "min7" | "-7" => return Self::Min7,
            "7" => return Self::Seven,
            "sus2" => return Self::Sus2,
            "sus4" | "sus" => return Self::Sus4,
            "dim" | "dim7" | "°" | "o" => return Self::Dim,
            "aug" | "+" => return Self::Aug,
            "6" => return Self::Six,
            "m6" | "min6" => return Self::Min6,
            "9" => return Self::Nine,
            "add9" => return Self::Add9,
            "5" => return Self::Power,
            _ => {}
        }
        if q.starts_with("m7") {
            Self::Min7
        } else if q.starts_with("maj") {
            Self::Maj7
        } else if q.starts_with('m') {
            Self::Minor
        } else if q.starts_with("dim") {
            Self::Dim
        } else if q.starts_with("aug") {
            Self::Aug
        } else if q.starts_with("sus2") {
            Self::Sus2
        } else if q.starts_with("sus4") {
            Self::Sus4
        } else if q.contains('9') {
            if q.starts_with('m') {
                Self::Min7
            } else {
                Self::Nine
            }
        } else if q.contains('7') {
            if q.starts_with('m') {
                Self::Min7
            } else {
                Self::Seven
            }
        } else {
            Self::Major
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ChordTone {
    pub root: u8,
    pub quality: ChordQuality,
    pub bass: Option<u8>,
}

pub const SHARP_NAMES: [&str; 12] = [
    "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B",
];
pub const FLAT_NAMES: [&str; 12] = [
    "C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B",
];

fn base_note(name: &str) -> Option<u8> {
    let upper = name.to_ascii_uppercase();
    SHARP_NAMES
        .iter()
        .position(|n| n.to_ascii_uppercase() == upper)
        .or_else(|| FLAT_NAMES.iter().position(|n| n.to_ascii_uppercase() == upper))
        .map(|i| i as u8)
        .or_else(|| match upper.as_str() {
            "B#" => Some(0),
            "E#" => Some(5),
            "CB" => Some(11),
            "FB" => Some(4),
            _ => None,
        })
}

pub fn note_index(name: &str) -> Option<u8> {
    base_note(name.trim())
}

pub fn note_name(index: i32, prefer_flat: bool) -> String {
    let i = ((index % 12) + 12) % 12;
    if prefer_flat {
        FLAT_NAMES[i as usize].to_string()
    } else {
        SHARP_NAMES[i as usize].to_string()
    }
}

pub fn parse(raw: &str) -> Option<ChordTone> {
    let s = raw
        .trim()
        .replace('♯', "#")
        .replace('♭', "b");
    if s.is_empty() || s == "N.C." || s == "NC" || s == "-" {
        return None;
    }
    let mut parts = s.splitn(2, '/');
    let main = parts.next().unwrap_or("");
    let bass = parts.next().and_then(note_index);

    let mut chars = main.chars();
    let letter = chars.next()?.to_ascii_uppercase();
    if !('A'..='G').contains(&letter) {
        return None;
    }
    let mut rest = chars.as_str();
    let accidental = if rest.starts_with('#') || rest.starts_with('b') {
        let a = &rest[..1];
        rest = &rest[1..];
        a
    } else {
        ""
    };
    let root = note_index(&format!("{letter}{accidental}"))?;
    let quality = ChordQuality::from_suffix(rest);
    Some(ChordTone {
        root,
        quality,
        bass,
    })
}

pub fn transpose(tone: ChordTone, semitones: i32) -> ChordTone {
    let step = ((semitones % 12) + 12) % 12;
    if step == 0 {
        return tone;
    }
    let step = step as u8;
    ChordTone {
        root: (tone.root + step) % 12,
        bass: tone.bass.map(|b| (b + step) % 12),
        ..tone
    }
}

pub fn display_name(tone: ChordTone, prefer_flat: bool) -> String {
    let mut out = note_name(tone.root as i32, prefer_flat) + tone.quality.label();
    if let Some(bass) = tone.bass {
        out.push('/');
        out.push_str(&note_name(bass as i32, prefer_flat));
    }
    out
}

pub fn simplify(tone: ChordTone) -> ChordTone {
    let quality = match tone.quality {
        ChordQuality::Major
        | ChordQuality::Minor
        | ChordQuality::Sus2
        | ChordQuality::Sus4
        | ChordQuality::Power => tone.quality,
        ChordQuality::Seven
        | ChordQuality::Maj7
        | ChordQuality::Six
        | ChordQuality::Nine
        | ChordQuality::Add9
        | ChordQuality::Aug => ChordQuality::Major,
        ChordQuality::Min7 | ChordQuality::Min6 => ChordQuality::Minor,
        ChordQuality::Dim => ChordQuality::Minor,
    };
    ChordTone {
        quality,
        bass: None,
        ..tone
    }
}

pub fn prefer_flat_for_key(root: i32, transpose_semitones: i32) -> bool {
    let key = ((root + transpose_semitones) % 12 + 12) % 12;
    matches!(key, 1 | 3 | 5 | 8 | 10)
}

pub fn pitch_classes(tone: ChordTone) -> [bool; 12] {
    let mut out = [false; 12];
    for interval in tone.quality.intervals() {
        out[((tone.root + interval) % 12) as usize] = true;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_roots_qualities_and_slash_bass() {
        let tone = parse("F#m7/A").unwrap();
        assert_eq!(tone.root, 6);
        assert_eq!(tone.quality, ChordQuality::Min7);
        assert_eq!(tone.bass, Some(9));
        assert_eq!(parse("N.C."), None);
        assert_eq!(parse(""), None);
    }

    #[test]
    fn transposes_and_names_with_flats_when_the_key_asks() {
        let tone = parse("C").unwrap();
        let up = transpose(tone, 3);
        assert_eq!(display_name(up, prefer_flat_for_key(0, 3)), "Eb");
        assert_eq!(display_name(up, false), "D#");
    }

    #[test]
    fn simplifies_extended_chords() {
        assert_eq!(simplify(parse("Cmaj7").unwrap()).quality, ChordQuality::Major);
        assert_eq!(simplify(parse("Am7").unwrap()).quality, ChordQuality::Minor);
        assert_eq!(simplify(parse("C/E").unwrap()).bass, None);
    }

    #[test]
    fn pitch_classes_follow_the_quality() {
        let c = pitch_classes(parse("C").unwrap());
        assert!(c[0] && c[4] && c[7]);
        assert_eq!(c.iter().filter(|v| **v).count(), 3);
        let am = pitch_classes(parse("Am").unwrap());
        assert!(am[9] && am[0] && am[4]);
    }

    #[test]
    fn note_index_accepts_enharmonics_and_case() {
        assert_eq!(note_index("c#"), Some(1));
        assert_eq!(note_index("Db"), Some(1));
        assert_eq!(note_index("B#"), Some(0));
        assert_eq!(note_index("H"), None);
    }
}
