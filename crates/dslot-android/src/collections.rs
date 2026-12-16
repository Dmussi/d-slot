//! Collections (Diego 2026-12-16, after CocoonFE): the player's own named
//! groups of games, a game in as many as they like, kept by portable name
//! (`library::game_key`) in collections.json. The Android side writes it
//! (CollectionsData.kt); the Collection rack (the 3.0 test shelf's old rack)
//! shows the chosen one, `shown`, or the first while none is chosen.
use serde::Deserialize;
use std::path::Path;

pub const FILE: &str = "collections.json";

#[derive(Deserialize, Default)]
struct Stored {
    #[serde(default)]
    shown: String,
    #[serde(default)]
    lists: Vec<List>,
}

#[derive(Deserialize)]
struct List {
    #[serde(default)]
    name: String,
    #[serde(default)]
    games: Vec<String>,
}

/// The collection the shelf shows: its name and its games, or None while
/// the player has none.
pub fn shown(root: &Path) -> Option<(String, Vec<String>)> {
    let bytes = std::fs::read(root.join(FILE)).ok()?;
    pick(serde_json::from_slice::<Stored>(&bytes).ok()?)
}

fn pick(stored: Stored) -> Option<(String, Vec<String>)> {
    let lists: Vec<List> = stored.lists.into_iter().filter(|l| !l.name.trim().is_empty()).collect();
    let chosen = lists.iter().position(|l| l.name.eq_ignore_ascii_case(&stored.shown)).unwrap_or(0);
    lists.into_iter().nth(chosen).map(|l| (l.name, l.games))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_chosen_collection_or_the_first() {
        let dir = tempfile::tempdir().unwrap();
        assert_eq!(shown(dir.path()), None);
        std::fs::write(dir.path().join(FILE), r#"{"shown":"couch","lists":[
            {"name":"RPGs","games":["gba/Golden Sun.gba"]},
            {"name":"Couch","games":["gba/Mario Kart.gba","gb/Tetris.gb"]}]}"#).unwrap();
        assert_eq!(shown(dir.path()), Some(("Couch".into(), vec!["gba/Mario Kart.gba".into(), "gb/Tetris.gb".into()])));
        std::fs::write(dir.path().join(FILE), r#"{"shown":"gone","lists":[{"name":"RPGs","games":[]}]}"#).unwrap();
        assert_eq!(shown(dir.path()), Some(("RPGs".into(), vec![])));
        std::fs::write(dir.path().join(FILE), r#"{"lists":[]}"#).unwrap();
        assert_eq!(shown(dir.path()), None);
    }
}
