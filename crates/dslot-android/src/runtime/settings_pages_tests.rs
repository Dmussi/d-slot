//! The shelf's menu pages: what each page lists, in which order.
use super::*;

/// D-Slot has no built-in cores: Settings and Library hold only what a
/// frontend sets up.
#[test]
fn the_menus_are_a_frontend_s() {
    let labels = |rows: &[usize]| rows.iter().map(|&r| MENU_TEXT[r]).collect::<Vec<_>>();
    assert_eq!(labels(settings_rows_for(false)),
        ["Theme", "Home Screen", "Artwork", "Controls", "About", "Run Setup Again"]);
    assert_eq!(labels(settings_rows_for(true)),
        ["Theme", "Home Screen", "Artwork", "Controls", "About", "Run Setup Again", "Handheld"]);
    // Six rows: the page never scrolls. Emulators and Get Apps lead Apps.
    assert_eq!(labels(library_rows()), ["D-Slot Folder", "ROM Folder", "Saves & States",
        "RomM Server", "Cart Studio", "Refresh Library"]);
    // The main menu fits its six rows too.
    assert_eq!(labels(&MAIN_MENU_ROWS), ["Search", "Collections", "Library", "Apps", "Settings", "Quick Settings"]);
    assert_eq!(library_rows()[LIBRARY_SLOT_ROW], 149);
    // Saves & States: the Save Folder (RetroArch's saves, synced with RomM)
    // and Sync Saves with RomM.
    assert_eq!(labels(saves_rows()), ["Save Folder", "Sync Saves with RomM"]);
    assert!(saves_row_toggles(1) && !saves_row_toggles(0));
}

/// Settings > Artwork (the ES-DE folder, ScreenScraper and the second
/// screen) comes right after Theme and Interface, and every page's B comes
/// back to its own row.
#[test]
fn artwork_follows_interface_in_settings() {
    assert_eq!(MENU_TEXT[ARTWORK_ROW], "Artwork");
    assert_eq!(&SETTINGS_ROWS[..3], &[85, 81, ARTWORK_ROW]);
    assert_eq!(SETTINGS_ROWS.last(), Some(&146), "Handheld last, on the RG Rotate only");
}

/// Settings > Setup Wizard opens the wizard's windows (UI action 140) and
/// keeps Settings behind them until they send ExternalReturn.
#[test]
fn setup_wizard_waits_behind_its_windows() {
    assert_eq!(MENU_TEXT[SETUP_WIZARD_ROW], "Run Setup Again");
    assert_eq!(SETUP_WIZARD_ACTION, 140);
    assert!(settings_rows_for(false).contains(&SETUP_WIZARD_ROW));
}
