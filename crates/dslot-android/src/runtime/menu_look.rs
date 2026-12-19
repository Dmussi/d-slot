//! The menus' shared look: the rounded bar under the selected row, a long
//! page's sliding rows and its scroll bar, the path line over the title, and
//! the cart beside the main and game menus.
use super::*;
use crate::controls::VISIBLE_ROWS;

/// The paths over the menus' pages, drawn ahead (prepare_menu_look).
const MENU_PATHS_AHEAD: [&str; 7] = ["D-Slot", "Menu", "Menu \u{203a} Library", "Menu \u{203a} Settings",
    "Settings \u{203a} Home Screen", "Settings \u{203a} Controls",
    "Library \u{203a} Cart Studio"];

/// Every legend in one order (Diego 2026-12-18): the page's own keys as
/// listed, then A, then B last, as the menus and D-Slot's windows show them.
pub(super) fn legend_order<'a>(keys: &[(&'a str, &'a str)]) -> Vec<(&'a str, &'a str)> {
    let rank = |key: &str| match key { "A" => 1, "B" => 2, _ => 0 };
    let mut out = keys.to_vec();
    out.sort_by_key(|(key, _)| rank(key));
    out
}

/// An unselected row's ink, against the selected row's.
pub(super) const ROW_REST: f32 = 0.58;
/// A page's title: where it sits under its path line.
pub(super) const TITLE_Y: f32 = 38.0;
const PATH_Y: f32 = 20.0;
/// The path line's ink starts where the title's does.
const PATH_X: f32 = 44.0;
/// The side cart needs this much room beside the rows.
const SIDE_MIN: f32 = 236.0;
const SIDE_MAX: f32 = 340.0;

/// Where a row sits below the first row's place while its page is `scroll`
/// down a list that can go `max`, and how much of it shows: a row sliding
/// out of the six fades away, and the row at an edge dims while more rows
/// wait beyond it. None once it is out of sight.
pub(super) fn row_place(index: usize, count: usize, scroll: f32, max: f32, visible: usize)
    -> Option<(f32, f32)> {
    let dy = index as f32 * QUICK_PITCH - scroll;
    let last = (count.min(visible).max(1) - 1) as f32 * QUICK_PITCH;
    let outside = (-dy).max(dy - last).max(0.0);
    if outside >= QUICK_PITCH { return None; }
    let mut shows = (1.0 - outside / QUICK_PITCH).powi(2);
    if max > 0.0 {
        let half = QUICK_PITCH / 2.0;
        let at_top = (1.0 - dy.abs() / half).clamp(0.0, 1.0);
        let at_bottom = (1.0 - (dy - last).abs() / half).clamp(0.0, 1.0);
        shows *= 1.0 - 0.5 * at_top * (scroll / half).clamp(0.0, 1.0);
        shows *= 1.0 - 0.5 * at_bottom * ((max - scroll) / half).clamp(0.0, 1.0);
    }
    Some((dy, shows))
}

/// What a legend says, to write it again in another ink.
#[derive(Clone, Debug, PartialEq)]
pub(super) enum HintSpec {
    Key(String, String),
    Arrows(String),
    /// A controller button alone: no word, nothing to rewrite.
    Art(String),
}

impl HintSpec {
    fn face(&self, ink: Option<[u8; 3]>, swap: bool) -> dslot_ui::UndoFace {
        let cap = |key: &str| -> String { crate::controls::menu_keycap(key, swap).to_owned() };
        match (self, ink) {
            (Self::Key(key, label), Some(ink)) => dslot_ui::hint_face_ink(&cap(key), label, ink),
            (Self::Key(key, label), None) => dslot_ui::hint_face(&cap(key), label),
            (Self::Arrows(label), Some(ink)) => dslot_ui::arrows_hint_face_ink(label, ink),
            (Self::Arrows(label), None) => dslot_ui::arrows_hint_face(label),
            (Self::Art(key), _) => dslot_ui::key_art(&cap(key)).unwrap_or_else(|| dslot_ui::hint_face(&cap(key), "")),
        }
    }
}

pub(super) struct InkHint {
    white: dslot_gfx::TexId,
    themed: dslot_gfx::TexId,
    spec: HintSpec,
}

impl Engine {
    /// How far the shown page's list is scrolled, and how far it can go.
    pub(super) fn menu_scroll(&self, count: usize) -> (f32, f32) {
        let max = count.saturating_sub(self.visible_rows()) as f32 * QUICK_PITCH;
        (self.menu_scroll_y.clamp(0.0, max), max)
    }

    /// Rows a page shows at once: six, three on the in-game Screen page, so
    /// the game stays in view as it is tuned (Siham 2026-11-15).
    pub(super) fn visible_rows(&self) -> usize {
 VISIBLE_ROWS
    }

    pub(super) fn menu_row_place(&self, index: usize, count: usize) -> Option<(f32, f32)> {
        let (scroll, max) = self.menu_scroll(count);
        row_place(index, count, scroll, max, self.visible_rows())
    }

    /// The selected row's bar from `x0` to `x1`, its top at `y`.
    pub(super) fn draw_menu_pill(&self, x0: f32, x1: f32, y: f32, alpha: f32, out: &mut Vec<Draw>) {
        let [(left, lw, h), (middle, _, _), (right, rw, _)] = self.menu_pill;
        self.pill_band.set(Some([x0, x1, y, h as f32]));
        let (x0, x1) = (x0.round(), x1.round());
        let (lw, rw, h) = (lw as f32, rw as f32, h as f32);
        if x1 - x0 < lw + rw { return; }
        // The ends land on whole panel pixels (dslot_gfx::on_grid): the
        // middle spans exactly between them, or at a density such as the RG
        // Rotate's 1.5 a hairline opens or doubles at a join.
        let grid = panel_size().0 as f32 / out_w() as f32;
        let middle_x0 = ((x0 * grid).round() + dslot_ui::density::px(lw as u32) as f32) / grid;
        let middle_x1 = ((x1 - rw) * grid).round() / grid;
        let rows = panel_size().1 as f32 / OUT_H as f32;
        let middle_y = (y * rows).round() / rows;
        // The bar is already in the palette's colour.
        self.without_ink(out, |out| {
            out.push(Draw::Tex { x: x0, y, w: lw, h, tex: left, alpha });
            out.push(Draw::Tex { x: middle_x0, y: middle_y, w: middle_x1 - middle_x0, h, tex: middle, alpha });
            out.push(Draw::Tex { x: x1 - rw, y, w: rw, h, tex: right, alpha });
        });
    }

    /// The Light or Original page's ink (menu_style::ink_map), on the pages
    /// that take it: not the shelf, which keeps its own art.
    pub(super) fn menu_ink(&self) -> Option<dslot_gfx::InkMap> {
        if matches!(self.overlay, ShelfOverlay::None) { return None; }
        menu_style::ink_map()
    }

    /// Art among a page's text (carts, covers, the bar): drawn as it is.
    pub(super) fn without_ink(&self, out: &mut Vec<Draw>, draw: impl FnOnce(&mut Vec<Draw>)) {
        let ink = self.menu_ink();
        if ink.is_some() { out.push(Draw::Ink(None)); }
        draw(out);
        if ink.is_some() { out.push(Draw::Ink(ink)); }
    }

    /// A cart drawn over a menu page: its own colours, or grey while its
    /// card is out (beta39), then the page's ink again.
    pub(super) fn with_cart_ink(&self, out: &mut Vec<Draw>, draw: impl FnOnce(&mut Vec<Draw>)) {
        let (menu, cart) = (self.menu_ink(), self.cart_ink());
        let switch = menu.is_some() || cart.is_some();
        if switch { out.push(Draw::Ink(cart)); }
        draw(out);
        if switch { out.push(Draw::Ink(menu)); }
    }

    /// Light, Original (the console of the cart on the slot) or Dark's
    /// theme colours; the bar redrawn when they change.
    pub(super) fn update_menu_palette(&mut self) {
        use crate::settings::Appearance;
        let want = match self.settings.appearance {
            Appearance::Light => Some(menu_style::MenuPalette::LIGHT),
            Appearance::Original => self.shelves.get(self.active)
                .and_then(|s| s.carts.get(s.index))
                .map(|cart| menu_style::MenuPalette::original(dslot_ui::bitmaps::console_slot_family(cart))),
            Appearance::Dark | Appearance::Oled => None,
        };
        let oled = self.settings.appearance == Appearance::Oled;
        if oled != menu_style::oled() { menu_style::set_oled(oled); }
        if want != menu_style::palette() {
            menu_style::set_palette(want);
            self.refresh_menu_pill();
        }
        self.refresh_ink_hints();
    }

    /// Light and Original: each legend drawn on a page keeps its keycap as
    /// in Dark and writes its word in the page's ink, rather than the whole
    /// face going through Draw::Ink, which muddied the keys (Siham
    /// 2026-11-14). Swaps the legends among `out[start..]` for their twins.
    pub(super) fn theme_hints(&self, start: usize, out: &mut Vec<Draw>) {
        if self.hint_ink.is_none() { return; }
        let tail = out.split_off(start);
        let mut ink = self.menu_ink();
        for draw in tail {
            match draw {
                Draw::Ink(now) => { ink = now; out.push(draw); }
                Draw::Tex { x, y, w, h, tex, alpha } if ink.is_some() => {
                    match self.ink_hints.iter().find(|hint| hint.white == tex) {
                        Some(hint) => {
                            out.push(Draw::Ink(None));
                            out.push(Draw::Tex { x, y, w, h, tex: hint.themed, alpha });
                            out.push(Draw::Ink(ink));
                        }
                        None => out.push(draw),
                    }
                }
                _ => out.push(draw),
            }
        }
    }

    /// A legend's twin in the current ink (see theme_hints).
    pub(super) fn register_ink_hint(&mut self, white: dslot_gfx::TexId, spec: HintSpec) {
        if self.ink_hints.iter().any(|hint| hint.white == white) { return; }
        let swap = self.controls.menu_swap_ab;
        if swap { self.gpu.update_face(white, &spec.face(None, true)); }
        let themed = self.gpu.create_face(&spec.face(self.hint_ink, swap));
        self.ink_hints.push(InkHint { white, themed, spec });
    }

    /// The legends made with the engine; Controls, Cart Studio, the
    /// library and RomM add theirs as they make them (controls_hint).
    fn register_engine_hints(&mut self) {
        use HintSpec::{Arrows, Key};
        let key = |k: &str, l: &str| Key(k.into(), l.into());
        let mut hints = vec![
            (self.menu_hints[0].0, key("A", "Select")), (self.menu_hints[1].0, key("B", "Back")),
            (self.settings_hints[0].0, Arrows("Change".into())), (self.settings_hints[1].0, key("A", "Select")),
            (self.settings_hints[2].0, key("B", "Back")),
        ];
        hints.push((self.about_logs_hint.0, key("X", "Logs")));
        for (white, spec) in hints { self.register_ink_hint(white, spec); }
    }

    /// The legends' twins rewritten when the ink changes.
    fn refresh_ink_hints(&mut self) {
        if self.ink_hints.is_empty() { self.register_engine_hints(); }
        let ink = menu_style::palette().and_then(|p| p.ink);
        let swap = self.controls.menu_swap_ab;
        if ink == self.hint_ink && swap == self.hint_swap_ab { return; }
        let changed = swap != self.hint_swap_ab;
        self.hint_ink = ink;
        self.hint_swap_ab = swap;
        for i in 0..self.ink_hints.len() {
            let hint = &self.ink_hints[i];
            if changed { self.gpu.update_face(hint.white, &hint.spec.face(None, swap)); }
            self.gpu.update_face(hint.themed, &hint.spec.face(ink, swap));
        }
    }

    pub(super) fn refresh_menu_pill(&mut self) {
        for (face, (tex, _, _)) in menu_style::pill_faces().iter().zip(self.menu_pill) {
            self.gpu.update_face(tex, face);
        }
    }

    /// The selected row's bar on a page of `count` rows whose first row is
    /// at `top`: it follows the cursor, and slides with a long page's list.
    pub(super) fn draw_menu_cursor(&self, top: f32, selected: usize, count: usize, x1: f32,
                                   alpha: f32, out: &mut Vec<Draw>) {
        let (scroll, _) = self.menu_scroll(count);
        let shown = count.min(self.visible_rows()).max(1) as f32;
        let cursor = if self.menu_cursor_y.is_finite() { self.menu_cursor_y }
            else { top + selected as f32 * QUICK_PITCH };
        let y = (cursor - scroll).clamp(top - QUICK_PITCH, top + shown * QUICK_PITCH);
        // A little see-through, glass over glass (Diego 2026-12-18).
        self.draw_menu_pill(PILL_LEFT, x1, y + (QUICK_PITCH - PILL_H as f32) / 2.0, alpha * 0.84, out);
    }

    /// Hide what a long page's sliding rows leave above and below its six.
    pub(super) fn draw_menu_bands(&self, top: f32, count: usize, out: &mut Vec<Draw>) {
        if count <= VISIBLE_ROWS { return; }
        let width = out_w() as f32;
        let bottom = top + VISIBLE_ROWS as f32 * QUICK_PITCH - 2.0;
        self.draw_glass_part(0.0, 0.0, width, top + 2.0, out);
        self.draw_glass_part(0.0, bottom, width, OUT_H as f32 - bottom, out);
    }

    /// Liquid glass (Diego 2026-12-18) over part of the screen, canvas
    /// units: the wallpaper blurred (the theme's ground with Wallpaper
    /// None), the theme's ground over it half see-through, then the glass
    /// panel. A page's whole ground, or a band hiding its sliding rows,
    /// the same pixels as the ground under it.
    pub(super) fn draw_glass_part(&self, x: f32, y: f32, w: f32, h: f32, out: &mut Vec<Draw>) {
        let (sw, sh) = (out_w() as f32, OUT_H as f32);
        let part = [x / sw, y / sh, w / sw, h / sh];
        let ground = menu_ground();
        let backdrop = self.glass_backdrop.filter(|_| !self.wallpaper_none());
        self.without_ink(out, |out| {
            match backdrop {
                Some(tex) => {
                    out.push(Draw::TexPart { x, y, w, h, tex, alpha: 1.0, part });
                    // Light grounds take a little more of their colour, so
                    // their dark text still reads.
                    let tint = if self.menu_ink().is_some() { 0.62 } else { 0.52 };
                    out.push(Draw::Rect { x, y, w, h, colour: [ground[0], ground[1], ground[2], tint] });
                }
                None => out.push(Draw::Rect { x, y, w, h, colour: ground }),
            }
            if let Some(tex) = self.glass_panel {
                out.push(Draw::TexPart { x, y, w, h, tex, alpha: 1.0, part });
            }
        });
    }

    /// A long page's scroll bar, right of its rows.
    pub(super) fn draw_menu_scrollbar(&self, top: f32, count: usize, fade: f32, out: &mut Vec<Draw>) {
        let visible = self.visible_rows();
        if count <= visible { return; }
        let (scroll, _) = self.menu_scroll(count);
        let x = out_w() as f32 - 12.0;
        let (y, h) = (top + 8.0, visible as f32 * QUICK_PITCH - 16.0);
        let all = count as f32 * QUICK_PITCH;
        out.push(Draw::Rect { x, y, w: 3.0, h, colour: [1.0, 1.0, 1.0, 0.07 * fade] });
        out.push(Draw::Rect {
            x, y: (y + scroll / all * h).round(), w: 3.0,
            h: (visible as f32 / count as f32 * h).round(),
            colour: [0.56, 0.56, 0.60, fade],
        });
    }

    /// A page's path line, then its title under it.
    pub(super) fn draw_menu_header(&self, path: &'static str,
                                   title: Option<(dslot_gfx::TexId, u32, u32)>,
                                   fade: f32, out: &mut Vec<Draw>) {
        let width = out_w() as f32;
        if let Some(&(tex, w, h)) = self.menu_paths.get(path) {
            let scale = 1.0f32.min((width - 2.0 * PATH_X) / w.max(1) as f32);
            out.push(Draw::Tex { x: PATH_X, y: PATH_Y, w: w as f32 * scale, h: h as f32 * scale,
                tex, alpha: 0.5 * fade });
        }
        if let Some((tex, w, h)) = title.filter(|t| t.1 > 0) {
            let scale = 0.79f32.min((width - 70.0) / w as f32);
            out.push(Draw::Tex { x: 32.0, y: TITLE_Y, w: w as f32 * scale, h: h as f32 * scale,
                tex, alpha: fade });
        }
    }

    /// The path line over a menu page's title: where the page is.
    pub(super) fn menu_path(&self, heading: usize) -> &'static str {
        match heading {
            0 => "D-Slot",
            5 => "Menu",
            151 => "Menu \u{203a} Library",
            26 => "Menu",
            59 => "Settings \u{203a} Home Screen",
            148 => "Settings \u{203a} Theme",
            82 | 147 | 195 => "Menu \u{203a} Settings",
            _ => "",
        }
    }

    /// The path line over a Controls or Cheats page.
    pub(super) fn controls_path(&self) -> &'static str {

        match self.overlay {
            ShelfOverlay::ControlsSettings { .. } => "Menu \u{203a} Settings",
            ShelfOverlay::ControlsPort { .. } | ShelfOverlay::Hotkeys { .. } => "Settings \u{203a} Controls",
            _ => "",
        }
    }

    /// Whether a menu row opens a page of its own.
    pub(super) fn menu_row_opens(&self, heading: usize, item: usize) -> bool {
        match heading {
            // The main menu and Settings.
            0 | 26 => true,
            // Library's Saves & States, RomM Server and Cart Studio.
            5 => matches!(item, 135 | 150 | 2),
            // Interface's Status Bar; Theme's Wallpaper Options.
            82 => item == 58,
            195 => item == 198,
            _ => false,
        }
    }

    /// The path line and side-cart faces the shown page needs.
    pub(super) fn prepare_menu_look(&mut self) {
        let path = match self.overlay {
            ShelfOverlay::None | ShelfOverlay::Shelves { .. } | ShelfOverlay::About { .. } => "",
            ShelfOverlay::CartStudio | ShelfOverlay::CartLibrary | ShelfOverlay::Romm => self.studio_page_path(),
            ShelfOverlay::InterfaceSettings { .. } => self.menu_path(59),
            ShelfOverlay::RotateSettings { .. } => self.menu_path(147),
            ShelfOverlay::WallpaperSettings { .. } => self.menu_path(148),
            ShelfOverlay::ThemeSettings { .. } => self.menu_path(195),
            ShelfOverlay::ControlsSettings { .. } | ShelfOverlay::ControlsPort { .. }
            | ShelfOverlay::Hotkeys { .. } => self.controls_path(),
            ShelfOverlay::Menu { .. } => self.menu_path(0),
            ShelfOverlay::Library { .. } => self.menu_path(5),
            ShelfOverlay::SavesStates { .. } => self.menu_path(151),
            ShelfOverlay::Settings { .. } => self.menu_path(26),
            ShelfOverlay::GeneralSettings { .. } => self.menu_path(82),
        };
        // The menus' paths drawn ahead on a still shelf, one a frame
        // (beta42): a page's first opening drew its own, ~50 ms on the KONKR.
        if matches!(self.overlay, ShelfOverlay::None) && !self.inserted && self.last_cart_navigation.elapsed() >= Duration::from_secs(2) && !self.shelves.get(self.active).is_some_and(|s| s.is_scrolling()) {
            if let Some(&ahead) = MENU_PATHS_AHEAD.iter().find(|p| !self.menu_paths.contains_key(*p)) {
                let face = menu_style::menu_path_face(ahead);
                let tex = self.gpu.create_face(&face);
                self.menu_paths.insert(ahead, (tex, face.w, face.h));
            }
        }
        if !path.is_empty() && !self.menu_paths.contains_key(path) {
            let face = menu_style::menu_path_face(path);
            let tex = self.gpu.create_face(&face);
            self.menu_paths.insert(path, (tex, face.w, face.h));
        }
    }

    /// The room right of the main or game menu's rows for the selected
    /// cart, where the screen is wide enough for both.
    pub(super) fn menu_side_room(&self, heading: usize, items: &[usize]) -> Option<f32> {
        if heading != 19 || self.menu_side.is_none() { return None; }
        let shelf = self.shelves.get(self.active)?;
        shelf.carts.get(shelf.index)?;
        shelf.face(shelf.index)?;
        let widest = items.iter()
            .filter_map(|&item| self.menu_textures.get(item)).map(|t| t.1).max().unwrap_or(0);
        let room = out_w() as f32 - (37.0 + widest as f32 * 0.79 + 40.0);
        (room >= SIDE_MIN).then_some(room.min(SIDE_MAX))
    }

    /// The selected cart, its title and its system, centred in `room` at
    /// the right of `shown` rows from `top`.
    pub(super) fn draw_menu_side(&self, room: f32, top: f32, shown: usize, fade: f32,
                                 out: &mut Vec<Draw>) {
        let Some((_, [title, system])) = self.menu_side else { return };
        let Some(shelf) = self.shelves.get(self.active) else { return };
        let (Some(cart), Some(tex)) = (shelf.carts.get(shelf.index), shelf.face(shelf.index)) else {
            return;
        };
        let (bw, bh) = dslot_ui::body_box(dslot_ui::body_of(cart));
        let (bw, bh) = (bw.max(1) as f32, bh.max(1) as f32);
        let k = ((room - 64.0).min(264.0) / bw).min(170.0 / bh);
        let (w, h) = ((bw * k).round(), (bh * k).round());
        let centre = (out_w() as f32 - room / 2.0).round();
        let lines = room - 28.0;
        let title_scale = 0.56f32.min(lines / title.1.max(1) as f32);
        let system_scale = 1.0f32.min(lines / system.1.max(1) as f32);
        let (title_h, system_h) = (title.2 as f32 * title_scale, system.2 as f32 * system_scale);
        let block = h + 10.0 + title_h + system_h;
        let y = (top + shown as f32 * QUICK_PITCH / 2.0 - block / 2.0).round();
        self.without_ink(out, |out| out.push(Draw::Tex { x: centre - w / 2.0, y, w, h, tex, alpha: fade }));
        let title_w = title.1 as f32 * title_scale;
        out.push(Draw::Tex { x: (centre - title_w / 2.0).round(), y: y + h + 10.0,
            w: title_w, h: title_h, tex: title.0, alpha: 0.92 * fade });
        let system_w = system.1 as f32 * system_scale;
        out.push(Draw::Tex { x: (centre - system_w / 2.0).round(), y: y + h + 10.0 + title_h,
            w: system_w, h: system_h, tex: system.0, alpha: 0.5 * fade });
    }

    pub(super) fn studio_page_path(&self) -> &'static str {
        match self.overlay {
            ShelfOverlay::CartLibrary => "Menu \u{203a} Library",
            // From Library > Cart Studio's shelves, or X on a cart of the home.
            ShelfOverlay::CartStudio if self.studio.as_ref().is_some_and(|s| s.from_library) =>
                "Library \u{203a} Cart Studio",
            ShelfOverlay::CartStudio => "D-Slot",
            ShelfOverlay::Romm => "Menu \u{203a} Library",
            _ => "",
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_short_page_keeps_every_row_whole() {
        for i in 0..5 {
            assert_eq!(row_place(i, 5, 0.0, 0.0, VISIBLE_ROWS), Some((i as f32 * QUICK_PITCH, 1.0)));
        }
    }

    #[test]
    fn a_long_page_dims_the_edge_row_before_hidden_rows() {
        let max = 2.0 * QUICK_PITCH;
        // At the top: nothing above, more below.
        assert_eq!(row_place(0, 8, 0.0, max, VISIBLE_ROWS).unwrap().1, 1.0);
        assert_eq!(row_place(5, 8, 0.0, max, VISIBLE_ROWS).unwrap().1, 0.5);
        assert!(row_place(6, 8, 0.0, max, VISIBLE_ROWS).is_none(), "the seventh row is out of sight");
        // At the end: more above, nothing below.
        assert_eq!(row_place(2, 8, max, max, VISIBLE_ROWS).unwrap(), (0.0, 0.5));
        assert_eq!(row_place(7, 8, max, max, VISIBLE_ROWS).unwrap().1, 1.0);
        assert!(row_place(1, 8, max, max, VISIBLE_ROWS).is_none());
    }

    #[test]
    fn a_row_fades_as_it_slides_out() {
        let max = 2.0 * QUICK_PITCH;
        let (dy, shows) = row_place(0, 8, QUICK_PITCH / 2.0, max, VISIBLE_ROWS).unwrap();
        assert_eq!(dy, -QUICK_PITCH / 2.0);
        assert!(shows > 0.0 && shows < 0.5);
        // The rows between the edges stay whole throughout.
        assert_eq!(row_place(3, 8, QUICK_PITCH / 2.0, max, VISIBLE_ROWS).unwrap().1, 1.0);
    }
}

/// Writes the menus as drawn, one PNG a page, into $SCRATCH_MENUS: a look
/// at them without a handheld. Does nothing without the variable.
#[cfg(all(test, target_os = "linux"))]
mod render {
    use super::*;

    #[test]
    fn apps_and_folder_pickers_return_to_their_original_menu_row() {
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        for page in [ShelfOverlay::Menu { row: main_menu_row(48) },
                     ShelfOverlay::Library { row: library_row(LIBRARY_ROM_FOLDER) },
                     ShelfOverlay::SavesStates { row: saves_row(SAVES_SAVE_FOLDER).unwrap() }] {
            engine.overlay = page;
            engine.handle(Input::Key(96, true));
            assert!(engine.external_pending);
            engine.handle(Input::Suspend);
            engine.handle(Input::Reset);
            assert_eq!(engine.overlay, page);
            engine.handle(Input::ExternalReturn);
            assert!(!engine.external_pending);
            assert_eq!(engine.overlay, page);
            assert!(engine.menu_held.is_none());
        }
        // Refresh Library opens nothing: back to the shelf, where its scan shows.
        engine.overlay = ShelfOverlay::Library { row: library_row(LIBRARY_REFRESH) };
        engine.handle(Input::Key(96, true));
        assert_eq!(engine.overlay, ShelfOverlay::None);
        assert!(!engine.external_pending);
    }

    #[test]
    fn cart_studio_names_the_page_it_was_opened_from() {
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        engine.open_cart_studio();
        assert_eq!(engine.studio_page_path(), "D-Slot");
        let cart = engine.shelves[engine.active].carts[0].clone();
        engine.open_cart_studio_on(cart, None, true);
        assert_eq!(engine.studio_page_path(), "Library \u{203a} Cart Studio");
    }

    /// Bright ink columns of the selected row, grouped into glyphs:
    /// (first column, last column, top row, bottom row).
    fn glyphs_in_row(engine: &mut Engine, row_y: (usize, usize)) -> Vec<(usize, usize, usize, usize)> {
        for _ in 0..40 {
            engine.draw(0);
            std::thread::sleep(std::time::Duration::from_millis(12));
        }
        let rgba = engine.gpu.read_frame();
        let (w, _) = panel_size();
        let w = w as usize;
        let lit = |x: usize, y: usize| {
            let at = (y * w + x) * 4;
            (rgba[at] as u32 + rgba[at + 1] as u32 + rgba[at + 2] as u32) > 3 * 150
        };
        let mut glyphs: Vec<(usize, usize, usize, usize)> = Vec::new();
        for x in 0..w {
            let rows: Vec<usize> = (row_y.0..row_y.1).filter(|&y| lit(x, y)).collect();
            let (Some(&top), Some(&bottom)) = (rows.first(), rows.last()) else { continue };
            match glyphs.last_mut() {
                Some(g) if x <= g.1 + 6 => { g.1 = x; g.2 = g.2.min(top); g.3 = g.3.max(bottom); }
                _ => glyphs.push((x, x, top, bottom)),
            }
        }
        glyphs
    }

    /// Interface > Theme: Mode, Wallpaper and Accent Color on one page,
    /// the rest behind Wallpaper Options; B goes back up a page at a time.
    #[test]
    fn the_theme_page_changes_the_mode_and_the_accent() {
        let _surface = dslot_gfx::TestEgl::new();
        menu_style::set_palette(None);
        menu_style::set_oled(false);
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        let mut press = |engine: &mut Engine, key: i32| {
            engine.handle(Input::Key(key, true));
            engine.handle(Input::Key(key, false));
        };
        engine.overlay = ShelfOverlay::Settings { row: settings_row(85) };
        press(&mut engine, 96);
        assert!(matches!(engine.overlay, ShelfOverlay::ThemeSettings { row: 0 }));
        // Mode: Dark, then Light to the right (Light, Medium, Dark round),
        // Medium two to the left.
        assert_eq!(engine.settings.theme_mode(), 2);
        press(&mut engine, 22);
        assert_eq!(engine.settings.appearance, crate::settings::Appearance::Light);
        press(&mut engine, 21);
        press(&mut engine, 21);
        assert_eq!((engine.settings.theme_mode(), engine.settings.theme_medium), (1, true));
        press(&mut engine, 22);
        assert_eq!(engine.settings.theme_mode(), 2);
        // Accent Color, two rows down: Yellow, then the systems' own again.
        press(&mut engine, 20);
        press(&mut engine, 20);
        assert!(matches!(engine.overlay, ShelfOverlay::ThemeSettings { row: 2 }));
        assert_eq!(SETTING_VALUE_NAMES[setting_face(ACCENT_KEY, &engine.settings).unwrap()], "OFF");
        press(&mut engine, 22);
        assert!(engine.settings.style_set && engine.settings.mosaic_accent == 1);
        assert_eq!(SETTING_VALUE_NAMES[setting_face(ACCENT_KEY, &engine.settings).unwrap()], "YELLOW");
        press(&mut engine, 21);
        assert_eq!(engine.settings.mosaic_accent, 0);
        // Wallpaper Options, and B back to its row, then to Theme's.
        press(&mut engine, 20);
        press(&mut engine, 96);
        assert!(matches!(engine.overlay, ShelfOverlay::WallpaperSettings { row: 0 }));
        press(&mut engine, 97);
        assert!(matches!(engine.overlay, ShelfOverlay::ThemeSettings { row: THEME_OPTIONS_ROW }));
        press(&mut engine, 97);
        assert_eq!(engine.overlay, ShelfOverlay::Settings { row: settings_row(85) });
        dslot_ui::set_mosaic_style(dslot_ui::MosaicStyle::default());
    }

    #[test]
    fn setting_arrows_are_centred_on_their_value() {
        let _surface = dslot_gfx::TestEgl::new();
        // Dark's bar and white text on this thread, whatever theme another
        // test left behind: a Light bar from the theme test running beside
        // it lit the whole row as one glyph (the CI's occasional failure).
        menu_style::set_palette(None);
        menu_style::set_oled(false);
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        // Theme's Mode: a value with its arrows.
        engine.overlay = ShelfOverlay::ThemeSettings { row: 0 };
        let (_, h) = panel_size();
        let k = h as f32 / OUT_H as f32;
        // The selected row's band, in panel pixels.
        let top = engine.menu_rows_top(THEME_ROWS.len());
        let band = ((top * k) as usize, ((top + QUICK_PITCH) * k) as usize);
        let glyphs = glyphs_in_row(&mut engine, band);
        let mid = |g: &(usize, usize, usize, usize)| (g.2 + g.3) as f32 / 2.0;
        // The arrows are the last glyph and the one before the value.
        let right_arrow = glyphs.last().unwrap();
        let value = &glyphs[glyphs.len() - 2];
        assert!((mid(right_arrow) - mid(value)).abs() <= 1.0,
            "arrow centred at {} but the value at {}", mid(right_arrow), mid(value));
    }

    #[test]
    fn light_and_original_menus_take_their_palette_and_dark_ink() {
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        // Start from a known theme even if another fixture persisted settings.
        engine.settings.appearance = crate::settings::Appearance::Dark;
        menu_style::set_palette(None);
        menu_style::set_oled(false);
        engine.overlay = ShelfOverlay::Menu { row: 1 };
        let pixel = |engine: &mut Engine, x: f32, y: f32| {
            for _ in 0..30 {
                engine.draw(0);
                std::thread::sleep(std::time::Duration::from_millis(12));
            }
            let rgba = engine.gpu.read_frame();
            let (w, h) = panel_size();
            let k = h as f32 / OUT_H as f32;
            let at = (((y * k) as usize) * w as usize + (x * k) as usize) * 4;
            [rgba[at], rgba[at + 1], rgba[at + 2]]
        };
        // Liquid glass (Diego 2026-12-18): the ground is the theme's colour
        // over the blurred wallpaper and under the glass, so near it.
        let near = |got: [u8; 3], want: [u8; 3]| {
            let off = (0..3).map(|i| (got[i] as i32 - want[i] as i32).abs()).max().unwrap();
            assert!(off <= 56, "{got:?} is far from {want:?}");
        };
        // Dark: no palette, no ink.
        near(pixel(&mut engine, 700.0, 460.0), menu_style::menu_ground_rgb());
        assert!(engine.menu_ink().is_none());
        // Dark > OLED > Light.
        engine.cycle_appearance(true);
        engine.cycle_appearance(true);
        near(pixel(&mut engine, 700.0, 460.0), menu_style::MenuPalette::LIGHT.ground);
        assert!(engine.menu_ink().is_some());
        // The selected row's bar is white, a little see-through, and its label dark.
        let top = engine.menu_rows_top(6) + QUICK_PITCH;
        assert!(pixel(&mut engine, 300.0, top + 8.0).iter().all(|&v| v >= 215));
        let darkest = (40..240).map(|x| pixel(&mut engine, x as f32, top + QUICK_PITCH / 2.0))
            .map(|c| c.iter().map(|&v| v as u32).sum::<u32>()).min().unwrap();
        assert!(darkest < 3 * 90, "the selected label isn't dark: {darkest}");
        // Original on a GBA shelf: indigo, white text, nothing redrawn.
        engine.cycle_appearance(true);
        near(pixel(&mut engine, 700.0, 460.0), menu_style::MenuPalette::original(6).ground);
        assert!(engine.menu_ink().is_none());
        // Back to Dark.
        engine.cycle_appearance(true);
        near(pixel(&mut engine, 700.0, 460.0), menu_style::menu_ground_rgb());
        assert!(menu_style::palette().is_none());
    }

    #[test]
    fn light_legends_keep_their_keycaps_and_ink_only_their_words() {
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        engine.overlay = ShelfOverlay::Menu { row: 1 };
        // Dark: the legends as made, nothing swapped.
        engine.draw(0);
        let mut out = Vec::new();
        engine.draw_overlay(&mut out);
        let drawn = |out: &[Draw], tex| out.iter().position(|d| matches!(d, Draw::Tex { tex: t, .. } if *t == tex));
        assert!(drawn(&out, engine.menu_hints[0].0).is_some());
        // Light: each legend's twin, drawn with no ink map over it.
        engine.cycle_appearance(true);
        engine.cycle_appearance(true);
        engine.draw(0);
        let mut out = Vec::new();
        engine.draw_overlay(&mut out);
        assert!(drawn(&out, engine.menu_hints[0].0).is_none());
        let twin = engine.ink_hints.iter().find(|h| h.white == engine.menu_hints[0].0).unwrap().themed;
        let at = drawn(&out, twin).expect("the Select legend's twin");
        assert_eq!(out[at - 1], Draw::Ink(None));
        assert_eq!(out[at + 1], Draw::Ink(engine.menu_ink()));
        // Its word is dark, its keycap the same as Dark's.
        let ink = menu_style::palette().unwrap().ink.unwrap();
        let light = dslot_ui::hint_face_ink("A", "Select", ink);
        let dark = dslot_ui::hint_face("A", "Select");
        let split = dslot_ui::density::px(dslot_ui::hint_label_x("A")) as usize;
        use dslot_ui::density::Face;
        let (w, _) = light.texels();
        let rows = light.rgba.len() / 4 / w as usize;
        for y in 0..rows { for x in 0..w as usize {
            let at = (y * w as usize + x) * 4;
            if x < split { assert_eq!(light.rgba[at..at + 4], dark.rgba[at..at + 4], "keycap at {x},{y}"); }
        }}
        let word_dark = (0..rows).flat_map(|y| (split..w as usize).map(move |x| (y, x)))
            .any(|(y, x)| { let at = (y * w as usize + x) * 4; light.rgba[at + 3] > 200 && light.rgba[at] < 80 });
        assert!(word_dark, "the word isn't in the dark ink");
    }

    #[test]
    fn the_default_wallpaper_is_the_shelf_s_mosaic_in_the_theme_s_colours() {
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        engine.settings.wallpaper = crate::settings::WallpaperPick::Default;
        engine.reload_wallpaper(None);
        let mosaic = |engine: &Engine, theme| dslot_ui::mosaic_native(engine.active, theme, dslot_ui::MosaicLook::SHARP).unwrap();
        // Dark: the dark mosaic, the status line white over it.
        assert_eq!(engine.settings.appearance, crate::settings::Appearance::Dark);
        assert_eq!(engine.wallpaper_top_luma, Some(dslot_ui::top_line_luma(
            &mosaic(&engine, dslot_ui::MosaicTheme::Dark), dslot_ui::native_w())));
        assert!(!engine.top_line_dark_ink());
        // Dark > OLED > Light: the cream mosaic, the line black.
        engine.cycle_appearance(true);
        engine.cycle_appearance(true);
        assert_eq!(engine.wallpaper_top_luma, Some(dslot_ui::top_line_luma(
            &mosaic(&engine, dslot_ui::MosaicTheme::Light), dslot_ui::native_w())));
        assert!(engine.top_line_dark_ink());
        // Every shelf gets its own mosaic, the one on screen first.
        assert!(engine.shelf_wallpaper_rx.is_some());
        // Light's cream: the shelf's name, letter and title in dark ink.
        assert!(engine.shelf_ink().is_some());
        // Original: light on the GBA, white words over the Mega Drive's grey.
        engine.cycle_appearance(true);
        assert_eq!(engine.settings.appearance, crate::settings::Appearance::Original);
        assert_eq!(engine.active, 0);
        assert!(engine.shelf_ink().is_some());
        engine.active = 5;
        assert!(engine.shelf_ink().is_none());
        engine.active = 0;
        // Dark: white words.
        engine.cycle_appearance(true);
        assert!(engine.shelf_ink().is_none());
    }

    #[test]
    fn no_wallpaper_shows_each_theme_s_colour() {
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        let corner = |engine: &mut Engine| {
            for _ in 0..30 {
                engine.draw(0);
                std::thread::sleep(std::time::Duration::from_millis(12));
            }
            let rgba = engine.gpu.read_frame();
            let (w, _) = panel_size();
            let at = (40 * w as usize + 4) * 4;
            [rgba[at], rgba[at + 1], rgba[at + 2]]
        };
        let f = |c: [f32; 4]| [0, 1, 2].map(|i| (c[i] * 255.0).round() as u8);
        // From the wood wallpaper, as on a handheld (the 2.4.0-menus6 Theme
        // choice kept drawing the image it left), to None.
        engine.settings.wallpaper = crate::settings::WallpaperPick::Slot;
        engine.reload_wallpaper(None);
        assert!(engine.wallpaper_texture.is_some());
        let wood = corner(&mut engine);
        engine.settings.wallpaper = crate::settings::WallpaperPick::None;
        engine.reload_wallpaper(None);
        assert_ne!(corner(&mut engine), wood);
        assert_eq!(corner(&mut engine), f(menu_style::DARK_SHELF));
        assert!(!engine.top_line_dark_ink());
        // Dark > OLED: black.
        engine.cycle_appearance(true);
        assert_eq!(corner(&mut engine), [0, 0, 0]);
        // Light: cream, the words over it dark.
        engine.cycle_appearance(true);
        assert_eq!(corner(&mut engine), menu_style::MenuPalette::LIGHT.shelf);
        assert!(engine.top_line_dark_ink() && engine.shelf_ink().is_some());
        // Original on a GBA shelf: lavender.
        engine.cycle_appearance(true);
        assert_eq!(corner(&mut engine), menu_style::MenuPalette::original(6).shelf);
        assert!(engine.shelf_ink().is_some());
        // Any image chosen covers the colour again.
        engine.settings.wallpaper = crate::settings::WallpaperPick::Slot;
        engine.settings.wallpaper_look.blur = 60;
        engine.reload_wallpaper(None);
        assert_ne!(corner(&mut engine), menu_style::MenuPalette::original(6).shelf);
        assert!(engine.shelf_ink().is_none());
        // Left goes back the same way: Light.
        engine.cycle_appearance(false);
        assert_eq!(engine.settings.appearance, crate::settings::Appearance::Light);
        engine.cycle_appearance(false);
        engine.cycle_appearance(false);
        assert_eq!(engine.settings.appearance, crate::settings::Appearance::Dark);
    }

    /// Search (D-Slot): the menu's first row lists the library for its
    /// window, and a game chosen there moves the shelf to it.
    #[test]
    fn search_lists_the_library_and_moves_the_shelf_to_a_game() {
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        assert_eq!(MAIN_MENU_ROWS[0], SEARCH_ROW);
        assert_eq!(MENU_TEXT[SEARCH_ROW], "Search");
        assert!(!MAIN_MENU_ROWS.contains(&31), "About is Settings' row");
        assert!(MAIN_MENU_ROWS.len() <= 6, "the main menu never scrolls");
        engine.publish_search_index();
        let index = SEARCH_INDEX.lock().unwrap_or_else(|e| e.into_inner()).clone().unwrap_or_default();
        let fusion = "content://roms/Metroid Fusion.gba";
        assert!(index.lines().any(|line| line.ends_with(&format!("\t{fusion}"))
            && line.split('\t').count() == 4), "{index}");
        engine.overlay = ShelfOverlay::Menu { row: 0 };
        assert!(engine.select_cart_by_uri(fusion));
        assert_eq!(engine.overlay, ShelfOverlay::None);
        let shelf = &engine.shelves[engine.active];
        assert_eq!(shelf.carts[shelf.index].rom.to_string_lossy(), fusion);
        assert!(!engine.select_cart_by_uri("content://roms/Missing.gba"));
    }

    fn entries() -> Vec<RomEntry> {
        let json: Vec<String> = ["Pokemon Emerald", "Metroid Fusion"].iter().map(|n| format!(
            r#"{{"title":"{n}","platform":"GBA","uri":"content://roms/{n}.gba","code":"AXXE"}}"#)).collect();
        serde_json::from_str(&format!("[{}]", json.join(","))).unwrap()
    }

    fn shoot(engine: &mut Engine, dir: &std::path::Path, name: &str) {
        for _ in 0..40 {
            engine.draw(0);
            std::thread::sleep(std::time::Duration::from_millis(12));
        }
        save(engine, dir, name);
    }

    fn save(engine: &Engine, dir: &std::path::Path, name: &str) {
        let rgba = engine.gpu.read_frame();
        let (w, h) = panel_size();
        let file = std::io::BufWriter::new(std::fs::File::create(dir.join(name)).unwrap());
        let mut enc = png::Encoder::new(file, w, h);
        enc.set_color(png::ColorType::Rgba);
        enc.set_depth(png::BitDepth::Eight);
        enc.write_header().unwrap().write_image_data(&rgba).unwrap();
    }

    #[test]
    fn render_menus() {
        let Ok(dir) = std::env::var("SCRATCH_MENUS") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        // $SCRATCH_PANEL: another panel than the KONKR's, as "1240x1080".
        if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
            .and_then(|size| size.split_once('x'))
            .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
            PANEL_SIZE.store(w << 32 | h, Ordering::Release);
        }
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        shoot(&mut engine, &dir, "00_home.png");
        let pages: Vec<(&str, ShelfOverlay)> = vec![
            ("01_menu", ShelfOverlay::Menu { row: 1 }),
            ("02_library_top", ShelfOverlay::Library { row: 0 }),
            ("03_library_end", ShelfOverlay::Library { row: library_row(LIBRARY_REFRESH) }),
            ("03_saves_states", ShelfOverlay::SavesStates { row: 3 }),
            ("04_settings", ShelfOverlay::Settings { row: 1 }),
            ("08_interface", ShelfOverlay::GeneralSettings { row: 2 }),
            ("09_status_bar", ShelfOverlay::InterfaceSettings { row: 0 }),
            ("09_wallpaper", ShelfOverlay::WallpaperSettings { row: 0 }),
            ("09_theme", ShelfOverlay::ThemeSettings { row: 0 }),
            ("10_about", ShelfOverlay::About { row: 0 }),
            ("11_controls", ShelfOverlay::ControlsSettings { row: 0 }),
            ("12_hotkeys", ShelfOverlay::Hotkeys { row: 5 }),
        ];
        for (name, overlay) in pages {
            engine.overlay = overlay;
            shoot(&mut engine, &dir, &format!("{name}.png"));
        }
        // A long page on its way down a row.
        engine.overlay = ShelfOverlay::Library { row: library_row(LIBRARY_ROMM) };
        shoot(&mut engine, &dir, "13_slide_a.png");
        engine.overlay = ShelfOverlay::Library { row: library_row(LIBRARY_REFRESH) };
        for _ in 0..3 {
            engine.draw(0);
            std::thread::sleep(std::time::Duration::from_millis(25));
        }
        save(&engine, &dir, "14_slide_b.png");
    }

    /// $SCRATCH_SYSTEMS (3.0 visuals preview): each new system's shelf,
    /// then its cart opened on its board where it opens, in Dark and Light.
    #[test]
    fn render_new_systems() {
        let Ok(dir) = std::env::var("SCRATCH_SYSTEMS") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
            .and_then(|size| size.split_once('x'))
            .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
            PANEL_SIZE.store(w << 32 | h, Ordering::Release);
        }
        let carts: [(&str, &str, &str); 17] = [
            ("SMS", "Alex Kidd in Miracle World (USA, Europe)", "sms"),
            ("SMS", "Hokuto no Ken (Japan)", "sms"),
            ("SMS", "Bomb Jack (Japan)", "sms"),
            ("GG", "Sonic The Hedgehog (World)", "gg"),
            ("GG", "Micro Machines (Europe)", "gg"),
            ("GG", "Coca-Cola Kid (Japan)", "gg"),
            ("NGP", "SNK vs. Capcom - The Match of the Millennium (World)", "ngc"),
            ("NGP", "Metal Slug - 1st Mission (World)", "ngp"),
            ("NGP", "Sonic the Hedgehog - Pocket Adventure (World)", "ngc"),
            ("WS", "Final Fantasy (Japan)", "wsc"),
            ("WS", "Gunpey (Japan)", "ws"),
            ("WS", "Klonoa - Moonlight Museum (Japan)", "ws"),
            ("LYNX", "California Games (USA, Europe)", "lnx"),
            ("LYNX", "Chip's Challenge (USA, Europe)", "lnx"),
            ("POKEMINI", "Pokemon Pinball Mini (USA)", "min"),
            ("POKEMINI", "Pokemon Party Mini (Europe)", "min"),
            ("POKEMINI", "Pokemon Puzzle Collection (Europe)", "min"),
        ];
        let json: Vec<String> = carts.iter().enumerate().map(|(i, (p, t, e))| format!(
            r#"{{"title":"{t}","filename":"{t}.{e}","platform":"{p}","uri":"content://roms/{i}.{e}"}}"#)).collect();
        let entries: Vec<RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
        let _surface = dslot_gfx::TestEgl::new();
        menu_style::set_palette(None);
        menu_style::set_oled(false);
        let mut engine = Engine::new(1, Some(&entries)).unwrap();
        engine.settings.show_titles = true;
        engine.settings.wallpaper = crate::settings::WallpaperPick::Default;
        // Dark, then Light (Dark > OLED > Light), then Original.
        for (theme, steps) in [("dark", 0), ("light", 2), ("original", 1)] {
            for _ in 0..steps { engine.cycle_appearance(true); }
            engine.reload_wallpaper(None);
            for (n, platform) in [Platform::Sms, Platform::Gg, Platform::Ngp, Platform::Ws,
                Platform::Lynx, Platform::Pokemini].into_iter().enumerate() {
                let rack = platform as usize;
                engine.active = rack;
                for at in 0..engine.shelves[rack].carts.len() {
                    engine.shelves[rack].select(at);
                    shoot(&mut engine, &dir, &format!("{theme}_{n}_{}_{at}.png", platform.system().dir));
                }
            }
        }
    }

    /// $SCRATCH_NEOGEO_PCE (3.2 preview): the Neo Geo's and PC Engine's
    /// shelves in Dark, Light and Original, and each cart opened on its
    /// board in Dark (the file's core only: one chip lit).
    #[test]
    fn render_neogeo_pce() {
        let Ok(dir) = std::env::var("SCRATCH_NEOGEO_PCE") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        let entries: Vec<RomEntry> = serde_json::from_str(r#"[
            {"title":"mslug","filename":"mslug.zip","platform":"NEOGEO","uri":"content://roms/0.zip","rom_ext":"zip"},
            {"title":"kof98","filename":"kof98.neo","platform":"NEOGEO","uri":"content://roms/1.neo","rom_ext":"neo"},
            {"title":"Bonk's Adventure (USA)","filename":"Bonk's Adventure (USA).pce","platform":"PCE","uri":"content://roms/2.pce","rom_ext":"pce"},
            {"title":"Daimakaimura (Japan)","filename":"Daimakaimura (Japan).sgx","platform":"PCE","uri":"content://roms/3.sgx","rom_ext":"sgx"}
        ]"#).unwrap();
        let _surface = dslot_gfx::TestEgl::new();
        menu_style::set_palette(None);
        menu_style::set_oled(false);
        crate::library::LIBRARY.lock().unwrap().entries = Some(entries.clone());
        let mut engine = Engine::new(1, Some(&entries)).unwrap();
        engine.settings.show_titles = true;
        engine.settings.wallpaper = crate::settings::WallpaperPick::Default;
        for (theme, steps) in [("dark", 0), ("light", 2), ("original", 1)] {
            for _ in 0..steps { engine.cycle_appearance(true); }
            engine.reload_wallpaper(None);
            for platform in [Platform::NeoGeo, Platform::Pce] {
                let rack = platform as usize;
                engine.active = rack;
                for at in 0..engine.shelves[rack].carts.len() {
                    engine.shelves[rack].select(at);
                    shoot(&mut engine, &dir, &format!("{theme}_{}_{at}.png", platform.system().dir));
                }
            }
        }
    }

    /// $SCRATCH_STUDIO (preview): Cart Studio on the panel in
    /// $SCRATCH_PANEL, a row at a time.
    #[test]
    fn render_studio() {
        let Ok(dir) = std::env::var("SCRATCH_STUDIO") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
            .and_then(|size| size.split_once('x'))
            .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
            PANEL_SIZE.store(w << 32 | h, Ordering::Release);
        }
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        engine.open_cart_studio();
        for _ in 0..60 { engine.draw(0); std::thread::sleep(std::time::Duration::from_millis(16)); }
        for row in 0..4 {
            if let Some(studio) = engine.studio.as_mut() { studio.row = row; }
            shoot(&mut engine, &dir, &format!("studio_{row}.png"));
        }
    }

    /// $SCRATCH_CAPTIONS (preview): long game names under their carts, in
    /// Cart Studio and on RomM's page, on the panel in $SCRATCH_PANEL.
    #[test]
    fn render_captions() {
        let Ok(dir) = std::env::var("SCRATCH_CAPTIONS") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
            .and_then(|size| size.split_once('x'))
            .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
            PANEL_SIZE.store(w << 32 | h, Ordering::Release);
        }
        let names = ["Adventures of Batman & Robin, The", "007 - NightFire",
            "2 Games in 1 - Dr. Mario + Puzzle League", "3 Games in 1! - SpongeBob SquarePants - Battle for Bikini Bottom + The Movie",
            "3 Game Pack! - The Game of Life + Payday + Yahtzee", "3 Games in One! - Yars' Revenge + Asteroids + Pong",
            "Pokemon Emerald"];
        let mut json: Vec<String> = names.iter().enumerate().map(|(i, n)| format!(
            r#"{{"title":"{n}","platform":"GBA","uri":"content://roms/g{i}.gba","code":"AXXE"}}"#)).collect();
        // A tall cart (NES) with a long name: less room under it.
        json.push(r#"{"title":"Teenage Mutant Ninja Turtles II - The Arcade Game","platform":"NES","uri":"content://roms/tmnt2.nes"}"#.into());
        let entries: Vec<RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries)).unwrap();
        let shelf = &mut engine.shelves[engine.active];
        if let Some(at) = shelf.carts.iter().position(|c| dslot_ui::label_text(c).to_uppercase().contains("BATMAN")) { shelf.select(at); }
        engine.open_cart_studio();
        for _ in 0..60 { engine.draw(0); std::thread::sleep(std::time::Duration::from_millis(16)); }
        shoot(&mut engine, &dir, "studio.png");
        engine.studio = None;
        engine.overlay = ShelfOverlay::None;
        if let Some(nes) = engine.shelves.iter().position(|s| s.carts.iter().any(|c| dslot_ui::label_text(c).to_uppercase().contains("TURTLES"))) {
            engine.active = nes;
            let at = engine.shelves[nes].carts.iter().position(|c| dslot_ui::label_text(c).to_uppercase().contains("TURTLES")).unwrap();
            engine.shelves[nes].select(at);
            engine.open_cart_studio();
            for _ in 0..60 { engine.draw(0); std::thread::sleep(std::time::Duration::from_millis(16)); }
            shoot(&mut engine, &dir, "studio_tall.png");
            engine.studio = None;
            engine.overlay = ShelfOverlay::None;
        }
        engine.open_romm();
        let romm: Vec<String> = names.iter().enumerate().map(|(i, n)| format!(
            r#"{{"id":{},"platform":"GBA","title":"{n} (USA)","label":""}}"#, i + 1)).collect();
        let catalog: Vec<super::romm::RommEntry> = serde_json::from_str(&format!("[{}]", romm.join(","))).unwrap();
        engine.handle(Input::RommCatalog(catalog));
        for _ in 0..60 { engine.draw(0); std::thread::sleep(std::time::Duration::from_millis(16)); }
        shoot(&mut engine, &dir, "romm.png");
        if let Some(page) = engine.romm.as_mut() { page.cursor = 3; }
        for _ in 0..90 { engine.draw(0); std::thread::sleep(std::time::Duration::from_millis(16)); }
        shoot(&mut engine, &dir, "romm_chosen.png");
    }

    /// $SCRATCH_ROTATE: the RG Rotate's pages and its closed covers.
    #[test]
    fn render_rotate() {
        let Ok(dir) = std::env::var("SCRATCH_ROTATE") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        PANEL_SIZE.store(720 << 32 | 720, Ordering::Release);
        *DEVICE_NAME.lock().unwrap() = ("Anbernic RG Rotate".into(), "RG Rotate".into());
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries())).unwrap();
        *SYSTEM_STATUS.lock().unwrap() = SystemStatus { clock: "21:42".into(), date: "Sat 14 Nov".into(),
            battery: Some(Battery { percent: 76, charge: Charge::Discharging }) };
        SYSTEM_STATUS_REV.fetch_add(1, Ordering::Release);
        shoot(&mut engine, &dir, "00_home.png");
        engine.overlay = ShelfOverlay::Settings { row: 5 };
        shoot(&mut engine, &dir, "01_settings.png");
        engine.overlay = ShelfOverlay::RotateSettings { row: 0 };
        shoot(&mut engine, &dir, "02_handheld.png");
        engine.overlay = ShelfOverlay::InterfaceSettings { row: 0 };
        shoot(&mut engine, &dir, "03_status_bar.png");
        engine.overlay = ShelfOverlay::None;
        for (mode, name) in [(0, "drifting_shelf"), (1, "last_played"), (2, "random_cart"), (3, "black"),
            (4, "digital_clock"), (5, "analog_clock")] {
            engine.settings.rotate_shelf_cover = mode;
            engine.handle(Input::LidCover(true, false));
            // Halfway through the close, then closed.
            for _ in 0..12 { engine.draw(0); std::thread::sleep(std::time::Duration::from_millis(16)); }
            save(&engine, &dir, &format!("1{mode}_{name}_closing.png"));
            shoot(&mut engine, &dir, &format!("1{mode}_{name}.png"));
            engine.handle(Input::LidCover(false, false));
            shoot(&mut engine, &dir, &format!("1{mode}_{name}_open.png"));
        }
        // On charge, so the bolt shows too.
        *SYSTEM_STATUS.lock().unwrap() = SystemStatus { clock: "21:42".into(), date: "Sat 14 Nov".into(),
            battery: Some(Battery { percent: 76, charge: Charge::Charging }) };
        SYSTEM_STATUS_REV.fetch_add(1, Ordering::Release);
        shoot(&mut engine, &dir, "20_home_charging.png");
    }

    /// Times slot.'s own work without a handheld (beta41): the cold
    /// renderer's steps, then every frame of a shelf switch, a scroll and
    /// the menu opening, with the build part's spans. Software GL makes the
    /// gpu part meaningless here; the CPU parts compare. $SCRATCH_BENCH on.
    #[test]
    fn bench_shelf() {
        if std::env::var("SCRATCH_BENCH").is_err() { return; }
        let json: Vec<String> = (0..250).map(|i| {
            let (platform, ext) = [("GBA", "gba"), ("GB", "gb"), ("GBC", "gbc")][i % 3];
            format!(r#"{{"title":"Game number {i} of the bench","platform":"{platform}","uri":"content://roms/g{i}.{ext}","code":"AXXE"}}"#)
        }).collect();
        let entries: Vec<RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
        let _surface = dslot_gfx::TestEgl::new();
        let started = std::time::Instant::now();
        let mut engine = Engine::new(1, Some(&entries)).unwrap();
        eprintln!("BENCH cold renderer {}ms", started.elapsed().as_millis());
        crate::frame_watch::set_hitch_ms(0.0);
        let run = |engine: &mut Engine, what: &str, frames: usize| {
            for i in 0..frames {
                let at = std::time::Instant::now();
                engine.draw(0);
                let took = at.elapsed();
                eprint!("BENCH {what} #{i} ");
                crate::frame_watch::frame(took, crate::frame_watch::Moment::default());
                std::thread::sleep(std::time::Duration::from_millis(4));
            }
        };
        run(&mut engine, "settle", 30);
        for _ in 0..2 {
            engine.handle(Input::Key(103, true)); engine.handle(Input::Key(103, false));
            run(&mut engine, "shelf R1", 20);
        }
        engine.handle(Input::Key(102, true)); engine.handle(Input::Key(102, false));
        run(&mut engine, "shelf L1", 20);
        for _ in 0..6 {
            engine.handle(Input::Key(22, true)); engine.handle(Input::Key(22, false));
            run(&mut engine, "cart right", 6);
        }
        run(&mut engine, "still", 60);
        // Three labels arrive for carts on the shelf.
        let shelf = &engine.shelves[engine.active];
        let uris: Vec<String> = (0..3).map(|k| shelf.carts[(shelf.index + k) % shelf.carts.len()]
            .rom.to_string_lossy().into_owned()).collect();
        for uri in uris { engine.relabel.push_back(uri); }
        engine.last_cart_navigation = Instant::now() - std::time::Duration::from_secs(1);
        run(&mut engine, "label", 30);
        engine.handle(Input::Key(109, true)); engine.handle(Input::Key(109, false));
        run(&mut engine, "menu", 20);
        engine.overlay = ShelfOverlay::Settings { row: 1 };
        run(&mut engine, "settings", 20);
        crate::frame_watch::set_hitch_ms(50.0);
    }
}
