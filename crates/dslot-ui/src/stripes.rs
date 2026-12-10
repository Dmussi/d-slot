//! The Stripes wallpaper: a plain ground in the theme's colour crossed by a
//! band of five slanted stripes, blue to red, from the bottom towards the
//! top right (Diego 2026-12-09, after the ES-DE list themes' look). Drawn
//! here, not an image: sharp on every panel.
use crate::MosaicTheme;

/// The band's stripes, left to right.
pub const STRIPE_COLOURS: [[u8; 3]; 5] = [
    [38, 104, 186], [64, 168, 186], [208, 212, 214], [236, 138, 52], [218, 56, 44],
];
/// Where the band's left edge meets the bottom and the top, in widths of the
/// screen, and each stripe's width.
const FOOT: f32 = 0.40;
const HEAD: f32 = 0.88;
const STRIPE: f32 = 0.042;

/// The ground under the stripes for each mode: Light's cream, Medium's
/// slate (Dark with the Medium tone, crate::mosaic_style), Dark's
/// near-black, OLED's black.
pub fn stripes_ground(theme: MosaicTheme) -> [u8; 3] {
    match theme {
        MosaicTheme::Light => [238, 233, 222],
        MosaicTheme::Oled => [0, 0, 0],
        MosaicTheme::Dark if crate::mosaic_style().tone == 1 => MEDIUM_GROUND,
        MosaicTheme::Dark | MosaicTheme::Original => [16, 16, 18],
    }
}

/// Medium's ground: between Dark's and Light's, still under light words.
pub const MEDIUM_GROUND: [u8; 3] = [62, 64, 72];

/// The wallpaper `w` x `h`, RGBA.
pub fn stripes(theme: MosaicTheme, w: u32, h: u32) -> Vec<u8> {
    let (wf, hf) = (w as f32, h as f32);
    let ground = stripes_ground(theme);
    let band = STRIPE * wf;
    let mut rgba = vec![0u8; (w * h * 4) as usize];
    const SAMPLES: usize = 4;
    for y in 0..h {
        let up = 1.0 - (y as f32 + 0.5) / hf;
        let edge = (FOOT + (HEAD - FOOT) * up) * wf;
        for x in 0..w {
            let mut sum = [0.0f32; 3];
            for s in 0..SAMPLES {
                let at = (x as f32 + (s as f32 + 0.5) / SAMPLES as f32 - edge) / band;
                let colour = if at >= 0.0 && at < STRIPE_COLOURS.len() as f32 {
                    STRIPE_COLOURS[at as usize]
                } else {
                    ground
                };
                for c in 0..3 { sum[c] += colour[c] as f32; }
            }
            let i = ((y * w + x) * 4) as usize;
            for c in 0..3 { rgba[i + c] = (sum[c] / SAMPLES as f32).round() as u8; }
            rgba[i + 3] = 255;
        }
    }
    rgba
}

/// The wallpaper at the native canvas size.
pub fn stripes_native(theme: MosaicTheme) -> Vec<u8> {
    stripes(theme, crate::native_w(), crate::native_h())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_band_runs_from_the_bottom_to_the_top_right_on_the_ground() {
        let (w, h) = (400u32, 300u32);
        let rgba = stripes(MosaicTheme::Dark, w, h);
        let at = |x: u32, y: u32| { let i = ((y * w + x) * 4) as usize; [rgba[i], rgba[i + 1], rgba[i + 2]] };
        assert_eq!(at(10, 10), stripes_ground(MosaicTheme::Dark));
        assert_eq!(at(w - 2, h - 2), stripes_ground(MosaicTheme::Dark));
        // The first stripe near the bottom at FOOT, near the top at HEAD.
        assert_eq!(at((FOOT * w as f32 + 4.0) as u32, h - 1), STRIPE_COLOURS[0]);
        assert_eq!(at((HEAD * w as f32 + 4.0) as u32, 0), STRIPE_COLOURS[0]);
        assert_eq!(stripes(MosaicTheme::Light, 8, 8)[..3], stripes_ground(MosaicTheme::Light));
        assert_eq!(stripes_ground(MosaicTheme::Oled), [0, 0, 0]);
        // Medium: between Dark and Light, still a dark ground.
        let luma = |c: [u8; 3]| 0.299 * c[0] as f32 + 0.587 * c[1] as f32 + 0.114 * c[2] as f32;
        assert!(luma(MEDIUM_GROUND) > luma([16, 16, 18]) + 30.0 && luma(MEDIUM_GROUND) < 128.0);
    }
}
