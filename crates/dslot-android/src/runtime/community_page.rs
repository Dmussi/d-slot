//! The systems page's third tab (D-Slot, Dmussi 2026-12-09): COMMUNITY,
//! this month's GotX picks from the Retro Handhelds Discord's game club
//! (crate::community, downloaded by Community.kt when the tab opens), each
//! marked when it is in the player's library.
//!
//! Up and down choose a pick; A on one in the library goes to it on its
//! shelf. X opens the month's post on retrohandhelds.gg, Y the Discord's
//! invite (MainActivity's UI actions 153 and 154). A tap does the same.
use super::*;
use super::profile_page::{words, width_of, inside, COMMUNITY_TAB, SYSTEMS_TAB, PROFILE_TAB};
use super::shelves_grid::panel;

type Face = (dslot_gfx::TexId, u32, u32);

/// Android: download this month's picks (quietly, when the copy is old);
/// open the month's post; open the Discord's invite.
const GOTX_REFRESH_ACTION: i32 = 152;
const GOTX_POST_ACTION: i32 = 153;
const GOTX_DISCORD_ACTION: i32 = 154;

const SIDE: f32 = 22.0;
const CARDS_TOP: f32 = 104.0;
const CARDS_BOTTOM: f32 = 404.0;
const CARD_GAP: f32 = 8.0;
const CARD_MAX: f32 = 66.0;
const LINKS_Y: f32 = 418.0;
const LINK_H: f32 = 26.0;
const LINK_GAP: f32 = 10.0;

const POST: &str = "X   READ THE POST";
const DISCORD: &str = "Y   JOIN THE DISCORD";
const IN_LIBRARY: &str = "IN YOUR LIBRARY";
const NOT_HERE: &str = "NOT ON THIS HANDHELD";
const GO: &str = "A   GO TO GAME";
const WAITING: &str = "Getting this month's GotX picks...";
const MISSING: &str = "Couldn't get the GotX picks. Check the connection.";
const HEADING: &str = "GOTX";
/// Without the file this long after the tab opened, it says so.
const GIVE_UP_S: f32 = 10.0;

#[derive(Default)]
pub(super) struct State {
    gotx: Option<crate::community::Gotx>,
    /// Each pick's place in the library: (shelf, game on it).
    found: Vec<Option<(usize, usize)>>,
    chosen: usize,
    stamp: u128,
    looked: Option<Instant>,
    opened: Option<Instant>,
    /// A finger down on a card: which.
    finger: Option<usize>,
    faces: Vec<(String, Face)>,
    spare: Vec<dslot_gfx::TexId>,
}

impl State {
    fn face(&self, text: &str) -> Option<Face> {
        self.faces.iter().find(|(words, _)| words == text).map(|(_, face)| *face)
    }
}

/// Each pick's card on a page `width` wide.
fn card_rects(width: f32, picks: usize) -> Vec<[f32; 4]> {
    if picks == 0 { return Vec::new(); }
    let room = CARDS_BOTTOM - CARDS_TOP;
    let h = ((room - (picks as f32 - 1.0) * CARD_GAP) / picks as f32).min(CARD_MAX);
    (0..picks).map(|i| [SIDE, CARDS_TOP + i as f32 * (h + CARD_GAP), width - 2.0 * SIDE, h]).collect()
}

/// READ THE POST and JOIN THE DISCORD under the cards, side by side.
fn link_rects(width: f32) -> [[f32; 4]; 2] {
    let w = 190.0f32.min((width - 2.0 * SIDE - LINK_GAP) / 2.0);
    let left = (width - 2.0 * w - LINK_GAP) / 2.0;
    [[left, LINKS_Y, w, LINK_H], [left + w + LINK_GAP, LINKS_Y, w, LINK_H]]
}

#[cfg(test)]
thread_local! {
    /// A test's own folder for gotx.json, so it leaves D-Slot's shared one
    /// (PATHS, which the other tests read) alone.
    static TEST_ROOT: std::cell::RefCell<Option<std::path::PathBuf>> = const { std::cell::RefCell::new(None) };
}

/// Where gotx.json is: D-Slot's files folder.
fn community_root() -> Option<std::path::PathBuf> {
    #[cfg(test)]
    if let Some(root) = TEST_ROOT.with(|root| root.borrow().clone()) { return Some(root); }
    PATHS.lock().unwrap_or_else(|e| e.into_inner()).as_ref().map(|(root, _)| root.clone())
}

impl Engine {
    /// The tab came to the front: the picks are read again, and Android
    /// asked to download them when its copy is old.
    pub(super) fn community_opened(&mut self) {
        self.community_page.looked = None;
        self.community_page.opened = Some(Instant::now());
        self.community_page.chosen = 0;
        UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(GOTX_REFRESH_ACTION);
    }

    fn community_open(&self) -> bool {
        self.profile_page.tab == COMMUNITY_TAB && matches!(self.overlay, ShelfOverlay::Shelves { .. })
    }

    /// COMMUNITY's keys; false while another tab is in front.
    pub(super) fn community_key(&mut self, key: i32) -> bool {
        if !self.community_open() { return false; }
        let ShelfOverlay::Shelves { rack } = self.overlay else { return false };
        let picks = self.community_page.found.len();
        let chosen = self.community_page.chosen.min(picks.saturating_sub(1));
        match key {
            19 => self.community_page.chosen = chosen.saturating_sub(1),
            20 => self.community_page.chosen = (chosen + 1).min(picks.saturating_sub(1)),
            96 => self.go_to_pick(chosen),
            99 => self.open_gotx(GOTX_POST_ACTION),
            100 => self.open_gotx(GOTX_DISCORD_ACTION),
            97 | 108 => self.close_shelves(rack, false),
            109 => self.open_main_menu(Some(rack)),
            21 | 102 => self.show_shelf_tab(PROFILE_TAB),
            _ => {}
        }
        true
    }

    fn open_gotx(&mut self, action: i32) {
        UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(action);
    }

    /// The pick's game on its shelf, the systems page closed over it.
    fn go_to_pick(&mut self, pick: usize) {
        let Some(Some((rack, index))) = self.community_page.found.get(pick).copied() else { return };
        if self.shelves.get(rack).is_none_or(|shelf| index >= shelf.carts.len()) { return; }
        self.close_shelves(rack, true);
        self.profile_page.tab = SYSTEMS_TAB;
        self.shelves[rack].select(index);
        self.last_cart_navigation = Instant::now();
    }

    /// A touch on COMMUNITY: a tap on a card chooses it, on the chosen one
    /// goes to its game; the links open.
    pub(super) fn community_touch(&mut self, action: u8, x: f32, y: f32) -> bool {
        if !self.community_open() { return false; }
        let width = out_w() as f32;
        let cards = card_rects(width, self.community_page.found.len());
        match action {
            0 => self.community_page.finger = cards.iter().position(|&card| inside(card, x, y, 0.0)),
            2 => {
                let finger = self.community_page.finger.take();
                let links = link_rects(width);
                if inside(links[0], x, y, 6.0) {
                    self.open_gotx(GOTX_POST_ACTION);
                } else if inside(links[1], x, y, 6.0) {
                    self.open_gotx(GOTX_DISCORD_ACTION);
                } else if let Some(card) = finger.filter(|&c| inside(cards[c], x, y, 4.0)) {
                    if card == self.community_page.chosen { self.go_to_pick(card); } else { self.community_page.chosen = card; }
                }
            }
            _ => {}
        }
        true
    }

    /// The picks read again when the file changed, found in the library,
    /// and the faces of every line.
    pub(super) fn prepare_community_page(&mut self) {
        if !self.community_open() { return; }
        let due = self.community_page.looked.is_none_or(|at| at.elapsed().as_millis() >= 1000);
        if due {
            self.community_page.looked = Some(Instant::now());
            let root = community_root();
            let stamp = root.as_deref().map_or(0, crate::community::stamp);
            if stamp != self.community_page.stamp || (self.community_page.gotx.is_none() && stamp != 0) {
                self.community_page.stamp = stamp;
                self.community_page.gotx = root.as_deref().and_then(crate::community::load);
                self.community_page.found = self.find_picks();
            }
        }
        let mut wanted: Vec<String> = [POST, DISCORD, IN_LIBRARY, NOT_HERE, GO, WAITING, MISSING, HEADING]
            .map(String::from).to_vec();
        if let Some(gotx) = &self.community_page.gotx {
            wanted.push(gotx.headline.to_uppercase());
            wanted.push(self.community_line(gotx));
            for pick in &gotx.picks {
                wanted.push(crate::community::kind_words(pick));
                wanted.push(pick.title.to_uppercase());
                wanted.push(pick.consoles.join(" \u{b7} "));
            }
        }
        wanted.retain(|text| !text.is_empty());
        wanted.sort();
        wanted.dedup();
        let state = &mut self.community_page;
        if state.faces.len() == wanted.len() && state.faces.iter().zip(&wanted).all(|(have, want)| have.0 == *want) { return; }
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

    /// "December 2026 · Retro Handhelds Discord · GotX".
    fn community_line(&self, gotx: &crate::community::Gotx) -> String {
        let month = crate::community::month_words(&gotx.month);
        let source = if gotx.source.trim().is_empty() { "Retro Handhelds Discord \u{b7} GotX" } else { gotx.source.trim() };
        if month.is_empty() { source.to_owned() } else { format!("{month} \u{b7} {source}") }
    }

    /// Each pick's game in the library, by its shelves and title.
    fn find_picks(&self) -> Vec<Option<(usize, usize)>> {
        let Some(gotx) = &self.community_page.gotx else { return Vec::new() };
        let mut library = Vec::new();
        let mut places = Vec::new();
        for (rack, shelf) in self.shelves.iter().enumerate().take(Platform::ALL.len()) {
            for (index, cart) in shelf.carts.iter().enumerate() {
                // Each game by its place in this list, to find it again.
                library.push((cart.platform, places.len(), cart.navigation_title().to_owned()));
                places.push((rack, index));
            }
        }
        gotx.picks.iter().map(|pick| crate::community::find(pick, &library).map(|(_, at)| places[at])).collect()
    }

    /// COMMUNITY: the month's headline, its picks as cards, the links.
    pub(super) fn draw_community_page(&self, alpha: f32, out: &mut Vec<Draw>) {
        let Some(corners) = self.shelves_grid.round_corners() else { return };
        let state = &self.community_page;
        let light = self.showcase_on_light();
        let ink = if light { super::shelves_grid::SHOWCASE_DARK_INK } else { [1.0, 1.0, 1.0] };
        let paper = if light { [1.0, 1.0, 1.0] } else { [0.11, 0.11, 0.125] };
        let tint = |c: [f32; 3]| Draw::Ink(Some(dslot_gfx::InkMap { paper: c, ink: c }));
        let width = out_w() as f32;
        let fit = |face: Face, h: f32, room: f32| h.min(h * room / width_of(face, h).max(1.0));
        out.push(tint(ink));
        let Some(gotx) = &state.gotx else {
            let late = state.opened.is_some_and(|at| at.elapsed().as_secs_f32() > GIVE_UP_S);
            if let Some(face) = state.face(if late { MISSING } else { WAITING }) {
                let h = fit(face, 19.0, width - 2.0 * SIDE);
                words(out, face, (width - width_of(face, h)) / 2.0, 220.0, h, false, alpha * 0.75);
            }
            self.draw_gotx_links(corners, ink, paper, alpha, out);
            out.push(Draw::Ink(None));
            return;
        };
        // The month's headline, and where it comes from.
        if let Some(face) = state.face(&gotx.headline.to_uppercase()) {
            words(out, face, SIDE, 58.0, fit(face, 34.0, width - 2.0 * SIDE), false, alpha);
        }
        if let Some(face) = state.face(&self.community_line(gotx)) {
            words(out, face, SIDE + 1.0, 87.0, fit(face, 17.0, width - 2.0 * SIDE), false, alpha * 0.65);
        }
        let cards = card_rects(width, gotx.picks.len());
        let chosen = state.chosen.min(gotx.picks.len().saturating_sub(1));
        for (i, (pick, [x, y, w, h])) in gotx.picks.iter().zip(cards).enumerate() {
            let here = state.found.get(i).copied().flatten().is_some();
            let lit = i == chosen;
            let fill = match (lit, light) {
                (true, _) => [ink[0], ink[1], ink[2], (if light { 0.14 } else { 0.18 }) * alpha],
                (false, true) => [1.0, 1.0, 1.0, 0.5 * alpha],
                (false, false) => [1.0, 1.0, 1.0, 0.07 * alpha],
            };
            panel(out, corners, [x, y, w, h], 12.0, fill, None);
            // On the right: in the library or not, and A when it goes there.
            let status = if here { IN_LIBRARY } else { NOT_HERE };
            let right = x + w - 14.0;
            let mut status_w = 0.0;
            if let Some(face) = state.face(status) {
                let sh = 13.0;
                let sw = width_of(face, sh) + 18.0;
                let pill = [right - sw, y + h / 2.0 - (if lit && here { 19.0 } else { 10.0 }), sw, 20.0];
                if here {
                    panel(out, corners, pill, 10.0, [ink[0], ink[1], ink[2], 0.9 * alpha], None);
                    out.push(tint(paper));
                }
                words(out, face, pill[0] + 9.0, pill[1] + 10.0, sh, false, alpha * if here { 1.0 } else { 0.5 });
                out.push(tint(ink));
                status_w = sw;
                if lit && here {
                    if let Some(go) = state.face(GO) {
                        words(out, go, right, y + h / 2.0 + 13.0, 13.0, true, alpha * 0.8);
                    }
                }
            }
            // On the left: its kind, its title, its consoles.
            let room = (w - 28.0 - status_w - 14.0).max(60.0);
            let left = x + 14.0;
            out.push(Draw::Span(Some(dslot_gfx::Span { left: left - 1.0, right: left + room,
                feather_left: 0.01, feather_right: 14.0 })));
            let line = h / 4.0;
            if let Some(face) = state.face(&crate::community::kind_words(pick)) {
                words(out, face, left, y + line, 12.0f32.min(h * 0.2), false, alpha * 0.6);
            }
            if let Some(face) = state.face(&pick.title.to_uppercase()) {
                words(out, face, left, y + 2.0 * line, fit(face, 21.0f32.min(h * 0.34), room), false, alpha);
            }
            if let Some(face) = state.face(&pick.consoles.join(" \u{b7} ")) {
                words(out, face, left, y + 3.0 * line, 12.0f32.min(h * 0.2), false, alpha * 0.6);
            }
            out.push(Draw::Span(None));
        }
        self.draw_gotx_links(corners, ink, paper, alpha, out);
        out.push(Draw::Ink(None));
    }

    fn draw_gotx_links(&self, corners: [dslot_gfx::TexId; 4], ink: [f32; 3], _paper: [f32; 3], alpha: f32,
                       out: &mut Vec<Draw>) {
        let state = &self.community_page;
        for (rect, text) in link_rects(out_w() as f32).into_iter().zip([POST, DISCORD]) {
            panel(out, corners, rect, rect[3] / 2.0, [ink[0], ink[1], ink[2], 0.14 * alpha], None);
            if let Some(face) = state.face(text) {
                out.push(Draw::Ink(Some(dslot_gfx::InkMap { paper: ink, ink })));
                let h = 15.0f32.min(15.0 * (rect[2] - 16.0) / width_of(face, 15.0).max(1.0));
                words(out, face, rect[0] + (rect[2] - width_of(face, h)) / 2.0, rect[1] + rect[3] / 2.0, h, false, alpha * 0.9);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_cards_and_links_fit_the_page() {
        for width in [640.0, 720.0, 853.0] {
            for picks in 1..=6 {
                let cards = card_rects(width, picks);
                assert_eq!(cards.len(), picks);
                let last = cards[picks - 1];
                assert!(last[1] + last[3] <= CARDS_BOTTOM + 0.01 && cards[0][1] >= CARDS_TOP);
                assert!(cards.iter().all(|c| c[3] >= 40.0 && c[3] <= CARD_MAX), "{width} {picks}: {cards:?}");
            }
            let [post, discord] = link_rects(width);
            assert!(post[0] >= SIDE && discord[0] + discord[2] <= width - SIDE + 0.01);
            assert!(post[0] + post[2] < discord[0]);
            assert!(CARDS_BOTTOM < LINKS_Y && LINKS_Y + LINK_H <= 456.0);
        }
        assert!(card_rects(640.0, 0).is_empty());
    }

    /// $SCRATCH_COMMUNITY (design check): the tabs and COMMUNITY, Dark and
    /// Light, on the panel in $SCRATCH_PANEL.
    #[test]
    fn render_community() {
        let Ok(dir) = std::env::var("SCRATCH_COMMUNITY") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
            .and_then(|size| size.split_once('x'))
            .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
            PANEL_SIZE.store(w << 32 | h, Ordering::Release);
        }
        let root = dir.join("files");
        std::fs::create_dir_all(&root).unwrap();
        std::fs::copy(concat!(env!("CARGO_MANIFEST_DIR"), "/../../tools/gotx/sample.json"),
            root.join(crate::community::GOTX_FILE)).unwrap();
        *PATHS.lock().unwrap() = Some((root.clone(), root.clone()));
        let entries: Vec<crate::library::RomEntry> = serde_json::from_str(r#"[
            {"title":"Secret of Mana (USA)","filename":"Secret of Mana (USA).sfc","platform":"SNES","uri":"content://roms/1.sfc"},
            {"title":"Wario Land 2 (USA, Europe)","filename":"Wario Land 2 (USA, Europe).gbc","platform":"GBC","uri":"content://roms/2.gbc"},
            {"title":"Pokemon Emerald (USA)","filename":"Pokemon Emerald (USA).gba","platform":"GBA","uri":"content://roms/3.gba"},
            {"title":"Tetris","filename":"Tetris.gb","platform":"GB","uri":"content://roms/4.gb"}]"#).unwrap();
        let _surface = dslot_gfx::TestEgl::new();
        for (theme, appearance) in [("dark", crate::settings::Appearance::Dark), ("light", crate::settings::Appearance::Light)] {
            menu_style::set_palette(None);
            menu_style::set_oled(false);
            let mut engine = Engine::new(1, Some(&entries)).unwrap();
            engine.settings.appearance = appearance;
            engine.settings.wallpaper = crate::settings::WallpaperPick::Default;
            engine.reload_wallpaper(None);
            engine.settings.shelves_row = true;
            for (view, tab) in [("systems", SYSTEMS_TAB), ("community", COMMUNITY_TAB), ("profile", PROFILE_TAB)] {
                engine.open_shelves();
                engine.shelves_grid_opened_long_ago();
                engine.show_shelf_tab(tab);
                for _ in 0..40 {
                    engine.draw(0);
                    std::thread::sleep(std::time::Duration::from_millis(12));
                }
                let rgba = engine.gpu.read_frame();
                let (w, h) = panel_size();
                let file = std::io::BufWriter::new(std::fs::File::create(dir.join(format!("{theme}_{view}.png"))).unwrap());
                let mut enc = png::Encoder::new(file, w, h);
                enc.set_color(png::ColorType::Rgba);
                enc.set_depth(png::BitDepth::Eight);
                enc.write_header().unwrap().write_image_data(&rgba).unwrap();
            }
        }
    }

    /// The tab on an engine: picks found in the library, A goes to one,
    /// L2 and R2 walk the tabs.
    #[test]
    fn a_pick_in_the_library_is_one_press_away() {
        let _surface = dslot_gfx::TestEgl::new();
        let dir = std::env::temp_dir().join(format!("dslot-community-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join(crate::community::GOTX_FILE), r#"{"month":"2026-12","headline":"Wishes",
            "picks":[{"kind":"GotM","label":"Pre-1996","title":"Secret of Mana","consoles":["SNES"]},
                     {"kind":"GotM","label":"1996-2001","title":"Wario Land II","consoles":["GBC"]}]}"#).unwrap();
        TEST_ROOT.with(|root| *root.borrow_mut() = Some(dir.clone()));
        let entries: Vec<crate::library::RomEntry> = serde_json::from_str(r#"[
            {"title":"Wario Land 2 (USA, Europe)","filename":"Wario Land 2 (USA, Europe).gbc","platform":"GBC","uri":"content://roms/1.gbc"},
            {"title":"Tetris","filename":"Tetris.gb","platform":"GB","uri":"content://roms/2.gb"}]"#).unwrap();
        let mut engine = Engine::new(1, Some(&entries)).unwrap();
        let gbc = Platform::Gbc as usize;
        engine.overlay = ShelfOverlay::Shelves { rack: Platform::Gb as usize };
        // R2 twice: PROFILE, COMMUNITY; a third stays there.
        for _ in 0..3 { engine.step_shelf_tab(true); }
        assert_eq!(engine.profile_page.tab, COMMUNITY_TAB);
        UI_ACTION.lock().unwrap().clear();
        engine.prepare_community_page();
        assert_eq!(engine.community_page.found, vec![None, Some((gbc, 0))]);
        // A on the first does nothing: it is not here.
        engine.community_key(96);
        assert!(matches!(engine.overlay, ShelfOverlay::Shelves { .. }));
        // X and Y ask Android to open the post and the Discord.
        engine.community_key(99);
        engine.community_key(100);
        // Tests running beside this one queue their own actions: only this page's are checked.
        let gotx = [GOTX_POST_ACTION, GOTX_DISCORD_ACTION];
        assert_eq!(UI_ACTION.lock().unwrap().iter().copied().filter(|a| gotx.contains(a)).collect::<Vec<_>>(), gotx);
        // Down, A: the GBC shelf, on Wario Land 2, the page closed.
        engine.community_key(20);
        engine.community_key(96);
        assert!(matches!(engine.overlay, ShelfOverlay::None));
        assert_eq!((engine.active, engine.shelves[gbc].index), (gbc, 0));
        assert_eq!(engine.profile_page.tab, SYSTEMS_TAB);
        TEST_ROOT.with(|root| *root.borrow_mut() = None);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
