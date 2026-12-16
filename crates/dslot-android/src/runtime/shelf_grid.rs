//! The shelf as a grid (Settings > Interface > Shelf View, Grid): the
//! system's carts in rows that scroll down, the chosen one lit and a little
//! bigger, its title on the line over the console's slot. The carts are the
//! carousel's own: the same faces, the same selection (Shelf::index), so
//! changing view keeps the game and the shelf remembers it as before. A
//! puts the chosen cart in from the carousel, which takes over for the
//! insert; the grid comes back when it is out again.
use super::*;

/// Room around the grid: the status line on top, the title line and the
/// console's slot under it (the title's top is at 384).
const SIDE: f32 = 18.0;
const TOP: f32 = 34.0;
const BOTTOM: f32 = 380.0;
/// A cell's width the columns aim at, and a cell's height to its width.
const CELL_AIM: f32 = 140.0;
const CELL_RATIO: f32 = 0.8;
/// Room between a cart and its cell's edges.
const PAD: f32 = 9.0;
/// The chosen cart's frame, around it.
const FRAME: f32 = 6.0;
/// The chosen cart at its cell's size, the others smaller (as Cart
/// Studio's library page), growing and shrinking in GROW_S.
const RESTING: f32 = 0.86;
const GROW_S: f32 = 0.12;
/// A held direction steps again after the carousel's delay, then at this
/// pace.
const REPEAT_MS: u64 = 95;

/// The grid on a screen `width` wide: where it starts, its columns, the
/// rows shown at once and a cell's size.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct GridLayout {
    pub x: f32,
    pub top: f32,
    pub cols: usize,
    pub rows: usize,
    pub cell_w: f32,
    pub cell_h: f32,
}

pub(super) fn grid_layout(width: f32) -> GridLayout {
    let room = (width - 2.0 * SIDE).max(200.0);
    let cols = ((room / CELL_AIM).round() as usize).clamp(3, 7);
    let cell_w = room / cols as f32;
    let height = BOTTOM - TOP;
    let rows = ((height / (cell_w * CELL_RATIO)).round() as usize).max(2);
    GridLayout { x: SIDE, top: TOP, cols, rows, cell_w, cell_h: height / rows as f32 }
}

/// The cart the D-pad goes to from `index` among `n`: Left and Right the
/// one before and after (on to the next row), Up and Down the one above
/// and below; down from a row over the short last row, its last cart.
/// Nothing past the ends.
pub(super) fn grid_move(index: usize, n: usize, cols: usize, key: i32) -> usize {
    if n == 0 { return 0; }
    let cols = cols.max(1);
    let i = index.min(n - 1);
    match key {
        21 => i.saturating_sub(1),
        22 => (i + 1).min(n - 1),
        19 if i >= cols => i - cols,
        20 if i + cols < n => i + cols,
        20 if i / cols < (n - 1) / cols => n - 1,
        _ => i,
    }
}

/// The first row shown so that `row` is: on the middle row where there
/// are three or more, the list stopping at its ends.
pub(super) fn grid_first_row(first: usize, row: usize, total_rows: usize, visible: usize) -> usize {
    let visible = visible.max(1);
    let last_first = total_rows.saturating_sub(visible);
    let margin = usize::from(visible >= 3);
    let mut first = first.min(last_first);
    if row < first + margin { first = row.saturating_sub(margin); }
    if row + margin + 1 > first + visible { first = row + margin + 1 - visible; }
    first.min(last_first)
}

/// Cell `i`'s box with the list scrolled `scroll` rows down.
pub(super) fn cell_box(g: &GridLayout, i: usize, scroll: f32) -> (f32, f32, f32, f32) {
    let (col, row) = (i % g.cols, i / g.cols);
    (g.x + col as f32 * g.cell_w, g.top + (row as f32 - scroll) * g.cell_h, g.cell_w, g.cell_h)
}

/// The carts drawn or about to be: the rows shown and one more each side.
pub(super) fn grid_window(g: &GridLayout, scroll: f32, n: usize) -> std::ops::Range<usize> {
    let first_row = (scroll.floor().max(0.0) as usize).saturating_sub(1);
    let last_row = scroll.max(0.0).ceil() as usize + g.rows + 1;
    (first_row * g.cols).min(n)..(last_row * g.cols).min(n)
}

#[derive(Default)]
pub(super) struct ShelfGrid {
    /// The shelf (rack) and columns the list was laid out for: another
    /// shelf or screen starts from its chosen cart, without a glide.
    placed: Option<(usize, usize)>,
    /// The quarter discs that round the chosen cart's frame.
    corners: Option<[dslot_gfx::TexId; 4]>,
    first_row: usize,
    /// Rows, gliding to first_row.
    scroll: f32,
    /// A held direction: key, next step (ms since start).
    held: Option<(i32, u64)>,
    /// The chosen cart (rack, index), the one before it, and since when.
    grown: Option<(usize, usize)>,
    shrinking: Option<usize>,
    grown_at: Option<Instant>,
}

/// What draw_shelf_grid needs, read before the shelf is borrowed.
#[derive(Clone, Copy)]
pub(super) struct GridLook {
    layout: GridLayout,
    scroll: f32,
    chosen: usize,
    grow: f32,
    shrinking: Option<usize>,
    hidden: bool,
    shake: f32,
    lit: [f32; 4],
    corners: Option<[dslot_gfx::TexId; 4]>,
}

impl GridLook {
    /// The chosen cart's frame and how much of it shows (0 to 1), for what
    /// sits on it (the RetroAchievements badge); none while the cart is away.
    pub(super) fn chosen_frame(&self, shelf: &Shelf) -> Option<([f32; 4], f32)> {
        if self.hidden { return None; }
        let (x, y, w, h) = cell_box(&self.layout, self.chosen, self.scroll);
        let shown = (y + h).min(BOTTOM) - y.max(TOP);
        if shown <= 0.0 { return None; }
        let k = RESTING + (1.0 - RESTING) * self.grow;
        let (cx, cy, cw, ch) = shelf.cart_in_box(self.chosen, x + self.shake + PAD, y + PAD,
            w - 2.0 * PAD, h - 2.0 * PAD, k)?;
        Some(([cx - FRAME, cy - FRAME, cw + 2.0 * FRAME, ch + 2.0 * FRAME],
            (shown / h).clamp(0.0, 1.0).powi(2) * self.grow))
    }
}

impl ShelfGrid {
    pub(super) fn forget(&mut self) {
        self.placed = None;
        self.held = None;
    }
}

impl Engine {
    /// The shelf is drawn and played as a grid now: Grid chosen, the shelf
    /// in front with carts on it, nothing going in or out, the RG Rotate's
    /// lid open (its cover shows the carousel).
    pub(super) fn shelf_grid_on(&self) -> bool {
        matches!(self.overlay, ShelfOverlay::None) && self.shelf_grid_shown()
    }

    /// The grid is what the shelf shows behind a page (Cart Studio's cart
    /// flies back to its cell).
    pub(super) fn shelf_grid_shown(&self) -> bool {
        self.settings.shelf_view == crate::settings::ShelfView::Grid
            && !self.inserted && self.progress <= 0.0
            && !self.lid_covered && self.lid_t <= 0.0
            && self.shelves.get(self.active).is_some_and(|s| !s.carts.is_empty())
    }

    /// R3 on the shelf, and Settings > Interface > Shelf View: Carousel
    /// and Grid in turn, on the same game.
    pub(super) fn cycle_shelf_view(&mut self) {
        use crate::settings::ShelfView;
        self.settings.shelf_view = match self.settings.shelf_view {
            ShelfView::Carousel => ShelfView::Grid,
            ShelfView::Grid => ShelfView::List,
            ShelfView::List => ShelfView::CoverFlow,
            ShelfView::CoverFlow => ShelfView::Carousel,
        };
        for shelf in &mut self.shelves {
            shelf.release_hold();
            let index = shelf.index;
            if index < shelf.carts.len() { shelf.select(index); }
        }
        self.shelf_grid.forget();
        self.shelf_list.forget();
        self.selected_title_name.clear();
        self.persist_settings();
    }

    /// A key on the grid. True when the grid took it: the D-pad moves in
    /// two dimensions, L2 and R2 jump to the previous and next letter (the
    /// carousel's Up and Down). Every other key is the carousel's.
    pub(super) fn shelf_grid_key(&mut self, code: i32, pressed: bool) -> bool {
        match (code, pressed) {
            (19..=22, true) => {
                self.shelf_grid_step(code);
                let now = self.born.elapsed().as_millis() as u64;
                self.shelf_grid.held = Some((code, now + dslot_ui::shelf_feel::REPEAT_DELAY_MS));
                true
            }
            (19..=22, false) => {
                if self.shelf_grid.held.is_some_and(|(held, _)| held == code) { self.shelf_grid.held = None; }
                true
            }
            (104 | 105, true) => {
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

    fn shelf_grid_step(&mut self, code: i32) {
        let cols = grid_layout(out_w() as f32).cols;
        let shelf = &mut self.shelves[self.active];
        let next = grid_move(shelf.index, shelf.carts.len(), cols, code);
        if next != shelf.index { shelf.select(next); }
        self.last_cart_navigation = Instant::now();
    }

    /// Every frame: a held direction steps on, the list follows the chosen
    /// cart and the chosen cart grows.
    pub(super) fn tick_shelf_grid(&mut self, dt: f32) {
        if !self.shelf_grid_on() {
            self.shelf_grid.held = None;
            return;
        }
        if self.shelf_grid.corners.is_none() { self.shelf_grid.corners = Some(self.round_corners()); }
        if let Some((code, due)) = self.shelf_grid.held {
            let now = self.born.elapsed().as_millis() as u64;
            if now >= due {
                self.shelf_grid_step(code);
                self.shelf_grid.held = Some((code, now + REPEAT_MS));
            }
        }
        let g = grid_layout(out_w() as f32);
        let (rack, shelf) = (self.active, &self.shelves[self.active]);
        let total_rows = shelf.carts.len().div_ceil(g.cols);
        let row = shelf.index / g.cols;
        let state = &mut self.shelf_grid;
        if state.placed != Some((rack, g.cols)) {
            state.placed = Some((rack, g.cols));
            state.first_row = grid_first_row(0, row, total_rows, g.rows);
            state.scroll = state.first_row as f32;
            state.grown = Some((rack, shelf.index));
            state.shrinking = None;
            state.grown_at = None;
        } else {
            state.first_row = grid_first_row(state.first_row, row, total_rows, g.rows);
            let goal = state.first_row as f32;
            state.scroll += (goal - state.scroll) * (1.0 - (-dt * 18.0).exp());
            if (goal - state.scroll).abs() < 0.002 { state.scroll = goal; }
        }
        if state.grown != Some((rack, shelf.index)) {
            state.shrinking = state.grown.filter(|(r, _)| *r == rack).map(|(_, i)| i);
            state.grown = Some((rack, shelf.index));
            state.grown_at = Some(Instant::now());
        }
    }

    /// The grid's look this frame.
    pub(super) fn shelf_grid_look(&self, hidden: bool, shake: f32) -> GridLook {
        let state = &self.shelf_grid;
        let grow = state.grown_at.map_or(1.0, |at| (at.elapsed().as_secs_f32() / GROW_S).min(1.0));
        let mut lit = menu_style::highlight();
        lit[3] = 0.3;
        GridLook {
            layout: grid_layout(out_w() as f32),
            scroll: state.scroll,
            chosen: self.shelves.get(self.active).map_or(0, |s| s.index),
            grow: dslot_ui::ease(grow),
            shrinking: state.shrinking.filter(|_| grow < 1.0),
            hidden,
            shake,
            lit,
            corners: state.corners,
        }
    }

    /// The carts the grid shows and the rows about to come: they come
    /// before the rest when faces are drawn, and are never the ones the
    /// face pool gives back.
    pub(super) fn shelf_grid_window(&self) -> Option<std::ops::Range<usize>> {
        if !self.shelf_grid_on() { return None; }
        let n = self.shelves[self.active].carts.len();
        Some(grid_window(&grid_layout(out_w() as f32), self.shelf_grid.scroll, n))
    }

    /// The carts in the rows on screen now.
    pub(super) fn shelf_grid_shown_rows(&self) -> std::ops::Range<usize> {
        let g = grid_layout(out_w() as f32);
        let n = self.shelves.get(self.active).map_or(0, |s| s.carts.len());
        let scroll = self.shelf_grid.scroll.max(0.0);
        let first = scroll.floor() as usize * g.cols;
        let end = (scroll.ceil() as usize + g.rows) * g.cols;
        first.min(n)..end.min(n)
    }

    /// Where the chosen cart is drawn: on the grid, its cell's cart; on
    /// the list, at the slot's side.
    pub(super) fn selected_cart_rect(&self) -> Option<(f32, f32, f32, f32)> {
        if self.shelf_list_active() { return self.shelf_list_cart_rect(); }
        let shelf = self.shelves.get(self.active)?;
        if !self.shelf_grid_shown() { return shelf.selected_rect(); }
        let g = grid_layout(out_w() as f32);
        let (x, y, w, h) = cell_box(&g, shelf.index, self.shelf_grid.scroll);
        shelf.cart_in_box(shelf.index, x + PAD, y + PAD, w - 2.0 * PAD, h - 2.0 * PAD, 1.0)
    }
}

/// The grid, for `look`, at `alpha` (the missing card's grey draws it a
/// second time). Carts crossing the grid's top or bottom fade as they go.
pub(super) fn draw_shelf_grid(shelf: &Shelf, look: &GridLook, alpha: f32, out: &mut Vec<Draw>) {
    let g = &look.layout;
    let n = shelf.carts.len();
    for i in grid_window(g, look.scroll, n) {
        let (x, y, w, h) = cell_box(g, i, look.scroll);
        let shown = (y + h).min(BOTTOM) - y.max(TOP);
        if shown <= 0.0 { continue; }
        let a = alpha * (shown / h).clamp(0.0, 1.0).powi(2);
        let x = x + look.shake;
        let k = if i == look.chosen {
            RESTING + (1.0 - RESTING) * look.grow
        } else if look.shrinking == Some(i) {
            1.0 - (1.0 - RESTING) * look.grow
        } else { RESTING };
        let inner = (x + PAD, y + PAD, w - 2.0 * PAD, h - 2.0 * PAD);
        if i == look.chosen {
            // A rounded frame just around the cart, coming with its growth.
            if let (Some(corners), Some((cx, cy, cw, ch))) =
                (look.corners, shelf.cart_in_box(i, inner.0, inner.1, inner.2, inner.3, k)) {
                let mut lit = look.lit;
                lit[3] *= a * look.grow;
                super::shelves_grid::panel(out, corners, [cx - FRAME, cy - FRAME, cw + 2.0 * FRAME, ch + 2.0 * FRAME],
                    FRAME + 4.0, lit, None);
            }
            if look.hidden { continue; }
        }
        shelf.draw_cart_in_box(i, inner, k, a, out);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_grid_fills_the_width_in_whole_cells() {
        for width in [480.0, 551.0, 640.0, 720.0, 853.0, 1066.0] {
            let g = grid_layout(width);
            assert!((3..=7).contains(&g.cols), "{width}: {g:?}");
            assert!(g.rows >= 2, "{width}: several rows");
            assert!((g.x + g.cols as f32 * g.cell_w - (width - SIDE)).abs() < 0.01);
            assert!((g.top + g.rows as f32 * g.cell_h - BOTTOM).abs() < 0.01);
            // Every cart has room: a cell is never much flatter or taller
            // than the carts it holds.
            assert!(g.cell_h > 0.6 * g.cell_w && g.cell_h < 1.2 * g.cell_w, "{width}: {g:?}");
        }
        assert_eq!(grid_layout(720.0).cols, 5);
        assert_eq!(grid_layout(480.0).cols, 3);
    }

    #[test]
    fn the_dpad_moves_across_and_down_and_stops_at_the_ends() {
        // 11 carts in rows of 4: 0-3, 4-7, 8-10.
        let (n, cols) = (11, 4);
        assert_eq!(grid_move(0, n, cols, 21), 0, "nothing before the first");
        assert_eq!(grid_move(0, n, cols, 19), 0, "nothing above the top row");
        assert_eq!(grid_move(3, n, cols, 22), 4, "right goes on to the next row");
        assert_eq!(grid_move(4, n, cols, 21), 3, "left goes back to the row above");
        assert_eq!(grid_move(1, n, cols, 20), 5);
        assert_eq!(grid_move(5, n, cols, 19), 1);
        // Down onto the short last row, or to its last cart.
        assert_eq!(grid_move(6, n, cols, 20), 10);
        assert_eq!(grid_move(7, n, cols, 20), 10);
        assert_eq!(grid_move(9, n, cols, 20), 9, "nothing under the last row");
        assert_eq!(grid_move(10, n, cols, 22), 10, "nothing after the last");
        // One cart, and none.
        for key in [19, 20, 21, 22] {
            assert_eq!(grid_move(0, 1, cols, key), 0);
            assert_eq!(grid_move(0, 0, cols, key), 0);
        }
        // A row exactly full: down from the row above the last stays.
        assert_eq!(grid_move(1, 8, 4, 20), 5);
        assert_eq!(grid_move(5, 8, 4, 20), 5, "already on the last row");
        // An index past the end (a shelf that shrank) comes back on it.
        assert_eq!(grid_move(40, n, cols, 0), 10);
    }

    #[test]
    fn the_list_keeps_the_chosen_row_in_the_middle_and_stops_at_its_ends() {
        // 3 rows shown out of 10.
        assert_eq!(grid_first_row(0, 0, 10, 3), 0);
        assert_eq!(grid_first_row(0, 1, 10, 3), 0);
        assert_eq!(grid_first_row(0, 2, 10, 3), 1);
        assert_eq!(grid_first_row(1, 5, 10, 3), 4);
        assert_eq!(grid_first_row(4, 4, 10, 3), 3);
        assert_eq!(grid_first_row(3, 9, 10, 3), 7, "the last rows fill the grid");
        assert_eq!(grid_first_row(9, 0, 10, 3), 0);
        // Fewer rows than shown: never scrolls.
        for row in 0..2 { assert_eq!(grid_first_row(5, row, 2, 3), 0); }
        // Two rows shown: the chosen row just stays on screen.
        assert_eq!(grid_first_row(0, 1, 10, 2), 0);
        assert_eq!(grid_first_row(0, 2, 10, 2), 1);
        assert_eq!(grid_first_row(5, 4, 10, 2), 4);
    }

    #[test]
    fn the_window_holds_the_rows_shown_and_one_each_side() {
        let g = grid_layout(720.0);
        assert_eq!(grid_window(&g, 0.0, 326), 0..(g.rows + 1) * g.cols);
        let w = grid_window(&g, 10.0, 326);
        assert_eq!(w, 9 * g.cols..(10 + g.rows + 1) * g.cols);
        // Mid-glide: the row coming in is there too.
        let w = grid_window(&g, 10.5, 326);
        assert!(w.start <= 9 * g.cols && w.end >= (11 + g.rows) * g.cols);
        assert_eq!(grid_window(&g, 64.0, 326).end, 326);
        assert_eq!(grid_window(&g, 0.0, 0), 0..0);
        assert_eq!(grid_window(&g, 0.0, 2), 0..2);
        // A modest pool covers it: never more than a few rows of faces.
        assert!(grid_window(&g, 10.5, 326).len() <= (g.rows + 3) * g.cols);
        assert!((g.rows + 3) * g.cols < CART_TEXTURE_CACHE_CAPACITY / 2);
    }

    #[test]
    fn cells_follow_the_scroll() {
        let g = grid_layout(720.0);
        assert_eq!(cell_box(&g, 0, 0.0), (g.x, g.top, g.cell_w, g.cell_h));
        let (x, y, _, _) = cell_box(&g, g.cols + 2, 1.0);
        assert!((x - (g.x + 2.0 * g.cell_w)).abs() < 0.01 && (y - g.top).abs() < 0.01);
    }
}
