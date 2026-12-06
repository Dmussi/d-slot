use super::*;

/// $SCRATCH_ACCENT_BAR (design check): the main shelf with the slot bar in
/// the wallpaper's accent, for a few accents, tones and themes, on the panel
/// in $SCRATCH_PANEL: <theme>_<system>_<accent>_<tone>.png, and
/// <theme>_<system>_theme-bar.png with Bar Colour: Theme.
#[test]
fn render_accent_bar() {
    let Ok(dir) = std::env::var("SCRATCH_ACCENT_BAR") else { return };
    let dir = std::path::PathBuf::from(dir);
    std::fs::create_dir_all(&dir).unwrap();
    if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
        .and_then(|size| size.split_once('x'))
        .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
        PANEL_SIZE.store(w << 32 | h, Ordering::Release);
    }
    let games = [("GBA", "gba", "Pokemon Emerald"), ("MD", "md", "Sonic The Hedgehog")];
    let json: Vec<String> = games.iter().enumerate().flat_map(|(i, (system, ext, title))| (0..4).map(move |n|
        format!(r#"{{"title":"{title} {n}","filename":"{title} {n}.{ext}","platform":"{system}","uri":"content://roms/{i}{n}.{ext}"}}"#)))
        .collect();
    let entries: Vec<RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
    let _surface = dslot_gfx::TestEgl::new();
    menu_style::set_palette(None);
    menu_style::set_oled(false);
    let mut engine = Engine::new(1, Some(&entries)).unwrap();
    engine.settings.show_titles = true;
    engine.settings.clock_on_top = false;
    // The clock and the battery, on the bar in its ink.
    *SYSTEM_STATUS.lock().unwrap() = SystemStatus { clock: "21:42".into(), date: "Sat 14 Nov".into(),
        battery: Some(Battery { percent: 80, charge: Charge::Discharging }) };
    SYSTEM_STATUS_REV.fetch_add(1, Ordering::Release);
    use crate::settings::{Appearance, WallpaperPick};
    let mut shoot = |engine: &mut Engine, name: String| {
        engine.reload_wallpaper(None);
        for _ in 0..30 {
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
    for (theme, appearance) in [("dark", Appearance::Dark), ("light", Appearance::Light),
        ("original", Appearance::Original)] {
        for on in [Platform::Gba, Platform::Md] {
            let system = on.system().dir;
            engine.settings.appearance = appearance;
            engine.settings.wallpaper = WallpaperPick::Default;
            engine.active = on as usize;
            engine.cycle_appearance(true);
            engine.cycle_appearance(false);
            for accent in [1u8, 7, 9] {
                for tone in 0..3u8 {
                    dslot_ui::set_mosaic_style(dslot_ui::MosaicStyle { drawing: 3, accent, tone, theme_bar: false });
                    let bar = engine.accent_bar().expect("the mosaic's bar takes the accent");
                    assert_eq!(engine.footer_dark_ink(), dslot_ui::bar_takes_dark_ink(bar));
                    shoot(&mut engine, format!("{theme}_{system}_{}_{tone}.png",
                        dslot_ui::ACCENTS[usize::from(accent) - 1].0.to_lowercase()));
                }
            }
            // Bar Colour: Theme, and no wallpaper: the theme's own bar.
            dslot_ui::set_mosaic_style(dslot_ui::MosaicStyle { drawing: 3, accent: 1, tone: 0, theme_bar: true });
            assert!(engine.accent_bar().is_none());
            shoot(&mut engine, format!("{theme}_{system}_theme-bar.png"));
            dslot_ui::set_mosaic_style(dslot_ui::MosaicStyle { drawing: 3, accent: 1, tone: 0, theme_bar: false });
            engine.settings.wallpaper = WallpaperPick::None;
            assert!(engine.accent_bar().is_none());
        }
    }
    dslot_ui::set_mosaic_style(dslot_ui::MosaicStyle::default());
}
