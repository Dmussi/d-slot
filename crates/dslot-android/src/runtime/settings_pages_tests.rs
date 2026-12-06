//! The shelf's menu pages: what each page lists, in which order.
use super::*;

/// D-Slot has no built-in cores: Settings and Library hold only what a
/// frontend sets up.
#[test]
fn the_menus_are_a_frontend_s() {
    let labels = |rows: &[usize]| rows.iter().map(|&r| MENU_TEXT[r]).collect::<Vec<_>>();
    assert_eq!(labels(settings_rows_for(false)), ["Interface", "Artwork", "Controls", "Setup Wizard"]);
    assert_eq!(labels(settings_rows_for(true)), ["Interface", "Artwork", "Controls", "Setup Wizard", "Handheld"]);
    assert_eq!(labels(library_rows()), ["D-Slot Folder", "Choose ROM Folder", "Saves & States",
        "Emulators", "Get Apps", "RomM Server", "Refresh Library"]);
    assert_eq!(library_rows()[LIBRARY_SLOT_ROW], 149);
    // Saves & States: the Save Folder (RetroArch's saves, synced with RomM)
    // and Sync Saves with RomM.
    assert_eq!(labels(saves_rows()), ["Choose Save Folder", "Sync Saves with RomM"]);
    assert!(saves_row_toggles(1) && !saves_row_toggles(0));
}

/// Settings > Artwork (the ES-DE folder, ScreenScraper and the second
/// screen) comes right after Interface, and every page's B comes back to
/// its own row.
#[test]
fn artwork_follows_interface_in_settings() {
    assert_eq!(MENU_TEXT[ARTWORK_ROW], "Artwork");
    assert_eq!(&SETTINGS_ROWS[..2], &[81, ARTWORK_ROW]);
    assert_eq!(SETTINGS_ROWS.last(), Some(&146), "Handheld last, on the RG Rotate only");
}

/// Settings > Setup Wizard opens the wizard's windows (UI action 140) and
/// keeps Settings behind them until they send ExternalReturn.
#[test]
fn setup_wizard_waits_behind_its_windows() {
    assert_eq!(MENU_TEXT[SETUP_WIZARD_ROW], "Setup Wizard");
    assert_eq!(SETUP_WIZARD_ACTION, 140);
    assert!(settings_rows_for(false).contains(&SETUP_WIZARD_ROW));
}
