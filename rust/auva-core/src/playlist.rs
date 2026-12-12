//! Turning a playlist reorder into the fewest YouTube move requests.
//!
//! Port of the Kotlin `PlaylistOrder`: keep the longest run already in the
//! right relative order, then place the rest walking the target from its end.

use std::collections::HashSet;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PlaylistMove {
    pub set_video_id: String,
    pub before: Option<String>,
}

/// The moves that turn `current` into `target`, both as set-video-ids, fewest
/// first. Empty when nothing changed or the two lists are not the same entries.
pub fn playlist_moves(current: &[String], target: &[String]) -> Vec<PlaylistMove> {
    if current == target {
        return Vec::new();
    }
    let current_set: HashSet<&String> = current.iter().collect();
    let target_set: HashSet<&String> = target.iter().collect();
    if current.len() != target.len()
        || current_set != target_set
        || current_set.len() != current.len()
    {
        return Vec::new();
    }
    let position: std::collections::HashMap<&String, usize> = current
        .iter()
        .enumerate()
        .map(|(index, id)| (id, index))
        .collect();
    let values: Vec<i32> = target
        .iter()
        .map(|id| *position.get(id).expect("same entries") as i32)
        .collect();
    let stay: HashSet<&String> = longest_increasing_run(&values)
        .into_iter()
        .map(|index| &target[index])
        .collect();

    let mut moves = Vec::new();
    for index in (0..target.len()).rev() {
        let id = &target[index];
        if stay.contains(id) {
            continue;
        }
        moves.push(PlaylistMove {
            set_video_id: id.clone(),
            before: target.get(index + 1).cloned(),
        });
    }
    moves
}

/// Indices into `values` of one longest strictly increasing subsequence.
fn longest_increasing_run(values: &[i32]) -> Vec<usize> {
    if values.is_empty() {
        return Vec::new();
    }
    let n = values.len();
    let mut tails = vec![0usize; n];
    let mut previous = vec![-1isize; n];
    let mut length = 0usize;
    for i in 0..n {
        let mut low = 0usize;
        let mut high = length;
        while low < high {
            let mid = (low + high) / 2;
            if values[tails[mid]] < values[i] {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        if low > 0 {
            previous[i] = tails[low - 1] as isize;
        }
        tails[low] = i;
        if low == length {
            length += 1;
        }
    }
    let mut run = Vec::with_capacity(length);
    let mut at: isize = if length == 0 { -1 } else { tails[length - 1] as isize };
    while at >= 0 {
        run.push(at as usize);
        at = previous[at as usize];
    }
    run.reverse();
    run
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ids(raw: &[&str]) -> Vec<String> {
        raw.iter().map(|s| s.to_string()).collect()
    }

    #[test]
    fn no_moves_when_nothing_changed() {
        let a = ids(&["a", "b", "c"]);
        assert!(playlist_moves(&a, &a).is_empty());
    }

    #[test]
    fn one_dragged_track_is_one_request() {
        let current = ids(&["a", "b", "c", "d"]);
        let target = ids(&["b", "c", "a", "d"]);
        let moves = playlist_moves(&current, &target);
        assert_eq!(
            moves,
            vec![PlaylistMove {
                set_video_id: "a".into(),
                before: Some("d".into())
            }]
        );
    }

    #[test]
    fn refuses_lists_that_are_not_the_same_entries() {
        let current = ids(&["a", "b"]);
        assert!(playlist_moves(&current, &ids(&["a", "c"])).is_empty());
        assert!(playlist_moves(&current, &ids(&["a"])).is_empty());
        assert!(playlist_moves(&ids(&["a", "a"]), &ids(&["a", "b"])).is_empty());
    }

    #[test]
    fn longest_run_is_strictly_increasing() {
        assert_eq!(longest_increasing_run(&[3, 1, 2, 0, 4]), vec![1, 2, 4]);
        assert_eq!(longest_increasing_run(&[5, 4, 3]), vec![2]);
        assert!(longest_increasing_run(&[]).is_empty());
    }
}
