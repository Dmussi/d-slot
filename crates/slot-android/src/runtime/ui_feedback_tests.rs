use super::*;
use slot_store::Cart;

#[test]
fn held_menu_navigation_stops_at_edges_until_a_new_press() {
    for count in [1, 2, 6, 7, 19] {
        let mut row = 0;
        for _ in 0..(count * 3) { row = move_menu_row(row, 20, count, true); }
        assert_eq!(row, count - 1);
        assert_eq!(move_menu_row(row, 20, count, false), 0);
        for _ in 0..(count * 3) { row = move_menu_row(row, 19, count, true); }
        assert_eq!(row, 0);
        assert_eq!(move_menu_row(row, 19, count, false), count - 1);
    }
    assert_eq!(move_menu_row(0, 20, 0, true), 0);
}



#[test]
fn shoulder_buttons_page_through_menus_without_wrapping() {
    // R1 a screen down, L1 a screen up, stopping at the ends.
    assert_eq!(move_menu_row(0, 103, 19, false), 6);
    assert_eq!(move_menu_row(15, 103, 19, false), 18);
    assert_eq!(move_menu_row(18, 103, 19, true), 18);
    assert_eq!(move_menu_row(10, 102, 19, false), 4);
    assert_eq!(move_menu_row(3, 102, 19, false), 0);
    // A short page: straight to its first or last row.
    assert_eq!(move_menu_row(1, 103, 4, false), 3);
    assert_eq!(move_menu_row(2, 102, 4, false), 0);
    assert_eq!(move_menu_row(0, 103, 0, false), 0);
}

#[test]
fn updater_about_has_two_actions_in_all_statuses() {
    assert_eq!(about_primary_action(0), 19);
    assert_eq!(about_primary_action(1), 21);
    assert_eq!(about_primary_action(5), 21);
    for status in [2, 3, 4] {
        assert_eq!(about_primary_action(status), 19);
    }
    assert_eq!(move_menu_row(0, 19, 2, false), 1);
    assert_eq!(move_menu_row(1, 20, 2, false), 0);
    assert_eq!(about_row_top(), 270.0);
}

#[test]
fn ordinary_cart_scrolling_does_not_restart_name_fade() {
    // A no-name-transition title is drawn at alpha 1 immediately;
    // only a letter jump invokes slot_title_alpha().
    assert_eq!(slot_title_alpha(0), 0.0);
    assert_eq!(slot_title_alpha(2200), 1.0);
    assert!(!platform_name_running(2200));
}
#[test]
fn official_game_title_fades_after_name_and_then_remains_visible() {
    // The earlier U1 renderer incorrectly expired Game Titles after
    // 2200ms; upstream instead keeps a fully visible title at rest.
    assert_eq!(slot_title_alpha(0), 0.0);
    assert_eq!(slot_title_alpha(1399), 0.0);
    assert!((slot_title_alpha(1800) - 0.5).abs() < 0.0001);
    assert_eq!(slot_name_alpha(200), 1.0);
    assert_eq!(slot_name_alpha(1400), 1.0);
    assert!((slot_name_alpha(1800) - 0.5).abs() < 0.0001);
    assert_eq!(slot_title_alpha(2200), 1.0);
    assert_eq!(slot_title_alpha(100_000), 1.0);
}


















#[test]
fn background_library_swap_waits_for_idle_carousel() {
    assert!(may_apply_library_update(false, false));
    assert!(!may_apply_library_update(true, false));
    assert!(!may_apply_library_update(false, true));
}

#[test]
fn rebuilding_an_empty_library_keeps_selection_safe() {
    let mut shelves: Vec<Shelf> = (0..3).map(|_| Shelf::new(Vec::new())).collect();
    assert_eq!(restore_shelf_focus(&mut shelves, 0, &[]), 0);
    assert_eq!(restore_shelf_focus(&mut shelves, 2, &[None, None, None]), 2);
}

#[test]
fn fresh_avd_without_roms_has_no_selected_artwork_to_prefetch() {
    let shelves: Vec<Shelf> = (0..3).map(|_| Shelf::new(Vec::new())).collect();
    assert_eq!(selected_prefetch_entry(&shelves, 0), None);
    assert_eq!(selected_prefetch_entry(&shelves, 2), None);
    assert_eq!(selected_prefetch_entry(&shelves, 3), None);
}



#[test]
fn original_settings_menu_rows_are_on_screen_and_outside_footer() {
    for rows in [3, 5, 6, 7] {
        let top = settings_row_top(rows);
        assert!(top >= 32.0);
        assert!(top + rows as f32 * QUICK_PITCH < 427.0,
            "settings text must not overlap Slot keycap legend");
        assert_eq!(top + (rows - 1) as f32 * QUICK_PITCH,
            settings_row_top(rows) + (rows - 1) as f32 * QUICK_PITCH);
    }
}

#[test]
fn cartridge_timelines_match_upstream_seating_and_ejection() {
    assert!((EJECT_S - 0.45).abs() < 0.001);
    assert!(advance_cart(1.0, false, 0.16) < 1.0);
    assert!(advance_cart(1.0, false, EJECT_S) < 0.0001);
    assert_eq!(advance_cart(0.0, true, SEATED_AT), 1.0);
    // The original Slot lead is 97ms: sample impact should coincide
    // with the end of 450ms mechanical seating.
    assert!((SEATED_AT * INSERT_SOUND_PROGRESS + INSERT_SOUND_LEAD_S - SEATED_AT).abs() < 0.001);
    // The requested slightly later eject click must not alter mechanics.
    assert!((EJECT_S * (1.0 - EJECT_SOUND_PROGRESS) - 0.040).abs() < 0.001);
}

#[test]
fn cartridge_sound_thresholds_follow_motion_without_starting_early() {
    // Insertion click is silent at 210ms, unlike the old Android port.
    let mut seat = advance_cart(0.0, true, 0.210);
    assert!(seat < INSERT_SOUND_PROGRESS);
    let previous = seat;
    seat = advance_cart(seat, true, 0.145);
    assert!(previous < INSERT_SOUND_PROGRESS && seat >= INSERT_SOUND_PROGRESS);

    // Ejection keeps the original black hold and waits a few frames
    // of actual motion before handing off the original PCM clip.
    let mut eject = 1.0;
    for _ in 0..2 {
        eject = advance_cart(eject, false, 1.0 / 60.0);
        assert!(eject > EJECT_SOUND_PROGRESS);
    }
    eject = advance_cart(eject, false, 1.0 / 60.0);
    assert!(eject <= EJECT_SOUND_PROGRESS);
}




#[test]
fn platform_name_timing_matches_upstream_slot() {
    // Regression: a zero-alpha first frame must not cancel the animation.
    assert!(platform_name_running(0));
    assert!(platform_name_running(1));
    assert!(platform_name_running(199));
    assert!(platform_name_running(2199));
    assert!(!platform_name_running(2200));
    assert!(!platform_name_running(3500));
    assert_eq!(slot_name_alpha(0), 0.0);
    assert!(slot_name_alpha(100) > 0.0);
    // v1.7.0 SLOT_NAME_ALPHA is 1.0, not the old Android 0.4.
    assert!((slot_name_alpha(200) - 1.0).abs() < 0.001);
    assert!((slot_name_alpha(1400) - 1.0).abs() < 0.001);
    assert!(slot_name_alpha(2000) > 0.0);
    assert_eq!(slot_name_alpha(2200), 0.0);
    assert_eq!(slot_name_alpha(3500), 0.0);
    assert_eq!(Platform::Gba.name(), "Game Boy Advance");
    assert_eq!(Platform::Gb.name(), "Game Boy");
    assert_eq!(Platform::Gbc.name(), "Game Boy Color");
    for platform in Platform::ALL {
        let face = platform_name_face(platform.name());
        assert_eq!(face.h, HINT_H * slot_ui::PLATFORM_NAME_SCALE);
        // Original names must fit the Slot canvas at native scale.
        assert!(face.w > 0 && face.w < 720 * slot_ui::PLATFORM_NAME_SCALE);
        assert_eq!(face.rgba.len(), (face.w * face.h * 4) as usize);
    }
}

#[test]
fn empty_shelves_are_skipped_in_both_directions() {
    let mut shelves: Vec<Shelf> = (0..3).map(|_| Shelf::new(vec![])).collect();
    assert_eq!(next_nonempty_shelf(&shelves, 0, 1), 0);
    shelves[0].carts.push(Cart {
        platform: Platform::Gba, stem: "Test".into(), title: "Test".into(),
        code: String::new(), rom: PathBuf::new(), label: None, shell: None, battery: false,
    });
    assert_eq!(next_nonempty_shelf(&shelves, 0, 1), 0);
    assert_eq!(next_nonempty_shelf(&shelves, 0, -1), 0);
    shelves[2].carts.push(Cart {
        platform: Platform::Gbc, stem: "Color".into(), title: "Color".into(),
        code: String::new(), rom: PathBuf::new(), label: None, shell: None, battery: false,
    });
    assert_eq!(next_nonempty_shelf(&shelves, 0, 1), 2);
    assert_eq!(next_nonempty_shelf(&shelves, 0, -1), 2);
    assert_eq!(next_nonempty_shelf(&shelves, 2, 1), 0);
}


#[test]
fn the_3_0_test_shelf_is_empty_once_every_system_has_real_carts() {
    // Every 3.0 system plays its own carts since 3.0.0-lynxmini1.
    assert!(test_carts().is_empty());
    assert!(!INTERFACE_PAGE_ROWS.contains(&156), "no 3.0 Test Shelf row");
    assert_eq!(TEST_RACK, romm::ROMM_RACK + 1);
}
