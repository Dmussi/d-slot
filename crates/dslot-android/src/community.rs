//! The systems page's COMMUNITY tab's words (D-Slot, Dmussi 2026-12-09):
//! this month's GotX picks, the Retro Handhelds Discord's game club, as
//! tools/gotx/fetch.py writes them (Community.kt downloads the file into
//! D-Slot's folder), each found in the player's library when it is there.
//! Pure: the runtime gives the folder and the library.
use dslot_store::Platform;
use serde::Deserialize;
use std::path::Path;

pub const GOTX_FILE: &str = "gotx.json";

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
pub struct Pick {
    /// GotM, GotQ or GotW.
    #[serde(default)]
    pub kind: String,
    /// The month's release-date range ("Pre-1996"), when it has one.
    #[serde(default)]
    pub label: String,
    #[serde(default)]
    pub title: String,
    /// As the post names them: "SNES", "PlayStation", "DS".
    #[serde(default)]
    pub consoles: Vec<String>,
}

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
pub struct Gotx {
    #[serde(default)]
    pub source: String,
    /// "2026-12".
    #[serde(default)]
    pub month: String,
    #[serde(default)]
    pub headline: String,
    #[serde(default)]
    pub article: String,
    #[serde(default)]
    pub discord: String,
    #[serde(default)]
    pub picks: Vec<Pick>,
}

/// The picks as last downloaded; none without the file, or with a broken
/// or empty one.
pub fn load(root: &Path) -> Option<Gotx> {
    let gotx: Gotx = serde_json::from_slice(&std::fs::read(root.join(GOTX_FILE)).ok()?).ok()?;
    (!gotx.picks.is_empty()).then_some(gotx)
}

/// When the file last changed (0 without one), to read it again only then.
pub fn stamp(root: &Path) -> u128 {
    std::fs::metadata(root.join(GOTX_FILE)).and_then(|m| m.modified()).ok()
        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
        .map_or(0, |d| d.as_millis().max(1))
}

/// "2026-12" as "December 2026".
pub fn month_words(month: &str) -> String {
    const NAMES: [&str; 12] = ["January", "February", "March", "April", "May", "June", "July",
        "August", "September", "October", "November", "December"];
    let mut parts = month.split('-');
    match (parts.next().and_then(|y| y.parse::<u32>().ok()), parts.next().and_then(|m| m.parse::<usize>().ok())) {
        (Some(year), Some(m)) if (1..=12).contains(&m) => format!("{} {year}", NAMES[m - 1]),
        _ => String::new(),
    }
}

/// "GotM" and "Pre-1996" as "GAME OF THE MONTH · PRE-1996".
pub fn kind_words(pick: &Pick) -> String {
    let kind = match pick.kind.as_str() {
        "GotM" => "GAME OF THE MONTH",
        "GotQ" => "GAME OF THE QUARTER",
        "GotW" => "GAME OF THE WEEK",
        other => other,
    };
    if pick.label.trim().is_empty() { kind.to_owned() } else { format!("{kind} \u{b7} {}", pick.label.trim().to_uppercase()) }
}

/// The shelves a console's name stands for; none for one D-Slot has no
/// shelf for (PC, PS4, a newer Switch's name...).
pub fn platforms_of(console: &str) -> &'static [Platform] {
    let name: String = console.chars().filter(|c| c.is_ascii_alphanumeric()).collect::<String>().to_ascii_lowercase();
    match name.as_str() {
        "gb" | "gameboy" | "dmg" => &[Platform::Gb],
        "gbc" | "gameboycolor" | "gameboycolour" => &[Platform::Gbc],
        "gba" | "gameboyadvance" => &[Platform::Gba],
        "nes" | "famicom" | "nintendoentertainmentsystem" => &[Platform::Nes],
        "snes" | "superfamicom" | "supernintendo" | "sfc" => &[Platform::Snes],
        "genesis" | "megadrive" | "md" | "segagenesis" | "segamegadrive" => &[Platform::Md],
        "sms" | "mastersystem" | "segamastersystem" => &[Platform::Sms],
        "gg" | "gamegear" | "segagamegear" => &[Platform::Gg],
        "n64" | "nintendo64" => &[Platform::N64],
        "ds" | "nds" | "nintendods" | "dsi" => &[Platform::Nds],
        "3ds" | "n3ds" | "nintendo3ds" => &[Platform::N3ds],
        "ps1" | "psx" | "psone" | "playstation" | "playstation1" => &[Platform::Psx],
        "ps2" | "playstation2" => &[Platform::Ps2],
        "psp" | "playstationportable" => &[Platform::Psp],
        "dreamcast" | "dc" | "segadreamcast" => &[Platform::Dc],
        "gamecube" | "gc" | "ngc" | "nintendogamecube" => &[Platform::Gc],
        "wii" | "nintendowii" => &[Platform::Wii],
        "switch" | "nintendoswitch" | "ns" => &[Platform::Switch],
        "pce" | "pcengine" | "turbografx16" | "turbografx" | "tg16" | "supergrafx" => &[Platform::Pce],
        "neogeo" | "neogeoaes" | "neogeomvs" | "aes" | "mvs" => &[Platform::NeoGeo],
        "ngp" | "ngpc" | "neogeopocket" | "neogeopocketcolor" => &[Platform::Ngp],
        "ws" | "wsc" | "wonderswan" | "wonderswancolor" => &[Platform::Ws],
        "lynx" | "atarilynx" => &[Platform::Lynx],
        "pico8" => &[Platform::Pico8],
        _ => &[],
    }
}

/// A title with its Roman numbers as digits ("Wario Land II" and "Wario
/// Land 2" are one game), then as achievements::normal writes it.
fn key(title: &str) -> String {
    let words: Vec<String> = title.split_whitespace().map(|word| {
        let bare = word.trim_matches(|c: char| !c.is_alphanumeric());
        let digit = match bare {
            "II" => Some("2"), "III" => Some("3"), "IV" => Some("4"), "VI" => Some("6"),
            "VII" => Some("7"), "VIII" => Some("8"), "IX" => Some("9"),
            _ => None,
        };
        digit.map_or_else(|| word.to_owned(), |d| word.replace(bare, d))
    }).collect();
    crate::achievements::normal(&words.join(" "))
}

/// Where `pick` is in a library of (shelf, index on it, title): on one of
/// its consoles' shelves (any shelf when none of its consoles has one), by
/// its title written the same way, else the only game whose title starts
/// as the pick's does or the other way round.
pub fn find(pick: &Pick, library: &[(Platform, usize, String)]) -> Option<(Platform, usize)> {
    let want = key(&pick.title);
    if want.len() < 3 { return None; }
    let shelves: Vec<Platform> = pick.consoles.iter().flat_map(|c| platforms_of(c).iter().copied()).collect();
    let on_shelf = |p: Platform| shelves.is_empty() || shelves.contains(&p);
    let games: Vec<(Platform, usize, String)> = library.iter().filter(|(p, _, _)| on_shelf(*p))
        .map(|(p, i, t)| (*p, *i, key(t))).collect();
    if let Some((p, i, _)) = games.iter().find(|(_, _, t)| *t == want) { return Some((*p, *i)); }
    if want.len() < 6 { return None; }
    let mut near = games.iter().filter(|(_, _, t)| t.starts_with(&want) || (t.len() >= 6 && want.starts_with(t.as_str())));
    match (near.next(), near.next()) {
        (Some((p, i, _)), None) => Some((*p, *i)),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pick(kind: &str, label: &str, title: &str, consoles: &[&str]) -> Pick {
        Pick { kind: kind.into(), label: label.into(), title: title.into(),
            consoles: consoles.iter().map(|c| c.to_string()).collect() }
    }

    fn library() -> Vec<(Platform, usize, String)> {
        vec![
            (Platform::Snes, 0, "Secret of Mana (USA)".into()),
            (Platform::Gbc, 3, "Wario Land 2 (USA, Europe) (SGB Enhanced)".into()),
            (Platform::Nds, 7, "Castlevania - Portrait of Ruin (USA)".into()),
            (Platform::Psx, 2, "Xenogears (USA) (Disc 1)".into()),
            (Platform::Gb, 1, "Wario Land - Super Mario Land 3 (World)".into()),
            (Platform::Nes, 4, "RoboCop (USA)".into()),
            (Platform::Nes, 5, "RoboCop 2 (USA)".into()),
        ]
    }

    #[test]
    fn this_months_picks_are_found_in_the_library() {
        let lib = library();
        assert_eq!(find(&pick("GotM", "Pre-1996", "Secret of Mana", &["SNES", "Switch", "PS4"]), &lib), Some((Platform::Snes, 0)));
        // "II" and "2" are one number; "Castlevania:" and "Castlevania -" one title.
        assert_eq!(find(&pick("GotM", "1996-2001", "Wario Land II", &["GBC"]), &lib), Some((Platform::Gbc, 3)));
        assert_eq!(find(&pick("GotM", "", "Castlevania: Portrait of Ruin", &["DS", "Switch", "PC"]), &lib), Some((Platform::Nds, 7)));
        assert_eq!(find(&pick("GotQ", "", "Xenogears", &["PlayStation"]), &lib), Some((Platform::Psx, 2)));
    }

    #[test]
    fn a_pick_is_not_another_game_or_another_consoles() {
        let lib = library();
        // On a console D-Slot has no shelf for: not the SNES game of that name.
        assert_eq!(find(&pick("GotM", "", "Secret of Mana", &["PS4"]), &lib), Some((Platform::Snes, 0)),
            "with no shelf for any of its consoles, any shelf will do");
        assert_eq!(find(&pick("GotM", "", "Secret of Mana", &["GBA"]), &lib), None);
        // Two games start as "RoboCop": the exact one, never a guess.
        assert_eq!(find(&pick("GotW", "", "RoboCop", &[]), &lib), Some((Platform::Nes, 4)));
        assert_eq!(find(&pick("GotW", "", "RoboCo", &[]), &lib), None);
        assert_eq!(find(&pick("GotM", "", "Chrono Trigger", &["SNES"]), &lib), None);
        assert_eq!(find(&pick("GotM", "", "", &["SNES"]), &lib), None);
    }

    #[test]
    fn words_for_the_page() {
        assert_eq!(month_words("2026-12"), "December 2026");
        assert_eq!(month_words("2026-13"), "");
        assert_eq!(month_words(""), "");
        assert_eq!(kind_words(&pick("GotM", "Pre-1996", "x", &[])), "GAME OF THE MONTH \u{b7} PRE-1996");
        assert_eq!(kind_words(&pick("GotQ", "", "x", &[])), "GAME OF THE QUARTER");
        assert_eq!(platforms_of("PlayStation"), &[Platform::Psx]);
        assert_eq!(platforms_of("Mega Drive"), &[Platform::Md]);
        assert_eq!(platforms_of("PC"), &[] as &[Platform]);
    }

    #[test]
    fn the_file_reads_as_the_fetcher_writes_it() {
        let dir = std::env::temp_dir().join(format!("dslot-gotx-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        assert_eq!(load(&dir), None);
        assert_eq!(stamp(&dir), 0);
        std::fs::write(dir.join(GOTX_FILE), r#"{"source":"Retro Handhelds Discord · GotX","month":"2026-12",
            "headline":"Everything You Wished For (and More!)","article":"https://retrohandhelds.gg/x/",
            "discord":"https://discord.gg/retrohandhelds","picks":[{"kind":"GotM","label":"Pre-1996",
            "title":"Secret of Mana","consoles":["SNES","Switch","PS4"]}],"extra":1}"#).unwrap();
        let gotx = load(&dir).unwrap();
        assert_eq!((gotx.month.as_str(), gotx.picks.len(), gotx.picks[0].consoles.len()), ("2026-12", 1, 3));
        assert_ne!(stamp(&dir), 0);
        std::fs::write(dir.join(GOTX_FILE), r#"{"picks":[]}"#).unwrap();
        assert_eq!(load(&dir), None, "no picks is no GotX");
        let _ = std::fs::remove_dir_all(&dir);
    }
}
