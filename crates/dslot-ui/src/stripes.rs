//! The Stripes wallpaper: a plain ground crossed by a band of seven slanted
//! stripes, from the bottom towards the top right, in each mode's colours:
//! Light's grey and Dark's black with blue, teal and orange stripes,
//! Medium's tan with plum, red, cream and green ones. After the Pocket
//! wallpapers of Siddy212's Canvas theme for ES-DE
//! (github.com/Siddy212/canvas-es-de, CC BY-NC-SA; Diego 2026-12-09), their
//! colours and proportions measured off them. Drawn, not an image: sharp on
//! every panel, the band's slant and stripes kept on any screen shape.
use crate::MosaicTheme;

/// Light's, Dark's and OLED's stripes, left to right (Canvas' Pocket Light
/// and Pocket Dark).
pub const POCKET_STRIPES: [[u8; 3]; 7] = [
    [22, 62, 110], [58, 119, 125], [96, 160, 158], [182, 191, 202],
    [233, 165, 71], [228, 136, 48], [221, 88, 45],
];
/// Medium's (Canvas' Pocket Medium).
pub const MEDIUM_STRIPES: [[u8; 3]; 7] = [
    [43, 40, 103], [116, 33, 100], [161, 60, 107], [213, 67, 70],
    [223, 205, 178], [176, 135, 107], [72, 92, 55],
];
/// Each stripe's width, and how far right the band leans from the bottom to
/// the top, in heights of the screen; the band's top right corner this far
/// in from the right, in widths (all measured on Canvas' 1920 x 1080).
const STRIPE: f32 = 78.6 / 1080.0;
const LEAN: f32 = 545.0 / 1080.0;
const TOP_RIGHT: f32 = 15.0 / 1920.0;

/// Medium's ground (Canvas' Pocket Medium tan): light, under dark words.
pub const MEDIUM_GROUND: [u8; 3] = [202, 175, 143];

/// Whether Theme's mode is Medium: Dark with the Medium tone (crate::mosaic_style).
fn medium(theme: MosaicTheme) -> bool {
    theme == MosaicTheme::Dark && crate::mosaic_style().tone == 1
}

/// The ground under the stripes for each mode: Light's grey, Medium's tan,
/// Dark's near-black, OLED's black.
pub fn stripes_ground(theme: MosaicTheme) -> [u8; 3] {
    match theme {
        MosaicTheme::Light => [205, 205, 205],
        MosaicTheme::Oled => [0, 0, 0],
        _ if medium(theme) => MEDIUM_GROUND,
        MosaicTheme::Dark | MosaicTheme::Original => [16, 16, 18],
    }
}

/// The stripes for each mode.
pub fn stripes_colours(theme: MosaicTheme) -> [[u8; 3]; 7] {
    if medium(theme) { MEDIUM_STRIPES } else { POCKET_STRIPES }
}

/// The slot bar's plastic under Stripes: Light's and Medium's a shade off
/// their ground, so every console's bar (the Game Boy Color's yellow in
/// Light) sits in the wallpaper's colours; Dark's and OLED's dark bars
/// already do (None: the console's own).
pub fn stripes_bar(theme: MosaicTheme) -> Option<[u8; 3]> {
    match theme {
        MosaicTheme::Light => Some([226, 226, 228]),
        _ if medium(theme) => Some([178, 150, 118]),
        _ => None,
    }
}

/// The wallpaper `w` x `h`, RGBA.
pub fn stripes(theme: MosaicTheme, w: u32, h: u32) -> Vec<u8> {
    let (wf, hf) = (w as f32, h as f32);
    let ground = stripes_ground(theme);
    let colours = stripes_colours(theme);
    let band = STRIPE * hf;
    let top_left = wf * (1.0 - TOP_RIGHT) - band * colours.len() as f32;
    let mut rgba = vec![0u8; (w * h * 4) as usize];
    const SAMPLES: usize = 4;
    for y in 0..h {
        let down = (y as f32 + 0.5) / hf;
        let edge = top_left - LEAN * hf * down;
        for x in 0..w {
            let mut sum = [0.0f32; 3];
            for s in 0..SAMPLES {
                let at = (x as f32 + (s as f32 + 0.5) / SAMPLES as f32 - edge) / band;
                let colour = if at >= 0.0 && at < colours.len() as f32 {
                    colours[at as usize]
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
    fn the_band_runs_from_the_bottom_to_the_top_right_as_canvas_does() {
        // On Canvas' own 1920 x 1080: the band where its stripes are.
        let (w, h) = (1920u32, 1080u32);
        let rgba = stripes(MosaicTheme::Light, w, h);
        let at = |x: u32, y: u32| { let i = ((y * w + x) * 4) as usize; [rgba[i], rgba[i + 1], rgba[i + 2]] };
        assert_eq!(at(10, 10), stripes_ground(MosaicTheme::Light));
        assert_eq!(at(1360 + 30, 0), POCKET_STRIPES[0]);
        assert_eq!(at(1830 + 30, 0), POCKET_STRIPES[6]);
        assert_eq!(at(815 + 30, h - 1), POCKET_STRIPES[0]);
        assert_eq!(at(w - 5, h - 5), stripes_ground(MosaicTheme::Light));
        assert_eq!(stripes_ground(MosaicTheme::Oled), [0, 0, 0]);
    }
}
