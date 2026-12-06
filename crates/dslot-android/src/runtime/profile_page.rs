//! The systems page's second tab (D-Slot, Dmussi 2026-12-06): PROFILE, the
//! player's card beside SYSTEMS. L2 / R2 or a tap on a tab goes between
//! them. The words are crate::profile's, read from D-Slot's own files
//! when the tab opens and again whenever one of them changes; A opens
//! Android's PROFILE window (MainActivity's UI action 150) for the name,
//! the favourite system and the RetroAchievements account.
use super::*;
use super::shelves_grid::panel;

type Face = (dslot_gfx::TexId, u32, u32);

/// Android's PROFILE window, which sends ExternalReturn when it closes.
const PROFILE_ACTION: i32 = 150;
/// Android asks RetroAchievements again, quietly, when its copy is old.
const PROFILE_REFRESH_ACTION: i32 = 151;

/// The tabs: two pills in the middle of the top margin, canvas pixels.
const TAB_W: f32 = 96.0;
const TAB_H: f32 = 22.0;
const TAB_GAP: f32 = 6.0;
const TAB_Y: f32 = 7.0;
/// The room the tabs take over a page whose tiles start at the top.
pub(super) const TABS_ROOM: f32 = 22.0;
const TAB_NAMES: [&str; 2] = ["SYSTEMS", "PROFILE"];
const SIDE: f32 = 22.0;
const EDIT: &str = "A   EDIT PROFILE";

#[derive(Default)]
pub(super) struct State {
    /// PROFILE is the tab in front.
    pub open: bool,
    page: Option<crate::profile::Page>,
    /// The files' stamp the page was read at, and when it was last looked at.
    stamp: u128,
    looked: Option<Instant>,
    /// Every line's face, by its words; the textures are kept and redrawn.
    faces: Vec<(String, Face)>,
    spare: Vec<dslot_gfx::TexId>,
}

impl State {
    pub(super) fn reset(&mut self) {
        self.open = false;
        self.looked = None;
    }

    /// A window closed: the files may have changed.
    pub(super) fn look_again(&mut self) {
        self.looked = None;
    }

    fn face(&self, text: &str) -> Option<Face> {
        self.faces.iter().find(|(words, _)| words == text).map(|(_, face)| *face)
    }
}

/// The two tabs' places on a page `width` wide.
fn tab_rects(width: f32) -> [[f32; 4]; 2] {
    let left = (width - 2.0 * TAB_W - TAB_GAP) / 2.0;
    [[left, TAB_Y, TAB_W, TAB_H], [left + TAB_W + TAB_GAP, TAB_Y, TAB_W, TAB_H]]
}

/// The tab at a touch, a little past its edges.
fn tab_at(width: f32, x: f32, y: f32) -> Option<usize> {
    tab_rects(width).iter().position(|&[left, top, w, h]|
        x >= left - 3.0 && x <= left + w + 3.0 && y >= top - 7.0 && y <= top + h + 8.0)
}

/// EDIT PROFILE's place, top right of the page.
fn edit_rect(width: f32) -> [f32; 4] {
    [width - SIDE - 150.0, 44.0, 150.0, 26.0]
}

/// A menu face's blank margin at each side, as a part of its height.
const PAD: f32 = dslot_ui::MENU_PAD as f32 / 40.0;

/// Words in a line `h` tall, their ink from `x` and their middle at `mid`;
/// `right` ends them at `x`. How wide the ink is.
fn words(out: &mut Vec<Draw>, face: Face, x: f32, mid: f32, h: f32, right: bool, alpha: f32) -> f32 {
    let (tex, fw, fh) = face;
    let w = fw as f32 * h / fh.max(1) as f32;
    let pad = PAD * h;
    out.push(Draw::Tex { x: if right { x - w + pad } else { x - pad }, y: mid - h / 2.0, w, h, tex, alpha });
    w - 2.0 * pad
}

/// How wide a face's ink is in a line `h` tall.
fn width_of(face: Face, h: f32) -> f32 {
    face.1 as f32 * h / face.2.max(1) as f32 - 2.0 * PAD * h
}

impl Engine {
    /// L2 / R2 or a tapped tab: the other page.
    pub(super) fn show_profile_tab(&mut self, profile: bool) {
        if !matches!(self.overlay, ShelfOverlay::Shelves { .. }) || self.profile_page.open == profile { return; }
        self.profile_page.open = profile;
        self.profile_page.looked = None;
        self.shelves_grid.stop_moving();
        self.menu_held = None;
        if profile {
            UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(PROFILE_REFRESH_ACTION);
        }
    }

    fn edit_profile(&mut self) {
        if self.external_pending { return; }
        UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(PROFILE_ACTION);
        self.external_pending = true;
    }

    /// PROFILE's keys; false while SYSTEMS is in front.
    pub(super) fn profile_key(&mut self, key: i32) -> bool {
        if !self.profile_page.open { return false; }
        let ShelfOverlay::Shelves { rack } = self.overlay else { return false };
        match key {
            96 | 99 => self.edit_profile(),
            97 | 108 => self.close_shelves(rack, false),
            109 => self.open_main_menu(Some(rack)),
            // Left and the left shoulder go back to the systems.
            21 | 102 => self.show_profile_tab(false),
            _ => {}
        }
        true
    }

    /// A touch on the tabs, or anywhere on PROFILE; false when it is the
    /// systems' own.
    pub(super) fn profile_touch(&mut self, action: u8, x: f32, y: f32) -> bool {
        let width = out_w() as f32;
        if action == 0 {
            if let Some(tab) = tab_at(width, x, y) {
                self.show_profile_tab(tab == 1);
                return true;
            }
        }
        if !self.profile_page.open { return false; }
        if action == 2 {
            let [left, top, w, h] = edit_rect(width);
            if x >= left - 6.0 && x <= left + w + 6.0 && y >= top - 8.0 && y <= top + h + 8.0 { self.edit_profile(); }
        }
        true
    }

    /// The words every line needs, as faces; the files read again when
    /// they changed.
    pub(super) fn prepare_profile_page(&mut self) {
        if !matches!(self.overlay, ShelfOverlay::Shelves { .. }) { return; }
        let mut wanted: Vec<String> = TAB_NAMES.iter().map(|s| s.to_string())
            .chain(["L2".to_string(), "R2".to_string(), EDIT.to_string()]).collect();
        if self.profile_page.open {
            let due = self.profile_page.looked.is_none_or(|at| at.elapsed().as_millis() >= 1000);
            if due {
                self.profile_page.looked = Some(Instant::now());
                let root = PATHS.lock().unwrap_or_else(|e| e.into_inner()).as_ref().map(|(root, _)| root.clone());
                let stamp = root.as_deref().map_or(1, crate::profile::stamp);
                if self.profile_page.page.is_none() || stamp != self.profile_page.stamp {
                    self.profile_page.stamp = stamp;
                    let files = root.as_deref().map(crate::profile::load).unwrap_or_default();
                    self.profile_page.page = Some(self.profile_of(&files));
                }
            }
        }
        if let Some(page) = &self.profile_page.page {
            wanted.push(page.name.clone());
            wanted.push(page.line.clone());
            for section in page.columns.iter().flatten() {
                wanted.push(section.title.clone());
                wanted.extend(section.note.iter().cloned());
                for row in &section.rows {
                    wanted.push(row.left.clone());
                    wanted.push(row.right.clone());
                }
            }
        }
        wanted.retain(|text| !text.is_empty());
        wanted.sort();
        wanted.dedup();
        let state = &mut self.profile_page;
        if state.faces.len() == wanted.len() && state.faces.iter().zip(&wanted).all(|(have, want)| have.0 == *want) { return; }
        // Words no longer shown give their texture to new ones.
        let mut old = std::mem::take(&mut state.faces);
        let mut kept = Vec::with_capacity(wanted.len());
        for text in &wanted {
            if let Some(at) = old.iter().position(|(words, _)| words == text) { kept.push(old.swap_remove(at)); }
        }
        state.spare.extend(old.into_iter().map(|(_, face)| face.0));
        for text in wanted {
            if kept.iter().any(|(words, _)| *words == text) { continue; }
            let face = quick_value_face(&text, true);
            let tex = match state.spare.pop() {
                Some(tex) => { self.gpu.update_face(tex, &face); tex }
                None => self.gpu.create_face(&face),
            };
            kept.push((text, (tex, face.w, face.h)));
        }
        kept.sort_by(|a, b| a.0.cmp(&b.0));
        state.faces = kept;
    }

    /// The page for these files, each game by the library's own title.
    fn profile_of(&self, files: &crate::profile::Files) -> crate::profile::Page {
        let mut titles: std::collections::HashMap<String, String> = std::collections::HashMap::new();
        let wanted = |key: &str| files.stats.contains_key(key) || files.backlog.contains_key(key);
        for shelf in self.shelves.iter().take(Platform::ALL.len()) {
            for cart in &shelf.carts {
                let key = crate::library::game_key(cart.rom.to_string_lossy().as_ref());
                if wanted(&key) { titles.insert(key, cart.navigation_title().to_owned()); }
            }
        }
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |d| d.as_millis() as i64);
        crate::profile::page(files, &|key| titles.get(key).cloned(), now)
    }

    /// SYSTEMS and PROFILE over the page, the one in front in a pill.
    pub(super) fn draw_shelf_tabs(&self, alpha: f32, out: &mut Vec<Draw>) {
        let Some(corners) = self.shelves_grid.round_corners() else { return };
        let light = self.showcase_on_light();
        let ink = if light { super::shelves_grid::SHOWCASE_DARK_INK } else { [1.0, 1.0, 1.0] };
        let paper = if light { [1.0, 1.0, 1.0] } else { [0.11, 0.11, 0.125] };
        let width = out_w() as f32;
        let rects = tab_rects(width);
        for (tab, [x, y, w, h]) in rects.into_iter().enumerate() {
            let front = (tab == 1) == self.profile_page.open;
            let Some(face) = self.profile_page.face(TAB_NAMES[tab]) else { continue };
            let colour = if front {
                panel(out, corners, [x, y, w, h], h / 2.0, [ink[0], ink[1], ink[2], alpha], None);
                paper
            } else {
                panel(out, corners, [x, y, w, h], h / 2.0, [ink[0], ink[1], ink[2], 0.10 * alpha], None);
                ink
            };
            out.push(Draw::Ink(Some(dslot_gfx::InkMap { paper: colour, ink: colour })));
            let th = 17.0;
            words(out, face, x + (w - width_of(face, th)) / 2.0, y + h / 2.0, th, false, alpha * if front { 1.0 } else { 0.8 });
        }
        // The shoulders that go between them, at each side.
        out.push(Draw::Ink(Some(dslot_gfx::InkMap { paper: ink, ink })));
        for (name, x, right) in [("L2", rects[0][0] - 8.0, true), ("R2", rects[1][0] + TAB_W + 8.0, false)] {
            if let Some(face) = self.profile_page.face(name) {
                words(out, face, x, TAB_Y + TAB_H / 2.0, 15.0, right, alpha * 0.5);
            }
        }
        out.push(Draw::Ink(None));
    }

    /// PROFILE: the name and its line, then three columns of cards.
    pub(super) fn draw_profile_page(&self, alpha: f32, out: &mut Vec<Draw>) {
        let Some(corners) = self.shelves_grid.round_corners() else { return };
        let Some(page) = &self.profile_page.page else { return };
        let state = &self.profile_page;
        let light = self.showcase_on_light();
        let ink = if light { super::shelves_grid::SHOWCASE_DARK_INK } else { [1.0, 1.0, 1.0] };
        let paper = if light { [1.0, 1.0, 1.0] } else { [0.11, 0.11, 0.125] };
        let tint = |c: [f32; 3]| Draw::Ink(Some(dslot_gfx::InkMap { paper: c, ink: c }));
        let width = out_w() as f32;
        out.push(tint(ink));

        // The player's name, large, and what the page knows of them.
        let [ex, ey, ew, eh] = edit_rect(width);
        out.push(Draw::Span(Some(dslot_gfx::Span { left: SIDE, right: ex - 10.0, feather_left: 0.01, feather_right: 14.0 })));
        if let Some(face) = state.face(&page.name) { words(out, face, SIDE, 57.0, 42.0, false, alpha); }
        if let Some(face) = state.face(&page.line) { words(out, face, SIDE + 1.0, 87.0, 20.0, false, alpha * 0.7); }
        out.push(Draw::Span(None));
        panel(out, corners, [ex, ey, ew, eh], eh / 2.0, [ink[0], ink[1], ink[2], alpha], None);
        if let Some(face) = state.face(EDIT) {
            out.push(tint(paper));
            let th = 17.0;
            words(out, face, ex + (ew - width_of(face, th)) / 2.0, ey + eh / 2.0, th, false, alpha);
            out.push(tint(ink));
        }

        // Three columns of cards; the rows closer when a column is long.
        let (top, bottom, gap) = (104.0, 466.0, 10.0);
        let col_w = (width - 2.0 * SIDE - 2.0 * gap) / 3.0;
        const HEAD: f32 = 30.0;
        const FOOT: f32 = 9.0;
        let lines = |s: &crate::profile::Section| s.rows.len().max(usize::from(s.note.is_some())) as f32;
        let row_h = page.columns.iter().filter(|c| !c.is_empty()).map(|column| {
            let fixed = column.len() as f32 * (HEAD + FOOT) + (column.len() as f32 - 1.0) * gap;
            let rows: f32 = column.iter().map(lines).sum();
            (bottom - top - fixed) / rows.max(1.0)
        }).fold(24.0f32, f32::min).max(13.0);
        let text_h = (row_h * 0.86).min(19.0);
        let fill = if light { [1.0, 1.0, 1.0, 0.5 * alpha] } else { [1.0, 1.0, 1.0, 0.075 * alpha] };
        for (c, column) in page.columns.iter().enumerate() {
            let x = SIDE + c as f32 * (col_w + gap);
            let mut y = top;
            for section in column {
                let h = HEAD + lines(section) * row_h + FOOT;
                if y + h > bottom + 1.0 { break; }
                panel(out, corners, [x, y, col_w, h], 12.0, fill, Some(dslot_gfx::InkMap { paper: ink, ink }));
                let (left, right) = (x + 14.0, x + col_w - 14.0);
                if let Some(face) = state.face(&section.title) { words(out, face, left, y + 17.0, 15.0, false, alpha * 0.55); }
                let mut mid = y + HEAD + row_h / 2.0;
                if let Some(face) = section.note.as_ref().filter(|_| section.rows.is_empty()).and_then(|n| state.face(n)) {
                    // A note fits its card's width, smaller when long.
                    let note_h = text_h * 0.86;
                    let h = note_h.min(note_h * (right - left) / width_of(face, note_h).max(1.0));
                    words(out, face, left, mid, h, false, alpha * 0.7);
                }
                for row in &section.rows {
                    let value = state.face(&row.right).map_or(0.0, |face| {
                        // A long value (a game's name) takes half the row at most.
                        let most = (right - left) * if row.left.is_empty() { 1.0 } else { 0.45 };
                        let h = text_h.min(text_h * most / width_of(face, text_h).max(1.0)).max(text_h * 0.62);
                        out.push(Draw::Span(Some(dslot_gfx::Span { left: right - most, right: right + 1.0,
                            feather_left: 10.0, feather_right: 0.01 })));
                        let w = words(out, face, right, mid, h, true, alpha * 0.72).min(most);
                        out.push(Draw::Span(None));
                        w
                    });
                    if let Some(face) = state.face(&row.left) {
                        out.push(Draw::Span(Some(dslot_gfx::Span { left: left - 1.0, right: right - value - 5.0,
                            feather_left: 0.01, feather_right: 8.0 })));
                        words(out, face, left, mid, text_h, false, alpha);
                        out.push(Draw::Span(None));
                    }
                    mid += row_h;
                }
                y += h + gap;
            }
        }
        out.push(Draw::Ink(None));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_tabs_sit_in_the_middle_and_take_a_tap() {
        let [systems, profile] = tab_rects(720.0);
        assert!((systems[0] + TAB_W + TAB_GAP / 2.0 - 360.0).abs() < 0.01);
        assert_eq!(tab_at(720.0, systems[0] + 10.0, 18.0), Some(0));
        assert_eq!(tab_at(720.0, profile[0] + 10.0, 2.0), Some(1));
        // Below the strip, or beside it, is the page's.
        assert_eq!(tab_at(720.0, 360.0, 60.0), None);
        assert_eq!(tab_at(720.0, 40.0, 18.0), None);
        // The tabs fit over a page whose tiles start under them.
        assert!(TAB_Y + TAB_H <= 16.0 + TABS_ROOM);
    }

    /// $SCRATCH_PROFILE (design check): the profile tab, and the systems
    /// tab under the tabs, Dark and Light, on the panel in $SCRATCH_PANEL.
    #[test]
    fn render_profile() {
        let Ok(dir) = std::env::var("SCRATCH_PROFILE") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
            .and_then(|size| size.split_once('x'))
            .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
            PANEL_SIZE.store(w << 32 | h, Ordering::Release);
        }
        let games = [("GBA", "Pokemon Emerald", "gba"), ("GBA", "Metroid Fusion", "gba"), ("GB", "Tetris", "gb"),
            ("GBC", "Pokemon Crystal", "gbc"), ("NES", "Super Mario Bros. 3", "nes"), ("SNES", "Super Metroid", "sfc"),
            ("SNES", "The Legend of Zelda: A Link to the Past", "sfc"), ("MD", "Sonic The Hedgehog", "md"),
            ("SMS", "Alex Kidd", "sms"), ("GG", "Sonic Chaos", "gg")];
        let json: Vec<String> = games.iter().enumerate().map(|(i, (system, title, e))| format!(
            r#"{{"title":{t},"filename":{f},"platform":"{system}","uri":"content://roms/{i}.{e}"}}"#,
            t = serde_json::to_string(title).unwrap(), f = serde_json::to_string(&format!("{title}.{e}")).unwrap())).collect();
        let entries: Vec<crate::library::RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_millis() as i64;
        let day = 86_400_000i64;
        let root = dir.join("files");
        std::fs::create_dir_all(&root).unwrap();
        *PATHS.lock().unwrap() = Some((root.clone(), root.clone()));
        let _surface = dslot_gfx::TestEgl::new();
        for (case, full) in [("full", true), ("empty", false)] {
            for file in [crate::profile::STATS_FILE, crate::profile::BACKLOG_FILE, crate::profile::CARD_FILE, crate::profile::RA_FILE] {
                let _ = std::fs::remove_file(root.join(file));
            }
            if full {
                std::fs::write(root.join(crate::profile::STATS_FILE), format!(r#"{{
                    "gba/pokemon emerald.gba":{{"last":{a},"count":41,"ms":93600000}},
                    "gba/metroid fusion.gba":{{"last":{b},"count":9,"ms":21900000}},
                    "snes/super metroid.sfc":{{"last":{c},"count":14,"ms":30300000}},
                    "snes/the legend of zelda: a link to the past.sfc":{{"last":{d},"count":22,"ms":61200000}},
                    "gb/tetris.gb":{{"last":{e},"count":63,"ms":17100000}},
                    "md/sonic the hedgehog.md":{{"last":{f},"count":4,"ms":3300000}}}}"#,
                    a = now - 3600_000, b = now - day, c = now - 4 * day, d = now - 20 * day, e = now - 70 * day, f = now - 400 * day)).unwrap();
                std::fs::write(root.join(crate::profile::BACKLOG_FILE), r#"{"gba/pokemon emerald.gba":"playing",
                    "gba/metroid fusion.gba":"playing","snes/super metroid.sfc":"completed","gb/tetris.gb":"beaten",
                    "nes/super mario bros. 3.nes":"backlog","gbc/pokemon crystal.gbc":"backlog","gg/sonic chaos.gg":"dropped"}"#).unwrap();
                std::fs::write(root.join(crate::profile::CARD_FILE), r#"{"name":"Diego","favourite":"GBA"}"#).unwrap();
                std::fs::write(root.join(crate::profile::RA_FILE), r#"{"user":"Dmussi","points":12345,"rank":4021,
                    "mastered":3,"beaten":11,"games":48,"earned":612,"recent":[
                    {"title":"Champion of Hoenn","game":"Pokemon Emerald Version","points":25},
                    {"title":"Speed Booster","game":"Metroid Fusion","points":5}]}"#).unwrap();
            }
            for (theme, appearance) in [("dark", crate::settings::Appearance::Dark), ("light", crate::settings::Appearance::Light)] {
                menu_style::set_palette(None);
                menu_style::set_oled(false);
                let mut engine = Engine::new(1, Some(&entries)).unwrap();
                engine.settings.appearance = appearance;
                engine.settings.wallpaper = crate::settings::WallpaperPick::Default;
                engine.reload_wallpaper(None);
                for (view, row, profile) in [("profile", true, true), ("carousel", true, false), ("scroll", false, false)] {
                    if !full && !profile { continue; }
                    engine.settings.shelves_row = row;
                    engine.open_shelves();
                    engine.shelves_grid_opened_long_ago();
                    engine.show_profile_tab(profile);
                    for _ in 0..40 {
                        engine.draw(0);
                        std::thread::sleep(std::time::Duration::from_millis(12));
                    }
                    let rgba = engine.gpu.read_frame();
                    let (w, h) = panel_size();
                    let file = std::io::BufWriter::new(std::fs::File::create(
                        dir.join(format!("{case}_{theme}_{view}.png"))).unwrap());
                    let mut enc = png::Encoder::new(file, w, h);
                    enc.set_color(png::ColorType::Rgba);
                    enc.set_depth(png::BitDepth::Eight);
                    enc.write_header().unwrap().write_image_data(&rgba).unwrap();
                }
            }
        }
    }
}
