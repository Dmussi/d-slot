//! Shelf View's Grid on a whole engine: its keys, its selection shared with
//! the carousel, the second screen's line and the Interface row.
use super::*;
use crate::settings::ShelfView;

/// `gba` GBA games and one NES game, named A000, A001..., four to a
/// letter up to Z.
fn engine_with(gba: usize) -> Engine {
    let mut json: Vec<String> = (0..gba).map(|i| {
        let title = format!("{}{i:03}", (b'A' + (i / 4).min(25) as u8) as char);
        format!(r#"{{"title":"{title}","platform":"GBA","uri":"content://roms/{title}.gba","code":"AXXE"}}"#)
    }).collect();
    json.push(r#"{"title":"Zelda","platform":"NES","uri":"content://roms/Zelda.nes"}"#.into());
    let entries: Vec<RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
    let mut engine = Engine::new(1, Some(&entries)).unwrap();
    engine.active = Platform::Gba as usize;
    engine.shelves[engine.active].select(0);
    engine
}

fn press(engine: &mut Engine, code: i32) {
    engine.handle(Input::Key(code, true));
    engine.handle(Input::Key(code, false));
}

fn index(engine: &Engine) -> usize { engine.shelves[engine.active].index }

fn grid(engine: &mut Engine) {
    engine.settings.shelf_view = ShelfView::Grid;
    engine.tick_shelf_grid(1.0 / 60.0);
}

#[test]
fn the_dpad_walks_the_grid_and_stops_at_its_edges() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = engine_with(23);
    grid(&mut engine);
    assert!(engine.shelf_grid_on());
    let cols = shelf_grid::grid_layout(out_w() as f32).cols;
    press(&mut engine, 21);
    assert_eq!(index(&engine), 0, "nothing before the first game");
    press(&mut engine, 19);
    assert_eq!(index(&engine), 0, "nothing above the top row");
    press(&mut engine, 22);
    assert_eq!(index(&engine), 1);
    press(&mut engine, 20);
    assert_eq!(index(&engine), 1 + cols);
    press(&mut engine, 19);
    assert_eq!(index(&engine), 1);
    // Down to the bottom: the short last row's last game, then no further.
    for _ in 0..20 { press(&mut engine, 20); }
    let last_row_start = (22 / cols) * cols;
    assert!(index(&engine) >= last_row_start && index(&engine) <= 22, "{}", index(&engine));
    engine.shelves[engine.active].select(last_row_start - 1);
    press(&mut engine, 20);
    assert_eq!(index(&engine), 22.min(last_row_start - 1 + cols));
    press(&mut engine, 22);
    assert_eq!(index(&engine), 22, "nothing after the last game");
    // Never the carousel's own movement: it stays settled on the game.
    let shelf = &engine.shelves[engine.active];
    assert!(!shelf.is_scrolling());
    assert_eq!(shelf.scroll, shelf.index as f32);
}

#[test]
fn a_held_direction_steps_on_after_the_delay() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = engine_with(23);
    grid(&mut engine);
    engine.handle(Input::Key(22, true));
    assert_eq!(index(&engine), 1);
    engine.tick_shelf_grid(1.0 / 60.0);
    assert_eq!(index(&engine), 1, "not before the carousel's delay");
    std::thread::sleep(std::time::Duration::from_millis(dslot_ui::shelf_feel::REPEAT_DELAY_MS + 30));
    engine.tick_shelf_grid(1.0 / 60.0);
    assert_eq!(index(&engine), 2);
    engine.handle(Input::Key(22, false));
    std::thread::sleep(std::time::Duration::from_millis(300));
    engine.tick_shelf_grid(1.0 / 60.0);
    assert_eq!(index(&engine), 2, "let go: no more steps");
}

#[test]
fn one_game_and_an_empty_shelf() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = engine_with(3);
    engine.settings.shelf_view = ShelfView::Grid;
    // One game: every direction stays on it.
    engine.active = Platform::Nes as usize;
    assert!(engine.shelf_grid_on());
    for key in [19, 20, 21, 22] {
        press(&mut engine, key);
        assert_eq!(index(&engine), 0);
        assert_eq!(engine.active, Platform::Nes as usize);
    }
    // An empty shelf is the carousel's, as before: no grid, A refused.
    engine.active = Platform::Snes as usize;
    assert!(engine.shelves[engine.active].carts.is_empty());
    assert!(!engine.shelf_grid_on());
    assert_eq!(engine.shelf_grid_window(), None);
    press(&mut engine, 96);
    assert!(!engine.inserted && engine.refusal.is_some());
}

#[test]
fn switching_view_keeps_the_game() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = engine_with(23);
    grid(&mut engine);
    press(&mut engine, 20);
    press(&mut engine, 22);
    let chosen = index(&engine);
    assert!(chosen > 1);
    // R3: the list, on the same game, its keys the list's.
    press(&mut engine, 107);
    assert_eq!(engine.settings.shelf_view, ShelfView::List);
    assert!(engine.shelf_list_on() && !engine.shelf_grid_on());
    assert_eq!(index(&engine), chosen);
    // R3 again: Cover Flow, then the carousel, on the same game, settled there.
    press(&mut engine, 107);
    assert_eq!(engine.settings.shelf_view, ShelfView::CoverFlow);
    assert_eq!(index(&engine), chosen);
    press(&mut engine, 107);
    assert_eq!(engine.settings.shelf_view, ShelfView::Carousel);
    assert!(!engine.shelf_grid_on());
    assert_eq!(index(&engine), chosen);
    let shelf = &engine.shelves[engine.active];
    assert_eq!(shelf.scroll, chosen as f32);
    // The carousel's own keys are back: Right is the next game.
    engine.handle(Input::Key(22, true));
    engine.handle(Input::Key(22, false));
    assert_eq!(index(&engine), chosen + 1);
    // And the grid again, on that game, its row on screen.
    press(&mut engine, 107);
    assert_eq!(engine.settings.shelf_view, ShelfView::Grid);
    engine.tick_shelf_grid(1.0 / 60.0);
    assert_eq!(index(&engine), chosen + 1);
    assert!(engine.shelf_grid_shown_rows().contains(&(chosen + 1)));
    // Settings > Interface > Shelf View does the same.
    let row = INTERFACE_PAGE_ROWS.iter().position(|&r| r == SHELF_VIEW_ROW).unwrap();
    engine.overlay = ShelfOverlay::GeneralSettings { row };
    press(&mut engine, 96);
    assert_eq!(engine.settings.shelf_view, ShelfView::List);
    press(&mut engine, 22);
    assert_eq!(engine.settings.shelf_view, ShelfView::CoverFlow);
    press(&mut engine, 22);
    assert_eq!(engine.settings.shelf_view, ShelfView::Carousel);
    assert_eq!(index(&engine), chosen + 1);
}

#[test]
fn the_grid_follows_the_chosen_game_down_a_long_shelf() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = engine_with(326);
    grid(&mut engine);
    let g = shelf_grid::grid_layout(out_w() as f32);
    for _ in 0..40 { press(&mut engine, 20); }
    for _ in 0..120 { engine.tick_shelf_grid(1.0 / 60.0); }
    let chosen = index(&engine);
    assert!(chosen > 30 * g.cols);
    assert!(engine.shelf_grid_shown_rows().contains(&chosen));
    let window = engine.shelf_grid_window().unwrap();
    assert!(window.contains(&chosen) && window.len() <= (g.rows + 3) * g.cols);
    // Its cell is inside the grid's room: the chosen cart is whole.
    let (_, y, _, h) = engine.selected_cart_rect().unwrap();
    assert!(y >= 30.0 && y + h <= 381.0, "{y} {h}");
}

#[test]
fn the_carousel_s_other_keys_work_on_the_grid() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = engine_with(23);
    grid(&mut engine);
    press(&mut engine, 20);
    let chosen = index(&engine);
    let uri = engine.shelves[engine.active].carts[chosen].rom.to_string_lossy().into_owned();
    // L2 / R2: the next and previous letter (four games a letter).
    press(&mut engine, 105);
    assert_eq!(index(&engine), (chosen / 4 + 1) * 4);
    press(&mut engine, 104);
    assert_eq!(index(&engine), (chosen / 4) * 4);
    assert!(engine.triggers.hold.is_none(), "no delete on the grid");
    engine.shelves[engine.active].select(chosen);
    // SELECT: Open With for the chosen game (Diego 2026-12-18).
    press(&mut engine, 109);
    assert!(engine.external_pending);
    engine.external_pending = false;
    // START: the menu, and back.
    press(&mut engine, 108);
    assert!(matches!(engine.overlay, ShelfOverlay::Menu { .. }));
    press(&mut engine, 108);
    assert_eq!(engine.overlay, ShelfOverlay::None);
    // R1: the next system, on the grid too.
    press(&mut engine, 103);
    assert_eq!(engine.active, Platform::Nes as usize);
    assert!(engine.shelf_grid_on());
    press(&mut engine, 102);
    assert_eq!(engine.active, Platform::Gba as usize);
    assert_eq!(index(&engine), chosen, "each shelf keeps its game");
    // A: the chosen game goes in, from the carousel, which takes over.
    press(&mut engine, 96);
    assert!(engine.inserted);
    assert_eq!(engine.requested_uri.as_deref(), Some(uri.as_str()));
    assert!(!engine.shelf_grid_on());
    // B takes it out: the grid again.
    press(&mut engine, 97);
    assert!(!engine.inserted);
}

#[test]
fn favorites_and_recents_use_the_grid() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = engine_with(9);
    grid(&mut engine);
    let picked: Vec<_> = engine.shelves[Platform::Gba as usize].carts[..5].to_vec();
    engine.shelves[FAVORITES_RACK].update_carts(picked.clone());
    engine.shelves[RECENTS_RACK].update_carts(picked);
    for rack in [FAVORITES_RACK, RECENTS_RACK] {
        engine.active = rack;
        engine.shelves[rack].select(0);
        assert!(engine.shelf_grid_on());
        press(&mut engine, 22);
        assert_eq!(index(&engine), 1);
    }
}

#[test]
fn the_second_screen_shows_the_grid_s_game() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = engine_with(12);
    grid(&mut engine);
    press(&mut engine, 20);
    press(&mut engine, 22);
    let cart = &engine.shelves[engine.active].carts[index(&engine)];
    let expected = selected_cart_line(cart.platform.name(), cart.navigation_title(),
        &cart.rom.to_string_lossy(), cart.platform.dir_name());
    assert_eq!(engine.selected_export(), Some(expected.clone()));
    assert_eq!(expected.split('\t').count(), 4);
    // Drawn, the export is that line (other tests' engines share it, so
    // the frame's own value is read back right away).
    engine.draw(0);
    assert_eq!(engine.selected_export(), Some(expected));
}

#[test]
fn the_carousel_is_unchanged_with_carousel_chosen() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = engine_with(23);
    assert_eq!(engine.settings.shelf_view, ShelfView::Carousel);
    assert!(!engine.shelf_grid_on());
    // Down is the next letter on the carousel, Right the next game.
    engine.handle(Input::Key(20, true));
    engine.handle(Input::Key(20, false));
    assert_eq!(index(&engine), 4);
    engine.handle(Input::Key(22, true));
    engine.handle(Input::Key(22, false));
    assert_eq!(index(&engine), 5);
    // Interface lists Shelf View with its value, Carousel.
    assert_eq!(MENU_TEXT[SHELF_VIEW_ROW], "Shelf View");
    assert_eq!(SETTING_VALUE_NAMES[setting_face(SHELF_VIEW_KEY, &engine.settings).unwrap()], "CAROUSEL");
    engine.settings.shelf_view = ShelfView::Grid;
    assert_eq!(SETTING_VALUE_NAMES[setting_face(SHELF_VIEW_KEY, &engine.settings).unwrap()], "GRID");
    assert_eq!(INTERFACE_PAGE_ROWS[INTERFACE_STATUS_ROW], 58, "Status Bar's B comes back to its row");
    assert_eq!(SETTINGS_ROWS[0], 85, "Theme leads Settings, where its B comes back");
    assert_eq!(THEME_ROWS[THEME_OPTIONS_ROW], WALLPAPER_OPTIONS_ROW, "Wallpaper Options' B comes back to its row");
}
