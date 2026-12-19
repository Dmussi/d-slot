//! START opens the main menu from the shelf (SELECT from the shelves
//! page), and either closes it from any of its pages back to where it was
//! opened. SELECT on a game is Open With (Diego 2026-12-18).
use super::*;

fn entries() -> Vec<RomEntry> {
    let json: Vec<String> = ["Pokemon Emerald", "Metroid Fusion", "Advance Wars"].iter().map(|n| format!(
        r#"{{"title":"{n}","platform":"GBA","uri":"content://roms/{n}.gba","code":"AXXE"}}"#)).collect();
    serde_json::from_str(&format!("[{}]", json.join(","))).unwrap()
}

fn press(engine: &mut Engine, code: i32) {
    engine.handle(Input::Key(code, true));
    engine.handle(Input::Key(code, false));
}

/// Every page SELECT closes, as reached from the menu.
fn menu_pages() -> Vec<ShelfOverlay> {
    vec![
        ShelfOverlay::Menu { row: 2 },
        ShelfOverlay::Library { row: 1 },
        ShelfOverlay::SavesStates { row: 0 },
        ShelfOverlay::Settings { row: 1 },
        ShelfOverlay::GeneralSettings { row: 2 },
        ShelfOverlay::WallpaperSettings { row: 0 },
        ShelfOverlay::ThemeSettings { row: 0 },
        ShelfOverlay::InterfaceSettings { row: 0 },
        ShelfOverlay::RotateSettings { row: 0 },
        ShelfOverlay::About { row: 0 },
        ShelfOverlay::ControlsSettings { row: 0 },
        ShelfOverlay::ControlsPort { port: 0, row: 0 },
        ShelfOverlay::Hotkeys { row: 0 },
    ]
}

#[test]
fn start_opens_and_closes_the_menu_on_the_shelf() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = Engine::new(1, Some(&entries())).unwrap();
    assert_eq!(engine.overlay, ShelfOverlay::None);
    press(&mut engine, 108);
    assert_eq!(engine.overlay, ShelfOverlay::Menu { row: 0 });
    press(&mut engine, 108);
    assert_eq!(engine.overlay, ShelfOverlay::None);
    // SELECT on a game: Open With, a window, not the menu.
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::None);
    assert!(engine.external_pending);
    engine.external_pending = false;
    // From any page of the menu, straight back to the shelf.
    for page in menu_pages() {
        press(&mut engine, 108);
        engine.overlay = page;
        press(&mut engine, 109);
        assert_eq!(engine.overlay, ShelfOverlay::None, "SELECT on {page:?}");
        // START too.
        press(&mut engine, 108);
        engine.overlay = page;
        press(&mut engine, 108);
        assert_eq!(engine.overlay, ShelfOverlay::None, "START on {page:?}");
    }
}

#[test]
fn the_menu_opened_on_the_shelves_page_closes_back_to_it() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = Engine::new(1, Some(&entries())).unwrap();
    engine.open_shelves();
    let ShelfOverlay::Shelves { rack } = engine.overlay else { panic!("{:?}", engine.overlay) };
    press(&mut engine, 109);
    assert!(matches!(engine.overlay, ShelfOverlay::Menu { .. }));
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::Shelves { rack });
    // B on the main menu, SELECT and START on every page: the shelves page.
    press(&mut engine, 109);
    press(&mut engine, 97);
    assert_eq!(engine.overlay, ShelfOverlay::Shelves { rack });
    for page in menu_pages() {
        for close in [109, 108] {
            press(&mut engine, 109);
            engine.overlay = page;
            press(&mut engine, close);
            assert_eq!(engine.overlay, ShelfOverlay::Shelves { rack }, "{close} on {page:?}");
        }
    }
    // Deeper and back up with B, then SELECT: still the shelves page.
    press(&mut engine, 109);
    engine.overlay = ShelfOverlay::Menu { row: main_menu_row(25) };
    press(&mut engine, 96);
    assert!(matches!(engine.overlay, ShelfOverlay::Settings { .. }));
    press(&mut engine, 97);
    assert!(matches!(engine.overlay, ShelfOverlay::Menu { .. }));
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::Shelves { rack });
    // B on the shelves page still goes to the shelf, and the next menu
    // opened there closes to the shelf.
    press(&mut engine, 97);
    assert_eq!(engine.overlay, ShelfOverlay::None);
    press(&mut engine, 109);
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::None);
}

#[test]
fn shelves_page_turned_off_in_the_menu_closes_to_the_shelf() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = Engine::new(1, Some(&entries())).unwrap();
    engine.open_shelves();
    press(&mut engine, 109);
    engine.settings.shelves_off = true;
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::None);
}

#[test]
fn select_keeps_its_own_job_in_cart_studio_s_pages() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = Engine::new(1, Some(&entries())).unwrap();
    // The library page: SELECT is the carts' size, as its legend says.
    engine.open_shelves();
    let ShelfOverlay::Shelves { rack } = engine.overlay else { panic!() };
    press(&mut engine, 109);
    assert!(engine.open_cart_library());
    let size = engine.settings.cart_studio_size;
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::CartLibrary);
    assert_ne!(engine.settings.cart_studio_size, size);
    // START leaves it for the screen the menu was opened from.
    press(&mut engine, 108);
    assert_eq!(engine.overlay, ShelfOverlay::Shelves { rack });
    // The editor (X on the shelf): SELECT does nothing; its changes wait.
    press(&mut engine, 97);
    assert_eq!(engine.overlay, ShelfOverlay::None);
    engine.open_cart_studio();
    assert_eq!(engine.overlay, ShelfOverlay::CartStudio);
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::CartStudio);
}

#[test]
fn select_is_captured_while_controls_listen_for_a_button() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = Engine::new(1, Some(&entries())).unwrap();
    engine.overlay = ShelfOverlay::Hotkeys { row: 1 };
    engine.controls_listen = Some(crate::controls::Listen::Hotkey {
        action: crate::controls::Action::SaveState, until: u64::MAX });
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::Hotkeys { row: 1 });
    engine.overlay = ShelfOverlay::ControlsPort { port: 0, row: 1 };
    engine.controls_listen = Some(crate::controls::Listen::Key { port: 0, button: 0, until: u64::MAX });
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::ControlsPort { port: 0, row: 1 });
}

#[test]
fn select_waits_while_a_cart_is_in_the_slot() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = Engine::new(1, Some(&entries())).unwrap();
    engine.inserted = true;
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::None);
}

#[test]
fn with_no_games_the_menu_opens_on_library() {
    let _surface = dslot_gfx::TestEgl::new();
    let mut engine = Engine::new(1, Some(&[])).unwrap();
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::Menu { row: main_menu_row(1) });
    assert_eq!(MENU_TEXT[MAIN_MENU_ROWS[main_menu_row(1)]], "Library");
    press(&mut engine, 109);
    assert_eq!(engine.overlay, ShelfOverlay::None);
}
