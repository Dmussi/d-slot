//! A game's RetroAchievements progress, for its badge on the shelf (D-Slot,
//! Dmussi 2026-12-06). RetroAchievements.kt keeps the account's games in
//! ra-profile.json ("progress"); a library game finds its own by
//! RetroAchievements' console id and its title, by the very rules of
//! RetroAchievements.kt's normal() and progressFor(), which the LAUNCH WITH
//! window's line uses: the two must agree (RetroAchievementsTest.kt has the
//! same cases as the tests here). Pure: the runtime gives the folder.
use dslot_store::Platform;
use serde::Deserialize;
use std::path::Path;

/// One game of the account, as RetroAchievements.kt's encode() writes it.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
pub struct Game {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub console: i64,
    #[serde(default)]
    pub earned: i64,
    #[serde(default)]
    pub total: i64,
    #[serde(default)]
    pub award: String,
}

#[derive(Deserialize, Default)]
struct Kept {
    #[serde(default)]
    user: String,
    #[serde(default)]
    progress: Vec<Game>,
}

/// How far the account went in a game.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Award {
    None,
    Beaten,
    Mastered,
}

/// What the badge says: unlocked of all, and the award.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Badge {
    pub earned: u32,
    pub total: u32,
    pub award: Award,
}

impl Badge {
    /// "12/45".
    pub fn text(self) -> String {
        format!("{}/{}", self.earned, self.total)
    }
}

impl Game {
    /// RetroAchievements.kt's line(): mastered or completed, else beaten.
    pub fn award(&self) -> Award {
        if self.award == "mastered" || self.award == "completed" { Award::Mastered }
        else if self.award.starts_with("beaten") { Award::Beaten }
        else { Award::None }
    }

    /// Its badge; none for a game without achievements.
    pub fn badge(&self) -> Option<Badge> {
        if self.total <= 0 { return None; }
        let small = |n: i64| n.clamp(0, u32::MAX as i64) as u32;
        Some(Badge { earned: small(self.earned), total: small(self.total), award: self.award() })
    }
}

/// The account's games, each with its names as normal() writes them.
#[derive(Default, Clone, Debug, PartialEq)]
pub struct Progress {
    games: Vec<(Game, Vec<String>)>,
}

impl Progress {
    pub fn new(games: Vec<Game>) -> Self {
        Self { games: games.into_iter().map(|game| {
            // A set's title may name its games side by side: "A | B".
            let names = game.title.split('|').map(normal).filter(|name| !name.is_empty()).collect();
            (game, names)
        }).collect() }
    }

    pub fn is_empty(&self) -> bool {
        self.games.is_empty()
    }

    /// The account's progress in a game of the library, by RetroAchievements'
    /// console and the title: the same name, or else the only game of that
    /// console whose name starts as this one does (Pokemon Emerald for
    /// Pokemon Emerald Version). None when the account has nothing in it.
    pub fn progress_for(&self, console: Option<u32>, title: &str) -> Option<&Game> {
        let console = i64::from(console?);
        let want = normal(title);
        if want.len() < 3 { return None; }
        let games = || self.games.iter().filter(move |(game, _)| game.console == console);
        if let Some((game, _)) = games().find(|(_, names)| names.contains(&want)) { return Some(game); }
        if want.len() < 6 { return None; }
        let mut near = games().filter(|(_, names)| names.iter()
            .any(|name| name.starts_with(&want) || (name.len() >= 6 && want.starts_with(name.as_str()))));
        match (near.next(), near.next()) {
            (Some((game, _)), None) => Some(game),
            _ => None,
        }
    }

    /// A shelf's game: its system's console, its library title.
    pub fn badge_for(&self, platform: Platform, title: &str) -> Option<Badge> {
        self.progress_for(console_of(platform), title)?.badge()
    }
}

/// RetroAchievements' console id of a system, none for one it has none for
/// (Systems.kt's retroAchievementsId).
pub fn console_of(platform: Platform) -> Option<u32> {
    Some(platform.system().retroachievements).filter(|&id| id > 0)
}

/// `text` without what stands between an `open` and the next `close`
/// (a space in its place); an `open` never closed stays.
fn without(text: &str, pairs: &[(char, char)]) -> String {
    let mut out = String::with_capacity(text.len());
    let mut rest = text;
    while let Some(ch) = rest.chars().next() {
        let after = &rest[ch.len_utf8()..];
        let close = pairs.iter().find(|(open, _)| *open == ch)
            .and_then(|(_, close)| after.find(*close).map(|at| at + close.len_utf8()));
        match close {
            Some(end) => { out.push(' '); rest = &after[end..]; }
            None => { out.push(ch); rest = after; }
        }
    }
    out
}

/// A title as two lists may both write it: no region or revision in
/// brackets, no "~Hack~" mark, "Zelda, The" as "The Zelda", letters and
/// digits only (RetroAchievements.kt's normal(), rule for rule).
pub fn normal(title: &str) -> String {
    let text = without(&without(title, &[('~', '~')]), &[('(', ')'), ('[', ']')])
        .to_lowercase().replace('&', " and ");
    let mut text = text.trim().to_owned();
    // "^(.*), (the|a|an)(\b.*)$": the last ", the" that ends a word.
    let turned = text.rmatch_indices(", ").find_map(|(at, _)| {
        let rest = &text[at + 2..];
        ["the", "an", "a"].iter().find_map(|article| {
            let after = rest.strip_prefix(article)?;
            let word = after.chars().next().is_some_and(|c| c.is_alphanumeric() || c == '_');
            (!word).then(|| format!("{article} {}{after}", &text[..at]))
        })
    });
    if let Some(turned) = turned { text = turned; }
    text.chars().filter(|c| c.is_ascii_lowercase() || c.is_ascii_digit()).collect()
}

/// The account's games as the file has them now; none without an account,
/// or with a missing or broken file.
pub fn load(root: &Path) -> Progress {
    let kept: Option<Kept> = std::fs::read(root.join(crate::profile::RA_FILE)).ok()
        .and_then(|bytes| serde_json::from_slice(&bytes).ok());
    match kept {
        Some(kept) if !kept.user.trim().is_empty() => Progress::new(kept.progress),
        _ => Progress::default(),
    }
}

/// When the file last changed (0 without one), to read it again only then.
pub fn stamp(root: &Path) -> u128 {
    std::fs::metadata(root.join(crate::profile::RA_FILE)).and_then(|m| m.modified()).ok()
        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
        .map_or(0, |d| d.as_millis().max(1))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn game(id: i64, title: &str, console: i64, earned: i64, total: i64, award: &str) -> Game {
        Game { id, title: title.into(), console, earned, total, award: award.into() }
    }

    /// RetroAchievementsTest.kt's account.
    fn account() -> Progress {
        Progress::new(vec![
            game(20246, "~Hack~ Knuckles the Echidna in Sonic the Hedgehog", 1, 0, 0, ""),
            game(1, "Sonic the Hedgehog", 1, 36, 36, "mastered"),
            game(5, "Pokemon Emerald Version", 5, 14, 120, "beaten-softcore"),
        ])
    }

    // RetroAchievementsTest.kt: titlesMatchAcrossTheirSpellings.
    #[test]
    fn titles_match_across_their_spellings() {
        assert_eq!(normal("Legend of Zelda, The (USA) (Rev 1)"), "thelegendofzelda");
        assert_eq!(normal("Legend of Zelda, The - A Link to the Past [!]"), "thelegendofzeldaalinktothepast");
        assert_eq!(normal("Sonic & Knuckles"), "sonicandknuckles");
        assert_eq!(normal("~Hack~ Knuckles the Echidna in Sonic the Hedgehog"),
            "knucklestheechidnainsonicthehedgehog");
    }

    #[test]
    fn the_article_turns_only_where_the_pattern_does() {
        // "A" and "An" too; the article must end its word.
        assert_eq!(normal("Bug's Life, A"), "abugslife");
        assert_eq!(normal("American Tail, An - Fievel Goes West"), "anamericantailfievelgoeswest");
        assert_eq!(normal("Mario, Theatre"), "mariotheatre");
        assert_eq!(normal("Zelda, Another"), "zeldaanother");
        // The last one that fits, as the pattern's greedy start finds it.
        assert_eq!(normal("One, The Two, The"), "theonethetwo");
        assert_eq!(normal("One, The Two, Then"), "theonetwothen");
        // A bracket never closed stays; letters with accents go, as [^a-z0-9].
        assert_eq!(normal("Game (USA"), "gameusa");
        assert_eq!(normal("Game [a (b] c)"), "gamec");
        assert_eq!(normal("Pokémon ~Demo~ Red"), "pokmonred");
        assert_eq!(normal("  "), "");
    }

    // RetroAchievementsTest.kt: aLibraryGameFindsItsProgress.
    #[test]
    fn a_library_game_finds_its_progress() {
        let account = account();
        let id = |console, title: &str| account.progress_for(console, title).map(|game| game.id);
        assert_eq!(id(Some(1), "Sonic The Hedgehog (USA, Europe)"), Some(1));
        // A shorter name finds the only game that starts as it does.
        assert_eq!(id(Some(5), "Pokemon Emerald"), Some(5));
        // Another console's game of the same name isn't it; nor a system without achievements.
        assert_eq!(id(Some(5), "Sonic The Hedgehog"), None);
        assert_eq!(id(None, "Sonic The Hedgehog"), None);
        assert_eq!(id(Some(1), "Streets of Rage"), None);
    }

    #[test]
    fn near_names_need_length_and_only_one_game() {
        let account = Progress::new(vec![
            game(1, "Pokemon Red Version | Pokemon Blue Version", 4, 3, 40, ""),
            game(2, "Tetris", 4, 1, 10, ""),
            game(3, "Tetris DX", 6, 1, 10, ""),
            game(4, "Mega Man II", 4, 0, 20, ""),
            game(5, "Mega Man III", 4, 0, 20, ""),
            game(6, "Super", 4, 1, 5, ""),
        ]);
        let id = |console, title: &str| account.progress_for(Some(console), title).map(|game| game.id);
        // Either name of "A | B", whole or by its start.
        assert_eq!(id(4, "Pokemon Blue Version (USA, Europe)"), Some(1));
        assert_eq!(id(4, "Pokemon Red"), Some(1));
        // The library's longer name finds the account's shorter one of six letters or more.
        assert_eq!(id(4, "Tetris (World) (Rev 1)"), Some(2));
        assert_eq!(id(4, "Tetris Plus"), Some(2));
        assert_eq!(id(4, "Super Mario Land"), None);
        // Two games start so: neither. The whole name still finds its own.
        assert_eq!(id(4, "Mega Man"), None);
        assert_eq!(id(4, "Mega Man II"), Some(4));
        // Under six letters only the whole name; under three, nothing.
        assert_eq!(id(4, "Tetri"), None);
        assert_eq!(id(4, "Te"), None);
    }

    #[test]
    fn the_badge_counts_and_names_the_award() {
        let account = account();
        assert_eq!(account.badge_for(Platform::Md, "Sonic The Hedgehog (USA, Europe)"),
            Some(Badge { earned: 36, total: 36, award: Award::Mastered }));
        let emerald = account.badge_for(Platform::Gba, "Pokemon Emerald").unwrap();
        assert_eq!((emerald.text().as_str(), emerald.award), ("14/120", Award::Beaten));
        // A game the account opened that has no achievements: no badge.
        assert_eq!(game(9, "x", 1, 0, 0, "").badge(), None);
        assert_eq!(game(9, "x", 1, 3, 40, "").badge().map(|b| b.award), Some(Award::None));
        assert_eq!(game(9, "x", 1, 40, 40, "completed").award(), Award::Mastered);
        assert_eq!(game(9, "x", 1, 9, 40, "beaten-hardcore").award(), Award::Beaten);
        // The systems' ids are RetroAchievements' own (Systems.kt has the same).
        assert_eq!(console_of(Platform::Gba), Some(5));
        assert_eq!(console_of(Platform::Md), Some(1));
        assert!(Platform::ALL.iter().any(|&p| console_of(p).is_none()), "a system without achievements");
    }

    #[test]
    fn the_file_reads_as_the_account_or_as_nothing() {
        let dir = std::env::temp_dir().join(format!("dslot-achievements-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let file = dir.join(crate::profile::RA_FILE);
        let _ = std::fs::remove_file(&file);
        assert!(load(&dir).is_empty());
        assert_eq!(stamp(&dir), 0);
        // As RetroAchievements.kt's encode() writes it.
        std::fs::write(&file, r#"{"user":"xelnia","points":8317,"softcore":25,"rank":4616,"mastered":1,
            "beaten":1,"games":2,"earned":50,"recent":[],"fetched":9,"progress":[
            {"id":1,"title":"Sonic the Hedgehog","console":1,"earned":36,"total":36,"award":"mastered"},
            {"id":5,"title":"Pokemon Emerald Version","console":5,"earned":14,"total":120,"award":"beaten-softcore"}]}"#).unwrap();
        assert!(stamp(&dir) > 0);
        assert_eq!(load(&dir).badge_for(Platform::Gba, "Pokemon Emerald (USA)").map(|b| b.text()), Some("14/120".into()));
        // Signed out (no user), an older file without the list, or a broken one: nothing.
        std::fs::write(&file, r#"{"user":"","progress":[{"id":1,"title":"Sonic the Hedgehog","console":1,"earned":1,"total":2,"award":""}]}"#).unwrap();
        assert!(load(&dir).is_empty());
        std::fs::write(&file, r#"{"user":"xelnia","points":1}"#).unwrap();
        assert!(load(&dir).is_empty());
        std::fs::write(&file, "{").unwrap();
        assert!(load(&dir).is_empty());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
