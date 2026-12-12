//! The lyric playhead: a clock that runs on its own frames and is *steered* by
//! the player's readings rather than set by them.
//!
//! Port of the Kotlin `LyricClock`, which has no Compose in it. Rules:
//! a reading is dated by when it was taken; nothing but an announced jump
//! moves the words backwards; readings steer, they don't set.

#[derive(Clone, Debug, PartialEq)]
pub struct LyricClockReading {
    pub position_ms: i64,
    pub sampled_at_ms: f64,
    pub discontinuity: i64,
    pub is_playing: bool,
}

const OUTLIER_MS: f64 = 250.0;
const RATE_SLACK: f64 = 0.2;
const UNSETTLED_RATE_SLACK: f64 = 0.75;
const MAX_REJECTIONS: i32 = 2;
const MIN_RATE_SPAN_MS: f64 = 900.0;
const RATE_WINDOW_MS: f64 = 4_000.0;
const HISTORY: usize = 16;
const MIN_PAIR_SPAN_MS: f64 = 300.0;
const PAIR_LEARNING: f64 = 0.5;
const MIN_RATE: f64 = 0.25;
const MAX_RATE: f64 = 4.0;
const CORRECTION_MS: f64 = 600.0;
const MAX_SLEW: f64 = 0.25;
const MAX_SLOW: f64 = 0.5;
const GLIDE_FROM_MS: f64 = 300.0;
const GLIDE_MS: f64 = 260.0;
const GLIDE_MAX_MS: f64 = 2_000.0;
const LOST_MS: f64 = 3_000.0;

pub struct LyricClock {
    displayed_ms: f64,
    last_now_ms: f64,
    last_report_ms: i64,
    last_sampled_at_ms: f64,
    held_at_ms: f64,
    held_discontinuity: Option<i64>,
    last_discontinuity: Option<i64>,
    jump_pending: bool,
    anchor_at_ms: f64,
    anchor_ms: f64,
    rate: f64,
    history_at: [f64; HISTORY],
    history_ms: [f64; HISTORY],
    history_size: usize,
    rate_settled: bool,
    suspect_at_ms: f64,
    suspect_ms: i64,
    rejections: i32,
    glide_start_ms: f64,
    glide_offset_ms: f64,
    correction_glide: bool,
}

impl LyricClock {
    pub fn new(start_ms: i64) -> Self {
        Self {
            displayed_ms: start_ms as f64,
            last_now_ms: f64::NAN,
            last_report_ms: i64::MIN,
            last_sampled_at_ms: f64::NAN,
            held_at_ms: f64::NEG_INFINITY,
            held_discontinuity: None,
            last_discontinuity: None,
            jump_pending: false,
            anchor_at_ms: f64::NAN,
            anchor_ms: 0.0,
            rate: 1.0,
            history_at: [0.0; HISTORY],
            history_ms: [0.0; HISTORY],
            history_size: 0,
            rate_settled: false,
            suspect_at_ms: f64::NAN,
            suspect_ms: 0,
            rejections: 0,
            glide_start_ms: f64::NAN,
            glide_offset_ms: 0.0,
            correction_glide: false,
        }
    }

    pub fn displayed_ms(&self) -> f64 {
        self.displayed_ms
    }

    /// Forget the run so far: the next frame starts a new one.
    pub fn restart(&mut self) {
        self.last_now_ms = f64::NAN;
        self.jump_pending = false;
        self.glide_start_ms = f64::NAN;
        self.clear_suspect();
    }

    /// Playback is not moving as of `now_ms`. `preserve_display` freezes the
    /// active visual baseline; initialization and announced jumps instead
    /// settle on `position_ms`.
    pub fn hold(
        &mut self,
        position_ms: i64,
        now_ms: f64,
        discontinuity: Option<i64>,
        preserve_display: bool,
    ) {
        self.restart();
        if !preserve_display {
            self.displayed_ms = position_ms as f64;
        }
        self.held_at_ms = now_ms;
        self.held_discontinuity = discontinuity.or(self.last_discontinuity);
    }

    pub fn observe(
        &mut self,
        reading: &LyricClockReading,
        now_ms: f64,
        active: bool,
    ) -> Option<i64> {
        if reading.is_playing {
            if active {
                return None;
            }
            self.restart();
            self.displayed_ms = reading.position_ms as f64;
            self.held_at_ms = f64::NEG_INFINITY;
            self.held_discontinuity = None;
        } else {
            let same = self
                .held_discontinuity
                .or(self.last_discontinuity)
                == Some(reading.discontinuity);
            self.hold(
                reading.position_ms,
                now_ms,
                Some(reading.discontinuity),
                active && same,
            );
        }
        Some(self.displayed_ms as i64)
    }

    pub fn frame(&mut self, now_ms: f64, reading: &LyricClockReading) -> i64 {
        if let Some(held) = self.observe(reading, now_ms, true) {
            return held;
        }
        self.frame_raw(
            now_ms,
            reading.position_ms,
            reading.sampled_at_ms,
            reading.discontinuity,
        )
    }

    /// Advance to the frame at `now_ms` and return where the lyrics should be
    /// drawn.
    pub fn frame_raw(
        &mut self,
        now_ms: f64,
        reported_ms: i64,
        sampled_at_ms: f64,
        discontinuity: i64,
    ) -> i64 {
        let first_of_run = self.last_now_ms.is_nan();
        if Some(discontinuity) != self.last_discontinuity {
            if self.last_discontinuity.is_some() && !first_of_run {
                self.jump_pending = true;
            }
            self.last_discontinuity = Some(discontinuity);
        }
        let is_new = reported_ms != self.last_report_ms
            || (!sampled_at_ms.is_nan() && sampled_at_ms != self.last_sampled_at_ms);
        self.last_report_ms = reported_ms;
        self.last_sampled_at_ms = sampled_at_ms;

        if first_of_run {
            self.last_now_ms = now_ms;
            let resuming = self.held_discontinuity == Some(discontinuity);
            self.held_discontinuity = None;
            let taken_at = if sampled_at_ms.is_nan() || sampled_at_ms <= self.held_at_ms {
                now_ms
            } else {
                sampled_at_ms.min(now_ms)
            };
            self.anchor(taken_at, reported_ms, false);
            let target = self.target_at(now_ms);
            if !resuming || target >= self.displayed_ms {
                self.displayed_ms = target;
            }
            return self.displayed_ms as i64;
        }

        let dt = (now_ms - self.last_now_ms).max(0.0);
        self.last_now_ms = now_ms;
        self.advance(now_ms, dt);

        if is_new {
            let taken_at = if sampled_at_ms.is_nan() {
                now_ms
            } else {
                sampled_at_ms.min(now_ms)
            };
            let previous_target = self.target_at(now_ms);
            if taken_at >= self.anchor_at_ms || self.jump_pending {
                self.take(now_ms, taken_at, reported_ms);
            }
            if self.correction_glide
                && !self.glide_start_ms.is_nan()
                && self.target_at(now_ms) < previous_target
            {
                self.glide_start_ms = f64::NAN;
            }
        }
        self.displayed_ms as i64
    }

    fn take(&mut self, now_ms: f64, taken_at: f64, reported_ms: i64) {
        if self.jump_pending {
            self.jump_pending = false;
            self.clear_suspect();
            self.anchor(taken_at, reported_ms, false);
            self.jump_to(now_ms);
            return;
        }
        let elapsed = taken_at - self.anchor_at_ms;
        if (reported_ms as f64 - (self.anchor_ms + elapsed * self.rate)).abs()
            <= self.tolerance(elapsed)
        {
            self.clear_suspect();
            self.anchor(taken_at, reported_ms, true);
            return;
        }
        let since_suspect = taken_at - self.suspect_at_ms;
        let agrees = !self.suspect_at_ms.is_nan()
            && since_suspect >= 0.0
            && (reported_ms as f64 - (self.suspect_ms as f64 + since_suspect * self.rate))
                .abs()
                <= self.tolerance(since_suspect);
        self.rejections += 1;
        if agrees {
            let first_at = self.suspect_at_ms;
            let first = self.suspect_ms;
            self.clear_suspect();
            self.anchor(first_at, first, false);
            self.anchor(taken_at, reported_ms, true);
        } else if self.rejections > MAX_REJECTIONS {
            self.clear_suspect();
            self.anchor(taken_at, reported_ms, false);
        } else {
            self.suspect_at_ms = taken_at;
            self.suspect_ms = reported_ms;
        }
    }

    fn tolerance(&self, elapsed_ms: f64) -> f64 {
        OUTLIER_MS
            + elapsed_ms.abs() * if self.rate_settled {
                RATE_SLACK
            } else {
                UNSETTLED_RATE_SLACK
            }
    }

    fn anchor(&mut self, at_ms: f64, position_ms: i64, continues: bool) {
        self.anchor_at_ms = at_ms;
        self.anchor_ms = position_ms as f64;
        if !continues {
            self.history_size = 0;
        }
        if self.history_size == HISTORY {
            self.history_at.copy_within(1..HISTORY, 0);
            self.history_ms.copy_within(1..HISTORY, 0);
            self.history_size -= 1;
        }
        self.history_at[self.history_size] = at_ms;
        self.history_ms[self.history_size] = self.anchor_ms;
        self.history_size += 1;
        self.learn_rate();
    }

    fn learn_rate(&mut self) {
        if self.history_size < 2 {
            return;
        }
        let newest = self.history_size - 1;
        let mut oldest = 0;
        while oldest < newest && self.history_at[newest] - self.history_at[oldest] > RATE_WINDOW_MS
        {
            oldest += 1;
        }
        let span = self.history_at[newest] - self.history_at[oldest];
        if span >= MIN_RATE_SPAN_MS {
            self.rate = ((self.history_ms[newest] - self.history_ms[oldest]) / span)
                .clamp(MIN_RATE, MAX_RATE);
            self.rate_settled = true;
            return;
        }
        let pair_span = self.history_at[newest] - self.history_at[newest - 1];
        if !self.rate_settled && pair_span >= MIN_PAIR_SPAN_MS {
            let measured = ((self.history_ms[newest] - self.history_ms[newest - 1]) / pair_span)
                .clamp(MIN_RATE, MAX_RATE);
            self.rate += (measured - self.rate) * PAIR_LEARNING;
        }
    }

    fn clear_suspect(&mut self) {
        self.suspect_at_ms = f64::NAN;
        self.rejections = 0;
    }

    fn advance(&mut self, now_ms: f64, dt: f64) {
        let target = self.target_at(now_ms);
        let step = dt * self.rate;
        let error = target - (self.displayed_ms + step);
        if !self.glide_start_ms.is_nan() {
            let progress = (now_ms - self.glide_start_ms) / GLIDE_MS;
            if progress >= 1.0 {
                self.displayed_ms = target;
                self.glide_start_ms = f64::NAN;
            } else {
                self.displayed_ms = target + self.glide_offset_ms * (1.0 - smoothstep(progress));
            }
        } else if error <= -LOST_MS || error >= LOST_MS {
            self.displayed_ms = target;
        } else if error >= GLIDE_FROM_MS {
            self.start_glide(now_ms - dt, self.displayed_ms - (target - step), true);
            self.displayed_ms =
                target + self.glide_offset_ms * (1.0 - smoothstep(dt / GLIDE_MS));
        } else {
            let closing = error * (dt / (dt + CORRECTION_MS));
            self.displayed_ms += step + closing.clamp(-MAX_SLOW * step, MAX_SLEW * step);
        }
    }

    fn jump_to(&mut self, now_ms: f64) {
        let offset = self.displayed_ms - self.target_at(now_ms);
        if offset.abs() > GLIDE_MAX_MS {
            self.displayed_ms = self.target_at(now_ms);
            self.glide_start_ms = f64::NAN;
        } else {
            self.start_glide(now_ms, offset, false);
        }
    }

    fn start_glide(&mut self, start_ms: f64, offset_ms: f64, correction: bool) {
        self.glide_start_ms = start_ms;
        self.glide_offset_ms = offset_ms;
        self.correction_glide = correction;
    }

    fn target_at(&self, at_ms: f64) -> f64 {
        self.anchor_ms + (at_ms - self.anchor_at_ms) * self.rate
    }
}

fn smoothstep(fraction: f64) -> f64 {
    let t = fraction.clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

#[cfg(test)]
mod tests {
    use super::*;

    const FRAME_MS: f64 = 1000.0 / 60.0;

    struct Rng(u64);

    impl Rng {
        fn next_f64(&mut self) -> f64 {
            self.0 ^= self.0 << 13;
            self.0 ^= self.0 >> 7;
            self.0 ^= self.0 << 17;
            (self.0 >> 11) as f64 / (1u64 << 53) as f64
        }
    }

    struct Playback {
        start_ms: i64,
        rate: f64,
        max_delay_ms: f64,
        stamped: bool,
        rng: Rng,
        next_poll_ms: f64,
        in_flight: std::collections::VecDeque<(f64, i64, f64)>,
        report: i64,
        sampled_at: f64,
    }

    impl Playback {
        fn new(start_ms: i64, rate: f64, max_delay_ms: f64, stamped: bool, seed: u64) -> Self {
            Self {
                start_ms,
                rate,
                max_delay_ms,
                stamped,
                rng: Rng(seed),
                next_poll_ms: 0.0,
                in_flight: Default::default(),
                report: start_ms,
                sampled_at: if stamped { 0.0 } else { f64::NAN },
            }
        }

        fn true_at(&self, now_ms: f64) -> f64 {
            self.start_ms as f64 + now_ms * self.rate
        }

        fn deliver(&mut self, now_ms: f64) {
            while self.next_poll_ms <= now_ms {
                let reading = self.true_at(self.next_poll_ms) as i64;
                let arrives = self.next_poll_ms + self.rng.next_f64() * self.max_delay_ms;
                self.in_flight
                    .push_back((arrives, reading, self.next_poll_ms));
                self.next_poll_ms += 500.0;
            }
            while let Some(&(arrives, reading, at)) = self.in_flight.front() {
                if arrives > now_ms {
                    break;
                }
                self.in_flight.pop_front();
                self.report = reading;
                if self.stamped {
                    self.sampled_at = at;
                }
            }
        }

        fn reading(&self) -> LyricClockReading {
            LyricClockReading {
                position_ms: self.report,
                sampled_at_ms: self.sampled_at,
                discontinuity: 0,
                is_playing: true,
            }
        }
    }

    struct Run {
        frames: Vec<f64>,
        shown: Vec<i64>,
        truth: Vec<f64>,
    }

    fn run(playback: &mut Playback, seconds: f64, max_stall_ms: f64, seed: u64) -> Run {
        let mut random = Rng(seed);
        let mut clock = LyricClock::new(playback.start_ms);
        let mut run = Run {
            frames: vec![],
            shown: vec![],
            truth: vec![],
        };
        let mut now = 0.0;
        while now <= seconds * 1000.0 {
            playback.deliver(now);
            run.frames.push(now);
            run.shown.push(clock.frame(now, &playback.reading()));
            run.truth.push(playback.true_at(now));
            now += FRAME_MS;
            if max_stall_ms > 0.0 && random.next_f64() < 0.02 {
                now += random.next_f64() * max_stall_ms;
            }
        }
        run
    }

    fn assert_never_back(run: &Run) {
        for i in 1..run.shown.len() {
            assert!(
                run.shown[i] >= run.shown[i - 1],
                "went back at {}",
                run.frames[i]
            );
        }
    }

    #[test]
    fn late_readings_never_move_the_words_back() {
        let mut playback = Playback::new(44_500, 1.0, 800.0, true, 7);
        let run = run(&mut playback, 90.0, 600.0, 11);
        assert_never_back(&run);
    }

    #[test]
    fn late_readings_do_not_pull_the_words_off_the_song() {
        let mut playback = Playback::new(44_500, 1.0, 800.0, true, 7);
        let run = run(&mut playback, 60.0, 600.0, 11);
        for i in 0..run.frames.len() {
            if run.frames[i] < 2_000.0 {
                continue;
            }
            let error = run.shown[i] as f64 - run.truth[i];
            assert!(error.abs() < 40.0, "off by {error} at {}", run.frames[i]);
        }
    }

    #[test]
    fn late_readings_never_stall_the_words() {
        let mut playback = Playback::new(44_500, 1.0, 800.0, true, 7);
        let run = run(&mut playback, 60.0, 0.0, 11);
        let window = 15;
        for i in window..run.shown.len() {
            let moved = run.shown[i] - run.shown[i - window];
            let elapsed = run.frames[i] - run.frames[i - window];
            assert!(
                moved as f64 >= elapsed * 0.5,
                "stalled near {}: {moved} ms in {elapsed}",
                run.frames[i]
            );
        }
    }

    #[test]
    fn unstamped_readings_never_move_the_words_back() {
        let mut playback = Playback::new(44_500, 1.0, 800.0, false, 7);
        let run = run(&mut playback, 60.0, 600.0, 11);
        assert_never_back(&run);
    }

    #[test]
    fn learns_a_faster_playback_rate() {
        let mut playback = Playback::new(44_500, 1.25, 300.0, true, 7);
        let run = run(&mut playback, 30.0, 0.0, 11);
        for i in 0..run.frames.len() {
            if run.frames[i] < 4_000.0 {
                continue;
            }
            let error = run.shown[i] as f64 - run.truth[i];
            assert!(error.abs() < 40.0, "off by {error} at {}", run.frames[i]);
        }
        assert_never_back(&run);
    }

    fn steady(
        until: f64,
        clock: &mut LyricClock,
        discontinuity: impl Fn(f64) -> i64,
        reading_at: impl Fn(f64) -> i64,
        mut on_frame: impl FnMut(f64, i64),
    ) -> i64 {
        let mut now = 0.0;
        let mut shown = 0;
        while now <= until {
            let taken = (now / 500.0) as i64 as f64 * 500.0;
            shown = clock.frame_raw(now, reading_at(taken), taken, discontinuity(now));
            on_frame(now, shown);
            now += FRAME_MS;
        }
        shown
    }

    #[test]
    fn one_wrong_reading_is_ignored() {
        let mut clock = LyricClock::new(10_000);
        let mut previous = i64::MIN;
        let last = steady(
            8_000.0,
            &mut clock,
            |_| 0,
            |taken| {
                10_000
                    + taken as i64
                    + match taken {
                        t if t == 3_000.0 => 1_500,
                        t if t == 5_000.0 => -1_500,
                        _ => 0,
                    }
            },
            |now, shown| {
                assert!(shown >= previous, "went back at {now}");
                if now > 1_000.0 {
                    assert!(
                        (shown as f64 - (10_000.0 + now)).abs() < 40.0,
                        "followed the bad reading at {now}"
                    );
                }
                previous = shown;
            },
        );
        assert!((last as f64 - 18_000.0).abs() < 40.0);
    }

    #[test]
    fn announced_backward_seek_glides_back_and_lands() {
        let mut clock = LyricClock::new(10_000);
        let mut shown = 0;
        let mut largest_step = 0;
        let seek_at = 4_000.0;
        let last = steady(
            5_000.0,
            &mut clock,
            |now| if now >= seek_at { 1 } else { 0 },
            |taken| 10_000 + taken as i64 - if taken >= seek_at { 1_000 } else { 0 },
            |now, next| {
                if now > seek_at {
                    largest_step = largest_step.max((next - shown).abs());
                }
                shown = next;
            },
        );
        assert!(largest_step < 150, "cut rather than glided: {largest_step} ms");
        assert!((last as f64 - 14_000.0).abs() < 40.0, "never landed: {last}");
    }

    #[test]
    fn announced_far_seek_jumps_at_once() {
        let mut clock = LyricClock::new(30_000);
        clock.frame_raw(0.0, 30_000, 0.0, 0);
        clock.frame_raw(16.0, 30_000, 0.0, 0);
        assert_eq!(clock.frame_raw(33.0, 4_000, 30.0, 1), 4_003);
    }

    #[test]
    fn unannounced_small_rewind_slows_down_instead_of_reversing() {
        let mut clock = LyricClock::new(10_000);
        let mut previous = i64::MIN;
        let last = steady(
            12_000.0,
            &mut clock,
            |_| 0,
            |taken| 10_000 + taken as i64 - if taken >= 4_000.0 { 800 } else { 0 },
            |now, shown| {
                assert!(shown >= previous, "went back at {now}");
                previous = shown;
            },
        );
        assert!((last as f64 - (22_000.0 - 800.0)).abs() < 40.0);
    }

    #[test]
    fn unannounced_far_jump_is_followed() {
        let mut clock = LyricClock::new(10_000);
        let last = steady(
            8_000.0,
            &mut clock,
            |_| 0,
            |taken| 10_000 + taken as i64 - if taken >= 4_000.0 { 20_000 } else { 0 },
            |_, _| {},
        );
        assert!((last as f64 - (18_000.0 - 20_000.0)).abs() < 40.0);
    }

    #[test]
    fn hold_settles_at_once() {
        let mut clock = LyricClock::new(10_000);
        clock.frame_raw(0.0, 10_000, 0.0, 0);
        clock.frame_raw(400.0, 10_400, 400.0, 0);
        clock.hold(10_380, 420.0, None, false);
        assert_eq!(clock.displayed_ms(), 10_380.0);
    }

    #[test]
    fn resuming_after_a_pause_starts_where_it_stopped() {
        let mut clock = LyricClock::new(10_000);
        clock.frame_raw(0.0, 10_000, 0.0, 0);
        clock.hold(10_000, 5.0, None, false);
        clock.restart();
        assert_eq!(clock.frame_raw(60_000.0, 10_000, 0.0, 0), 10_000);
        assert_eq!(clock.frame_raw(60_016.0, 10_000, 0.0, 0), 10_016);
    }

    #[test]
    fn returning_to_the_app_extrapolates_from_the_last_reading() {
        let mut clock = LyricClock::new(10_000);
        clock.frame_raw(0.0, 10_000, 0.0, 0);
        clock.restart();
        assert_eq!(clock.frame_raw(30_000.0, 10_000, 0.0, 0), 40_000);
    }

    #[test]
    fn moving_the_offset_is_followed() {
        let mut clock = LyricClock::new(10_000);
        let last = steady(
            5_000.0,
            &mut clock,
            |now| if now >= 3_000.0 { 1 } else { 0 },
            |taken| 10_000 + taken as i64 - if taken >= 3_000.0 { 1_500 } else { 0 },
            |_, _| {},
        );
        assert!((last as f64 - (15_000.0 - 1_500.0)).abs() < 40.0);
    }
}
