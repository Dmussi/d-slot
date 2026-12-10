//! The chosen cart's RetroAchievements badge on the shelf (D-Slot, Dmussi
//! 2026-12-06): a small pill, a cup and "12/45", gold when the game is
//! mastered, its cup alone gold when beaten. The numbers are
//! crate::achievements', from the copy of the account that Android keeps
//! (ra-profile.json): looked at once a second at most, read again only
//! when it changed, and a game sought only when the chosen cart changes.
//! No account, or a game without progress: nothing is drawn.
use super::*;
use super::shelves_grid::panel;
use crate::achievements::{Award, Badge};

type Face = (dslot_gfx::TexId, u32, u32);

/// The pill, canvas pixels: its height, its words' line, its cup.
const PILL_H: f32 = 18.0;
const TEXT_H: f32 = 15.0;
const CUP: f32 = 11.0;
const PILL_PAD: f32 = 7.0;
const CUP_GAP: f32 = 3.0;
/// The room between the pill and the title under it.
const PILL_GAP: f32 = 2.0;
/// How far the pill hangs under the chosen cart's frame on the grid.
const GRID_DROP: f32 = 4.0;
/// The cup's texture, texels a side.
const CUP_N: u32 = 44;
/// A favourite's star's gold, and a darker one for light grounds.
const GOLD: [f32; 3] = [0.965, 0.765, 0.173];
const DARK_GOLD: [f32; 3] = [0.66, 0.45, 0.0];
/// The words on the gold pill.
const ON_GOLD: [f32; 3] = [0.17, 0.115, 0.0];

/// A menu face's blank margin at each side, as a part of its height.
const PAD: f32 = dslot_ui::MENU_PAD as f32 / 40.0;

#[derive(Default)]
pub(super) struct State {
    progress: crate::achievements::Progress,
    /// The file's stamp the games were read at, and when it was last looked at.
    stamp: u128,
    looked: Option<Instant>,
    /// The cart the badge was sought for, and what was found.
    sought: Option<PathBuf>,
    badge: Option<Badge>,
    /// The numbers' face and what it says; its texture is kept and redrawn.
    face: Option<(u32, u32, Face)>,
    cup: Option<dslot_gfx::TexId>,
    corners: Option<[dslot_gfx::TexId; 4]>,
    /// The chosen cart is a game Peanuts Native built (a .nup), and the
    /// NATIVE tag's face (Diego 2026-12-10: it and the game's ROM are two
    /// carts of one name, told apart by this).
    native: bool,
    native_face: Option<Face>,
}

/// Between the NATIVE tag and the achievements' pill.
const TAG_GAP: f32 = 5.0;

impl State {
    /// A window closed: the account may have changed.
    pub(super) fn look_again(&mut self) {
        self.looked = None;
    }
}

/// The cup, white on nothing: a bowl with two handles, a stem and a foot.
/// D-Slot's own drawing, tinted where it is drawn.
fn cup_pixels() -> Vec<u8> {
    const SUB: u32 = 4;
    let inside = |x: f32, y: f32| {
        let dx = (x - 0.5).abs();
        // The bowl: straight at the rim, round at the bottom.
        let bowl = (0.10..=0.58).contains(&y) && {
            let t = ((y - 0.10) / 0.48).clamp(0.0, 1.0);
            dx <= 0.27 * (1.0 - t.powi(3)).max(0.0).sqrt()
        };
        // A handle each side, a ring behind the bowl.
        let d = ((dx - 0.27).powi(2) + (y - 0.27).powi(2)).sqrt();
        let handle = (0.085..=0.16).contains(&d);
        let stem = dx <= 0.05 && (0.55..=0.76).contains(&y);
        let foot = dx <= 0.20 && (0.76..=0.88).contains(&y);
        bowl || handle || stem || foot
    };
    let mut rgba = vec![255u8; (CUP_N * CUP_N * 4) as usize];
    for py in 0..CUP_N {
        for px in 0..CUP_N {
            let mut hits = 0;
            for sy in 0..SUB {
                for sx in 0..SUB {
                    let x = (px as f32 + (sx as f32 + 0.5) / SUB as f32) / CUP_N as f32;
                    let y = (py as f32 + (sy as f32 + 0.5) / SUB as f32) / CUP_N as f32;
                    hits += u32::from(inside(x, y));
                }
            }
            rgba[((py * CUP_N + px) * 4 + 3) as usize] = (hits * 255 / (SUB * SUB)) as u8;
        }
    }
    rgba
}

/// The pill's width around words `text_w` wide.
fn pill_width(text_w: f32) -> f32 {
    PILL_PAD + CUP + CUP_GAP + text_w + PILL_PAD + 1.0
}

/// The pill's place on the carousel: in the middle, just over the title's
/// line, under the chosen cart.
fn pill_rect(width: f32, pill_w: f32) -> [f32; 4] {
    let title_top = dslot_ui::slot_title_top();
    [((width - pill_w) / 2.0).round(), title_top - PILL_GAP - PILL_H, pill_w, PILL_H]
}

/// The pill's place on the grid, whose last row comes down to the title:
/// on the chosen cart's frame, across the middle of its lower edge.
fn grid_pill_rect([x, y, w, h]: [f32; 4], pill_w: f32) -> [f32; 4] {
    [(x + (w - pill_w) / 2.0).round(), y + h - PILL_H + GRID_DROP, pill_w, PILL_H]
}

impl Engine {
    /// The chosen cart's badge, ready to draw: the account read again when
    /// its file changed, the game sought when another cart is chosen, the
    /// numbers' face made when they change.
    pub(super) fn prepare_shelf_badge(&mut self) {
        let native = self.shelves.get(self.active).and_then(|shelf| shelf.carts.get(shelf.index))
            .is_some_and(|cart| crate::runtime::shelf_badge::native_game(&cart.rom));
        self.shelf_badge.native = native;
        if native {
            if self.shelf_badge.corners.is_none() { self.shelf_badge.corners = Some(self.round_corners()); }
            if self.shelf_badge.native_face.is_none() {
                let face = quick_value_face("NATIVE", true);
                self.shelf_badge.native_face = Some((self.gpu.create_face(&face), face.w, face.h));
            }
        }
        if self.shelf_badge.looked.is_none_or(|at| at.elapsed().as_millis() >= 1000) {
            self.shelf_badge.looked = Some(Instant::now());
            let root = PATHS.lock().unwrap_or_else(|e| e.into_inner()).as_ref().map(|(root, _)| root.clone());
            let stamp = root.as_deref().map_or(0, crate::achievements::stamp);
            if stamp != self.shelf_badge.stamp {
                self.shelf_badge.stamp = stamp;
                self.shelf_badge.progress = root.as_deref().map(crate::achievements::load).unwrap_or_default();
                self.shelf_badge.sought = None;
            }
        }
        if self.shelf_badge.progress.is_empty() {
            self.shelf_badge.badge = None;
            return;
        }
        let Some(cart) = self.shelves.get(self.active).and_then(|shelf| shelf.carts.get(shelf.index)) else {
            self.shelf_badge.badge = None;
            self.shelf_badge.sought = None;
            return;
        };
        if self.shelf_badge.sought.as_deref() != Some(cart.rom.as_path()) {
            // The title LAUNCH WITH gives RetroAchievements.kt (selected_export).
            self.shelf_badge.badge = self.shelf_badge.progress.badge_for(cart.platform, cart.navigation_title());
            self.shelf_badge.sought = Some(cart.rom.clone());
        }
        let Some(badge) = self.shelf_badge.badge else { return };
        if self.shelf_badge.corners.is_none() { self.shelf_badge.corners = Some(self.round_corners()); }
        if self.shelf_badge.cup.is_none() {
            self.shelf_badge.cup = Some(self.gpu.create_texture(CUP_N, CUP_N, &cup_pixels()));
        }
        if self.shelf_badge.face.is_some_and(|(earned, total, _)| (earned, total) == (badge.earned, badge.total)) { return; }
        let face = quick_value_face(&badge.text(), true);
        let tex = match self.shelf_badge.face {
            Some((_, _, (tex, _, _))) => { self.gpu.update_face(tex, &face); tex }
            None => self.gpu.create_face(&face),
        };
        self.shelf_badge.face = Some((badge.earned, badge.total, (tex, face.w, face.h)));
    }

    /// The badge over the title's line, at the title's `alpha`; on the
    /// grid (`look`), on the chosen cart. Never with HOLD TO DELETE, which
    /// takes the title's place and rings the cart.
    pub(super) fn draw_shelf_badge(&self, alpha: f32, look: Option<&super::shelf_grid::GridLook>, out: &mut Vec<Draw>) {
        let state = &self.shelf_badge;
        let Some(corners) = state.corners else { return };
        if self.triggers.hold.is_some() || self.triggers.ejecting.is_some() { return; }
        // The achievements' pill, when the game has some.
        let ra = match (state.badge, state.cup, state.face) {
            (Some(badge), Some(cup), Some((earned, total, face)))
                if (earned, total) == (badge.earned, badge.total) => Some((badge, cup, face)),
            _ => None,
        };
        let native = state.native.then_some(state.native_face).flatten();
        if ra.is_none() && native.is_none() { return; }
        let width_of = |(_, fw, fh): Face| fw as f32 * TEXT_H / fh.max(1) as f32;
        let ra_w = ra.map_or(0.0, |(_, _, face)| pill_width(width_of(face) - 2.0 * PAD * TEXT_H));
        let native_w = native.map_or(0.0, |face| 2.0 * PILL_PAD + width_of(face) - 2.0 * PAD * TEXT_H + 1.0);
        let all_w = ra_w + native_w + if ra.is_some() && native.is_some() { TAG_GAP } else { 0.0 };
        let ([x, y, _, h], alpha) = match look {
            Some(look) => {
                let Some((frame, shown)) = self.shelves.get(self.active).and_then(|shelf| look.chosen_frame(shelf)) else { return };
                (grid_pill_rect(frame, all_w), alpha * shown)
            }
            None => (pill_rect(out_w() as f32, all_w), alpha),
        };
        if alpha <= 0.0 { return; }
        // Dark words on a light ground, as the title's.
        let light = self.shelf_ink().is_some();
        let ink = if light { super::shelves_grid::SHOWCASE_DARK_INK } else { [1.0, 1.0, 1.0] };
        // A veil that keeps the words readable over any wallpaper;
        // thicker on the grid, where it lies half on the cart.
        let veil = match (light, look.is_some()) {
            (true, false) => 0.62, (true, true) => 0.92,
            (false, false) => 0.46, (false, true) => 0.74,
        };
        let veiled = if light { [1.0, 1.0, 1.0, veil * alpha] } else { [0.0, 0.0, 0.0, veil * alpha] };
        let tint = |c: [f32; 3]| Draw::Ink(Some(dslot_gfx::InkMap { paper: c, ink: c }));
        let mut left = x;
        if let Some(face @ (tex, _, _)) = native {
            let text_w = width_of(face);
            panel(out, corners, [left, y, native_w, h], h / 2.0, veiled, None);
            out.push(tint(ink));
            out.push(Draw::Tex { x: left + PILL_PAD - PAD * TEXT_H, y: y + (h - TEXT_H) / 2.0,
                w: text_w, h: TEXT_H, tex, alpha: alpha * 0.92 });
            out.push(Draw::Ink(None));
            left += native_w + TAG_GAP;
        }
        let Some((badge, cup, face @ (tex, _, _))) = ra else { return };
        let text_w = width_of(face);
        let (fill, words, cup_colour, cup_alpha) = match badge.award {
            Award::Mastered => ([GOLD[0], GOLD[1], GOLD[2], alpha], ON_GOLD, ON_GOLD, 1.0),
            Award::Beaten => (veiled, ink, if light { DARK_GOLD } else { GOLD }, 1.0),
            _ => (veiled, ink, ink, 0.6),
        };
        panel(out, corners, [left, y, ra_w, h], h / 2.0, fill, Some(dslot_gfx::InkMap { paper: cup_colour, ink: cup_colour }));
        out.push(Draw::Tex { x: left + PILL_PAD, y: y + (h - CUP) / 2.0, w: CUP, h: CUP, tex: cup, alpha: alpha * cup_alpha });
        out.push(tint(words));
        out.push(Draw::Tex { x: left + PILL_PAD + CUP + CUP_GAP - PAD * TEXT_H, y: y + (h - TEXT_H) / 2.0,
            w: text_w, h: TEXT_H, tex, alpha: alpha * 0.92 });
        out.push(Draw::Ink(None));
    }
}

/// A game Peanuts Native built, by its file.
pub(super) fn native_game(rom: &std::path::Path) -> bool {
    rom.to_string_lossy().to_ascii_lowercase().ends_with(".nup")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_pill_sits_in_the_middle_over_the_title() {
        for width in [640.0, 853.0] {
            let [x, y, w, h] = pill_rect(width, pill_width(40.0));
            assert!((x + w / 2.0 - width / 2.0).abs() <= 0.5);
            assert!(y + h <= dslot_ui::slot_title_top(), "above the title's line");
            assert!(y > OUT_H as f32 / 2.0, "under the top bar and the carts' labels");
        }
        // The cup has ink and clear corners.
        let cup = cup_pixels();
        let alpha = |x: u32, y: u32| cup[((y * CUP_N + x) * 4 + 3) as usize];
        assert_eq!(alpha(0, 0), 0);
        assert_eq!(alpha(CUP_N / 2, CUP_N / 3), 255);
    }

    /// $SCRATCH_BADGE (design check): the shelf with a sample account, a
    /// game mastered, one beaten, one in progress and one without any, in
    /// Dark, Light and Original, as a carousel and a grid, on the panel in
    /// $SCRATCH_PANEL.
    #[test]
    fn render_badge() {
        let Ok(dir) = std::env::var("SCRATCH_BADGE") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
            .and_then(|size| size.split_once('x'))
            .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
            PANEL_SIZE.store(w << 32 | h, Ordering::Release);
        }
        // The first a Peanuts Native build (.nup): NATIVE beside its pill.
        let games = [("GBA", "Metroid Fusion (USA)", "nup"), ("GBA", "Mario Kart - Super Circuit (USA)", "gba"),
            ("GBA", "Pokemon Emerald (USA)", "gba"), ("GBA", "Wario Land 4 (USA)", "gba"),
            ("GBA", "Legend of Zelda, The - The Minish Cap (USA)", "gba"),
            ("GBA", "Castlevania - Aria of Sorrow (USA)", "gba"), ("GBA", "Golden Sun (USA)", "gba")];
        let json: Vec<String> = games.iter().enumerate().map(|(i, (system, title, e))| format!(
            r#"{{"title":{t},"filename":{f},"platform":"{system}","uri":"content://roms/{i}.{e}"}}"#,
            t = serde_json::to_string(title).unwrap(), f = serde_json::to_string(&format!("{title}.{e}")).unwrap())).collect();
        let entries: Vec<crate::library::RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
        let root = dir.join("files");
        std::fs::create_dir_all(&root).unwrap();
        *PATHS.lock().unwrap() = Some((root.clone(), root.clone()));
        std::fs::write(root.join(crate::profile::RA_FILE), r#"{"user":"Dmussi","points":12345,"progress":[
            {"id":1,"title":"Metroid Fusion","console":5,"earned":63,"total":63,"award":"mastered"},
            {"id":2,"title":"Pokemon Emerald Version","console":5,"earned":14,"total":120,"award":"beaten-softcore"},
            {"id":3,"title":"The Legend of Zelda: The Minish Cap","console":5,"earned":12,"total":45,"award":""},
            {"id":4,"title":"Golden Sun","console":5,"earned":0,"total":0,"award":""},
            {"id":5,"title":"Wario Land 4","console":7,"earned":9,"total":30,"award":""}]}"#).unwrap();
        let _surface = dslot_gfx::TestEgl::new();
        menu_style::set_palette(None);
        menu_style::set_oled(false);
        let mut engine = Engine::new(1, Some(&entries)).unwrap();
        engine.settings.show_titles = true;
        // The carts' faces are drawn on other threads: time for them first.
        for _ in 0..150 {
            engine.draw(0);
            std::thread::sleep(std::time::Duration::from_millis(12));
        }
        let shoot = |engine: &mut Engine, name: &str| {
            for _ in 0..80 {
                engine.draw(0);
                std::thread::sleep(std::time::Duration::from_millis(12));
            }
            let rgba = engine.gpu.read_frame();
            let (w, h) = panel_size();
            let file = std::io::BufWriter::new(std::fs::File::create(dir.join(name)).unwrap());
            let mut enc = png::Encoder::new(file, w, h);
            enc.set_color(png::ColorType::Rgba);
            enc.set_depth(png::BitDepth::Eight);
            enc.write_header().unwrap().write_image_data(&rgba).unwrap();
        };
        // Dark, then Light (Dark > OLED > Light), then Original.
        for (theme, steps) in [("dark", 0), ("light", 2), ("original", 1)] {
            for _ in 0..steps { engine.cycle_appearance(true); }
            for (ground, pick) in [("mosaic", crate::settings::WallpaperPick::Default), ("plain", crate::settings::WallpaperPick::None)] {
                engine.settings.wallpaper = pick;
                engine.reload_wallpaper(None);
                for (view, grid) in [("carousel", false), ("grid", true)] {
                    if grid && ground == "plain" { continue; }
                    engine.settings.shelf_view = if grid { crate::settings::ShelfView::Grid } else { crate::settings::ShelfView::Carousel };
                    let rack = Platform::Gba as usize;
                    engine.active = rack;
                    engine.platform_shown_at = None;
                    for (case, title) in [("mastered", "Metroid Fusion"), ("beaten", "Pokemon Emerald"),
                        ("progress", "Minish Cap"), ("none", "Golden Sun"), ("other", "Wario Land 4")] {
                        let Some(at) = engine.shelves[rack].carts.iter().position(|c| c.title.contains(title)) else { continue };
                        engine.shelves[rack].select(at);
                        // A favourite, to see the star with the badge.
                        if case == "beaten" { engine.shelves[rack].mark_starred(|c| c.title.contains(title)); }
                        shoot(&mut engine, &format!("{theme}_{ground}_{view}_{case}.png"));
                    }
                }
            }
        }
    }
}
