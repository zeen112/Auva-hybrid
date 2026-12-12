//! Pure logical state for the bounded context part of a playback queue.
//!
//! Port of the Kotlin `QueueWindow`: a permutation of canonical indices, a
//! cursor, repeat-all cycle planning and materialization exclusions, with no
//! player or media types. Kotlin's `Random(seed)` shuffle is replaced by a
//! deterministic SplitMix64 Fisher-Yates, so a seed still means one order.

use std::collections::{BTreeMap, HashSet};

pub const WINDOW_AHEAD: usize = 25;
pub const WINDOW_LOW_WATER: usize = 12;
pub const LOW_WATER: usize = WINDOW_LOW_WATER;
pub const DEFAULT_SHUFFLE_SEED: i64 = 0x4D59535155455545;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct QueueWindowEntry {
    pub canonical_index: usize,
    pub cycle_id: i64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct QueueWindowCycleSnapshot {
    pub cycle_id: i64,
    pub order: Vec<usize>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct QueueWindowSnapshot {
    pub canonical_size: usize,
    pub order: Vec<usize>,
    pub cursor: isize,
    pub current_canonical_index: Option<usize>,
    pub shuffle_enabled: bool,
    pub shuffle_seed: i64,
    pub cycle_id: i64,
    pub consumed_this_cycle: Vec<usize>,
    pub last_cycle_final_canonical_index: Option<usize>,
    pub planned_cycles: Vec<QueueWindowCycleSnapshot>,
    pub excluded_entries: Vec<QueueWindowEntry>,
}

/// SplitMix64, then Fisher-Yates. Deterministic for a seed, independent of
/// Kotlin's own `Random` sequence.
fn shuffle(items: &mut [usize], seed: i64) {
    let mut state = seed as u64;
    let len = items.len();
    for i in (1..len).rev() {
        state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = state;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^= z >> 31;
        let j = (z % (i as u64 + 1)) as usize;
        items.swap(i, j);
    }
}

#[derive(Clone, Debug)]
pub struct QueueWindow {
    canonical_count: usize,
    seed: i64,
    order: Vec<usize>,
    inverse: Vec<isize>,
    cursor: isize,
    current: Option<usize>,
    shuffled: bool,
    cycle_id: i64,
    consumed: Vec<usize>,
    consumed_set: HashSet<usize>,
    last_cycle_final: Option<usize>,
    planned: BTreeMap<i64, Vec<usize>>,
    excluded: Vec<QueueWindowEntry>,
    excluded_set: HashSet<QueueWindowEntry>,
}

impl QueueWindow {
    pub fn new(canonical_size: usize, shuffle_seed: i64) -> Self {
        Self {
            canonical_count: canonical_size,
            seed: shuffle_seed,
            order: (0..canonical_size).collect(),
            inverse: (0..canonical_size).map(|i| i as isize).collect(),
            cursor: -1,
            current: None,
            shuffled: false,
            cycle_id: 0,
            consumed: Vec::new(),
            consumed_set: HashSet::new(),
            last_cycle_final: None,
            planned: BTreeMap::new(),
            excluded: Vec::new(),
            excluded_set: HashSet::new(),
        }
    }

    pub fn start_at_size(
        canonical_size: usize,
        canonical_index: usize,
        shuffle: bool,
        shuffle_seed: i64,
    ) -> Self {
        let mut window = Self::new(canonical_size, shuffle_seed);
        window.start_at(canonical_index, shuffle);
        window
    }

    pub fn canonical_size(&self) -> usize {
        self.canonical_count
    }

    pub fn order(&self) -> &[usize] {
        &self.order
    }

    pub fn pos_of(&self) -> &[isize] {
        &self.inverse
    }

    pub fn cursor(&self) -> isize {
        self.cursor
    }

    pub fn current_canonical_index(&self) -> Option<usize> {
        self.current
    }

    pub fn cycle_id(&self) -> i64 {
        self.cycle_id
    }

    pub fn shuffle_seed(&self) -> i64 {
        self.seed
    }

    pub fn is_shuffle_enabled(&self) -> bool {
        self.shuffled
    }

    pub fn consumed_this_cycle(&self) -> &[usize] {
        &self.consumed
    }

    pub fn current(&self) -> Option<QueueWindowEntry> {
        self.current.map(|index| QueueWindowEntry {
            canonical_index: index,
            cycle_id: self.cycle_id,
        })
    }

    /// Start (or restart) the logical context at a canonical item. Shuffle off
    /// keeps canonical order and puts the cursor on it; shuffle on pins it at
    /// position zero and deterministically permutes the rest.
    pub fn start_at(&mut self, canonical_index: usize, shuffle: bool) {
        assert!(
            canonical_index < self.canonical_count,
            "canonicalIndex {canonical_index} is outside 0 until {}",
            self.canonical_count
        );
        self.shuffled = shuffle;
        self.cycle_id = 0;
        self.current = Some(canonical_index);
        self.consumed.clear();
        self.consumed_set.clear();
        self.last_cycle_final = None;
        self.planned.clear();
        self.excluded.clear();
        self.excluded_set.clear();
        self.order = if shuffle {
            self.shuffled_order_anchored_at(canonical_index, self.cycle_id)
        } else {
            (0..self.canonical_count).collect()
        };
        self.rebuild_inverse();
        self.cursor = self.inverse[canonical_index];
        self.consume(canonical_index);
    }

    pub fn extend_to(&mut self, new_canonical_size: usize) {
        assert!(
            new_canonical_size >= self.canonical_count,
            "cannot shrink a QueueWindow from {} to {new_canonical_size}",
            self.canonical_count
        );
        if new_canonical_size == self.canonical_count {
            return;
        }
        let first_new = self.canonical_count;
        self.canonical_count = new_canonical_size;
        let fresh = self.fresh_order(first_new, self.cycle_id);
        self.order.extend(fresh);
        let cycles: Vec<i64> = self.planned.keys().copied().collect();
        for cycle in cycles {
            let fresh = self.fresh_order(first_new, cycle);
            if let Some(entry) = self.planned.get_mut(&cycle) {
                entry.extend(fresh);
            }
        }
        self.rebuild_inverse();
    }

    /// A raw logical slice from an order position, optionally crossing into
    /// planned cycles. Cursor and cycle state never change.
    pub fn slice(&self, from_pos: usize, count: usize, repeat_all: bool) -> Vec<QueueWindowEntry> {
        assert!(
            from_pos <= self.order.len(),
            "fromPos {from_pos} is outside 0..{}",
            self.order.len()
        );
        if count == 0 || self.order.is_empty() {
            return Vec::new();
        }
        let mut result = Vec::with_capacity(count);
        let mut cycle = self.cycle_id;
        let mut order_for_cycle = self.order.clone();
        let mut position = from_pos;
        while result.len() < count && !order_for_cycle.is_empty() {
            if position == order_for_cycle.len() {
                if !repeat_all {
                    break;
                }
                cycle = Self::following_cycle_id(cycle);
                order_for_cycle = self.planned_order(cycle);
                position = 0;
                continue;
            }
            result.push(QueueWindowEntry {
                canonical_index: order_for_cycle[position],
                cycle_id: cycle,
            });
            position += 1;
        }
        result
    }

    /// Upcoming entries, excluding the current item and bounded to
    /// [`WINDOW_AHEAD`].
    pub fn upcoming(&self, count: usize, repeat_all: bool) -> Vec<QueueWindowEntry> {
        let bounded = count.min(WINDOW_AHEAD);
        if bounded == 0 || self.current.is_none() || self.order.is_empty() {
            return Vec::new();
        }
        let mut result = Vec::with_capacity(bounded);
        let mut cycle = self.cycle_id;
        let mut order_for_cycle = self.order.clone();
        let mut position = self.cursor + 1;
        while result.len() < bounded && !order_for_cycle.is_empty() {
            while position < order_for_cycle.len() as isize && result.len() < bounded {
                let canonical = order_for_cycle[position as usize];
                let entry = QueueWindowEntry {
                    canonical_index: canonical,
                    cycle_id: cycle,
                };
                if !self.excluded_set.contains(&entry)
                    && (cycle != self.cycle_id
                        || !self.shuffled
                        || !self.consumed_set.contains(&canonical))
                {
                    result.push(entry);
                }
                position += 1;
            }
            if result.len() >= bounded || !repeat_all {
                break;
            }
            cycle = Self::following_cycle_id(cycle);
            order_for_cycle = self.planned_order(cycle);
            position = 0;
        }
        result
    }

    pub fn upcoming_context(&self, count: usize, repeat_all: bool) -> Vec<QueueWindowEntry> {
        self.upcoming(count, repeat_all)
    }

    pub fn upcoming_count(&self, repeat_all: bool) -> usize {
        self.upcoming(WINDOW_AHEAD, repeat_all).len()
    }

    /// Exclude an upcoming occurrence from materialization, not from logical
    /// traversal or history.
    pub fn exclude(&mut self, entry: QueueWindowEntry) -> bool {
        if self.current.is_none() || entry.canonical_index >= self.canonical_count {
            return false;
        }
        if entry.cycle_id < self.cycle_id {
            return false;
        }
        if self.excluded_set.contains(&entry) {
            return true;
        }
        if entry.cycle_id == self.cycle_id {
            if self.inverse[entry.canonical_index] <= self.cursor {
                return false;
            }
            if self.shuffled && self.consumed_set.contains(&entry.canonical_index) {
                return false;
            }
        } else if !self.planned.contains_key(&entry.cycle_id) {
            return false;
        }
        self.excluded.push(entry);
        self.excluded_set.insert(entry);
        true
    }

    /// Automatic forward traversal: in shuffle mode it scans for the next
    /// unconsumed item, and at a repeat-all boundary it commits a fresh cycle.
    pub fn advance_automatically(&mut self, repeat_all: bool) -> Option<QueueWindowEntry> {
        if self.current.is_none() || self.order.is_empty() {
            return None;
        }
        if self.order.is_empty() {
            return None;
        }
        if self.shuffled {
            let mut position = self.cursor + 1;
            while position < self.order.len() as isize {
                let candidate = self.order[position as usize];
                if !self.consumed_set.contains(&candidate) {
                    return Some(self.move_within_cycle(position));
                }
                position += 1;
            }
        } else if self.cursor + 1 < self.order.len() as isize {
            return Some(self.move_within_cycle(self.cursor + 1));
        }
        if !repeat_all {
            return None;
        }
        Some(self.transition_to_next_cycle())
    }

    pub fn advance(&mut self, repeat_all: bool) -> Option<QueueWindowEntry> {
        self.advance_automatically(repeat_all)
    }

    pub fn next_automatic(&mut self, repeat_all: bool) -> Option<QueueWindowEntry> {
        self.advance_automatically(repeat_all)
    }

    /// Explicit Next: follows the stable logical order even when the target
    /// was consumed; an explicit request is allowed to replay.
    pub fn next(&mut self, repeat_all: bool) -> Option<QueueWindowEntry> {
        if self.current.is_none() || self.order.is_empty() {
            return None;
        }
        let next_position = self.cursor + 1;
        if next_position < self.order.len() as isize {
            return Some(self.move_within_cycle(next_position));
        }
        if !repeat_all {
            return None;
        }
        Some(self.transition_to_next_cycle())
    }

    /// Explicit Previous. A bounded window does not synthesize a cycle.
    pub fn previous(&mut self) -> Option<QueueWindowEntry> {
        if self.current.is_none() || self.cursor <= 0 {
            return None;
        }
        Some(self.move_within_cycle(self.cursor - 1))
    }

    pub fn jump_to(&mut self, canonical_index: usize) -> QueueWindowEntry {
        assert!(
            canonical_index < self.canonical_count,
            "canonicalIndex {canonical_index} is outside 0 until {}",
            self.canonical_count
        );
        assert!(self.current.is_some(), "startAt must be called before jumpTo");
        let position = self.inverse[canonical_index];
        assert!(position >= 0, "canonical index {canonical_index} is absent");
        self.move_within_cycle(position)
    }

    pub fn seek_to(&mut self, canonical_index: usize) -> QueueWindowEntry {
        self.jump_to(canonical_index)
    }

    /// Rebuild the order while pinning the current item. Turning shuffle off
    /// restores canonical order; turning it on keeps this cycle's consumed
    /// state. `shuffle_seed` replaces the root seed when shuffle turns on.
    pub fn set_shuffle(&mut self, enabled: bool, shuffle_seed: Option<i64>) {
        if enabled == self.shuffled {
            return;
        }
        self.shuffled = enabled;
        if enabled {
            if let Some(seed) = shuffle_seed {
                self.seed = seed;
            }
        }
        self.planned.clear();
        let Some(current) = self.current else {
            self.order = (0..self.canonical_count).collect();
            self.rebuild_inverse();
            return;
        };
        self.order = if enabled {
            self.shuffled_order_anchored_at(current, self.cycle_id)
        } else {
            (0..self.canonical_count).collect()
        };
        self.rebuild_inverse();
        self.cursor = self.inverse[current];
        self.consume(current);
    }

    pub fn toggle_shuffle(&mut self) {
        let enabled = !self.shuffled;
        self.set_shuffle(enabled, None);
    }

    /// Commit a previously planned entry. Same-cycle commits are seeks; a
    /// next-cycle entry commits exactly one planned repeat-all transition.
    pub fn commit(&mut self, entry: QueueWindowEntry) -> bool {
        if self.current.is_none() || entry.canonical_index >= self.canonical_count {
            return false;
        }
        if entry.cycle_id == self.cycle_id {
            let position = self.inverse[entry.canonical_index];
            if position < 0 {
                return false;
            }
            self.move_within_cycle(position);
            return true;
        }
        if self.cycle_id == i64::MAX || entry.cycle_id != self.cycle_id + 1 {
            return false;
        }
        let next_order = self.planned_order(entry.cycle_id);
        let Some(position) = next_order.iter().position(|v| *v == entry.canonical_index) else {
            return false;
        };
        self.select_planned_cycle(entry.cycle_id, next_order, position as isize);
        true
    }

    pub fn snapshot(&self) -> QueueWindowSnapshot {
        QueueWindowSnapshot {
            canonical_size: self.canonical_count,
            order: self.order.clone(),
            cursor: self.cursor,
            current_canonical_index: self.current,
            shuffle_enabled: self.shuffled,
            shuffle_seed: self.seed,
            cycle_id: self.cycle_id,
            consumed_this_cycle: self.consumed.clone(),
            last_cycle_final_canonical_index: self.last_cycle_final,
            planned_cycles: self
                .planned
                .iter()
                .map(|(cycle, order)| QueueWindowCycleSnapshot {
                    cycle_id: *cycle,
                    order: order.clone(),
                })
                .collect(),
            excluded_entries: self.excluded.clone(),
        }
    }

    pub fn restore(snapshot: &QueueWindowSnapshot) -> Self {
        assert!(
            snapshot.order.len() == snapshot.canonical_size,
            "snapshot order must contain every canonical index exactly once"
        );
        assert!(snapshot.cycle_id >= 0, "cycleId must be non-negative");
        assert!(
            snapshot.cursor >= -1 && snapshot.cursor < snapshot.canonical_size as isize,
            "snapshot cursor is outside the canonical range"
        );
        let mut restored = Self::new(snapshot.canonical_size, snapshot.shuffle_seed);
        restored.order = snapshot.order.clone();
        restored.validate_permutation();
        restored.rebuild_inverse();
        restored.cursor = snapshot.cursor;
        restored.current = snapshot.current_canonical_index;
        restored.shuffled = snapshot.shuffle_enabled;
        restored.cycle_id = snapshot.cycle_id;
        restored.last_cycle_final = snapshot.last_cycle_final_canonical_index;
        for index in &snapshot.consumed_this_cycle {
            restored.consume(*index);
        }
        assert!(
            (restored.cursor == -1) == restored.current.is_none(),
            "snapshot cursor and current item disagree"
        );
        if let Some(current) = restored.current {
            assert!(
                (restored.cursor as usize) < restored.order.len(),
                "started snapshots need a valid cursor"
            );
            assert!(
                restored.order[restored.cursor as usize] == current,
                "snapshot cursor does not point at currentCanonicalIndex"
            );
            assert!(
                restored.consumed_set.contains(&current),
                "the current item must be consumed in its active cycle"
            );
        }
        assert!(
            snapshot.consumed_this_cycle.len() == restored.consumed.len(),
            "snapshot consumed state contains duplicate indices"
        );
        assert!(
            restored.shuffled
                || restored
                    .order
                    .iter()
                    .enumerate()
                    .all(|(i, v)| i == *v),
            "shuffle-off snapshots must use canonical order"
        );
        if restored.shuffled {
            assert!(
                (0..restored.cursor).all(|i| restored
                    .consumed_set
                    .contains(&restored.order[i as usize])),
                "shuffled snapshots cannot leave unconsumed tracks behind the cursor"
            );
        }
        let mut expected = snapshot.cycle_id;
        for planned in &snapshot.planned_cycles {
            assert!(
                expected < i64::MAX && planned.cycle_id == expected + 1,
                "planned cycles must be consecutive and follow the active cycle"
            );
            let mut permutation = planned.order.clone();
            assert!(
                permutation.len() == restored.canonical_count
                    && permutation.iter().all(|v| *v < restored.canonical_count),
                "planned cycle is not a permutation"
            );
            permutation.sort_unstable();
            permutation.dedup();
            assert!(
                permutation.len() == restored.canonical_count,
                "planned cycle contains duplicates"
            );
            restored
                .planned
                .insert(planned.cycle_id, planned.order.clone());
            expected = planned.cycle_id;
        }
        for entry in &snapshot.excluded_entries {
            assert!(
                entry.canonical_index < snapshot.canonical_size
                    && entry.cycle_id >= snapshot.cycle_id,
                "snapshot exclusions contain an invalid canonical index or past cycle"
            );
            if restored.excluded_set.insert(*entry) {
                restored.excluded.push(*entry);
            }
        }
        assert!(
            restored.excluded.len() == snapshot.excluded_entries.len(),
            "snapshot exclusions contain duplicate occurrences"
        );
        restored
    }

    fn consume(&mut self, index: usize) {
        if self.consumed_set.insert(index) {
            self.consumed.push(index);
        }
    }

    fn move_within_cycle(&mut self, position: isize) -> QueueWindowEntry {
        assert!(
            position >= 0 && (position as usize) < self.order.len(),
            "logical position {position} is outside the active order"
        );
        let previous_boundary = self.boundary_final();
        if self.shuffled && position > self.cursor {
            for skipped in (self.cursor + 1)..=position {
                let index = self.order[skipped as usize];
                self.consume(index);
            }
        }
        self.cursor = position;
        let index = self.order[position as usize];
        self.current = Some(index);
        self.consume(index);
        if self.boundary_final() != previous_boundary {
            self.planned.clear();
        }
        QueueWindowEntry {
            canonical_index: index,
            cycle_id: self.cycle_id,
        }
    }

    fn transition_to_next_cycle(&mut self) -> QueueWindowEntry {
        let next_cycle = Self::following_cycle_id(self.cycle_id);
        let next_order = self.planned_order(next_cycle);
        self.select_planned_cycle(next_cycle, next_order, 0);
        self.current().expect("cycle selected")
    }

    fn select_planned_cycle(&mut self, cycle: i64, permutation: Vec<usize>, position: isize) {
        self.last_cycle_final = self.current;
        self.cycle_id = cycle;
        self.excluded.retain(|entry| entry.cycle_id >= cycle);
        self.excluded_set = self.excluded.iter().copied().collect();
        self.order = permutation;
        self.planned.remove(&cycle);
        self.rebuild_inverse();
        self.cursor = position;
        self.current = Some(self.order[position as usize]);
        self.consumed.clear();
        self.consumed_set.clear();
        for p in 0..=position {
            let index = self.order[p as usize];
            self.consume(index);
        }
    }

    fn planned_order(&self, cycle: i64) -> Vec<usize> {
        if let Some(order) = self.planned.get(&cycle) {
            return order.clone();
        }
        let previous_cycle = cycle - 1;
        let previous_final = if previous_cycle == self.cycle_id {
            self.boundary_final()
        } else {
            self.planned_order(previous_cycle).last().copied()
        };
        self.order_for_cycle(cycle, previous_final)
    }

    fn boundary_final(&self) -> Option<usize> {
        let mut position = self.order.len() as isize - 1;
        while position > self.cursor {
            let canonical = self.order[position as usize];
            if !self.shuffled || !self.consumed_set.contains(&canonical) {
                return Some(canonical);
            }
            position -= 1;
        }
        self.current
    }

    fn following_cycle_id(cycle: i64) -> i64 {
        assert!(cycle < i64::MAX, "cycleId exhausted");
        cycle + 1
    }

    fn fresh_order(&self, first_new: usize, cycle: i64) -> Vec<usize> {
        let mut fresh: Vec<usize> = (first_new..self.canonical_count).collect();
        if self.shuffled && self.current.is_some() {
            shuffle(&mut fresh, self.seed_for_extension(cycle, first_new));
        }
        fresh
    }

    fn shuffled_order_anchored_at(&self, anchor: usize, cycle: i64) -> Vec<usize> {
        let mut rest: Vec<usize> = (0..self.canonical_count).filter(|v| *v != anchor).collect();
        shuffle(&mut rest, self.seed_for_cycle(cycle));
        let mut order = Vec::with_capacity(rest.len() + 1);
        order.push(anchor);
        order.extend(rest);
        order
    }

    fn order_for_cycle(&self, cycle: i64, previous_final: Option<usize>) -> Vec<usize> {
        if !self.shuffled {
            return (0..self.canonical_count).collect();
        }
        let mut result: Vec<usize> = (0..self.canonical_count).collect();
        shuffle(&mut result, self.seed_for_cycle(cycle));
        if result.len() >= 2 {
            if let Some(previous) = previous_final {
                if result.first() == Some(&previous) {
                    if let Some(swap_with) = result.iter().position(|v| *v != previous) {
                        result.swap(0, swap_with);
                    }
                }
            }
        }
        result
    }

    fn seed_for_cycle(&self, cycle: i64) -> i64 {
        self.seed ^ cycle.wrapping_mul(-7_046_029_254_386_353_131)
    }

    fn seed_for_extension(&self, cycle: i64, first_new: usize) -> i64 {
        self.seed
            ^ cycle.wrapping_mul(-3_335_678_366_873_096_957)
            ^ self.canonical_count as i64
            ^ ((first_new as i64) << 32)
    }

    fn rebuild_inverse(&mut self) {
        self.inverse = vec![-1; self.canonical_count];
        self.validate_permutation();
        for (position, canonical) in self.order.iter().enumerate() {
            self.inverse[*canonical] = position as isize;
        }
    }

    fn validate_permutation(&self) {
        assert!(
            self.order.len() == self.canonical_count,
            "logical order size {} does not match canonical size {}",
            self.order.len(),
            self.canonical_count
        );
        let mut seen = vec![false; self.canonical_count];
        for canonical in &self.order {
            assert!(*canonical < self.canonical_count, "invalid canonical index {canonical}");
            assert!(!seen[*canonical], "logical order contains duplicate canonical index {canonical}");
            seen[*canonical] = true;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ids(values: &[usize]) -> Vec<usize> {
        values.to_vec()
    }

    #[test]
    fn start_at_puts_the_cursor_on_the_item() {
        let mut window = QueueWindow::new(5, 7);
        window.start_at(3, false);
        assert_eq!(window.cursor(), 3);
        assert_eq!(window.current_canonical_index(), Some(3));
        assert_eq!(window.order(), &ids(&[0, 1, 2, 3, 4])[..]);
        assert_eq!(window.consumed_this_cycle(), &[3]);
    }

    #[test]
    fn upcoming_is_bounded_and_starts_after_the_cursor() {
        let mut window = QueueWindow::new(40, 7);
        window.start_at(0, false);
        let ahead = window.upcoming(100, false);
        assert_eq!(ahead.len(), WINDOW_AHEAD);
        assert_eq!(ahead[0].canonical_index, 1);
        assert_eq!(ahead[0].cycle_id, 0);
    }

    #[test]
    fn repeat_all_moves_into_a_planned_cycle() {
        let mut window = QueueWindow::new(3, 7);
        window.start_at(2, false);
        assert!(window.next(false).is_none());
        let crossed = window.next(true).unwrap();
        assert_eq!(crossed.cycle_id, 1);
        assert_eq!(crossed.canonical_index, 0);
        assert_eq!(window.cycle_id(), 1);
    }

    #[test]
    fn shuffle_is_deterministic_and_pins_the_anchor() {
        let mut a = QueueWindow::new(12, 42);
        a.start_at(5, true);
        let mut b = QueueWindow::new(12, 42);
        b.start_at(5, true);
        assert_eq!(a.order(), b.order());
        assert_eq!(a.order()[0], 5);
        let mut c = QueueWindow::new(12, 43);
        c.start_at(5, true);
        assert_ne!(a.order(), c.order());
    }

    #[test]
    fn excluding_an_upcoming_entry_hides_it_from_materialization() {
        let mut window = QueueWindow::new(6, 7);
        window.start_at(0, false);
        let next = window.upcoming(1, false)[0];
        assert!(window.exclude(next));
        let after = window.upcoming(1, false);
        assert_ne!(after[0], next);
        assert!(window.exclude(next), "already excluded is still valid");
    }

    #[test]
    fn snapshot_round_trips() {
        let mut window = QueueWindow::new(8, 99);
        window.start_at(2, true);
        window.advance_automatically(false);
        let snapshot = window.snapshot();
        let restored = QueueWindow::restore(&snapshot);
        assert_eq!(restored.order(), window.order());
        assert_eq!(restored.cursor(), window.cursor());
        assert_eq!(restored.current(), window.current());
        assert_eq!(restored.snapshot(), snapshot);
    }

    #[test]
    fn extending_appends_without_reordering_the_old_prefix() {
        let mut window = QueueWindow::new(4, 7);
        window.start_at(1, false);
        let before = window.order().to_vec();
        window.extend_to(7);
        assert_eq!(&window.order()[..4], &before[..]);
        assert_eq!(window.order().len(), 7);
        assert_eq!(window.canonical_size(), 7);
    }

    #[test]
    fn previous_and_jump_follow_the_order() {
        let mut window = QueueWindow::new(5, 7);
        window.start_at(1, false);
        assert_eq!(window.next(false).unwrap().canonical_index, 2);
        assert_eq!(window.previous().unwrap().canonical_index, 1);
        assert_eq!(window.jump_to(4).canonical_index, 4);
    }

    #[test]
    fn turning_shuffle_off_restores_canonical_order_at_the_current_item() {
        let mut window = QueueWindow::new(9, 7);
        window.start_at(4, true);
        window.jump_to(7);
        window.set_shuffle(false, None);
        assert_eq!(window.order(), &ids(&(0..9).collect::<Vec<_>>())[..]);
        assert_eq!(window.current_canonical_index(), Some(7));
        assert_eq!(window.cursor(), 7);
    }
}
