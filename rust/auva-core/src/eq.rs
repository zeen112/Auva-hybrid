//! Equaliser curve maths and the peak catcher under it.
//!
//! Port of the Kotlin `EqualizerCurve`/`PeakLimiter`: the same ten slots, the
//! same analog prototype magnitudes, the same half-makeup rule. Rendering the
//! filters stays in the Android audio processor.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FilterKind {
    Bell,
    LowShelf,
    HighShelf,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct FilterSlot {
    pub kind: FilterKind,
    pub frequency_hz: f32,
}

pub const MANUAL_BANDS_HZ: [f32; 7] = [60.0, 150.0, 400.0, 1_000.0, 2_500.0, 6_000.0, 14_000.0];
pub const MANUAL_Q: f32 = 1.0;
pub const MANUAL_FIRST: usize = 0;
pub const MANUAL_COUNT: usize = 7;
pub const TONE_LOW: usize = 7;
pub const TONE_MID: usize = 8;
pub const TONE_HIGH: usize = 9;
pub const SLOTS: usize = 10;
pub const MANUAL_RANGE_DB: f32 = 12.0;
pub const TONE_STEPS: i32 = 5;
pub const TONE_DB_PER_STEP: f32 = 1.2;
pub const TONE_TILT_HZ: [f32; 2] = [250.0, 4_000.0];

/// Every filter either tab can ask for, in one fixed list.
pub fn slots() -> Vec<FilterSlot> {
    let mut out = Vec::with_capacity(SLOTS);
    for (index, hz) in MANUAL_BANDS_HZ.iter().enumerate() {
        let kind = match index {
            0 => FilterKind::LowShelf,
            i if i == MANUAL_BANDS_HZ.len() - 1 => FilterKind::HighShelf,
            _ => FilterKind::Bell,
        };
        out.push(FilterSlot {
            kind,
            frequency_hz: *hz,
        });
    }
    out.push(FilterSlot {
        kind: FilterKind::LowShelf,
        frequency_hz: 250.0,
    });
    out.push(FilterSlot {
        kind: FilterKind::Bell,
        frequency_hz: 1_000.0,
    });
    out.push(FilterSlot {
        kind: FilterKind::HighShelf,
        frequency_hz: 4_000.0,
    });
    out
}

/// A tuning, rendered: what every slot is set to right now.
#[derive(Clone, Debug, PartialEq)]
pub struct EqCurve {
    pub gains_db: [f32; SLOTS],
    pub qs: [f32; SLOTS],
    pub preamp_db: f32,
}

impl EqCurve {
    pub fn of(gains_db: [f32; SLOTS], qs: [f32; SLOTS]) -> Self {
        let preamp_db = preamp_for(&gains_db, &qs);
        Self {
            gains_db,
            qs,
            preamp_db,
        }
    }

    pub fn flat() -> Self {
        Self::of([0.0; SLOTS], [0.707; SLOTS])
    }
}

/// The seven sliders, as a curve. Slots the tone pad owns stay flat.
pub fn manual_curve(bands_db: &[f32]) -> EqCurve {
    let mut gains = [0.0f32; SLOTS];
    let mut qs = [0.707f32; SLOTS];
    for band in 0..MANUAL_COUNT {
        gains[MANUAL_FIRST + band] = bands_db
            .get(band)
            .copied()
            .unwrap_or(0.0)
            .clamp(-MANUAL_RANGE_DB, MANUAL_RANGE_DB);
        qs[MANUAL_FIRST + band] = MANUAL_Q;
    }
    EqCurve::of(gains, qs)
}

/// The tone pad, as a curve. `x` tilts warm/bright, `y` scoops or pushes mids.
pub fn tone_curve(x: i32, y: i32, focused: bool) -> EqCurve {
    let mut gains = [0.0f32; SLOTS];
    let mut qs = [0.707f32; SLOTS];
    let tilt = x.clamp(-TONE_STEPS, TONE_STEPS) as f32 * TONE_DB_PER_STEP;
    let contour = y.clamp(-TONE_STEPS, TONE_STEPS) as f32 * TONE_DB_PER_STEP;
    gains[TONE_LOW] = -tilt;
    gains[TONE_HIGH] = tilt;
    gains[TONE_MID] = contour;
    let shelf_q = if focused { 0.9 } else { 0.5 };
    let bell_q = if focused { 2.2 } else { 0.7 };
    qs[TONE_LOW] = shelf_q;
    qs[TONE_HIGH] = shelf_q;
    qs[TONE_MID] = bell_q;
    EqCurve::of(gains, qs)
}

const MAKEUP_FRACTION: f32 = 0.5;
const RESPONSE_POINTS: usize = 96;

fn preamp_for(gains_db: &[f32; SLOTS], qs: &[f32; SLOTS]) -> f32 {
    let slots = slots();
    let mut peak = 0.0f32;
    for point in 0..RESPONSE_POINTS {
        let hz = response_frequency(point);
        let mut sum = 0.0f32;
        for slot in 0..SLOTS {
            sum += section_gain_db(slots[slot], gains_db[slot], qs[slot], hz);
        }
        if sum > peak {
            peak = sum;
        }
    }
    -peak * MAKEUP_FRACTION
}

fn response_frequency(point: usize) -> f32 {
    let fraction = point as f64 / (RESPONSE_POINTS - 1) as f64;
    (20.0 * 1_000.0f64.powf(fraction)) as f32
}

/// One section's contribution at `hz`, in decibels.
pub fn section_gain_db(slot: FilterSlot, gain_db: f32, q: f32, hz: f32) -> f32 {
    if gain_db.abs() < 0.01 {
        return 0.0;
    }
    let a = 10.0f64.powf(gain_db as f64 / 40.0);
    let a2 = a * a;
    let x = (hz / slot.frequency_hz) as f64;
    let x2 = x * x;
    let qq = (q * q) as f64;
    let magnitude = match slot.kind {
        FilterKind::Bell => {
            let flat = (1.0 - x2) * (1.0 - x2);
            ((flat + x2 * a2 / qq) / (flat + x2 / (a2 * qq))).sqrt()
        }
        FilterKind::LowShelf => {
            let common = x2 * a / qq;
            a * (((a - x2) * (a - x2) + common) / ((1.0 - a * x2) * (1.0 - a * x2) + common)).sqrt()
        }
        FilterKind::HighShelf => {
            let common = x2 * a / qq;
            a * (((1.0 - a * x2) * (1.0 - a * x2) + common) / ((a - x2) * (a - x2) + common)).sqrt()
        }
    };
    (20.0 * magnitude.log10()) as f32
}

/// Catches the overs the equaliser's half make-up lets through.
#[derive(Clone, Debug)]
pub struct PeakLimiter {
    release_coef: f32,
    reduction: f32,
}

impl Default for PeakLimiter {
    fn default() -> Self {
        Self {
            release_coef: 1.0,
            reduction: 1.0,
        }
    }
}

impl PeakLimiter {
    pub const CEILING: f32 = 0.985;
    const RELEASE_SECONDS: f64 = 0.1;

    pub fn configure(&mut self, sample_rate: i32) {
        self.release_coef = if sample_rate <= 0 {
            1.0
        } else {
            (1.0 - (-1.0 / (Self::RELEASE_SECONDS * sample_rate as f64)).exp()) as f32
        };
        self.reduction = 1.0;
    }

    pub fn reset(&mut self) {
        self.reduction = 1.0;
    }

    pub fn gain_for(&mut self, peak: f32) -> f32 {
        let wanted = if peak > Self::CEILING {
            Self::CEILING / peak
        } else {
            1.0
        };
        self.reduction = if wanted < self.reduction {
            wanted
        } else {
            self.reduction + (wanted - self.reduction) * self.release_coef
        };
        self.reduction
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_flat_curve_needs_no_makeup() {
        assert_eq!(EqCurve::flat().preamp_db, 0.0);
        assert!(manual_curve(&[0.0; 7]).preamp_db.abs() < 1e-6);
    }

    #[test]
    fn boosting_a_band_pulls_the_curve_down() {
        let mut bands = [0.0f32; 7];
        bands[0] = 12.0;
        let curve = manual_curve(&bands);
        assert!(curve.preamp_db < 0.0, "expected attenuation, got {}", curve.preamp_db);
        assert_eq!(curve.gains_db[0], 12.0);
        assert_eq!(curve.qs[0], MANUAL_Q);
    }

    #[test]
    fn the_tone_pad_tilts_in_opposite_directions() {
        let warm = tone_curve(5, 0, false);
        assert_eq!(warm.gains_db[TONE_LOW], -6.0);
        assert_eq!(warm.gains_db[TONE_HIGH], 6.0);
        assert_eq!(warm.gains_db[TONE_MID], 0.0);
        assert_eq!(warm.qs[TONE_LOW], 0.5);
        let focused = tone_curve(0, 5, true);
        assert_eq!(focused.qs[TONE_MID], 2.2);
        assert_eq!(focused.gains_db[TONE_MID], 6.0);
    }

    #[test]
    fn a_zero_gain_section_is_exactly_flat() {
        let slot = slots()[0];
        assert_eq!(section_gain_db(slot, 0.0, 1.0, 100.0), 0.0);
        assert!(section_gain_db(slot, 6.0, 1.0, 60.0) > 0.0);
    }

    #[test]
    fn the_limiter_catches_a_peak_and_releases_smoothly() {
        let mut limiter = PeakLimiter::default();
        limiter.configure(48_000);
        let caught = limiter.gain_for(2.0);
        assert!(caught < 0.5, "expected heavy reduction, got {caught}");
        let next = limiter.gain_for(0.1);
        assert!(next > caught && next < 1.0, "expected a smooth release, got {next}");
        limiter.reset();
        assert_eq!(limiter.gain_for(0.1), 1.0);
    }
}
