//! slot.'s Default wallpapers (2.5): a mosaic for each shelf, drawn by Siham
//! for the four themes. A theme only changes two colours, the ground and
//! the line, so each shelf ships one 2048x2048 4-bit mask (how much of the
//! line a pixel is) and the colours below; the panel's own size is cut from
//! its centre, like any wallpaper, each panel pixel weighing the mask's
//! pixels by how much of them it covers. Blur and Halo come after, at the
//! panel's own pixels.

use std::sync::Mutex;

use crate::art;
use crate::wallpaper_scale::{self, Crop};

/// The shelves' keys, in wallpaper::SHELF_KEYS's order.
pub const MOSAIC_KEYS: [&str; 28] =
    ["GBA", "GB", "GBC", "NES", "SNES", "MD", "SMS", "GG", "NGP", "WS", "LYNX", "POKEMINI", "PICO8",
     "NEOGEO", "PCE", "NDS", "N3DS", "PSX", "N64", "PSP", "DC", "GC", "SWITCH", "PS2", "WII", "Recents", "Favorites", "GBAV"];

const MASKS: [&[u8]; 28] = [
    include_bytes!("../../../assets/wallpapers/GBA.png"),
    include_bytes!("../../../assets/wallpapers/GB.png"),
    include_bytes!("../../../assets/wallpapers/GBC.png"),
    include_bytes!("../../../assets/wallpapers/NES.png"),
    include_bytes!("../../../assets/wallpapers/SNES.png"),
    include_bytes!("../../../assets/wallpapers/MD.png"),
    // The six 3.0 systems' own drawings (Siham 2026-11-20).
    include_bytes!("../../../assets/wallpapers/SMS.png"),
    include_bytes!("../../../assets/wallpapers/GG.png"),
    include_bytes!("../../../assets/wallpapers/NGP.png"),
    include_bytes!("../../../assets/wallpapers/WS.png"),
    include_bytes!("../../../assets/wallpapers/LYNX.png"),
    include_bytes!("../../../assets/wallpapers/POKEMINI.png"),
    // PICO-8's sprites, drawn by tools/pico8-mould/wallpaper.py.
    include_bytes!("../../../assets/wallpapers/PICO8.png"),
    // Siham's Neo Geo and PC Engine drawings (2026-11-27), their Light
    // versions' lines.
    include_bytes!("../../../assets/wallpapers/NEOGEO.png"),
    include_bytes!("../../../assets/wallpapers/PCE.png"),
    // Dmussi fork: the DS's and 3DS's, drawn by tools/ds-mould/wallpaper.py.
    include_bytes!("../../../assets/wallpapers/NDS.png"),
    include_bytes!("../../../assets/wallpapers/N3DS.png"),
    include_bytes!("../../../assets/wallpapers/PSX.png"),
    include_bytes!("../../../assets/wallpapers/N64.png"),
    include_bytes!("../../../assets/wallpapers/PSP.png"),
    include_bytes!("../../../assets/wallpapers/DC.png"),
    include_bytes!("../../../assets/wallpapers/GC.png"),
    include_bytes!("../../../assets/wallpapers/SWITCH.png"),
    include_bytes!("../../../assets/wallpapers/PS2.png"),
    include_bytes!("../../../assets/wallpapers/WII.png"),
    include_bytes!("../../../assets/wallpapers/Recents.png"),
    include_bytes!("../../../assets/wallpapers/Favorites.png"),
    include_bytes!("../../../assets/wallpapers/GBAV.png"),
];

/// The four themes a mosaic is coloured for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MosaicTheme { Original, Light, Dark, Oled }

/// Ground, then line, for Original, Light, Dark and OLED, read off Siham's
/// PNGs (each is exactly ground + mask x (line - ground)).
const COLOURS: [[[[u8; 3]; 2]; 4]; 28] = [
    // GBA
    [[[196, 198, 228], [145, 147, 182]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [67, 67, 73]], [[0, 0, 0], [50, 50, 56]]],
    // GB
    [[[202, 211, 168], [149, 163, 112]], [[238, 233, 222], [180, 171, 157]], [[22, 22, 24], [67, 67, 73]], [[0, 0, 0], [50, 50, 57]]],
    // GBC
    [[[243, 227, 160], [191, 167, 99]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // NES
    [[[228, 205, 203], [177, 152, 150]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // SNES
    [[[205, 211, 222], [152, 161, 178]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // MD
    [[[88, 90, 96], [134, 140, 152]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // SMS: Alex Kidd, Wonder Boy and Opa-Opa on pink.
    [[[220, 196, 192], [169, 145, 141]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // GG: Tails, Arle and Carbuncle on sea green.
    [[[196, 217, 213], [145, 170, 164]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // NGP: Terry, Nakoruru and Athena on pale blue.
    [[[207, 219, 232], [155, 170, 190]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // WS: the WonderSwan's consoles, carts and origami swans on lilac.
    [[[219, 209, 230], [167, 154, 183]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // LYNX: Toki, Chip and Louie on sand.
    [[[232, 214, 182], [183, 161, 125]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // POKEMINI: the Pokémon mini's consoles, carts and balls on lime.
    [[[215, 223, 175], [162, 175, 121]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // PICO8: its sprites on peach.
    [[[236, 214, 200], [190, 160, 146]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // NEOGEO: Terry, Nakoruru, Marco and Fio in gold on charcoal.
    [[[51, 50, 54], [185, 156, 113]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // PCE: Bonk, Bomberman and Air Zonk on warm ivory.
    [[[242, 226, 202], [157, 123, 87]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // NDS: steel grey (Dmussi fork).
    [[[206, 208, 214], [150, 153, 162]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // N3DS: a cool red-tinted white (Dmussi fork).
    [[[232, 214, 216], [184, 150, 154]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // PSX: discs, cases and pads on a cool grey (D-Slot).
    [[[210, 212, 220], [152, 156, 170]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // N64: cartridges and pads on a sage grey (D-Slot).
    [[[214, 218, 206], [160, 166, 150]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // PSP: UMDs and handhelds on a blue grey (D-Slot).
    [[[206, 212, 226], [150, 158, 180]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // DC: discs, caddies and pads on a warm sand (D-Slot).
    [[[232, 220, 208], [186, 166, 146]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // GC: small discs, cases and pads on lilac (D-Slot).
    [[[214, 208, 228], [160, 150, 182]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // SWITCH: game cards and handhelds on a warm red-tinted white (D-Slot).
    [[[236, 212, 210], [190, 148, 146]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // PS2: discs, cases and pads on a midnight-tinted blue (D-Slot).
    [[[204, 210, 232], [142, 152, 190]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // WII: discs, cases and wands on a cool white (D-Slot).
    [[[226, 234, 238], [162, 180, 190]], [[238, 233, 222], [181, 172, 158]], [[22, 22, 24], [66, 66, 73]], [[0, 0, 0], [50, 50, 56]]],
    // Recents
    [[[211, 216, 223], [155, 164, 177]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // Favorites
    [[[229, 215, 186], [180, 161, 125]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
    // GBAV
    [[[216, 206, 231], [163, 151, 181]], [[238, 233, 222], [183, 174, 160]], [[22, 22, 24], [65, 65, 71]], [[0, 0, 0], [48, 48, 54]]],
];

/// How soft Blur 30 % is (the Default Blur of 2.5's first betas): the
/// blur's spread as a share of the width. Softer than the wood's, so the
/// drawings still read (Siham 2026-11-18).
const BLUR_SPREAD: f32 = 0.0025;
const BLUR_SPREAD_AT: f32 = 30.0;

/// Masks already cut to a size: a theme change only recolours them.
static CUT: Mutex<Vec<(usize, u32, u32, Vec<u8>)>> = Mutex::new(Vec::new());

/// The mask of shelf `shelf`, cut from its centre to w x h, one byte a pixel.
fn mask(shelf: usize, w: u32, h: u32) -> Option<Vec<u8>> {
    if w == 0 || h == 0 { return None; }
    if let Some((_, _, _, cut)) = CUT.lock().unwrap_or_else(|e| e.into_inner()).iter()
        .find(|(s, cw, ch, _)| *s == shelf && *cw == w && *ch == h) {
        return Some(cut.clone());
    }
    let (rgba, sw, sh) = art::decode_png_bytes(MASKS.get(shelf)?)?;
    let source: Vec<u8> = rgba.chunks_exact(4).map(|p| p[0]).collect();
    drop(rgba);
    let cut = wallpaper_scale::sample::<1>(&source, sw, sh, Crop::cover(sw, sh, w, h)?, w, h)?;
    let mut cache = CUT.lock().unwrap_or_else(|e| e.into_inner());
    // One size at a time (the RG Rotate turns): a new size drops the others.
    cache.retain(|(_, cw, ch, _)| *cw == w && *ch == h);
    // A General and a shelf worker may finish the same mask together.
    if !cache.iter().any(|(s, _, _, _)| *s == shelf) {
        cache.push((shelf, w, h, cut.clone()));
    }
    Some(cut)
}

/// D-Slot's style for the Default wallpaper, over the themes' own: one
/// drawing on every shelf, a colour of the player's, and how dark it is.
/// All zero is slot.'s: each shelf's own drawing in its theme's colours.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct MosaicStyle {
    /// 0: each shelf's own drawing; n: MOSAIC_KEYS[n - 1]'s on every shelf.
    pub drawing: u8,
    /// 0: the shelf's own colour; n: ACCENTS[n - 1].
    pub accent: u8,
    /// 0 Normal (a light ground), 1 Medium, 2 Dark.
    pub tone: u8,
    /// The slot bar keeps its theme's colours under an accent (Bar Colour:
    /// Theme); false, it takes the accent's.
    pub theme_bar: bool,
}

/// The accents' names, hues (degrees) and how much colour they carry.
pub const ACCENTS: [(&str, f32, f32); 9] = [
    ("Yellow", 48.0, 1.0), ("Orange", 27.0, 1.0), ("Red", 4.0, 1.0), ("Pink", 335.0, 1.0),
    ("Purple", 268.0, 1.0), ("Blue", 218.0, 1.0), ("Teal", 178.0, 1.0), ("Green", 105.0, 1.0),
    ("Grey", 240.0, 0.08),
];

static STYLE: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);

impl MosaicStyle {
    pub fn bits(self) -> u32 {
        u32::from(self.drawing) | u32::from(self.accent) << 8 | u32::from(self.tone) << 16
            | u32::from(self.theme_bar) << 24
    }
    pub fn from_bits(bits: u32) -> Self {
        Self { drawing: bits as u8, accent: (bits >> 8) as u8, tone: (bits >> 16) as u8,
            theme_bar: bits >> 24 & 1 == 1 }
    }
}

/// The style every mosaic is drawn with from now on (the wallpapers on
/// screen are remade by whoever changes it).
pub fn set_mosaic_style(style: MosaicStyle) {
    STYLE.store(style.bits(), std::sync::atomic::Ordering::Release);
}

pub fn mosaic_style() -> MosaicStyle {
    MosaicStyle::from_bits(STYLE.load(std::sync::atomic::Ordering::Acquire))
}

fn hsl(hue: f32, sat: f32, light: f32) -> [u8; 3] {
    let c = (1.0 - (2.0 * light - 1.0).abs()) * sat;
    let h = hue.rem_euclid(360.0) / 60.0;
    let x = c * (1.0 - (h % 2.0 - 1.0).abs());
    let (r, g, b) = match h as u32 { 0 => (c, x, 0.0), 1 => (x, c, 0.0), 2 => (0.0, c, x),
        3 => (0.0, x, c), 4 => (x, 0.0, c), _ => (c, 0.0, x) };
    let m = light - c / 2.0;
    [r, g, b].map(|v| ((v + m) * 255.0).round().clamp(0.0, 255.0) as u8)
}

/// A colour's hue (degrees) and how much colour it carries next to the
/// Game Boy Color's yellow ground, which the tones were read off.
fn hue_of(rgb: [u8; 3]) -> (f32, f32) {
    let [r, g, b] = rgb.map(|v| v as f32 / 255.0);
    let (max, min) = (r.max(g).max(b), r.min(g).min(b));
    let (d, l) = (max - min, (max + min) / 2.0);
    if d < 1e-4 { return (0.0, 0.0); }
    let hue = if max == r { ((g - b) / d).rem_euclid(6.0) } else if max == g { (b - r) / d + 2.0 }
        else { (r - g) / d + 4.0 } * 60.0;
    let sat = d / (1.0 - (2.0 * l - 1.0).abs()).max(1e-4);
    (hue, (sat / 0.78).min(1.0))
}

/// Ground and line of a hue in a tone. Normal is the Game Boy Color's
/// Original mosaic when the hue is its yellow.
fn toned(hue: f32, colour: f32, tone: u8) -> [[u8; 3]; 2] {
    match tone {
        1 => [hsl(hue, 0.42 * colour, 0.47), hsl(hue, 0.50 * colour, 0.64)],
        2 => [hsl(hue, 0.32 * colour, 0.12), hsl(hue, 0.42 * colour, 0.31)],
        _ => [hsl(hue, 0.78 * colour, 0.79), hsl(hue, 0.42 * colour, 0.57)],
    }
}

/// Ground, then line, of shelf `shelf` in `theme` as the style has them.
fn colours(shelf: usize, theme: MosaicTheme) -> Option<[[u8; 3]; 2]> {
    let own = COLOURS.get(shelf)?;
    let style = mosaic_style();
    Some(match style.accent {
        // The shelf's own: its theme's as slot. has them, or its Original
        // colour's hue in another tone.
        0 if style.tone == 0 => own[theme as usize],
        0 => {
            let (hue, colour) = hue_of(own[MosaicTheme::Original as usize][0]);
            toned(hue, colour, style.tone)
        }
        n => {
            let (_, hue, colour) = ACCENTS[(usize::from(n) - 1).min(ACCENTS.len() - 1)];
            toned(hue, colour, style.tone)
        }
    })
}

/// The slot bar's plastic under a hue in a tone: the hue again, deeper
/// than its ground so the bar stands off the wallpaper and holds the
/// clock's ink.
fn bar_toned(hue: f32, colour: f32, tone: u8) -> [u8; 3] {
    match tone {
        1 => hsl(hue, 0.40 * colour, 0.25),
        2 => hsl(hue, 0.34 * colour, 0.24),
        _ => hsl(hue, 0.46 * colour, 0.33),
    }
}

/// The slot bar's colour under the style's accent, so the shelf reads as
/// one colour scheme; None keeps the theme's bar (no accent, or Bar
/// Colour: Theme).
pub fn mosaic_bar() -> Option<[u8; 3]> {
    let style = mosaic_style();
    if style.accent == 0 || style.theme_bar { return None; }
    let (_, hue, colour) = ACCENTS[(usize::from(style.accent) - 1).min(ACCENTS.len() - 1)];
    Some(bar_toned(hue, colour, style.tone))
}

/// How far apart two colours are for reading (WCAG's contrast ratio).
fn contrast(a: [u8; 3], b: [u8; 3]) -> f32 {
    let light = |c: [u8; 3]| {
        let [r, g, b] = c.map(|v| { let v = v as f32 / 255.0;
            if v <= 0.04045 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) } });
        0.2126 * r + 0.7152 * g + 0.0722 * b
    };
    let (a, b) = (light(a), light(b));
    (a.max(b) + 0.05) / (a.min(b) + 0.05)
}

/// Whether the clock and the words on a bar of this colour are black
/// (true) or white: whichever reads better.
pub fn bar_takes_dark_ink(bar: [u8; 3]) -> bool {
    contrast(bar, [0; 3]) > contrast(bar, [255; 3])
}

/// Draw::Ink's colours for a bar texture whose plastic is `body` bright
/// (0..1), so that plastic comes out `bar` and its relief keeps its
/// shading: paper is the bar's darkest, ink its brightest. A dark
/// plastic's faint grain is not stretched past a mid one's.
pub fn bar_ink_map(bar: [u8; 3], body: f32) -> ([f32; 3], [f32; 3]) {
    let at = (body * 1.04).clamp(0.02, 1.0);
    let bar = bar.map(|v| v as f32 / 255.0);
    let slope = bar.map(|v| v / at.max(0.45));
    let paper = [0, 1, 2].map(|i| (bar[i] - slope[i] * at).max(0.0));
    (paper, [0, 1, 2].map(|i| paper[i] + slope[i]))
}

/// Shelf `shelf`'s ground colour in `theme`: the words over it turn dark
/// when it is light.
pub fn mosaic_ground(shelf: usize, theme: MosaicTheme) -> Option<[u8; 3]> {
    colours(shelf, theme).map(|c| c[0])
}

/// How a mosaic is drawn: its Halo and Blur, in percent (0 to 100).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct MosaicLook { pub halo: u8, pub blur: u8 }
impl MosaicLook {
    pub const SHARP: Self = Self { halo: 0, blur: 0 };
}

/// Halo 70 % (2.5's first Default Halo): the lines kept sharp but faint, in
/// a wide soft glow (Siham 2026-11-18). The glow's spread as a share of the
/// width, and how much of the line and of the glow is drawn at 70 %.
const HALO_SPREAD: f32 = 0.0052;
const HALO_LINE: f32 = 0.45;
const HALO_GLOW: f32 = 0.9;
const HALO_AT: f32 = 70.0;

/// Shelf `shelf`'s mosaic in `theme` at w x h, RGBA, as `look` draws it.
pub fn mosaic(shelf: usize, theme: MosaicTheme, look: MosaicLook, w: u32, h: u32) -> Option<Vec<u8>> {
    let [ground, line] = colours(shelf, theme)?;
    let drawing = match mosaic_style().drawing {
        0 => shelf,
        n => (usize::from(n) - 1).min(MASKS.len() - 1),
    };
    let mut mask = mask(drawing, w, h)?;
    if look.halo > 0 {
        let k = look.halo.min(100) as f32 / HALO_AT;
        let (line_part, glow_part) = (1.0 - (1.0 - HALO_LINE) * k, HALO_GLOW * k);
        let mut glow: Vec<u8> = mask.iter().flat_map(|m| [*m, *m, *m, 255]).collect();
        soften(&mut glow, w as usize, h as usize, (w as f32 * HALO_SPREAD).round().max(1.0) as usize);
        for (m, g) in mask.iter_mut().zip(glow.chunks_exact(4)) {
            let v = line_part * *m as f32 + glow_part * g[0] as f32;
            *m = v.round().clamp(0.0, 255.0) as u8;
        }
    }
    let mut rgba = vec![255u8; mask.len() * 4];
    for (px, m) in rgba.chunks_exact_mut(4).zip(&mask) {
        let m = *m as f32 / 255.0;
        for c in 0..3 {
            px[c] = (ground[c] as f32 + m * (line[c] as f32 - ground[c] as f32)).round() as u8;
        }
    }
    blur_wallpaper(&mut rgba, w, h, look.blur);
    Some(rgba)
}

/// Any wallpaper (a mosaic, the wood, an image) softened by Blur
/// `percent`: 0 leaves it sharp, 30 is 2.5's first Default Blur, and the
/// spread grows faster than the percentage so 100 is a real blur.
pub fn blur_wallpaper(rgba: &mut [u8], w: u32, h: u32, percent: u8) {
    let Some(r) = blur_radius(w, percent) else { return };
    if rgba.len() < (w as usize) * (h as usize) * 4 { return; }
    soften(rgba, w as usize, h as usize, r);
}

fn blur_radius(w: u32, percent: u8) -> Option<usize> {
    if percent == 0 { return None; }
    let k = percent.min(100) as f32 / BLUR_SPREAD_AT;
    Some((w as f32 * BLUR_SPREAD * k.powf(1.5)).round().max(1.0) as usize)
}

/// At the panel's own size, for the carousel.
pub fn mosaic_native(shelf: usize, theme: MosaicTheme, look: MosaicLook) -> Option<Vec<u8>> {
    mosaic(shelf, theme, look, crate::native_w(), crate::native_h())
}

/// Three box blurs of radius `r` each way: close to a Gaussian.
pub(crate) fn soften(rgba: &mut [u8], w: usize, h: usize, r: usize) {
    if w == 0 || h == 0 { return; }
    let mut line = Vec::new();
    for _ in 0..3 {
        for y in 0..h {
            box_pass(rgba, y * w * 4, 4, w, r, &mut line);
        }
        for x in 0..w {
            box_pass(rgba, x * 4, w * 4, h, r, &mut line);
        }
    }
}

/// One box blur along `n` pixels from `start`, `step` bytes apart, edges held.
fn box_pass(rgba: &mut [u8], start: usize, step: usize, n: usize, r: usize, line: &mut Vec<[u32; 3]>) {
    line.clear();
    line.extend((0..n).map(|i| {
        let p = &rgba[start + i * step..][..3];
        [p[0] as u32, p[1] as u32, p[2] as u32]
    }));
    let at = |i: isize| line[i.clamp(0, n as isize - 1) as usize];
    let width = (2 * r + 1) as u32;
    let mut sum = [0u32; 3];
    for i in -(r as isize)..=(r as isize) {
        let p = at(i);
        for c in 0..3 { sum[c] += p[c]; }
    }
    for i in 0..n {
        let p = &mut rgba[start + i * step..][..3];
        for c in 0..3 { p[c] = ((sum[c] + width / 2) / width) as u8; }
        let (add, gone) = (at(i as isize + r as isize + 1), at(i as isize - r as isize));
        for c in 0..3 { sum[c] = sum[c] + add[c] - gone[c]; }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn invalid_panels_and_shelves_are_rejected() {
        assert!(mosaic(0, MosaicTheme::Dark, MosaicLook::SHARP, 0, 480).is_none());
        assert!(mosaic(0, MosaicTheme::Dark, MosaicLook::SHARP, 480, 0).is_none());
        assert!(mosaic(MOSAIC_KEYS.len(), MosaicTheme::Dark, MosaicLook::SHARP, 480, 320).is_none());
    }

    #[test]
    fn blur_kernel_is_unchanged() {
        let mut row: Vec<u8> = [0u8, 0, 0, 0, 255, 0, 0, 0, 0].into_iter()
            .flat_map(|v| [v, v, v, 255]).collect();
        blur_wallpaper(&mut row, 9, 1, 30);
        assert_eq!(row.chunks_exact(4).map(|p| p[0]).collect::<Vec<_>>(), [0, 9, 28, 57, 66, 57, 28, 9, 0]);
        assert!(row.chunks_exact(4).all(|p| p[3] == 255));
        for w in [640u32, 720, 960, 1080, 1920] {
            assert_eq!(blur_radius(w, 30), Some((w as f32 * 0.0025).round().max(1.0) as usize));
        }
    }

    #[test]
    fn every_shelf_has_its_mosaic_in_every_theme() {
        for shelf in 0..MOSAIC_KEYS.len() {
            for theme in [MosaicTheme::Original, MosaicTheme::Light, MosaicTheme::Dark, MosaicTheme::Oled] {
                let image = mosaic(shelf, theme, MosaicLook::SHARP, 480, 320).expect("mask decodes");
                assert_eq!(image.len(), 480 * 320 * 4);
                let [ground, line] = COLOURS[shelf][theme as usize];
                // Mostly ground, with some line drawn over it.
                let near = |p: &[u8], c: [u8; 3]| p.iter().zip(c).all(|(a, b)| a.abs_diff(b) <= 2);
                let grounds = image.chunks_exact(4).filter(|p| near(p, ground)).count();
                assert!(grounds > 480 * 320 / 2, "{} {theme:?}", MOSAIC_KEYS[shelf]);
                assert!(image.chunks_exact(4).any(|p| !near(p, ground)), "{}", MOSAIC_KEYS[shelf]);
                assert_ne!(ground, line);
            }
        }
    }

    #[test]
    fn the_blur_softens_and_keeps_the_colours() {
        let sharp = mosaic(3, MosaicTheme::Light, MosaicLook::SHARP, 480, 320).unwrap();
        let soft = mosaic(3, MosaicTheme::Light, MosaicLook { halo: 0, blur: 30 }, 480, 320).unwrap();
        let edges = |img: &[u8]| img.chunks_exact(4).collect::<Vec<_>>().windows(2)
            .map(|p| p[0][1].abs_diff(p[1][1]) as u64).sum::<u64>();
        assert!(edges(&soft) * 3 < edges(&sharp) * 2);
        let mean = |img: &[u8]| img.chunks_exact(4).map(|p| p[1] as u64).sum::<u64>() / (480 * 320);
        assert!(mean(&soft).abs_diff(mean(&sharp)) <= 2);
    }

    #[test]
    fn the_halo_keeps_the_lines_and_glows_around_them() {
        let sharp = mosaic(3, MosaicTheme::Dark, MosaicLook::SHARP, 480, 320).unwrap();
        let halo = mosaic(3, MosaicTheme::Dark, MosaicLook { halo: 70, blur: 0 }, 480, 320).unwrap();
        let ground = COLOURS[3][MosaicTheme::Dark as usize][0];
        let lit = |img: &[u8]| img.chunks_exact(4).filter(|p| p[1].abs_diff(ground[1]) > 2).count();
        // The glow reaches past the lines...
        assert!(lit(&halo) > lit(&sharp) * 3 / 2);
        // ...and the lines are still there: brightest where the sharp one is.
        let peak = |img: &[u8]| img.chunks_exact(4).map(|p| p[1]).max().unwrap();
        assert!(peak(&halo) >= ground[1] + (peak(&sharp) - ground[1]) / 2);
    }

    #[test]
    fn any_screen_shape_is_filled() {
        for (w, h) in [(720, 720), (960, 640), (1024, 768), (1920, 1080), (1080, 1920), (2560, 1600)] {
            let image = mosaic(0, MosaicTheme::Dark, MosaicLook::SHARP, w, h).unwrap();
            assert_eq!(image.len(), (w * h * 4) as usize);
        }
    }

    #[test]
    fn blur_and_halo_grow_with_their_percentage() {
        // 30 % is 2.5's first Default Blur at its width; 10 % stays gentle.
        assert_eq!(blur_radius(720, 30), Some(2));
        assert_eq!(blur_radius(720, 0), None);
        assert!(blur_radius(720, 100).unwrap() >= 10);
        assert!(blur_radius(720, 10).unwrap() <= blur_radius(720, 30).unwrap());
        let edges = |img: &[u8]| img.chunks_exact(4).collect::<Vec<_>>().windows(2)
            .map(|p| p[0][1].abs_diff(p[1][1]) as u64).sum::<u64>();
        let at = |blur| mosaic(3, MosaicTheme::Light, MosaicLook { halo: 0, blur }, 480, 320).unwrap();
        assert!(edges(&at(100)) < edges(&at(50)) && edges(&at(50)) < edges(&at(10)));
        let ground = COLOURS[3][MosaicTheme::Dark as usize][0];
        let lit = |halo| mosaic(3, MosaicTheme::Dark, MosaicLook { halo, blur: 0 }, 480, 320).unwrap()
            .chunks_exact(4).filter(|p| p[1].abs_diff(ground[1]) > 2).count();
        assert!(lit(100) > lit(40) && lit(40) > lit(0));
        // Any wallpaper: a flat image keeps its colour.
        let mut flat = vec![90u8; 64 * 48 * 4];
        blur_wallpaper(&mut flat, 64, 48, 100);
        assert!(flat.iter().all(|v| *v == 90));
    }

    #[test]
    fn a_style_puts_one_drawing_and_one_colour_on_every_shelf() {
        // The tones were read off the Game Boy Color's own yellow mosaic.
        let [ground, line] = toned(48.0, 1.0, 0);
        let near = |a: [u8; 3], b: [u8; 3]| a.iter().zip(b).all(|(x, y)| x.abs_diff(y) <= 10);
        assert!(near(ground, COLOURS[2][0][0]) && near(line, COLOURS[2][0][1]), "{ground:?} {line:?}");
        let luma = |c: [u8; 3]| (299 * c[0] as u32 + 587 * c[1] as u32 + 114 * c[2] as u32) / 1000;
        for (_, hue, colour) in ACCENTS {
            let tones: Vec<_> = (0..3).map(|tone| toned(hue, colour, tone)).collect();
            // Normal, Medium, Dark: each ground darker than the last, and
            // the line always apart from its ground.
            assert!(luma(tones[0][0]) > luma(tones[1][0]) + 40 && luma(tones[1][0]) > luma(tones[2][0]) + 40);
            for [ground, line] in &tones { assert!(luma(*ground).abs_diff(luma(*line)) >= 25); }
        }
        for theme_bar in [false, true] {
            let style = MosaicStyle { drawing: 3, accent: 6, tone: 2, theme_bar };
            assert_eq!(MosaicStyle::from_bits(style.bits()), style);
        }
        assert_eq!(MosaicStyle::from_bits(0), MosaicStyle::default());
        // A hue read back from a colour made of it.
        let (hue, colour) = hue_of(hsl(218.0, 0.78, 0.79));
        assert!((hue - 218.0).abs() < 3.0 && colour > 0.9, "{hue} {colour}");
    }

    #[test]
    fn the_slot_bar_takes_the_accent_and_keeps_its_ink_readable() {
        // The bar's colour is the accent's in every theme (Dark, Light,
        // Original, OLED: toned() does not look at the theme), so nine
        // accents by three tones is every case.
        for (name, hue, colour) in ACCENTS {
            for tone in 0..3 {
                let bar = bar_toned(hue, colour, tone);
                // The clock's ink as footer_ink has it: black or white.
                let ink = if bar_takes_dark_ink(bar) { [0; 3] } else { [255; 3] };
                assert!(contrast(bar, ink) >= 4.5, "{name} tone {tone}: {bar:?} {}", contrast(bar, ink));
                // Apart from the wallpaper it sits on, and of its hue.
                let [ground, _] = toned(hue, colour, tone);
                assert!(contrast(bar, ground) >= 1.25, "{name} tone {tone}: {bar:?} on {ground:?}");
                if colour > 0.5 {
                    let turn = (hue_of(bar).0 - hue).rem_euclid(360.0);
                    assert!(turn.min(360.0 - turn) < 4.0, "{name} tone {tone}");
                }
                // A bar's plastic, dark or light, comes out that colour;
                // its shadows never brighter, its lights never darker.
                for body in [0.12f32, 0.35, 0.6, 0.9] {
                    let (paper, ink) = bar_ink_map(bar, body);
                    for i in 0..3 {
                        let at = paper[i] + (ink[i] - paper[i]) * body * 1.04;
                        assert!((at * 255.0 - bar[i] as f32).abs() < 1.0, "{name} {body}");
                        assert!(paper[i] >= 0.0 && paper[i] <= at + 1e-4 && ink[i] >= at - 1e-4);
                    }
                }
            }
        }
        // No accent, or Bar Colour: Theme, keeps the theme's bar.
        assert!(!MosaicStyle::default().theme_bar && contrast([0; 3], [255; 3]) > 20.9);
    }
}
