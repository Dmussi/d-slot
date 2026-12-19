use super::*;

/// $SCRATCH_GLASS (design check, Diego 2026-12-18): the menus in liquid
/// glass, on the panel in $SCRATCH_PANEL: <theme>_<page>.png.
#[test]
fn render_glass_menus() {
    let Ok(dir) = std::env::var("SCRATCH_GLASS") else { return };
    let dir = std::path::PathBuf::from(dir);
    std::fs::create_dir_all(&dir).unwrap();
    if let Some((w, h)) = std::env::var("SCRATCH_PANEL").ok().as_deref()
        .and_then(|size| size.split_once('x'))
        .and_then(|(w, h)| Some((w.parse::<u64>().ok()?, h.parse::<u64>().ok()?))) {
        PANEL_SIZE.store(w << 32 | h, Ordering::Release);
    }
    let json: Vec<String> = (0..6).map(|n|
        format!(r#"{{"title":"Pokemon Emerald {n}","filename":"Pokemon Emerald {n}.gba","platform":"GBA","uri":"content://roms/{n}.gba"}}"#))
        .collect();
    let entries: Vec<RomEntry> = serde_json::from_str(&format!("[{}]", json.join(","))).unwrap();
    let _surface = dslot_gfx::TestEgl::new();
    menu_style::set_palette(None);
    menu_style::set_oled(false);
    let mut engine = Engine::new(1, Some(&entries)).unwrap();
    use crate::settings::{Appearance, WallpaperPick};
    let shoot = |engine: &mut Engine, name: String| {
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
    for (theme, appearance, wallpaper) in [("dark", Appearance::Dark, WallpaperPick::Default),
        ("light", Appearance::Light, WallpaperPick::Default),
        ("stripes", Appearance::Dark, WallpaperPick::AccentStripes)] {
        engine.settings.appearance = appearance;
        engine.settings.wallpaper = wallpaper;
        engine.active = Platform::Gba as usize;
        engine.cycle_appearance(true);
        engine.cycle_appearance(false);
        engine.reload_wallpaper(None);
        for (page, overlay) in [
            ("menu", ShelfOverlay::Menu { row: 2 }),
            ("settings", ShelfOverlay::Settings { row: 1 }),
            ("theme", ShelfOverlay::ThemeSettings { row: 0 }),
            ("port", ShelfOverlay::ControlsPort { port: 0, row: 9 }),
        ] {
            engine.overlay = overlay;
            engine.menu_opened = std::time::Instant::now() - std::time::Duration::from_secs(1);
            shoot(&mut engine, format!("{theme}_{page}.png"));
        }
    }
}
