//! The shelf as a list (Settings > Interface > Shelf View, List; D-Slot,
//! Dmussi 2026-12-08): the system's games by name down the left, the chosen
//! one's cart standing on the right over the console's slot, which moves
//! there with it (dslot_ui::set_slot_shift). A puts the cart in as on the
//! carousel, straight down into the moved slot, and it comes back up there.
//! The selection is the carousel's own (Shelf::index), so changing view
//! keeps the game.
//!
//! Touch (Dmussi 2026-12-08): a finger drags the names up and down and,
//! let go quickly, they coast on; a tap on a name chooses it, and on the
//! chosen one, or on its cart, puts the cart in. Pulling the cart down puts
//! it in too, pushing it up asks how its game launches (LAUNCH WITH).
use super::*;

/// The list's card: under the status line, over the console's bar.
const SIDE: f32 = 18.0;
const TOP: f32 = 40.0;
const BOTTOM: f32 = 414.0;
/// A row, and its words' height.
const PITCH: f32 = 34.0;
const TEXT_H: f32 = 20.0;
/// Room inside the card, and between it and the cart's side.
const INSET: f32 = 10.0;
const GAP: f32 = 14.0;
/// The cart's side: at least the slot's bay with a margin, else this much
/// of the screen.
const CART_SIDE_MIN: f32 = 300.0;
const CART_SIDE_PART: f32 = 0.42;
/// A held direction steps again after the carousel's delay, then at this pace.
const REPEAT_MS: u64 = 85;
/// A newly chosen cart comes in over this long.
const ARRIVE_S: f32 = 0.14;
/// The cart at this much of the carousel's size, with room around it, and
/// at most this much of the screen's width: on a narrow screen (4:3, 1:1)
/// the names get the room.
const CART_K: f32 = 0.8;
const CART_MAX_PART: f32 = 0.36;
/// The chosen name too long for its row reads across: it rests, moves at
/// this pace (px a second), rests at its end, and starts again.
const MARQUEE_REST_S: f32 = 1.2;
const MARQUEE_PACE: f32 = 42.0;
/// How far past the moved bar's end the bar left behind reaches, with room
/// (slot_chrome's push_bar draws 22 over it).
const BAR_REACH: f32 = 26.0;

type Face = (dslot_gfx::TexId, u32, u32);

/// The list on a screen `width` wide: its card, the rows it shows, and how
/// far the slot moves to the cart's side.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct ListLayout {
    pub card: [f32; 4],
    pub rows: usize,
    pub shift: f32,
}

pub(super) fn list_layout(width: f32) -> ListLayout {
    let side = CART_SIDE_MIN.max(width * CART_SIDE_PART);
    // The bar left behind fills the side the slot leaves from its own plain
    // plastic, short of where its mouth was (slot_chrome's push_bar): on
    // narrow screens the slot moves a little less.
    let bay = dslot_ui::MOUTH_W + 18.0;
    let shift = (width - side / 2.0 - width / 2.0).min(width / 2.0 - bay / 2.0 - BAR_REACH);
    let side = 2.0 * (width / 2.0 - shift);
    let card_w = (width - side - SIDE - GAP).max(160.0);
    let rows = ((BOTTOM - TOP - 2.0 * INSET) / PITCH).floor().max(3.0) as usize;
    let card_h = rows as f32 * PITCH + 2.0 * INSET;
    let top = TOP + (BOTTOM - TOP - card_h) / 2.0;
    ListLayout { card: [SIDE, top, card_w, card_h], rows, shift }
}

/// The card reaching across to `cart_left` (the chosen cart's left edge,
/// `GAP` short of it), where the cart leaves room for more of the names.
pub(super) fn list_layout_beside(width: f32, cart_left: Option<f32>) -> ListLayout {
    let mut g = list_layout(width);
    if let Some(left) = cart_left {
        g.card[2] = g.card[2].max(left - GAP - g.card[0]).min(width - g.card[0] - SIDE);
    }
    g
}

/// The game the D-pad goes to from `index` among `n`: Up and Down one row,
/// Left and Right a page; nothing past the ends.
pub(super) fn list_move(index: usize, n: usize, page: usize, key: i32) -> usize {
    if n == 0 { return 0; }
    let i = index.min(n - 1);
    let page = page.max(2) - 1;
    match key {
        19 => i.saturating_sub(1),
        20 => (i + 1).min(n - 1),
        21 => i.saturating_sub(page),
        22 => (i + page).min(n - 1),
        _ => i,
    }
}

#[derive(Default)]
pub(super) struct ShelfList {
    /// The shelf (rack) the list was laid out for: another starts from its
    /// chosen game, without a glide.
    placed: Option<usize>,
    first_row: usize,
    /// Rows, gliding to first_row.
    scroll: f32,
    /// A held direction: key, next step (ms since start).
    held: Option<(i32, u64)>,
    /// The chosen game (rack, index) and since when.
    chosen: Option<(usize, usize)>,
    chosen_at: Option<Instant>,
    corners: Option<[dslot_gfx::TexId; 4]>,
    /// A finger on the screen, and the list let free of the chosen game
    /// (dragged there; the D-pad brings it back), coasting at `coast`
    /// rows a second.
    finger: Option<ListFinger>,
    free: bool,
    coast: f32,
    /// Each name's face, by its words; the textures are kept and redrawn.
    faces: Vec<(String, Face)>,
    spare: Vec<dslot_gfx::TexId>,
}

/// One finger on the list.
struct ListFinger {
    start: (f32, f32),
    start_ms: i64,
    /// Where the list was when it went down, and whether it was coasting.
    scroll: f32,
    caught: bool,
    dragging: bool,
    /// The last positions: (time in ms, y), oldest first.
    samples: std::collections::VecDeque<(i64, f32)>,
}

impl ListFinger {
    /// The finger's speed at its end, canvas pixels a second (down positive).
    fn speed(&self, now: i64) -> f32 {
        let Some(&(last_ms, last_y)) = self.samples.back() else { return 0.0 };
        if now - last_ms > 60 { return 0.0; }
        let Some(&(first_ms, first_y)) = self.samples.iter().find(|(t, _)| last_ms - t <= 80) else { return 0.0 };
        if last_ms <= first_ms { return 0.0; }
        (last_y - first_y) * 1000.0 / (last_ms - first_ms) as f32
    }
}

/// Where a touch lands on the list's view.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum ListHit {
    /// A name: its game.
    Row(usize),
    /// The chosen cart, on the slot's side.
    Cart,
    Nothing,
}

/// What is under (x, y) with the list scrolled `scroll` rows, `n` games, the
/// chosen cart at `cart`.
pub(super) fn list_hit(g: &ListLayout, scroll: f32, n: usize, cart: Option<(f32, f32, f32, f32)>,
                       x: f32, y: f32) -> ListHit {
    let [cx, cy, cw, ch] = g.card;
    let (top, bottom) = (cy + INSET, cy + ch - INSET);
    if x >= cx && x <= cx + cw && y >= top && y < bottom {
        let row = ((y - top) / PITCH + scroll).floor();
        return if row >= 0.0 && (row as usize) < n { ListHit::Row(row as usize) } else { ListHit::Nothing };
    }
    if let Some((x0, y0, w, h)) = cart {
        // A little past its edges: a cart is a big target.
        if x >= x0 - 12.0 && x <= x0 + w + 12.0 && y >= y0 - 12.0 && y <= y0 + h + 12.0 { return ListHit::Cart; }
    }
    ListHit::Nothing
}

/// The list's furthest scroll: its last row at the bottom.
fn last_scroll(n: usize, rows: usize) -> f32 {
    n.saturating_sub(rows) as f32
}

impl ShelfList {
    pub(super) fn forget(&mut self) {
        self.placed = None;
        self.held = None;
        self.finger = None;
        self.free = false;
        self.coast = 0.0;
    }

    fn face(&self, text: &str) -> Option<Face> {
        self.faces.iter().find(|(words, _)| words == text).map(|(_, face)| *face)
    }
}

/// What the frame draws of the list, read before the shelf is borrowed.
pub(super) struct ListLook {
    pub layout: ListLayout,
    scroll: f32,
    chosen: usize,
    /// Each row on screen: its game, its name's face.
    rows: Vec<(usize, Option<Face>)>,
    /// 0 to 1: the chosen cart coming in.
    pub arrive: f32,
    /// Seconds since the chosen game was chosen: its long name reads across.
    since: f32,
    corners: Option<[dslot_gfx::TexId; 4]>,
    light: bool,
    count: usize,
}

/// A game's name as the list shows it: as written, without its tags.
fn name_of(cart: &dslot_store::Cart) -> String {
    let name = list_name(cart.navigation_title());
    // A game Peanuts Native built, beside its ROM of the same name.
    if super::shelf_badge::native_game(&cart.rom) { format!("{name} - NATIVE") } else { name }
}

/// "Legend of Zelda, The - Oracle of Ages (USA) [!]" reads "The Legend of
/// Zelda - Oracle of Ages": No-Intro's (region) and [flag] tags off, a
/// sorted article back in front, as ES-DE's lists show games.
pub(super) fn list_name(title: &str) -> String {
    let mut plain = String::with_capacity(title.len());
    let mut depth = 0i32;
    for c in title.chars() {
        match c {
            '(' | '[' => depth += 1,
            ')' | ']' if depth > 0 => depth -= 1,
            _ if depth == 0 => plain.push(c),
            _ => {}
        }
    }
    let plain = plain.split_whitespace().collect::<Vec<_>>().join(" ");
    let plain = plain.trim_end_matches([' ', '-', ',']).to_string();
    if plain.is_empty() { return title.trim().to_string(); }
    let (head, tail) = match plain.find(" - ") {
        Some(at) => (&plain[..at], &plain[at..]),
        None => (plain.as_str(), ""),
    };
    for article in ["The", "A", "An"] {
        if let Some(base) = head.strip_suffix(&format!(", {article}")) {
            return format!("{article} {base}{tail}");
        }
    }
    plain
}

impl Engine {
    /// The shelf shows as a list: List chosen, a shelf with games in front,
    /// the RG Rotate's lid open. Unlike the grid it stays for the insert
    /// and the game: the slot is on its side.
    pub(super) fn shelf_list_active(&self) -> bool {
        self.settings.shelf_view == crate::settings::ShelfView::List
            && !self.lid_covered && self.lid_t <= 0.0
            && self.shelves.get(self.active).is_some_and(|s| !s.carts.is_empty())
    }

    /// The list takes the keys: on the shelf, nothing going in or out.
    pub(super) fn shelf_list_on(&self) -> bool {
        self.shelf_list_active() && matches!(self.overlay, ShelfOverlay::None)
            && !self.inserted && self.progress <= 0.0
    }

    /// A key on the list. True when the list took it: Up and Down a game,
    /// Left and Right a page, L2 and R2 the previous and next letter.
    pub(super) fn shelf_list_key(&mut self, code: i32, pressed: bool) -> bool {
        match (code, pressed) {
            (19..=22, true) => {
                self.shelf_list_step(code);
                let now = self.born.elapsed().as_millis() as u64;
                self.shelf_list.held = Some((code, now + dslot_ui::shelf_feel::REPEAT_DELAY_MS));
                true
            }
            (19..=22, false) => {
                if self.shelf_list.held.is_some_and(|(held, _)| held == code) { self.shelf_list.held = None; }
                true
            }
            (104 | 105, true) => {
                self.shelf_list_follow();
                let shelf = &mut self.shelves[self.active];
                let before = shelf.index;
                if code == 105 { shelf.jump_next_letter(); } else { shelf.jump_prev_letter(); }
                let index = shelf.index;
                shelf.select(index);
                if index != before {
                    self.last_cart_navigation = Instant::now();
                    self.show_selected_letter();
                }
                true
            }
            (104 | 105, false) => true,
            _ => false,
        }
    }

    /// The list follows the chosen game again, from where it was dragged.
    fn shelf_list_follow(&mut self) {
        let state = &mut self.shelf_list;
        if state.free {
            state.free = false;
            state.coast = 0.0;
            state.first_row = state.scroll.round().max(0.0) as usize;
        }
    }

    /// A finger on the list's view (Android's DOWN, MOVE and UP).
    pub(super) fn shelf_list_touch(&mut self, action: u8, x: f32, y: f32, ms: i64) {
        use super::touch::{DOWN, MOVE, UP, TAP_SLOP, TAP_MS, PUSH_DOWN};
        let ready = self.settings.touchscreen && self.shelf_list_on()
            && self.controls_listen.is_none()
            && self.triggers.hold.is_none() && self.triggers.ejecting.is_none();
        if action == DOWN {
            self.shelf_list.finger = None;
            if !ready { return; }
            let state = &mut self.shelf_list;
            let caught = state.coast.abs() > 0.5;
            state.coast = 0.0;
            state.held = None;
            let mut samples = std::collections::VecDeque::new();
            samples.push_back((ms, y));
            state.finger = Some(ListFinger { start: (x, y), start_ms: ms, scroll: state.scroll, caught,
                dragging: false, samples });
            return;
        }
        let Some(mut finger) = self.shelf_list.finger.take() else { return };
        if !ready { return; }
        let g = self.shelf_list_layout();
        let n = self.shelves[self.active].carts.len();
        let [cx, _, cw, _] = g.card;
        let on_list = finger.start.0 <= cx + cw;
        finger.samples.push_back((ms, y));
        while finger.samples.len() > 16 { finger.samples.pop_front(); }
        match action {
            MOVE => {
                let (dx, dy) = (x - finger.start.0, y - finger.start.1);
                if !finger.dragging && on_list && dy.abs() > TAP_SLOP && dy.abs() > dx.abs() {
                    finger.dragging = true;
                    self.shelf_list.free = true;
                }
                if finger.dragging {
                    // The names stay under the finger; past the ends, they give a little.
                    let want = finger.scroll - dy / PITCH;
                    let end = last_scroll(n, g.rows);
                    let state = &mut self.shelf_list;
                    state.scroll = if want < 0.0 { want * 0.3 } else if want > end { end + (want - end) * 0.3 } else { want };
                    self.last_cart_navigation = Instant::now();
                }
                self.shelf_list.finger = Some(finger);
            }
            UP => {
                let (dx, dy) = (x - finger.start.0, y - finger.start.1);
                if finger.dragging {
                    self.shelf_list.coast = -finger.speed(ms) / PITCH;
                    self.last_cart_navigation = Instant::now();
                    return;
                }
                let cart = self.shelf_list_cart_rect();
                let hit = list_hit(&g, self.shelf_list.scroll, n, cart, finger.start.0, finger.start.1);
                if hit == ListHit::Cart && dx.abs() < dy.abs() && dy.abs() >= PUSH_DOWN {
                    // Down into the console, or up: how it launches.
                    if dy > 0.0 { self.shelf_list_insert(); } else { self.open_launch_with(); }
                    return;
                }
                if finger.caught || dx.hypot(dy) > TAP_SLOP || ms - finger.start_ms > TAP_MS { return; }
                match hit {
                    ListHit::Cart => self.shelf_list_insert(),
                    ListHit::Row(i) if i == self.shelves[self.active].index => self.shelf_list_insert(),
                    ListHit::Row(i) => {
                        // The list stays where it is: the chosen name is on screen.
                        let state = &mut self.shelf_list;
                        state.free = false;
                        state.coast = 0.0;
                        state.first_row = state.scroll.round().max(0.0) as usize;
                        self.shelves[self.active].select(i);
                        self.last_cart_navigation = Instant::now();
                    }
                    ListHit::Nothing => {}
                }
            }
            _ => {}
        }
    }

    /// Exactly A: pressed and let go at once.
    fn shelf_list_insert(&mut self) {
        self.handle(Input::Key(96, true));
        self.handle(Input::Key(96, false));
    }

    fn shelf_list_step(&mut self, code: i32) {
        self.shelf_list_follow();
        let rows = list_layout(out_w() as f32).rows;
        let shelf = &mut self.shelves[self.active];
        let next = list_move(shelf.index, shelf.carts.len(), rows, code);
        if next != shelf.index { shelf.select(next); }
        self.last_cart_navigation = Instant::now();
    }

    /// Every frame: a held direction steps on, the list follows the chosen
    /// game, and the names on screen get their faces.
    pub(super) fn tick_shelf_list(&mut self, dt: f32) {
        if !self.shelf_list_active() {
            self.shelf_list.held = None;
            return;
        }
        if self.shelf_list.corners.is_none() { self.shelf_list.corners = Some(self.round_corners()); }
        if self.shelf_list_on() {
            if let Some((code, due)) = self.shelf_list.held {
                let now = self.born.elapsed().as_millis() as u64;
                if now >= due {
                    self.shelf_list_step(code);
                    self.shelf_list.held = Some((code, now + REPEAT_MS));
                }
            }
        } else {
            self.shelf_list.held = None;
        }
        let g = list_layout(out_w() as f32);
        let (rack, shelf) = (self.active, &self.shelves[self.active]);
        let n = shelf.carts.len();
        let index = shelf.index.min(n - 1);
        let state = &mut self.shelf_list;
        if state.placed != Some(rack) {
            state.placed = Some(rack);
            state.first_row = super::shelf_grid::grid_first_row(0, index, n, g.rows);
            state.scroll = state.first_row as f32;
            state.chosen = Some((rack, index));
            state.chosen_at = None;
        } else if state.free {
            // Dragged free: a finger holds it, or it coasts and slows, and
            // past an end it springs back.
            if state.finger.as_ref().is_none_or(|f| !f.dragging) {
                let end = last_scroll(n, g.rows);
                state.scroll += state.coast * dt;
                state.coast *= (-dt * 3.2).exp();
                if state.coast.abs() < 0.3 { state.coast = 0.0; }
                let inside = state.scroll.clamp(0.0, end);
                if inside != state.scroll {
                    state.coast = 0.0;
                    state.scroll += (inside - state.scroll) * (1.0 - (-dt * 16.0).exp());
                    if (inside - state.scroll).abs() < 0.002 { state.scroll = inside; }
                }
            }
        } else {
            state.first_row = super::shelf_grid::grid_first_row(state.first_row, index, n, g.rows);
            let goal = state.first_row as f32;
            state.scroll += (goal - state.scroll) * (1.0 - (-dt * 18.0).exp());
            if (goal - state.scroll).abs() < 0.002 { state.scroll = goal; }
        }
        if state.chosen != Some((rack, index)) {
            state.chosen = Some((rack, index));
            state.chosen_at = Some(Instant::now());
        }
        // The names on screen and one row each side, as faces.
        let first = (state.scroll.floor().max(0.0) as usize).saturating_sub(1);
        let end = (state.scroll.ceil() as usize + g.rows + 1).min(n);
        let mut wanted: Vec<String> = shelf.carts[first.min(n)..end].iter().map(name_of).collect();
        wanted.sort();
        wanted.dedup();
        let state = &mut self.shelf_list;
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

    /// The list's look this frame.
    pub(super) fn shelf_list_look(&self) -> ListLook {
        let g = self.shelf_list_layout();
        let state = &self.shelf_list;
        let shelf = &self.shelves[self.active];
        let n = shelf.carts.len();
        let first = (state.scroll.floor().max(0.0) as usize).saturating_sub(1);
        let end = (state.scroll.ceil() as usize + g.rows + 1).min(n);
        let rows = (first.min(n)..end).map(|i| (i, state.face(&name_of(&shelf.carts[i])))).collect();
        let arrive = state.chosen_at.map_or(1.0, |at| (at.elapsed().as_secs_f32() / ARRIVE_S).min(1.0));
        ListLook {
            layout: g,
            scroll: state.scroll,
            chosen: shelf.index.min(n.saturating_sub(1)),
            rows,
            arrive: dslot_ui::ease(arrive),
            since: state.chosen_at.map_or(0.0, |at| at.elapsed().as_secs_f32()),
            corners: state.corners,
            light: self.shelf_ink().is_some(),
            count: n,
        }
    }

    /// The list's layout beside the chosen cart.
    pub(super) fn shelf_list_layout(&self) -> ListLayout {
        let width = out_w() as f32;
        let cart = self.shelves.get(self.active).and_then(|shelf| list_cart_rect(shelf, list_layout(width).shift));
        list_layout_beside(width, cart.map(|(x, _, _, _)| x))
    }

    /// Where the chosen cart stands in the list's view.
    pub(super) fn shelf_list_cart_rect(&self) -> Option<(f32, f32, f32, f32)> {
        list_cart_rect(self.shelves.get(self.active)?, list_layout(out_w() as f32).shift)
    }
}

/// The chosen cart on the slot's side: smaller than the carousel's, on its
/// foot line, over the moved slot.
pub(super) fn list_cart_rect(shelf: &Shelf, shift: f32) -> Option<(f32, f32, f32, f32)> {
    let (x, y, w, h) = shelf.rest_rect()?;
    let k = list_cart_k(w);
    let (cw, ch) = (w * k, h * k);
    Some((x + (w - cw) / 2.0 + shift, y + h - ch, cw, ch))
}

/// The list's cart scale for a carousel cart `w` wide.
fn list_cart_k(w: f32) -> f32 {
    CART_K.min(CART_MAX_PART * out_w() as f32 / w.max(1.0))
}

/// list_cart_rect's left edge and scale, where the cart goes in from.
pub(super) fn list_cart_at(shelf: &Shelf, shift: f32) -> (f32, f32) {
    let (_, k) = shelf.rest_at();
    let part = shelf.rest_rect().map_or(CART_K, |(_, _, w, _)| list_cart_k(w));
    list_cart_rect(shelf, shift).map_or((out_w() as f32 / 2.0 + shift, k * part), |(x, _, _, _)| (x, k * part))
}

/// The list's card, its rows and the chosen one's pill, at `alpha`.
pub(super) fn draw_shelf_list(look: &ListLook, alpha: f32, out: &mut Vec<Draw>) {
    let Some(corners) = look.corners else { return };
    let [cx, cy, cw, ch] = look.layout.card;
    let ink = if look.light { super::shelves_grid::SHOWCASE_DARK_INK } else { [1.0, 1.0, 1.0] };
    // A veil under the names keeps them readable over any wallpaper.
    let veil = if look.light { [1.0, 1.0, 1.0, 0.55 * alpha] } else { [0.0, 0.0, 0.0, 0.34 * alpha] };
    super::shelves_grid::panel(out, corners, [cx, cy, cw, ch], 16.0, veil, None);
    let (left, right) = (cx + INSET, cx + cw - INSET);
    let top = cy + INSET;
    let bottom = cy + ch - INSET;
    // The chosen row's pill, where it is in the gliding list.
    let at = top + (look.chosen as f32 - look.scroll) * PITCH;
    if at + PITCH > top && at < bottom {
        let pill = [ink[0], ink[1], ink[2], (if look.light { 0.14 } else { 0.2 }) * alpha];
        super::shelves_grid::panel(out, corners, [left, at.max(top - 2.0), right - left,
            PITCH.min(bottom + 2.0 - at.max(top - 2.0))], 10.0, pill, None);
    }
    out.push(Draw::Ink(Some(dslot_gfx::InkMap { paper: ink, ink })));
    let pad = dslot_ui::MENU_PAD as f32 / 40.0 * TEXT_H;
    for &(i, face) in &look.rows {
        let Some((tex, fw, fh)) = face else { continue };
        let y = top + (i as f32 - look.scroll) * PITCH;
        // Rows passing the card's top or bottom fade as they go.
        let shown = (y + PITCH).min(bottom) - y.max(top);
        if shown <= 0.0 { continue; }
        let a = alpha * (shown / PITCH).clamp(0.0, 1.0).powi(2) * if i == look.chosen { 1.0 } else { 0.66 };
        let w = fw as f32 * TEXT_H / fh.max(1) as f32;
        let words_left = left + 12.0;
        let room = right - 8.0 - words_left;
        let over = (w - 2.0 * pad - room).max(0.0);
        let slide = if i == look.chosen { marquee(over, look.since) } else { 0.0 };
        out.push(Draw::Span(Some(dslot_gfx::Span { left: words_left, right: right - 8.0,
            feather_left: if slide > 0.0 { 12.0 } else { 0.01 },
            feather_right: if over - slide > 0.5 { 18.0 } else { 0.01 } })));
        out.push(Draw::Tex { x: words_left - pad - slide, y: y + (PITCH - TEXT_H) / 2.0, w, h: TEXT_H, tex, alpha: a });
        out.push(Draw::Span(None));
    }
    out.push(Draw::Ink(None));
    // A thin bar on the card's edge says where in the list it is.
    let rows = look.layout.rows as f32;
    let total = look.count as f32;
    if total > rows {
        let track = bottom - top;
        let thumb = (track * rows / total).max(18.0);
        let y = top + (track - thumb) * (look.scroll / (total - rows)).clamp(0.0, 1.0);
        out.push(Draw::Rect { x: cx + cw - 5.0, y, w: 3.0, h: thumb,
            colour: [ink[0], ink[1], ink[2], 0.35 * alpha] });
    }
}

/// How far a name `over` pixels too long has read across `since` seconds
/// after it was chosen: rest, across, rest at its end, again.
pub(super) fn marquee(over: f32, since: f32) -> f32 {
    if over <= 0.5 { return 0.0; }
    let across = over / MARQUEE_PACE;
    let t = since % (2.0 * MARQUEE_REST_S + across);
    ((t - MARQUEE_REST_S) * MARQUEE_PACE).clamp(0.0, over)
}

/// `commands` from `from` on moved `dx` across (the badge over the moved slot).
pub(super) fn shift_draws(commands: &mut [Draw], dx: f32) {
    for draw in commands {
        match draw {
            Draw::Rect { x, .. } | Draw::Tex { x, .. } | Draw::Turned { x, .. } => *x += dx,
            Draw::Span(Some(span)) => {
                span.left += dx;
                span.right += dx;
            }
            _ => {}
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_list_leaves_the_slots_side_room_for_the_cart() {
        for width in [480.0, 640.0, 720.0, 853.0, 1066.0] {
            let g = list_layout(width);
            let [x, y, w, h] = g.card;
            // The slot's bay fits on its side, clear of the card and the screen.
            let slot_centre = width / 2.0 + g.shift;
            let bay = dslot_ui::MOUTH_W + 18.0;
            assert!(slot_centre - bay / 2.0 >= x + w + 4.0 || width < 600.0, "{width}: {g:?}");
            assert!(slot_centre + bay / 2.0 <= width, "{width}: {g:?}");
            // The bar left behind is plain plastic all the way to the moved one.
            assert!(g.shift + BAR_REACH <= width / 2.0 - bay / 2.0 + 0.01, "{width}: {g:?}");
            assert!(x + w <= width && w >= 160.0 && h >= 3.0 * PITCH, "{width}: {g:?}");
            assert!(y >= TOP - 0.01 && y + h <= BOTTOM + 0.01, "{width}: {g:?}");
            assert!(g.rows >= 8, "{width}: rows {}", g.rows);
        }
    }

    #[test]
    fn names_read_as_written_without_their_tags() {
        assert_eq!(list_name("Legend of Zelda, The - Oracle of Ages (USA) [!]"), "The Legend of Zelda - Oracle of Ages");
        assert_eq!(list_name("Pokemon Emerald (USA)"), "Pokemon Emerald");
        assert_eq!(list_name("Mother 3 (Japan) (Translated En)"), "Mother 3");
        assert_eq!(list_name("Jungle Book, The"), "The Jungle Book");
        assert_eq!(list_name("Tetris DX"), "Tetris DX");
        assert_eq!(list_name("(Prototype)"), "(Prototype)");
    }

    #[test]
    fn a_long_chosen_name_rests_reads_across_and_rests() {
        assert_eq!(marquee(0.0, 5.0), 0.0);
        assert_eq!(marquee(84.0, 0.5), 0.0);
        assert!((marquee(84.0, MARQUEE_REST_S + 1.0) - 42.0).abs() < 0.01);
        assert_eq!(marquee(84.0, MARQUEE_REST_S + 2.5), 84.0);
        assert_eq!(marquee(84.0, 2.0 * MARQUEE_REST_S + 2.0 + 0.1), 0.0, "and again");
    }

    #[test]
    fn beside_a_narrow_cart_the_card_takes_the_room() {
        for width in [480.0f32, 640.0, 853.0] {
            let g = list_layout(width);
            let left = width - width * CART_MAX_PART - 20.0;
            let wide = list_layout_beside(width, Some(left));
            assert!(wide.card[2] >= g.card[2], "{width}");
            assert!(wide.card[0] + wide.card[2] <= left - GAP + 0.01 || wide.card[2] == g.card[2], "{width}");
            assert_eq!(list_layout_beside(width, None), g);
        }
    }

    #[test]
    fn the_dpad_steps_a_game_or_a_page_and_stops_at_the_ends() {
        let n = 30;
        assert_eq!(list_move(0, n, 10, 19), 0);
        assert_eq!(list_move(0, n, 10, 20), 1);
        assert_eq!(list_move(0, n, 10, 22), 9, "a page down keeps one row in view");
        assert_eq!(list_move(25, n, 10, 22), 29);
        assert_eq!(list_move(5, n, 10, 21), 0);
        assert_eq!(list_move(29, n, 10, 20), 29);
        assert_eq!(list_move(40, n, 10, 0), 29, "past the end comes back on it");
        for key in [19, 20, 21, 22] { assert_eq!(list_move(0, 0, 10, key), 0); }
    }

    /// $SCRATCH_LIST (design check): the list on a GBA shelf, Dark and
    /// Light, still, then a cart half in and seated, on the panel in
    /// $SCRATCH_PANEL.
    #[test]
    fn render_list() {
        let Ok(dir) = std::env::var("SCRATCH_LIST") else { return };
        let dir = std::path::PathBuf::from(dir);
        std::fs::create_dir_all(&dir).unwrap();
        if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
            .and_then(|size| size.split_once('x'))
            .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
            PANEL_SIZE.store(w << 32 | h, Ordering::Release);
        }
        // $SCRATCH_SYSTEM=GBC: the same names on the Game Boy Color's shelf.
        let gbc = std::env::var("SCRATCH_SYSTEM").is_ok_and(|v| v == "GBC");
        let (system, ext, platform) = if gbc { ("GBC", "gbc", Platform::Gbc) } else { ("GBA", "gba", Platform::Gba) };
        let titles = ["Advance Wars", "Castlevania - Aria of Sorrow (USA)", "Fire Emblem (USA)",
            "Golden Sun (USA)", "Kirby - Nightmare in Dream Land (USA)", "Legend of Zelda, The - The Minish Cap (USA)",
            "Mario Kart - Super Circuit (USA)", "Metroid Fusion (USA)", "Mother 3 (Japan) (Translated En)",
            "Pokemon Emerald (USA)", "Pokemon FireRed (USA)", "Sonic Advance (USA)", "Super Mario Advance 4 (USA)",
            "Tactics Ogre - The Knight of Lodis (USA)", "Wario Land 4 (USA)", "Yoshi's Island (USA)"];
        let json: Vec<String> = titles.iter().enumerate().map(|(i, title)| format!(
            r#"{{"title":{t},"filename":{f},"platform":"{system}","uri":"content://roms/{i}.{ext}"}}"#,
            t = serde_json::to_string(title).unwrap(), f = serde_json::to_string(&format!("{title}.{ext}")).unwrap())).collect();
        let entries: Vec<crate::library::RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
        let root = dir.join("files");
        std::fs::create_dir_all(&root).unwrap();
        *PATHS.lock().unwrap() = Some((root.clone(), root.clone()));
        let _surface = dslot_gfx::TestEgl::new();
        menu_style::set_palette(None);
        menu_style::set_oled(false);
        let mut engine = Engine::new(1, Some(&entries)).unwrap();
        // $SCRATCH_FLOW: the same shelf as Cover Flow.
        engine.settings.shelf_view = if std::env::var("SCRATCH_FLOW").is_ok() {
            crate::settings::ShelfView::CoverFlow
        } else { crate::settings::ShelfView::List };
        engine.active = platform as usize;
        if std::env::var("SCRATCH_STRIPES").is_ok() {
            engine.settings.wallpaper = if std::env::var("SCRATCH_ACCENT_STRIPES").is_ok() {
                crate::settings::WallpaperPick::AccentStripes
            } else { crate::settings::WallpaperPick::Stripes };
            if let Some(accent) = std::env::var("SCRATCH_ACCENT").ok().and_then(|a| a.parse().ok()) {
                engine.settings.mosaic_accent = accent;
                engine.settings.style_set = true;
            }
            engine.reload_wallpaper(None);
        }
        for _ in 0..150 {
            engine.draw(0);
            std::thread::sleep(std::time::Duration::from_millis(12));
        }
        let shoot = |engine: &mut Engine, name: &str, frames: usize| {
            for _ in 0..frames {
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
        let rack = platform as usize;
        let modes: &[(&str, usize)] = if std::env::var("SCRATCH_STRIPES").is_ok() {
            &[("light", 0), ("medium", 1), ("dark", 2), ("oled", 3)]
        } else { &[("dark", 2), ("light", 0)] };
        for &(theme, mode) in modes {
            engine.settings.set_theme_mode(mode);
            engine.settings.style_set = true;
            engine.apply_appearance();
            engine.shelves[rack].select(9);
            engine.platform_shown_at = None;
            shoot(&mut engine, &format!("{theme}_still.png"), 60);
            // The cart on its way into the moved slot, and seated.
            engine.inserted = true;
            engine.progress = 0.35;
            shoot(&mut engine, &format!("{theme}_going_in.png"), 1);
            engine.progress = 0.75;
            shoot(&mut engine, &format!("{theme}_seated.png"), 1);
            engine.inserted = false;
            engine.progress = 0.0;
        }
    }

    #[test]
    fn a_touch_finds_its_name_or_the_cart() {
        let g = list_layout(853.0);
        let [cx, cy, cw, _] = g.card;
        let row_y = |row: f32| cy + INSET + row * PITCH + PITCH / 2.0;
        assert_eq!(list_hit(&g, 0.0, 30, None, cx + 40.0, row_y(0.0)), ListHit::Row(0));
        assert_eq!(list_hit(&g, 0.0, 30, None, cx + cw - 2.0, row_y(3.0)), ListHit::Row(3));
        // Scrolled 5.5 rows: the half row on top is the sixth game.
        assert_eq!(list_hit(&g, 5.5, 30, None, cx + 40.0, row_y(0.0) - PITCH / 4.0), ListHit::Row(5));
        assert_eq!(list_hit(&g, 5.5, 30, None, cx + 40.0, row_y(0.0) + PITCH / 4.0), ListHit::Row(6));
        // Under the last game, and the card's margins, are nothing.
        assert_eq!(list_hit(&g, 0.0, 2, None, cx + 40.0, row_y(4.0)), ListHit::Nothing);
        assert_eq!(list_hit(&g, 0.0, 30, None, cx + 40.0, cy + 2.0), ListHit::Nothing);
        // The cart, a little past its edges; beside it, nothing.
        let cart = Some((600.0, 150.0, 200.0, 140.0));
        assert_eq!(list_hit(&g, 0.0, 30, cart, 700.0, 200.0), ListHit::Cart);
        assert_eq!(list_hit(&g, 0.0, 30, cart, 595.0, 145.0), ListHit::Cart);
        assert_eq!(list_hit(&g, 0.0, 30, cart, 700.0, 330.0), ListHit::Nothing);
        assert_eq!(last_scroll(30, g.rows), (30 - g.rows) as f32);
        assert_eq!(last_scroll(3, g.rows), 0.0);
    }

    #[test]
    fn a_flick_has_its_speed_and_a_rest_has_none() {
        let finger = |points: &[(i64, f32)]| ListFinger { start: (0.0, 0.0), start_ms: 0, scroll: 0.0,
            caught: false, dragging: true, samples: points.iter().copied().collect() };
        let f = finger(&[(0, 0.0), (16, -20.0), (32, -40.0), (48, -60.0)]);
        assert!((f.speed(48) + 1250.0).abs() < 1.0, "{}", f.speed(48));
        assert_eq!(f.speed(200), 0.0);
    }

    /// The list played by touch on an engine: a tap chooses a name, a tap
    /// on the chosen one puts its cart in, a drag scrolls without choosing.
    #[test]
    fn touch_chooses_scrolls_and_puts_the_cart_in() {
        use super::super::touch::{DOWN, MOVE, UP};
        let _surface = dslot_gfx::TestEgl::new();
        let titles: Vec<String> = (0..30).map(|i| format!("Game {i:02}")).collect();
        let json: Vec<String> = titles.iter().enumerate().map(|(i, t)| format!(
            r#"{{"title":"{t}","filename":"{t}.gba","platform":"GBA","uri":"content://roms/{i}.gba"}}"#)).collect();
        let entries: Vec<crate::library::RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
        let mut engine = Engine::new(1, Some(&entries)).unwrap();
        engine.settings.touchscreen = true;
        engine.settings.shelf_view = crate::settings::ShelfView::List;
        engine.active = Platform::Gba as usize;
        engine.shelves[engine.active].select(0);
        for _ in 0..3 { engine.tick_shelf_list(1.0 / 60.0); }
        let g = engine.shelf_list_layout();
        let [cx, cy, _, _] = g.card;
        let at = |row: f32| (cx + 40.0, cy + INSET + row * PITCH + PITCH / 2.0);
        let tap = |engine: &mut Engine, (x, y): (f32, f32), ms: i64| {
            engine.shelf_list_touch(DOWN, x, y, ms);
            engine.shelf_list_touch(UP, x, y, ms + 60);
        };
        // A tap on the fourth name chooses it.
        tap(&mut engine, at(3.0), 0);
        assert_eq!(engine.shelves[engine.active].index, 3);
        assert!(!engine.inserted);
        // A drag up by four rows scrolls; the chosen game stays.
        let (x, y) = at(6.0);
        engine.shelf_list_touch(DOWN, x, y, 1000);
        for k in 1..=8 { engine.shelf_list_touch(MOVE, x, y - k as f32 * PITCH / 2.0, 1000 + k * 16); }
        assert!((engine.shelf_list.scroll - 4.0).abs() < 0.01, "{}", engine.shelf_list.scroll);
        engine.shelf_list_touch(UP, x, y - 4.0 * PITCH, 1400);
        assert_eq!(engine.shelves[engine.active].index, 3);
        for _ in 0..30 { engine.tick_shelf_list(1.0 / 60.0); }
        assert!(engine.shelf_list.free && engine.shelf_list.scroll >= 4.0 - 0.01);
        // Down, the D-pad: the list follows the chosen game again.
        engine.shelf_list_key(20, true);
        engine.shelf_list_key(20, false);
        assert!(!engine.shelf_list.free);
        assert_eq!(engine.shelves[engine.active].index, 4);
        // A tap on the chosen name puts its cart in.
        for _ in 0..60 { engine.tick_shelf_list(1.0 / 60.0); }
        let row = 4.0 - engine.shelf_list.scroll;
        tap(&mut engine, at(row), 3000);
        assert!(engine.inserted, "the chosen name's tap is A");
    }

    #[test]
    fn draws_move_across_with_the_slot() {
        let mut draws = vec![
            Draw::Rect { x: 1.0, y: 2.0, w: 3.0, h: 4.0, colour: [0.0; 4] },
            Draw::Span(Some(dslot_gfx::Span { left: 10.0, right: 20.0, feather_left: 1.0, feather_right: 1.0 })),
            Draw::Span(None),
        ];
        shift_draws(&mut draws, 5.0);
        assert!(matches!(draws[0], Draw::Rect { x, y, .. } if x == 6.0 && y == 2.0));
        assert!(matches!(draws[1], Draw::Span(Some(s)) if s.left == 15.0 && s.right == 25.0));
    }
}
