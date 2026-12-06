use dslot_store::Platform;

use dslot_ui::own_overlay::{self, Place};
use dslot_ui::watomsk::{self, Shape};

use crate::settings::Bezel;

#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub enum VideoMode {
    #[default]
    Actual,
    /// Non-integer: the full panel height at the platform's own aspect ratio.
    Aspect,
    Stretch,
}

/// The official Slot bezel's window is cut for integer scale only, the
/// Watomsk overlays' for the full-height picture (integer fits inside it);
/// nothing can frame a stretched picture.
pub fn bezel_fits(bezel: Bezel, mode: VideoMode) -> bool {
    match bezel {
        Bezel::None => true,
        Bezel::Default => mode == VideoMode::Actual,
        _ => mode != VideoMode::Stretch,
    }
}

/// Whether the panel already has this system's shape (within 1%): the
/// picture then fills it and neither Screen Size nor a bezel is offered,
/// as GBA on the KONKR's 3:2 screen.
pub fn screen_fits(platform: Platform, panel: (u32, u32)) -> bool {
    // The handhelds' LCDs: the picture's own shape.
    let shape = if platform.handheld() || matches!(platform,
        Platform::Gg | Platform::Ngp | Platform::Ws | Platform::Lynx | Platform::Pokemini | Platform::Pico8) {
        let (w, h) = platform.picture();
        w as f32 / h as f32
    } else {
        4.0 / 3.0
    };
    let panel = panel.0.max(1) as f32 / panel.1.max(1) as f32;
    (panel / shape - 1.0).abs() < 0.01
}

/// Integer's cut, in the frame's own pixels per edge (Siham 2026-11-25):
/// up to 8 on home consoles, the overscan a TV hid (the RG Rotate shows
/// 240 of the SNES's 256 columns at 3x, as before 3.0.1); up to 4 on
/// handhelds, whose screens showed every pixel (issue #132: an upright
/// WonderSwan game at 5x on the Retroid Pocket Classic, 4 lines cut).
pub fn crop_limit(platform: Platform) -> f32 {
    match platform {
        Platform::Nes | Platform::Snes | Platform::Md | Platform::Sms
        | Platform::NeoGeo | Platform::Pce => 8.0,
        _ => 4.0,
    }
}

/// Where the picture lands on the real panel, in panel pixels: Integer is
/// the largest whole multiple that fits, Original Ratio the largest size at
/// the system's own shape, Stretch the whole panel. On the KONKR's 960x640
/// this is exactly the 3:2 frame's old geometry.
pub fn picture_rect(platform: Platform, mode: VideoMode, panel: (u32, u32)) -> [f32; 4] {
    let (pw, ph) = (panel.0.max(1) as f32, panel.1.max(1) as f32);
    let (w, h) = platform.picture();
    let (w, h) = (w as f32, h as f32);
    let fit = (pw / w).min(ph / h);
    let (dw, dh) = match mode {
        VideoMode::Actual => dslot_gfx::smart_integer_size((w as u32, h as u32), w / h, (pw, ph), crop_limit(platform)),
        VideoMode::Aspect => (w * fit, h * fit),
        VideoMode::Stretch => (pw, ph),
    };
    [((pw - dw) / 2.0).floor(), ((ph - dh) / 2.0).floor(), dw, dh]
}

/// How a Watomsk overlay sits on this panel.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum WatomskFit {
    /// His side frame drawn for `Shape`, its window over this rect.
    Side(Shape, [f32; 4]),
    /// The picture at the top of the screen (this rect), his logo centred
    /// in the band under it (GBA and Mega Drive on narrower screens).
    Band([f32; 4]),
    /// slot.'s own overlay for a 3.0 system, drawn around the picture at
    /// this rect (at the top of the screen for a band).
    Own(Place, [f32; 4]),
}

/// Under 4% of the panel on each side a frame would only cover the
/// picture's edge: no overlay there.
const ROOM: f32 = 0.04;
/// A band under the picture moved to the top needs 8% of the screen's
/// height, as the 3.0 systems' own (Siham 2026-11-27: every system, every
/// screen).
const BAND_ROOM: f32 = dslot_ui::own_overlay::MIN_BAR;

fn panel_aspect(panel: (u32, u32)) -> f32 {
    panel.0.max(1) as f32 / panel.1.max(1) as f32
}

/// A home console picture on `panel`, as dslot_gfx::fit_window draws it
/// (`top`: at the top of the screen instead of centred; `crop`: Integer's,
/// crop_limit).
pub fn home_rect(mode: VideoMode, aspect: f32, frame: (u32, u32), panel: (u32, u32), top: bool,
    crop: f32) -> [f32; 4]
{
    let (ow, oh) = (panel.0.max(1) as f32, panel.1.max(1) as f32);
    let (tw, th) = (frame.0.max(1) as f32, frame.1.max(1) as f32);
    let a = if aspect > 0.0 { aspect } else { tw / th };
    let (pw, ph) = match mode {
        VideoMode::Aspect => if oh * a <= ow { (oh * a, oh) } else { (ow, ow / a) },
        VideoMode::Actual => dslot_gfx::smart_integer_size(frame, a, (ow, oh), crop),
        VideoMode::Stretch => (ow, oh),
    };
    let y = if top && ph <= oh { 0.0 } else { (oh - ph) / 2.0 };
    [(ow - pw) / 2.0, y, pw, ph]
}

/// Where a 3.0 system's own overlay goes on `panel` (Siham 2026-11-21):
/// in the bars beside the Original Ratio picture when they are at least 8 %
/// of the screen's height, else in a band of at least as much under the
/// picture moved to the top, else nowhere. Never in Stretch. The window is
/// the picture of `mode` itself.
pub fn own_place(aspect: f32, frame: (u32, u32), mode: VideoMode, panel: (u32, u32), crop: f32)
    -> Option<(Place, [f32; 4])>
{
    if mode == VideoMode::Stretch { return None; }
    let (pw, ph) = (panel.0.max(1) as f32, panel.1.max(1) as f32);
    let full = home_rect(VideoMode::Aspect, aspect, frame, panel, false, crop);
    let min = own_overlay::MIN_BAR * ph;
    // The rule holds for the picture shown (3.2.2): an Integer picture
    // leaves room an Original Ratio one doesn't (the NGP on the RG Rotate).
    if full[3] >= ph - 0.5 {
        let pic = home_rect(mode, aspect, frame, panel, false, crop);
        (pic[0] >= min).then_some((Place::Side, pic))
    } else if full[2] >= pw - 0.5 {
        let pic = home_rect(mode, aspect, frame, panel, true, crop);
        (ph - pic[3] >= min).then_some((Place::Band, pic))
    } else {
        None
    }
}

/// The shapes a 3.0 system's picture takes: the WonderSwan's games are
/// also played upright.
fn own_aspects(platform: Platform) -> &'static [f32] {
    match platform {
        Platform::Sms => &[4.0 / 3.0],
        Platform::Gg => &[160.0 / 144.0],
        Platform::Ngp => &[160.0 / 152.0],
        Platform::Ws => &[224.0 / 144.0, 144.0 / 224.0],
        Platform::Lynx => &[160.0 / 102.0],
        Platform::Pokemini => &[96.0 / 64.0],
        Platform::Pico8 => &[1.0],
        _ => &[],
    }
}

/// The room a 3.0 system's own overlay has on `panel`, as a share of the
/// screen's height: its side bar or band at Original Ratio, the widest of
/// its shapes; 0 where it has none.
pub fn own_room(platform: Platform, panel: (u32, u32)) -> f32 {
    own_room_in(platform, panel, &[VideoMode::Aspect])
}

/// The same room, for whichever of Original Ratio and Integer leaves the
/// most (3.2.2: the NGP's band on the RG Rotate is an Integer one).
pub fn own_room_shown(platform: Platform, panel: (u32, u32)) -> f32 {
    own_room_in(platform, panel, &[VideoMode::Aspect, VideoMode::Actual])
}

fn own_room_in(platform: Platform, panel: (u32, u32), modes: &[VideoMode]) -> f32 {
    let (pw, ph) = (panel.0.max(1) as f32, panel.1.max(1) as f32);
    own_aspects(platform).iter().flat_map(|&aspect|
        modes.iter().filter_map(move |&mode| {
            let (place, pic) = own_place(aspect, platform.picture(), mode, panel,
                crop_limit(platform))?;
            Some(match place {
                Place::Side => pic[0] / ph,
                Place::Band => (ph - pic[3]) / ph,
            })
        })).fold(0.0, f32::max).min(pw / ph)
}

/// Whether a 3.0 system's own overlay fits its Original Ratio picture on
/// `panel` (before 3.2.2, the only one it was ever offered for).
pub fn own_fits_original_ratio(platform: Platform, panel: (u32, u32)) -> bool {
    own_aspects(platform).iter().any(|&aspect|
        own_place(aspect, platform.picture(), VideoMode::Aspect, panel, crop_limit(platform)).is_some())
}

/// Under this share of the height the bars are thin: the overlay is there
/// but starts OFF, as NES, SNES and Mega Drive on 3:2 screens (Siham
/// 2026-11-21).
pub const OWN_ROOM_ON: f32 = 0.10;

/// Where `bezel`'s Watomsk overlay goes (Siham's plan, 2026-11-03):
/// GB/GBC beside the Original Ratio picture (not on near-square screens);
/// GBA nowhere on 3:2, beside it on wider screens in Original Ratio
/// (Perfect_GBA's layout), at the bottom otherwise; NES/SNES/Mega Drive
/// beside the 4:3 picture on wider screens, nothing on 4:3, and on
/// narrower screens only the Mega Drive, at the bottom. Never in Stretch.
/// `home` is the console's display aspect and frame size.
pub fn watomsk_fit(bezel: Bezel, platform: Platform, mode: VideoMode, panel: (u32, u32),
    home: (f32, (u32, u32))) -> Option<WatomskFit>
{
    if !bezel_fits(bezel, mode) || !Bezel::list(platform).contains(&bezel) { return None; }
    if bezel.own(false).is_some() {
        let (place, pic) = own_place(home.0, home.1, mode, panel, crop_limit(platform))?;
        return Some(WatomskFit::Own(place, pic));
    }
    let design = bezel.watomsk()?;
    let a = panel_aspect(panel);
    let (pw, ph) = (panel.0 as f32, panel.1 as f32);
    let side = |window: [f32; 4]| (window[0] >= ROOM * pw)
        .then(|| WatomskFit::Side(watomsk::nearest_shape(design, panel), window));
    let band = |mut pic: [f32; 4]| {
        pic[1] = 0.0;
        (watomsk::has_band(design) && ph - pic[3] >= BAND_ROOM * ph).then_some(WatomskFit::Band(pic))
    };
    match platform {
        // Beside the picture; on a screen narrower than it, at the bottom
        // under the picture moved to the top (the RG Rotate).
        Platform::Gb | Platform::Gbc => {
            let full = picture_rect(platform, VideoMode::Aspect, panel);
            if full[3] >= ph - 0.5 { side(full) } else { band(picture_rect(platform, mode, panel)) }
        }
        Platform::Gba => {
            if screen_fits(platform, panel) { return None; }
            if a > 1.5 && mode == VideoMode::Aspect {
                side(picture_rect(platform, VideoMode::Aspect, panel))
            } else {
                band(picture_rect(platform, mode, panel))
            }
        }
        // Watomsk's Master System (slot.'s own is above).
        Platform::Nes | Platform::Snes | Platform::Md | Platform::NeoGeo | Platform::Pce
        | Platform::Sms => {
            if a > 4.0 / 3.0 * 1.01 {
                // Around the picture of the mode played: in Integer, the
                // overscaled picture's own (no frame over the game), or none
                // when it leaves too little room (Siham 2026-11-25).
                let pic = home_rect(if mode == VideoMode::Actual { mode } else { VideoMode::Aspect },
                    4.0 / 3.0, home.1, panel, false, crop_limit(platform));
                if pic[1] < -0.5 || pic[3] > ph + 0.5 { return None; }
                side(pic)
            } else if a < home.0 * 0.99 {
                // Under the picture of its own shape (an 8:7 one too) when
                // it leaves a band of 8% of the height.
                band(home_rect(mode, home.0, home.1, panel, true, crop_limit(platform)))
            } else {
                None
            }
        }
        // Their own overlays, above.
        Platform::Gg | Platform::Ngp | Platform::Ws | Platform::Lynx | Platform::Pokemini => None,
        // PICO-8's own overlays, above.
        Platform::Pico8 => None,
        Platform::Nds | Platform::N3ds | Platform::Psx | Platform::N64 | Platform::Psp | Platform::Dc | Platform::Gc | Platform::Switch | Platform::Ps2 | Platform::Wii => None,
    }
}

/// The room `bezel` has on `panel` at Original Ratio, as a share of the
/// screen's height: its side bar or its band; 0 where it has none. Under
/// OWN_ROOM_ON it starts OFF (bezels_3_2_by_room).
pub fn home_room(bezel: Bezel, platform: Platform, panel: (u32, u32)) -> f32 {
    let ph = panel.1.max(1) as f32;
    let home = (4.0 / 3.0, platform.picture());
    match watomsk_fit(bezel, platform, VideoMode::Aspect, panel, home) {
        Some(WatomskFit::Side(_, window)) => window[0] / ph,
        Some(WatomskFit::Band(pic)) => (ph - pic[3]) / ph,
        Some(WatomskFit::Own(..)) => own_room(platform, panel),
        None => 0.0,
    }
}

