//! Gluing provider-timed runs into words, keeping their syllables.
//!
//! Port of the Kotlin `SyllableRuns`: every format that times syllables marks
//! word boundaries the same way, by leaving the space out.

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TimedRun {
    pub start_ms: i64,
    pub end_ms: i64,
    pub raw: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LyricSyllable {
    pub start_ms: i64,
    pub end_ms: i64,
    pub start_char: usize,
    pub end_char: usize,
}

impl LyricSyllable {
    /// In order, end to end, covering the whole of a `length`-character word.
    /// Empty when there is nothing to split.
    pub fn normalized(parts: &[LyricSyllable], length: usize) -> Vec<LyricSyllable> {
        let mut usable: Vec<LyricSyllable> = parts
            .iter()
            .filter(|p| p.end_char > p.start_char && p.start_char < length)
            .cloned()
            .collect();
        usable.sort_by_key(|p| p.start_char);
        if usable.len() < 2 {
            return Vec::new();
        }
        usable
            .iter()
            .enumerate()
            .map(|(index, part)| LyricSyllable {
                start_ms: part.start_ms,
                end_ms: part.start_ms.max(part.end_ms),
                start_char: if index == 0 { 0 } else { part.start_char },
                end_char: usable.get(index + 1).map(|next| next.start_char).unwrap_or(length),
            })
            .collect()
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LyricWord {
    pub start_ms: i64,
    pub end_ms: i64,
    pub text: String,
    pub syllables: Vec<LyricSyllable>,
}

/// Glues `runs` into words, each keeping its runs as syllables.
pub fn words_from_runs(runs: &[TimedRun], spacing_is_explicit: bool) -> Vec<LyricWord> {
    let glue = spacing_is_explicit
        || runs
            .iter()
            .any(|run| run.raw.chars().any(char::is_whitespace));

    let mut words: Vec<LyricWord> = Vec::new();
    let mut current = String::new();
    let mut parts: Vec<LyricSyllable> = Vec::new();
    let mut start = 0i64;
    let mut end = 0i64;

    fn flush(
        words: &mut Vec<LyricWord>,
        current: &mut String,
        parts: &mut Vec<LyricSyllable>,
        start: i64,
        end: i64,
    ) {
        if !current.is_empty() {
            let length = current.encode_utf16().count();
            words.push(LyricWord {
                start_ms: start,
                end_ms: start.max(end),
                text: current.clone(),
                syllables: LyricSyllable::normalized(parts, length),
            });
        }
        current.clear();
        parts.clear();
    }

    for run in runs {
        let content = run.raw.trim();
        if content.is_empty() {
            flush(&mut words, &mut current, &mut parts, start, end);
            continue;
        }
        let joins = glue
            && !current.is_empty()
            && !run.raw.chars().next().map(char::is_whitespace).unwrap_or(false)
            && !current.chars().last().map(is_unspaced_script).unwrap_or(false)
            && !content.chars().next().map(is_unspaced_script).unwrap_or(false);
        if !joins {
            flush(&mut words, &mut current, &mut parts, start, end);
        }
        if current.is_empty() {
            start = run.start_ms;
            end = run.start_ms;
        }
        let from = current.encode_utf16().count();
        current.push_str(content);
        let run_end = run.start_ms.max(run.end_ms);
        parts.push(LyricSyllable {
            start_ms: run.start_ms,
            end_ms: run_end,
            start_char: from,
            end_char: current.encode_utf16().count(),
        });
        end = end.max(run_end);
        if !glue || run.raw.chars().last().map(char::is_whitespace).unwrap_or(false) {
            flush(&mut words, &mut current, &mut parts, start, end);
        }
    }
    flush(&mut words, &mut current, &mut parts, start, end);
    words
}

/// Scripts written without spaces between words.
fn is_unspaced_script(c: char) -> bool {
    matches!(c,
        '\u{3400}'..='\u{9FFF}'
        | '\u{3040}'..='\u{30FF}'
        | '\u{3000}'..='\u{303F}'
        | '\u{FF00}'..='\u{FFEF}'
        | '\u{0E00}'..='\u{0E7F}')
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(start: i64, end: i64, raw: &str) -> TimedRun {
        TimedRun {
            start_ms: start,
            end_ms: end,
            raw: raw.to_string(),
        }
    }

    #[test]
    fn a_plain_run_becomes_one_word() {
        let words = words_from_runs(&[run(0, 500, "hello ")], false);
        assert_eq!(words.len(), 1);
        assert_eq!(words[0].text, "hello");
        assert_eq!(words[0].start_ms, 0);
        assert_eq!(words[0].end_ms, 500);
        assert!(words[0].syllables.is_empty());
    }

    #[test]
    fn unspaced_runs_glue_into_one_word_with_syllables() {
        let words = words_from_runs(&[run(0, 200, "e"), run(200, 600, "nough ")], false);
        assert_eq!(words.len(), 1);
        assert_eq!(words[0].text, "enough");
        assert_eq!(words[0].syllables.len(), 2);
        assert_eq!(words[0].syllables[0].start_char, 0);
        assert_eq!(words[0].syllables[1].end_char, 6);
    }

    #[test]
    fn han_runs_stay_separate_words() {
        let words = words_from_runs(&[run(0, 100, "春"), run(100, 200, "眠")], false);
        assert_eq!(words.len(), 2);
        assert_eq!(words[0].text, "春");
        assert_eq!(words[1].text, "眠");
    }

    #[test]
    fn explicit_spacing_is_believed_even_for_one_long_word() {
        let glued = words_from_runs(&[run(0, 100, "e"), run(100, 200, "nough")], true);
        assert_eq!(glued.len(), 1);
        assert_eq!(glued[0].text, "enough");
    }
}
