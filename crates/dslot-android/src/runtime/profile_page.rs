//! The systems page's second tab (D-Slot, Dmussi 2026-12-06): PROFILE, the
//! player's card beside SYSTEMS. L2 / R2 or a tap on a tab goes between
//! them. The words are crate::profile's, read from D-Slot's own files
//! when the tab opens and again whenever one of them changes; A opens
//! Android's PROFILE window (MainActivity's UI action 150) for the name,
//! the favourite system and the RetroAchievements account.
//!
//! Up and down move over EDIT PROFILE (in front when the tab opens, so A
//! still edits; X edits from anywhere) and the BACKLOG card's rows. A on
//! a row, or a tap, opens that status's games over the page: title,
//! system and play time. A on a game there changes its status, which
//! Rust writes to backlog.json itself (crate::profile::set_status).
use super::*;
use super::shelves_grid::panel;

type Face = (dslot_gfx::TexId, u32, u32);

/// Android's PROFILE window, which sends ExternalReturn when it closes.
const PROFILE_ACTION: i32 = 150;
/// Android asks RetroAchievements again, quietly, when its copy is old.
const PROFILE_REFRESH_ACTION: i32 = 151;

/// The tabs (Dmussi 2026-12-09: icons, three of them): a track in the middle
/// of the top margin, L2 and R2 at its ends, each tab its icon and the one
/// in front its name too, in a pill. Canvas pixels.
const TAB_H: f32 = 22.0;
const TAB_Y: f32 = 7.0;
const TAB_ICON: f32 = 15.0;
const TAB_TEXT: f32 = 15.0;
/// A tab behind, only its icon; the room round the one in front's name.
const TAB_SHUT: f32 = 34.0;
const TAB_PAD: f32 = 11.0;
const TAB_GAP: f32 = 4.0;
const CHIP_W: f32 = 26.0;
/// The room the tabs take over a page whose tiles start at the top.
pub(super) const TABS_ROOM: f32 = 22.0;
pub(super) const SYSTEMS_TAB: usize = 0;
pub(super) const PROFILE_TAB: usize = 1;
pub(super) const COMMUNITY_TAB: usize = 2;
const TAB_NAMES: [&str; 3] = ["SYSTEMS", "PROFILE", "COMMUNITY"];
/// Drawn by tools/tab-icons/make.py: white on clear, tinted when drawn.
const TAB_ICONS: [&[u8]; 3] = [
    include_bytes!("../../../../assets/tabs/systems.png"),
    include_bytes!("../../../../assets/tabs/profile.png"),
    include_bytes!("../../../../assets/tabs/community.png"),
];
const SIDE: f32 = 22.0;
/// EDIT PROFILE's words: A while it is the chosen item, X otherwise.
const EDIT: [&str; 2] = ["A   EDIT PROFILE", "X   EDIT PROFILE"];
const OPEN: &str = "A   OPEN";
const BACK: &str = "B   BACK";
const CHANGE: &str = "A   CHANGE STATUS";
const NO_GAMES: &str = "No games here.";

/// A status's list: its rows' top, their height, and where they end.
const LIST_TOP: f32 = 90.0;
const LIST_ROW: f32 = 30.0;
const LIST_BOTTOM: f32 = 462.0;
/// The rows a list shows at once.
const LIST_ROWS: usize = ((LIST_BOTTOM - LIST_TOP) / LIST_ROW) as usize;
/// The status picker over the list: its width and each choice's height.
const PICK_W: f32 = 250.0;
const PICK_ROW: f32 = 30.0;
const PICK_HEAD: f32 = 38.0;

/// A status's games, open over the page.
struct List {
    /// Which of profile::STATUSES.
    status: usize,
    games: Vec<crate::profile::Listed>,
    chosen: usize,
    /// The first row shown.
    first: usize,
    /// The status picker, open on the chosen game: the choice under A.
    pick: Option<usize>,
    /// A finger down: where, the first row then, and whether it dragged.
    finger: Option<(f32, f32, usize, bool)>,
}

/// The first row to show so that `chosen` is among the `rows` in view.
fn follow(first: usize, chosen: usize, rows: usize, len: usize) -> usize {
    let first = if chosen < first { chosen } else if chosen >= first + rows { chosen + 1 - rows } else { first };
    first.min(len.saturating_sub(rows))
}

/// "1 game", "12 games".
fn count_words(games: usize) -> String {
    if games == 1 { "1 game".into() } else { format!("{} games", crate::profile::grouped(games as u64)) }
}

/// A list's row `shown` (from the first in view) on a page `width` wide.
fn list_row(width: f32, shown: usize) -> [f32; 4] {
    [SIDE + 6.0, LIST_TOP + shown as f32 * LIST_ROW, width - 2.0 * SIDE - 12.0, LIST_ROW]
}

/// BACK's place over a list, top right, and CHANGE STATUS's beside it.
fn back_rect(width: f32) -> [f32; 4] {
    [width - SIDE - 92.0, 46.0, 92.0, 26.0]
}

fn change_rect(width: f32) -> [f32; 4] {
    [width - SIDE - 92.0 - 8.0 - 164.0, 46.0, 164.0, 26.0]
}

/// The status picker's panel, in the middle of the page.
fn pick_rect(width: f32) -> [f32; 4] {
    let h = PICK_HEAD + crate::profile::CHOICES.len() as f32 * PICK_ROW + 10.0;
    [(width - PICK_W) / 2.0, (OUT_H as f32 - h) / 2.0 + 8.0, PICK_W, h]
}

fn pick_row(width: f32, choice: usize) -> [f32; 4] {
    let [x, y, w, _] = pick_rect(width);
    [x + 6.0, y + PICK_HEAD + choice as f32 * PICK_ROW, w - 12.0, PICK_ROW]
}

fn rect(out: &mut Vec<Draw>, [x, y, w, h]: [f32; 4], colour: [f32; 4]) {
    out.push(Draw::Rect { x, y, w, h, colour });
}

pub(super) fn inside([left, top, w, h]: [f32; 4], x: f32, y: f32, slack: f32) -> bool {
    x >= left - slack && x <= left + w + slack && y >= top - slack && y <= top + h + slack
}

/// The cards' rows closer when a column is long.
const HEAD: f32 = 30.0;
const FOOT: f32 = 9.0;

fn lines(s: &crate::profile::Section) -> f32 {
    s.rows.len().max(usize::from(s.note.is_some())) as f32 + if s.bars.is_empty() { 0.0 } else { BAR_LINES }
}

/// The rows' height a card's bars take (THIS WEEK's graph).
const BAR_LINES: f32 = 3.2;

/// The weekdays' letters under the bars, oldest first, today last.
fn bar_letters(count: usize) -> Vec<&'static str> {
    let today = crate::profile::local_day(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as i64));
    (0..count as i64).map(|i| crate::profile::weekday_letter(today - (count as i64 - 1) + i)).collect()
}

/// Every card of the page in its place, and the height of a row.
fn cards(page: &crate::profile::Page, width: f32) -> (f32, Vec<(&crate::profile::Section, [f32; 4])>) {
    let (top, bottom, gap) = (104.0, 466.0, 10.0);
    let col_w = (width - 2.0 * SIDE - 2.0 * gap) / 3.0;
    let row_h = page.columns.iter().filter(|c| !c.is_empty()).map(|column| {
        let fixed = column.len() as f32 * (HEAD + FOOT) + (column.len() as f32 - 1.0) * gap;
        let rows: f32 = column.iter().map(lines).sum();
        (bottom - top - fixed) / rows.max(1.0)
    }).fold(24.0f32, f32::min).max(13.0);
    let mut placed = Vec::new();
    for (c, column) in page.columns.iter().enumerate() {
        let x = SIDE + c as f32 * (col_w + gap);
        let mut y = top;
        for section in column {
            let h = HEAD + lines(section) * row_h + FOOT;
            if y + h > bottom + 1.0 { break; }
            placed.push((section, [x, y, col_w, h]));
            y += h + gap;
        }
    }
    (row_h, placed)
}

/// The BACKLOG card's rows, one per status, where the page draws them;
/// none while the card only has its note.
fn backlog_rows(page: &crate::profile::Page, width: f32) -> Vec<[f32; 4]> {
    let (row_h, placed) = cards(page, width);
    placed.iter().find(|(section, _)| section.title == crate::profile::BACKLOG_TITLE && !section.rows.is_empty())
        .map_or(Vec::new(), |(section, [x, y, w, _])| (0..section.rows.len())
            .map(|row| [x + 6.0, y + HEAD + row as f32 * row_h, w - 12.0, row_h]).collect())
}

#[derive(Default)]
pub(super) struct State {
    /// The tab in front: SYSTEMS_TAB, PROFILE_TAB or COMMUNITY_TAB.
    pub tab: usize,
    /// The tabs' icons, once made.
    icons: Option<[Face; 3]>,
    page: Option<crate::profile::Page>,
    /// The files the page was made from, and the library's titles for them.
    files: crate::profile::Files,
    /// What A acts on: 0 is EDIT PROFILE, then the BACKLOG card's rows.
    chosen: usize,
    list: Option<List>,
    /// The files' stamp the page was read at, and when it was last looked at.
    stamp: u128,
    looked: Option<Instant>,
    /// Every line's face, by its words; the textures are kept and redrawn.
    faces: Vec<(String, Face)>,
    spare: Vec<dslot_gfx::TexId>,
}

impl State {
    pub(super) fn profile_open(&self) -> bool {
        self.tab == PROFILE_TAB
    }

    pub(super) fn reset(&mut self) {
        self.tab = SYSTEMS_TAB;
        self.looked = None;
        self.chosen = 0;
        self.list = None;
    }

    /// A window closed: the files may have changed.
    pub(super) fn look_again(&mut self) {
        self.looked = None;
    }

    fn face(&self, text: &str) -> Option<Face> {
        self.faces.iter().find(|(words, _)| words == text).map(|(_, face)| *face)
    }
}

/// The tabs on a page `width` wide, `front` in front with its name
/// `name_w` wide: the track, each tab, and the L2 and R2 chips.
struct TabLayout {
    track: [f32; 4],
    tabs: [[f32; 4]; 3],
    chips: [[f32; 4]; 2],
}

fn tab_layout(width: f32, front: usize, name_w: f32) -> TabLayout {
    let wide = TAB_PAD + TAB_ICON + 6.0 + name_w + TAB_PAD;
    let widths: [f32; 3] = std::array::from_fn(|t| if t == front { wide } else { TAB_SHUT });
    let inner = widths.iter().sum::<f32>() + 2.0 * TAB_GAP;
    let total = 3.0 + CHIP_W + TAB_GAP + inner + TAB_GAP + CHIP_W + 3.0;
    let left = (width - total) / 2.0;
    let mut x = left + 3.0 + CHIP_W + TAB_GAP;
    let tabs = std::array::from_fn(|t| {
        let tab = [x, TAB_Y, widths[t], TAB_H];
        x += widths[t] + TAB_GAP;
        tab
    });
    let chip_h = 16.0;
    let chip_y = TAB_Y + (TAB_H - chip_h) / 2.0;
    TabLayout {
        track: [left, TAB_Y - 3.0, total, TAB_H + 6.0],
        tabs,
        chips: [[left + 3.0, chip_y, CHIP_W, chip_h], [left + total - 3.0 - CHIP_W, chip_y, CHIP_W, chip_h]],
    }
}

/// The tab at a touch, a little past its edges.
fn tab_at(layout: &TabLayout, x: f32, y: f32) -> Option<usize> {
    layout.tabs.iter().position(|&[left, top, w, h]|
        x >= left - TAB_GAP / 2.0 && x <= left + w + TAB_GAP / 2.0 && y >= top - 7.0 && y <= top + h + 8.0)
}

/// EDIT PROFILE's place, top right of the page.
fn edit_rect(width: f32) -> [f32; 4] {
    [width - SIDE - 150.0, 44.0, 150.0, 26.0]
}

/// The files' stamp and the day: past midnight "today" and the streak
/// are another day's, though no file changed.
fn files_stamp(root: &std::path::Path) -> u128 {
    let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as i64);
    crate::profile::stamp(root).wrapping_add(crate::profile::local_day(now) as u128)
}

/// A menu face's blank margin at each side, as a part of its height.
const PAD: f32 = dslot_ui::MENU_PAD as f32 / 40.0;

/// Words in a line `h` tall, their ink from `x` and their middle at `mid`;
/// `right` ends them at `x`. How wide the ink is.
pub(super) fn words(out: &mut Vec<Draw>, face: Face, x: f32, mid: f32, h: f32, right: bool, alpha: f32) -> f32 {
    let (tex, fw, fh) = face;
    let w = fw as f32 * h / fh.max(1) as f32;
    let pad = PAD * h;
    out.push(Draw::Tex { x: if right { x - w + pad } else { x - pad }, y: mid - h / 2.0, w, h, tex, alpha });
    w - 2.0 * pad
}

/// How wide a face's ink is in a line `h` tall.
pub(super) fn width_of(face: Face, h: f32) -> f32 {
    face.1 as f32 * h / face.2.max(1) as f32 - 2.0 * PAD * h
}

impl Engine {
    /// L2 / R2 or a tapped tab: that tab's page.
    pub(super) fn show_shelf_tab(&mut self, tab: usize) {
        if !matches!(self.overlay, ShelfOverlay::Shelves { .. }) || tab >= TAB_NAMES.len()
            || self.profile_page.tab == tab { return; }
        self.profile_page.tab = tab;
        self.profile_page.looked = None;
        self.profile_page.chosen = 0;
        self.profile_page.list = None;
        self.shelves_grid.stop_moving();
        self.menu_held = None;
        if tab == PROFILE_TAB {
            UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(PROFILE_REFRESH_ACTION);
        }
        if tab == COMMUNITY_TAB { self.community_opened(); }
    }

    /// PROFILE, or back to SYSTEMS (the tests' way round).
    #[cfg(test)]
    pub(super) fn show_profile_tab(&mut self, profile: bool) {
        self.show_shelf_tab(if profile { PROFILE_TAB } else { SYSTEMS_TAB });
    }

    /// L2 and R2: the tab to the left or right, stopping at the ends.
    pub(super) fn step_shelf_tab(&mut self, right: bool) {
        let tab = self.profile_page.tab;
        let next = if right { (tab + 1).min(TAB_NAMES.len() - 1) } else { tab.saturating_sub(1) };
        self.show_shelf_tab(next);
    }

    fn edit_profile(&mut self) {
        if self.external_pending { return; }
        UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(PROFILE_ACTION);
        self.external_pending = true;
    }

    /// PROFILE's keys; false while SYSTEMS is in front.
    pub(super) fn profile_key(&mut self, key: i32) -> bool {
        if !self.profile_page.profile_open() { return false; }
        let ShelfOverlay::Shelves { rack } = self.overlay else { return false };
        if self.profile_page.list.is_some() {
            self.list_key(key, rack);
            return true;
        }
        let rows = self.profile_page.page.as_ref().map_or(0, |page| backlog_rows(page, out_w() as f32).len());
        let chosen = self.profile_page.chosen.min(rows);
        match key {
            96 if chosen > 0 => self.open_list(chosen - 1),
            96 | 99 => self.edit_profile(),
            97 | 108 => self.close_shelves(rack, false),
            109 => self.open_main_menu(Some(rack)),
            // Up and down: EDIT PROFILE, then the backlog's rows.
            19 => self.profile_page.chosen = chosen.saturating_sub(1),
            20 => self.profile_page.chosen = (chosen + 1).min(rows),
            // Left and the left shoulder go back to the systems; right and
            // the right one on to COMMUNITY.
            21 | 102 => self.show_shelf_tab(SYSTEMS_TAB),
            22 | 103 => self.show_shelf_tab(COMMUNITY_TAB),
            _ => {}
        }
        true
    }

    /// The keys while a status's list is open, or its picker over it.
    fn list_key(&mut self, key: i32, rack: usize) {
        let Some(list) = &mut self.profile_page.list else { return };
        let games = list.games.len();
        if let Some(pick) = list.pick {
            let last = crate::profile::CHOICES.len() - 1;
            match key {
                19 => list.pick = Some(if pick == 0 { last } else { pick - 1 }),
                20 => list.pick = Some(if pick == last { 0 } else { pick + 1 }),
                96 => self.set_listed_status(pick),
                97 => list.pick = None,
                _ => {}
            }
            return;
        }
        match key {
            19 => list.chosen = list.chosen.saturating_sub(1),
            20 => list.chosen = (list.chosen + 1).min(games.saturating_sub(1)),
            // The shoulders, and left and right, go a page at a time.
            21 | 102 => list.chosen = list.chosen.saturating_sub(LIST_ROWS),
            22 | 103 => list.chosen = (list.chosen + LIST_ROWS).min(games.saturating_sub(1)),
            96 => self.pick_status(),
            97 => { self.profile_page.list = None; return; }
            108 => { self.close_shelves(rack, false); return; }
            109 => { self.open_main_menu(Some(rack)); return; }
            _ => {}
        }
        if let Some(list) = &mut self.profile_page.list {
            list.first = follow(list.first, list.chosen, LIST_ROWS, list.games.len());
        }
    }

    /// The games of one of the backlog's statuses, over the page.
    fn open_list(&mut self, status: usize) {
        if status >= crate::profile::STATUSES.len() { return; }
        self.profile_page.chosen = status + 1;
        self.profile_page.list = Some(List { status, games: Vec::new(), chosen: 0, first: 0, pick: None, finger: None });
        self.rebuild_profile();
    }

    /// The picker on the chosen game, its own status under A.
    fn pick_status(&mut self) {
        let Some(list) = &mut self.profile_page.list else { return };
        if list.chosen >= list.games.len() { return; }
        let id = crate::profile::STATUSES[list.status].0;
        list.pick = crate::profile::CHOICES.iter().position(|(choice, _)| *choice == id);
    }

    /// The chosen game takes this choice: backlog.json written, the page
    /// and the list made again from it.
    fn set_listed_status(&mut self, choice: usize) {
        let Some(list) = &mut self.profile_page.list else { return };
        list.pick = None;
        let (Some(game), Some((status, _))) = (list.games.get(list.chosen), crate::profile::CHOICES.get(choice)) else { return };
        if *status == crate::profile::STATUSES[list.status].0 { return; }
        let Some(root) = PATHS.lock().unwrap_or_else(|e| e.into_inner()).as_ref().map(|(root, _)| root.clone()) else { return };
        match crate::profile::set_status(&root, &game.key, status) {
            Ok(backlog) => {
                self.profile_page.files.backlog = backlog;
                // The page is already as the file is: no need to read it back.
                self.profile_page.stamp = files_stamp(&root);
                self.rebuild_profile();
            }
            Err(e) => eprintln!("backlog: {e}"),
        }
    }

    /// A touch on the tabs, or anywhere on PROFILE; false when it is the
    /// systems' own.
    pub(super) fn profile_touch(&mut self, action: u8, x: f32, y: f32) -> bool {
        let width = out_w() as f32;
        if action == 0 {
            if let Some(tab) = tab_at(&self.tab_layout(), x, y) {
                self.show_shelf_tab(tab);
                return true;
            }
        }
        if !self.profile_page.profile_open() { return false; }
        if self.profile_page.list.is_some() {
            self.list_touch(action, x, y);
            return true;
        }
        if action == 2 {
            let rows = self.profile_page.page.as_ref().map_or(Vec::new(), |page| backlog_rows(page, width));
            if inside(edit_rect(width), x, y, 7.0) {
                self.profile_page.chosen = 0;
                self.edit_profile();
            } else if let Some(row) = rows.iter().position(|&rect| inside(rect, x, y, 0.0)) {
                self.open_list(row);
            }
        }
        true
    }

    /// A finger on a status's list: a drag scrolls it, a tap chooses a
    /// game (a tap on the chosen one opens its picker), BACK goes back.
    fn list_touch(&mut self, action: u8, x: f32, y: f32) {
        let width = out_w() as f32;
        let Some(list) = &mut self.profile_page.list else { return };
        // Android: DOWN=0, MOVE=1, UP=2, CANCEL=3.
        match action {
            0 => list.finger = Some((x, y, list.first, false)),
            1 => if let (Some((sx, sy, first, dragged)), None) = (&mut list.finger, list.pick) {
                if (y - *sy).abs() > 8.0 || (x - *sx).abs() > 8.0 { *dragged = true; }
                if *dragged {
                    let rows = ((*sy - y) / LIST_ROW).round() as i64 + *first as i64;
                    list.first = rows.clamp(0, list.games.len().saturating_sub(LIST_ROWS) as i64) as usize;
                }
            },
            2 => {
                let Some((_, _, _, dragged)) = list.finger.take() else { return };
                if dragged { return; }
                if list.pick.is_some() {
                    let choice = (0..crate::profile::CHOICES.len()).find(|&c| inside(pick_row(width, c), x, y, 0.0));
                    match choice {
                        Some(choice) => self.set_listed_status(choice),
                        // Beside the picker: it closes.
                        None if !inside(pick_rect(width), x, y, 0.0) => list.pick = None,
                        None => {}
                    }
                } else if inside(back_rect(width), x, y, 7.0) {
                    self.profile_page.list = None;
                } else if inside(change_rect(width), x, y, 7.0) {
                    self.pick_status();
                } else if let Some(shown) = (0..LIST_ROWS).find(|&shown| inside(list_row(width, shown), x, y, 0.0)) {
                    let game = list.first + shown;
                    if game >= list.games.len() { return; }
                    if game == list.chosen { self.pick_status(); } else { list.chosen = game; }
                }
            }
            _ => list.finger = None,
        }
    }

    /// The words every line needs, as faces; the files read again when
    /// they changed.
    pub(super) fn prepare_profile_page(&mut self) {
        if !matches!(self.overlay, ShelfOverlay::Shelves { .. }) { return; }
        if self.profile_page.icons.is_none() {
            let gpu = &mut self.gpu;
            self.profile_page.icons = Some(TAB_ICONS.map(|bytes| {
                let (rgba, w, h) = dslot_ui::decode_png(bytes).unwrap_or((vec![0; 4], 1, 1));
                let face = dslot_ui::UndoFace { rgba, w, h };
                (gpu.create_face(&face), w, h)
            }));
        }
        let mut wanted: Vec<String> = TAB_NAMES.iter().map(|s| s.to_string())
            .chain(["L2", "R2", EDIT[0], EDIT[1], OPEN].map(String::from)).collect();
        if self.profile_page.profile_open() {
            let due = self.profile_page.looked.is_none_or(|at| at.elapsed().as_millis() >= 1000);
            if due {
                self.profile_page.looked = Some(Instant::now());
                let root = PATHS.lock().unwrap_or_else(|e| e.into_inner()).as_ref().map(|(root, _)| root.clone());
                let stamp = root.as_deref().map_or(1, files_stamp);
                if self.profile_page.page.is_none() || stamp != self.profile_page.stamp {
                    self.profile_page.stamp = stamp;
                    self.profile_page.files = root.as_deref().map(crate::profile::load).unwrap_or_default();
                    self.rebuild_profile();
                }
            }
        }
        if let Some(list) = self.profile_page.list.as_ref().filter(|_| self.profile_page.profile_open()) {
            wanted.extend([BACK, CHANGE, NO_GAMES].map(String::from));
            wanted.push(crate::profile::STATUSES[list.status].1.to_uppercase());
            wanted.push(count_words(list.games.len()));
            // Only the rows in view: a backlog can be hundreds long.
            for game in list.games.iter().skip(list.first).take(LIST_ROWS) {
                wanted.extend([game.title.clone(), game.system.clone(), game.time.clone()]);
            }
            if list.pick.is_some() {
                wanted.extend(crate::profile::CHOICES.iter().map(|(_, name)| name.to_string()));
                wanted.extend(list.games.get(list.chosen).map(|game| game.title.clone()));
            }
        }
        if let Some(page) = &self.profile_page.page {
            wanted.push(page.name.clone());
            wanted.push(page.line.clone());
            for section in page.columns.iter().flatten() {
                if !section.bars.is_empty() { wanted.extend(bar_letters(section.bars.len()).iter().map(|l| l.to_string())); }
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

    /// The page, and the open list, made again from the files as read.
    fn rebuild_profile(&mut self) {
        let files = std::mem::take(&mut self.profile_page.files);
        let (page, titles) = self.profile_of(&files);
        let state = &mut self.profile_page;
        state.chosen = state.chosen.min(backlog_rows(&page, out_w() as f32).len());
        state.page = Some(page);
        if let Some(list) = &mut state.list {
            // The game under A stays under it when the others move.
            let held = list.games.get(list.chosen).map(|game| game.key.clone());
            list.games = crate::profile::listed(&files, &|key| titles.get(key).cloned(), crate::profile::STATUSES[list.status].0);
            let at = held.and_then(|key| list.games.iter().position(|game| game.key == key));
            list.chosen = at.unwrap_or(list.chosen).min(list.games.len().saturating_sub(1));
            list.first = follow(list.first, list.chosen, LIST_ROWS, list.games.len());
            if list.games.is_empty() { list.pick = None; }
        }
        state.files = files;
    }

    /// The page for these files, each game by the library's own title,
    /// and those titles.
    fn profile_of(&self, files: &crate::profile::Files) -> (crate::profile::Page, std::collections::HashMap<String, String>) {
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
        let page = crate::profile::page(files, &|key| titles.get(key).cloned(), now, crate::profile::local_day(now));
        (page, titles)
    }

    /// The tabs as they lie now: the one in front as wide as its name.
    fn tab_layout(&self) -> TabLayout {
        let front = self.profile_page.tab.min(TAB_NAMES.len() - 1);
        let name_w = self.profile_page.face(TAB_NAMES[front]).map_or(60.0, |face| width_of(face, TAB_TEXT));
        tab_layout(out_w() as f32, front, name_w)
    }

    /// SYSTEMS, PROFILE and COMMUNITY over the page: their icons on a
    /// track, the one in front named in a pill, L2 and R2 at the ends.
    pub(super) fn draw_shelf_tabs(&self, alpha: f32, out: &mut Vec<Draw>) {
        let Some(corners) = self.shelves_grid.round_corners() else { return };
        let light = self.showcase_on_light();
        let ink = if light { super::shelves_grid::SHOWCASE_DARK_INK } else { [1.0, 1.0, 1.0] };
        let paper = if light { [1.0, 1.0, 1.0] } else { [0.11, 0.11, 0.125] };
        let tint = |c: [f32; 3]| Draw::Ink(Some(dslot_gfx::InkMap { paper: c, ink: c }));
        let layout = self.tab_layout();
        let front = self.profile_page.tab;
        let track = if light { [1.0, 1.0, 1.0, 0.62 * alpha] } else { [0.0, 0.0, 0.0, 0.42 * alpha] };
        panel(out, corners, layout.track, layout.track[3] / 2.0, track, None);
        for (tab, [x, y, w, h]) in layout.tabs.into_iter().enumerate() {
            let in_front = tab == front;
            let colour = if in_front {
                panel(out, corners, [x, y, w, h], h / 2.0, [ink[0], ink[1], ink[2], alpha], None);
                paper
            } else {
                ink
            };
            let a = alpha * if in_front { 1.0 } else { 0.72 };
            out.push(tint(colour));
            let icon_x = if in_front { x + TAB_PAD } else { x + (w - TAB_ICON) / 2.0 };
            if let Some((tex, _, _)) = self.profile_page.icons.map(|icons| icons[tab]) {
                out.push(Draw::Tex { x: icon_x, y: y + (h - TAB_ICON) / 2.0, w: TAB_ICON, h: TAB_ICON, tex, alpha: a });
            }
            if in_front {
                if let Some(face) = self.profile_page.face(TAB_NAMES[tab]) {
                    words(out, face, icon_x + TAB_ICON + 6.0, y + h / 2.0, TAB_TEXT, false, a);
                }
            }
        }
        // L2 and R2 in their chips.
        for (chip, name) in layout.chips.into_iter().zip(["L2", "R2"]) {
            panel(out, corners, chip, chip[3] / 2.0, [ink[0], ink[1], ink[2], 0.16 * alpha], None);
            if let Some(face) = self.profile_page.face(name) {
                out.push(tint(ink));
                let th = 13.0;
                words(out, face, chip[0] + (chip[2] - width_of(face, th)) / 2.0, chip[1] + chip[3] / 2.0, th, false, alpha * 0.75);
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
        if let Some(list) = &state.list {
            self.draw_list(list, corners, ink, paper, light, alpha, out);
            return;
        }
        let rows = backlog_rows(page, width);
        let chosen = state.chosen.min(rows.len());

        // The player's name, large, and what the page knows of them.
        let [ex, ey, ew, eh] = edit_rect(width);
        out.push(Draw::Span(Some(dslot_gfx::Span { left: SIDE, right: ex - 10.0, feather_left: 0.01, feather_right: 14.0 })));
        if let Some(face) = state.face(&page.name) { words(out, face, SIDE, 57.0, 42.0, false, alpha); }
        if let Some(face) = state.face(&page.line) { words(out, face, SIDE + 1.0, 87.0, 20.0, false, alpha * 0.7); }
        out.push(Draw::Span(None));
        // The pill full while A is its own, quiet while a row has it.
        let edit = usize::from(chosen > 0);
        panel(out, corners, [ex, ey, ew, eh], eh / 2.0, [ink[0], ink[1], ink[2], if edit == 0 { alpha } else { 0.12 * alpha }], None);
        if let Some(face) = state.face(EDIT[edit]) {
            out.push(tint(if edit == 0 { paper } else { ink }));
            let th = 17.0;
            words(out, face, ex + (ew - width_of(face, th)) / 2.0, ey + eh / 2.0, th, false, alpha * if edit == 0 { 1.0 } else { 0.8 });
            out.push(tint(ink));
        }

        // Three columns of cards; the rows closer when a column is long.
        let (row_h, placed) = cards(page, width);
        let text_h = (row_h * 0.86).min(19.0);
        let fill = if light { [1.0, 1.0, 1.0, 0.5 * alpha] } else { [1.0, 1.0, 1.0, 0.075 * alpha] };
        {
            for (section, [x, y, col_w, h]) in placed {
                panel(out, corners, [x, y, col_w, h], 12.0, fill, Some(dslot_gfx::InkMap { paper: ink, ink }));
                let (left, right) = (x + 14.0, x + col_w - 14.0);
                if let Some(face) = state.face(&section.title) { words(out, face, left, y + 17.0, 15.0, false, alpha * 0.55); }
                // The backlog's rows open: the chosen one in a full bar,
                // its words in the page's colour, and what A does there.
                let backlog = section.title == crate::profile::BACKLOG_TITLE && !rows.is_empty();
                if let Some(face) = state.face(OPEN).filter(|_| backlog && chosen > 0) {
                    words(out, face, right, y + 17.0, 14.0, true, alpha * 0.7);
                }
                let mut mid = y + HEAD + row_h / 2.0;
                if !section.bars.is_empty() {
                    // A bar a day, today's full, the tallest day the card's
                    // height; each day's letter under it.
                    let area = BAR_LINES * row_h;
                    let letter_h = (row_h * 0.62).min(13.0);
                    let top = y + HEAD;
                    let base = top + area - letter_h - 6.0;
                    let most = section.bars.iter().copied().max().unwrap_or(0).max(1) as f32;
                    let n = section.bars.len() as f32;
                    let slot = (right - left) / n;
                    let bar_w = (slot * 0.56).max(3.0);
                    for (i, (ms, letter)) in section.bars.iter().zip(bar_letters(section.bars.len())).enumerate() {
                        let x = left + i as f32 * slot + (slot - bar_w) / 2.0;
                        let today = i + 1 == section.bars.len();
                        let h = ((base - top - 2.0) * (*ms as f32 / most)).max(if *ms > 0 { 3.0 } else { 1.5 });
                        panel(out, corners, [x, base - h, bar_w, h], (bar_w / 2.0).min(4.0),
                            [ink[0], ink[1], ink[2], alpha * if today { 0.95 } else if *ms > 0 { 0.55 } else { 0.18 }], None);
                        if let Some(face) = state.face(letter) {
                            let w = width_of(face, letter_h);
                            words(out, face, x + (bar_w - w) / 2.0, base + 4.0 + letter_h / 2.0, letter_h, false,
                                alpha * if today { 0.9 } else { 0.5 });
                        }
                    }
                    out.push(tint(ink));
                    mid += area;
                }
                if let Some(face) = section.note.as_ref().filter(|_| section.rows.is_empty()).and_then(|n| state.face(n)) {
                    // A note fits its card's width, smaller when long.
                    let note_h = text_h * 0.86;
                    let h = note_h.min(note_h * (right - left) / width_of(face, note_h).max(1.0));
                    words(out, face, left, mid, h, false, alpha * 0.7);
                }
                for (r, row) in section.rows.iter().enumerate() {
                    let lit = backlog && chosen == r + 1;
                    if lit {
                        let [bx, by, bw, bh] = rows[r];
                        panel(out, corners, [bx, by + 0.5, bw, bh - 1.0], 7.0, [ink[0], ink[1], ink[2], alpha], None);
                        out.push(tint(paper));
                    }
                    let value = state.face(&row.right).map_or(0.0, |face| {
                        // A long value (a game's name) takes half the row at most.
                        let most = (right - left) * if row.left.is_empty() { 1.0 } else { 0.45 };
                        let h = text_h.min(text_h * most / width_of(face, text_h).max(1.0)).max(text_h * 0.62);
                        out.push(Draw::Span(Some(dslot_gfx::Span { left: right - most, right: right + 1.0,
                            feather_left: 10.0, feather_right: 0.01 })));
                        let w = words(out, face, right, mid, h, true, alpha * if lit { 1.0 } else { 0.72 }).min(most);
                        out.push(Draw::Span(None));
                        w
                    });
                    if let Some(face) = state.face(&row.left) {
                        out.push(Draw::Span(Some(dslot_gfx::Span { left: left - 1.0, right: right - value - 5.0,
                            feather_left: 0.01, feather_right: 8.0 })));
                        words(out, face, left, mid, text_h, false, alpha);
                        out.push(Draw::Span(None));
                    }
                    if lit { out.push(tint(ink)); }
                    mid += row_h;
                }
            }
        }
        out.push(Draw::Ink(None));
    }

    /// A status's games over the page: its name and how many, BACK and
    /// CHANGE STATUS top right, then a row a game; the picker over it all.
    #[allow(clippy::too_many_arguments)]
    fn draw_list(&self, list: &List, corners: [dslot_gfx::TexId; 4], ink: [f32; 3], paper: [f32; 3], light: bool,
                 alpha: f32, out: &mut Vec<Draw>) {
        let state = &self.profile_page;
        let tint = |c: [f32; 3]| Draw::Ink(Some(dslot_gfx::InkMap { paper: c, ink: c }));
        let span = |left: f32, right: f32, feather: f32| Draw::Span(Some(dslot_gfx::Span { left: left - 1.0, right,
            feather_left: 0.01, feather_right: feather }));
        let width = out_w() as f32;
        let pill = |out: &mut Vec<Draw>, [x, y, w, h]: [f32; 4], text: &str, full: bool| {
            panel(out, corners, [x, y, w, h], h / 2.0, [ink[0], ink[1], ink[2], if full { alpha } else { 0.12 * alpha }], None);
            if let Some(face) = state.face(text) {
                out.push(tint(if full { paper } else { ink }));
                words(out, face, x + (w - width_of(face, 17.0)) / 2.0, y + h / 2.0, 17.0, false, alpha * if full { 1.0 } else { 0.8 });
            }
            out.push(tint(ink));
        };
        let change = change_rect(width);
        // The status's name, large, and how many games it has.
        out.push(span(SIDE, change[0] - 10.0, 14.0));
        let mut x = SIDE;
        if let Some(face) = state.face(&crate::profile::STATUSES[list.status].1.to_uppercase()) {
            x += words(out, face, x, 59.0, 36.0, false, alpha) + 12.0;
        }
        if let Some(face) = state.face(&count_words(list.games.len())) { words(out, face, x, 62.0, 19.0, false, alpha * 0.6); }
        out.push(Draw::Span(None));
        if !list.games.is_empty() { pill(out, change, CHANGE, true); }
        pill(out, back_rect(width), BACK, list.games.is_empty());

        let fill = if light { [1.0, 1.0, 1.0, 0.5 * alpha] } else { [1.0, 1.0, 1.0, 0.075 * alpha] };
        let card = [SIDE, LIST_TOP - 6.0, width - 2.0 * SIDE, LIST_ROWS as f32 * LIST_ROW + 12.0];
        panel(out, corners, card, 12.0, fill, Some(dslot_gfx::InkMap { paper: ink, ink }));
        if list.games.is_empty() {
            if let Some(face) = state.face(NO_GAMES) { words(out, face, SIDE + 20.0, LIST_TOP + LIST_ROW / 2.0, 17.0, false, alpha * 0.7); }
        }
        // The play time ends the row, the system before it, and the title
        // has the rest; each fades out where the next begins.
        let time_w = 70.0;
        let system_w = (card[2] * 0.28).min(200.0);
        for (shown, (at, game)) in list.games.iter().enumerate().skip(list.first).take(LIST_ROWS).enumerate() {
            let [rx, ry, rw, rh] = list_row(width, shown);
            let lit = at == list.chosen;
            if lit {
                panel(out, corners, [rx, ry + 1.0, rw, rh - 2.0], 8.0, [ink[0], ink[1], ink[2], alpha], None);
                out.push(tint(paper));
            }
            let (left, right, mid) = (rx + 14.0, rx + rw - 14.0, ry + rh / 2.0);
            let dim = if lit { 1.0 } else { 0.62 };
            if let Some(face) = state.face(&game.time) { words(out, face, right, mid, 17.0, true, alpha * dim); }
            let system_right = right - time_w;
            out.push(Draw::Span(Some(dslot_gfx::Span { left: system_right - system_w, right: system_right + 1.0,
                feather_left: 10.0, feather_right: 0.01 })));
            if let Some(face) = state.face(&game.system) { words(out, face, system_right, mid, 16.0, true, alpha * dim); }
            out.push(span(left, system_right - system_w - 8.0, 12.0));
            if let Some(face) = state.face(&game.title) { words(out, face, left, mid, 19.0, false, alpha); }
            out.push(Draw::Span(None));
            if lit { out.push(tint(ink)); }
        }
        // More than a page: a bar says where the rows in view are.
        if list.games.len() > LIST_ROWS {
            let track = LIST_ROWS as f32 * LIST_ROW;
            let (len, at) = (LIST_ROWS as f32 / list.games.len() as f32, list.first as f32 / list.games.len() as f32);
            rect(out, [card[0] + card[2] - 4.5, LIST_TOP + track * at, 2.5, (track * len).max(12.0)],
                [ink[0], ink[1], ink[2], 0.45 * alpha]);
        }

        let (Some(pick), Some(game)) = (list.pick, list.games.get(list.chosen)) else { return };
        // The picker: the page dims under a panel of the page's own colour.
        rect(out, [0.0, 0.0, width, OUT_H as f32], [0.0, 0.0, 0.0, if light { 0.35 } else { 0.55 } * alpha]);
        let [px, py, pw, ph] = pick_rect(width);
        let ground = if light { [1.0, 1.0, 1.0] } else { [0.15, 0.15, 0.17] };
        panel(out, corners, [px, py, pw, ph], 14.0, [ground[0], ground[1], ground[2], alpha], Some(dslot_gfx::InkMap { paper: ink, ink }));
        out.push(span(px + 20.0, px + pw - 18.0, 12.0));
        if let Some(face) = state.face(&game.title) { words(out, face, px + 20.0, py + PICK_HEAD / 2.0 + 3.0, 16.0, false, alpha * 0.6); }
        out.push(Draw::Span(None));
        for (choice, (_, name)) in crate::profile::CHOICES.iter().enumerate() {
            let [rx, ry, rw, rh] = pick_row(width, choice);
            let lit = choice == pick;
            if lit {
                panel(out, corners, [rx, ry + 1.0, rw, rh - 2.0], 8.0, [ink[0], ink[1], ink[2], alpha], None);
                out.push(tint(ground));
            }
            if let Some(face) = state.face(name) { words(out, face, rx + 14.0, ry + rh / 2.0, 18.0, false, alpha); }
            if lit { out.push(tint(ink)); }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_tabs_sit_in_the_middle_and_take_a_tap() {
        for front in 0..3 {
            let layout = tab_layout(720.0, front, 70.0);
            let [x, _, w, _] = layout.track;
            assert!((x + w / 2.0 - 360.0).abs() < 0.01, "centred");
            // The one in front has room for its icon and name; the others their icon.
            for (t, tab) in layout.tabs.iter().enumerate() {
                assert!(if t == front { tab[2] >= TAB_ICON + 70.0 } else { tab[2] == TAB_SHUT });
                assert!(tab[0] >= x && tab[0] + tab[2] <= x + w);
                assert_eq!(tab_at(&layout, tab[0] + tab[2] / 2.0, 18.0), Some(t));
                assert_eq!(tab_at(&layout, tab[0] + 4.0, 2.0), Some(t));
            }
            // The chips at the ends are not tabs; below the strip is the page's.
            assert_eq!(tab_at(&layout, layout.chips[0][0] + 5.0, 18.0), None);
            assert_eq!(tab_at(&layout, 360.0, 60.0), None);
            assert!(layout.tabs[0][0] > layout.chips[0][0] + CHIP_W && layout.tabs[2][0] + layout.tabs[2][2] < layout.chips[1][0]);
        }
        // The tabs fit over a page whose tiles start under them, and on the narrowest page.
        assert!(TAB_Y + TAB_H + 3.0 <= 16.0 + TABS_ROOM);
        assert!(tab_layout(480.0, 2, 110.0).track[0] > 0.0);
    }

    #[test]
    fn a_list_keeps_the_chosen_game_in_view() {
        // Down past the last row in view, the rows follow; up again, too.
        assert_eq!(follow(0, 3, 12, 40), 0);
        assert_eq!(follow(0, 12, 12, 40), 1);
        assert_eq!(follow(10, 4, 12, 40), 4);
        // Never past the end, and a short list stays at its top.
        assert_eq!(follow(35, 39, 12, 40), 28);
        assert_eq!(follow(5, 2, 12, 9), 0);
        assert_eq!(follow(3, 0, 12, 0), 0);
        assert_eq!((count_words(0), count_words(1), count_words(1200)),
            ("0 games".to_string(), "1 game".to_string(), "1,200 games".to_string()));
    }

    #[test]
    fn the_list_and_its_picker_fit_both_pages() {
        for width in [640.0f32, 853.0] {
            // The rows end over the page's foot; the pills stay apart.
            let last = list_row(width, LIST_ROWS - 1);
            assert!(last[1] + last[3] <= LIST_BOTTOM + 0.01 && last[0] + last[2] <= width - SIDE);
            let (back, change) = (back_rect(width), change_rect(width));
            assert!(change[0] + change[2] < back[0] && back[0] + back[2] <= width - SIDE + 0.01);
            assert!(change[0] > width / 2.0 - 60.0);
            let [_, y, _, h] = pick_rect(width);
            let bottom = pick_row(width, crate::profile::CHOICES.len() - 1);
            assert!(y > 40.0 && y + h < 470.0 && bottom[1] + bottom[3] <= y + h);
        }
    }

    #[test]
    fn the_backlog_rows_are_where_the_card_is() {
        let mut files = crate::profile::Files::default();
        // Only its note: nothing to choose.
        let empty = crate::profile::page(&files, &|_| None, 0, 0);
        assert!(backlog_rows(&empty, 640.0).is_empty());
        files.backlog.insert("gba/a.gba".into(), "playing".into());
        let page = crate::profile::page(&files, &|_| None, 0, 0);
        for width in [640.0f32, 853.0] {
            let rows = backlog_rows(&page, width);
            assert_eq!(rows.len(), crate::profile::STATUSES.len());
            let (_, placed) = cards(&page, width);
            let (_, card) = placed.iter().find(|(s, _)| s.title == crate::profile::BACKLOG_TITLE).unwrap();
            // One under the other, inside the card, in the third column.
            assert!(rows.windows(2).all(|w| (w[0][1] + w[0][3] - w[1][1]).abs() < 0.01));
            assert!(rows[0][0] > card[0] && rows[0][1] >= card[1] + HEAD - 0.01);
            assert!(rows[4][1] + rows[4][3] <= card[1] + card[3] && card[0] > width * 0.6);
        }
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
            for file in [crate::profile::STATS_FILE, crate::profile::DAYS_FILE, crate::profile::BACKLOG_FILE, crate::profile::CARD_FILE, crate::profile::RA_FILE] {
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
                    "nes/super mario bros. 3.nes":"backlog","gbc/pokemon crystal.gbc":"backlog","gg/sonic chaos.gg":"dropped",
                    "snes/the legend of zelda: a link to the past.sfc":"backlog",
                    "psx/final fantasy tactics - the war of the lions and a very long subtitle indeed (usa) (rev 1).chd":"backlog",
                    "gba/advance wars.gba":"backlog","gba/golden sun.gba":"backlog","gba/mother 3.gba":"backlog",
                    "gb/kirby's dream land.gb":"backlog","gbc/wario land 3.gbc":"backlog","nes/kid icarus.nes":"backlog",
                    "nes/mega man 2.nes":"backlog","snes/chrono trigger.sfc":"backlog","snes/earthbound.sfc":"backlog",
                    "md/gunstar heroes.md":"backlog","md/streets of rage 2.md":"backlog","sms/wonder boy iii.sms":"backlog",
                    "gg/shinobi.gg":"backlog","homebrew/a game from nowhere.bin":"backlog"}"#).unwrap();
                // Played today and the three days before, and a longer run a
                // while ago; the names found by their numbers.
                let today = crate::profile::local_day(now);
                let name = |day: i64| {
                    let z = day + 719_468;
                    let (era, doe) = (z.div_euclid(146_097), z.rem_euclid(146_097));
                    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
                    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
                    let mp = (5 * doy + 2) / 153;
                    let (d, m) = (doy - (153 * mp + 2) / 5 + 1, if mp < 10 { mp + 3 } else { mp - 9 });
                    let name = format!("{:04}-{m:02}-{d:02}", yoe + era * 400 + i64::from(m <= 2));
                    assert_eq!(crate::profile::day_number(&name), Some(day));
                    name
                };
                let played: Vec<String> = [(0, 5_400_000), (1, 9_000_000), (2, 1_800_000), (3, 12_600_000),
                    (20, 60_000), (21, 60_000), (22, 60_000), (23, 60_000), (24, 60_000), (25, 60_000), (26, 60_000)]
                    .iter().map(|(back, ms)| format!(r#""{}":{ms}"#, name(today - back))).collect();
                std::fs::write(root.join(crate::profile::DAYS_FILE), format!("{{{}}}", played.join(","))).unwrap();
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
                    let shot = |engine: &mut Engine, view: &str| {
                        for _ in 0..if view == "profile" || !profile { 40 } else { 4 } {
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
                    };
                    shot(&mut engine, view);
                    if !(full && profile) { continue; }
                    // Down to Backlog's row, its list, down past a page,
                    // the picker on a game, and Playing's short list.
                    for key in [20, 20] { engine.shelves_key(key); }
                    shot(&mut engine, "row");
                    engine.shelves_key(96);
                    shot(&mut engine, "list");
                    for _ in 0..14 { engine.shelves_key(20); }
                    shot(&mut engine, "list_scrolled");
                    engine.shelves_key(96);
                    engine.shelves_key(20);
                    shot(&mut engine, "pick");
                    // A on Playing: the file has it, the game left this list
                    // for Playing's, and the page counts it there.
                    let list = engine.profile_page.list.as_ref().unwrap();
                    let (moved, before, at) = (list.games[list.chosen].key.clone(), list.games.len(), list.chosen);
                    engine.shelves_key(96);
                    // The next game comes under A.
                    let list = engine.profile_page.list.as_ref().unwrap();
                    assert!(list.pick.is_none() && list.games.len() == before - 1 && list.chosen == at.min(before - 2));
                    assert_eq!(crate::profile::load(&root).backlog[&moved], "playing");
                    for key in [97, 19, 96] { engine.shelves_key(key); }
                    assert!(engine.profile_page.list.as_ref().unwrap().games.iter().any(|game| game.key == moved));
                    shot(&mut engine, "list_playing");
                    engine.shelves_key(97);
                }
            }
        }
    }
}
