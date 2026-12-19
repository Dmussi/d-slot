//! The profile page's words (D-Slot, Dmussi 2026-12-06): who plays here,
//! what they played and for how long, where each game stands in their
//! backlog, and their RetroAchievements account. Every number comes from
//! small JSON files in D-Slot's own folder, written by the Android side:
//! PlayStats.kt's play-stats.json, PlayDays.kt's play-days.json,
//! Backlog.kt's backlog.json, Profile.kt's profile.json and
//! RetroAchievements.kt's ra-profile.json. Pure: the runtime gives the
//! folder, the library's titles, the time and the day.
use dslot_store::Platform;
use serde::Deserialize;
use std::collections::BTreeMap;
use std::path::Path;

pub const STATS_FILE: &str = "play-stats.json";
pub const DAYS_FILE: &str = "play-days.json";
pub const BACKLOG_FILE: &str = "backlog.json";
pub const CARD_FILE: &str = "profile.json";
pub const RA_FILE: &str = "ra-profile.json";

/// One game's play, as PlayStats.kt keeps it.
#[derive(Deserialize, Default, Clone, Copy, Debug, PartialEq)]
pub struct Stat {
    /// When it was last started (ms since 1970).
    #[serde(default)]
    pub last: i64,
    #[serde(default)]
    pub count: u32,
    #[serde(default)]
    pub ms: u64,
}

/// Where a game stands, in the order the page counts them (Backlog.kt).
pub const STATUSES: [(&str, &str); 5] = [
    ("playing", "Playing"), ("backlog", "Backlog"), ("beaten", "Beaten"),
    ("completed", "Completed"), ("dropped", "Dropped"),
];

/// The BACKLOG card's name: the page finds its rows by it.
pub const BACKLOG_TITLE: &str = "BACKLOG";

/// What a game's status can be changed to, as Backlog.kt offers them: the
/// first is none, which takes the game out of the file.
pub const CHOICES: [(&str, &str); 6] = [
    ("", "Not tracked"), ("backlog", "Backlog"), ("playing", "Playing"),
    ("beaten", "Beaten"), ("completed", "Completed"), ("dropped", "Dropped"),
];

/// The player's own card (Profile.kt).
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
pub struct Card {
    #[serde(default)]
    pub name: String,
    /// Their favourite system, as the library names it ("GBA").
    #[serde(default)]
    pub favourite: String,
}

#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
pub struct RaUnlock {
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub game: String,
    #[serde(default)]
    pub points: u32,
}

/// What RetroAchievements said of the account when last asked
/// (RetroAchievements.kt); never the key itself.
#[derive(Deserialize, Default, Clone, Debug, PartialEq)]
pub struct Ra {
    #[serde(default)]
    pub user: String,
    #[serde(default)]
    pub points: u64,
    #[serde(default)]
    pub softcore: u64,
    #[serde(default)]
    pub rank: u64,
    /// Games with every achievement, games beaten, games with any.
    #[serde(default)]
    pub mastered: u32,
    #[serde(default)]
    pub beaten: u32,
    #[serde(default)]
    pub games: u32,
    /// Achievements unlocked in all.
    #[serde(default)]
    pub earned: u32,
    #[serde(default)]
    pub recent: Vec<RaUnlock>,
}

/// The files, as they are now; a missing or broken one reads as empty.
#[derive(Default, Clone, Debug, PartialEq)]
pub struct Files {
    pub stats: BTreeMap<String, Stat>,
    /// The play time of each day, by its name: "2026-12-06" (PlayDays.kt).
    pub days: BTreeMap<String, u64>,
    pub backlog: BTreeMap<String, String>,
    pub card: Card,
    pub ra: Option<Ra>,
}

fn read<T: for<'a> Deserialize<'a>>(root: &Path, file: &str) -> Option<T> {
    serde_json::from_slice(&std::fs::read(root.join(file)).ok()?).ok()
}

pub fn load(root: &Path) -> Files {
    Files {
        stats: read(root, STATS_FILE).unwrap_or_default(),
        days: read(root, DAYS_FILE).unwrap_or_default(),
        backlog: read(root, BACKLOG_FILE).unwrap_or_default(),
        card: read(root, CARD_FILE).unwrap_or_default(),
        ra: read::<Ra>(root, RA_FILE).filter(|ra| !ra.user.trim().is_empty()),
    }
}

/// When the files last changed, to read them again only then.
pub fn stamp(root: &Path) -> u128 {
    [STATS_FILE, DAYS_FILE, BACKLOG_FILE, CARD_FILE, RA_FILE].iter().map(|file| {
        std::fs::metadata(root.join(file)).and_then(|m| m.modified()).ok()
            .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
            .map_or(0, |d| d.as_millis())
    }).fold(0u128, |sum, at| sum.wrapping_mul(31).wrapping_add(at))
}

/// A line of a section: its name on the left, its value on the right.
#[derive(Clone, Debug, PartialEq)]
pub struct Row {
    pub left: String,
    pub right: String,
}

#[derive(Clone, Debug, PartialEq, Default)]
pub struct Section {
    pub title: String,
    pub rows: Vec<Row>,
    /// Said in place of rows while there is nothing to list.
    pub note: Option<String>,
    /// A bar a day above the rows, oldest first (THIS WEEK's last seven
    /// days, Diego 2026-12-16 after Cocoon's weekly graph); empty for none.
    pub bars: Vec<u64>,
}

/// The page: the player's name and a line under it, then three columns.
#[derive(Clone, Debug, PartialEq)]
pub struct Page {
    pub name: String,
    pub line: String,
    pub columns: [Vec<Section>; 3],
}

/// "2 h 05 min", "12 min", "under a minute" (PlayStats.duration).
pub fn duration(ms: u64) -> String {
    let minutes = ms / 60_000;
    match minutes {
        0 => "under a minute".into(),
        1..=59 => format!("{minutes} min"),
        _ => format!("{} h {:02} min", minutes / 60, minutes % 60),
    }
}

/// The same, short, for the page's narrow columns: "2h 05m", "12m", "<1m".
pub fn short(ms: u64) -> String {
    let minutes = ms / 60_000;
    match minutes {
        0 => "<1m".into(),
        1..=59 => format!("{minutes}m"),
        _ => format!("{}h {:02}m", minutes / 60, minutes % 60),
    }
}

/// "today", "yesterday", "3 days ago", "2 weeks ago", "5 months ago".
pub fn ago(then: i64, now: i64) -> String {
    let days = (now - then).max(0) / 86_400_000;
    match days {
        0 => "today".into(),
        1 => "yesterday".into(),
        2..=13 => format!("{days} days ago"),
        14..=59 => format!("{} weeks ago", days / 7),
        60..=729 => format!("{} months ago", days / 30),
        _ => format!("{} years ago", days / 365),
    }
}

/// 12345 as "12,345".
pub fn grouped(n: u64) -> String {
    let digits = n.to_string();
    let mut out = String::new();
    for (i, c) in digits.chars().enumerate() {
        if i > 0 && (digits.len() - i) % 3 == 0 { out.push(','); }
        out.push(c);
    }
    out
}

const DAY_MS: i64 = 86_400_000;

/// A day's name as PlayDays.kt writes it ("2026-12-06") in days since
/// 1970-01-01, so that the next day is one more; None for anything else.
pub fn day_number(name: &str) -> Option<i64> {
    let mut parts = name.split('-');
    let (y, m, d) = (parts.next()?, parts.next()?, parts.next()?);
    if parts.next().is_some() || y.len() != 4 || m.len() != 2 || d.len() != 2 { return None; }
    let (y, m, d) = (y.parse::<i64>().ok()?, m.parse::<i64>().ok()?, d.parse::<i64>().ok()?);
    if !(1..=12).contains(&m) || !(1..=31).contains(&d) { return None; }
    // The civil calendar from March, when the leap day is the year's last.
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let year = y.rem_euclid(400);
    let day = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d - 1;
    Some(era * 146_097 + year * 365 + year / 4 - year / 100 + day - 719_468)
}

/// Today on the handheld's own calendar, in days since 1970-01-01.
///
/// The days in play-days.json are named by the Android side in the
/// handheld's time zone, so "today" here has to be the same calendar's or
/// a streak would break (or a day count twice) for the hours the zone is
/// away from UTC. No time-zone crate is needed for that: the C library
/// D-Slot already links knows the system's zone, the one Android's
/// ZoneId.systemDefault() gives PlayDays.kt, and says how far it is from
/// UTC at this moment. Should it not answer, the day is UTC's, and
/// streaks() below still lands on the right one in the common case.
pub fn local_day(now: i64) -> i64 {
    let secs = now.div_euclid(1000);
    let at = secs as libc::time_t;
    // SAFETY: localtime_r only reads `at` and fills `tm`, both ours.
    let offset = unsafe {
        let mut tm: libc::tm = std::mem::zeroed();
        if libc::localtime_r(&at, &mut tm).is_null() { 0 } else { tm.tm_gmtoff as i64 }
    };
    // No zone is more than a day from UTC.
    (secs + offset.clamp(-86_400, 86_400)).div_euclid(86_400)
}

/// The play of the last days, from play-days.json.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Streaks {
    /// Played in the seven days up to today.
    pub week: u64,
    /// Days in a row with any play, up to today, or up to yesterday while
    /// today has none yet (the streak isn't lost until the day is over).
    pub current: u32,
    /// The longest such run the file remembers.
    pub best: u32,
}

/// The week and the streaks on day `clock` (local_day). None until a day
/// has been recorded.
///
/// A day named in the file as tomorrow moves today on to it: the Android
/// side wrote it under its own calendar a moment ago, so it is the better
/// witness when the two disagree by the one day a time zone can make
/// (local_day fell back to UTC, or the zone changed). A day further ahead
/// is a clock that was once wrong, and is not believed.
/// The play of each of the seven days up to today (as streaks reckons
/// today), oldest first.
pub fn week_bars(days: &BTreeMap<String, u64>, clock: i64) -> Vec<u64> {
    let by_day: BTreeMap<i64, u64> = days.iter().filter_map(|(name, ms)| Some((day_number(name)?, *ms))).collect();
    let today = if by_day.get(&(clock + 1)).is_some_and(|ms| *ms > 0) { clock + 1 } else { clock };
    (today - 6..=today).map(|day| by_day.get(&day).copied().unwrap_or(0)).collect()
}

/// A weekday's first letter, Monday M (day numbers count from 1970-01-01, a Thursday).
pub fn weekday_letter(day: i64) -> &'static str {
    ["T", "F", "S", "S", "M", "T", "W"][day.rem_euclid(7) as usize]
}

pub fn streaks(days: &BTreeMap<String, u64>, clock: i64) -> Option<Streaks> {
    let played: std::collections::BTreeSet<(i64, u64)> = days.iter()
        .filter(|(_, ms)| **ms > 0).filter_map(|(name, ms)| Some((day_number(name)?, *ms))).collect();
    if played.is_empty() { return None; }
    let on = |day: i64| played.range((day, 0)..(day + 1, 0)).next().map(|(_, ms)| *ms);
    let today = if on(clock + 1).is_some() { clock + 1 } else { clock };
    let week = (today - 6..=today).filter_map(on).sum();
    let mut current = 0;
    let mut day = if on(today).is_some() { today } else { today - 1 };
    while on(day).is_some() {
        current += 1;
        day -= 1;
    }
    let (mut best, mut run, mut last) = (0u32, 0u32, i64::MIN);
    for (day, _) in &played {
        run = if *day == last + 1 { run + 1 } else { 1 };
        best = best.max(run);
        last = *day;
    }
    Some(Streaks { week, current, best })
}

/// "1 day", "12 days".
fn days_words(days: u32) -> String {
    if days == 1 { "1 day".into() } else { format!("{} days", grouped(u64::from(days))) }
}

/// A game's system, from its portable name ("gba/pokemon emerald.gba").
fn system_of(key: &str) -> Option<Platform> {
    let (system, _) = key.split_once('/')?;
    Platform::parse(&system.to_uppercase())
}

/// A game's name when the library no longer holds it: its file's, without
/// the extension or the folders.
fn stem_of(key: &str) -> String {
    let file = key.rsplit('/').next().unwrap_or(key);
    let stem = file.rsplit_once('.').map_or(file, |(stem, _)| stem);
    let mut out = String::with_capacity(stem.len());
    // Lower case in the key: capitals back on each word.
    let mut start = true;
    for c in stem.chars() {
        if start { out.extend(c.to_uppercase()); } else { out.push(c); }
        start = c == ' ' || c == '(' || c == '-';
    }
    out
}

/// One game of a status's list.
#[derive(Clone, Debug, PartialEq)]
pub struct Listed {
    /// Its portable name, as backlog.json keys it.
    pub key: String,
    pub title: String,
    /// Its system's name, or nothing when the folder is no system's.
    pub system: String,
    /// Its play time, or nothing when it has none.
    pub time: String,
}

/// The games marked `status`, by title. `title` as for page(): a game the
/// library no longer holds still shows, by its file's name.
pub fn listed(files: &Files, title: &dyn Fn(&str) -> Option<String>, status: &str) -> Vec<Listed> {
    let mut games: Vec<Listed> = files.backlog.iter().filter(|(_, v)| *v == status).map(|(key, _)| Listed {
        key: key.clone(),
        title: title(key).filter(|t| !t.trim().is_empty()).unwrap_or_else(|| stem_of(key)),
        system: system_of(key).map_or(String::new(), |p| p.name().to_string()),
        time: files.stats.get(key).filter(|s| s.ms > 0).map_or(String::new(), |s| short(s.ms)),
    }).collect();
    games.sort_by(|a, b| a.title.to_lowercase().cmp(&b.title.to_lowercase()).then(a.key.cmp(&b.key)));
    games
}

/// The backlog with `key` set to `status`; none, or a status the list
/// doesn't have, takes the game out (Backlog.changed).
pub fn changed(mut backlog: BTreeMap<String, String>, key: &str, status: &str) -> BTreeMap<String, String> {
    if STATUSES.iter().any(|(id, _)| *id == status) {
        backlog.insert(key.to_string(), status.to_string());
    } else {
        backlog.remove(key);
    }
    backlog
}

/// backlog.json as Backlog.decode reads it: only the statuses it knows.
fn backlog_of(bytes: &[u8]) -> BTreeMap<String, String> {
    let all: BTreeMap<String, serde_json::Value> = serde_json::from_slice(bytes).unwrap_or_default();
    all.into_iter().filter_map(|(key, value)| {
        let status = value.as_str()?;
        STATUSES.iter().any(|(id, _)| *id == status).then(|| (key, status.to_string()))
    }).collect()
}

/// Sets one game's status in backlog.json, the file Backlog.kt keeps:
/// {"<game key>":"<status id>"}, the keys in order, written whole and
/// atomically. The file is read first, so a status chosen in LAUNCH WITH
/// a moment ago stays. The backlog as written.
pub fn set_status(root: &Path, key: &str, status: &str) -> std::io::Result<BTreeMap<String, String>> {
    let file = root.join(BACKLOG_FILE);
    let now = changed(std::fs::read(&file).map(|bytes| backlog_of(&bytes)).unwrap_or_default(), key, status);
    std::fs::create_dir_all(root)?;
    dslot_store::atomic_write(&file, &serde_json::to_vec(&now).map_err(std::io::Error::other)?)?;
    Ok(now)
}

/// The page for these files. `title` is the library's name for a game's
/// portable name, when it still has it; `now` in ms since 1970 and
/// `today` the handheld's own day (local_day).
pub fn page(files: &Files, title: &dyn Fn(&str) -> Option<String>, now: i64, today: i64) -> Page {
    let name_of = |key: &str| title(key).filter(|t| !t.trim().is_empty()).unwrap_or_else(|| stem_of(key));
    let played: Vec<(&String, &Stat)> = files.stats.iter().filter(|(_, s)| s.count > 0).collect();
    let total: u64 = played.iter().map(|(_, s)| s.ms).sum();
    let sessions: u64 = played.iter().map(|(_, s)| u64::from(s.count)).sum();

    // Each system's time, the longest first.
    let mut by_system: BTreeMap<&'static str, u64> = BTreeMap::new();
    for (key, stat) in &played {
        if let Some(platform) = system_of(key) { *by_system.entry(platform.name()).or_default() += stat.ms; }
    }
    let mut systems: Vec<(&str, u64)> = by_system.into_iter().filter(|(_, ms)| *ms > 0).collect();
    systems.sort_by(|a, b| b.1.cmp(&a.1).then(a.0.cmp(b.0)));

    let favourite = Platform::parse(files.card.favourite.trim()).map(|p| p.name());
    let line = match (favourite, systems.first()) {
        (Some(system), _) => format!("Favourite system: {system}"),
        (None, Some((system, _))) => format!("Plays {system} the most"),
        (None, None) => "Press A to set up your profile".into(),
    };

    let mut time = Section { title: "PLAY TIME".into(), rows: Vec::new(), note: None, bars: Vec::new() };
    if played.is_empty() {
        time.note = Some("Play a game to start the clock.".into());
    } else {
        time.rows.push(Row { left: "Total".into(), right: short(total) });
        time.rows.push(Row { left: "Games played".into(), right: grouped(played.len() as u64) });
        time.rows.push(Row { left: "Sessions".into(), right: grouped(sessions) });
    }
    let mut by = Section { title: "BY SYSTEM".into(), rows: Vec::new(), note: None, bars: Vec::new() };
    for (system, ms) in systems.iter().take(3) {
        by.rows.push(Row { left: (*system).into(), right: short(*ms) });
    }

    // The last seven days and the streak, from the days kept since this
    // was added; before the first of them there is nothing true to say.
    let mut week = Section { title: "THIS WEEK".into(), rows: Vec::new(), note: None, bars: Vec::new() };
    match streaks(&files.days, today) {
        None => week.note = Some("Starts counting from today.".into()),
        Some(streaks) => {
            week.bars = week_bars(&files.days, today);
            let time = if streaks.week == 0 { "None".into() } else { short(streaks.week) };
            week.rows.push(Row { left: "Play time".into(), right: time });
            week.rows.push(Row { left: "Streak".into(), right: days_words(streaks.current) });
            week.rows.push(Row { left: "Best streak".into(), right: days_words(streaks.best) });
        }
    }

    let mut most: Vec<&(&String, &Stat)> = played.iter().filter(|(_, s)| s.ms > 0).collect();
    most.sort_by(|a, b| b.1.ms.cmp(&a.1.ms).then(a.0.cmp(b.0)));
    let mut top = Section { title: "MOST PLAYED".into(), rows: Vec::new(), note: None, bars: Vec::new() };
    for (key, stat) in most.iter().take(5) {
        top.rows.push(Row { left: name_of(key), right: short(stat.ms) });
    }
    if top.rows.is_empty() { top.note = Some("Nothing yet.".into()); }

    let mut latest: Vec<&(&String, &Stat)> = played.iter().filter(|(_, s)| s.last > 0).collect();
    latest.sort_by(|a, b| b.1.last.cmp(&a.1.last).then(a.0.cmp(b.0)));
    let mut last = Section { title: "LAST PLAYED".into(), rows: Vec::new(), note: None, bars: Vec::new() };
    for (key, stat) in latest.iter().take(4) {
        last.rows.push(Row { left: name_of(key), right: ago(stat.last, now) });
    }

    let mut backlog = Section { title: BACKLOG_TITLE.into(), rows: Vec::new(), note: None, bars: Vec::new() };
    let marked = files.backlog.values().filter(|v| STATUSES.iter().any(|(id, _)| id == v)).count();
    if marked == 0 {
        backlog.note = Some("SELECT on a game, then Status.".into());
    } else {
        for (id, label) in STATUSES {
            let count = files.backlog.values().filter(|v| *v == id).count();
            backlog.rows.push(Row { left: label.into(), right: grouped(count as u64) });
        }
    }
    // What is being played now, the last played first.
    let mut playing: Vec<&String> = files.backlog.iter().filter(|(_, v)| *v == "playing").map(|(k, _)| k).collect();
    playing.sort_by_key(|key| std::cmp::Reverse(files.stats.get(*key).map_or(0, |s| s.last)));
    let mut now_playing = Section { title: "PLAYING NOW".into(), rows: Vec::new(), note: None, bars: Vec::new() };
    for key in playing.iter().take(4) {
        let time = files.stats.get(*key).filter(|s| s.ms > 0).map_or(String::new(), |s| short(s.ms));
        now_playing.rows.push(Row { left: name_of(key), right: time });
    }

    let mut ra = Section { title: "RETROACHIEVEMENTS".into(), rows: Vec::new(), note: None, bars: Vec::new() };
    match &files.ra {
        None => ra.note = Some("Press A to add your account.".into()),
        Some(account) => {
            ra.rows.push(Row { left: account.user.clone(), right: format!("{} pts", grouped(account.points.max(account.softcore))) });
            if account.rank > 0 { ra.rows.push(Row { left: "Rank".into(), right: format!("#{}", grouped(account.rank)) }); }
            ra.rows.push(Row { left: "Unlocked".into(), right: grouped(u64::from(account.earned)) });
            ra.rows.push(Row { left: "Mastered / beaten".into(), right: format!("{} / {}", account.mastered, account.beaten) });
            // The latest unlock, and what it was worth.
            if let Some(unlock) = account.recent.first() {
                ra.rows.push(Row { left: unlock.title.clone(), right: format!("{} pts", unlock.points) });
            }
        }
    }

    let name = files.card.name.trim();
    let mut columns: [Vec<Section>; 3] = [vec![time, by, ra], vec![week, top, last], vec![backlog, now_playing]];
    for column in &mut columns { column.retain(|s| !s.rows.is_empty() || s.note.is_some()); }
    Page { name: if name.is_empty() { "PLAYER".into() } else { name.into() }, line, columns }
}

#[cfg(test)]
mod tests {
    use super::*;

    const DAY: i64 = 86_400_000;

    fn files() -> Files {
        let mut f = Files::default();
        f.stats.insert("gba/pokemon emerald (usa).gba".into(), Stat { last: 10 * DAY, count: 12, ms: 9 * 3_600_000 });
        f.stats.insert("gba/metroid fusion.gba".into(), Stat { last: 9 * DAY, count: 3, ms: 2 * 3_600_000 + 300_000 });
        f.stats.insert("snes/super metroid.sfc".into(), Stat { last: 3 * DAY, count: 5, ms: 4 * 3_600_000 });
        // Opened once and closed at once: a session, no time.
        f.stats.insert("nes/contra.nes".into(), Stat { last: DAY, count: 1, ms: 0 });
        f.backlog.insert("gba/metroid fusion.gba".into(), "playing".into());
        f.backlog.insert("snes/super metroid.sfc".into(), "completed".into());
        f.backlog.insert("nes/contra.nes".into(), "backlog".into());
        f.backlog.insert("nes/gone.nes".into(), "nonsense".into());
        f
    }

    fn section<'a>(page: &'a Page, title: &str) -> &'a Section {
        page.columns.iter().flatten().find(|s| s.title == title).unwrap_or_else(|| panic!("no {title}"))
    }

    #[test]
    fn the_page_adds_up_the_play() {
        let f = files();
        let known = |key: &str| (key == "gba/pokemon emerald (usa).gba").then(|| "Pokemon Emerald".to_string());
        let page = page(&f, &known, 10 * DAY + 1000, 10);
        assert_eq!(page.name, "PLAYER");
        assert_eq!(page.line, "Plays Game Boy Advance the most");
        let time = section(&page, "PLAY TIME");
        assert_eq!(time.rows[0], Row { left: "Total".into(), right: "15h 05m".into() });
        assert_eq!(time.rows[1].right, "4");
        assert_eq!(time.rows[2].right, "21");
        // The library's title where it has one, the file's name otherwise.
        let top = section(&page, "MOST PLAYED");
        assert_eq!(top.rows.iter().map(|r| r.left.as_str()).collect::<Vec<_>>(),
            ["Pokemon Emerald", "Super Metroid", "Metroid Fusion"]);
        let last = section(&page, "LAST PLAYED");
        assert_eq!((last.rows[0].right.as_str(), last.rows[1].right.as_str(), last.rows[2].right.as_str(),
            last.rows[3].left.as_str(), last.rows[3].right.as_str()), ("today", "yesterday", "7 days ago", "Contra", "9 days ago"));
        let by = section(&page, "BY SYSTEM");
        assert_eq!(by.rows[0], Row { left: "Game Boy Advance".into(), right: "11h 05m".into() });
        assert_eq!(by.rows.len(), 2);
    }

    #[test]
    fn the_backlog_counts_each_status_and_lists_what_is_played_now() {
        let f = files();
        let page = page(&f, &|_| None, 10 * DAY, 10);
        let backlog = section(&page, "BACKLOG");
        assert_eq!(backlog.rows.iter().map(|r| (r.left.as_str(), r.right.as_str())).collect::<Vec<_>>(),
            [("Playing", "1"), ("Backlog", "1"), ("Beaten", "0"), ("Completed", "1"), ("Dropped", "0")]);
        assert_eq!(section(&page, "PLAYING NOW").rows, [Row { left: "Metroid Fusion".into(), right: "2h 05m".into() }]);
        // No account: the section says how to add one.
        assert!(section(&page, "RETROACHIEVEMENTS").note.is_some());
    }

    #[test]
    fn a_status_lists_its_games_by_title() {
        let mut f = files();
        f.backlog.insert("gba/pokemon emerald (usa).gba".into(), "playing".into());
        f.backlog.insert("pico8/celeste.p8".into(), "playing".into());
        f.backlog.insert("nowhere.bin".into(), "playing".into());
        let known = |key: &str| (key == "gba/pokemon emerald (usa).gba").then(|| "Pokemon Emerald".to_string());
        let games = listed(&f, &known, "playing");
        // By title; the library's where it has one, the file's otherwise.
        assert_eq!(games.iter().map(|g| g.title.as_str()).collect::<Vec<_>>(),
            ["Celeste", "Metroid Fusion", "Nowhere", "Pokemon Emerald"]);
        assert_eq!(games[1], Listed { key: "gba/metroid fusion.gba".into(), title: "Metroid Fusion".into(),
            system: "Game Boy Advance".into(), time: "2h 05m".into() });
        // A folder that is no system's, and a game never played.
        assert_eq!((games[2].system.as_str(), games[2].time.as_str()), ("", ""));
        // Played once with no time counted: no time shown.
        assert_eq!(listed(&f, &known, "backlog")[0].time, "");
        assert!(listed(&f, &known, "dropped").is_empty() && listed(&f, &known, "nonsense").len() == 1);
    }

    #[test]
    fn a_status_is_set_changed_and_taken_away() {
        let all = changed(BTreeMap::new(), "gba/emerald.gba", "playing");
        assert_eq!(all.get("gba/emerald.gba").map(String::as_str), Some("playing"));
        let all = changed(all, "gba/emerald.gba", "beaten");
        assert_eq!(all.get("gba/emerald.gba").map(String::as_str), Some("beaten"));
        // Not tracked, or a status the list doesn't have, takes the game out.
        assert!(changed(all.clone(), "gba/emerald.gba", "").is_empty());
        assert!(changed(all, "gba/emerald.gba", "someday").is_empty());
        // Every choice but the first is a status the page counts (Backlog.kt).
        assert_eq!(CHOICES[0].0, "");
        assert!(CHOICES[1..].iter().all(|choice| STATUSES.contains(choice)) && CHOICES.len() == STATUSES.len() + 1);
    }

    #[test]
    fn the_backlog_file_is_written_as_the_android_side_keeps_it() {
        let dir = std::env::temp_dir().join(format!("dslot-backlog-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        // No folder yet: it is made.
        set_status(&dir, "snes/super metroid.sfc", "completed").unwrap();
        set_status(&dir, "gba/a \"b\".gba", "playing").unwrap();
        let text = std::fs::read_to_string(dir.join(BACKLOG_FILE)).unwrap();
        assert_eq!(text, r#"{"gba/a \"b\".gba":"playing","snes/super metroid.sfc":"completed"}"#);
        assert_eq!(load(&dir).backlog.len(), 2);
        // What the Android side wrote meanwhile stays (its slashes escaped,
        // as org.json writes them); what it would drop is dropped.
        std::fs::write(dir.join(BACKLOG_FILE), r#"{"nes\/zelda.nes":"backlog","gba\/x.gba":"someday","n":3}"#).unwrap();
        let now = set_status(&dir, "snes/super metroid.sfc", "beaten").unwrap();
        assert_eq!(now.iter().map(|(k, v)| (k.as_str(), v.as_str())).collect::<Vec<_>>(),
            [("nes/zelda.nes", "backlog"), ("snes/super metroid.sfc", "beaten")]);
        assert_eq!(load(&dir).backlog, now);
        // Not tracked takes it out; no temporary file is left behind.
        set_status(&dir, "snes/super metroid.sfc", "").unwrap();
        assert_eq!(std::fs::read_to_string(dir.join(BACKLOG_FILE)).unwrap(), r#"{"nes/zelda.nes":"backlog"}"#);
        assert_eq!(std::fs::read_dir(&dir).unwrap().count(), 1);
        // A broken file is an empty one.
        std::fs::write(dir.join(BACKLOG_FILE), "{").unwrap();
        assert_eq!(set_status(&dir, "a", "dropped").unwrap().len(), 1);
        let _ = std::fs::remove_dir_all(&dir);
    }

    fn days(played: &[(&str, u64)]) -> BTreeMap<String, u64> {
        played.iter().map(|(day, ms)| (day.to_string(), *ms)).collect()
    }

    #[test]
    fn a_days_name_is_its_number() {
        assert_eq!(day_number("1970-01-01"), Some(0));
        assert_eq!(day_number("1969-12-31"), Some(-1));
        // 2026-12-06 12:00 UTC is 1,796,558,400 s.
        assert_eq!(day_number("2026-12-06"), Some(1_796_558_400 / 86_400));
        // Over a month's end, a leap day and a year's end, each day is one more.
        for (a, b) in [("2026-11-30", "2026-12-01"), ("2028-02-28", "2028-02-29"), ("2028-02-29", "2028-03-01"),
            ("2027-02-28", "2027-03-01"), ("2026-12-31", "2027-01-01"), ("2000-02-29", "2000-03-01")] {
            assert_eq!(day_number(a).unwrap() + 1, day_number(b).unwrap(), "{a} {b}");
        }
        for bad in ["", "today", "2026-12", "2026-13-01", "2026-12-00", "20261206", "2026-12-06-01", "2026-1-6", "x026-12-06"] {
            assert_eq!(day_number(bad), None, "{bad}");
        }
        // The handheld's day is UTC's or a neighbour of it, whatever its zone.
        let now = 1_796_558_400_000i64;
        assert!((local_day(now) - now / DAY).abs() <= 1);
        assert!((local_day(-1) - -1).abs() <= 1);
    }

    #[test]
    fn the_week_and_the_streaks_come_from_the_days() {
        let hour = 3_600_000u64;
        let today = day_number("2026-12-06").unwrap();
        // Nothing recorded yet: nothing to say.
        assert_eq!(streaks(&BTreeMap::new(), today), None);
        assert_eq!(streaks(&days(&[("yesterday", hour), ("2026-12-06", 0)]), today), None);
        let played = days(&[("2026-11-20", hour), ("2026-11-21", hour), ("2026-11-22", hour), ("2026-11-23", hour),
            ("2026-11-29", 8 * hour), ("2026-11-30", hour), ("2026-12-04", 2 * hour), ("2026-12-05", hour), ("2026-12-06", 3 * hour)]);
        // Seven days up to today: 30 November is in, the 29th is not.
        assert_eq!(streaks(&played, today), Some(Streaks { week: 7 * hour, current: 3, best: 4 }));
        // Tomorrow, before any play, the streak still stands; the day after it is lost.
        assert_eq!(streaks(&played, today + 1), Some(Streaks { week: 6 * hour, current: 3, best: 4 }));
        assert_eq!(streaks(&played, today + 2), Some(Streaks { week: 6 * hour, current: 0, best: 4 }));
        assert_eq!(streaks(&played, today + 30), Some(Streaks { week: 0, current: 0, best: 4 }));
        // The current run is the best when it is the longest.
        let run = days(&[("2026-12-01", hour), ("2026-12-05", hour), ("2026-12-06", hour)]);
        assert_eq!(streaks(&run, today), Some(Streaks { week: 3 * hour, current: 2, best: 2 }));
        assert_eq!(streaks(&days(&[("2026-12-06", 5)]), today), Some(Streaks { week: 5, current: 1, best: 1 }));
    }

    #[test]
    fn a_day_the_file_calls_tomorrow_is_today() {
        let hour = 3_600_000u64;
        let clock = day_number("2026-12-06").unwrap();
        // The clock's day is UTC's while the handheld, east of it, is
        // already on the 7th and played then: that play is today's.
        let east = days(&[("2026-12-05", hour), ("2026-12-06", hour), ("2026-12-07", hour)]);
        assert_eq!(streaks(&east, clock), Some(Streaks { week: 3 * hour, current: 3, best: 3 }));
        // West of UTC the clock runs a day ahead of the file: yesterday's
        // play keeps the streak, as it would with today not yet played.
        let west = days(&[("2026-12-04", hour), ("2026-12-05", hour)]);
        assert_eq!(streaks(&west, clock).map(|s| s.current), Some(2));
        // A day far ahead (the clock was wrong once) is not believed.
        let wrong = days(&[("2026-12-06", hour), ("2027-03-01", hour)]);
        assert_eq!(streaks(&wrong, clock), Some(Streaks { week: hour, current: 1, best: 1 }));
    }

    #[test]
    fn the_page_says_the_week_or_that_it_starts_now() {
        let mut f = files();
        let today = day_number("2026-12-06").unwrap();
        let before = page(&f, &|_| None, 10 * DAY, today);
        let week = section(&before, "THIS WEEK");
        assert_eq!((week.rows.len(), week.note.as_deref()), (0, Some("Starts counting from today.")));
        // It comes first in the middle column.
        assert_eq!(before.columns[1][0].title, "THIS WEEK");
        f.days = days(&[("2026-12-05", 3_600_000), ("2026-12-06", 5_400_000)]);
        let after = page(&f, &|_| None, 10 * DAY, today);
        assert_eq!(section(&after, "THIS WEEK").rows.iter().map(|r| (r.left.as_str(), r.right.as_str())).collect::<Vec<_>>(),
            [("Play time", "2h 30m"), ("Streak", "2 days"), ("Best streak", "2 days")]);
        // A week away: no play, no streak, the best remembered.
        let later = page(&f, &|_| None, 10 * DAY, today + 9);
        assert_eq!(section(&later, "THIS WEEK").rows.iter().map(|r| r.right.as_str()).collect::<Vec<_>>(),
            ["None", "0 days", "2 days"]);
        f.days = days(&[("2026-12-06", 60_000)]);
        assert_eq!(section(&page(&f, &|_| None, 10 * DAY, today), "THIS WEEK").rows[1].right, "1 day");
    }

    #[test]
    fn an_empty_profile_says_what_to_do() {
        let page = page(&Files::default(), &|_| None, 0, 0);
        assert_eq!(page.line, "Press A to set up your profile");
        assert!(section(&page, "PLAY TIME").note.is_some() && section(&page, "BACKLOG").note.is_some());
        assert!(page.columns.iter().flatten().all(|s| s.title != "BY SYSTEM" && s.title != "PLAYING NOW"));
    }

    #[test]
    fn the_card_and_the_account_show() {
        let mut f = files();
        f.card = Card { name: " Diego ".into(), favourite: "SNES".into() };
        f.ra = Some(Ra { user: "dmussi".into(), points: 12_345, rank: 4021, mastered: 2, beaten: 7, games: 30, earned: 412,
            recent: vec![RaUnlock { title: "First Steps".into(), game: "Super Metroid".into(), points: 5 }], ..Ra::default() });
        let page = page(&f, &|_| None, 0, 0);
        assert_eq!((page.name.as_str(), page.line.as_str()), ("Diego", "Favourite system: Super Nintendo"));
        let ra = section(&page, "RETROACHIEVEMENTS");
        assert_eq!(ra.rows[0], Row { left: "dmussi".into(), right: "12,345 pts".into() });
        assert_eq!(ra.rows[1].right, "#4,021");
        assert_eq!(ra.rows.last().unwrap(), &Row { left: "First Steps".into(), right: "5 pts".into() });
    }

    #[test]
    fn the_files_read_as_the_android_side_writes_them() {
        let dir = std::env::temp_dir().join(format!("dslot-profile-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        assert_eq!(load(&dir), Files::default());
        std::fs::write(dir.join(STATS_FILE), r#"{"gba/a.gba":{"last":5,"count":2,"ms":120000}}"#).unwrap();
        std::fs::write(dir.join(BACKLOG_FILE), r#"{"gba/a.gba":"beaten"}"#).unwrap();
        std::fs::write(dir.join(DAYS_FILE), r#"{"2026-12-05":90000,"2026-12-06":7200000}"#).unwrap();
        std::fs::write(dir.join(CARD_FILE), r#"{"name":"Di","favourite":"GBA"}"#).unwrap();
        std::fs::write(dir.join(RA_FILE), r#"{"user":"di","points":10,"progress":[{"id":1}],"recent":[{"title":"t","game":"g","points":1}]}"#).unwrap();
        let f = load(&dir);
        assert_eq!(f.stats["gba/a.gba"], Stat { last: 5, count: 2, ms: 120_000 });
        assert_eq!((f.backlog["gba/a.gba"].as_str(), f.card.name.as_str()), ("beaten", "Di"));
        assert_eq!(f.ra.as_ref().map(|ra| (ra.user.as_str(), ra.recent.len())), Some(("di", 1)));
        assert_eq!(f.days.iter().map(|(day, ms)| (day.as_str(), *ms)).collect::<Vec<_>>(),
            [("2026-12-05", 90_000), ("2026-12-06", 7_200_000)]);
        assert_ne!(stamp(&dir), 0);
        // A broken file is an empty one, not a crash.
        std::fs::write(dir.join(STATS_FILE), "{").unwrap();
        assert!(load(&dir).stats.is_empty());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn words_for_times_and_numbers() {
        assert_eq!((duration(0), duration(59 * 60_000), duration(125 * 60_000)),
            ("under a minute".to_string(), "59 min".to_string(), "2 h 05 min".to_string()));
        assert_eq!((short(0), short(59 * 60_000), short(125 * 60_000)),
            ("<1m".to_string(), "59m".to_string(), "2h 05m".to_string()));
        assert_eq!((ago(0, 20 * DAY), ago(0, 100 * DAY), ago(0, 800 * DAY)),
            ("2 weeks ago".to_string(), "3 months ago".to_string(), "2 years ago".to_string()));
        assert_eq!((grouped(0), grouped(999), grouped(1000), grouped(1234567)),
            ("0".to_string(), "999".to_string(), "1,000".to_string(), "1,234,567".to_string()));
        assert_eq!(stem_of("gba/pokemon emerald (usa).gba"), "Pokemon Emerald (Usa)");
    }
}
