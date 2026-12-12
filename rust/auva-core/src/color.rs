//! HSL and luminance, mirroring `androidx.core.graphics.ColorUtils`.
//!
//! Ported as written so the artwork palette's numbers do not move. Colours are
//! packed ARGB ints, as on Android.

/// `(h, s, l)`: degrees, then both 0..1.
pub fn color_to_hsl(color: i32) -> (f32, f32, f32) {
    rgb_to_hsl((color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF)
}

pub fn rgb_to_hsl(rf: i32, gf: i32, bf: i32) -> (f32, f32, f32) {
    let r = rf as f32 / 255.0;
    let g = gf as f32 / 255.0;
    let b = bf as f32 / 255.0;

    let max = r.max(g.max(b));
    let min = r.min(g.min(b));
    let delta = max - min;

    let (mut h, s);
    let l = (max + min) / 2.0;
    if max == min {
        h = 0.0;
        s = 0.0;
    } else {
        h = if max == r {
            ((g - b) / delta) % 6.0
        } else if max == g {
            ((b - r) / delta) + 2.0
        } else {
            ((r - g) / delta) + 4.0
        };
        s = delta / (1.0 - (2.0 * l - 1.0).abs());
    }
    h = (h * 60.0) % 360.0;
    if h < 0.0 {
        h += 360.0;
    }
    (h.clamp(0.0, 360.0), s.clamp(0.0, 1.0), l.clamp(0.0, 1.0))
}

pub fn hsl_to_color(h: f32, s: f32, l: f32) -> i32 {
    let c = (1.0 - (2.0 * l - 1.0).abs()) * s;
    let m = l - 0.5 * c;
    let x = c * (1.0 - ((h / 60.0) % 2.0 - 1.0).abs());
    let hue_segment = (h as i32) / 60;

    let (r, g, b) = match hue_segment {
        0 => (c + m, x + m, m),
        1 => (x + m, c + m, m),
        2 => (m, c + m, x + m),
        3 => (m, x + m, c + m),
        4 => (x + m, m, c + m),
        _ => (c + m, m, x + m),
    };
    let to_byte = |v: f32| (255.0 * v).round().clamp(0.0, 255.0) as i32;
    (0xFF << 24) | (to_byte(r) << 16) | (to_byte(g) << 8) | to_byte(b)
}

/// Relative luminance, 0 for black and 1 for white.
pub fn calculate_luminance(color: i32) -> f64 {
    let sr = linear(((color >> 16) & 0xFF) as f64 / 255.0);
    let sg = linear(((color >> 8) & 0xFF) as f64 / 255.0);
    let sb = linear((color & 0xFF) as f64 / 255.0);
    (100.0 * (sr * 0.2126 + sg * 0.7152 + sb * 0.0722)) / 100.0
}

fn linear(channel: f64) -> f64 {
    if channel < 0.04045 {
        channel / 12.92
    } else {
        ((channel + 0.055) / 1.055).powf(2.4)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pure_red_is_zero_hue_half_light() {
        let (h, s, l) = color_to_hsl(0xFFFF0000u32 as i32);
        assert_eq!(h, 0.0);
        assert_eq!(s, 1.0);
        assert_eq!(l, 0.5);
    }

    #[test]
    fn hsl_round_trips_through_argb() {
        for color in [0xFF112233u32 as i32, 0xFFFA2D48u32 as i32, 0xFF7F7F7Fu32 as i32] {
            let (h, s, l) = color_to_hsl(color);
            let back = hsl_to_color(h, s, l);
            assert_eq!(
                (back >> 16) & 0xFF,
                (color >> 16) & 0xFF,
                "red for {color:#x} came back {back:#x}"
            );
            assert_eq!((back >> 8) & 0xFF, (color >> 8) & 0xFF);
            assert_eq!(back & 0xFF, color & 0xFF);
        }
    }

    #[test]
    fn luminance_runs_from_black_to_white() {
        assert_eq!(calculate_luminance(0xFF000000u32 as i32), 0.0);
        assert!((calculate_luminance(0xFFFFFFFFu32 as i32) - 1.0).abs() < 1e-9);
    }
}
