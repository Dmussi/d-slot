use std::cell::RefCell;
use std::collections::VecDeque;
use std::ffi::{c_char, c_void, CString};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU32, AtomicU8, AtomicU64, Ordering};
use crate::settings::Settings;
use std::time::Duration;
use crate::core_selection;
use crate::cart_render::CartRender;
use jni::{JNIEnv, objects::{JObject, JString}, sys::{jint, jboolean, jstring}};
use std::sync::Mutex;
use std::time::Instant;

use dslot_gfx::{Compositor, GfxError, Surface, OUT_H, out_w};
use dslot_store::{Platform, Core};
use dslot_power::{Battery, Charge};
use crate::library::{carts_by_platform, RomEntry, LIBRARY};
use dslot_ui::{
    quick_value_face, cart_face_with_material,
    cart_shadow, gb_cart_shadow,
    Draw, GbShell, Shelf, SlotChrome,
    hint_face, arrows_hint_face, Printed, HINT_H, HINT_EDGE, draw_slot_name, draw_platform_name, platform_name_face,
    icon_face, Icon, BOLT_PX,
    QUICK_PITCH, centred_hints, LEGEND_GAP,
    sticker_face_konkr, StickerFields, STICKER_W, STICKER_H, quick_caret_face,
    onboarding_instruction_face, onboarding_note_face,
};
use dslot_ui::menu_style::{self, menu_ground, PILL_H, PILL_LEFT, PILL_RIGHT};

/// Upload a Slot face at whatever density it was rendered at. Draws keep
/// using the face's logical `w`/`h`; only the texel count differs.
trait FaceTextures {
    fn create_face(&mut self, face: &impl dslot_ui::Face) -> dslot_gfx::TexId;
    fn update_face(&mut self, tex: dslot_gfx::TexId, face: &impl dslot_ui::Face);
}

impl FaceTextures for Compositor {
    fn create_face(&mut self, face: &impl dslot_ui::Face) -> dslot_gfx::TexId {
        let (w, h) = face.texels();
        self.create_texture(w, h, face.rgba())
    }

    fn update_face(&mut self, tex: dslot_gfx::TexId, face: &impl dslot_ui::Face) {
        let (w, h) = face.texels();
        self.update_texture(tex, w, h, face.rgba());
    }
}

// Android GLSurfaceView owns EGL context creation, current context and buffer swaps.
#[link(name = "EGL")]
unsafe extern "C" {
    fn eglGetProcAddress(name: *const c_char) -> *const c_void;
}

struct AndroidSurface {
    size: (u32, u32),
}

impl Surface for AndroidSurface {
    fn make_current(&mut self) -> Result<(), GfxError> {
        Ok(())
    }

    fn window_size(&self) -> (u32, u32) {
        self.size
    }

    fn swap(&mut self) -> Result<(), GfxError> {
        Ok(())
    }

    fn proc_address(&self, name: &str) -> *const c_void {
        CString::new(name)
            .map(|c| unsafe { eglGetProcAddress(c.as_ptr()) })
            .unwrap_or(std::ptr::null())
    }
}

#[derive(Clone)]
enum Input {
    Key(i32, bool),
    /// A finger on the screen (runtime/touch.rs): action, x and y from 0
    /// to 1 across the screen, Android's event time in ms.
    Touch(u8, f32, f32, i64),
    /// A key of one of Android's input devices (Settings > Controls).
    PadKey { device: i32, code: i32, pressed: bool, stick: bool },
    /// Every controller connected now.
    Controllers(Vec<crate::controls::Device>),
    // Predefined shelf UI states from Android: no untrusted or long text on GL.
    ShelfStatus(u8),
    /// A scan's progress: carts read and how many, 0 while listing folders.
    ScanProgress(u32, u32),
    UpdateStatus(u8, String, String, bool),
    /// The update's download, 0 to 100 %.
    UpdateProgress(u8),
    Reset,
    GameError { uri: String, message: String },
    Suspend,
    ReloadVisuals,
    ReloadCartLabel { uri: String },
    /// Search chose a game (Dmussi fork): the shelf moves to it.
    SelectCart { uri: String },
    /// Cart Studio's pictures for a cart: the real label and the logo.
    StudioArt { uri: String, real: Option<Vec<u8>>, logo: Option<Vec<u8>>, kind: i32, name: String },
    ExternalReturn,
    /// A folder was chosen from Library: back to the shelf, to see it fill.
    ExternalClose,
    /// Library > RomM (runtime/romm.rs): the server's games, a status (0
    /// loading, 1 a message, 3 close), a label fetched, a download's
    /// progress and each download's end; a Game Boy family game's header,
    /// read from the server, for its shell.
    RommCatalog(Vec<romm::RommEntry>),
    RommStatus(i32, String),
    RommLabel(i64),
    RommHeader(romm::RommEntry),
    RommProgress(i32, i32, i32),
    RommDownloaded(i64, bool),
    /// Library > RomM: SELECT's filters.
    RommFilter(romm::RommFilter),
    /// Android deleted (or couldn't delete) a game's ROM file.
    GameDeleted(String, bool),
    /// A slot. button released by the system rather than by the player
    /// (RG Rotate): the press is just forgotten, with no tap.
    SlotButtonReleased,
    /// RG Rotate lid: closed (true) or opened (false).
    /// Shut, and whether at once (no cover animation).
    LidCover(bool, bool),
    /// While closed with no game: the shelf moves on by one cart.
    LidStep,
}

static INPUT: Mutex<VecDeque<Input>> = Mutex::new(VecDeque::new());
static REQUEST: Mutex<Option<String>> = Mutex::new(None);
// The core the requested cart boots on, as its platform resolves it: Android
// names the save folder from it before the ROM is opened.
static LAUNCH_CORE: Mutex<Option<(String, Core)>> = Mutex::new(None);
static LABEL_PICK_REQUEST: Mutex<Option<String>> = Mutex::new(None);
/// File name in Wallpapers/ that Import / Delete Wallpaper acts on: user.png,
/// or the current shelf's <shelf>.png while the Shelf wallpaper is picked.
pub(crate) static WALLPAPER_TARGET: Mutex<Option<String>> = Mutex::new(None);
static UI_ACTION: Mutex<VecDeque<i32>> = Mutex::new(VecDeque::new());
/// The wallpaper style Android kept before Interface > Theme
/// (nativeSetWallpaperStyle): MosaicStyle's bits with the top one set,
/// 0 once taken.
static ANDROID_STYLE: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);
/// The display's landscape size in pixels, set by Android before the first
/// surface. 0 keeps the KONKR's 960x640.
static PANEL_SIZE: AtomicU64 = AtomicU64::new(0);

/// A KONKR Pocket Advance: its 960x640 panel, or its Android model GT78-VN
/// (maker ARBOR; getprop on Siham's KPA, 2026-11-05).
fn is_konkr() -> bool {
    panel_size() == (960, 640) ||
        DEVICE_NAME.lock().unwrap_or_else(|e| e.into_inner()).1.eq_ignore_ascii_case("GT78-VN")
}

pub(crate) fn panel_size() -> (u32, u32) {
    let packed = PANEL_SIZE.load(Ordering::Acquire);
    let (w, h) = ((packed >> 32) as u32, packed as u32);
    if w == 0 || h == 0 { (960, 640) } else { (w.max(h), w.min(h)) }
}
static CART_SFX: Mutex<VecDeque<i32>> = Mutex::new(VecDeque::new());
const CART_INSERT_SFX: i32 = 1;
const CART_EJECT_SFX: i32 = 2;
const SEATED_AT: f32 = 0.45;
// Original Slot starts the 48-kHz insert clip 97ms before the cart seats,
// so the recorded contact lands at 450ms, not 143ms early.
const INSERT_SOUND_LEAD_S: f32 = 0.097;
const INSERT_SOUND_PROGRESS: f32 = (SEATED_AT - INSERT_SOUND_LEAD_S) / SEATED_AT;
const EJECT_S: f32 = 0.45;
 // Original Slot hold after CRT-off.
// Slightly later than upstream's first-motion eject click, by request:
// retain the original 160ms CRT + 350ms hold + 450ms travel unchanged.
const EJECT_SOUND_DELAY_S: f32 = 0.040;
const EJECT_SOUND_PROGRESS: f32 = 1.0 - EJECT_SOUND_DELAY_S / EJECT_S;
const SHELF_STATUS_TEXT: [&str; 10] = [
    "", "SCANNING CARTRIDGES...", "NO GAMES FOUND",
    "LIBRARY IMPORT FAILED", "FOLDER ACCESS EXPIRED",
    "CANNOT READ ROM FOLDER", "FOLDER PICKER UNAVAILABLE",
    "FOLDER PERMISSION FAILED",
    // 8: RomM's games downloading onto an empty shelf, drawn as the first
    // scan, never "NO GAMES FOUND" (Siham 2026-11-16).
    "DOWNLOADING GAMES...",
    // 9: the ROM folder was deleted (its storage is here).
    "ROM FOLDER NOT FOUND",
];
/// The statuses drawn as the first scan (a bar and a count).
fn status_has_bar(status: u8) -> bool { matches!(status, 1 | 8) }
// Original Slot records ~30 rewind states/sec and replays ~60/sec (~2x).
// Android v1.2.2 recorded/replayed ~10/sec (~1x). Playback rate is computed
// by settings::rewind_step_seconds, never confused with capture frequency.

static MESSAGE: Mutex<Option<String>> = Mutex::new(None);
// Up to 96 prepared cartridge faces (~70 MiB worst-case native RGBA artwork).
// KONKR has 4 GiB shared RAM; the LRU still reuses existing GLES textures.
const CART_TEXTURE_CACHE_CAPACITY: usize = 160;

/// Steps between two carts on a shelf that wraps around.
fn cyclic_distance(a: usize, b: usize, len: usize) -> usize {
    if len == 0 { return 0; }
    let d = a.abs_diff(b) % len;
    d.min(len - d)
}
const CART_IDLE_PREFETCH_CAP: usize = 155;
/// Carts asked for ahead of the screen while the shelf moves.
const CART_LOOK_AHEAD: i32 = 6;
/// The shelf at rest this long: its carts go into the disk cache.
const DISK_FILL_AFTER: Duration = Duration::from_secs(3);
/// Carts a disk fill covers (the disk cache keeps 3000 faces).
const DISK_FILL_CAP: usize = 2500;
const CART_IDLE_GRACE: Duration = Duration::from_millis(400);
const CART_GPU_UPLOAD_BUDGET: Duration = Duration::from_millis(2);

static PATHS: Mutex<Option<(PathBuf, PathBuf)>> = Mutex::new(None);

// Updated by the GL owner after an entirely settled, fully preloaded shelf frame.
// Kotlin may switch the idle carousel to requestRender without affecting games.
static CAROUSEL_QUIET: AtomicBool = AtomicBool::new(false);
// Android reports the exact device model before the first EGL surface is made.
// Used only to choose initial settings when no stored settings file exists.
static RPC_DEFAULT_RESPONSIVE: AtomicBool = AtomicBool::new(false);
// How the handheld names itself (Kotlin: model, with its maker before a short
// code such as RG405M) and its Android model, for the About sticker.
pub(crate) static DEVICE_NAME: Mutex<(String, String)> = Mutex::new((String::new(), String::new()));
// The shelf's selected cart for a second display (Dmussi fork): platform
// name, title and ROM URI, tab-separated; None in a game or a menu.
pub(super) static SELECTED_CART: Mutex<Option<String>> = Mutex::new(None);
// Search's list of the library (D-Slot), made when Search opens: one game
// a line, "rack\tsystem\ttitle\turi", every system's shelf, each ROM once.
pub(super) static SEARCH_INDEX: Mutex<Option<String>> = Mutex::new(None);
// Read-only GL-owned library swap gate for Kotlin's background scanner.
static LIBRARY_UPDATE_SAFE: AtomicBool = AtomicBool::new(false);

// Read-only status bar snapshot for Android's upper shelf overlays.
// Updated on the GL thread alongside the *existing* Slot footer gate.
static SHELF_INDICATOR_FLAGS: AtomicI32 = AtomicI32::new(0);

#[derive(Clone)]
struct SystemStatus {
    clock: String,
    battery: Option<Battery>,
    /// Today in Android's language ("Sat 14 Nov"), for the Rotate's clocks.
    date: String,
}
static SYSTEM_STATUS: Mutex<SystemStatus> = Mutex::new(SystemStatus {
    clock: String::new(), battery: None, date: String::new(),
});
// Android's existing status push owns the generation. The GL loop should not
// clone a String, acquire SYSTEM_STATUS, or reformat the clock every frame.
static SYSTEM_STATUS_REV: AtomicU64 = AtomicU64::new(1);

fn set_message(message: String) {
    *MESSAGE.lock().unwrap_or_else(|e| e.into_inner()) = Some(message);
}

/// What the player reads when Android couldn't prepare a game: Kotlin
/// puts the step that failed before the reason (Siham 2026-11-16).
fn game_error_text(message: &str) -> &'static str {
    if message.starts_with("rom:") {
        "Can't read this game. Refresh Library."
    } else if message.starts_with("saves:") {
        "Save folder unreadable. Choose it again."
    } else {
        "Couldn't open this game. Check the ROM."
    }
}

/// Android's SystemClock.uptimeMillis(), to set native moments against the
/// Kotlin side's in the journal.
pub(crate) fn uptime_ms() -> i64 {
    let mut now = libc::timespec { tv_sec: 0, tv_nsec: 0 };
    // SAFETY: a valid out pointer for clock_gettime.
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut now) };
    now.tv_sec as i64 * 1000 + now.tv_nsec as i64 / 1_000_000
}

fn set_error_message(message: &str, detail: &dyn std::fmt::Display) {
    crate::log_info(&format!("{message} ({detail})"));
    set_message(message.into());
}

// All engine / OpenGL work occurs on GLSurfaceView's dedicated GL thread.
thread_local! {
    static ENGINE: RefCell<Option<Engine>> = const { RefCell::new(None) };
}

#[derive(Copy, Clone, Debug, PartialEq, Eq)]
enum ShelfOverlay {
    None,
    Shelves { rack: usize },
    Menu { row: usize },
    Library { row: usize },
    /// Library > Saves & States.
    SavesStates { row: usize },
    Settings { row: usize },
    /// Settings > Interface > Status Bar.
    InterfaceSettings { row: usize },
    /// Settings > Handheld: the RG Rotate's own page.
    RotateSettings { row: usize },
    /// Settings > Interface.
    GeneralSettings { row: usize },
    /// Settings > Interface > Theme: Mode, Wallpaper, Accent Color.
    ThemeSettings { row: usize },
    /// Theme > Wallpaper Options: General's, or a shelf's own.
    WallpaperSettings { row: usize },
    /// Settings > Controls, and its Port 1 / Port 2 pages.
    ControlsSettings { row: usize },
    ControlsPort { port: usize, row: usize },
    /// Settings > Controls > Hotkeys.
    Hotkeys { row: usize },
    About { row: usize },
    /// X on a cart: its label and shell (runtime/cart_studio.rs).
    CartStudio,
    CartLibrary,
    /// Library > RomM: the server's games to download (runtime/romm.rs).
    Romm,
}

const MENU_TEXT: [&str; 204] = [
    "MENU",                             // 0
    "Library",                          // 1
    "Cart Studio",                      // 2
    "RetroAchievements",               // 3
    "A Select     B Back",              // 4
    "LIBRARY",                          // 5
    "ROM Folder",                      // 6, "Choose ROM Folder" until 2026-12-18
    "Save Folder",                     // 7, "Choose Save Folder" until 2026-12-18
    "Choose Save State Folder",        // 8
    "Refresh Library",                 // 9
    "RetroArch core folders",           // 10
    "CART STUDIO",                      // 11
    "A: Open Cart Studio",             // 12
    "RETROACHIEVEMENTS",               // 13
    "A: RA account / sign in",         // 14
    "SELECT CORE",                      // 15
    "mGBA",                             // 16
    "gpSP",                            // 17
    "A Confirm     B Back",             // 18
    "GAME MENU",                        // 19
    "Resume",                           // 20
    "Save and Eject",                   // 21
    "Save States",                      // 22
    "A Select     B Back",              // 23
    "Choose BIOS Folder",               // 24
    "Settings",                         // 25
    "SETTINGS",                         // 26
    "Fast Forward",                     // 27
    "Fast Forward Sound",               // 28
    "Color Correction",                 // 29
    "Rumble",                           // 30
    "About",                            // 31
    "SCREEN",                           // 32
    "GAMEPLAY",                         // 33
    "GBA Shader",                       // 34
    "GB / GBC Shader",                  // 35
    "GB Palette",                       // 36
    "Rewind",                           // 37
    "X/Y Buttons",                       // 38
    "Auto Save on Eject",               // 39
    "",                                 // 40 retired
    "",                                 // 41 retired
    "",                                 // 42 retired
    "Import Wallpaper",                 // 43
    "",                                 // 44 retired
    "Delete Wallpaper",                 // 45
    "",                                 // 46 retired
    "",                                 // 47 retired
    "Apps",                             // 48
    "Emulation",                        // 49
    "EMULATION",                        // 50
    "Show Stats",                       // 51
    "Frame pacing",                     // 52
    "STANDARD",                         // 53
    "RESPONSIVE",                       // 54
    "Run-Ahead",                        // 55
    "GAME EMULATION",                   // 56
    "Reset to global",                  // 57
    "Status Bar",                       // 58
    "STATUS BAR",                       // 59
    "Wi-Fi",                            // 60
    "Bluetooth",                        // 61
    "App Integrations",                 // 62 legacy
    "Wi-Fi Icon",                       // 63
    "Bluetooth Icon",                   // 64
    "App Icons",                        // 65
    "Multiplayer",                      // 66
    "End Link",                         // 67
    "",                                 // 68 retired: old non-Slot Multiplayer title
    "",                                 // 69 retired: LinkRow::text() is upstream
    "",                                 // 70 retired: LinkRow::text() is upstream
    "",                                 // 71 retired: no extraneous mode heading
    "",                                 // 72 retired: no extraneous mode heading
    "",                                 // 73 retired: LinkStep::line() is upstream
    "",                                 // 74 retired: upstream says Linked
    "",                                 // 75 retired: LinkFail::line() is upstream
    "",                                 // 76 retired: no middle-page helper text
    "",                                 // 77 retired: upstream shows A OK
    "Eject to play solo",               // 78
    "Share Core Saves",                 // 79
    "",                                  // 80 retired: value rendered at right
    "Home Screen",                        // 81, Slot v1.7's General; "Interface" until 2026-12-18
    "HOME SCREEN",                        // 82
    "Wallpaper",                          // 83
    "Wallpaper Tint",                     // 84
    "Theme",                              // 85
    "Recent Games",                       // 86
    "Game Titles",                        // 87
    "GBC Shader",                         // 88
    "GB Shader",                          // 89
    "Bezel",                              // 90
    "Game Boy Advance",                   // 91
    "Game Boy Color",                     // 92
    "Game Boy",                           // 93
    "SOFTWARE UPDATE",                  // 94
    "Check for Updates",                // 95
    "Release Notes",                    // 96
    "Download & Install",              // 97
    "Automatic Checks",                 // 98
    "Up to date",                       // 99
    "New update available",             // 100
    "Checking for updates",             // 101
    "Downloading update",               // 102
    "Unable to check",                  // 103
    "OFF",                              // 104
    "ON",                               // 105
    "Update available",                 // 106
    "SOFTWARE UPDATE  >",              // 107, actionable About row
    "INSTALLED VERSION",                // 108
    "AVAILABLE VERSION",                // 109
    "Install Update",                    // 110
    "UP TO DATE",                        // 111
    "CHECKING...",                       // 112
    "CHECK FAILED",                      // 113
    "DOWNLOADING...",                    // 114
    "AVAILABLE",                         // 115
    "Time Format",                       // 116, Its-TroyM PR #2
    "SYSTEMS",                           // 117
    "Default Core",                      // 118
    "Sun",                               // 119, Boktai's solar sensor
    "Screen Ratio",                       // 120
    "NES",                               // 121
    "Super Nintendo",                    // 122
    "Mega Drive",                        // 123
    "Shader",                            // 124, NES / SNES / Mega Drive
    "Controls",                          // 125, Settings > Controls
    "Frame Blending",                    // 126, Systems / in-game Screen
    "Clock & Battery",                   // 127, Status Bar
    "Icon Row",                          // 128, Status Bar: top or bottom
    "Wi-Fi & Bluetooth",                 // 129
    "App Icons",                         // 130, Status Bar: running apps
    "LCD Effect",                        // 131, Game Boys (Siham 2026-11-09)
    "Dither Blending",                    // 132, Mega Drive GDAPT
    "Shelf",                              // 133, Interface: whose wallpaper
    "Cheats",                             // 134, game menu (Siham 2026-11-09)
    "RomM Server",                        // 135, Library, after Choose ROM Folder
    "Upscaler",                           // 136, GBA Video Screen (Siham 2026-11-10)
    "Sensitivity",                        // 137, tilt and gyro games (Siham 2026-11-12)
    "RG Rotate",                          // 138, Interface, on that console only (Siham 2026-11-14)
    "RG ROTATE",                          // 139
    // 140-141: what the closed Rotate shows in a game and with none
    // (renamed Siham 2026-11-15).
    "Playing",                            // 140
    "Standby",                            // 141
    "Dim After",                          // 142
    "Sleep After",                        // 143
    "Sleep When Closed",                  // 144, the "Lock the screen" right
    "Game Info",                          // 145, Playing's title / time (Siham 2026-11-15)
    "Handheld",                           // 146, Settings: this console's own page (Siham 2026-11-14)
    "HANDHELD \u{b7} RG ROTATE",            // 147
    "WALLPAPER OPTIONS",                  // 148, Interface > Theme > Wallpaper Options
    // 149-152: Library in 2.5 (Siham 2026-11-16)
    "D-Slot Folder",                       // 149, its place at right (Siham 2026-11-19)
    "Saves & States",                     // 150, Library's page
    "SAVES & STATES",                     // 151
    "Sync Saves with RomM",               // 152
    // 153-155: Interface > Wallpaper's looks (Siham 2026-11-19).
    "Blur",                               // 153
    "Halo",                               // 154
    "Tint",                               // 155, Darken in 2.5's first betas
    "3.0 Test Shelf",                     // 156, Interface (3.0.0-cartes1)
    "Master System",                      // 157, Systems (3.0)
    "Game Gear",                          // 158
    "Neo Geo Pocket",                     // 159
    "WonderSwan",                         // 160
    "Lynx",                               // 161
    "Pokemon mini",                       // 162
    "LCD Filter",                         // 163, Pokemon mini (Siham 2026-11-21)
    // 164-166: the 3.0 systems' own options (3.0.0-materials3).
    "Sprite Limit",                       // 164, Master System, Game Gear
    "Language",                           // 165, Neo Geo Pocket
    "LCD Mode",                           // 166, Pokemon mini
    "Palette",                            // 167, WonderSwan, Pokemon mini
    "Hide Left Bar",                      // 168, Master System
    "FM Sound",                           // 169, Master System
    "Screen Shake",                       // 170, Pokemon mini
    "WS Palette",                         // 171, WonderSwan (Siham 2026-11-22)
    "PK Palette",                         // 172, Pokemon mini
    "Bezel",                              // 173, no longer shown (plain Bezel)
    "Sync States with RomM",              // 174, Library > Saves & States (3.0, beta)
    "Hide Side Bars",                     // 175, NES: left and right (Siham 2026-11-23)
    "Audio Filter",                       // 176, NES + WonderSwan optional analogue audio
    "Systems Page",                       // 177, Interface: Scroll, Grid or Carousel (Shelves until D-Slot)
    "Companion",                          // 178, Game Menu: PokeDaisy's companion (X)
    "Quick Menu",                         // 179, Game Menu: PokeDaisy's quick menu (L3)
    "PICO-8",                             // 180, Systems
    "Intro",                              // 181, Screen: PokeDaisy's start-up screens
    "Neo Geo",                            // 182, Systems (3.2)
    "PC Engine",                          // 183
    "BIOS",                               // 184, Neo Geo: AES, MVS or Universe BIOS
    "Region",                             // 185, Neo Geo: Europe, USA or Japan
    "Pad",                                // 186, PC Engine: 2 or 6 buttons
    "Vignette",                           // 187, home consoles: darker edges
    "Curvature",                          // 188, home consoles: a curved tube
    "Emulators",                          // 189, Library: built-in cores or RetroArch
    "Get Apps",                           // 190, Library: install and update apps (Obtainium lists)
    "Artwork",                            // 191, Settings: ES-DE media, ScreenScraper, second screen
    "Search",                             // 192, the main menu's first row (D-Slot)
    "Run Setup Again",                    // 193, Settings: the first-run setup again (D-Slot)
    "Shelf View",                         // 194, Interface: Carousel or Grid (D-Slot)
    // 195-200: Interface > Theme (D-Slot, Dmussi 2026-12-06): the mode,
    // the wallpaper and its colour on one page.
    "THEME",                              // 195
    "Mode",                               // 196
    "Accent Color",                       // 197
    "Wallpaper Options",                  // 198, each shelf's own, blur, import
    "Drawing",                            // 199, Wallpaper Options: whose doodles
    "Bar Color",                          // 200, Wallpaper Options: the slot bar under an accent
    "Random Game",                        // 201, retired: a button in Search now (2026-12-18)
    "Quick Settings",                     // 202, the main menu: Wi-Fi, Bluetooth, DND, brightness, volume
    "Collections",                        // 203, the main menu: the player's own groups of games
];

/// The main menu, six rows so it never scrolls (Diego 2026-12-18): Search
/// (Random Game is a button in its window), Collections, Library (Cart Studio's
/// library is one of its rows), Apps (Get Apps and Emulators lead its
/// grid), Settings (About is its row) and Quick Settings.
const MAIN_MENU_ROWS: [usize; 6] = [SEARCH_ROW, COLLECTIONS_ROW, 1, 48, 25, QUICK_ROW];
/// Collections: MainActivity's window (UI action 156, Collections.kt).
const COLLECTIONS_ROW: usize = 203;
/// Quick Settings: MainActivity's window (UI action 155).
const QUICK_ROW: usize = 202;
/// Search: a window over the menu (MainActivity's UI action 120) that
/// finds a game by its title and moves the shelf to it.
const SEARCH_ROW: usize = 192;
const SEARCH_ACTION: i32 = 120;
/// A main menu row's place, by its label.
fn main_menu_row(label: usize) -> usize {
    MAIN_MENU_ROWS.iter().position(|&r| r == label).unwrap_or(0)
}

// Special racks follow the supported platforms, not hard-coded GB-era indices.
const RECENTS_RACK: usize = Platform::ALL.len();
/// MainActivity's "quiet:" GameError when D-Slot is back from a game it
/// sent to another emulator (RetroArch or a standalone app).
const EXTERNAL_RETURN: &str = "Played in another emulator";
const FAVORITES_RACK: usize = RECENTS_RACK + 1;
/// The 3.0 test shelf (3.0.0-cartes1), after Library > RomM's rack.
const TEST_RACK: usize = Platform::ALL.len() + 4;

/// The 3.0 test shelf's carts (3.0.0-cartes1). Every 3.0 system has real
/// carts since 3.0.0-lynxmini1, so the shelf is empty and Interface no
/// longer offers it.
fn test_carts() -> Vec<dslot_store::Cart> {
    Vec::new()
}

/// SETTING_VALUE_NAMES' "OFF".
const OFF_VALUE: usize = 5;
/// Every Settings value face, by index: setting_face gives these indices.
const SETTING_VALUE_NAMES: [&str; 257] = ["2×", "3×", "4×", "6×", "ON", "OFF",
                              "LCD3x", "Grid", "Dot", "Simpletex",
                              "STANDARD", "RESPONSIVE", "1 FRAME", "2 FRAMES",
                              "DISPLAY SYNC", "TURBO A/B", "A/B",
                              "None", "Random", "Default", "Default Blur",
                              "Dark", "Light", "Low", "Medium", "High", "Custom",
                               "LCD Grid V2", "Grid V2 + GBA", "zfast LCD",
                               "LCD1x", "Simpletex", "AGB-001",
                               "AGS-001", "Sharp Bilinear", "12 HR", "24 HR",
                               "SYNC LAB", "1×", "2×", "3×", "5×", "BUILT-IN",
                               "RA CLOCK LAB", "RETROARCH", "NATIVE",
                               "D-SLOT", "GAME BOY", "POCKET", "COLOR",
                               "mGBA", "gpSP", "Gambatte", "SENSOR",
                               "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
                               "Shelf", "AUTO",
                               "INTEGER", "ORIGINAL RATIO", "STRETCH",
                               "FCEUmm", "Nestopia", "Snes9x", "bsnes",
                               "Genesis Plus GX", "PicoDrive", "Original",
                               "GBA CLASSIC", "GBA", "GBA SP", "GBA ALT",
                               "NES", "NES SILVER",
                               "SNES", "SNES ALT", "SNES SILVER", "SNES SILVER ALT",
                               "GENESIS CLASSIC", "GENESIS", "MEGA DRIVE",
                               "zfast-crt", "GDV Trinitron", "CRT Geom Deluxe", "crt-pi",
                               "fakelottes", "crt-aperture", "MIX", "GHOSTING",
                               "BOTTOM", "TOP", "BOTH", "WI-FI", "BLUETOOTH", "ALL", "RUNNING",
                               "Dot Matrix", "crt-easymode", "crt-hyllian", "SABR",
                               "Super Eagle", "xBR-lv2",
                               "Pixel Transparency", "Sunlight Shimmer",
                               "Dot Matrix Color",
                               "Bilinear", "FSR", "Anime4K Fast", "Anime4K",
                               "MAX", "crt-royale", "OLED",
                               // 121: a shelf showing General's wallpaper.
                               "GENERAL",
                               // 122-123: the wood that was Default until 2.5.
                               "D-Slot", "D-Slot Blur",
                               // 124: the mosaic in a soft glow.
                               "Default Halo",
                               // 125-134 (PERCENT_VALUES): Wallpaper's Blur,
                               // Halo and Tint; 0 % shows OFF (5).
                               "10%", "20%", "30%", "40%", "50%",
                               "60%", "70%", "80%", "90%", "100%",
                               // 135: the Master System and Game Gear's second core.
                               "Gearsystem",
                               // 136, 137: the Neo Geo Pocket's two cores.
                               "Beetle NeoPop", "RACE",
                               // 138, 139: the Lynx's two cores.
                               "Handy", "Beetle Lynx",
                               // 140-148 (OWN_BEZEL_VALUES): slot.'s own 3.0 overlays.
                               "MASTER SYSTEM", "GAME GEAR", "NEO GEO POCKET", "NGP COLOR",
                               "WONDERSWAN", "WONDERSWAN COLOR", "LYNX", "LYNX GOLD",
                               "POKEMON MINI",
                               // 149: Pokemon mini's LCD Filter (Dot Matrix 105, None 17).
                               "Scanlines",
                               // 150-163 (EXTRA_VALUES): the 3.0 systems' own
                               // options; Default (19) leads both palettes.
                               "English", "Japanese",
                               "WonderSwan", "WonderSwan Color", "SwanCrystal",
                               "Old", "Monochrome", "Green", "Red", "Blue", "Sepia",
                               "Analog", "3 Shades", "2 Shades",
                               // 164-168: optional audio coloration; these must stay
                               // before Rotate's 21 terminal values.
                               "RF", "Soft", "MAME", "Nuked", "Analog",
                               // 169-170 (SHELVES_LAYOUT_VALUES): Interface > Shelves.
                               "SCROLL", "GRID",
                               // 171-177 (POKEDAISY_VIEW_VALUES): PokeDaisy's Screen Size,
                               // ZOOM's first step, EXPAND, ORIGINAL, then ZOOM's steps 2 to 5.
                               "ZOOM 1", "EXPAND", "ORIGINAL", "ZOOM 2", "ZOOM 3", "ZOOM 4", "ZOOM 5",
                               // 178-179 (PICO8_CORE_VALUES): PICO-8's two cores.
                               "fake-08", "PICO-8",
                               // 180-183 (NEOGEO_PCE_CORE_VALUES): the Neo Geo's and PC
                               // Engine's cores; 184-187 (NEOGEO_BIOS_VALUES): the Neo
                               // Geo's BIOS (AUTO is 66), a choice whose file is missing.
                               "FinalBurn Neo", "Geolith", "Beetle PCE Fast", "Beetle PCE",
                               "AES", "MVS", "UNIVERSE BIOS", "NO aes.zip",
                               // WATOMSK_3_2_VALUES: Watomsk's Neo Geo,
                               // PC Engine and TurboGrafx-16 overlays.
                               "NEO GEO", "PC ENGINE", "TURBOGRAFX-16",
                               // SPECIFIC_3_2_VALUES: the Neo Geo's Region, the PC
                               // Engine's Pad.
                               "EUROPE", "USA", "JAPAN", "2 BUTTONS", "6 BUTTONS",
                               // CRT_LINE_VALUES: Vignette and Curvature's line,
                               // GDV's -10 .. -1, crt-royale's +1 .. +10 (OFF is 5).
                               "-10", "-9", "-8", "-7", "-6", "-5", "-4", "-3", "-2", "-1",
                               "+1", "+2", "+3", "+4", "+5", "+6", "+7", "+8", "+9", "+10",
                               // PICO8_BEZEL_VALUES: PICO-8's Palette overlay
                               // (Pocket and Color are the Game Boy's names).
                               "PALETTE",
                               // THEME_VALUES: Interface > Theme. Accent Color's
                               // OFF (no accent) and dslot_ui::ACCENTS;
                               // the Default wallpaper's name; Bar Color's two;
                               // Drawing's each system's own.
                               // ACCENT_STRIPES_VALUE, STRIPES_VALUE: the Stripes wallpapers.
                               "Accent Stripes", "Stripes",
                               "OFF", "YELLOW", "ORANGE", "RED", "PINK", "PURPLE", "BLUE", "TEAL",
                               "GREEN", "GREY", "DOODLES", "WALLPAPER", "THEME", "EACH SYSTEM",
                               // COVER_FLOW_VALUE, LIST_VALUE: Shelf View's
                               // Cover Flow and List.
                               "COVER FLOW", "LIST",
                               // SHELF_VIEW_VALUE: Interface > Shelf View's
                               // Carousel (its Grid is Shelves' GRID).
                               "CAROUSEL",
                               // RG Rotate (ROTATE_VALUES on): keep these 21 last.
                               "INSERTED CART", "FULL CART", "LAST FRAME",
                               "DRIFTING SHELF", "LAST PLAYED", "RANDOM CART", "BLACK",
                               "5 S", "10 S", "15 S", "30 S", "1 MIN", "2 MIN", "5 MIN", "NEVER",
                               "NEEDS SWIPE LOCK", "DIGITAL CLOCK", "ANALOG CLOCK",
                               // 18-20: Game Info.
                               "TITLE", "TIME", "ALL"];
/// The first of the 3.0 systems' own option values in SETTING_VALUE_NAMES.
const EXTRA_VALUES: usize = 150;
/// NES/WonderSwan filter and Mega Drive FM values (before Rotate values).
const AUDIO_OPTION_VALUES: usize = EXTRA_VALUES + 14;
/// Interface > Shelves' Scroll and Grid in SETTING_VALUE_NAMES.
const SHELVES_LAYOUT_VALUES: usize = AUDIO_OPTION_VALUES + 5;

/// The first RG Rotate value in SETTING_VALUE_NAMES.
const ROTATE_VALUES: usize = SETTING_VALUE_NAMES.len() - 21;
/// Interface > Shelf View's Carousel in SETTING_VALUE_NAMES, just before
/// the RG Rotate's values.
const SHELF_VIEW_VALUE: usize = ROTATE_VALUES - 1;
/// Interface > Theme's values, just before it: SYSTEM and the nine accents,
/// DOODLES, Bar Color's WALLPAPER and THEME, Drawing's EACH SYSTEM.
const THEME_VALUES: usize = SHELF_VIEW_VALUE - 16;
const LIST_VALUE: usize = SHELF_VIEW_VALUE - 1;
const COVER_FLOW_VALUE: usize = SHELF_VIEW_VALUE - 2;
const DOODLES_VALUE: usize = THEME_VALUES + 10;
/// Wallpaper's Stripes, just before the theme's values.
const STRIPES_VALUE: usize = THEME_VALUES - 1;
const ACCENT_STRIPES_VALUE: usize = THEME_VALUES - 2;
const BAR_VALUES: usize = THEME_VALUES + 11;
const EACH_SYSTEM_VALUE: usize = THEME_VALUES + 13;
const _: () = assert!(dslot_ui::ACCENTS.len() == 9);
/// Library's values (2.5): where the slot. folder is, and RomM's sync
/// before RomM is connected.
const LIBRARY_VALUE_NAMES: [&str; 3] = ["INTERNAL STORAGE", "SD CARD", "NEEDS ROMM"];
/// Values' short forms, shown only where the whole one has no room even
/// 10 % smaller (the RG Rotate, Siham 2026-11-19); others scroll.
const SHORT_VALUES: [(&str, &str); 3] = [
    ("ORIGINAL RATIO", "ORIG. RATIO"),
    ("INTERNAL STORAGE", "INTERNAL"),
    ("Genesis Plus GX", "GPGX"),
];
/// Labels too long for their value on a narrow screen (the RG Rotate's
/// square one, Siham 2026-11-19).
/// One line for the second display: tabs and newlines in a title would
/// break Kotlin's split, so they become spaces.
fn selected_cart_line(platform: &str, title: &str, uri: &str, dir: &str) -> String {
    let clean = |text: &str| text.replace(['\t', '\n', '\r'], " ");
    format!("{}\t{}\t{}\t{}", clean(platform), clean(title), clean(uri), clean(dir))
}

/// The shelves page's highlighted shelf for the second display: five
/// fields, the first "@system" (a cart's line has four).
fn selected_system_line(name: &str, dir: &str, games: usize, kind: &str) -> String {
    format!("@system\t{name}\t{dir}\t{games}\t{kind}")
}

#[cfg(test)]
#[test]
fn selected_system_line_is_told_from_a_cart() {
    let line = selected_system_line("PlayStation", "PSX", 12, "system");
    assert_eq!(line.split('\t').collect::<Vec<_>>(), ["@system", "PlayStation", "PSX", "12", "system"]);
}

#[cfg(test)]
#[test]
fn selected_menu_line_carries_the_row_and_the_shelfs_game() {
    let cart = selected_cart_line("Nintendo DS", "Mario Kart DS", "content://a/b", "NDS");
    let line = selected_menu_line("Settings", "Theme", menu_help("Theme"), Some(cart));
    let parts: Vec<&str> = line.split('\t').collect();
    assert_eq!(&parts[..3], ["@menu", "Settings", "Theme"]);
    assert!(!parts[3].is_empty(), "Theme has an explanation");
    assert_eq!(&parts[4..], ["Nintendo DS", "Mario Kart DS", "content://a/b", "NDS"]);
    // Every main menu, Library and Settings row says what it does.
    for &label in MAIN_MENU_ROWS.iter().chain(LIBRARY_ROWS.iter()).chain(SETTINGS_ROWS.iter()) {
        assert!(!menu_help(MENU_TEXT[label]).is_empty(), "{} has no explanation", MENU_TEXT[label]);
    }
}

#[cfg(test)]
#[test]
fn selected_cart_line_keeps_three_fields() {
    let line = selected_cart_line("Game Boy Advance", "Zelda\tMinish", "content://x/y", "GBA");
    assert_eq!(line.split('\t').collect::<Vec<_>>(), ["Game Boy Advance", "Zelda Minish", "content://x/y", "GBA"]);
}

/// A menu page's highlighted row for the second display (Diego
/// 2026-12-18): "@menu", the page, the row, what it does, then the shelf's
/// cart line (its four fields) when there is one.
fn selected_menu_line(page: &str, label: &str, help: &str, cart: Option<String>) -> String {
    let clean = |text: &str| text.replace(['\t', '\n', '\r'], " ");
    let mut line = format!("@menu\t{}\t{}\t{}", clean(page), clean(label), clean(help));
    if let Some(cart) = cart { line.push('\t'); line.push_str(&cart); }
    line
}

/// What a menu row does, a sentence or two for the second screen; empty
/// for a row that needs none.
fn menu_help(label: &str) -> &'static str {
    match label {
        "Search" => "Find a game by its name and jump to it on the shelf. Random Game picks one for you.",
        "Collections" => "Your own groups of games, from any system, in the order you like.",
        "Library" => "Where your games and saves live: folders, RomM and Cart Studio.",
        "Apps" => "Your Android apps, with Get Apps and Emulators first.",
        "Settings" => "Theme, home screen, artwork, controls and more.",
        "Quick Settings" => "Brightness, volume, Wi-Fi and the other quick switches.",
        "D-Slot Folder" => "One folder for D-Slot's own files: art, saves, themes and settings.",
        "ROM Folder" => "The folder D-Slot looks in for your games.",
        "Saves & States" => "Where saves are kept, and syncing them with RomM.",
        "RomM Server" => "Browse and download games from your RomM server.",
        "Cart Studio" => "Every cart's label and shell, to change one or many at once.",
        "Refresh Library" => "Look through the ROM folder again for games added or removed.",
        "Save Folder" => "The folder RetroArch and D-Slot keep game saves in.",
        "Sync Saves with RomM" => "Send saves to your RomM server and bring them back on other devices.",
        "Theme" => "Light or dark, the wallpaper, and the accent colour.",
        "Home Screen" => "How the shelf looks: carousel or grid, recent games, titles and the status bar.",
        "Artwork" => "Box art, screenshots and the second screen's game pages.",
        "Controls" => "Button layout for each controller, and hotkeys in games.",
        "About" => "D-Slot's version, and updates when one is waiting.",
        "Run Setup Again" => "The first-run setup: folders, emulators and artwork, one step at a time.",
        "Handheld" => "Sleep, standby and what this handheld does when it is closed.",
        "Shelf View" => "Carts on a carousel, or a grid of covers.",
        "Recent Games" => "A shelf of the games you played last.",
        "Game Titles" => "Show each game's name under its cart.",
        "Systems Page" => "The page of all your systems: scroll, grid, or off.",
        "Status Bar" => "The clock, battery and icons along the top of the shelf.",
        "Clock & Battery" => "Where the clock and battery sit.",
        "Icon Row" => "Whether the status icons sit at the top or the bottom.",
        "Wi-Fi & Bluetooth" => "Show Wi-Fi and Bluetooth in the status bar.",
        "App Icons" => "Show the apps that are running in the status bar.",
        "Mode" => "Dark, Light, OLED or Original.",
        "Wallpaper" => "The picture behind the shelf and these menus.",
        "Accent Color" => "The colour of highlights and bars.",
        "Wallpaper Options" => "Blur, tint and each shelf's own wallpaper.",
        _ => "",
    }
}

fn narrow_label(label: &str) -> &str {
    if out_w() >= 600 { return label; }
    match label {
        "Fast Forward Sound" => "FF Sound",
        "Sync Saves with RomM" => "Sync with RomM",
        "Sync States with RomM" => "Sync States",
        "Wi-Fi & Bluetooth" => "Wi-Fi & BT",
        _ => label,
    }
}
/// The slot. folder's place: 0 none, 1 internal storage, 2 SD card.
static SLOT_FOLDER: AtomicU8 = AtomicU8::new(0);
/// The slot. folder's first copy under way: its percent, -1 none.
static SLOT_FOLDER_COPY: std::sync::atomic::AtomicI32 = std::sync::atomic::AtomicI32::new(-1);
/// The task pill (beta39): Android's long tasks, most important first, a
/// line each, "kind<TAB>progress<TAB>words" (progress -1 for none); its
/// revision changes with it.
static TASK_PILL: Mutex<String> = Mutex::new(String::new());
static TASK_PILL_REV: AtomicU64 = AtomicU64::new(0);
/// Android saw a touchscreen among the input devices (beta41): Controls
/// shows Touchscreen only then. True until known.
static HAS_TOUCHSCREEN: AtomicBool = AtomicBool::new(true);
/// Wi-Fi and Bluetooth's width on the status line, from Android.
static STATUS_ICONS_W: AtomicU32 = AtomicU32::new(0);
/// When the GL surface was last made (uptime ms), until its first frame is
/// drawn and timed: after sleep, how long the screen stays black (beta43).
static FIRST_FRAME_SINCE: std::sync::atomic::AtomicI64 = std::sync::atomic::AtomicI64::new(0);
/// The last frame drawn (uptime ms): a frame after a long gap (sleep, the
/// screen off) is written down with its gap.
static LAST_FRAME_AT: std::sync::atomic::AtomicI64 = std::sync::atomic::AtomicI64::new(0);
const TASK_PROBLEM: u8 = 0;
const TASK_COPY: u8 = 1;
const TASK_DOWNLOADS: u8 = 3;
const TASK_SCAN: u8 = 5;
/// Sync Saves with RomM: 0 RomM not connected, 1 off, 2 on.
static ROMM_SYNC: AtomicU8 = AtomicU8::new(0);
/// The ROM folder's SD card isn't in this handheld.
static ROMS_MISSING: AtomicBool = AtomicBool::new(false);
/// Carts whose SD card is out: grey, as a handheld switched off, opaque
/// (Siham 2026-11-18). Lighter than beta38's (Siham 2026-11-19, beta39):
/// "D" over a light ground, "C" over a dark one, which look alike there.
const MISSING_INK_LIGHT: dslot_gfx::InkMap = dslot_gfx::InkMap { paper: [0.36, 0.36, 0.37], ink: [0.80, 0.80, 0.82] };
const MISSING_INK_DARK: dslot_gfx::InkMap = dslot_gfx::InkMap { paper: [0.22, 0.22, 0.23], ink: [0.68, 0.68, 0.70] };
const MISSING_FADE_S: f32 = 0.3;
/// Settings > Interface > RG Rotate: its rows and their keys (85, Sleep
/// When Closed, is Android's "Lock the screen" right, not a setting).
/// Game Info (84) right under Playing, which it shows on; Animations are
/// always on (Siham 2026-11-15).
const ROTATE_ROWS: [usize; 6] = [140, 145, 141, 142, 143, 144];
const ROTATE_KEYS: [usize; 6] = [80, 84, 81, 82, 83, 85];
/// Sleep When Closed (RG Rotate): 0 off, 1 on (slot. holds Android's "Lock
/// the screen" right), 2 on but the Rotate has no lock screen to sleep under.
pub(crate) static ROTATE_SLEEP_STATE: AtomicU8 = AtomicU8::new(0);
/// RG Rotate's dim and sleep delays in s, packed dim << 16 | sleep, bit 30
/// the black cover with no game, bit 31 animations on.
pub(crate) static ROTATE_DELAYS: AtomicU32 = AtomicU32::new(15 << 16 | 60 | 1 << 31);

/// An Anbernic RG Rotate (ro.product.model "RG Rotate", Siham's, 2026-11-14).
fn rg_rotate() -> bool {
    DEVICE_NAME.lock().unwrap_or_else(|e| e.into_inner()).1.contains("RG Rotate")
}

/// A near-square panel (the RG Rotate, the Retroid Pocket Classic): no room
/// on the console bar for the clock, battery or icons, so they stay on top
/// and Status Bar doesn't offer the bar (Siham 2026-11-14). 4:3 still does.
fn near_square_panel() -> bool {
    let packed = PANEL_SIZE.load(Ordering::Acquire);
    let (w, h) = ((packed >> 32) as u32, packed as u32);
    if w == 0 || h == 0 { return false; }
    (w.max(h) as f32 / w.min(h) as f32) < 1.25
}

/// The RG Rotate's close and open animations, in s.
const LID_ANIMATION_S: f32 = 0.45;

/// A draw scaled `k` times about (`cx`, `cy`), moved down `dy`, faded.
/// The closed Rotate's clocks, in canvas units (480 high). Faces are drawn
/// LID_CLOCK_FINE times finer than the status bar's, so they stay sharp.
const LID_CLOCK_FINE: u32 = 8;
/// Digital Clock: the time's middle and size.
const LID_DIGITAL_CLOCK_Y: f32 = 190.0;
const LID_DIGITAL_CLOCK_SCALE: f32 = 5.0;
/// Analog Clock: the dial's size and top.
const LID_DIAL_SIZE: f32 = 290.0;
const LID_DIAL_TOP: f32 = 52.0;
const LID_DATE_SCALE: f32 = 1.5;
const LID_BATTERY_SCALE: f32 = 1.4;

fn lid_place(draw: Draw, cx: f32, cy: f32, k: f32, dy: f32, fade: f32) -> Draw {
    let place = |x: f32, y: f32, w: f32, h: f32| (cx + (x - cx) * k, cy + (y - cy) * k + dy, w * k, h * k);
    match draw {
        Draw::Rect { x, y, w, h, colour } => {
            let (x, y, w, h) = place(x, y, w, h);
            Draw::Rect { x, y, w, h, colour: [colour[0], colour[1], colour[2], colour[3] * fade] }
        }
        Draw::Tex { x, y, w, h, tex, alpha } => {
            let (x, y, w, h) = place(x, y, w, h);
            Draw::Tex { x, y, w, h, tex, alpha: alpha * fade }
        }
        Draw::Turned { x, y, w, h, tex, alpha, turn } => {
            let (x, y, w, h) = place(x, y, w, h);
            Draw::Turned { x, y, w, h, tex, alpha: alpha * fade, turn }
        }
        other => other,
    }
}

fn interface_rows() -> (&'static [usize], &'static [usize]) {
    if near_square_panel() { (&INTERFACE_ROWS[2..], &INTERFACE_KEYS[2..]) }
    else { (&INTERFACE_ROWS, &INTERFACE_KEYS) }
}

/// The value face (an index in SETTING_VALUE_NAMES) a Settings key shows,
/// None for an action-only row. Every key a menu lists must have one: the
/// test every_settings_row_shows_its_value checks all menus on all screens.
fn setting_face(key: usize, settings: &Settings) -> Option<usize> {
    Some(match key {
        13 => match (settings.show_wifi, settings.show_bluetooth) {
            (true, true) => 100, (true, false) => 101, (false, true) => 102, (false, false) => 5,
        },
        14 => if settings.show_bluetooth { 4 } else { 5 },
        15 => match (settings.show_integrations, settings.apps_running_only) {
            (false, _) => 5, (true, false) => 103, (true, true) => 104,
        },
        32 => if settings.clock_on_top { 99 } else { 98 },
        33 => if settings.icons_on_bottom { 98 } else { 99 },
        16 => match &settings.wallpaper {
            crate::settings::WallpaperPick::None => 17,
            crate::settings::WallpaperPick::Random => 18,
            crate::settings::WallpaperPick::Shelf => 65,
            crate::settings::WallpaperPick::Default => DOODLES_VALUE,
            crate::settings::WallpaperPick::Blur => 20,
            crate::settings::WallpaperPick::Halo => HALO_WALLPAPER_VALUE,
            crate::settings::WallpaperPick::Slot => SLOT_WALLPAPER_VALUE,
            crate::settings::WallpaperPick::SlotBlur => SLOT_BLUR_WALLPAPER_VALUE,
            crate::settings::WallpaperPick::Stripes => STRIPES_VALUE,
            crate::settings::WallpaperPick::AccentStripes => ACCENT_STRIPES_VALUE,
            crate::settings::WallpaperPick::File(_) => 26,
        },
        17 => match settings.wallpaper_tint {
            crate::settings::WallpaperTint::Off => 5,
            crate::settings::WallpaperTint::Low => 23,
            crate::settings::WallpaperTint::Medium => 24,
            crate::settings::WallpaperTint::High => 25,
        },
        18 => match settings.appearance {
            crate::settings::Appearance::Dark => 21,
            crate::settings::Appearance::Light => 22,
            crate::settings::Appearance::Original => 76,
            crate::settings::Appearance::Oled => 120,
        },
        19 => if settings.show_recents {4}else{5},
        20 => if settings.show_titles {4}else{5},
        // Theme: Light, Medium, Dark, OLED, Original.
        THEME_MODE_KEY => [22, 24, 21, 120, 76][settings.theme_mode()],
        ACCENT_KEY => THEME_VALUES + usize::from(settings.mosaic_accent).min(dslot_ui::ACCENTS.len()),
        BAR_COLOUR_KEY => BAR_VALUES + usize::from(settings.theme_bar),
        // A system's drawing shows its shelf's name (value_face).
        DRAWING_KEY => EACH_SYSTEM_VALUE,
        SHELVES_LAYOUT_KEY if settings.shelves_off => OFF_VALUE,
        SHELVES_LAYOUT_KEY if settings.shelves_row => SHELF_VIEW_VALUE,
        SHELVES_LAYOUT_KEY => SHELVES_LAYOUT_VALUES + usize::from(settings.shelves_grid),
        SHELF_VIEW_KEY => match settings.shelf_view {
            crate::settings::ShelfView::Carousel => SHELF_VIEW_VALUE,
            crate::settings::ShelfView::Grid => SHELVES_LAYOUT_VALUES + 1,
            crate::settings::ShelfView::List => LIST_VALUE,
            crate::settings::ShelfView::CoverFlow => COVER_FLOW_VALUE,
        },
        28 => if settings.time_format==crate::settings::TimeFormat::TwelveHour
            {35}else{36},
        80 => ROTATE_VALUES + usize::from(settings.rotate_game_cover.min(2)),
        81 => match settings.rotate_shelf_cover {
            4 => ROTATE_VALUES + 16, 5 => ROTATE_VALUES + 17,
            n => ROTATE_VALUES + 3 + usize::from(n.min(3)) },
        82 => ROTATE_VALUES + 7 + usize::from(settings.rotate_dim.min(3)),
        83 => match settings.rotate_delays().1 { 30 => ROTATE_VALUES + 10, 60 => ROTATE_VALUES + 11,
            120 => ROTATE_VALUES + 12, 300 => ROTATE_VALUES + 13, _ => ROTATE_VALUES + 14 },
        // Game Info: Off, Title, Time, All.
        84 => match settings.rotate_game_info { 0 => 5, n => ROTATE_VALUES + 17 + usize::from(n.min(3)) },
        85 => match ROTATE_SLEEP_STATE.load(Ordering::Acquire) {
            1 => 4, 2 => ROTATE_VALUES + 15, _ => 5 },
        _ => return None,
    })
}

/// The library's carts by system shelf, and the GBA Video carts (their own
/// shelf, behind the GBA's, as slot. original 1.15), each with its
/// app-private label path.
fn library_carts(library: Option<&[RomEntry]>, root: Option<&std::path::Path>)
    -> (Vec<Vec<dslot_store::Cart>>, Vec<dslot_store::Cart>)
{
    let mut grouped = library.map(|entries| {
        if let Some(root) = root {
            carts_by_platform(&crate::library::load_shell_profiles(root, entries))
        } else { carts_by_platform(entries) }
    }).unwrap_or_else(|| std::array::from_fn(|_| Vec::new()));
    let (video, gba): (Vec<dslot_store::Cart>, Vec<dslot_store::Cart>) =
        std::mem::take(&mut grouped[Platform::Gba as usize]).into_iter()
            .partition(carousel_delete::is_gba_video);
    grouped[Platform::Gba as usize] = gba;
    let mut systems: Vec<Vec<dslot_store::Cart>> = grouped.into_iter().collect();
    systems.push(video);
    if let Some(root) = root {
        // Labels by each game's portable name (2.5); a 2.4 label, named by
        // the Android address, is carried over. One listing of the folder
        // rather than a check per cart (thousands at startup).
        let keys = crate::library::game_keys(library.unwrap_or_default());
        let labels = root.join("Labels");
        let present: std::collections::HashSet<std::ffi::OsString> = std::fs::read_dir(&labels)
            .map(|dir| dir.flatten().map(|f| f.file_name()).collect()).unwrap_or_default();
        for cart in systems.iter_mut().flatten() {
            let uri = cart.rom.to_string_lossy().into_owned();
            let name = keys.get(&uri).map(String::as_str).unwrap_or(&uri);
            let filename = format!("{}.png", core_selection::key_of_name(name));
            let legacy = format!("{}.png", core_selection::legacy_key(&uri));
            if !present.contains(std::ffi::OsStr::new(&filename))
                && present.contains(std::ffi::OsStr::new(&legacy)) {
                core_selection::carry(&labels.join(&legacy), &labels.join(&filename));
            }
            // Only app-private labels are used; never rewrite ROMs.
            cart.label = Some(labels.join(filename));
        }
        // A Master System or Game Gear cart whose game has kept a battery
        // save shows its battery, as the known ones do (Siham 2026-11-22).
        let saved: std::collections::HashSet<std::ffi::OsString> = ["Genesis Plus GX", "Gearsystem"]
            .iter().flat_map(|core| std::fs::read_dir(root.join("Saves").join(core)).into_iter().flatten())
            .flatten().map(|f| f.file_name()).collect();
        for platform in [Platform::Sms, Platform::Gg] {
            for cart in systems[platform as usize].iter_mut().filter(|cart| !cart.battery) {
                cart.battery = saved.contains(std::ffi::OsStr::new(&format!("{}.srm", cart.stem)));
            }
        }
    }
    let video = systems.pop().unwrap_or_default();
    (systems, video)
}

/// Interface > Wallpaper > Shelf's value: GENERAL or a shelf name.
const SHELF_PICK_KEY: usize = 101;
/// "GENERAL" among the setting values: a shelf showing General's wallpaper.
const GENERAL_VALUE: usize = 121;
/// About's X: MainActivity saves slot.'s logs where the player picks (#107).
const EXPORT_LOGS_ACTION: i32 = 80;
/// Wallpaper slot. and slot. Blur's value faces.
const SLOT_WALLPAPER_VALUE: usize = 122;
const SLOT_BLUR_WALLPAPER_VALUE: usize = 123;
const HALO_WALLPAPER_VALUE: usize = 124;
/// Interface > Wallpaper > Wallpaper's value: the edited shelf's own
/// wallpaper (GENERAL when it shows General's), or General's.
const WALLPAPER_PICK_KEY: usize = 103;

/// Settings (Diego 2026-12-18): Theme (one page up from Interface),
/// Interface, Artwork, Controls, About, Setup Wizard, then Handheld on a
/// console with a page of its own (the RG Rotate). Status Bar is under
/// Interface (Siham 2026-11-14).
const SETTINGS_ROWS: [usize; 7] = [85, 81, ARTWORK_ROW, 125, 31, SETUP_WIZARD_ROW, 146];
/// Settings > Setup Wizard: the first-run setup's windows again
/// (MainActivity's UI action 140), which send ExternalReturn when they close.
const SETUP_WIZARD_ROW: usize = 193;
const SETUP_WIZARD_ACTION: i32 = 140;
/// Settings > Artwork: a window (MainActivity's UI action 92) for the ES-DE
/// media folder, the ScreenScraper account and the second screen.
const ARTWORK_ROW: usize = 191;
const ARTWORK_ACTION: i32 = 92;
/// LAUNCH WITH: the selected cart's own emulator or RetroArch core, a
/// window over the shelf (MainActivity's UI action 100).
const LAUNCH_WITH_ACTION: i32 = 100;
fn settings_rows() -> &'static [usize] {
    settings_rows_for(rg_rotate())
}
fn settings_rows_for(rotate: bool) -> &'static [usize] {
    // Handheld is last, on the RG Rotate only.
    if rotate { &SETTINGS_ROWS } else { &SETTINGS_ROWS[..SETTINGS_ROWS.len() - 1] }
}
/// A Settings row's place on the page, by its label (the first row when
/// this page doesn't show it).
fn settings_row(label: usize) -> usize {
    settings_rows().iter().position(|&r| r == label).unwrap_or(0)
}

/// Settings > Interface: Shelf View (Carousel or Grid), Recents, Game
/// Titles, Systems Page (Scroll, Grid or Off), Status Bar (its page).
/// Theme is Settings' own row now (Diego 2026-12-18).
/// 3.0 Test Shelf (156) left it in 3.0.0-lynxmini1: no test cart is left.
const INTERFACE_PAGE_ROWS: [usize; 5] = [SHELF_VIEW_ROW, 86, 87, 177, 58];
const INTERFACE_PAGE_KEYS: [usize; 5] = [SHELF_VIEW_KEY, 19, 20, SHELVES_LAYOUT_KEY, usize::MAX];
/// Interface > Theme (D-Slot, Dmussi 2026-12-06): Mode, Wallpaper (General's),
/// Accent Color, and Wallpaper Options for the rest (each shelf's own,
/// Blur, Halo, Drawing, Bar Color, Import, Delete).
const THEME_HEADING: usize = 195;
const THEME_MODE_ROW: usize = 196;
const ACCENT_ROW: usize = 197;
const WALLPAPER_OPTIONS_ROW: usize = 198;
const DRAWING_ROW: usize = 199;
const BAR_COLOUR_ROW: usize = 200;
const THEME_MODE_KEY: usize = 180;
const ACCENT_KEY: usize = 181;
const DRAWING_KEY: usize = 182;
const BAR_COLOUR_KEY: usize = 183;
const THEME_ROWS: [usize; 4] = [THEME_MODE_ROW, 83, ACCENT_ROW, WALLPAPER_OPTIONS_ROW];
const THEME_KEYS: [usize; 4] = [THEME_MODE_KEY, 16, ACCENT_KEY, usize::MAX];
/// Wallpaper Options' row on Theme, where its B comes back.
const THEME_OPTIONS_ROW: usize = 3;
/// Interface > Shelf View: its row's label and its value's key.
const SHELF_VIEW_ROW: usize = 194;
const SHELF_VIEW_KEY: usize = 190;
/// Interface > Shelves' value.
/// (161 is PokeDaisy's Intro, 162 the Neo Geo BIOS, settings::NEOGEO_BIOS_KEY.)
const SHELVES_LAYOUT_KEY: usize = 160;
const INTERFACE_STATUS_ROW: usize = 4;
/// Settings > Interface > Wallpaper (Engine::wallpaper_rows): Shelf
/// (General or a shelf), its Wallpaper, Blur, then Halo with Default or
/// Tint (idle but for an image), Import, Delete.
const BLUR_ROW: usize = 153;
const HALO_ROW: usize = 154;
const DARKEN_ROW: usize = 155;
const BLUR_KEY: usize = 104;
const HALO_KEY: usize = 105;
const DARKEN_KEY: usize = 106;
/// "10%" among the setting values; 20 % to 100 % follow.
const PERCENT_VALUES: usize = 125;
/// A look's value face: OFF at 0 %, then 10 % to 100 %.
fn percent_value(percent: u8) -> usize {
    match percent.min(100) / 10 { 0 => 5, tens => PERCENT_VALUES + usize::from(tens) - 1 }
}

/// Library, six rows so it never scrolls (Diego 2026-12-18): D-Slot Folder,
/// ROM, Saves & States, RomM Server, Cart Studio, Refresh Library. Emulators
/// and Get Apps lead the Apps grid now.
const LIBRARY_ROWS: [usize; 6] = [149, 6, 150, 135, 2, 9];
fn library_rows() -> &'static [usize] {
    &LIBRARY_ROWS
}
/// A Library row's place on the page, by its label.
fn library_row(label: usize) -> usize {
    library_rows().iter().position(|&r| r == label).unwrap_or(0)
}
/// D-Slot Folder: first on both pages, its place shown at right.
const LIBRARY_SLOT_ROW: usize = 0;
/// Library's rows by label.
const LIBRARY_ROM_FOLDER: usize = 6;
const LIBRARY_SAVES: usize = 150;
/// Cart Studio's library: every cart's label and shell.
const LIBRARY_CART_STUDIO: usize = 2;
const LIBRARY_ROMM: usize = 135;
const LIBRARY_REFRESH: usize = 9;
/// Library > Saves & States: the Save Folder (where RetroArch keeps its
/// saves, synced with RomM) and Sync Saves with RomM.
const SAVES_ROWS: [usize; 2] = [7, 152];
/// Saves & States' rows by label.
const SAVES_SAVE_FOLDER: usize = 7;
const SAVES_ROMM: usize = 152;
fn saves_rows() -> &'static [usize] {
    &SAVES_ROWS
}
/// A Saves & States row's place on the page, by its label.
fn saves_row(label: usize) -> Option<usize> {
    saves_rows().iter().position(|&r| r == label)
}
/// The row at `at` is one of the page's toggles.
fn saves_row_toggles(at: usize) -> bool {
    matches!(saves_rows().get(at).copied(), Some(SAVES_ROMM))
}

/// Settings > Status Bar (Siham 2026-11-09).
const INTERFACE_ROWS: [usize; 5] = [127, 128, 129, 130, 116];
const INTERFACE_KEYS: [usize; 5] = [32, 33, 13, 15, 28];

#[derive(Clone,Copy)]
struct ClearMaterial {
    key:(usize,usize),
    tex:[dslot_gfx::TexId;3], // official back -> PCB -> plastic front
}

struct Engine {
    gpu: Compositor,
    size: (u32, u32),
    shelves: Vec<Shelf>,
    active: usize,
    inserted: bool,
    progress: f32,
    // Original slot. 300ms/6px refusal shake; shelf visuals only.
    refusal: Option<dslot_ui::Refusal>,
    insert_started: Option<Instant>,
    born: Instant,
    last: Instant,
    library_version: u64,
    /// Built from a real library (an empty one too), not the placeholder
    /// of a cold start before the cached library came: its shelves can take
    /// new games in place, with no 5 s rebuild (RomM's first games).
    has_library: bool,
    texture_cache: VecDeque<(usize, usize, dslot_gfx::TexId)>,
    /// Labels that arrived (the label search, RomM), each redrawn on its
    /// cart one per frame when the shelf isn't moving: no wait for a still
    /// carousel or a closed menu (RetroPup's video, 2026-11-16).
    relabel: VecDeque<String>,
    /// Carts whose new label is being drawn by the raster workers: their
    /// old face stays on the shelf until the new one replaces it (beta41).
    relabelled: Vec<(usize, usize)>,
    last_cart_navigation: Instant,
    cart_render: CartRender,
    clear_material: Option<ClearMaterial>,
    // Settings > Controls: who plays on which port, and Port 2's buttons.
    controls: crate::controls::Controls,
    pad_devices: Vec<crate::controls::Device>,
    pad_held: crate::controls::Held,
    controls_listen: Option<crate::controls::Listen>,
    /// Settings > Controls > Hotkeys: the Hotkey Button heard, now its key.
    hk_listen_mod: bool,
    controls_faces: std::collections::HashMap<String, (dslot_gfx::TexId, u32, u32)>,
    controls_spare_faces: Vec<dslot_gfx::TexId>,
    controls_hint_faces: std::collections::HashMap<(&'static str, &'static str), (dslot_gfx::TexId, u32)>,
    /// Each legend's twin for Light and Original: the keycap as drawn, the
    /// word in the page's ink (menu_look::theme_hints).
    ink_hints: Vec<menu_look::InkHint>,
    /// The ink those twins are written in (None: the white of Dark).
    hint_ink: Option<[u8; 3]>,
    hint_swap_ab: bool,
    controls_view: controls_ui::ControlsView,
    // A key came from the handheld's own controls this session.
    builtin_seen: bool,
    // Bumped on every Controls change: the game's layouts are resolved
    // again (with the X/Y Buttons setting they were resolved with).
    controls_rev: u64,
    awaiting_game: bool,
    requested_uri: Option<String>,
    external_pending: bool,
    overlay: ShelfOverlay,
    /// Where SELECT opened the main menu: None the shelf, Some(rack) the
    /// shelves page on that tile. Closing the menu goes back there.
    menu_origin: Option<usize>,
    studio: Option<cart_studio::Studio>,
    cart_library: Option<cart_library::CartLibrary>,
    /// Library > RomM's page, kept between visits (the server's list).
    romm: Option<romm::RommPage>,
    /// L2 / R2 on the carousel: delete held, GBA Video tapped.
    triggers: carousel_delete::Triggers,
    touch: Option<touch::Touch>,
    shelves_grid: shelves_grid::GridState,
    profile_page: profile_page::State,
    community_page: community_page::State,
    shelf_badge: shelf_badge::State,
    /// The shelf drawn as a grid (Interface > Shelf View).
    shelf_grid: shelf_grid::ShelfGrid,
    shelf_list: shelf_list::ShelfList,
    /// The cart flying between the shelf and Cart Studio (cart_studio.rs).
    studio_flight: Option<cart_studio::StudioFlight>,
    /// A long press on a side cart: Cart Studio once it reaches the middle.
    studio_when_settled: bool,
    /// The GBA Video shelf was the one of the two used last.
    gba_video: bool,
    /// Textures Cart Studio drew its small carts in, free to draw again.
    studio_pool: Vec<dslot_gfx::TexId>,
    settings: Settings,
    /// The whole-library disk fill (3.2 perf): the next system shelf and
    /// cart to draw into the disk cache, how many carts the pass covers
    /// (a new count starts it again) and how many it has sent.
    disk_fill: (usize, usize, usize, usize),
    wallpaper_texture: Option<dslot_gfx::TexId>,
    /// Liquid glass (Diego 2026-12-18): the wallpaper blurred far, for the
    /// menus to show through, and the glass panel laid over it.
    glass_backdrop: Option<dslot_gfx::TexId>,
    glass_panel: Option<dslot_gfx::TexId>,
    wallpaper_personal: bool,
    /// How light the wallpaper is behind the status bar's top line.
    wallpaper_top_luma: Option<f32>,
    /// Shelf wallpaper: one texture per shelf, decoded off the GL thread.
    shelf_wallpaper_texs: Vec<Option<dslot_gfx::TexId>>,
    shelf_wallpaper_ready: Vec<bool>,
    shelf_wallpaper_luma: Vec<Option<f32>>,
    /// A shelf's own wallpaper is an image (its Tint shades it).
    shelf_wallpaper_personal: Vec<bool>,
    shelf_wallpaper_rx: Option<std::sync::mpsc::Receiver<(usize, Vec<u8>, f32, bool)>>,
    /// General's wallpaper being made (reload_wallpaper): the one on screen
    /// stays until it is ready.
    wallpaper_rx: Option<std::sync::mpsc::Receiver<(Option<Vec<u8>>, bool)>>,
    wallpaper_name_face: Option<(dslot_gfx::TexId, u32, u32)>,
    /// Interface > Wallpaper > Shelf: None for General, else the shelf
    /// (SHELF_KEYS) whose own wallpaper the page shows and changes.
    wallpaper_edit: Option<usize>,
    /// The shelf an Import Wallpaper writes Wallpapers/<shelf>.png for,
    /// until the reload after it makes that the shelf's wallpaper.
    wallpaper_import: Option<usize>,
    /// The edited shelf's image name, as Wallpaper's value.
    wallpaper_edit_face: Option<(dslot_gfx::TexId, u32, u32)>,
    shelf_name_faces: Vec<(dslot_gfx::TexId, u32, u32)>,
    /// Live rear/front v1.7.0 slot textures. Always draw in proper depth order.
    slot_faces: Option<(dslot_gfx::TexId, dslot_gfx::TexId)>,
    slot_dark_faces: (dslot_gfx::TexId, dslot_gfx::TexId),
    /// Every console's slot bar in the current appearance's bar theme.
    home_slot_faces: [(dslot_gfx::TexId, dslot_gfx::TexId); dslot_ui::bitmaps::CONSOLE_SLOTS],
    /// The console bars in the three bar themes, made once like slot.'s own.
    home_slot_themes: [[(dslot_gfx::TexId, dslot_gfx::TexId); dslot_ui::bitmaps::CONSOLE_SLOTS];
        dslot_ui::bitmaps::BAR_THEMES],
    /// Whether the footer's clock and percent textures are inked black.
    footer_inked_dark: bool,
    /// What closes those slots' holes (none for the Famicom's open slot).
    home_closers: [Option<dslot_ui::SlotCloser>; 4],
    slot_light_faces: (dslot_gfx::TexId, dslot_gfx::TexId),
    custom_wallpaper_present: bool,
    /// user.png's modified time, to tell a fresh import from any other reload.
    user_wallpaper_stamp: Option<std::time::SystemTime>,
    setting_values: Vec<(dslot_gfx::TexId, u32, u32)>,
    setting_carets: [(dslot_gfx::TexId, u32, u32); 2],
    /// dslot_ui::quick_caret_mid: where the carets' ink is centred.
    caret_mid: f32,
    settings_hints: [(dslot_gfx::TexId, u32); 3],
    about_texture: Option<dslot_gfx::TexId>,
    update_status: u8,
    update_auto: bool,
    update_installed_face: Option<(dslot_gfx::TexId,u32,u32)>,
    update_version_face: Option<(dslot_gfx::TexId,u32,u32)>,
    menu_seen: u8,
    menu_opened: Instant,
    /// The long text scrolling now (page, row) and since when.
    /// (page, row, travel), since when, last drawn.
    marquee: std::cell::Cell<Option<((usize, usize, u32), Instant, Instant)>>,
    /// The selected game's title's own scroll, apart from the menus' (#119).
    title_marquee: std::cell::Cell<Option<((usize, usize, u32), Instant, Instant)>>,
    menu_cursor_y: f32,
    /// A long page's first row shown, and where its list is on the way there.
    menu_scroll_top: usize,
    menu_scroll_y: f32,
    /// The selected row's bar: left end, strip, right end.
    menu_pill: [(dslot_gfx::TexId, u32, u32); 3],
    /// Where the selection bar was last drawn (x0, x1, y, h): the in-game
    /// Screen page writes what sits on it in the theme's ink.
    pill_band: std::cell::Cell<Option<[f32; 4]>>,
    /// The mark on a row that opens a page.
    menu_opens: (dslot_gfx::TexId, u32, u32),
    /// About's yellow "Update available" capsule.
    update_badge: (dslot_gfx::TexId, u32, u32),
    /// LIBRARY_VALUE_NAMES' faces.
    library_values: [(dslot_gfx::TexId, u32, u32); 3],
    /// Library's slot. folder row while the first copy runs: COPYING n%.
    slot_copy_face: (dslot_gfx::TexId, u32, u32),
    slot_copy_shown: i32,
    /// The task pill: the tasks as last read, and its face (beta39).
    task_pill_rev: u64,
    task_pill: Vec<(u8, f32, String)>,
    task_pill_face: Option<(dslot_gfx::TexId, u32, u32)>,
    task_pill_key: String,
    /// How grey the carts are without their SD card (0 normal, 1 grey) and
    /// when it was last moved: a 0.3 s fade (beta38).
    missing_mix: f32,
    missing_at: Instant,
    /// Each page's path line, made when first shown.
    menu_paths: std::collections::HashMap<&'static str, (dslot_gfx::TexId, u32, u32)>,
    /// The cart beside the main and game menus: its name, then its title
    /// and system lines.
    menu_side: Option<(String, [(dslot_gfx::TexId, u32, u32); 2])>,
    menu_textures: Vec<(dslot_gfx::TexId, u32, u32)>,
    /// Values' short forms where the whole word has no room (SHORT_VALUES).
    short_values: Vec<(dslot_gfx::TexId, (dslot_gfx::TexId, u32, u32))>,
    menu_hints: [(dslot_gfx::TexId, u32); 2],
    /// About's third legend, X Logs: saves slot.'s logs to a file (#107).
    about_logs_hint: (dslot_gfx::TexId, u32),
    first_run_hint: (dslot_gfx::TexId, u32),
    onboarding_note: (dslot_gfx::TexId, u32),
    shelf_no_games_hint: (dslot_gfx::TexId, u32),
    shelf_status: u8,
    /// The scan under way: carts read, of how many (0 while listing).
    scan_progress: (u32, u32),
    /// Its count under the bar, and the text it was drawn from.
    scan_count: Option<(dslot_gfx::TexId, u32, u32)>,
    scan_count_text: String,
    shelf_status_faces: [(dslot_gfx::TexId, u32, u32); 10],
    shelf_status_start: (dslot_gfx::TexId, u32),
    home_launch_held: bool,
    /// RG Rotate closed over its controls: the game pauses under its
    /// cartridge; with no game the shelf drifts, back where it was on opening.
    lid_covered: bool,
    lid_shelf_index: Option<(usize, usize)>,
    /// 0 open .. 1 closed: the close and open animations' progress.
    lid_t: f32,
    lid_title_started: Option<Instant>,
    /// LidStep ticks (6 s) since the last Random Cart.
    lid_ticks: u32,
    /// The clock and battery percentage drawn three times finer, so they
    /// grow without blurring: (text, dark ink, texture, logical width).
    lid_faces: [(String, bool, Option<dslot_gfx::TexId>, u32); 2],
    /// The closed Rotate's big time, date and dial: (what they show, texture,
    /// pixel width, pixel height), redrawn only when that changes.
    /// 0 time, 1 date, 2 dial; 3-5 Game Info: NOW PLAYING, the title, the
    /// system and time.
    lid_clock_faces: [(String, Option<dslot_gfx::TexId>, u32, u32); 6],
    eject_sound_armed: bool,
    clock_text: String,
    /// SystemStatus::date, as last read.
    date_text: String,
    last_system_status_rev: u64,
    clock_texture: Option<dslot_gfx::TexId>,
    clock_face: Printed,
    battery_percent: Option<u8>,
    /// The percent printed in red, the battery low (#87).
    battery_low_shown: bool,
    /// The game's blinking low battery sign (#87).
    low_battery_badge: dslot_gfx::TexId,
    battery_texture: Option<dslot_gfx::TexId>,
    battery_face: Printed,
    battery: Option<Battery>,
    bolt_texture: dslot_gfx::TexId,
    bolt_light_texture: dslot_gfx::TexId,
    letter_texture: Option<dslot_gfx::TexId>,
    letter_face: Printed,
    letter_shown_at: Option<Instant>,
    // Unmodified upstream system names: 200ms in, 1200ms hold, 800ms out.
    platform_faces: [Printed; Platform::ALL.len()],
    recents_platform_face: Printed,
    favorites_platform_face: Printed,
    video_platform_face: Printed,
    test_platform_face: Printed,
    focus_seen: Option<(usize, String)>,
    focus_dirty_since: Option<Instant>,
    // Upstream v1.7 menu key-repeat belongs to the UI clock, never libretro.
    menu_held: Option<(i32,u64,usize)>,
    menu_repeat_dispatch: bool,
    platform_shown_at: Option<Instant>,
    selected_title_name: String,
    selected_title_face: Printed,
    selected_title_texture: Option<dslot_gfx::TexId>,
}

/// The upstream wallpaper.deck expects Config/ to exist on an SD card.
/// Android's fresh app-private filesDir does not necessarily contain it yet.
fn pick_wallpaper_android(root: &Path) -> Option<PathBuf> {
    if let Err(error) = std::fs::create_dir_all(root.join("Config")) {
        crate::log_warn(&format!("cannot initialize wallpaper deck: {error}"));
    }
    crate::wallpaper::pick(root, 0)
}

/// When Wallpapers/user.png was last written, if it exists.
fn user_wallpaper_stamp(root: &Path) -> Option<std::time::SystemTime> {
    std::fs::metadata(root.join("Wallpapers/user.png")).and_then(|m| m.modified()).ok()
}

/// Wallpapers/ files are eligible: never access ROMs or external SAF paths.
/// Default is shelf `shelf`'s mosaic in `theme`; with no shelf yet (the
/// engine is being built) there is none to make. `look`'s Blur softens
/// every wallpaper and its Halo lights Default's lines.
fn wallpaper_pixels(root: Option<&Path>, selection: &crate::settings::WallpaperPick,
    look: crate::settings::WallpaperLook, shelf: Option<usize>, theme: dslot_ui::MosaicTheme)
    -> (Option<Vec<u8>>, bool)
{
    use crate::settings::WallpaperPick;
    let blurred = |mut rgba: Vec<u8>| {
        dslot_ui::blur_wallpaper(&mut rgba, dslot_ui::native_w(), dslot_ui::native_h(), look.blur);
        rgba
    };
    let mosaic = || shelf.and_then(|shelf| dslot_ui::mosaic_native(shelf, theme, look.mosaic()));
    let wood = || dslot_ui::default_background_native().map(|v| blurred(v.to_vec()));
    let default = || if shelf.is_some() { mosaic() } else { wood() };
    let personal = match (selection, root) {
        (WallpaperPick::None, _) => return (None, false),
        // Default Blur and Halo are read as Default with their look.
        (WallpaperPick::Default | WallpaperPick::Blur | WallpaperPick::Halo, _) =>
            return (mosaic(), false),
        (WallpaperPick::Slot | WallpaperPick::SlotBlur, _) => return (wood(), false),
        (WallpaperPick::Stripes, _) => return (Some(blurred(dslot_ui::stripes_native(theme, false))), false),
        (WallpaperPick::AccentStripes, _) => return (Some(blurred(dslot_ui::stripes_native(theme, true))), false),
        // Shelves without their own file show the bundled default.
        (WallpaperPick::Shelf, _) => return (default(), false),
        (WallpaperPick::File(name), Some(root)) => {
            if crate::wallpaper::list(root).contains(name) {
                Some(root.join("Wallpapers").join(name))
            } else { None }
        }
        (WallpaperPick::Random, Some(root)) => pick_wallpaper_android(root),
        _ => None,
    };
    if let Some(image) = personal.and_then(|p|dslot_ui::wallpaper_face_native(&p)) {
        (Some(blurred(image)), true)
    } else {
        // Official Slot falls back to the bundled default for an empty random
        // deck or a deleted file. Never silently mutate the saved selection.
        (default(), false)
    }
}

/// A shelf's own wallpaper as its worker makes it: None when its image is
/// gone (the shelf shows General's).
fn shelf_wallpaper_pixels(root: Option<&Path>, pick: &crate::settings::WallpaperPick,
    look: crate::settings::WallpaperLook, shelf: usize, theme: dslot_ui::MosaicTheme)
    -> (Option<Vec<u8>>, bool)
{
    use crate::settings::WallpaperPick;
    match pick {
        WallpaperPick::File(name) => (root
            .map(|root| root.join("Wallpapers").join(name))
            .filter(|path| path.is_file())
            .and_then(|path| dslot_ui::wallpaper_face_native(&path))
            .map(|mut rgba| {
                dslot_ui::blur_wallpaper(&mut rgba, dslot_ui::native_w(), dslot_ui::native_h(), look.blur);
                rgba
            }), true),
        WallpaperPick::Default | WallpaperPick::Blur | WallpaperPick::Halo
        | WallpaperPick::Slot | WallpaperPick::SlotBlur | WallpaperPick::Stripes | WallpaperPick::AccentStripes =>
            wallpaper_pixels(root, pick, look, Some(shelf), theme),
        _ => (None, false),
    }
}

impl Engine {
    fn new(library_version: u64, library: Option<&[RomEntry]>) -> Result<Self, String> {
        let mut steps = crate::frame_watch::Steps::new();
        let size = panel_size();
        // The canvas stays 480 high and takes the panel's shape (720 wide on
        // the KONKR's 3:2). Text, glyphs and vector art are drawn for the
        // panel, not stretched. Set both before the first face is built.
        dslot_gfx::set_canvas_for_panel(size);
        dslot_ui::density::set_scale(size.1 as f32 / OUT_H as f32);
        // The slot bars and bezels decode on worker threads while GL starts.
        let start_pixels = start_pixels();
        let device = crate::settings::Device {
            konkr: is_konkr(),
            retroid_pocket_classic: RPC_DEFAULT_RESPONSIVE.load(Ordering::Acquire),
            three_two: crate::settings::Device::is_three_two(size),
        };
        let mut settings = PATHS.lock().unwrap_or_else(|e| e.into_inner())
            .as_ref().map(|(root, _)| Settings::load_for_device(root, device))
            .unwrap_or_else(|| Settings::first_install_defaults_for_device(device));
        settings.own_bezels_by_room(size);
        settings.bezels_3_2_by_room(size);
        settings.bezels_3_2_2_by_room(size);
        crate::settings::CoreExtras::store(&settings);
        settings.follow_theme_wallpaper_once();
        settings.simplify_theme_once();
        // Theme's wallpaper style before the first wallpapers are made:
        // the one kept, or Android's from before the Theme page (taken
        // over for good on the first frame, adopt_android_style).
        {
            let pending = ANDROID_STYLE.load(Ordering::Acquire);
            let mut styled = settings.clone();
            if pending != 0 { styled.adopt_android_style(dslot_ui::MosaicStyle::from_bits(pending & 0x7fff_ffff)); }
            if styled.style_set { dslot_ui::set_mosaic_style(styled.mosaic_style()); }
        }
        // General's wallpaper too (a blur takes a moment): Default's mosaic
        // follows the shelf on screen, not known yet, and is made once the
        // engine is (with_shelf_wallpapers).
        let visuals_root = PATHS.lock().unwrap_or_else(|e| e.into_inner())
            .as_ref().map(|(root, _)| root.clone());
        let general_wallpaper = {
            let (root, pick, look) = (visuals_root.clone(), settings.wallpaper.clone(), settings.wallpaper_look);
            let theme = settings.appearance.mosaic_theme();
            let make = move || wallpaper_pixels(root.as_deref(), &pick, look, None, theme);
            std::thread::Builder::new().name("dslot-wallpaper-start".into()).spawn(make.clone())
                .map_err(|_| make)
        };
        let mut gpu = Compositor::new(&AndroidSurface { size }).map_err(|e| e.to_string())?;
        steps.mark("gl");
        let mut controls = PATHS.lock().unwrap_or_else(|e| e.into_inner())
            .as_ref().map(|(root, _)| crate::controls::Controls::load(root))
            .unwrap_or_default();
        // Until Android lists the controllers: L3/R3 only if seen before.
        controls.hotkeys.sticks = controls.builtin_sticks;
        // Upstream Slot delegates colour correction to libretro core options.
        // Disable the dev13 approximate GPU grade to avoid double correction.
        gpu.enable_context_recovery();
        // Bind the palette to this renderer's thread before the first draw.
        // A matching global fallback must not leave the local palette unset.
        menu_style::set_palette(None);
        menu_style::set_oled(settings.appearance == crate::settings::Appearance::Oled);
        if let Some(root) = visuals_root.as_deref() {
            dslot_ui::set_theme(dslot_store::Theme::read(root));
        }
        let custom_wallpaper_present = visuals_root.as_deref()
            .is_some_and(|root| root.join("Wallpapers/user.png").is_file());
        let user_wallpaper_stamp = visuals_root.as_deref().and_then(user_wallpaper_stamp);
        let (wallpaper_pixels, wallpaper_personal) = match general_wallpaper {
            Ok(worker) => worker.join().unwrap_or((None, false)),
            Err(make) => make(),
        };
        steps.mark("settings and wallpaper read");
        let wallpaper_top_luma = wallpaper_pixels.as_deref()
            .map(|rgba| dslot_ui::top_line_luma(rgba, dslot_ui::native_w()));
        let glass_backdrop = wallpaper_pixels.as_deref()
            .and_then(|rgba| dslot_ui::glass_backdrop(rgba, dslot_ui::native_w(), dslot_ui::native_h()))
            .map(|(rgba, w, h)| gpu.create_texture(w, h, &rgba));
        let glass_panel = {
            let (w, h) = (dslot_ui::native_w(), dslot_ui::native_h());
            let unit = w as f32 / out_w() as f32;
            Some(gpu.create_texture(w, h, &dslot_ui::glass_panel(w, h, 12.0 * unit, 26.0 * unit, 1.25 * unit)))
        };
        let wallpaper_texture = wallpaper_pixels.map(|rgba|
            gpu.create_texture(dslot_ui::native_w(), dslot_ui::native_h(), &rgba));
        // Preserve existing Config/theme.txt custom colours as an opt-out.
        steps.mark("wallpaper upload");
        let custom_colours = visuals_root.as_deref()
            .is_some_and(|root| root.join("Config/theme.txt").exists());
        let mut pixels = start_pixels.join().unwrap_or_else(|_| {
            crate::log_warn("start pictures decoded on the GL thread (a worker failed)");
            StartJob::all().iter().map(StartJob::make).collect()
        }).into_iter();
        let mut upload = |gpu: &mut Compositor| match pixels.next().expect("every start picture decoded") {
            StartPicture::Texture(rgba, w, h) => gpu.create_texture(w, h, &rgba),
            StartPicture::Face(face) => gpu.create_face(&face),
        };
        // Both official themes are cached once. Toggling doesn't allocate
        // textures on the GL thread or shift the original Slot animation.
        let slot_dark_faces = (upload(&mut gpu), upload(&mut gpu));
        let slot_light_faces = (upload(&mut gpu), upload(&mut gpu));
        let footer_inked_dark_at_start = settings.appearance == crate::settings::Appearance::Light;
        let home_slot_themes = [0usize, 1, 2].map(|_| [(); dslot_ui::bitmaps::CONSOLE_SLOTS]
            .map(|_| (upload(&mut gpu), upload(&mut gpu))));
        steps.mark("slot bars");
        let home_slot_faces = home_slot_themes[settings.appearance.bar_theme()];
        // The home consoles' bars are open recesses like the GB/GBA bar
        // (Siham 2026-11-02): no flap or doors close them any more.
        let home_closers: [Option<dslot_ui::SlotCloser>; 4] = [None; 4];
        let slot_faces = if custom_colours { None }
            else if settings.appearance == crate::settings::Appearance::Light {
                Some(slot_light_faces)
            } else { Some(slot_dark_faces) };
        let mut shelves = Vec::new();

        // First-run empty shelf: never synthesize fake demo cartridges.
        let (systems, video_carts) = library_carts(library, visuals_root.as_deref());
        for carts in systems { shelves.push(Shelf::new_by_title(carts)); }
        // The rack following all supported systems mirrors ten recent ROMs.
        // Do not modify the system shelves or their ROM roots.
        let recent_ids=visuals_root.as_deref().map(crate::recents::load)
            .unwrap_or_default();
        let system_carts: Vec<&[dslot_store::Cart]> = shelves.iter()
            .take(Platform::ALL.len()).map(|shelf| shelf.carts.as_slice())
            .chain(std::iter::once(video_carts.as_slice())).collect();
        let recent_carts=crate::recents::carts(&recent_ids, &system_carts);
        shelves.push(Shelf::new(if settings.show_recents {
            recent_carts
        } else { Vec::new() }));
        // The Favorites rack contains cartridges from every supported system.
        // URI identity keeps identical ROM filenames in distinct folders separate.
        let favorite_ids=visuals_root.as_deref().map(crate::favorites::load)
            .unwrap_or_default();
        let system_carts: Vec<&[dslot_store::Cart]> = shelves.iter()
            .take(Platform::ALL.len()).map(|shelf| shelf.carts.as_slice())
            .chain(std::iter::once(video_carts.as_slice())).collect();
        let favorite_carts=crate::favorites::carts(&favorite_ids, &system_carts);
        // The Collection rack: the player's chosen collection (collections.rs).
        let collection = visuals_root.as_deref().and_then(crate::collections::shown);
        let collection_carts = collection.as_ref()
            .map(|(_, games)| crate::favorites::carts(games, &system_carts)).unwrap_or_default();
        let collection_name = collection.map(|(name, _)| name);
        shelves.push(Shelf::new_by_title(favorite_carts));
        debug_assert_eq!(shelves.len(), VIDEO_RACK);
        shelves.push(Shelf::new_by_title(video_carts));
        // Library > RomM's page has its rack but no shelf: an empty one
        // keeps the 3.0 test shelf at its own rack (3.0.0-cartes1).
        shelves.push(Shelf::new(Vec::new()));
        debug_assert_eq!(shelves.len(), TEST_RACK);
        shelves.push(Shelf::new_by_title(collection_carts));

        // Original Slot names, not abbreviations: Game Boy Advance,
        // Game Boy, Game Boy Color. Keep the existing 3x antialiased 16px
        // font, centered placement and official 200/1200/800ms fade.
        // Cache textures once rather than rebuilding on every L1/R1.
        steps.mark("library");
        let platform_faces = Platform::ALL.map(|platform| {
            let face = platform_name_face(platform.name());
            let tex = gpu.create_face(&face);
            Printed::new(tex, face.w)
        });

        let recent_label = platform_name_face("RECENTS");
        let recents_platform_face=Printed::new(
            gpu.create_face(&recent_label),
            recent_label.w);
        let favorites_label=platform_name_face("FAVORITES");
        let favorites_platform_face=Printed::new(
            gpu.create_face(&favorites_label),
            favorites_label.w);
        let video_label=platform_name_face("Game Boy Advance Video");
        let video_platform_face=Printed::new(gpu.create_face(&video_label), video_label.w);
        let test_label=platform_name_face(collection_name.as_deref().unwrap_or("COLLECTION"));
        let test_platform_face=Printed::new(gpu.create_face(&test_label), test_label.w);

        steps.mark("platform names");
        let gba = upload(&mut gpu);
        let gb = upload(&mut gpu);
        let gbc = upload(&mut gpu);
        let home_shadows = dslot_ui::HomeMould::ALL.map(|m| (m, upload(&mut gpu)));
        // The exact original Slot 9x9 pixel star, bright yellow with dark rim.
        steps.mark("shadows");
        let star=dslot_ui::star_face(2, [0xf6,0xc3,0x2c]);
        let star_tex=gpu.create_face(&star);
        for shelf in &mut shelves {
            shelf.set_shadow(gba);
            shelf.set_gb_shadow(GbShell::Notched, gb);
            shelf.set_gb_shadow(GbShell::Rounded, gbc);
            for (m, tex) in home_shadows { shelf.set_home_shadow(m, tex); }
            shelf.set_star(star_tex,star.w,star.h);
            shelf.mark_starred(|cart|crate::favorites::holds(&favorite_ids,
                cart.rom.to_string_lossy().as_ref()));
        }

        steps.mark("shelf faces");
        let menu_textures = MENU_TEXT.iter().map(|label| {
            let face = quick_value_face(narrow_label(label), true);
            let tex = gpu.create_face(&face);
            (tex, face.w, face.h)
        }).collect();
        let menu_hints = [("A", "Select"), ("B", "Back")].map(|(key, label)| {
            let face = hint_face(key, label);
            let tex = gpu.create_face(&face);
            (tex, face.w)
        });
        let about_logs_hint = {
            let face = hint_face("X", "Logs");
            (gpu.create_face(&face), face.w)
        };
        // Authentic Slot raster/keycap for a clean library. Render it in the
        // GL scene rather than above it in an Android TextView.
        let first_run_hint = {
            let face = onboarding_instruction_face(
                "PRESS", "SELECT", ", THEN CHOOSE LIBRARY TO ADD GAMES");
            (gpu.create_face(&face), face.w)
        };
        let shelf_no_games_hint = {
            let face = onboarding_instruction_face(
                "PRESS", "SELECT", "TO CHOOSE YOUR ROM FOLDER");
            (gpu.create_face(&face), face.w)
        };
        let onboarding_note = {
            let face = onboarding_note_face("(ZIP ROMS SUPPORTED)");
            (gpu.create_face(&face), face.w)
        };
        let shelf_status_faces = SHELF_STATUS_TEXT.map(|label| {
            let face = quick_value_face(label, true);
            (gpu.create_face(&face), face.w, face.h)
        });
        let shelf_status_start = {
            let face = hint_face("SELECT", "Open Library");
            (gpu.create_face(&face), face.w)
        };
        let setting_values = SETTING_VALUE_NAMES
            .into_iter().map(|value| {
                let face = quick_value_face(value, true);
                let tex = gpu.create_face(&face);
                (tex, face.w, face.h)
            }).collect::<Vec<_>>();
        // Library's own values (2.5): the slot. folder's place, RomM's sync.
        let library_values = LIBRARY_VALUE_NAMES.map(|value| {
            let face = quick_value_face(value, true);
            (gpu.create_face(&face), face.w, face.h)
        });
        let short_values = SHORT_VALUES.iter().filter_map(|&(whole, short)| {
            let full = SETTING_VALUE_NAMES.iter().position(|v| *v == whole)
                .and_then(|at| setting_values.get(at))
                .or_else(|| LIBRARY_VALUE_NAMES.iter().position(|v| *v == whole).map(|at| &library_values[at]))?;
            let face = quick_value_face(short, true);
            Some((full.0, (gpu.create_face(&face), face.w, face.h)))
        }).collect::<Vec<_>>();
        let slot_copy_face = {
            let face = quick_value_face("COPYING...", true);
            (gpu.create_face(&face), face.w, face.h)
        };
        let wallpaper_name_face = match &settings.wallpaper {
            crate::settings::WallpaperPick::File(_) => {
                let name = settings.wallpaper.label();
                let short: String = name.chars().take(18).collect();
                let face = quick_value_face(&short, true);
                Some((gpu.create_face(&face), face.w, face.h))
            }
            _ => None,
        };
        let shelf_name_faces = crate::wallpaper::SHELF_KEYS.iter().map(|key| {
            let face = quick_value_face(key, true);
            (gpu.create_face(&face), face.w, face.h)
        }).collect();
        let menu_pill = menu_style::pill_faces().map(|face| (gpu.create_face(&face), face.w, face.h));
        let menu_opens = {
            let face = menu_style::menu_opens_face();
            (gpu.create_face(&face), face.w, face.h)
        };
        let update_badge = {
            let face = menu_style::update_badge_face();
            (gpu.create_face(&face), face.w, face.h)
        };
        let setting_carets = [false, true].map(|right| {
            let face = quick_caret_face(right);
            let tex = gpu.create_face(&face);
            (tex, face.w, face.h)
        });
        // A settings page's legend in every legend's order: Change, A, B last.
        let settings_hints = [
            arrows_hint_face("Change"), hint_face("A", "Select"), hint_face("B", "Back")
        ].map(|face| {
            let tex = gpu.create_face(&face);
            (tex, face.w)
        });
        // Rasterize the detailed barcode About label only when opened.
        // Creating SVG / fonts during every cold boot needlessly delays shelf.
        steps.mark("menu faces");
        let about_texture = None;
        let low_battery_badge = gpu.create_face(&dslot_ui::low_battery_badge());

        let bolt = icon_face(Icon::Charging, BOLT_PX, dslot_ui::footer_ink(false));
        let bolt_texture = gpu.create_face(&bolt);
        let bolt = icon_face(Icon::Charging, BOLT_PX, dslot_ui::footer_ink(true));
        let bolt_light_texture = gpu.create_face(&bolt);

        // On a GBA-only library do not begin on an empty GB or GBC shelf.
        steps.mark("hud");
        let saved_focus=visuals_root.as_deref().and_then(crate::selection::load);
        let active=saved_focus.as_ref().and_then(|focus|restore_saved_focus(&mut shelves,focus))
            .unwrap_or_else(||shelves.iter().position(|s|!s.carts.is_empty()).unwrap_or(0));
        let active = gba_before_video(&shelves, active);
        let now = Instant::now();
        let has_multiple_systems = shelves.iter().filter(|s| !s.carts.is_empty()).count() > 1;
        steps.mark("rest");
        crate::log_info(&steps.line());
        // All themes stay preloaded. Pack only the static CPU recovery copies
        // after startup uploads, not on the GL thread or for live cart faces.
        if let Some(tex) = wallpaper_texture { gpu.pack_static_recovery(tex); }
        for (back, front) in std::iter::once(slot_dark_faces)
            .chain(std::iter::once(slot_light_faces))
            .chain(home_slot_themes.iter().flatten().copied()) {
            gpu.pack_static_recovery(back);
            gpu.pack_static_recovery(front);
        }
        Ok(Self {
            gpu,
            size,
            shelves,
            active,
            inserted: false,
            progress: 0.0,
            refusal: None,
            insert_started: None,
            born: now,
            last: now,
            library_version,
            has_library: library.is_some(),
            texture_cache: VecDeque::new(),
            relabel: VecDeque::new(),
            relabelled: Vec::new(),
            last_cart_navigation: now,
            cart_render: CartRender::start(visuals_root.as_deref())?,
            clear_material: None,
            controls,
            pad_devices: Vec::new(),
            pad_held: Default::default(),
            controls_listen: None,
            hk_listen_mod: false,
            controls_faces: Default::default(),
            controls_spare_faces: Vec::new(),
            controls_hint_faces: Default::default(),
            ink_hints: Vec::new(),
            hint_ink: None,
            hint_swap_ab: false,
            controls_view: Default::default(),
            builtin_seen: false,
            controls_rev: 0,
            awaiting_game: false,
            requested_uri: None,
            external_pending: false,
            overlay: ShelfOverlay::None,
            studio: None,
            cart_library: None,
            romm: None,
            triggers: Default::default(),
            touch: None,
            shelves_grid: Default::default(),
            profile_page: Default::default(),
            community_page: Default::default(),
            shelf_badge: Default::default(),
            shelf_grid: Default::default(),
            shelf_list: Default::default(),
            menu_origin: None,
            studio_flight: None,
            studio_when_settled: false,
            gba_video: false,
            studio_pool: Vec::new(),
            settings,
            disk_fill: (0, 0, 0, 0),
            wallpaper_texture,
            glass_backdrop,
            glass_panel,
            wallpaper_personal,
            wallpaper_top_luma,
            shelf_wallpaper_texs: Vec::new(),
            shelf_wallpaper_ready: Vec::new(),
            shelf_wallpaper_luma: Vec::new(),
            shelf_wallpaper_personal: Vec::new(),
            shelf_wallpaper_rx: None,
            wallpaper_rx: None,
            wallpaper_name_face,
            wallpaper_edit: None,
            wallpaper_import: None,
            wallpaper_edit_face: None,
            shelf_name_faces,
            slot_faces,
            slot_dark_faces,
            home_slot_faces,
            home_slot_themes,
            footer_inked_dark: footer_inked_dark_at_start,
            home_closers,
            slot_light_faces,
            custom_wallpaper_present,
            user_wallpaper_stamp,
            setting_values,
            setting_carets,
            caret_mid: dslot_ui::quick_caret_mid(),
            settings_hints,
            about_texture,
            update_status: 0,
            update_auto: true,
            update_installed_face: None,
            update_version_face: None,
            menu_seen: 0,
            menu_opened: now,
            marquee: std::cell::Cell::new(None),
            title_marquee: std::cell::Cell::new(None),
            menu_cursor_y: 0.0,
            menu_scroll_top: 0,
            menu_scroll_y: 0.0,
            menu_pill,
            pill_band: std::cell::Cell::new(None),
            menu_opens,
            update_badge,
            library_values,
            slot_copy_face,
            slot_copy_shown: -1,
            task_pill_rev: 0,
            task_pill: Vec::new(),
            task_pill_face: None,
            task_pill_key: String::new(),
            missing_mix: if ROMS_MISSING.load(Ordering::Acquire) { 1.0 } else { 0.0 },
            missing_at: Instant::now(),
            menu_paths: Default::default(),
            menu_side: None,
            menu_textures,
            short_values,
            menu_hints,
            about_logs_hint,
            first_run_hint,
            onboarding_note,
            shelf_no_games_hint,
            shelf_status: 0,
            scan_progress: (0, 0),
            scan_count: None,
            scan_count_text: String::new(),
            shelf_status_faces,
            shelf_status_start,
            home_launch_held: false,
            lid_covered: false,
            lid_shelf_index: None,
            lid_t: 0.0,
            lid_ticks: 0,
            lid_faces: Default::default(),
            lid_clock_faces: Default::default(),
            lid_title_started: None,
            eject_sound_armed: false,
            clock_text: String::new(),
            date_text: String::new(),
            last_system_status_rev: 0,
            clock_texture: None,
            clock_face: Printed::default(),
            battery_percent: None,
            battery_low_shown: false,
            low_battery_badge,
            battery_texture: None,
            battery_face: Printed::default(),
            battery: None,
            bolt_texture,
            bolt_light_texture,
            letter_texture: None,
            letter_face: Printed::default(),
            letter_shown_at: None,
            platform_faces,
            recents_platform_face,
            favorites_platform_face,
            video_platform_face,
            test_platform_face,
            focus_seen: None,
            focus_dirty_since: None,
            menu_held: None,
            menu_repeat_dispatch: false,
            platform_shown_at: has_multiple_systems.then_some(now),
            selected_title_name: String::new(),
            selected_title_face: Printed::default(),
            selected_title_texture: None,
        }.with_shelf_wallpapers(visuals_root.as_deref()))
    }

    fn with_shelf_wallpapers(mut self, root: Option<&Path>) -> Self {
        if self.settings.wallpaper.is_mosaic() {
            self.reload_wallpaper(root);
        } else {
            self.reload_shelf_wallpapers(root);
        }
        self
    }

    /// Upstream Slot v1.13 decodes shelf wallpapers on a worker after boot so
    /// L1/R1 never waits on a PNG. The current shelf is decoded first. Only
    /// the shelves with a wallpaper of their own get a texture: the others
    /// draw General's, and None draws the theme's ground.
    fn reload_shelf_wallpapers(&mut self, root: Option<&Path>) {
        use crate::settings::WallpaperPick;
        let count = self.shelves.len();
        self.shelf_wallpaper_texs.resize(count, None);
        self.shelf_wallpaper_ready.resize(count, false);
        self.shelf_wallpaper_luma.resize(count, None);
        self.shelf_wallpaper_personal.resize(count, false);
        self.shelf_wallpaper_rx = None;
        let mut order: Vec<usize> = (0..count).collect();
        order.sort_by_key(|i| *i != self.active);
        // A shelf's own wallpaper, and General's Default: each shelf has its
        // own mosaic. Each with the look it shows (Blur, Halo).
        let jobs: Vec<(usize, WallpaperPick, crate::settings::WallpaperLook)> = order.into_iter()
            .filter_map(|i| self.settings.shelf_wallpaper(i).cloned()
                .or_else(|| self.settings.wallpaper.is_mosaic().then(|| self.settings.wallpaper.clone()))
                .map(|pick| (i, pick, self.settings.look_on(i))))
            .filter(|(_, pick, _)| matches!(pick, WallpaperPick::Default | WallpaperPick::Blur
                | WallpaperPick::Halo | WallpaperPick::Slot | WallpaperPick::SlotBlur | WallpaperPick::Stripes
                | WallpaperPick::AccentStripes
                | WallpaperPick::File(_)))
            .collect();
        // A shelf being remade keeps its wallpaper until the new one is
        // ready (no flash of General's while Blur or Halo change); the
        // others show General's.
        for shelf in 0..count {
            if !jobs.iter().any(|(i, _, _)| *i == shelf) {
                self.shelf_wallpaper_ready[shelf] = false;
                self.shelf_wallpaper_luma[shelf] = None;
                self.shelf_wallpaper_personal[shelf] = false;
            }
        }
        if jobs.is_empty() { return; }
        let root = root.map(Path::to_path_buf);
        let theme = self.settings.appearance.mosaic_theme();
        // Only a few native-sized RGBA images may wait for the GL uploader.
        // The producer alone waits; the GL thread still polls without blocking.
        let (tx, rx) = std::sync::mpsc::sync_channel(3);
        let spawned = std::thread::Builder::new().name("dslot-wallpaper".into()).spawn(move || {
            for (index, pick, look) in jobs {
                let (rgba, personal) = shelf_wallpaper_pixels(root.as_deref(), &pick, look, index, theme);
                // A missing or unreadable image: the shelf shows General's.
                let Some(rgba) = rgba else {
                    if tx.send((index, Vec::new(), 0.0, false)).is_err() { return; }
                    continue
                };
                let luma = dslot_ui::top_line_luma(&rgba, dslot_ui::native_w());
                if tx.send((index, rgba, luma, personal)).is_err() { return; }
            }
        });
        match spawned {
            Ok(_) => self.shelf_wallpaper_rx = Some(rx),
            Err(error) => crate::log_warn(&format!("shelf wallpaper worker failed: {error}")),
        }
    }

    /// Upload at most one decoded shelf wallpaper per frame.
    fn poll_shelf_wallpapers(&mut self) {
        let Some(rx) = self.shelf_wallpaper_rx.as_ref() else { return };
        let (index, rgba, luma, personal) = match rx.try_recv() {
            Ok(made) => made,
            // Every shelf done: nothing more to wait for.
            Err(std::sync::mpsc::TryRecvError::Disconnected) => { self.shelf_wallpaper_rx = None; return; }
            Err(std::sync::mpsc::TryRecvError::Empty) => return,
        };
        if rgba.is_empty() {
            // Its image is gone: General's shows.
            if let Some(ready) = self.shelf_wallpaper_ready.get_mut(index) { *ready = false; }
            return;
        }
        crate::frame_watch::did(crate::frame_watch::WORK_WALLPAPER);
        let Some(slot) = self.shelf_wallpaper_texs.get_mut(index) else { return };
        // The size General's wallpaper is made at (reload_wallpaper).
        let (w, h) = (dslot_ui::native_w(), dslot_ui::native_h());
        *slot = Some(if let Some(tex) = *slot {
            self.gpu.update_texture(tex, w, h, &rgba);
            tex
        } else {
            self.gpu.create_texture(w, h, &rgba)
        });
        if let Some(tex) = *slot { self.gpu.pack_static_recovery(tex); }
        self.shelf_wallpaper_ready[index] = true;
        if let Some(slot) = self.shelf_wallpaper_luma.get_mut(index) { *slot = Some(luma); }
        if let Some(slot) = self.shelf_wallpaper_personal.get_mut(index) { *slot = personal; }
    }

    /// The wallpaper the shelf on screen shows: its own once decoded (its
    /// own pick, or its mosaic for General's Default), else General's; with
    /// how much its Tint shades it (an image only) and its top line's
    /// luma. None for Wallpaper None, the theme's ground.
    fn active_wallpaper(&self) -> Option<(dslot_gfx::TexId, f32, Option<f32>)> {
        use crate::settings::WallpaperPick;
        let shelf = self.active;
        if *self.settings.wallpaper_on(shelf) == WallpaperPick::None { return None; }
        if (self.settings.shelf_wallpaper(shelf).is_some() || self.settings.wallpaper.is_mosaic())
            && self.shelf_wallpaper_ready.get(shelf).copied().unwrap_or(false) {
            if let Some(tex) = self.shelf_wallpaper_texs.get(shelf).copied().flatten() {
                let personal = self.shelf_wallpaper_personal.get(shelf).copied().unwrap_or(false);
                let darken = if personal { self.settings.look_on(shelf).darken_alpha() } else { 0.0 };
                return Some((tex, darken, self.shelf_wallpaper_luma.get(shelf).copied().flatten()));
            }
        }
        if self.settings.wallpaper == WallpaperPick::None { return None; }
        let darken = if self.wallpaper_personal { self.settings.wallpaper_look.darken_alpha() } else { 0.0 };
        self.wallpaper_texture.map(|tex| (tex, darken, self.wallpaper_top_luma))
    }

    /// The shelf on screen shows Wallpaper None: the theme's own colour.
    fn wallpaper_none(&self) -> bool {
        *self.settings.wallpaper_on(self.active) == crate::settings::WallpaperPick::None
    }

    /// The status bar's top line is inked black on a light wallpaper, white
    /// on a dark one, whatever the theme: the ground the carousel draws
    /// (the shelf's own wallpaper, else the chosen one, darkened by Wallpaper
    /// Tint; None is the dark ground). Siham 2026-11-11.
    fn top_line_dark_ink(&self) -> bool {
        // None is the theme's own colour (menu_style::shelf_ground).
        if self.wallpaper_none() { return menu_style::shelf_takes_dark_ink(); }
        let Some((_, tint, luma)) = self.active_wallpaper() else { return false };
        luma.unwrap_or(0.0) * (1.0 - tint) > dslot_ui::LIGHT_WALLPAPER
    }

    /// The shelf's name, letter and game title in dark ink over the light
    /// colour Wallpaper None shows in Light, and Original's GBA and Game Boy
    /// Color; and over a light mosaic (Default, Default Blur: every one in
    /// Light, all but the Mega Drive's in Original. Siham 2026-11-18).
    fn shelf_ink(&self) -> Option<dslot_gfx::InkMap> {
        let ink = menu_style::MenuPalette::LIGHT.ink.unwrap_or([0; 3]).map(|v| v as f32 / 255.0);
        if self.wallpaper_none() {
            if !menu_style::shelf_takes_dark_ink() { return None; }
            let [r, g, b, _] = menu_style::shelf_ground();
            return Some(dslot_gfx::InkMap { paper: [r, g, b], ink });
        }
        let pick = self.settings.wallpaper_on(self.active);
        let theme = self.settings.appearance.mosaic_theme();
        let ground = if pick.is_stripes() {
            // Stripes' plain ground, light in Light.
            dslot_ui::stripes::stripes_ground(theme)
        } else if pick.is_mosaic() {
            dslot_ui::mosaic_ground(self.active, theme)?
        } else { return None };
        let ground = ground.map(|v| v as f32 / 255.0);
        let light = 0.299 * ground[0] + 0.587 * ground[1] + 0.114 * ground[2] > 0.5;
        light.then_some(dslot_gfx::InkMap { paper: ground, ink })
    }

    fn refresh_task_pill(&mut self) {
        let rev = TASK_PILL_REV.load(Ordering::Acquire);
        if rev == self.task_pill_rev { return; }
        self.task_pill_rev = rev;
        let spec = TASK_PILL.lock().unwrap_or_else(|e| e.into_inner()).clone();
        self.task_pill = spec.lines().filter_map(|line| {
            let mut parts = line.splitn(3, '\t');
            let kind = parts.next()?.parse::<u8>().ok()?;
            let progress = parts.next()?.parse::<f32>().ok()?;
            let words = parts.next()?.trim();
            (!words.is_empty()).then(|| (kind, progress, words.to_string()))
        }).collect();
    }

    /// The task the pill shows here: the first its own page doesn't show
    /// already (the copy and the scan on Library, the downloads on RomM's),
    /// with how many others run.
    fn task_pill_now(&self) -> Option<(u8, f32, String, usize)> {
        let hidden = |kind: u8| match self.overlay {
            ShelfOverlay::Library { .. } => kind == TASK_COPY || kind == TASK_SCAN,
            ShelfOverlay::Romm => kind == TASK_DOWNLOADS,
            _ => false,
        };
        let shown: Vec<&(u8, f32, String)> = self.task_pill.iter().filter(|t| !hidden(t.0)).collect();
        let first = shown.first()?;
        Some((first.0, first.1, first.2.clone(), shown.len() - 1))
    }

    /// The pill's texture now, made again only when what it says changes
    /// (its ring in 40 steps); its logical size.
    fn task_pill_tex(&mut self) -> Option<(u8, dslot_gfx::TexId, f32, f32)> {
        self.refresh_task_pill();
        let (kind, progress, words, more) = self.task_pill_now()?;
        let filled = (progress >= 0.0).then(|| (progress.min(1.0) * 40.0).round() / 40.0);
        let key = format!("{kind}|{words}|{more}|{filled:?}");
        if key != self.task_pill_key || self.task_pill_face.is_none() {
            let face = dslot_ui::task_pill_face(&words, more, filled, kind == TASK_PROBLEM);
            let tex = match self.task_pill_face {
                Some((tex, _, _)) => { self.gpu.update_face(tex, &face); tex }
                None => self.gpu.create_face(&face),
            };
            self.task_pill_face = Some((tex, face.w, face.h));
            self.task_pill_key = key;
        }
        self.task_pill_face.map(|(tex, w, h)| (kind, tex, w as f32, h as f32))
    }

    /// The pill at `x`, `y`, white or inked as `ink` (a problem stays red).
    fn push_task_pill(kind: u8, tex: dslot_gfx::TexId, x: f32, y: f32, w: f32, h: f32,
                      ink: Option<dslot_gfx::InkMap>, out: &mut Vec<Draw>) {
        let ink = ink.filter(|_| kind != TASK_PROBLEM);
        out.push(Draw::Ink(ink));
        out.push(Draw::Tex { x: x.round(), y, w, h, tex, alpha: 1.0 });
        out.push(Draw::Ink(None));
    }

    /// On the shelf: by the battery when they share the top line, else at
    /// the top right (below the icons when they hold that corner). The room
    /// it takes beside the battery, for the icons Android places there.
    fn draw_shelf_task_pill(&mut self, clock_top: bool, icons_top: bool, battery_w: f32,
                            dark_ink: bool, out: &mut Vec<Draw>) -> f32 {
        let Some((kind, tex, w, h)) = self.task_pill_tex() else { return 0.0 };
        let margin = if out_w() < 640 { 12.0 } else { 24.0 };
        let (x, y, room) = if clock_top {
            // Before Wi-Fi and Bluetooth when they show (Android places them
            // 10.75 before the battery), else by the battery.
            let icons = STATUS_ICONS_W.load(Ordering::Acquire) as f32;
            if icons > 0.0 {
                (out_w() as f32 - margin - battery_w - 10.75 - icons - 12.0 - w, 14.0, 0.0)
            } else {
                (out_w() as f32 - margin - battery_w - 12.0 - w, 14.0, w + 12.0)
            }
        } else if icons_top {
            (out_w() as f32 - margin - w, 40.0, 0.0)
        } else {
            (out_w() as f32 - margin - w, 14.0, 0.0)
        };
        let ink = dark_ink.then_some(dslot_gfx::InkMap { paper: [0.0; 3], ink: [0.0; 3] });
        Self::push_task_pill(kind, tex, x, y, w, h, ink, out);
        room
    }

    /// Over a menu page: at the top right, in the page's colours.
    fn draw_menu_task_pill(&mut self, out: &mut Vec<Draw>) {
        if self.progress > 0.0
            // About: it would cover the version's label (Siham 2026-11-25).
            || matches!(self.overlay, ShelfOverlay::None | ShelfOverlay::CartStudio | ShelfOverlay::Shelves { .. }
                | ShelfOverlay::About { .. }) { return; }
        let Some((kind, tex, w, h)) = self.task_pill_tex() else { return };
        let margin = if out_w() < 640 { 12.0 } else { 24.0 };
        let ink = self.menu_ink();
        Self::push_task_pill(kind, tex, out_w() as f32 - margin - w, 14.0, w, h, ink, out);
    }

    /// The grey of carts whose card is out, for the ground behind them: the
    /// shelf's own colour or mosaic as its words see it (the Mega Drive's
    /// dark Original mosaic takes the dark ground's grey), else the image's
    /// brightness, as the clock's ink.
    fn missing_ink(&self) -> dslot_gfx::InkMap {
        let pick = self.settings.wallpaper_on(self.active);
        let light = if self.wallpaper_none() || pick.is_mosaic() || pick.is_stripes() {
            self.shelf_ink().is_some()
        } else { self.top_line_dark_ink() };
        if light { MISSING_INK_LIGHT } else { MISSING_INK_DARK }
    }

    /// The carts' ink while their card is out (most of the fade), for the
    /// paths that draw carts outside the shelf's own row: the core picker's
    /// neighbours and Cart Studio's flight (beta39: they showed in colour).
    pub(super) fn cart_ink(&self) -> Option<dslot_gfx::InkMap> {
        (self.missing_mix > 0.5).then(|| self.missing_ink())
    }

    /// Whether Delete Wallpaper has a file to remove: the edited shelf's own
    /// Wallpapers/<shelf>.png, user.png for General.
    fn removable_wallpaper(&self) -> bool {
        match self.wallpaper_edit {
            Some(shelf) => Self::recents_root().is_some_and(|root|
                crate::wallpaper::for_shelf(&root, shelf).is_some()),
            None => self.custom_wallpaper_present,
        }
    }

    fn set_wallpaper_target(&self) {
        let target = self.wallpaper_edit.and_then(crate::wallpaper::shelf_target);
        *WALLPAPER_TARGET.lock().unwrap_or_else(|e| e.into_inner()) = target;
    }

    /// The console bar in the Default wallpaper's accent (Settings >
    /// Artwork), so bar and wallpaper are one colour scheme: on a shelf
    /// showing the mosaic, never under an image, None or custom theme
    /// colours. None keeps the theme's bar.
    fn accent_bar(&self) -> Option<[u8; 3]> {
        self.slot_faces?;
        let pick = self.settings.wallpaper_on(self.active);
        if pick.is_stripes() {
            return dslot_ui::stripes::stripes_bar(self.settings.appearance.mosaic_theme());
        }
        if !pick.is_mosaic() { return None; }
        dslot_ui::mosaic_bar()
    }

    /// accent_bar as the bar's textures take it (Draw::Ink), from how
    /// bright the plastic of the bar on screen is.
    fn accent_bar_ink(&self) -> Option<dslot_gfx::InkMap> {
        let bar = self.accent_bar()?;
        let shelf = &self.shelves[self.active];
        let family = shelf.carts.get(shelf.index).map_or(GBA_SLOT, dslot_ui::bitmaps::console_slot_family);
        let body = dslot_ui::bitmaps::home_slot_luma(family, self.settings.appearance.bar_theme());
        let (paper, ink) = dslot_ui::bar_ink_map(bar, body);
        Some(dslot_gfx::InkMap { paper, ink })
    }

    /// Black or white footer ink: the console bar's own (the GBA's with no
    /// cart yet), the accent's on a bar in the wallpaper's colour, or the
    /// theme's over a custom-coloured bar.
    fn footer_dark_ink(&self) -> bool {
        if let Some(bar) = self.accent_bar() { return dslot_ui::bar_takes_dark_ink(bar); }
        let shelf = &self.shelves[self.active];
        match self.slot_faces {
            Some(_) => dslot_ui::bitmaps::console_slot_takes_dark_ink(
                shelf.carts.get(shelf.index).map_or(GBA_SLOT, dslot_ui::bitmaps::console_slot_family),
                self.settings.appearance.bar_theme()),
            None => self.settings.appearance == crate::settings::Appearance::Light,
        }
    }

    fn recolour_footer_text(&mut self) {
        self.recolour_footer_text_to(self.footer_dark_ink());
    }

    fn recolour_footer_text_to(&mut self, dark: bool) {
        self.footer_inked_dark = dark;
        let ink = dslot_ui::footer_ink(dark);
        if let Some(tex) = self.clock_texture {
            let face = dslot_ui::word_ink(&self.clock_text, ink);
            self.gpu.update_face(tex, &face);
            self.clock_face = Printed::new(tex, face.w);
        }
        if let (Some(tex), Some(percent)) = (self.battery_texture, self.battery_percent) {
            let face = dslot_ui::word_ink(&format!("{percent}%"), self.battery_ink(ink));
            self.gpu.update_face(tex, &face);
            self.battery_face = Printed::new(tex, face.w);
        }
    }

    fn refresh_system_status(&mut self) {
        let revision = SYSTEM_STATUS_REV.load(Ordering::Acquire);
        if self.last_system_status_rev == revision { return; }
        let status = SYSTEM_STATUS.lock().unwrap_or_else(|p| p.into_inner()).clone();
        self.last_system_status_rev = revision;
        let clock = self.settings.time_format.format_clock(&status.clock);
        if clock != self.clock_text {
            self.clock_text = clock;
            if !self.clock_text.is_empty() {
                let face = dslot_ui::word_ink(&self.clock_text, dslot_ui::footer_ink(self.footer_inked_dark));
                let tex = match self.clock_texture {
                    Some(tex) => { self.gpu.update_face(tex, &face); tex }
                    None => { let tex = self.gpu.create_face(&face);
                        self.clock_texture = Some(tex); tex }
                };
                self.clock_face = Printed::new(tex, face.w);
            }
        }
        self.battery = status.battery;
        self.date_text = status.date;
        let percent = self.battery.map(|b| b.percent);
        let low = dslot_ui::battery_low(self.battery, dslot_ui::LOW_PERCENT);
        if percent != self.battery_percent || low != self.battery_low_shown {
            self.battery_percent = percent;
            self.battery_low_shown = low;
            // Just as with original Slot, the About label reflects the live
            // battery without rebuilding it on every animation frame.
            if let Some(tex) = self.about_texture {
                // The same sticker as prepare_about: the KONKR's own, or the
                // handheld's (it went back to the KONKR's on every battery
                // step, Siham 2026-11-15).
                let sticker = about_sticker(&StickerFields {
                    battery: percent, serial: "0000130", dirty_digit: '0',
                });
                self.gpu.update_face(tex, &sticker);
            }
            if let Some(percent) = percent {
                let face = dslot_ui::word_ink(&format!("{percent}%"),
                    self.battery_ink(dslot_ui::footer_ink(self.footer_inked_dark)));
                let tex = match self.battery_texture {
                    Some(tex) => { self.gpu.update_face(tex, &face); tex }
                    None => { let tex = self.gpu.create_face(&face);
                        self.battery_texture = Some(tex); tex }
                };
                self.battery_face = Printed::new(tex, face.w);
            } else { self.battery_face = Printed::default(); }
        }
    }

    /// The battery percent's ink: red while it is low (#87).
    fn battery_ink(&self, ink: [u8; 3]) -> [u8; 3] {
        if dslot_ui::battery_low(self.battery, dslot_ui::LOW_PERCENT) { dslot_ui::LOW_RED } else { ink }
    }

    /// Over the game, under 10 % and not charging: a small red battery in
    /// the top right corner, a second on, a second off (#87).
    fn push_low_battery(&self, out: &mut Vec<Draw>) {
        if !dslot_ui::battery_low(self.battery, dslot_ui::VERY_LOW_PERCENT) { return; }
        if (self.born.elapsed().as_millis() / 1000) % 2 == 1 { return; }
        out.push(Draw::Tex {
            x: out_w() as f32 - 12.0 - dslot_ui::BADGE_W, y: 10.0,
            w: dslot_ui::BADGE_W, h: dslot_ui::BADGE_H, tex: self.low_battery_badge, alpha: 1.0,
        });
    }

    /// COPYING n% on Library's slot. folder row, redrawn as it moves.
    /// Moves the carts' grey toward the card's state: 0.3 s each way.
    fn advance_missing(&mut self) -> f32 {
        let target = if ROMS_MISSING.load(Ordering::Acquire) { 1.0 } else { 0.0 };
        let dt = self.missing_at.elapsed().as_secs_f32().min(0.1);
        self.missing_at = Instant::now();
        let step = dt / MISSING_FADE_S;
        self.missing_mix = if self.missing_mix < target { (self.missing_mix + step).min(target) }
            else { (self.missing_mix - step).max(target) };
        self.missing_mix
    }

    fn refresh_slot_copy_face(&mut self) {
        let percent = SLOT_FOLDER_COPY.load(Ordering::Acquire);
        if percent == self.slot_copy_shown { return; }
        self.slot_copy_shown = percent;
        if percent < 0 { return; }
        // "COPYING n%", or just "n%" where it would reach the row's own
        // label (a square screen like the Pocket Classic's, beta38).
        let long = quick_value_face(&if percent == 101 { "PREPARING".to_owned() }
            else if percent == 100 { "FINALIZING".to_owned() }
            else { format!("COPYING {percent}%") }, true);
        let label = self.menu_textures[library_rows()[LIBRARY_SLOT_ROW]].1 as f32 * 0.79;
        let room = out_w() as f32 - 34.0 - 37.0 - label - 24.0;
        let face = if long.w as f32 * 0.79 <= room { long }
            else { quick_value_face(&if percent == 101 { "PREP…".to_owned() }
                else if percent == 100 { "FINISHING".to_owned() }
                else { format!("{percent}%") }, true) };
        self.gpu.update_face(self.slot_copy_face.0, &face);
        self.slot_copy_face = (self.slot_copy_face.0, face.w, face.h);
    }

    fn handle(&mut self, input: Input) {
        match input {
            Input::ReloadVisuals => {
                // Triggered from Android SAF, applied on the GL thread only.
                let root = PATHS.lock().unwrap_or_else(|e| e.into_inner())
                    .as_ref().map(|(root, _)| root.clone());
                if let Some(root) = root {
                    dslot_ui::set_theme(dslot_store::Theme::read(&root));
                    self.refresh_menu_pill();
                    let custom_colours=root.join("Config/theme.txt").is_file();
                    self.slot_faces=if custom_colours { None }
                        else if self.settings.appearance == crate::settings::Appearance::Light {
                            Some(self.slot_light_faces)
                        } else { Some(self.slot_dark_faces) };
                    self.custom_wallpaper_present = root.join("Wallpapers/user.png").is_file();
                    // A freshly imported user.png shows at once, whatever was
                    // picked, None included (Siham 2026-11-09). An image
                    // imported for a shelf becomes that shelf's wallpaper.
                    let stamp = user_wallpaper_stamp(&root);
                    if let Some(shelf) = self.wallpaper_import.take() {
                        if let Some(file) = crate::wallpaper::for_shelf(&root, shelf) {
                            self.settings.set_shelf_wallpaper(shelf,
                                Some(crate::settings::WallpaperPick::File(file)));
                            self.persist_settings();
                        }
                    } else if stamp.is_some() && stamp != self.user_wallpaper_stamp {
                        self.settings.wallpaper =
                            crate::settings::WallpaperPick::File("user.png".into());
                        self.persist_settings();
                    }
                    self.user_wallpaper_stamp = stamp;
                    // A deleted custom image falls back to Default only if
                    // it was the current selection.
                    if let crate::settings::WallpaperPick::File(name) = &self.settings.wallpaper {
                        if !crate::wallpaper::list(&root).contains(name) {
                            self.settings.wallpaper = crate::settings::WallpaperPick::Default;
                            self.persist_settings();
                        }
                    }
                    // A shelf whose image is gone shows General's again.
                    let gone: Vec<String> = self.settings.wallpaper_shelves.iter()
                        .filter(|(_, pick)| matches!(pick, crate::settings::WallpaperPick::File(name)
                            if !root.join("Wallpapers").join(name).is_file()))
                        .map(|(key, _)| key.clone()).collect();
                    if !gone.is_empty() {
                        for key in gone { self.settings.wallpaper_shelves.remove(&key); }
                        self.persist_settings();
                    }
                    self.reload_wallpaper(Some(&root));
                    self.refresh_wallpaper_name();
                    self.refresh_wallpaper_edit_face();
                }
            }
            Input::StudioArt { uri, real, logo, kind, name } => self.studio_art(uri, real, logo, kind, name),
            Input::ReloadCartLabel { uri } => if !self.relabel.contains(&uri) { self.relabel.push_back(uri) },
            Input::SelectCart { uri } => { self.select_cart_by_uri(&uri); }
            Input::RommCatalog(entries) => self.romm_catalog(entries),
            Input::RommStatus(kind, text) => self.romm_status(kind, text),
            Input::RommLabel(id) => self.romm_label(id),
            Input::RommHeader(entry) => self.romm_header(entry),
            Input::RommProgress(done, total, percent) => self.romm_progress(done, total, percent),
            Input::RommDownloaded(id, ok) => self.romm_downloaded(id, ok),
            Input::GameDeleted(uri, ok) => self.game_deleted(uri, ok),
            Input::RommFilter(filter) => self.romm_filter(filter),
            Input::ExternalClose => {
                // A ROM, BIOS or slot. folder chosen from Library: the shelf,
                // as before 2.4, so its scan shows (Siham 2026-11-16). A
                // cancelled picker keeps Library and its row (ExternalReturn).
                // Also after a picker slot. opened by itself (the ROM folder
                // a slot folder names), with nothing pending.
                self.external_pending = false;
                self.menu_held = None;
                self.menu_seen = 0;
                if matches!(self.overlay, ShelfOverlay::Library { .. }) {
                    self.overlay = ShelfOverlay::None;
                }
            }
            Input::ExternalReturn => {
                self.profile_page.look_again();
                self.shelf_badge.look_again();
                if self.external_pending {
                    self.external_pending = false;
                    self.menu_held = None;
                    self.menu_seen = 0;
                    // Keep the original Menu and selected row when coming back
                    // from Cart Studio, Apps or the RetroAchievements panel.
                }
            }
            Input::Reset => {
                self.shelves_grid.reset();
                self.menu_held = None;
                // Nor of SELECT or a controller's keys (#138): a release
                // lost while away left them held.
                self.pad_held = Default::default();
                self.controls_listen = None;
                self.home_launch_held = false;
                // Android calls Reset onPause. Retain the *native menu* behind
                // Apps/Studio while the new Activity animates in, otherwise
                // the user briefly sees the cartridge carousel again.
                // Library > RomM closed by Android (Home, another app): its
                // page is left as with B, so the games downloading go to
                // the shelf one by one (they waited for a page shut long ago).
                if !self.external_pending && matches!(self.overlay, ShelfOverlay::Romm) {
                    self.leave_romm(ShelfOverlay::None);
                }
                if !self.external_pending {
                    self.overlay = ShelfOverlay::None;
                }
                for shelf in &mut self.shelves {
                    shelf.release_hold();
                }
            }
            Input::Suspend => {
            }
            Input::SlotButtonReleased => {
                self.home_launch_held = false;
            }
            Input::LidCover(closed, now) => {
                if closed == self.lid_covered { return; }
                self.lid_covered = closed;
                self.lid_title_started = None;
                // Animations are always on (Siham 2026-11-15).
                if now { self.lid_t = if closed { 1.0 } else { 0.0 }; }
                if closed {
                    self.lid_ticks = 0;
                    self.lid_shelf_index = self.shelves.get(self.active).map(|s| (self.active, s.index));
                    // Drifting Shelf drifts on from the cart in view
                        // (Siham 2026-11-15); Random Cart draws one.
                    match self.settings.rotate_shelf_cover {
                        2 => self.lid_random_cart(),
                        1 => self.lid_last_played(),
                        _ => {}
                    }
                } else if let Some((active, index)) = self.lid_shelf_index.take() {
                    // Drifting Shelf, Last Played, Random Cart: opened on the
                    // cart shown while closed (Siham 2026-11-15). The clocks
                    // and the black screen give the cart left before.
                    if matches!(self.settings.rotate_shelf_cover, 0..=2) { return; }
                    if active < self.shelves.len() && !self.shelves[active].carts.is_empty() {
                        self.active = active;
                        if index < self.shelves[active].carts.len() { self.shelves[active].select(index); }
                    }
                }
            }
            Input::LidStep => {
                if self.lid_covered && matches!(self.overlay, ShelfOverlay::None) {
                    match self.settings.rotate_shelf_cover {
                        0 => if let Some(shelf) = self.shelves.get_mut(self.active) { shelf.right(); },
                        2 => {
                            self.lid_ticks += 1;
                            // One a minute: ten of Android's 6 s steps.
                            if self.lid_ticks >= 10 { self.lid_ticks = 0; self.lid_random_cart(); }
                        }
                        _ => {}
                    }
                }
            }
            Input::UpdateProgress(percent) => {
                if self.update_status == 3 {
                    self.set_download_text(&format!("DOWNLOADING {}%", percent.min(100)));
                }
            }
            Input::UpdateStatus(status, installed, available, automatic) => {
                // A new download starts without a percentage until the first.
                if status == 3 && self.update_status != 3 { self.set_download_text(MENU_TEXT[114]); }
                self.update_status = status.min(5);
                self.update_auto = automatic;
                // Two selection rows regardless of update status.
                for (label, is_installed) in [(installed, true), (available, false)] {
                    if label.is_empty() || !label.is_ascii() || label.len() > 48 {
                        continue;
                    }
                    let face = quick_value_face(&label, true);
                    let existing = if is_installed { self.update_installed_face }
                        else { self.update_version_face };
                    let tex = match existing {
                        Some((tex,_,_)) => {
                            self.gpu.update_face(tex, &face);
                            tex
                        }
                        None => self.gpu.create_face(&face),
                    };
                    if is_installed {
                        self.update_installed_face = Some((tex,face.w,face.h));
                    } else {
                        self.update_version_face = Some((tex,face.w,face.h));
                    }
                }
            }
            Input::ShelfStatus(code) => {
                self.shelf_status = if usize::from(code) < SHELF_STATUS_TEXT.len() {
                    code
                } else { 0 };
                if status_has_bar(self.shelf_status) { self.set_scan_progress(0, 0); }
            }
            Input::ScanProgress(done, total) => self.set_scan_progress(done, total),
            Input::GameError { uri, message } => {
                if !self.inserted || !self.awaiting_game
                    || self.requested_uri.as_deref() != Some(uri.as_str())
                {
                    return;
                }
                // "say:" a sentence for the player as is; "quiet:" the player
                // chose not to play (B in a window): no message (beta38).
                if let Some(text) = message.strip_prefix("say:") {
                    crate::log_info(&format!("Launch held: {text}"));
                    set_message(text.to_string());
                } else if let Some(why) = message.strip_prefix("quiet:") {
                    crate::log_info(&format!("Launch cancelled: {why}"));
                    // Back from a game played in another emulator: it was
                    // played, so it goes first on Recents (its cart is still
                    // the selected one, seated until now).
                    if why == EXTERNAL_RETURN { self.record_recent(); }
                } else {
                    set_error_message(game_error_text(&message), &message);
                }
                crate::frame_watch::cancel();
                self.awaiting_game = false;
                self.inserted = false;
                self.requested_uri = None;
            }
            Input::PadKey { device, code, pressed, stick } =>
                self.pad_key(device, code, pressed, stick),
            Input::Controllers(devices) => self.controllers_changed(devices),
            Input::Touch(action, x, y, ms) => self.touch(action, x, y, ms),
            Input::Key(code, pressed) => {
                // A Map or Detect waits for a controller's button (pad_key);
                // the slot. button cancels it.
                if self.controls_listen.is_some() {
                    if pressed && code == crate::controls::MODE { self.controls_listen = None; }
                    return;
                }
                if matches!(code, 19 | 20) {
                    if !pressed {
                        if self.menu_held.is_some_and(|(held,_,_)|held==code) {
                            self.menu_held=None;
                        }
                    } else if !self.menu_repeat_dispatch
                        && !matches!(self.overlay,ShelfOverlay::None)
                    {
                        self.menu_held=Some((code,self.born.elapsed().as_millis() as u64+400,0));
                    }
                } else if pressed && matches!(code,96|97|108) {
                    self.menu_held=None;
                }
                // KONKR's top-round controller key emits Linux BTN_MODE. Android
                // normally delivers that as KEYCODE_BUTTON_MODE (110); this is
                // separate from the system HOME launcher key.
                if code == 110 {
                    // On the carousel ONLY, Home/MODE mirrors A's insert and
                    // 400ms fresh-launch logic. Consumed releases never enter
                    // the game menu or the system launcher.
                    if self.home_launch_held {
                        if !pressed {
                            self.home_launch_held = false;
                            self.handle(Input::Key(96, false));
                        }
                        return;
                    }
                    if pressed && !self.inserted && matches!(self.overlay, ShelfOverlay::None) && self.shelves.get(self.active).is_some_and(|s| !s.carts.is_empty()) {
                        self.home_launch_held = true;
                        self.handle(Input::Key(96, true));
                        return;
                    }
                    // START remains the ONLY menu key on the carousel.
                    return;
                }

                if matches!(self.overlay, ShelfOverlay::Shelves { .. }) && matches!(code, 104 | 105) {
                    self.shelves_trigger(code, pressed);
                    return;
                }
                if matches!(self.overlay, ShelfOverlay::Shelves { .. }) && !pressed && matches!(code, 21 | 22) {
                    self.shelves_release(code);
                    return;
                }
                if self.overlay != ShelfOverlay::None {
                    if pressed {
                        match self.overlay {
                            ShelfOverlay::Shelves { .. } => self.shelves_key(code),
                            ShelfOverlay::Menu { row } => match code {
                                19 | 20 | 102 | 103 => {
                                    self.overlay = ShelfOverlay::Menu {
                                        row: move_menu_row(row, code, MAIN_MENU_ROWS.len(), self.menu_repeat_dispatch),
                                    };
                                }
                                // Debounce taps while Apps, Studio or RA is opening.
                                96 if !self.external_pending => {
                                    self.overlay = match MAIN_MENU_ROWS.get(row).copied() {
                                        // Search: the library listed for its window,
                                        // the menu kept behind it.
                                        Some(SEARCH_ROW) => {
                                            self.publish_search_index();
                                            UI_ACTION.lock().unwrap_or_else(|e| e.into_inner())
                                                .push_back(SEARCH_ACTION);
                                            self.external_pending = true;
                                            ShelfOverlay::Menu { row }
                                        },
                                        Some(COLLECTIONS_ROW) => {
                                            UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(156);
                                            self.external_pending = true;
                                            ShelfOverlay::Menu { row }
                                        },
                                        Some(QUICK_ROW) => {
                                            UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(155);
                                            self.external_pending = true;
                                            ShelfOverlay::Menu { row }
                                        },
                                        Some(1) => ShelfOverlay::Library { row: 0 },
                                        Some(48) => {
                                            UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(15);
                                            self.external_pending = true;
                                            ShelfOverlay::Menu { row }
                                        },
                                        Some(25) => ShelfOverlay::Settings { row: 0 },
                                        _ => ShelfOverlay::Menu { row },
                                    };
                                }
                                97 | 108 | 109 => self.close_menu(),
                                _ => {}
                            },
                            ShelfOverlay::Library { row } => match code {
                                19 | 20 | 102 | 103 => {
                                    let n = library_rows().len();
                                    let next = move_menu_row(row, code, n, self.menu_repeat_dispatch);
                                    self.overlay = ShelfOverlay::Library { row: next };
                                }
                                96 if row == library_row(LIBRARY_SAVES) =>
                                    self.overlay = ShelfOverlay::SavesStates { row: 0 },
                                // RomM, after Saves & States (Siham 2026-11-16).
                                96 if row == library_row(LIBRARY_ROMM) && !self.external_pending => self.open_romm(),
                                // Cart Studio: every cart's label and shell (X edits the cart in hand).
                                96 if row == library_row(LIBRARY_CART_STUDIO) => if self.open_cart_library() {
                                    self.overlay = ShelfOverlay::CartLibrary;
                                },
                                96 if !self.external_pending => if let Some(action) = match library_rows().get(row).copied() {
                                    // D-Slot Folder (its window, then Android's
                                    // picker), ROM, BIOS, Refresh.
                                    Some(149) => Some(70),
                                    Some(LIBRARY_ROM_FOLDER) => Some(1),
                                    Some(LIBRARY_REFRESH) => Some(2),
                                    _ => None,
                                } {
                                    UI_ACTION.lock().unwrap_or_else(|e| e.into_inner())
                                        .push_back(action);
                                    // Keep Library and its row behind the Android picker:
                                    // both selection and cancellation send ExternalReturn.
                                    // Refresh has no picker and shows its scan on the shelf.
                                    if action == 2 { self.overlay = ShelfOverlay::None; }
                                    else { self.external_pending = true; }
                                },
                                97 => self.overlay = ShelfOverlay::Menu { row: main_menu_row(1) },
                                108 | 109 => self.close_menu(),
                                _ => {}
                            },
                            ShelfOverlay::SavesStates { row } => match code {
                                19 | 20 | 102 | 103 => {
                                    let next = move_menu_row(row, code, saves_rows().len(), self.menu_repeat_dispatch);
                                    self.overlay = ShelfOverlay::SavesStates { row: next };
                                }
                                // Identical left/right + A toggle to Settings.
                                // Keep the selected row and refresh value in place.
                                21 | 22 | 96 if saves_row(SAVES_ROMM) == Some(row) => {
                                    UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(71);
                                }
                                96 if saves_row(SAVES_SAVE_FOLDER) == Some(row) && !self.external_pending => {
                                    // The save folder's picker.
                                    UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(5);
                                    self.external_pending = true;
                                }
                                97 => self.overlay = ShelfOverlay::Library { row: library_row(LIBRARY_SAVES) },
                                108 | 109 => self.close_menu(),
                                _ => {}
                            },
                            ShelfOverlay::ControlsSettings { .. } | ShelfOverlay::ControlsPort { .. }
                            | ShelfOverlay::Hotkeys { .. } =>
                                self.controls_menu_key(code),
                            ShelfOverlay::CartStudio => self.cart_studio_key(code),
                            ShelfOverlay::CartLibrary => self.cart_library_key(code),
                            ShelfOverlay::Romm => self.romm_key(code),
                            ShelfOverlay::Settings { row } => match code {
                                19 | 20 | 102 | 103 => self.overlay = ShelfOverlay::Settings {
                                    row: move_menu_row(row, code, settings_rows().len(), self.menu_repeat_dispatch),
                                },
                                96 => match settings_rows().get(row).copied() {
                                    Some(85) => self.overlay = ShelfOverlay::ThemeSettings { row: 0 },
                                    Some(81) => self.overlay = ShelfOverlay::GeneralSettings { row: 0 },
                                    Some(31) => {
                                        self.prepare_about();
                                        self.overlay = ShelfOverlay::About { row: 0 };
                                    },
                                    // A window over Settings, which sends
                                    // ExternalReturn when it closes.
                                    Some(ARTWORK_ROW) => if !self.external_pending {
                                        UI_ACTION.lock().unwrap_or_else(|e| e.into_inner())
                                            .push_back(ARTWORK_ACTION);
                                        self.external_pending = true;
                                    },
                                    Some(SETUP_WIZARD_ROW) => if !self.external_pending {
                                        UI_ACTION.lock().unwrap_or_else(|e| e.into_inner())
                                            .push_back(SETUP_WIZARD_ACTION);
                                        self.external_pending = true;
                                    },
                                    Some(125) => self.overlay = ShelfOverlay::ControlsSettings { row: 0 },
                                    Some(146) => self.overlay = ShelfOverlay::RotateSettings { row: 0 },
                                    _ => return,
                                },
                                97 => self.overlay = ShelfOverlay::Menu { row: main_menu_row(25) },
                                108 | 109 => self.close_menu(),
                                _ => {}
                            },
                            ShelfOverlay::GeneralSettings { row } => match code {
                                19 | 20 | 102 | 103 => self.overlay = ShelfOverlay::GeneralSettings {
                                    row: move_menu_row(row, code, self.general_rows().len(), self.menu_repeat_dispatch),
                                },
                                21 | 22 | 96 => {
                                    self.cycle_general_row(row,code!=21,code==96);
                                },
                                97 => self.overlay = ShelfOverlay::Settings { row: settings_row(81) },
                                108 | 109 => self.close_menu(),
                                _ => {}
                            },
                            ShelfOverlay::ThemeSettings { row } => match code {
                                19 | 20 | 102 | 103 => self.overlay = ShelfOverlay::ThemeSettings {
                                    row: move_menu_row(row, code, THEME_ROWS.len(), self.menu_repeat_dispatch),
                                },
                                21 | 22 | 96 => self.cycle_theme_row(row, code != 21, code == 96),
                                97 => self.overlay = ShelfOverlay::Settings { row: settings_row(85) },
                                108 | 109 => self.close_menu(),
                                _ => {}
                            },
                            ShelfOverlay::WallpaperSettings { row } => {
                                // A row past the end (an older page) comes
                                // back onto it.
                                let count = self.wallpaper_rows().0.len();
                                let row = row.min(count - 1);
                                match code {
                                    19 | 20 | 102 | 103 => self.overlay = ShelfOverlay::WallpaperSettings {
                                        row: move_menu_row(row, code, count, self.menu_repeat_dispatch),
                                    },
                                    21 | 22 | 96 => self.cycle_wallpaper_row(row, code != 21, code == 96),
                                    97 => self.overlay = ShelfOverlay::ThemeSettings { row: THEME_OPTIONS_ROW },
                                    108 | 109 => self.close_menu(),
                                    _ => {}
                                }
                            },
                            ShelfOverlay::InterfaceSettings { row } => match code {
                                19 | 20 | 102 | 103 => self.overlay = ShelfOverlay::InterfaceSettings {
                                    row: move_menu_row(row, code, interface_rows().0.len(), self.menu_repeat_dispatch),
                                },
                                21 | 22 | 96 => {
                                    if let Some(&key) = interface_rows().1.get(row) {
                                        self.change_setting(key, code != 21);
                                    }
                                },
                                97 => self.overlay = ShelfOverlay::GeneralSettings { row: INTERFACE_STATUS_ROW },
                                108 | 109 => self.close_menu(),
                                _ => {}
                            },
                            ShelfOverlay::RotateSettings { row } => match code {
                                19 | 20 | 102 | 103 => self.overlay = ShelfOverlay::RotateSettings {
                                    row: move_menu_row(row, code, ROTATE_ROWS.len(), self.menu_repeat_dispatch),
                                },
                                21 | 22 | 96 => match ROTATE_KEYS.get(row).copied() {
                                    // Android's own page grants the right; slot. gives it back,
                                    // asked first, on the arrows as on A (Siham 2026-11-15).
                                    Some(85) => UI_ACTION.lock().unwrap_or_else(|e| e.into_inner())
                                        .push_back(match ROTATE_SLEEP_STATE.load(Ordering::Acquire) {
                                            1 => 61, 2 => 62, _ => 60 }),
                                    Some(key) => self.change_setting(key, code != 21),
                                    None => {}
                                },
                                97 => self.overlay = ShelfOverlay::Settings { row: settings_row(146) },
                                108 | 109 => self.close_menu(),
                                _ => {}
                            },
                            ShelfOverlay::About { row } => match code {
                                19 | 20 | 102 | 103 => self.overlay = ShelfOverlay::About {
                                    row: move_menu_row(row, code, 2, self.menu_repeat_dispatch),
                                },
                                96 => {
                                    let action = if row == 0 {
                                        about_primary_action(self.update_status)
                                    } else { 22 };
                                    UI_ACTION.lock().unwrap_or_else(|e| e.into_inner())
                                        .push_back(action);
                                },
                                21 | 22 if row == 1 =>
                                    UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(22),
                                // X: slot.'s logs saved to a file (#107).
                                99 => UI_ACTION.lock().unwrap_or_else(|e| e.into_inner())
                                    .push_back(EXPORT_LOGS_ACTION),
                                97 => self.overlay = ShelfOverlay::Settings { row: settings_row(31) },
                                108 | 109 => self.close_menu(),
                                _ => {}
                            },
                            ShelfOverlay::None => {}
                        }
                    }
                    return;
                }
                // L3 on the shelf: Quick Settings slides down (QuickPanel.kt).
                if code == 106 {
                    if pressed && !self.inserted && self.progress <= 0.0 && !self.external_pending {
                        self.shelves[self.active].release_hold();
                        UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(155);
                        self.external_pending = true;
                    }
                    return;
                }
                // R3 on the shelf: Shelf View, Carousel or Grid (D-Slot).
                if code == 107 {
                    if pressed && !self.inserted && self.progress <= 0.0 && !self.lid_covered
                        && self.triggers.hold.is_none() && self.triggers.ejecting.is_none() {
                        self.cycle_shelf_view();
                        set_message(match self.settings.shelf_view {
                            crate::settings::ShelfView::Grid => "Shelf View: Grid",
                            crate::settings::ShelfView::List => "Shelf View: List",
                            crate::settings::ShelfView::Carousel => "Shelf View: Carousel",
                            crate::settings::ShelfView::CoverFlow => "Shelf View: Cover Flow",
                        }.into());
                    }
                    return;
                }
                // The grid's own keys: the D-pad in two dimensions, L2 / R2
                // a letter (runtime/shelf_grid.rs).
                if self.shelf_grid_on() && self.shelf_grid_key(code, pressed) { return; }
                // The list's: Up / Down a game, Left / Right a page (runtime/shelf_list.rs).
                if self.shelf_list_on() && self.shelf_list_key(code, pressed) { return; }
                // L2 / R2 on the carousel: a tap shows the GBA Video shelf,
                // both held delete the game (Siham 2026-11-10).
                if matches!(code, 104 | 105) {
                    if !self.inserted && self.progress == 0.0 { self.carousel_trigger(code, pressed); }
                    return;
                }
                if pressed {
                    match code {
                        // X edits the current cartridge directly without insertion.
                        99 if !self.inserted && !self.shelves[self.active].carts.is_empty() => {
                            self.open_cart_studio();
                            return;
                        }
                        // Original Slot v1.7: Y silently toggles the star.
                        // All per-ROM settings remain in Pause -> Settings.
                        100 if !self.inserted => {
                            self.toggle_favorite();
                            return;
                        }
                        // D-Slot: SELECT opens the menu. START picks how the cart
                        // plays (SELECT's job in slot.): its built-in core when
                        // this APK has cores, else its emulator (LAUNCH WITH).
                        108 if !self.inserted
                            && !self.shelves[self.active].carts.is_empty() => {
                            self.open_launch_with();
                            return;
                        }
                        108 | 109 if !self.inserted => {
                            self.shelves[self.active].release_hold();
                            self.open_main_menu(None);
                            return;
                        }
                        102 | 103 if !self.inserted => {
                            let delta = if code == 102 { -1 } else { 1 };
                            // An empty platform is never a visible stop.
                            let next = self.next_shelf(self.active, delta);
                            if next != self.active {
                                self.shelves[self.active].release_hold();
                                self.active = next;
                                self.progress = 0.0;
                                self.letter_shown_at = None;
                                self.platform_shown_at = Some(Instant::now());
                                self.last_cart_navigation = Instant::now();
                            }
                            return;
                        }
                        96 if !self.inserted && self.shelves[self.active].carts.is_empty() => {
                            self.refusal = Some(dslot_ui::Refusal::started(
                                self.born.elapsed().as_millis() as u64));
                            return;
                        }
                        96 if !self.inserted && ROMS_MISSING.load(Ordering::Acquire) => {
                            self.refusal = Some(dslot_ui::Refusal::started(
                                self.born.elapsed().as_millis() as u64));
                            set_message("The SD card with your games isn't in.".into());
                            return;
                        }
                        96 if !self.inserted && !self.shelves[self.active].carts.is_empty()
                            && self.selected_test_cart() => {
                            // A 3.0 test cart goes in and stays seated: no
                            // core to start yet (3.0.0-cartes1).
                            self.inserted = true;
                            self.insert_started = Some(Instant::now());
                            set_message("No core yet for this test cart.".into());
                            return;
                        }
                        96 if !self.inserted && !self.shelves[self.active].carts.is_empty() => {
                            self.inserted = true;
                            // A launch owns the CPU: the disk fill waits.
                            self.cart_render.stop_filling();
                            let selected = &self.shelves[self.active].carts[self.shelves[self.active].index];
                            let uri = selected.rom.to_string_lossy();
                            self.insert_started = Some(Instant::now());
                            crate::frame_watch::insert_started();
                            // ROM files, which Android hands to the game's emulator.
                            if uri.starts_with("content://") {
                                let uri = uri.into_owned();
                                let platform = selected.platform;
                                *LAUNCH_CORE.lock().unwrap_or_else(|e| e.into_inner()) =
                                    PATHS.lock().unwrap_or_else(|e| e.into_inner()).as_ref()
                                        .map(|(storage, _)| (uri.clone(),
                                            core_selection::selected_for(storage, &uri, platform)));
                                self.requested_uri = Some(uri.clone());
                                self.awaiting_game = true;
                                *REQUEST.lock().unwrap_or_else(|e| e.into_inner()) = Some(uri);
                            }
                            return;
                        }
                        97 if !self.inserted && self.progress <= 0.0 && !self.settings.shelves_off
                            && self.triggers.hold.is_none() && self.triggers.ejecting.is_none()
                            && !self.lid_covered && self.lid_t <= 0.0 => {
                            self.open_shelves();
                            return;
                        }
                        97 => {
                            if self.inserted && self.progress > 0.0 {
                                self.eject_sound_armed = true;
                            }
                            if self.inserted { crate::frame_watch::cancel(); }
                            self.inserted = false;
                            self.awaiting_game = false;
                            self.requested_uri = None;
                            *REQUEST.lock().unwrap_or_else(|e| e.into_inner()) = None;
                            return;
                        }
                        _ => {}
                    }
                }
                if code == 96 && !pressed {
                    return;
                }
                let ms = self.born.elapsed().as_millis() as u64;
                if !self.inserted && pressed && matches!(code,19..=22) {
                    self.last_cart_navigation=Instant::now();
                }
                let shelf = &mut self.shelves[self.active];
                let before = shelf.index;
                match (code, pressed) {
                    (21, true) if !self.inserted => shelf.hold_left(ms),
                    (22, true) if !self.inserted => shelf.hold_right(ms),
                    (21, false) => shelf.release_left(),
                    (22, false) => shelf.release_right(),
                    (19, true) if !self.inserted => shelf.hold_up(ms),
                    (20, true) if !self.inserted => shelf.hold_down(ms),
                    (19, false) => shelf.release_up(),
                    (20, false) => shelf.release_down(),
                    _ => {}
                }
                let jumped= !self.inserted && pressed && (code==19 || code==20)
                    && shelf.index!=before;
                if jumped { self.show_selected_letter(); }
            }
        }
    }

    fn upload_clear_material(&mut self, key:(usize,usize), layers:[dslot_ui::CartFace;3]) {
        let textures=if let Some(existing)=self.clear_material {
            for (tex,face) in existing.tex.iter().copied().zip(layers) {
                self.gpu.update_face(tex, &face);
            }
            existing.tex
        } else {
            layers.map(|face|self.gpu.create_face(&face))
        };
        self.clear_material=Some(ClearMaterial{key,tex:textures});
    }
    /// START (or a finger pushing the middle cart up, touch.rs): the cart
    /// asks how this game launches (MainActivity's LAUNCH WITH window,
    /// which sends ExternalReturn when it closes).
    /// SELECT's main menu, from the shelf (None) or from the shelves page
    /// on tile `rack`. With no games yet it opens on Library, where the
    /// shelf's hints say to go.
    pub(super) fn open_main_menu(&mut self, from_shelves: Option<usize>) {
        self.menu_origin = from_shelves;
        self.menu_held = None;
        let row = if self.shelves.iter().all(|s| s.carts.is_empty()) { main_menu_row(1) } else { 0 };
        self.overlay = ShelfOverlay::Menu { row };
    }

    /// Where closing the menu goes: the screen SELECT opened it from.
    pub(super) fn menu_origin_overlay(&self) -> ShelfOverlay {
        match self.menu_origin {
            Some(rack) if !self.settings.shelves_off
                && self.shelves.get(rack).is_some_and(|s| !s.carts.is_empty()) =>
                ShelfOverlay::Shelves { rack },
            _ => ShelfOverlay::None,
        }
    }

    /// SELECT (or START) in the menu or any of its pages: closed all the
    /// way, back to the shelf or the shelves page it was opened from.
    pub(super) fn close_menu(&mut self) {
        self.menu_held = None;
        self.overlay = self.menu_origin_overlay();
        self.menu_origin = None;
    }

    /// What the second screen shows (SELECTED_CART): the chosen cart on
    /// the shelf, as a carousel or a grid; the highlighted shelf on the
    /// shelves page; nothing elsewhere.
    pub(super) fn selected_export(&self) -> Option<String> {
        let on_shelf = !self.inserted && !self.awaiting_game
            && matches!(self.overlay, ShelfOverlay::None);
        if on_shelf {
            self.shelves[self.active].carts
                .get(self.shelves[self.active].index)
                .map(|cart| selected_cart_line(cart.platform.name(), cart.navigation_title(),
                    &cart.rom.to_string_lossy(), cart.platform.dir_name()))
        } else if let (ShelfOverlay::Shelves { rack }, false, false) = (self.overlay, self.inserted, self.awaiting_game) {
            // The shelves page: the highlighted shelf, for the second
            // screen's system page.
            let games = self.shelves.get(rack).map_or(0, |shelf| shelf.carts.len());
            Some(match rack {
                RECENTS_RACK => selected_system_line("Recents", "", games, "recents"),
                FAVORITES_RACK => selected_system_line("Favorites", "", games, "favorites"),
                _ => match Platform::ALL.get(rack) {
                    Some(p) => selected_system_line(p.name(), p.dir_name(), games, "system"),
                    None => selected_system_line("", "", games, "system"),
                },
            })
        } else if let (Some((page, label)), false, false) = (self.menu_focus(), self.inserted, self.awaiting_game) {
            // A menu page (Diego 2026-12-18): its highlighted row and what
            // it does, over the game still on the shelf.
            let text = MENU_TEXT.get(label).copied().unwrap_or("");
            let cart = self.shelves[self.active].carts.get(self.shelves[self.active].index);
            Some(selected_menu_line(page, text, menu_help(text), cart.map(|cart|
                selected_cart_line(cart.platform.name(), cart.navigation_title(),
                    &cart.rom.to_string_lossy(), cart.platform.dir_name()))))
        } else { None }
    }

    /// A menu page with a bottom-screen explanation: its name and the
    /// label of its highlighted row.
    fn menu_focus(&self) -> Option<(&'static str, usize)> {
        let pick = |rows: &[usize], row: usize| rows.get(row).copied();
        match self.overlay {
            ShelfOverlay::Menu { row } => Some(("Menu", pick(&MAIN_MENU_ROWS, row)?)),
            ShelfOverlay::Library { row } => Some(("Library", pick(library_rows(), row)?)),
            ShelfOverlay::SavesStates { row } => Some(("Saves & States", pick(saves_rows(), row)?)),
            ShelfOverlay::Settings { row } => Some(("Settings", pick(settings_rows(), row)?)),
            ShelfOverlay::GeneralSettings { row } => Some(("Home Screen", pick(&INTERFACE_PAGE_ROWS, row)?)),
            ShelfOverlay::InterfaceSettings { row } => Some(("Status Bar", pick(interface_rows().0, row)?)),
            ShelfOverlay::ThemeSettings { row } => Some(("Theme", pick(&THEME_ROWS, row)?)),
            ShelfOverlay::RotateSettings { row } => Some(("Handheld", pick(&ROTATE_ROWS, row)?)),
            _ => None,
        }
    }

    pub(super) fn open_launch_with(&mut self) {
        let Some(selected) = self.shelves[self.active].carts.get(self.shelves[self.active].index) else { return };
        if !self.external_pending && !dslot_ui::is_test_cart(selected) {
            self.shelves[self.active].release_hold();
            UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).push_back(LAUNCH_WITH_ACTION);
            self.external_pending = true;
        }
    }

    fn clear_layers(&self) -> ([Option<dslot_gfx::TexId>;2],Option<dslot_gfx::TexId>) {
        let selected=self.shelves.get(self.active).map(|s|(self.active,s.index));
        match (self.clear_material,selected) {
            (Some(layer),Some(key)) if layer.key==key =>
                ([Some(layer.tex[0]),Some(layer.tex[1])],Some(layer.tex[2])),
            _ => ([None,None],None),
        }
    }

    // Upstream Slot rasterizes its artwork on worker threads. Keep the same
    // separation on Android: no slow PNG decode/embossing on the GLES thread.
    // GPU texture uploads stay on their GL owner and are bounded per frame.
    /// A cart's label file changed: redraw its face on every shelf.
    /// One arrived label onto its cart, when no game is on or starting and
    /// the shelf has been still a moment (its face is drawn on this thread).
    fn relabel_one(&mut self) {
        if self.relabel.is_empty() || self.inserted || self.awaiting_game
            || self.shelves.get(self.active).is_some_and(|s| s.is_scrolling())
            || self.last_cart_navigation.elapsed() < Duration::from_millis(250)
            // Nor while a cart flies to or from Cart Studio.
            || self.studio_flight.is_some_and(|f| f.flying()) { return; }
        if let Some(uri) = self.relabel.pop_front() {
            self.reload_cart_label(&uri);
            crate::frame_watch::did(crate::frame_watch::WORK_LABEL);
        }
    }

    fn reload_cart_label(&mut self, uri: &str) {
        for (sid, shelf) in self.shelves.iter().enumerate() {
            for (index, cart) in shelf.carts.iter().enumerate() {
                if cart.rom.to_string_lossy() == uri {
                    // A face rendered before the label came is never shown.
                    self.cart_render.invalidate((sid, index));
                    // A face on the shelf is drawn again by the raster
                    // workers, not here: drawing it on this thread held the
                    // shelf up to 250ms per label on the KONKR (beta41).
                    if shelf.face(index).is_some() {
                        if !self.relabelled.contains(&(sid, index)) { self.relabelled.push((sid, index)); }
                        self.cart_render.request((sid, index), cart, false);
                    }
                }
            }
        }
    }

    fn prepare_visible(&mut self) {
        // During scrolling cap uploads to one per frame and never work on
        // background disk tasks on the OpenGL thread.
        // A launch owns the CPU: an inserted cartridge stops the idle fill.
        let quiet=!self.inserted
            && self.last_cart_navigation.elapsed()>=CART_IDLE_GRACE
            && !self.shelves[self.active].is_scrolling()
            && matches!(self.overlay,ShelfOverlay::None);
        // A cartridge transition needs the selected face, not a second
        // unrelated upload in the same frame. Keep the existing 2ms budget
        // and all requests/ordering; only defer one ready face to next frame.
        let cart_transition = self.inserted || self.progress > 0.0;
        let limit=if cart_transition { 1 } else { 2 };
        let upload_started=Instant::now();
        let mut uploads=0u32;
        // Shelf View's Grid: the carts it shows and the rows next to them.
        let grid_window = self.shelf_grid_window();
        for _ in 0..limit {
            if upload_started.elapsed()>=CART_GPU_UPLOAD_BUDGET {break}
            let Some(((shelf_id,index),face,layers))=self.cart_render.ready() else {break};
            crate::frame_watch::did(crate::frame_watch::WORK_LABEL);
            uploads+=1;
            // Library > RomM's carts live on its page, not on a shelf.
            if shelf_id==romm::ROMM_RACK { self.romm_face(index,&face); continue; }
            let Some(shelf)=self.shelves.get(shelf_id) else {continue};
            if index>=shelf.carts.len(){continue}
            if let Some(layers)=layers {
                if shelf_id==self.active && index==shelf.index {
                    self.upload_clear_material((shelf_id,index),layers);
                }
            }
            if let Some(tex) = self.shelves[shelf_id].face(index) {
                // A new label's face over the old one.
                if let Some(at) = self.relabelled.iter().position(|k| *k == (shelf_id, index)) {
                    self.relabelled.swap_remove(at);
                    self.gpu.update_face(tex, &face);
                }
                continue
            }
            let texture = if self.texture_cache.len() >= CART_TEXTURE_CACHE_CAPACITY {
                // Pin selected +/- one cart from each nonempty shelf (up to
                // 15 across GBA/GB/GBC/Recents/Favorites). Preserve warm art
                // while the 96-face LRU bounds shared GPU memory.
                // Distances wrap: on the first cart the left neighbour is the
                // last one, and evicting it made it flicker on every upload.
                // Nothing on screen on the active shelf is ever taken.
                let active = self.active;
                let on_screen = self.shelves[active].on_screen();
                let in_grid = |index: &usize| grid_window.as_ref().is_some_and(|w| w.contains(index));
                let victim = self.texture_cache.iter().position(|(sid, index, _)| {
                    self.shelves.get(*sid).is_none_or(|shelf|
                        shelf.carts.is_empty()
                            || (cyclic_distance(shelf.index, *index, shelf.carts.len()) > 1
                                && !(*sid == active && (on_screen.contains(index) || in_grid(index)))))
                }).unwrap_or(0);
                let (old_shelf, old_index, tex) = self.texture_cache
                    .remove(victim).expect("nonempty texture pool");
                if let Some(shelf) = self.shelves.get_mut(old_shelf) {
                    shelf.take_face(old_index);
                }
                self.gpu.update_face(tex, &face);
                tex
            } else {
                self.gpu.create_face(&face)
            };
            self.shelves[shelf_id].set_face(index, texture);
            self.texture_cache.push_back((shelf_id, index, texture));
        }
        let shelf_id = self.active;
        let selected = self.shelves[shelf_id].index;
        let blank = if let Some(window) = grid_window.clone() {
            window.filter(|index| self.shelves[shelf_id].face(*index).is_none()).count() as u32
        } else if matches!(self.overlay, ShelfOverlay::None) && !self.inserted {
            self.shelves[shelf_id].on_screen().into_iter()
                .filter(|index| self.shelves[shelf_id].face(*index).is_none()).count() as u32
        } else { 0 };
        crate::frame_watch::labels_frame(uploads, blank);
        if quiet && self.last_cart_navigation.elapsed() >= DISK_FILL_AFTER && self.cart_render.is_idle() {
            self.fill_disk_cache();
        }
        // Priorities are recomputed every frame, so a rapid D-pad or L1/R1
        // turn promotes new visible carts ahead of stale background requests.
        // Order: selected, active +/-1, next/previous system, the rest.
        let mut priority: Vec<(usize,usize)> = selected_prefetch_entry(&self.shelves,shelf_id)
            .into_iter().collect();
        // The grid's carts, the rows shown first, before anything else.
        if let Some(window) = grid_window {
            let shown = self.shelf_grid_shown_rows();
            for index in shown.clone().chain(window.filter(|i| !shown.contains(i))) {
                if !priority.contains(&(shelf_id,index)) { priority.push((shelf_id,index)); }
            }
        }
        for delta in [-1isize,1] {
            let pos=(selected as isize+delta).rem_euclid(
                self.shelves[shelf_id].carts.len().max(1) as isize) as usize;
            if !self.shelves[shelf_id].carts.is_empty()
                && !priority.contains(&(shelf_id,pos)) {
                priority.push((shelf_id,pos));
            }
        }
        for direction in [1,-1] {
            let sid=next_nonempty_shelf(&self.shelves,shelf_id,direction);
            if sid!=shelf_id && !priority.contains(&(sid,self.shelves[sid].index)) {
                priority.push((sid,self.shelves[sid].index));
            }
        }
        for index in self.shelves[shelf_id].on_screen() {
            if !priority.contains(&(shelf_id,index)) {
                priority.push((shelf_id,index));
            }
        }
        // While the shelf moves, the carts about to come on screen, the
        // way it goes (3.2 perf): their faces are ready when they arrive.
        for index in self.shelves[shelf_id].coming(CART_LOOK_AHEAD) {
            if !priority.contains(&(shelf_id,index)) {
                priority.push((shelf_id,index));
            }
        }
        for direction in [1,-1] {
            let sid=next_nonempty_shelf(&self.shelves,shelf_id,direction);
            if sid==shelf_id { continue; }
            let shelf=&self.shelves[sid];
            for delta in [-1isize,1] {
                let index=(shelf.index as isize+delta)
                    .rem_euclid(shelf.carts.len().max(1) as isize) as usize;
                if !priority.contains(&(sid,index)) {
                    priority.push((sid,index));
                }
            }
        }
        for (sid,shelf) in self.shelves.iter().enumerate() {
            if !shelf.carts.is_empty() && !priority.contains(&(sid,shelf.index)) {
                priority.push((sid,shelf.index));
            }
        }
        // The shelves page shows each system's chosen cart (above) with the
        // one before and after it, and the first three of Recents and
        // Favorites, fanned.
        if matches!(self.overlay, ShelfOverlay::Shelves { .. }) {
            // GBA Video too: its rack follows Recents and Favorites.
            for (sid,shelf) in self.shelves.iter().enumerate() {
                if sid == RECENTS_RACK || sid == FAVORITES_RACK { continue; }
                let len=shelf.carts.len();
                if len < 2 { continue; }
                for index in [(shelf.index+len-1)%len,(shelf.index+1)%len] {
                    if !priority.contains(&(sid,index)) { priority.push((sid,index)); }
                }
            }
            for sid in [RECENTS_RACK,FAVORITES_RACK] {
                let len=self.shelves.get(sid).map_or(0,|shelf| shelf.carts.len());
                for index in 0..len.min(3) {
                    if !priority.contains(&(sid,index)) { priority.push((sid,index)); }
                }
            }
        }
        if quiet {
            // Fill the 160-entry LRU while idle, not while the D-pad is
            // moving. Active system first; other systems around their focus.
            // A set says what is listed already (3.2 perf: the list was
            // searched for each of up to 155 carts, every frame).
            let mut listed: std::collections::HashSet<(usize,usize)> = priority.iter().copied().collect();
            for (sid,shelf) in self.shelves.iter().enumerate() {
                let radius=if sid==shelf_id {80} else {16};
                for index in shelf.around(radius) {
                    if priority.len()>=CART_IDLE_PREFETCH_CAP {break}
                    if listed.insert((sid,index)) {priority.push((sid,index));}
                }
                if priority.len()>=CART_IDLE_PREFETCH_CAP {break}
            }
        }
        // Cart Studio's library page: the carts it shows come first.
        let mut cells = self.cart_library_cells();
        if !cells.is_empty() {
            let rest: Vec<(usize,usize)> = priority.into_iter().filter(|p| !cells.contains(p)).collect();
            cells.extend(rest);
            priority = cells;
        }
        // Library > RomM: its page's carts before anything else.
        let romm = if matches!(self.overlay, ShelfOverlay::Romm) { self.romm_render_wants() } else { Vec::new() };
        if !romm.is_empty() {
            let mut first: Vec<(usize,usize)> = romm.iter().map(|(key, _)| *key).collect();
            first.extend(priority.iter().copied());
            self.cart_render.prioritize(&first);
            for (key, cart) in &romm { self.cart_render.request(*key, cart, false); }
        } else {
            self.cart_render.prioritize(&priority);
        }
        // Touch the LRU least important first, so the selected cart and its
        // neighbours end up the most recently used: the faces wanted go to
        // the back in that order, the others keep theirs in front (one
        // stable sort, 3.2 perf, instead of a search per wanted cart).
        let rank: std::collections::HashMap<(usize,usize),usize> = priority.iter().copied().enumerate()
            .filter(|(_, (sid, index))| self.shelves.get(*sid).is_some_and(|shelf| shelf.face(*index).is_some()))
            .map(|(rank, key)| (key, rank)).rev().collect();
        if !rank.is_empty() {
            self.texture_cache.make_contiguous().sort_by_key(|(sid, index, _)|
                rank.get(&(*sid, *index)).map_or((0, 0), |rank| (1, usize::MAX - rank)));
        }
        for (sid, index) in priority {
            // Clear-cart composite is expensive: delay its three material
            // uploads until the carousel has settled.
            // The core picker lifts a clear cart's lid: its plastic without
            // the board is wanted at once, settled carousel or not.
            let wants_material=quiet && sid==self.active && index==selected &&
                self.shelves[sid].carts.get(index).is_some_and(dslot_ui::is_clear) &&
                self.clear_material.map(|m|m.key)!=Some((sid,index));
            if self.shelves[sid].face(index).is_some() {
                if !wants_material && !self.relabelled.contains(&(sid, index)) {continue;}
            }
            // A freshly configured AVD has no ROMs yet. Skip the empty
            // shelf instead of indexing carts[0] and aborting the GL thread.
            let Some(cart) = self.shelves.get(sid).and_then(|shelf| shelf.carts.get(index))
            else { continue; };
            self.cart_render.request((sid, index), cart, wants_material);
        }
    }

    /// While the shelf rests, every system's carts drawn into the disk
    /// cache once, two at a time behind any face wanted (3.2 perf): later
    /// each one comes back from the disk instead of being drawn again from
    /// its label. One pass per library; a library of another size starts
    /// a new one. At most DISK_FILL_CAP carts.
    fn fill_disk_cache(&mut self) {
        let systems = Platform::ALL.len().min(self.shelves.len());
        let total: usize = self.shelves[..systems].iter().map(|shelf| shelf.carts.len()).sum();
        if total != self.disk_fill.2 { self.disk_fill = (0, 0, total, 0); }
        while self.disk_fill.3 < total.min(DISK_FILL_CAP) {
            let (sid, index, _, _) = self.disk_fill;
            if sid >= systems { self.disk_fill.3 = total; break; }
            let Some(cart) = self.shelves[sid].carts.get(index) else {
                self.disk_fill.0 += 1;
                self.disk_fill.1 = 0;
                continue;
            };
            if !self.cart_render.fill_disk((sid, index), cart) { break; }
            self.disk_fill.1 += 1;
            self.disk_fill.3 += 1;
        }
    }

    /// A row label at `scale` (fit_scales), centred on the row.
    fn text_scaled(&self, index: usize, x: f32, y: f32, scale: f32,
                   alpha: f32, out: &mut Vec<Draw>) {
        let (tex, raw_w, raw_h) = self.menu_textures[index];
        if raw_w == 0 || raw_h == 0 { return; }
        let scale = scale.min((out_w() as f32 - 70.0) / raw_w as f32);
        out.push(Draw::Tex {
            x, y: y + raw_h as f32 * (0.79 - scale) / 2.0,
            w: raw_w as f32 * scale, h: raw_h as f32 * scale,
            tex, alpha,
        });
    }

    fn text_fit(&self, index: usize, x: f32, y: f32, max_w: f32,
                alpha: f32, out: &mut Vec<Draw>) {
        let (tex, raw_w, raw_h) = self.menu_textures[index];
        // Keep original Slot typography, but fit long settings labels without
        // horizontally stretching them or overflowing a 3:2 display.
        if raw_w == 0 || raw_h == 0 { return; }
        let scale = 0.79f32.min(max_w / raw_w as f32);
        out.push(Draw::Tex {
            x, y, w: raw_w as f32 * scale, h: raw_h as f32 * scale,
            tex, alpha,
        });
    }

    fn prepare_about(&mut self) {
        if self.about_texture.is_none() {
            let sticker = about_sticker(&StickerFields {
                battery: self.battery_percent, serial: "0000130", dirty_digit: '0',
            });
            self.about_texture = Some(self.gpu.create_face(&sticker));
        }
    }

    fn selected_rom_uri(&self) -> Option<String> {
        self.shelves.get(self.active)?.carts
            .get(self.shelves[self.active].index)
            .map(|cart| cart.rom.to_string_lossy().into_owned())
    }

    fn persist_settings(&self) {
        crate::settings::CoreExtras::store(&self.settings);
        if let Some((root, _)) = PATHS.lock().unwrap_or_else(|e| e.into_inner()).as_ref() {
            let (root, settings) = (root.clone(), self.settings.clone());
            crate::later_write::write(root.join("Settings.json"), move || {
                if let Err(error) = settings.save(&root) {
                    set_error_message("Couldn't save settings.", &error);
                }
            });
        }
    }

    /// General's wallpaper, made on a worker (a Blur takes a moment): the
    /// one on screen stays until it is ready. In tests, at once.
    fn reload_wallpaper(&mut self, root: Option<&Path>) {
        let (pick, look) = (self.settings.wallpaper.clone(), self.settings.wallpaper_look);
        let (shelf, theme) = (Some(self.active), self.settings.appearance.mosaic_theme());
        self.wallpaper_rx = None;
        if cfg!(test) {
            let made = wallpaper_pixels(root, &pick, look, shelf, theme);
            self.take_wallpaper(made);
        } else {
            let owned = root.map(Path::to_path_buf);
            let (tx, rx) = std::sync::mpsc::channel();
            let spawned = std::thread::Builder::new().name("dslot-wallpaper-general".into())
                .spawn(move || { let _ = tx.send(wallpaper_pixels(owned.as_deref(), &pick, look, shelf, theme)); });
            match spawned {
                Ok(_) => self.wallpaper_rx = Some(rx),
                Err(error) => {
                    crate::log_warn(&format!("wallpaper worker failed: {error}"));
                    let made = wallpaper_pixels(root, &self.settings.wallpaper,
                        self.settings.wallpaper_look, shelf, theme);
                    self.take_wallpaper(made);
                }
            }
        }
        self.reload_shelf_wallpapers(root);
    }

    /// General's new wallpaper, once made; true when it was uploaded.
    fn poll_wallpaper(&mut self) -> bool {
        let Some(made) = self.wallpaper_rx.as_ref().and_then(|rx| rx.try_recv().ok()) else { return false };
        self.wallpaper_rx = None;
        crate::frame_watch::did(crate::frame_watch::WORK_WALLPAPER);
        self.take_wallpaper(made);
        true
    }

    fn take_wallpaper(&mut self, (image, personal): (Option<Vec<u8>>, bool)) {
        self.wallpaper_personal = personal;
        if let Some(rgba) = image.as_deref() {
            self.wallpaper_top_luma = Some(dslot_ui::top_line_luma(rgba, dslot_ui::native_w()));
        }
        if let Some((glass, w, h)) = image.as_deref()
            .and_then(|rgba| dslot_ui::glass_backdrop(rgba, dslot_ui::native_w(), dslot_ui::native_h())) {
            self.glass_backdrop = Some(match self.glass_backdrop {
                Some(tex) => { self.gpu.update_texture(tex, w, h, &glass); tex }
                None => self.gpu.create_texture(w, h, &glass),
            });
        }
        if let Some(rgba) = image {
            self.wallpaper_texture = Some(if let Some(tex) = self.wallpaper_texture {
                self.gpu.update_texture(tex, dslot_ui::native_w(), dslot_ui::native_h(), &rgba);
                tex
            } else {
                self.gpu.create_texture(dslot_ui::native_w(), dslot_ui::native_h(), &rgba)
            });
            if let Some(tex) = self.wallpaper_texture { self.gpu.pack_static_recovery(tex); }
        }
        // None deliberately leaves the texture allocated for quick reactivation
        // but never draws it, avoiding repeated GL allocations on toggling.
    }

    fn refresh_wallpaper_name(&mut self) {
        let crate::settings::WallpaperPick::File(_) = &self.settings.wallpaper
            else { return };
        let name = self.settings.wallpaper.label();
        let short: String = name.chars().take(18).collect();
        let face = quick_value_face(&short, true);
        self.wallpaper_name_face = Some(
            if let Some((tex, _, _)) = self.wallpaper_name_face {
                self.gpu.update_face(tex, &face);
                (tex, face.w, face.h)
            } else {
                (self.gpu.create_face(&face), face.w, face.h)
            });
    }

    fn cycle_wallpaper(&mut self, right: bool) {
        let root = PATHS.lock().unwrap_or_else(|e| e.into_inner())
            .as_ref().map(|(root,_)|root.clone());
        let Some(root) = root.as_deref() else { return };
        self.settings.wallpaper = self.settings.wallpaper.step(root, right);
        self.reload_wallpaper(Some(root));
        self.refresh_wallpaper_name();
        self.persist_settings();
    }

    fn recents_root() -> Option<PathBuf> {
        PATHS.lock().unwrap_or_else(|e|e.into_inner())
            .as_ref().map(|(root,_)|root.clone())
    }
    fn persist_focus_if_idle(&mut self) {
        let current=self.shelves.get(self.active)
            .and_then(|shelf|shelf.carts.get(shelf.index))
            .map(|cart|(self.active,cart.rom.to_string_lossy().into_owned()));
        if current!=self.focus_seen {
            self.focus_seen=current;
            self.focus_dirty_since=Some(Instant::now());
        }
        if self.focus_dirty_since.is_some_and(|since|since.elapsed().as_millis()>=500) {
            self.focus_dirty_since=None;
            if let Some((rack,uri))=self.focus_seen.as_ref() {
                if let Some(root)=Self::recents_root() {
                    let focus=crate::selection::Focus { rack:*rack,uri:uri.clone() };
                    crate::later_write::write(root.join("selection"), move || {
                        if let Err(err)=crate::selection::store(&root,&focus) {
                            crate::log_warn(&format!("last selection could not persist: {err}"));
                        }
                    });
                }
            }
        }
    }
    /// Every system's carts, GBA Video's included (Recents and Favorites
    /// draw from them).
    fn system_carts(&self) -> Vec<&[dslot_store::Cart]> {
        self.shelves.iter().take(Platform::ALL.len())
            .chain(self.shelves.get(VIDEO_RACK))
            .map(|shelf| shelf.carts.as_slice()).collect()
    }
    fn toggle_favorite(&mut self) {
        if self.selected_test_cart() { return; }
        let Some(uri)=self.selected_rom_uri() else {return};
        let Some(root)=Self::recents_root() else {return};
        match crate::favorites::toggle(&root,&uri) {
            Ok(_) => self.rebuild_favorites(),
            Err(error)=>set_error_message("Couldn't save this favorite.", &error),
        }
    }
    /// A new library with other ROMs (a scan after RomM downloads, Refresh
    /// Library): the shelves take it in place, every unchanged cart keeping
    /// its face, so no shelf has to be drawn again (Siham 2026-11-10: L1/R1
    /// froze after RomM downloads). The very same carts sent again: nothing
    /// to do (true). False when the same ROMs come with other titles or
    /// shells: the caller then builds everything again.
    pub(super) fn update_library(&mut self, version: u64, library: Option<&[RomEntry]>) -> bool {
        let (systems, video) = library_carts(library, Self::recents_root().as_deref());
        let roms = |carts: &mut dyn Iterator<Item = &dslot_store::Cart>| {
            let mut roms: Vec<PathBuf> = carts.map(|c| c.rom.clone()).collect();
            roms.sort();
            roms
        };
        let before = roms(&mut self.system_carts().into_iter().flatten());
        let after = roms(&mut systems.iter().flatten().chain(video.iter()));
        if self.shelves.len() <= VIDEO_RACK { return false; }
        if before == after {
            // The very same carts (a library sent again): nothing to do. A
            // rebuild threw every face away for nothing, 5 s on an empty
            // shelf (2.4.1-beta15 log). Other changes (titles, shells) still
            // rebuild, as before.
            let racks = (0..Platform::ALL.len()).chain(std::iter::once(VIDEO_RACK));
            let same = racks.zip(systems.iter().chain(std::iter::once(&video)))
                .all(|(rack, carts)| self.shelves[rack].carts == *carts);
            if same {
                self.library_version = version;
                self.has_library |= library.is_some();
            }
            return same;
        }
        let racks = (0..Platform::ALL.len()).chain(std::iter::once(VIDEO_RACK));
        for (rack, carts) in racks.zip(systems.into_iter().chain(std::iter::once(video))) {
            // A shelf the download left alone keeps its faces being drawn.
            if self.shelves[rack].carts == carts { continue; }
            self.cart_render.invalidate_shelf(rack);
            let moves = self.shelves[rack].update_carts(carts);
            self.rekey_rack_visuals(rack, &moves);
        }
        self.rebuild_recents();
        self.rebuild_favorites();
        self.library_version = version;
        self.has_library |= library.is_some();
        if self.shelves.get(self.active).is_none_or(|s| s.carts.is_empty()) {
            self.active = self.next_shelf(self.active.min(Platform::ALL.len()), 1);
            self.platform_shown_at = Some(Instant::now());
        }
        self.focus_dirty_since = Some(Instant::now());
        true
    }
    fn rebuild_favorites(&mut self) {
        let Some(root)=Self::recents_root() else {return};
        let ids=crate::favorites::load(&root);
        let system_carts = self.system_carts();
        let carts=crate::favorites::carts(&ids, &system_carts);
        let was_favorite=self.active==FAVORITES_RACK;
        let previous_index=self.shelves[FAVORITES_RACK].index;
        let previous_uri=self.shelves[FAVORITES_RACK].carts.get(previous_index).map(|c|c.rom.clone());
        if self.shelves[FAVORITES_RACK].carts != carts {
            self.cart_render.invalidate_shelf(FAVORITES_RACK);
            let moves=self.shelves[FAVORITES_RACK].update_carts(carts);
            self.rekey_rack_visuals(FAVORITES_RACK,&moves);
        }
        // Unstarring from Favorites selects the next cart, exactly as upstream.
        if was_favorite && !self.shelves[FAVORITES_RACK].carts.is_empty() &&
            previous_uri.as_ref().is_some_and(|uri|
                !self.shelves[FAVORITES_RACK].carts.iter().any(|cart|&cart.rom==uri)) {
            let last=self.shelves[FAVORITES_RACK].carts.len()-1;
            self.shelves[FAVORITES_RACK].select(previous_index.min(last));
        }
        for shelf in &mut self.shelves {
            shelf.mark_starred(|cart|crate::favorites::holds(&ids, cart.rom.to_string_lossy().as_ref()));
        }
        if was_favorite && self.shelves[FAVORITES_RACK].carts.is_empty() {
            self.active=self.next_shelf(0,1);
            self.platform_shown_at=Some(Instant::now());
        }
    }
    // Preserve cart textures/material across Recents or Favorites reorder.
    fn rekey_rack_visuals(&mut self, rack:usize, moves:&[(usize,usize)]) {
        let moved: std::collections::HashMap<usize,usize> = moves.iter().copied().collect();
        for (shelf,index,_) in &mut self.texture_cache {
            if *shelf!=rack {continue;}
            if let Some(new)=moved.get(index) {
                *index=*new;
            } else {
                *shelf=usize::MAX;
                *index=usize::MAX;
            }
        }
        if let Some(material)=self.clear_material.as_mut() {
            if material.key.0==rack {
                if let Some(new)=moved.get(&material.key.1) {
                    material.key.1=*new;
                } else {
                    material.key=(usize::MAX,usize::MAX);
                }
            }
        }
    }
    /// The old 3.0 test shelf's rack shows the player's chosen collection
    /// now (Diego 2026-12-16, collections.rs); Interface no longer offers
    /// the test shelf.
    fn rebuild_test_shelf(&mut self) {
        self.rebuild_collection(false);
    }
    /// collections.json changed (Collections.kt): the Collection rack
    /// takes the chosen collection's games and name; `show` moves the shelf
    /// there.
    pub(super) fn rebuild_collection(&mut self, show: bool) {
        let Some(root) = Self::recents_root() else { return };
        let collection = crate::collections::shown(&root);
        let carts = collection.as_ref()
            .map(|(_, games)| crate::favorites::carts(games, &self.system_carts())).unwrap_or_default();
        let name = collection.map(|(name, _)| name).unwrap_or_else(|| "COLLECTION".into());
        let face = platform_name_face(&name);
        if let Some(tex) = self.test_platform_face.face {
            self.gpu.update_face(tex, &face);
            self.test_platform_face = Printed::new(tex, face.w);
        }
        if self.shelves.get(TEST_RACK).is_none() { return; }
        if self.shelves[TEST_RACK].carts != carts {
            self.cart_render.invalidate_shelf(TEST_RACK);
            let moves = self.shelves[TEST_RACK].update_carts(carts);
            self.rekey_rack_visuals(TEST_RACK, &moves);
        }
        let empty = self.shelves[TEST_RACK].carts.is_empty();
        if self.active == TEST_RACK && empty {
            self.active = self.next_shelf(0, 1);
        } else if show && !empty {
            self.active = TEST_RACK;
            self.platform_shown_at = Some(Instant::now());
        }
    }
    /// The selected cart is one of the 3.0 test shelf's.
    fn selected_test_cart(&self) -> bool {
        let shelf = &self.shelves[self.active];
        shelf.carts.get(shelf.index).is_some_and(dslot_ui::is_test_cart)
    }
    fn rebuild_recents(&mut self) {
        let Some(root)=Self::recents_root() else { return };
        let ids=crate::recents::load(&root);
        let system_carts = self.system_carts();
        let carts=crate::recents::carts(&ids, &system_carts);
        let was_recent=self.active==RECENTS_RACK;
        let carts=if self.settings.show_recents { carts } else { Vec::new() };
        if self.shelves[RECENTS_RACK].carts != carts {
            // Reject completed worker art from the previous URI->index mapping.
            self.cart_render.invalidate_shelf(RECENTS_RACK);
            let moves=self.shelves[RECENTS_RACK].update_carts(carts);
            self.rekey_rack_visuals(RECENTS_RACK,&moves);
        }
        // Restocking Recents must not erase Favorite stars: its Shelf rebuild
        // necessarily reconstructs the per-cart starred flags from scratch.
        let favorites=crate::favorites::load(&root);
        self.shelves[RECENTS_RACK].mark_starred(|cart|crate::favorites::holds(&favorites,
            cart.rom.to_string_lossy().as_ref()));
        if was_recent && self.shelves[RECENTS_RACK].carts.is_empty() {
            self.active=self.next_shelf(0,1);
        }
    }
    /// Search's list of the library for MainActivity (SEARCH_INDEX): every
    /// system's shelf (not Recents or Favorites), each ROM once.
    fn publish_search_index(&self) {
        let clean = |text: &str| text.replace(['\t', '\n', '\r'], " ");
        let mut seen = std::collections::HashSet::new();
        let mut out = String::new();
        for (rack, shelf) in self.shelves.iter().enumerate() {
            if rack == RECENTS_RACK || rack == FAVORITES_RACK { continue; }
            for cart in &shelf.carts {
                if dslot_ui::is_test_cart(cart) { continue; }
                let uri = cart.rom.to_string_lossy();
                if uri.is_empty() || !seen.insert(uri.to_string()) { continue; }
                out.push_str(&format!("{rack}\t{}\t{}\t{}\n", clean(cart.platform.name()),
                    clean(cart.navigation_title()), clean(&uri)));
            }
        }
        *SEARCH_INDEX.lock().unwrap_or_else(|e| e.into_inner()) = Some(out);
    }


    fn select_cart_by_uri(&mut self, uri: &str) -> bool {
        if self.inserted || self.awaiting_game {
            return false;
        }
        let racks = (0..self.shelves.len()).filter(|&r| r != RECENTS_RACK && r != FAVORITES_RACK);
        let found = racks.into_iter().find_map(|rack| self.shelves[rack].carts.iter()
            .position(|cart| cart.rom.to_string_lossy() == uri).map(|index| (rack, index)));
        let Some((rack, index)) = found else { return false };
        if rack == VIDEO_RACK || rack == 0 { self.gba_video = rack == VIDEO_RACK; }
        if rack != self.active {
            self.shelves[self.active].release_hold();
            self.active = rack;
            self.platform_shown_at = Some(Instant::now());
        }
        self.shelves[rack].select(index);
        self.progress = 0.0;
        self.letter_shown_at = None;
        self.last_cart_navigation = Instant::now();
        self.overlay = ShelfOverlay::None;
        true
    }

    fn record_recent(&mut self) {
        let Some(root)=Self::recents_root() else { return };
        let Some(uri)=self.selected_rom_uri() else { return };
        // Launches may immediately leave the shelf renderer. Flush the selected
        // game identity now, rather than relying on a 500ms idle debounce.
        let focus=crate::selection::Focus {rack:self.active,uri:uri.clone()};
        if let Err(err)=crate::selection::store(&root,&focus) {
            crate::log_warn(&format!("launch shelf-focus save failed: {err}"));
        } else {
            self.focus_seen=Some((focus.rack,focus.uri));
            self.focus_dirty_since=None;
        }
        let next=crate::recents::append(&crate::recents::load(&root),&uri);
        if let Err(err)=crate::recents::store(&root,&next) {
            crate::log_warn(&format!("unable to update recents rack: {err}"));
        } else {
            self.rebuild_recents();
        }
    }
    /// Settings > Interface's rows.
    fn general_rows(&self) -> Vec<usize> { INTERFACE_PAGE_ROWS.to_vec() }
    /// Interface > Wallpaper's rows shown but idle (Siham 2026-11-09):
    /// Blur over None, a shelf's looks while it shows General's (they are
    /// General's), Delete Wallpaper with nothing to delete.
    fn general_row_dimmed(&self, item: usize) -> bool {
        match item {
            BLUR_ROW | HALO_ROW | DARKEN_ROW => self.wallpaper_look_idle(item),
            45 => !self.removable_wallpaper(),
            _ => false,
        }
    }
    /// The wallpaper the page's shelf shows (General's for General).
    fn edited_wallpaper(&self) -> &crate::settings::WallpaperPick {
        match self.wallpaper_edit {
            Some(shelf) => self.settings.wallpaper_on(shelf),
            None => &self.settings.wallpaper,
        }
    }
    /// The look the page's shelf shows.
    fn edited_look(&self) -> crate::settings::WallpaperLook {
        match self.wallpaper_edit {
            Some(shelf) => self.settings.look_on(shelf),
            None => self.settings.wallpaper_look,
        }
    }
    fn wallpaper_look_idle(&self, row: usize) -> bool {
        use crate::settings::WallpaperPick;
        let pick = self.edited_wallpaper();
        self.wallpaper_edit.is_some_and(|shelf| self.settings.shelf_wallpaper(shelf).is_none())
            || (row == BLUR_ROW && *pick == WallpaperPick::None)
            || (row == DARKEN_ROW && !matches!(pick, WallpaperPick::File(_) | WallpaperPick::Random))
    }
    /// Interface > Wallpaper's six rows, whatever the wallpaper, and their
    /// values' keys: the third is Halo with Default, Tint otherwise, idle
    /// but for an image (Random deals images) (Siham 2026-11-19).
    fn wallpaper_rows(&self) -> (Vec<usize>, Vec<usize>) {
        let (third, key) = if self.edited_wallpaper().is_mosaic() { (HALO_ROW, HALO_KEY) }
            else { (DARKEN_ROW, DARKEN_KEY) };
        // Drawing and Bar Color went with Default's mosaics (Diego 2026-12-09).
        (vec![133, 83, BLUR_ROW, third, 43, 45],
         vec![SHELF_PICK_KEY, WALLPAPER_PICK_KEY, BLUR_KEY, key, usize::MAX, usize::MAX])
    }
    /// Blur, Halo or Tint one step, on General or the page's shelf; a new
    /// Blur or Halo remakes the wallpapers it shows on.
    fn cycle_wallpaper_look(&mut self, row: usize, right: bool) {
        use crate::settings::WallpaperLook;
        let mut look = self.edited_look();
        let value = match row { BLUR_ROW => &mut look.blur, HALO_ROW => &mut look.halo, _ => &mut look.darken };
        let next = WallpaperLook::step(*value, right);
        if next == *value { return; }
        *value = next;
        self.settings.set_look(self.wallpaper_edit, look);
        if row != DARKEN_ROW {
            let root = Self::recents_root();
            match self.wallpaper_edit {
                None => self.reload_wallpaper(root.as_deref()),
                Some(_) => self.reload_shelf_wallpapers(root.as_deref()),
            }
        }
        self.persist_settings();
    }
    /// Interface > Wallpaper > Shelf: General, then the shelves with carts
    /// (Recents while it is on, Favorites once a cart is in it).
    fn cycle_wallpaper_shelf(&mut self, right: bool) {
        let n = crate::wallpaper::SHELF_KEYS.len().min(self.shelves.len());
        let mut choices: Vec<Option<usize>> = vec![None];
        choices.extend((0..n).filter(|&i| !self.shelves[i].carts.is_empty()
            && (i != RECENTS_RACK || self.settings.show_recents)).map(Some));
        let at = choices.iter().position(|c| *c == self.wallpaper_edit).unwrap_or(0);
        let m = choices.len();
        self.wallpaper_edit = choices[if right { (at + 1) % m } else { (at + m - 1) % m }];
        self.refresh_wallpaper_edit_face();
    }
    /// Interface > Wallpaper > Wallpaper: General's, or the edited shelf's
    /// own (GENERAL to show General's again).
    fn cycle_edited_wallpaper(&mut self, right: bool) {
        let Some(shelf) = self.wallpaper_edit else {
            self.cycle_wallpaper(right);
            return;
        };
        let Some(root) = Self::recents_root() else { return };
        let next = crate::settings::WallpaperPick::shelf_step(
            self.settings.shelf_wallpaper(shelf), &root, shelf, right);
        self.settings.set_shelf_wallpaper(shelf, next);
        self.reload_shelf_wallpapers(Some(&root));
        self.refresh_wallpaper_edit_face();
        self.persist_settings();
    }
    /// The edited shelf's image name, for Wallpaper's value.
    fn refresh_wallpaper_edit_face(&mut self) {
        let Some(pick @ crate::settings::WallpaperPick::File(_)) =
            self.wallpaper_edit.and_then(|shelf| self.settings.shelf_wallpaper(shelf)).cloned()
            else { return };
        let short: String = pick.label().chars().take(18).collect();
        let face = quick_value_face(&short, true);
        self.wallpaper_edit_face = Some(
            if let Some((tex, _, _)) = self.wallpaper_edit_face {
                self.gpu.update_face(tex, &face);
                (tex, face.w, face.h)
            } else {
                (self.gpu.create_face(&face), face.w, face.h)
            });
    }
    fn cycle_general_row(&mut self, row: usize, right: bool, confirm: bool) {
        let Some(which)=self.general_rows().get(row).copied() else {return};
        match which {
            86 => {
                self.settings.show_recents=!self.settings.show_recents;
                self.rebuild_recents();
                if !self.settings.show_recents && self.wallpaper_edit == Some(RECENTS_RACK) {
                    self.wallpaper_edit = None;
                }
                self.persist_settings();
            }
            177 => {
                // SCROLL -> GRID -> CAROUSEL -> OFF -> SCROLL.
                let s = &mut self.settings;
                let (grid, row, off) = match (s.shelves_off, s.shelves_row, s.shelves_grid) {
                    (true, ..) => (false, false, false),
                    (false, true, _) => (false, false, true),
                    (false, false, false) => (true, false, false),
                    (false, false, true) => (false, true, false),
                };
                s.shelves_grid = grid;
                s.shelves_row = row;
                s.shelves_off = off;
                self.shelves_grid.reset();
                self.persist_settings();
            }
            SHELF_VIEW_ROW => self.cycle_shelf_view(),
            87 => {
                self.settings.show_titles=!self.settings.show_titles;
                self.selected_title_name.clear();
                self.persist_settings();
            }
            156 => {
                self.settings.test_shelf=!self.settings.test_shelf;
                self.rebuild_test_shelf();
                self.persist_settings();
            }
            58 if confirm => self.overlay = ShelfOverlay::InterfaceSettings { row: 0 },
            _ => {}
        }
    }
    /// Interface > Theme's rows.
    fn cycle_theme_row(&mut self, row: usize, right: bool, confirm: bool) {
        match THEME_ROWS.get(row).copied() {
            Some(THEME_MODE_ROW) => {
                self.settings.step_theme_mode(right);
                self.apply_appearance();
            }
            // The wallpaper of every shelf: one a shelf had of its own
            // (Wallpaper Options) is let go, or the shelf would ignore it.
            Some(83) => {
                self.wallpaper_edit = None;
                let had = self.settings.clear_shelf_wallpapers();
                self.cycle_edited_wallpaper(right);
                if had {
                    let root = Self::recents_root();
                    self.reload_shelf_wallpapers(root.as_deref());
                }
            }
            Some(ACCENT_ROW) => {
                let n = dslot_ui::ACCENTS.len() as u8 + 1;
                let at = self.settings.mosaic_accent.min(n - 1);
                self.settings.mosaic_accent = if right { (at + 1) % n } else { (at + n - 1) % n };
                self.apply_mosaic_style();
            }
            Some(WALLPAPER_OPTIONS_ROW) if confirm => {
                self.wallpaper_edit = None;
                self.overlay = ShelfOverlay::WallpaperSettings { row: 0 };
            }
            _ => {}
        }
    }
    /// The Theme page's colour, drawing or bar changed: the Default
    /// wallpapers are made again in it, and it is kept.
    fn apply_mosaic_style(&mut self) {
        self.settings.style_set = true;
        dslot_ui::set_mosaic_style(self.settings.mosaic_style());
        let root = PATHS.lock().unwrap_or_else(|e| e.into_inner()).as_ref().map(|(root, _)| root.clone());
        self.reload_wallpaper(root.as_deref());
        self.reload_shelf_wallpapers(root.as_deref());
        self.recolour_footer_text();
        self.persist_settings();
    }
    /// Android's choice from before the Theme page, taken over once
    /// (nativeSetWallpaperStyle gives it before the first frame).
    fn adopt_android_style(&mut self) {
        let bits = ANDROID_STYLE.swap(0, Ordering::AcqRel);
        if bits == 0 { return; }
        if self.settings.adopt_android_style(dslot_ui::MosaicStyle::from_bits(bits & 0x7fff_ffff)) {
            self.apply_mosaic_style();
        }
    }
    fn cycle_wallpaper_row(&mut self, row: usize, right: bool, confirm: bool) {
        let Some(which)=self.wallpaper_rows().0.get(row).copied() else {return};
        match which {
            133 => self.cycle_wallpaper_shelf(right),
            83 => self.cycle_edited_wallpaper(right),
            DRAWING_ROW => {
                let n = dslot_ui::MOSAIC_KEYS.len() as u8 + 1;
                let at = self.settings.mosaic_drawing.min(n - 1);
                self.settings.mosaic_drawing = if right { (at + 1) % n } else { (at + n - 1) % n };
                self.apply_mosaic_style();
            }
            BAR_COLOUR_ROW => {
                self.settings.theme_bar = !self.settings.theme_bar;
                self.apply_mosaic_style();
            }
            BLUR_ROW | HALO_ROW | DARKEN_ROW if !confirm && !self.wallpaper_look_idle(which) =>
                self.cycle_wallpaper_look(which, right),
            43 if confirm => {
                self.wallpaper_import = self.wallpaper_edit;
                self.set_wallpaper_target();
                UI_ACTION.lock().unwrap_or_else(|e|e.into_inner()).push_back(8);
            }
            45 if confirm && self.removable_wallpaper() => {
                self.wallpaper_import = None;
                self.set_wallpaper_target();
                UI_ACTION.lock().unwrap_or_else(|e|e.into_inner()).push_back(10);
                if self.wallpaper_edit.is_none() {
                    self.custom_wallpaper_present=false;
                }
            }
            _ => {}
        }
    }
    /// The count under the first scan's bar: carts found while the folders
    /// are listed, then carts read of how many.
    fn set_scan_progress(&mut self, done: u32, total: u32) {
        self.scan_progress = (done, total);
        let text = if total == 0 {
            if done == 0 { String::new() } else { format!("{done} FOUND") }
        } else {
            format!("{} / {total}", done.min(total))
        };
        if text == self.scan_count_text { return; }
        self.scan_count_text = text;
        if self.scan_count_text.is_empty() { return; }
        let face = quick_value_face(&self.scan_count_text, false);
        let tex = match self.scan_count {
            Some((tex, _, _)) => { self.gpu.update_face(tex, &face); tex }
            None => self.gpu.create_face(&face),
        };
        self.scan_count = Some((tex, face.w, face.h));
    }

    /// Rasterise only when the selected game changes; no repeated label
    /// processing on 60/120Hz draw callbacks.
    fn show_selected_letter(&mut self) {
        let Some(letter) = self.shelves.get(self.active)
            .and_then(Shelf::selected_letter) else { return };
        let face=dslot_ui::word_ink(&letter.to_string(),[255,255,255]);
        let tex=match self.letter_texture {
            Some(tex)=>{self.gpu.update_face(tex, &face);tex},
            None=>{let tex=self.gpu.create_face(&face);
                self.letter_texture=Some(tex);tex},
        };
        self.letter_face=Printed::new(tex,face.w);
        // Upstream clears the previous system-name display when a letter jump
        // occurs. Otherwise a quick UP just after L1/R1 stays invisible.
        self.platform_shown_at=None;
        self.letter_shown_at=Some(Instant::now());
    }

    /// The first scan, on an empty shelf: a smaller "SCANNING CARTRIDGES...",
    /// a thin bar and the count. The bar sweeps while the folders are listed
    /// and fills as the carts are read (Siham 2026-11-09).
    fn draw_first_scan(&self, out: &mut Vec<Draw>) {
        let width = out_w() as f32;
        let (tex, w, h) = self.shelf_status_faces[usize::from(self.shelf_status)];
        let s = 0.75;
        let (tw, th) = (w as f32 * s, h as f32 * s);
        out.push(Draw::Tex { x: (width - tw) / 2.0, y: 74.0, w: tw, h: th, tex, alpha: 1.0 });
        let (bw, bh) = (220.0f32, 3.0f32);
        let (bx, by) = ((width - bw) / 2.0, 74.0 + th + 10.0);
        out.push(Draw::Rect { x: bx, y: by, w: bw, h: bh, colour: [1.0, 1.0, 1.0, 0.22] });
        let (done, total) = self.scan_progress;
        let (fx, fw) = if total == 0 {
            let t = (self.born.elapsed().as_millis() % 1600) as f32 / 1600.0;
            let swing = if t < 0.5 { t * 2.0 } else { 2.0 - t * 2.0 };
            let seg = bw * 0.3;
            (bx + dslot_ui::ease(swing) * (bw - seg), seg)
        } else {
            (bx, bw * (done.min(total) as f32 / total as f32))
        };
        out.push(Draw::Rect { x: fx, y: by, w: fw, h: bh, colour: [1.0, 1.0, 1.0, 0.85] });
        if let (Some((tex, w, h)), false) = (self.scan_count, self.scan_count_text.is_empty()) {
            let s = 0.6;
            let (cw, ch) = (w as f32 * s, h as f32 * s);
            out.push(Draw::Tex { x: (width - cw) / 2.0, y: by + bh + 8.0, w: cw, h: ch, tex, alpha: 0.76 });
        }
    }

    /// The closed Rotate's shelf on a cart at random (its own shelf).
    fn lid_random_cart(&mut self) {
        let Some(shelf) = self.shelves.get_mut(self.active) else { return };
        let n = shelf.carts.len();
        if n < 2 { return; }
        let seed = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |d| d.subsec_nanos() as usize ^ d.as_secs() as usize);
        let mut next = seed % n;
        if next == shelf.index { next = (next + 1) % n; }
        shelf.select(next);
    }

    /// The closed Rotate's shelf on the last cart played, on its system's
    /// shelf (Recents keeps the order; the cart is found by its ROM).
    fn lid_last_played(&mut self) {
        let Some(root) = Self::recents_root() else { return };
        let Some(uri) = crate::recents::load(&root).into_iter().next() else { return };
        for (rack, shelf) in self.shelves.iter_mut().enumerate() {
            if rack >= RECENTS_RACK { break; }
            if let Some(i) = shelf.carts.iter().position(|c|
                crate::favorites::holds(std::slice::from_ref(&uri), c.rom.to_string_lossy().as_ref())) {
                self.active = rack;
                shelf.select(i);
                return;
            }
        }
    }

    /// The clock and percentage faces, finer, in `dark` or white ink.
    fn refresh_lid_faces(&mut self, dark: bool) {
        let percent = self.battery.map(|b| format!("{}%", b.percent.min(100))).unwrap_or_default();
        let texts = [self.clock_text.clone(), percent];
        for (slot, text) in self.lid_faces.iter_mut().zip(texts) {
            if slot.0 == text && slot.1 == dark && slot.2.is_some() { continue; }
            if text.is_empty() { *slot = (text, dark, slot.2, 0); continue; }
            let face = dslot_ui::word_ink_scaled(&text, dslot_ui::footer_ink(dark), 3);
            let tex = match slot.2 {
                Some(tex) => { self.gpu.update_face(tex, &face); tex }
                None => self.gpu.create_face(&face),
            };
            *slot = (text.clone(), dark, Some(tex), dslot_ui::word_width(&text));
        }
    }

    /// The closed Rotate's clock and battery, grown from their corners
    /// on the top line as the lid closes (`t` 0..1).
    fn push_lid_status(&mut self, dark: bool, alpha: f32, commands: &mut Vec<Draw>) {
        self.refresh_lid_faces(dark);
        let printed = |f: &(String, bool, Option<dslot_gfx::TexId>, u32)|
            f.2.filter(|_| f.3 > 0).map_or(Printed::default(), |tex| Printed::new(tex, f.3));
        let (clock, percent) = (printed(&self.lid_faces[0]), printed(&self.lid_faces[1]));
        let bolt = Some(if dark { self.bolt_light_texture } else { self.bolt_texture });
        dslot_ui::draw_status_clock_grown(true, 1.0 + self.lid_k(), self.battery, percent, bolt,
            clock, dslot_ui::footer_ink(dark), alpha, commands);
    }

    /// One of `lid_clock_faces`, made again only when `key` changes.
    fn lid_clock_face(&mut self, i: usize, key: &str, make: impl FnOnce() -> dslot_ui::UndoFace)
        -> Option<(dslot_gfx::TexId, f32, f32)> {
        if key.is_empty() { return None; }
        let slot = &mut self.lid_clock_faces[i];
        if slot.0 != key || slot.1.is_none() {
            let face = make();
            if face.w == 0 || face.h == 0 { return None; }
            let tex = match slot.1 {
                Some(tex) => { self.gpu.update_face(tex, &face); tex }
                None => self.gpu.create_face(&face),
            };
            *slot = (key.to_string(), Some(tex), face.w, face.h);
        }
        slot.1.map(|tex| (tex, slot.2 as f32, slot.3 as f32))
    }

    /// The closed Rotate's big time centred on `cx`, its middle at `y`,
    /// `scale` times the status bar's, then the date (`date`) and the
    /// battery under it.
    fn push_lid_big_clock(&mut self, cx: f32, y: f32, scale: f32, date: bool, alpha: f32,
        commands: &mut Vec<Draw>) {
        let mut next = y;
        let clock = self.clock_text.clone();
        if let Some((tex, w, h)) = self.lid_clock_face(0, &clock,
            || dslot_ui::word_ink_scaled(&clock, dslot_ui::footer_ink(false), LID_CLOCK_FINE)) {
            let k = scale / LID_CLOCK_FINE as f32;
            let (w, h) = (w * k, h * k);
            commands.push(Draw::Tex { x: cx - w / 2.0, y: y - h / 2.0, w, h, tex, alpha });
            next = y + h / 2.0;
        }
        if date {
            let text = self.date_text.clone();
            if let Some((tex, w, h)) = self.lid_clock_face(1, &text,
                || dslot_ui::word_ink_scaled(&text, dslot_ui::footer_ink(false), 3)) {
                let k = LID_DATE_SCALE / 3.0;
                let (w, h) = (w * k, h * k);
                commands.push(Draw::Tex { x: cx - w / 2.0, y: next, w, h, tex, alpha: alpha * 0.8 });
                next += h + 4.0;
            }
        }
        self.push_lid_battery(cx, next + 6.0, alpha, commands);
    }

    /// The battery as the status bar draws it, larger, centred on `cx`
    /// below `top`.
    fn push_lid_battery(&mut self, cx: f32, top: f32, alpha: f32, commands: &mut Vec<Draw>) {
        self.refresh_lid_faces(false);
        let f = &self.lid_faces[1];
        let percent = f.2.filter(|_| f.3 > 0).map_or(Printed::default(), |tex| Printed::new(tex, f.3));
        let width = dslot_ui::status_gauge_width(self.battery, percent);
        let mut parts = Vec::new();
        dslot_ui::draw_status_gauge(cx + width / 2.0, top, self.battery, percent,
            Some(self.bolt_texture), [1.0, 1.0, 1.0, 1.0], &mut parts);
        commands.extend(parts.into_iter().map(|d| lid_place(d, cx, top, LID_BATTERY_SCALE, 0.0, alpha)));
    }

    /// Analog Clock: the dial in the middle, the date and battery below.
    fn push_lid_dial(&mut self, cx: f32, alpha: f32, commands: &mut Vec<Draw>) {
        let size = LID_DIAL_SIZE;
        let top = LID_DIAL_TOP;
        if let Some((h, m)) = dslot_ui::clock_hours_minutes(&self.clock_text) {
            let px = (size * panel_size().1 as f32 / OUT_H as f32).round().max(16.0) as u32;
            let key = format!("{h:02}:{m:02}/{px}");
            if let Some((tex, _, _)) = self.lid_clock_face(2, &key,
                || dslot_ui::analog_clock_face(px, h, m, dslot_ui::footer_ink(false))) {
                commands.push(Draw::Tex { x: cx - size / 2.0, y: top, w: size, h: size, tex, alpha });
            }
        }
        let mut next = top + size + 14.0;
        let text = self.date_text.clone();
        if let Some((tex, w, h)) = self.lid_clock_face(1, &text,
            || dslot_ui::word_ink_scaled(&text, dslot_ui::footer_ink(false), 3)) {
            let k = LID_DATE_SCALE / 3.0;
            let (w, h) = (w * k, h * k);
            commands.push(Draw::Tex { x: cx - w / 2.0, y: next, w, h, tex, alpha: alpha * 0.8 });
            next += h;
        }
        self.push_lid_battery(cx, next + 6.0, alpha, commands);
    }

    /// The closed Rotate in a game (Settings > Interface > RG Rotate > In
    /// Game): the screen switches off like a CRT, then the cover comes in.
    /// How far the lid's animation is, eased: it starts and ends softly,
    /// as the screen's own turn does (beta42).
    fn lid_k(&self) -> f32 {
        let t = self.lid_t.clamp(0.0, 1.0);
        t * t * (3.0 - 2.0 * t)
    }

    /// The closed Rotate with no game, over the shelf already drawn: the
    /// shelf steps back from the top line (Drifting Shelf), or the cover
    /// rises over it (Last Played, Random Cart), or the screen goes dark.
    /// `row`: the shelf's carts in `commands`, all Drifting Shelf shrinks
    /// (the slot bar keeps its size, Siham 2026-11-14).
    fn push_lid_shelf(&mut self, commands: &mut Vec<Draw>, row: std::ops::Range<usize>) {
        let t = self.lid_k();
        match self.settings.rotate_shelf_cover {
            0 => {
                // Shrunk from its foot, the shelf leaves the top line free.
                let k = 1.0 - 0.12 * t;
                let (cx, cy) = (out_w() as f32 / 2.0, OUT_H as f32);
                // Only the carts: the wallpaper and the slot bar stay put.
                let end = row.end.min(commands.len());
                for draw in &mut commands[row.start.min(end)..end] {
                    *draw = lid_place(*draw, cx, cy, k, 0.0, 1.0);
                }
            }
            mode @ (4 | 5) => {
                // Digital Clock, Analog Clock: the theme's ground, a big
                // time or a dial, the date and the battery.
                let g = menu_style::page_ground([0.085, 0.085, 0.093, 1.0]);
                commands.push(Draw::Rect { x: 0.0, y: 0.0, w: out_w() as f32, h: OUT_H as f32,
                    colour: [g[0], g[1], g[2], t] });
                let cx = out_w() as f32 / 2.0;
                if mode == 4 {
                    self.push_lid_big_clock(cx, LID_DIGITAL_CLOCK_Y, LID_DIGITAL_CLOCK_SCALE,
                        true, t, commands);
                } else {
                    self.push_lid_dial(cx, t, commands);
                }
            }
            mode => {
                commands.push(Draw::Rect { x: 0.0, y: 0.0, w: out_w() as f32, h: OUT_H as f32,
                    colour: if mode == 3 { [0.0, 0.0, 0.0, t] }
                        else { let g = menu_style::page_ground([0.085, 0.085, 0.093, 1.0]);
                               // Opaque once closed: no shelf or slot bar
                               // ghosting through (Siham 2026-11-15).
                               [g[0], g[1], g[2], t] } });
                if mode != 3 {
                    if let Some(shelf) = self.shelves.get(self.active) {
                        // The shelf's own cart lifts to the middle.
                        shelf.draw_selected_centred(out_w() as f32 / 2.0, OUT_H as f32 * 0.55,
                            out_w() as f32 * 0.62, OUT_H as f32 * 0.56, t,
                            (t * 4.0).min(1.0), commands);
                    }
                }
            }
        }
    }

    fn refresh_selected_title(&mut self) {
        if !self.titles_shown() {return;}
        // Original v1.7 shelf Game Titles use label_text() (cleaned
        // filename), NOT the GBA internal ROM header. Reuse the same value
        // and Slot's native fit/ellipsis, without arbitrary 39-char clipping.
        let name=self.shelves.get(self.active)
            .and_then(|s|s.carts.get(s.index))
            .map(dslot_ui::label_text).unwrap_or_default();
        // The screen's width is part of it: the title fits its window.
        let name=format!("{name}\u{1f}{}", out_w());
        if name==self.selected_title_name {return;}
        self.selected_title_name=name.clone();
        let name=name.split('\u{1f}').next().unwrap_or_default().to_string();
        if name.is_empty(){self.selected_title_face=Printed::default();return;}
        let image=dslot_ui::title_line_face(&name);
        if image.w==0 || image.h==0 {
            self.selected_title_face=Printed::default();
            return;
        }
        let tex=if let Some(tex)=self.selected_title_texture {
            self.gpu.update_face(tex, &image);
            tex
        }else{
            let tex=self.gpu.create_face(&image);
            self.selected_title_texture=Some(tex);
            tex
        };
        self.selected_title_face=Printed::new(tex,image.w);
    }

    /// Game Titles on, or the grid, which always names its chosen cart.
    /// (The list names every game itself.)
    fn titles_shown(&self) -> bool {
        self.settings.show_titles || self.settings.shelf_view == crate::settings::ShelfView::Grid
    }

    /// Dark, OLED, Light, Original, as before Theme's Mode (the tests' way round).
    #[cfg(test)]
    fn cycle_appearance(&mut self, right: bool) {
        self.settings.appearance=self.settings.appearance.step(right);
        self.settings.theme_medium = false;
        self.apply_appearance();
    }
    /// The mode changed: the bars, the menus' ink and the Default
    /// wallpapers follow it.
    fn apply_appearance(&mut self) {
        if self.settings.style_set { dslot_ui::set_mosaic_style(self.settings.mosaic_style()); }
        menu_style::set_oled(self.settings.appearance == crate::settings::Appearance::Oled);
        self.home_slot_faces=self.home_slot_themes[self.settings.appearance.bar_theme()];
        let custom_colours = PATHS.lock().unwrap_or_else(|e| e.into_inner())
            .as_ref().is_some_and(|(root,_)|
                root.join("Config/theme.txt").is_file());
        self.slot_faces=if custom_colours { None }
            else if self.settings.appearance == crate::settings::Appearance::Light {
                Some(self.slot_light_faces)
            } else { Some(self.slot_dark_faces) };
        self.recolour_footer_text();
        // Default's mosaics and Stripes' ground take the theme's colours.
        let themed = |pick: &crate::settings::WallpaperPick|
            pick.is_mosaic() || pick.is_stripes();
        if themed(&self.settings.wallpaper) || self.settings.wallpaper_shelves.values().any(themed) {
            let root = PATHS.lock().unwrap_or_else(|e| e.into_inner())
                .as_ref().map(|(root, _)| root.clone());
            self.reload_wallpaper(root.as_deref());
        }
        self.persist_settings();
    }

    fn change_setting(&mut self, key: usize, right: bool) {
        if !self.settings.change(key, right) { return; }
        // Clock formatting can change independently of Android's next
        // status event. Force one re-render of the existing clock value.
        if key == 28 { self.last_system_status_rev = 0; }
        self.persist_settings();
    }

    /// The value face a Settings key shows, None for an action-only row.
    fn setting_value(&self, key: usize) -> Option<usize> {
        setting_face(key, &self.settings)
    }

    /// Library's values: the slot. folder's place (nothing without one);
    /// COPYING n% while its first copy runs. (row, face, toggle)
    fn library_value_faces(&self) -> Vec<(usize, (dslot_gfx::TexId, u32, u32), bool)> {
        if SLOT_FOLDER_COPY.load(Ordering::Acquire) >= 0 {
            return vec![(LIBRARY_SLOT_ROW, self.slot_copy_face, false)];
        }
        let place = SLOT_FOLDER.load(Ordering::Acquire);
        if (1..=2).contains(&place) {
            vec![(LIBRARY_SLOT_ROW, self.library_values[usize::from(place) - 1], false)]
        } else { Vec::new() }
    }

    /// Saves & States' value: Sync Saves with RomM, with the exact
    /// Settings ON/OFF textures and carets.
    fn saves_value_faces(&self) -> Vec<(usize, (dslot_gfx::TexId, u32, u32), bool)> {
        // Without RomM it reads OFF; turning it on says where to connect
        // (Siham 2026-11-19).
        let romm = match ROMM_SYNC.load(Ordering::Acquire) {
            2 => self.setting_values[4],
            _ => self.setting_values[5],
        };
        saves_row(SAVES_ROMM).map(|at| (at, romm, true)).into_iter().collect()
    }

    /// A value's short form when the whole one has no room at `scale`,
    /// even 10 % smaller, and the short one has more.
    fn value_within(&self, value: (dslot_gfx::TexId, u32, u32), scale: f32, room: f32)
        -> (dslot_gfx::TexId, u32, u32) {
        if value.1 as f32 * scale * 0.9 <= room { return value; }
        self.short_values.iter().find(|(whole, _)| *whole == value.0).map_or(value, |&(_, short)| short)
    }

    fn draw_page_values(&self, heading: usize, items: &[usize], row: usize,
                        values: &[(usize, (dslot_gfx::TexId, u32, u32), bool)],
                        scales: &[(f32, f32)], out: &mut Vec<Draw>) {
        for &(at, face, toggle) in values {
            let scale = scales.get(at).map_or(0.79, |s| s.1);
            let label_w = items.get(at).and_then(|&l| self.menu_textures.get(l)).map_or(0, |t| t.1) as f32;
            self.draw_row_value((heading, at), items.len(), row, face, toggle, scale, label_w * 0.79, out);
        }
    }

    /// A label beside its value gives way to it (beta39: on the RG Rotate's
    /// square screen, SD CARD and ON / OFF lay over their labels): the room
    /// the value and its carets leave, the same selected or not. Rows
    /// without a value fit as before (0.0).
    fn value_row_scales(&self, items: &[usize],
                        values: &[(usize, (dslot_gfx::TexId, u32, u32), bool)]) -> Vec<(f32, f32)> {
        // Every label at one size, as on every value page (Siham
        // 2026-11-19): a value too long for its room scrolls instead.
        (0..items.len()).map(|i| if values.iter().any(|v| v.0 == i) { (0.79, 0.79) } else { (0.0, 0.79) })
            .collect()
    }

    /// A value at the right of a menu row; a toggle shows its carets when
    /// selected.
    #[allow(clippy::too_many_arguments)]
    fn draw_row_value(&self, (heading, at): (usize, usize), rows: usize, row: usize,
                      (tex, width, height): (dslot_gfx::TexId, u32, u32), toggle: bool,
                      scale: f32, label_w: f32, out: &mut Vec<Draw>) {
        // Its row among the six shown while the page scrolls.
        let Some((dy, shows)) = self.menu_row_place(at, rows) else { return };
        let right = out_w() as f32 - 34.0;
        let selected = row == at;
        let carets = toggle && selected;
        let caret = if toggle { self.setting_carets[0].1 as f32 + 8.0 } else { 0.0 };
        // Past its label, a gap and the left caret: a little too long, up
        // to 10 % smaller (Siham 2026-11-19); longer, it scrolls (as
        // draw_values).
        // Faces carry clear margins (MENU_PAD): the label's right one needs
        // no room of its own.
        let from = 37.0 + label_w + 18.0 + caret - dslot_ui::MENU_PAD as f32 * 0.79;
        let end = right - if toggle { 22.0 } else { 0.0 };
        let (tex, width, height) = self.value_within((tex, width, height), scale, end - from);
        let scale = match width as f32 * scale {
            w if w > end - from && w * 0.9 <= end - from => scale * (end - from) / w,
            _ => scale,
        };
        let y = self.menu_rows_top(rows.min(self.visible_rows())) + dy + 8.0
            + height as f32 * (0.79 - scale) / 2.0;
        let w = width as f32 * scale;
        let end = right - if carets { 22.0 } else { 0.0 };
        let alpha = shows * if selected { 1.0 } else { menu_look::ROW_REST };
        let x = if end - w >= from {
            out.push(Draw::Tex { x: end - w, y, w, h: height as f32 * scale, tex, alpha });
            end - w
        } else {
            let travel = w - (end - from);
            let shift = if selected { self.marquee_offset((heading, at), travel) } else { 0.0 };
            out.push(Draw::Span(Some(dslot_gfx::Span {
                left: from, right: end,
                feather_left: shift.min(18.0), feather_right: (travel - shift).min(18.0),
            })));
            out.push(Draw::Tex { x: from - shift, y, w, h: height as f32 * scale, tex, alpha });
            out.push(Draw::Span(None));
            from
        };
        if carets {
            let (left, lw, lh) = self.setting_carets[0];
            let (right_tex, rw, rh) = self.setting_carets[1];
            let y = self.caret_y(y, scale);
            out.push(Draw::Tex { x: x - lw as f32 - 8.0, y,
                w: lw as f32, h: lh as f32, tex: left, alpha: shows });
            out.push(Draw::Tex { x: right - rw as f32, y,
                w: rw as f32, h: rh as f32, tex: right_tex, alpha: shows });
        }
    }

    /// The face of a setting's current value; None for an action row.
    fn value_face(&self, key: usize) -> Option<(dslot_gfx::TexId, u32, u32)> {
        // Only action rows (usize::MAX) have no value: setting_face
        // answers every other key, so a new key can't go blank.
        Some(if key == DRAWING_KEY {
                    match usize::from(self.settings.mosaic_drawing).checked_sub(1) {
                        Some(shelf) => *self.shelf_name_faces.get(shelf)?,
                        None => self.setting_values[EACH_SYSTEM_VALUE],
                    }
                } else if key == SHELF_PICK_KEY {
                    match self.wallpaper_edit {
                        Some(shelf) => *self.shelf_name_faces.get(shelf)?,
                        None => self.setting_values[GENERAL_VALUE],
                    }
                } else if key == WALLPAPER_PICK_KEY {
                    use crate::settings::WallpaperPick;
                    let Some(shelf) = self.wallpaper_edit else { return self.value_face(16) };
                    match self.settings.shelf_wallpaper(shelf) {
                        None => self.setting_values[GENERAL_VALUE],
                        Some(WallpaperPick::File(_)) =>
                            self.wallpaper_edit_face.unwrap_or(self.setting_values[26]),
                        Some(WallpaperPick::None) => self.setting_values[17],
                        Some(WallpaperPick::Random) => self.setting_values[18],
                        Some(WallpaperPick::Blur) => self.setting_values[20],
                        Some(WallpaperPick::Halo) => self.setting_values[HALO_WALLPAPER_VALUE],
                        Some(WallpaperPick::Slot) => self.setting_values[SLOT_WALLPAPER_VALUE],
                        Some(WallpaperPick::SlotBlur) => self.setting_values[SLOT_BLUR_WALLPAPER_VALUE],
                        Some(WallpaperPick::Stripes) => self.setting_values[STRIPES_VALUE],
                        Some(WallpaperPick::AccentStripes) => self.setting_values[ACCENT_STRIPES_VALUE],
                        Some(_) => self.setting_values[DOODLES_VALUE],
                    }
                } else if matches!(key, BLUR_KEY | HALO_KEY | DARKEN_KEY) {
                    let look = self.edited_look();
                    self.setting_values[percent_value(match key {
                        BLUR_KEY => look.blur, HALO_KEY => look.halo, _ => look.darken,
                    })]
                } else if key == 16 && matches!(self.settings.wallpaper,
                    crate::settings::WallpaperPick::File(_)) {
                    self.wallpaper_name_face.unwrap_or(self.setting_values[26])
                } else if let Some(face) = self.setting_value(key)
                    .and_then(|value| self.setting_values.get(value)) {
                    *face
                } else { return None })
    }

    /// Every label and value at one size (Siham 2026-11-19: rows of
    /// different sizes looked wrong); a value too long scrolls
    /// (draw_values).
    fn fit_scales(&self, items: &[usize], _keys: &[usize]) -> Vec<(f32, f32)> {
        vec![(0.79, 0.79); items.len()]
    }

    /// A settings page: its rows, then their values, fitted together.
    fn draw_settings_menu(&self, heading: usize, items: &[usize], row: usize,
                          keys: &[usize], out: &mut Vec<Draw>) {
        // One value per row, never more: a value left over from a row
        // taken away pushed every value off its row (3.2.0-beta9).
        if keys.len() != items.len() {
            static TOLD: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
            if !TOLD.swap(true, Ordering::Relaxed) {
                crate::log_warn(&format!("settings page {heading}: {} rows, {} values", items.len(), keys.len()));
            }
        }
        let keys = &keys[..keys.len().min(items.len())];
        let scales = self.fit_scales(items, keys);
        self.draw_menu_rows(heading, items, row, &scales, out);
        self.draw_values(heading, items, row, keys, &scales, out);
        self.draw_menu_chrome(heading, items.len(), row, true, out);
    }

    /// How far a long text has scrolled in its window, `travel` px in all:
    /// still a moment, along at an even pace, still a moment at its end,
    /// then back to its start. 0 for text that fits.
    pub(super) fn marquee_offset(&self, what: (usize, usize), travel: f32) -> f32 {
        marquee_shift(&self.marquee, what, travel)
    }

    /// The selected game's title too long for its window (#119): from the
    /// moment it shows, three passes as the menus' long values (a moment
    /// still, along, a moment at its end), then at rest at its start, so
    /// the settled shelf still dozes. With whether it is moving.
    fn title_scroll(&self) -> (f32, bool) {
        let travel = dslot_ui::slot_title_travel(self.selected_title_face);
        if !self.titles_shown() || travel <= 0.5 { return (0.0, false); }
        let now = Instant::now();
        let key = (self.active, self.shelves[self.active].index, travel.to_bits());
        let since = match self.title_marquee.get() {
            Some((seen, at, _)) if seen == key => at,
            _ => now,
        };
        self.title_marquee.set(Some((key, since, now)));
        finite_title_scroll(travel, now.duration_since(since).as_secs_f32())
    }
}

/// Same finite marquee for the carousel and the closed Rotate cover.
fn finite_title_scroll(travel: f32, t: f32) -> (f32, bool) {
    if travel <= 0.5 { return (0.0, false); }
    const HOLD: f32 = 1.2;
    const PACE: f32 = 40.0;
    const PASSES: f32 = 3.0;
    let run = travel / PACE;
    let pass = HOLD + run + HOLD;
    if t >= PASSES * pass { return (0.0, false); }
    (((t % pass - HOLD) / run).clamp(0.0, 1.0) * travel, true)
}

#[cfg(test)]
#[test]
fn finite_title_scroll_holds_moves_and_stops_after_three_passes() {
    assert_eq!(finite_title_scroll(0.0, 2.0), (0.0, false));
    assert_eq!(finite_title_scroll(80.0, 1.0), (0.0, true));
    assert!((finite_title_scroll(80.0, 2.2).0 - 40.0).abs() < 0.01);
    assert_eq!(finite_title_scroll(80.0, 3.5), (80.0, true));
    assert_eq!(finite_title_scroll(80.0, 4.5), (0.0, true));
    assert_eq!(finite_title_scroll(80.0, 13.3), (0.0, false));
}

/// How far a long text has scrolled, kept in `cell` (see marquee_offset).
fn marquee_shift(cell: &std::cell::Cell<Option<((usize, usize, u32), Instant, Instant)>>,
                 what: (usize, usize), travel: f32) -> f32 {
    {
        if travel <= 0.5 { return 0.0; }
        let now = Instant::now();
        // From its start whenever it comes back into view or changes
        // (another value is another travel): it once picked up where an
        // earlier pass had left off, at its end (Siham 2026-11-15).
        let key = (what.0, what.1, travel.to_bits());
        let since = match cell.get() {
            Some((seen, at, last)) if seen == key
                && now.duration_since(last) < Duration::from_millis(200) => at,
            _ => now,
        };
        cell.set(Some((key, since, now)));
        const HOLD: f32 = 1.2;
        const PACE: f32 = 40.0;
        let run = travel / PACE;
        let t = now.duration_since(since).as_secs_f32() % (HOLD + run + HOLD);
        ((t - HOLD) / run).clamp(0.0, 1.0) * travel
    }
}

impl Engine {
    fn draw_values(&self, heading: usize, items: &[usize], row: usize, keys: &[usize],
                   scales: &[(f32, f32)], out: &mut Vec<Draw>) {
        // Six rows at most on screen; a longer page scrolls (as Controls).
        // Placed by the rows: a value always sits on its own row.
        let top = self.menu_rows_top(items.len().min(self.visible_rows()));
        let caret = self.setting_carets[0].1 as f32 + 8.0;
        for (index, key) in keys.iter().copied().enumerate() {
            let Some((dy, shows)) = self.menu_row_place(index, items.len()) else { continue };
            let Some((tex, width, height)) = self.value_face(key) else { continue };
            let (label_scale, scale) = scales.get(index).copied().unwrap_or((0.79, 0.79));
            let right = out_w() as f32 - 34.0;
            // Where the value may start: past its label, a gap and the
            // left caret.
            let label_w = items.get(index).and_then(|&l| self.menu_textures.get(l))
                .map_or(0, |t| t.1) as f32 * label_scale;
            // Faces carry clear margins (MENU_PAD): the label's right one
            // needs no room of its own.
            let from = 37.0 + label_w + 18.0 + caret - dslot_ui::MENU_PAD as f32 * 0.79;
            // A little too long beside the carets: up to 10 % smaller, the
            // same chosen or not, rather than a scroll (Last Played, Siham
            // 2026-11-15; 10 %, 2026-11-19).
            let room = right - 22.0 - from;
            // Too long even so: its short form, if it has one (ORIG. RATIO).
            let (tex, width, height) = self.value_within((tex, width, height), scale, room);
            let scale = match width as f32 * scale {
                w if w > room && w * 0.9 <= room => scale * room / w,
                _ => scale,
            };
            let y = top + dy + 8.0 + height as f32 * (0.79 - scale) / 2.0;
            let w = width as f32 * scale;
            // Interface > Wallpaper's looks, idle over None or General's.
            let idle = matches!(self.overlay, ShelfOverlay::WallpaperSettings { .. })
                && match key {
                    BLUR_KEY => self.wallpaper_look_idle(BLUR_ROW),
                    HALO_KEY => self.wallpaper_look_idle(HALO_ROW),
                    DARKEN_KEY => self.wallpaper_look_idle(DARKEN_ROW),
                    _ => false,
                };
            let chosen = row == index && !idle;
            let end = right - if chosen { 22.0 } else { 0.0 };
            let alpha = shows * if chosen { 1.0 } else if idle { 0.3 } else { menu_look::ROW_REST };
            let x = if end - w >= from {
                out.push(Draw::Tex { x: end - w, y, w, h: height as f32 * scale, tex, alpha });
                end - w
            } else {
                // Too long: its start at rest, cut with a fade; scrolling
                // through while chosen (Siham 2026-11-15).
                let travel = w - (end - from);
                let shift = if chosen { self.marquee_offset((heading, index), travel) } else { 0.0 };
                const FEATHER: f32 = 18.0;
                out.push(Draw::Span(Some(dslot_gfx::Span {
                    left: from, right: end,
                    feather_left: shift.min(FEATHER), feather_right: (travel - shift).min(FEATHER),
                })));
                out.push(Draw::Tex { x: from - shift, y, w, h: height as f32 * scale, tex, alpha });
                out.push(Draw::Span(None));
                from
            };
            if chosen {
                // A smaller value stays centred on the 0.79 label's middle.
                let y = self.caret_y(top + dy + 8.0, 0.79);
                let (left, lw, lh) = self.setting_carets[0];
                let (right_tex, rw, rh) = self.setting_carets[1];
                out.push(Draw::Tex {
                    x: x - lw as f32 - 8.0, y, w: lw as f32,
                    h: lh as f32, tex: left, alpha: shows,
                });
                out.push(Draw::Tex {
                    x: right - rw as f32, y, w: rw as f32,
                    h: rh as f32, tex: right_tex, alpha: shows,
                });
            }
        }
    }

    /// Where a menu's first row goes.
    fn menu_rows_top(&self, count: usize) -> f32 {
 settings_row_top(count)
    }

    /// The legend's line: in the slot on the in-game Screen page, at the
    /// bottom otherwise.
    fn legend_y(&self) -> f32 {
        427.0
    }

    /// A menu's ground: opaque.
    fn draw_menu_ground(&self, _rows_top: f32, out: &mut Vec<Draw>) {
        self.draw_glass_part(0.0, 0.0, out_w() as f32, OUT_H as f32, out);
    }

    fn draw_original_style_menu(&self, heading: usize, items: &[usize],
                                selected: usize, out: &mut Vec<Draw>) {
        self.draw_menu_rows(heading, items, selected, &[], out);
        self.draw_menu_chrome(heading, items.len(), selected, false, out);
    }

    /// The fade a menu page opens with.
    /// The carets' top beside a value drawn from `text_y` at `scale`: their
    /// ink centred on its capitals, not hanging from the same top.
    pub(super) fn caret_y(&self, text_y: f32, scale: f32) -> f32 {
        text_y - (1.0 - scale) * self.caret_mid
    }

    fn menu_fade(&self, heading: usize) -> f32 {
        // The game menu fades in over 100 ms, after its 120 ms wait for a
        // second tap; every other menu over the original 160 ms.
        let fade_s = if heading == 19 { 0.10 } else { 0.16 };
        dslot_ui::ease((self.menu_opened.elapsed().as_secs_f32() / fade_s).clamp(0.0, 1.0))
    }

    /// A menu page's ground, the bar under its selected row and its rows.
    /// `scales`: each row's label scale (fit_scales), or none for 0.79.
    fn draw_menu_rows(&self, heading: usize, items: &[usize], selected: usize,
                      scales: &[(f32, f32)], out: &mut Vec<Draw>) {
        // The original Slot quick menu's 52px pitch and type. Six rows at
        // most on screen; a longer page slides its list (as Controls).
        let shown = items.len().min(self.visible_rows());
        let top = self.menu_rows_top(shown);
        self.draw_menu_ground(top, out);
        let fade = self.menu_fade(heading);
        // The main and game menus leave the right of a wide screen to the
        // selected cart.
        let side = self.menu_side_room(heading, items);
        let x1 = out_w() as f32 - side.unwrap_or(PILL_RIGHT);
        self.draw_menu_cursor(top, selected, items.len(), x1, fade, out);
        for (i, index) in items.iter().copied().enumerate() {
            let Some((dy, shows)) = self.menu_row_place(i, items.len()) else { continue };
            let x = 37.0;
            let y = top + dy + 8.0 + (1.0 - fade) * 8.0;
            let chosen = i == selected;
            let idle = heading == 148 && self.general_row_dimmed(index);
            let alpha = fade * shows * if idle { 0.4 } else if chosen { 1.0 } else { menu_look::ROW_REST };
            let opens = self.menu_row_opens(heading, index);
            match scales.get(i) {
                Some(&(scale, _)) if scale > 0.0 => self.text_scaled(index, x, y, scale, alpha, out),
                _ => self.text_fit(index, x, y, x1 - x - if opens { 36.0 } else { 14.0 }, alpha, out),
            }
            if opens {
                let (tex, w, h) = self.menu_opens;
                let w = w as f32 * 0.79;
                out.push(Draw::Tex {
                    x: (x1 - 14.0 - w).round(), y, w, h: h as f32 * 0.79, tex,
                    alpha: fade * shows * if chosen { 1.0 } else { 0.4 },
                });
            }
        }
        if let Some(room) = side {
            self.draw_menu_side(room, top, shown, fade, out);
        }
    }

    /// What frames a menu page's rows: its scroll bar, its path line and
    /// title, and its keycap legend. Drawn after the rows and their values,
    /// so a long page's sliding rows pass under it.
    fn draw_menu_chrome(&self, heading: usize, count: usize, selected: usize,
                        values: bool, out: &mut Vec<Draw>) {
        let top = self.menu_rows_top(count.min(self.visible_rows()));
        let fade = self.menu_fade(heading);
        // The in-game Screen page leaves the game in view above its rows,
        // and its legend goes either side of the seated cart.
        self.draw_menu_bands(top, count, out);
        self.draw_menu_scrollbar(top, count, fade, out);
        self.draw_menu_header(self.menu_path(heading), self.menu_textures.get(heading).copied(), fade, out);
        // All menus use the original Slot keycap generator. The paused game
        // screen additionally advertises its active SAVE / LOAD shortcuts.
        let hints: &[(dslot_gfx::TexId, u32)] = if values {
            // The original Back / Change physical keycap legend.
            &self.settings_hints
        } else if heading == 151 && saves_row_toggles(selected) {
            // Share Core Saves and Sync Saves with RomM are toggles.
            &self.settings_hints
        } else { &self.menu_hints };
        for (tex, w, x) in centred_hints(hints, LEGEND_GAP) {
            out.push(Draw::Tex {
                x, y: self.legend_y(), w: w as f32, h: HINT_H as f32,
                tex, alpha: if values { 1.0 } else { fade },
            });
        }
    }

    /// Draw an optional version label on a common vertical centerline and
    /// return the true right edge for the following AVAILABLE glyph.
    fn draw_update_value(&self, face: Option<(dslot_gfx::TexId,u32,u32)>,
                         x: f32, center_y: f32, alpha: f32, out: &mut Vec<Draw>) -> f32 {
        if let Some((tex,w,h)) = face {
            let scale = (185.0 / w.max(1) as f32).min(0.79);
            let width = w as f32 * scale;
            let height = h as f32 * scale;
            out.push(Draw::Tex {
                x, y: center_y - height / 2.0,
                w: width, h: height, tex, alpha,
            });
            return x + width;
        }
        x
    }

    /// About's DOWNLOADING line, with its percentage once known.
    fn set_download_text(&mut self, text: &str) {
        let Some(&(tex, _, _)) = self.menu_textures.get(114) else { return };
        let face = quick_value_face(text, true);
        self.gpu.update_face(tex, &face);
        self.menu_textures[114] = (tex, face.w, face.h);
    }

    fn draw_update_status_centered(&self, index: usize, x: f32, center_y: f32,
                                   max_w: f32, alpha: f32, out: &mut Vec<Draw>) {
        let (tex,w,h) = self.menu_textures[index];
        if w == 0 || h == 0 { return; }
        let scale = (max_w / w as f32).min(0.79);
        let height = h as f32 * scale;
        out.push(Draw::Tex {
            x, y: center_y - height / 2.0,
            w: w as f32 * scale, h: height, tex, alpha,
        });
    }

    fn draw_overlay(&self, out: &mut Vec<Draw>) {
        if self.draw_shelves_overlay(out) { return; }
        // Light and Original: the pages' text turns dark on their light grounds.
        let ink = self.menu_ink();
        if ink.is_some() { out.push(Draw::Ink(ink)); }
        let start = out.len();
        self.pill_band.set(None);
        self.draw_overlay_page(out);
        if ink.is_some() {
            self.theme_hints(start, out);
            out.push(Draw::Ink(None));
        }
        // The in-game Screen page stays white over the game; on Light's or
        // Original's bar its chosen row takes the theme's ink (Siham
        // 2026-11-16: white on the light bar couldn't be read).
    }

    /// A butter-yellow capsule at the right of the row labelled `label` while
    /// an update waits, a little before its › so they never touch, in its own
    /// colours on every theme and wallpaper (Siham 2026-11-17). Main menu's
    /// Settings row and Settings' About row wear it (Diego 2026-12-18).
    fn draw_update_badge(&self, heading: usize, items: &[usize], label: usize, out: &mut Vec<Draw>) {
        if self.update_status != 1 { return; }
        let Some(at) = items.iter().position(|&r| r == label) else { return };
        let x1 = out_w() as f32 - self.menu_side_room(heading, items).unwrap_or(PILL_RIGHT);
        let chevron = (x1 - 14.0 - self.menu_opens.1 as f32 * 0.79).round();
        let label_end = (37.0 + self.menu_textures[label].1 as f32 * 0.79).round() + 16.0;
        let (tex, w, h) = self.update_badge;
        let right = chevron - 12.0;
        let scale = ((right - label_end) / w.max(1) as f32).min(1.0);
        // The row, wherever the scrolled page has it.
        let place = self.menu_row_place(at, items.len());
        if let (true, Some((dy, shows))) = (w > 0 && scale >= 0.6, place) {
            let (w, h) = (w as f32 * scale, h as f32 * scale);
            let top = self.menu_rows_top(items.len().min(self.visible_rows()));
            let centre = top + dy + 0.5 * QUICK_PITCH;
            let ink = self.menu_ink();
            if ink.is_some() { out.push(Draw::Ink(None)); }
            out.push(Draw::Tex {
                x: (right - w).round(), y: (centre - h / 2.0).round(), w, h, tex,
                alpha: self.menu_fade(heading) * shows,
            });
            if ink.is_some() { out.push(Draw::Ink(ink)); }
        }
    }

    fn draw_overlay_page(&self, out: &mut Vec<Draw>) {
        match self.overlay {
            ShelfOverlay::None | ShelfOverlay::Shelves { .. } => {}
            ShelfOverlay::Menu { row } => {
                let items = MAIN_MENU_ROWS;
                self.draw_original_style_menu(0, &items, row, out);
                // An update waits: Settings' row says so on the way to About.
                self.draw_update_badge(0, &items, 25, out);
            }
            ShelfOverlay::Library { row } => {
                let values = self.library_value_faces();
                let rows = library_rows();
                let scales = self.value_row_scales(rows, &values);
                self.draw_menu_rows(5, rows, row, &scales, out);
                self.draw_page_values(5, rows, row, &values, &scales, out);
                self.draw_menu_chrome(5, rows.len(), row, false, out);
            }
            ShelfOverlay::SavesStates { row } => {
                let values = self.saves_value_faces();
                let rows = saves_rows();
                let scales = self.value_row_scales(rows, &values);
                self.draw_menu_rows(151, rows, row, &scales, out);
                self.draw_page_values(151, rows, row, &values, &scales, out);
                self.draw_menu_chrome(151, rows.len(), row, false, out);
            }
            ShelfOverlay::Settings { row } => {
                self.draw_original_style_menu(26, settings_rows(), row, out);
                self.draw_update_badge(26, settings_rows(), 31, out);
            }
            ShelfOverlay::GeneralSettings { row } => {
                self.draw_settings_menu(82, &INTERFACE_PAGE_ROWS, row, &INTERFACE_PAGE_KEYS, out);
            }
            ShelfOverlay::ThemeSettings { row } => {
                self.draw_settings_menu(THEME_HEADING, &THEME_ROWS, row.min(THEME_ROWS.len() - 1), &THEME_KEYS, out);
            }
            ShelfOverlay::WallpaperSettings { row } => {
                let (rows, keys) = self.wallpaper_rows();
                self.draw_settings_menu(148, &rows, row.min(rows.len() - 1), &keys, out);
            }
            ShelfOverlay::InterfaceSettings { row } => {
                let (rows, keys) = interface_rows();
                self.draw_settings_menu(59, rows, row, keys, out);
            }
            ShelfOverlay::RotateSettings { row } => {
                self.draw_settings_menu(147, &ROTATE_ROWS, row, &ROTATE_KEYS, out);
            }
            ShelfOverlay::About { row } => {
                // The native KONKR sticker stays intact, shifted up to make room
                // for two transparent menu rows and a non-focusable status line.
                self.draw_glass_part(0.0, 0.0, out_w() as f32, OUT_H as f32, out);
                // Narrower than the 720 of the KONKR's 3:2 (4:3 640, Retroid
                // Pocket Classic 552, 1:1 480): the sticker shrinks to the
                // width and the rows keep their right margin. It once went
                // off-screen there: (out_w - STICKER_W) wrapped as a u32.
                let width = out_w() as f32;
                let narrower = (width - 720.0).min(0.0);
                if let Some(tex) = self.about_texture {
                    let (x, y, w, h) = about_sticker_box();
                    // A soft shadow under it and a light edge round it: the
                    // dark sticker stands out on every theme's ground
                    // (Siham 2026-11-15).
                    // Both follow its shape, socket notch included: the
                    // sticker itself, inked flat black, then flat white.
                    let flat = |c: f32| Draw::Ink(Some(dslot_gfx::InkMap { paper: [c; 3], ink: [c; 3] }));
                    let grown = |g: f32, dy: f32, alpha: f32| Draw::Tex {
                        x: x - g, y: y - g + dy, w: w + 2.0 * g, h: h + 2.0 * g, tex, alpha };
                    out.push(flat(0.0));
                    for (grow, alpha) in [(6.0f32, 0.07f32), (4.0, 0.10), (2.0, 0.16)] {
                        out.push(grown(grow, 4.0, alpha));
                    }
                    out.push(flat(1.0));
                    out.push(grown(1.5, 0.0, 0.26));
                    out.push(Draw::Ink(None));
                    // The device's sticker, as printed, in every theme.
                    out.push(Draw::Tex { x, y, w, h, tex, alpha: 1.0 });
                    out.push(Draw::Ink(self.menu_ink()));
                }
                let fade = dslot_ui::ease(
                    (self.menu_opened.elapsed().as_secs_f32() / 0.16).clamp(0.0, 1.0));
                let top = about_row_top();
                self.draw_menu_cursor(top, row, 2, out_w() as f32 - PILL_RIGHT, fade, out);
                let lit = |chosen: bool| if chosen { fade } else { menu_look::ROW_REST * fade };
                self.text_fit(if about_primary_action(self.update_status) == 21 {110} else {95},
                    37.0, top + 8.0, 590.0 + narrower, lit(row == 0), out);
                // Automatic Checks has all the room up to its On / Off: a
                // fixed room shrank it on narrow screens (Siham 2026-11-15).
                let auto_x = 592.0 + narrower;
                self.text_fit(98, 37.0, top + QUICK_PITCH + 8.0, auto_x - 12.0 - 37.0, lit(row == 1), out);
                self.text_fit(if self.update_auto {105}else{104},
                    auto_x, top + QUICK_PITCH + 8.0, 95.0, lit(row == 1), out);
                // Equal first-pixel baselines: the third status line begins
                // exactly one QUICK_PITCH after the second line, rather than
                // being vertically centered using a different offset.
                // Its optional version is still centered against AVAILABLE.
                let status_top = top + 2.0 * QUICK_PITCH + 8.0;
                if matches!(self.update_status, 1 | 5) {
                    let (label_w, label_h) = {
                        let (_, w, h) = self.menu_textures[115];
                        (w.max(1) as f32, h as f32)
                    };
                    let status_center = status_top +
                        label_h * (0.79f32.min((420.0 + narrower) / label_w)) / 2.0;
                    let right = self.draw_update_value(self.update_version_face,
                        37.0, status_center, 0.90 * fade, out);
                    self.draw_update_status_centered(115, right + 17.0,
                        status_center, 600.0 + narrower - right, 0.78 * fade, out);
                } else {
                    let status = match self.update_status {
                        2 => 112, 3 => 114, 4 => 113, _ => 111,
                    };
                    let (_, w, h) = self.menu_textures[status];
                    let status_center = status_top +
                        h as f32 * (0.79f32.min((610.0 + narrower) / w.max(1) as f32)) / 2.0;
                    self.draw_update_status_centered(status, 37.0,
                        status_center, 610.0 + narrower, 0.78 * fade, out);
                }
                let hints = [self.menu_hints[0], self.menu_hints[1], self.about_logs_hint];
                for (tex,w,x) in centred_hints(&hints, LEGEND_GAP) {
                    out.push(Draw::Tex {
                        x, y: 427.0, w: w as f32, h: HINT_H as f32,
                        tex, alpha: fade,
                    });
                }
            }
            ShelfOverlay::CartStudio => self.draw_cart_studio(out),
            ShelfOverlay::CartLibrary => self.draw_cart_library(out),
            ShelfOverlay::Romm => self.draw_romm(out),
            ShelfOverlay::ControlsSettings { .. } | ShelfOverlay::ControlsPort { .. }
            | ShelfOverlay::Hotkeys { .. } =>
                self.draw_controls(out),
        }
    }

    // 400ms hold then the original accelerated 110/85/65/50ms repeat
    // in Slot-owned menus. Android key repeats are filtered at MainActivity.
    fn tick_menu_repeat(&mut self) {
        let Some((key,due,count))=self.menu_held else {return};
        if matches!(self.overlay,ShelfOverlay::None) {
            self.menu_held=None;
            return;
        }
        let now=self.born.elapsed().as_millis() as u64;
        if now<due {return;}
        const GAPS:[u64;4]=[110,85,65,50];
        self.menu_held=Some((key,now+GAPS[count.min(3)],count+1));
        self.menu_repeat_dispatch=true;
        self.handle(Input::Key(key,true));
        self.menu_repeat_dispatch=false;
    }
    fn draw(&mut self, _vsync_frame_ns: i64) {
        if !self.gpu.graphics_ready() { return; }
        dslot_ui::set_cover_flow(self.settings.shelf_view == crate::settings::ShelfView::CoverFlow);
        self.update_menu_palette();
        self.tick_menu_repeat();
        let (dim, sleep) = self.settings.rotate_delays();
        ROTATE_DELAYS.store(u32::from(dim) << 16 | u32::from(sleep)
            | u32::from(self.settings.rotate_shelf_cover == 3) << 30
            | 1 << 31, Ordering::Release);
        self.refresh_system_status();
        self.refresh_slot_copy_face();
        dslot_ui::set_bar_ink(self.accent_bar_ink());
        let missing_mix = self.advance_missing();
        let wallpaper_at = Instant::now();
        // The current wallpaper remains available. Do not spend a CRT/cart
        // transition uploading an unrelated shelf's wallpaper when the
        // active shelf already has its own. Workers retain queued results.
        let cart_transition = self.inserted || self.progress > 0.0;
        let active_wallpaper_ready = self.shelf_wallpaper_ready.get(self.active).copied().unwrap_or(false);
        if !self.poll_wallpaper() && !(cart_transition && active_wallpaper_ready) {
            self.poll_shelf_wallpapers();
        }
        crate::frame_watch::part(crate::frame_watch::PART_WALLPAPER, wallpaper_at.elapsed());
        let before_at = Instant::now();
        let now = Instant::now();
        // After an idle gap (the settled shelf draws at 4 Hz) the first frame
        // advances one display frame, not a 50 ms jump: a scroll that wakes
        // the carousel then starts as smoothly as one that continues.
        let elapsed = (now - self.last).as_secs_f32();
        let dt = if elapsed > 0.1 { 1.0 / 60.0 }
            else { elapsed.min(0.05) };
        self.last = now;
        {
            let goal = if self.lid_covered { 1.0 } else { 0.0 };
            // From rest (the shelf may have been drawing at 4 Hz) the first
            // step is one display frame; after that real time, so a slow
            // frame does not stretch the animation.
            let at_rest = self.lid_t == 0.0 || self.lid_t == 1.0;
            // The lid's first animated frame, timed on Android's uptime, to
            // set against the lid's key and the display's turn (beta43).
            if at_rest && self.lid_t != goal {
                crate::log_info(&format!("Rotate: [{}] lid animation starts ({})",
                    uptime_ms(), if self.lid_covered { "closing" } else { "opening" }));
            }
            let lid_dt = if at_rest { 1.0 / 60.0 } else { elapsed.min(0.1) };
            let step = lid_dt / LID_ANIMATION_S;
            self.lid_t = if goal > self.lid_t { (self.lid_t + step).min(goal) } else { (self.lid_t - step).max(goal) };
        }

        let events: Vec<Input> = INPUT
            .lock()
            .unwrap_or_else(|poison| poison.into_inner())
            .drain(..)
            .collect();
        // Before onPause's Reset among them (jni_exports::EXTERNAL_BEGIN).
        if jni_exports::EXTERNAL_BEGIN.swap(false, Ordering::AcqRel) { self.external_pending = true; }
        for event in events {
            self.handle(event);
        }
        self.publish_menu_keys();
        self.settle_studio_flight();
        self.touch_tick();
        self.shelves_glide();
        self.tick_shelf_grid(dt);
        self.tick_shelf_list(dt);
        let menus_at = Instant::now();
        {
            use crate::frame_watch::{span, SPAN_MENU_CONTROLS, SPAN_MENU_LIBRARY, SPAN_MENU_LOOK, SPAN_MENU_ROMM, SPAN_MENU_STUDIO};
            let at = Instant::now();
            self.prepare_controls();
            span(SPAN_MENU_CONTROLS, at.elapsed());
            let at = Instant::now();
            self.prepare_menu_look();
            span(SPAN_MENU_LOOK, at.elapsed());
            let at = Instant::now();
            self.prepare_cart_studio();
            span(SPAN_MENU_STUDIO, at.elapsed());
            let at = Instant::now();
            self.prepare_cart_library();
            span(SPAN_MENU_LIBRARY, at.elapsed());
            let at = Instant::now();
            self.prepare_romm();
            span(SPAN_MENU_ROMM, at.elapsed());
        }
        crate::frame_watch::span(crate::frame_watch::SPAN_MENUS, menus_at.elapsed());
        // Update full-screen menus and spring-smooth the selection bar.
        // Keep animation entirely in rendering: never delay controller input.
        let (kind, selected, count) = match self.overlay {
            ShelfOverlay::Menu { row } => (1u8, row, MAIN_MENU_ROWS.len()),
            ShelfOverlay::Library { row } => (2u8, row, library_rows().len()),
            ShelfOverlay::SavesStates { row } => (33u8, row, saves_rows().len()),
            ShelfOverlay::Settings { row } => (4u8, row, settings_rows().len()),
            ShelfOverlay::ControlsSettings { .. } | ShelfOverlay::ControlsPort { .. }
            | ShelfOverlay::Hotkeys { .. } =>
                self.controls_cursor().unwrap_or((0, 0, 0)),
            ShelfOverlay::GeneralSettings { row } =>
                (12u8, row, self.general_rows().len()),
            ShelfOverlay::About { row } => (17u8, row, 2usize),
            ShelfOverlay::InterfaceSettings { row } => (10u8, row, interface_rows().0.len()),
            ShelfOverlay::RotateSettings { row } => (18u8, row, ROTATE_ROWS.len()),
            ShelfOverlay::WallpaperSettings { row } => (19u8, row, self.wallpaper_rows().0.len()),
            ShelfOverlay::ThemeSettings { row } => (20u8, row, THEME_ROWS.len()),
            ShelfOverlay::CartStudio => (30u8, 0, 0),
            ShelfOverlay::CartLibrary => (31u8, 0, 0),
            ShelfOverlay::Romm => (32u8, 0, 0),
            _ => (0, 0, 0),
        };
        // A page of more than six rows shows six and slides its list: the
        // bar moves freely inside them, and the list follows it only once it
        // comes within a row of an edge. The bar's place is in the list's
        // own frame, so both glide together.
        let row_top = |engine: &Self| if kind == 17 { about_row_top() }
            else { engine.menu_rows_top(count.min(engine.visible_rows())) };
        if kind != self.menu_seen {
            self.menu_seen = kind;
            self.menu_opened = now;
            self.menu_scroll_top = crate::controls::scroll_follow_in(0, selected, count, self.visible_rows());
            self.menu_scroll_y = self.menu_scroll_top as f32 * QUICK_PITCH;
            if count > 0 {
                self.menu_cursor_y = row_top(self) + selected as f32 * QUICK_PITCH;
            }
        } else if count > 0 {
            self.menu_scroll_top = crate::controls::scroll_follow_in(self.menu_scroll_top, selected, count, self.visible_rows());
            let goal = row_top(self) + selected as f32 * QUICK_PITCH;
            let response = 1.0 - (-dt * 24.0).exp();
            self.menu_cursor_y += (goal - self.menu_cursor_y) * response;
            self.menu_scroll_y += (self.menu_scroll_top as f32 * QUICK_PITCH - self.menu_scroll_y) * response;
        }

        // The low battery sign (#87), read before the shelf is borrowed.
        let mut low_battery = Vec::new();
        self.push_low_battery(&mut low_battery);
        let ms = self.born.elapsed().as_millis() as u64;
        let repeated_letter = if !self.inserted && matches!(self.overlay,ShelfOverlay::None) {
            self.shelves[self.active].tick(ms)
        } else {
            self.shelves[self.active].release_hold();
            false
        };
        if repeated_letter { self.show_selected_letter(); }
        let tick_at = Instant::now();
        self.shelves[self.active].update(dt);
        self.tick_triggers();
        crate::frame_watch::span(crate::frame_watch::SPAN_TICK, tick_at.elapsed());
        crate::frame_watch::span(crate::frame_watch::SPAN_BEFORE, before_at.elapsed());
        let upload_at = Instant::now();
        self.relabel_one();
        self.prepare_visible();
        self.adopt_android_style();
        self.prepare_shelves_grid();
        crate::frame_watch::part(crate::frame_watch::PART_UPLOAD, upload_at.elapsed());
        let selected = self.selected_export();
        let mut shown = SELECTED_CART.lock().unwrap_or_else(|e|e.into_inner());
        if *shown != selected { *shown = selected; }
        drop(shown);
        let title_at = Instant::now();
        self.refresh_selected_title();
        self.prepare_shelf_badge();
        crate::frame_watch::span(crate::frame_watch::SPAN_TITLE, title_at.elapsed());
        let focus_at = Instant::now();
        self.persist_focus_if_idle();
        crate::frame_watch::span(crate::frame_watch::SPAN_FOCUS, focus_at.elapsed());
        let state_at = Instant::now();
        // Resolve the optional transparent material before mutably borrowing
        // the selected rack, otherwise Rust rejects the overlapping borrows.
        let (selected_clear_back, selected_clear_front) = self.clear_layers();
        // L2 + R2: the cart leaving, the ring while held (over the slot).
        let ejecting_stem = self.ejecting_stem().map(str::to_owned);
        let mut trigger_draws = Vec::new();
        self.draw_triggers(&mut trigger_draws);
        // The shelf's own wallpaper, else General's, read before the shelf
        // is borrowed for drawing.
        let wallpaper_none = self.wallpaper_none();
        let wallpaper = self.active_wallpaper();
        // A long press lifts the selected cart; it hides while it flies to or
        // from Cart Studio (Siham 2026-11-17). Read before the shelf's borrow.
        let press_lift = self.press_lift();
        let flight_hides = self.studio_flight_hides_cart();
        // Shelf View's Grid, when it shows: read before the shelf's borrow.
        let grid_look = self.shelf_grid_on().then(|| self.shelf_grid_look(press_lift > 0.0 || flight_hides,
            self.refusal.map_or(0.0, |r| r.offset(ms))));
        // Shelf View's List: its rows, and the slot moved to the cart's side.
        let list_look = self.shelf_list_active().then(|| self.shelf_list_look());
        let list_shift = list_look.as_ref().map_or(0.0, |look| look.layout.shift);
        dslot_ui::set_slot_shift(list_shift);
        // A title too long for a narrow screen scrolls (#119).
        let (title_shift, _) = self.title_scroll();
        let lifted = if self.shelf_list_active() { self.shelf_list_cart_rect() }
            else { self.shelves[self.active].selected_rect() }.map(|(x, y, w, h)| self.lifted([x, y, w, h]));
        let mut studio_return = Vec::new();
        self.draw_studio_return(&mut studio_return);
        // The grey of carts whose card is out (beta39), read before the
        // shelf is borrowed.
        let missing_ink = self.missing_ink();
        crate::frame_watch::span(crate::frame_watch::SPAN_STATE, state_at.elapsed());
        let shelf_at = Instant::now();
        let shelf = &mut self.shelves[self.active];

        // Original Slot: 450ms seating + 280ms hold. Start the original
        // insert clip 97ms before full contact; its embedded lead completes
        // exactly at the seating point. Ejection follows CRT-off + black hold.
        let previous_progress = self.progress;
        self.progress = advance_cart(self.progress, self.inserted, dt);
        if self.inserted && previous_progress < INSERT_SOUND_PROGRESS
            && self.progress >= INSERT_SOUND_PROGRESS
        {
            CART_SFX.lock().unwrap_or_else(|e| e.into_inner()).push_back(CART_INSERT_SFX);
            crate::frame_watch::sound();
        }
        if !self.inserted && self.eject_sound_armed
            && self.progress < previous_progress
            && self.progress <= EJECT_SOUND_PROGRESS {
            self.eject_sound_armed = false;
            CART_SFX.lock().unwrap_or_else(|e| e.into_inner()).push_back(CART_EJECT_SFX);
            crate::frame_watch::sound();
        }
        if previous_progress > 0.0 && self.progress <= 0.0 && !self.inserted {
            crate::frame_watch::cart_out();
        }

        // The shelf's carts in `commands` (the closed RG Rotate shrinks them).
        let mut lid_row = 0..0;
        let mut commands = vec![Draw::Rect {
            x: 0.0,
            y: 0.0,
            w: out_w() as f32,
            h: OUT_H as f32,
            // None: the theme's colour, Dark's grey, OLED's black, Light's
            // and Original's own (Siham 2026-11-14). An image covers it.
            colour: if wallpaper_none {
                menu_style::shelf_ground()
            } else { menu_style::page_ground(menu_style::DARK_SHELF) },
        }];
        // Slot v1.7 carousel ground: None has no wallpaper; personal images
        // receive only their Tint (never a fixed scrim).
        // The shelf's own wallpaper, else General's (Interface > Wallpaper).
        // OLED blackens only the ground: a chosen wallpaper shows as in Dark.
        let tint = wallpaper.map_or(0.0, |(_, tint, _)| tint);
        dslot_ui::draw_ground_tinted(wallpaper.map(|(tex, _, _)| tex), tint, &mut commands);
        if self.progress == 0.0 {
            // Match upstream Refusal: only the shelf carts shake.
            // The physical slot stays fixed; no input delay or layout changes.
            let shake = self.refusal.map_or(0.0, |r| r.offset(ms));
            let row_from = commands.len();
            let hidden = ejecting_stem.as_deref().or_else(|| {
                (press_lift > 0.0 || flight_hides)
                    .then(|| shelf.carts.get(shelf.index).map(|c| c.stem.as_str())).flatten()
            });
            // In colour, then grey over it as the card goes (a crossfade
            // while it changes; one row only otherwise).
            let grey = missing_mix;
            if let Some(look) = list_look.as_ref() {
                // Shelf View's List: the names, and the chosen cart at the
                // slot's side, coming in as it is chosen; grey as the card goes.
                shelf_list::draw_shelf_list(look, 1.0, &mut commands);
                if hidden.is_none() {
                    if let Some((x, y, w, h)) = shelf_list::list_cart_rect(shelf, list_shift) {
                        let arrive = look.arrive;
                        let (x, y) = (x + shake, y + 10.0 * (1.0 - arrive));
                        let a = 0.35 + 0.65 * arrive;
                        if grey < 1.0 { shelf.draw_selected_at(x, y, w, h, a, &mut commands); }
                        if grey > 0.0 {
                            commands.push(Draw::Ink(Some(missing_ink)));
                            shelf.draw_selected_at(x, y, w, h, a * grey, &mut commands);
                            commands.push(Draw::Ink(None));
                        }
                    }
                }
                if let Some([x, y, w, h]) = lifted.filter(|_| press_lift > 0.0 && !flight_hides) {
                    shelf.draw_selected_at(x, y, w, h, 1.0, &mut commands);
                }
            } else if let Some(look) = grid_look.as_ref() {
                // Shelf View's Grid, in colour, then grey over it as the
                // card goes, as the carousel.
                if grey < 1.0 { shelf_grid::draw_shelf_grid(shelf, look, 1.0, &mut commands); }
                if grey > 0.0 {
                    commands.push(Draw::Ink(Some(missing_ink)));
                    shelf_grid::draw_shelf_grid(shelf, look, grey, &mut commands);
                    commands.push(Draw::Ink(None));
                }
            } else if grey < 1.0 {
                shelf.draw_row(hidden, shake, 0.0, 1.0, &mut commands);
                if let Some([x, y, w, h]) = lifted.filter(|_| press_lift > 0.0 && !flight_hides) {
                    shelf.draw_selected_at(x, y, w, h, 1.0, &mut commands);
                }
            }
            if grey > 0.0 && grid_look.is_none() && list_look.is_none() {
                commands.push(Draw::Ink(Some(missing_ink)));
                shelf.draw_row(hidden, shake, 0.0, grey, &mut commands);
                if let Some([x, y, w, h]) = lifted.filter(|_| press_lift > 0.0 && !flight_hides) {
                    shelf.draw_selected_at(x, y, w, h, grey, &mut commands);
                }
                commands.push(Draw::Ink(None));
            }
            lid_row = row_from..commands.len();
            dslot_ui::draw_empty_slot_closed(
                pick_slot_faces(self.slot_faces, self.home_slot_faces, shelf.carts.get(shelf.index)),
                pick_closer(self.slot_faces, self.home_closers, shelf.carts.get(shelf.index)), &mut commands);
            commands.append(&mut trigger_draws);
            // Official v1.7.0 shelf: system (L1/R1) or letter
            // (D-pad Up/Down) uses a 200/1200/800 ms full-opacity name.
            // Game Titles crossfade back in during the last 800ms, and
            // stay visible after the name expires. Plain Left/Right
            // scrolling swaps the title immediately with no name fade.
            let name = if let Some(since) = self.platform_shown_at {
                let elapsed=since.elapsed().as_millis() as u64;
                if platform_name_running(elapsed) {
                    let face=match self.active {
                            RECENTS_RACK=>self.recents_platform_face,
                            FAVORITES_RACK=>self.favorites_platform_face,
                            VIDEO_RACK=>self.video_platform_face,
                            TEST_RACK=>self.test_platform_face,
                            index=>self.platform_faces.get(index).copied()
                                .unwrap_or(self.test_platform_face),
                        };
                    Some((face,elapsed,true))
                } else {
                    self.platform_shown_at=None;
                    None
                }
            } else if let Some(since)=self.letter_shown_at {
                let elapsed=since.elapsed().as_millis() as u64;
                if platform_name_running(elapsed) {
                    Some((self.letter_face,elapsed,false))
                } else {
                    self.letter_shown_at=None;
                    None
                }
            } else {None};
            // The words over a light Theme wallpaper turn dark.
            let shelf_ink = self.shelf_ink();
            if shelf_ink.is_some() { commands.push(Draw::Ink(shelf_ink)); }
            if let Some((face,elapsed,is_platform))=name {
                let alpha=slot_name_alpha(elapsed);
                if alpha>0.0 {
                    if is_platform {draw_platform_name(face,alpha,&mut commands);}
                    else {draw_slot_name(face,alpha,&mut commands);}
                }
            }
            // HOLD TO DELETE takes the title's place while L2 + R2 are held.
            // The grid always names its chosen cart.
            if (self.settings.show_titles || grid_look.is_some()) && list_look.is_none()
                && self.triggers.hold.is_none() && self.triggers.ejecting.is_none() {
                let alpha=name.map_or(1.0,|(_,elapsed,_)|slot_title_alpha(elapsed));
                dslot_ui::draw_slot_title_scrolled(self.selected_title_face,alpha,title_shift,&mut commands);
            }
            if shelf_ink.is_some() { commands.push(Draw::Ink(None)); }
            // The chosen game's RetroAchievements badge comes and goes as its title.
            let badge_from = commands.len();
            self.draw_shelf_badge(name.map_or(1.0,|(_,elapsed,_)|slot_title_alpha(elapsed)), grid_look.as_ref(), &mut commands);
            // On the list it sits over the moved slot, under its cart.
            if list_shift != 0.0 { shelf_list::shift_draws(&mut commands[badge_from..], list_shift); }
            commands.append(&mut studio_return);
        } else {
            let cart = &shelf.carts[shelf.index];
            // On the list the cart goes straight down from its side into the
            // moved slot, the names staying, a little dimmed.
            let (rest, scale) = if let Some(look) = list_look.as_ref() {
                shelf_list::draw_shelf_list(look, 1.0 - 0.35 * self.progress.clamp(0.0, 1.0), &mut commands);
                shelf_list::list_cart_at(shelf, list_shift)
            } else {
                // Identical 450ms recede/return as upstream slot. v1.7.
                // Use the existing seat progress; never alter the ROM or game timing.
                shelf.draw_row(Some(cart.stem.as_str()), 0.0, self.progress, 1.0, &mut commands);
                shelf.selected_at()
            };
            SlotChrome {
                cart,
                face: shelf.face(shelf.index),
                rest,
                scale,
                seat: self.progress,
                alert: None,
                dim: 0.0,
                screen: 0.0,
                game: false,
                over: true,
                slot_faces: pick_slot_faces(self.slot_faces, self.home_slot_faces, Some(cart)),
            }
            .draw_with_closer(&mut commands,selected_clear_back,selected_clear_front,
                pick_closer(self.slot_faces, self.home_closers, Some(cart)),
                !self.inserted && self.progress > 0.0);
        }
        // The onboarding keycap belongs to Slot's own rendering lifecycle,
        // never the Android overlay. No hint is drawn behind an open menu.
        if self.progress == 0.0 && matches!(self.overlay, ShelfOverlay::None) {
            let library_shown = self.shelves.iter().any(|s| !s.carts.is_empty());
            if status_has_bar(self.shelf_status) && library_shown {
                // Refresh Library: the scan shows top right, by the labels'
                // (Android's task rail), never over the carts.
            } else if status_has_bar(self.shelf_status) {
                self.draw_first_scan(&mut commands);
            } else if self.shelf_status > 0 {
                let (tex, w, h) = self.shelf_status_faces[usize::from(self.shelf_status)];
                commands.push(Draw::Tex {
                    x: (out_w() as f32 - w as f32) / 2.0,
                    // Keep status text below the Android corner indicators.
                    y: 74.0,
                    w: w as f32, h: h as f32,
                    tex, alpha: 1.0,
                });
                {
                    // Exactly the upstream Slot SELECT keycap; menus hide both
                    // messages and keycaps rather than leaving Android overlays.
                    let (tex,w)=if self.shelf_status==2 {
                        self.shelf_no_games_hint
                    } else {
                        self.shelf_status_start
                    };
                    commands.push(Draw::Tex {
                        x: (out_w() as f32 - w as f32) / 2.0,
                        y: 110.0,
                        w: w as f32, h: HINT_H as f32,
                        tex, alpha: 1.0,
                    });
                    if self.shelf_status==2 {
                        let (tex,w)=self.onboarding_note;
                        commands.push(Draw::Tex {
                            x: (out_w() as f32 - w as f32) / 2.0,
                            y: 140.0,
                            w: w as f32, h: HINT_H as f32,
                            tex, alpha: 0.76,
                        });
                    }
                }
            } else if self.shelves.iter().all(|s| s.carts.is_empty()) {
                let (tex, w) = self.first_run_hint;
                // Shrunk just enough to fit a square screen (Siham 2026-11-09).
                let k = ((out_w() as f32 - 24.0) / w.max(1) as f32).min(1.0);
                let (w, h) = (w as f32 * k, HINT_H as f32 * k);
                commands.push(Draw::Tex {
                    x: (out_w() as f32 - w) / 2.0,
                    y: 34.0 + (HINT_H as f32 - h) / 2.0,
                    w,
                    h,
                    tex, alpha: 1.0,
                });
                let (tex,w)=self.onboarding_note;
                commands.push(Draw::Tex {
                    x: (out_w() as f32 - w as f32) / 2.0,
                    y: 64.0,
                    w: w as f32, h: HINT_H as f32,
                    tex, alpha: 0.76,
                });
            }
        }
        crate::frame_watch::span(crate::frame_watch::SPAN_SHELF, shelf_at.elapsed());
        let overlay_at = Instant::now();
        self.draw_overlay(&mut commands);
        crate::frame_watch::span(crate::frame_watch::SPAN_OVERLAY, overlay_at.elapsed());
        let chrome_at = Instant::now();
        self.draw_menu_task_pill(&mut commands);
        let lid = self.lid_t > 0.0;
        if lid { self.push_lid_shelf(&mut commands, lid_row); }
        // Keep the upper indicators on the identical visibility lifecycle
        // as Slot's footer: only on an idle, menu-free cartridge carousel.
        // A first run shows its sentence alone: no clock, battery or icons
        // until the first scan starts (Siham 2026-11-09).
        let first_run = self.shelf_status == 0 && self.shelves.iter().all(|s| s.carts.is_empty());
        // Not over the shelves page: its tiles take the screen (3.0.1-beta12).
        let chrome = self.progress == 0.0 && matches!(self.overlay, ShelfOverlay::None) && !first_run;
        let mut indicator_flags = 0;
        if chrome {
            indicator_flags |= 1; // show upper indicators
            if self.settings.show_wifi { indicator_flags |= 2; }
            if self.settings.show_bluetooth { indicator_flags |= 4; }
            if self.settings.show_integrations { indicator_flags |= 8; }
            let light=self.settings.appearance==crate::settings::Appearance::Light;
            if light { indicator_flags |= 16; } // theme ink for Android Wi-Fi/task glyphs
            // Settings > Status Bar: where the icons and the clock go. On
            // the same line they share it, the icons on the left.
            let near_square = near_square_panel();
            let clock_top = self.settings.clock_on_top || near_square;
            let icons_bottom = self.settings.icons_on_bottom && !near_square;
            let icons = self.settings.show_wifi || self.settings.show_bluetooth
                || self.settings.show_integrations;
            let grouped = icons && clock_top != icons_bottom;
            if icons_bottom { indicator_flags |= 32; }
            if grouped { indicator_flags |= 64; }
            if self.settings.apps_running_only { indicator_flags |= 128; }
            // Each line is inked for what is behind it, the icons as the
            // clock and battery: on the console bar, the bar's own ink; at
            // the top, black on a light wallpaper, white on a dark one.
            let top_dark = self.top_line_dark_ink();
            let line_dark = |bottom: bool| if bottom { self.footer_dark_ink() } else { top_dark };
            if line_dark(icons_bottom) { indicator_flags |= 256; }
            let dark_ink = line_dark(!clock_top);
            if dark_ink != self.footer_inked_dark { self.recolour_footer_text_to(dark_ink); }
            let (clock_w, battery_w) = if lid {
                // The closed Rotate grows them in their corners; the Black
                // cover hides them, the clocks show their own, and over a
                // cover the ink is white.
                if self.settings.rotate_shelf_cover < 3 {
                    let ink_dark = dark_ink && self.settings.rotate_shelf_cover == 0;
                    self.push_lid_status(ink_dark, 1.0, &mut commands);
                }
                (0.0, 0.0)
            } else {
                dslot_ui::draw_status_clock(clock_top,
                    self.battery, self.battery_face,
                    Some(if dark_ink {self.bolt_light_texture} else {self.bolt_texture}),
                    self.clock_face, dslot_ui::footer_ink(dark_ink), &mut commands)
            };
            // The task pill (beta39), by the battery: Android's icons go
            // before it.
            let battery_w = if lid { battery_w } else {
                let icons_top = icons && !icons_bottom;
                battery_w + self.draw_shelf_task_pill(clock_top, icons_top, battery_w, top_dark, &mut commands)
            };
            // Sharing the line, the icons sit after the clock and before the
            // battery: Android places them from these widths (8 bits each).
            if grouped {
                indicator_flags |= (clock_w.round().clamp(0.0, 255.0) as i32) << 10;
                indicator_flags |= (battery_w.round().clamp(0.0, 255.0) as i32) << 18;
            }
        }
        SHELF_INDICATOR_FLAGS.store(indicator_flags, Ordering::Release);
        crate::frame_watch::span(crate::frame_watch::SPAN_CHROME, chrome_at.elapsed());
        let gpu_at = Instant::now();
        self.gpu.fit(self.size);
        self.gpu.begin_frame();
        self.gpu.draw_list(&commands);
        self.gpu.end_frame(self.size);
        crate::frame_watch::part(crate::frame_watch::PART_GPU, gpu_at.elapsed());
        // Idle throttle is an output-only pacing hint; never change upstream
        // animation timings, input handling, or cartridge prefetch priorities.
        let quiet = !self.inserted
            && !self.awaiting_game && !self.external_pending
            && self.progress <= 0.0
            && matches!(self.overlay, ShelfOverlay::None)
            && !status_has_bar(self.shelf_status) // scan and download progress stay animated
            && self.last_cart_navigation.elapsed() >= Duration::from_millis(3200)
            && self.menu_opened.elapsed() >= Duration::from_millis(1200)
            && !self.shelves[self.active].is_scrolling()
            // The delete hold and the eject animate with no key held down
            // anew: dozing there made them stutter (Siham 2026-11-10).
            && self.triggers.hold.is_none() && self.triggers.ejecting.is_none()
            // The RG Rotate's cover animation (clock and battery growing).
            && self.lid_t == if self.lid_covered { 1.0 } else { 0.0 }
            // A long title scrolling its passes (#119).
            && !self.title_scroll().1
            && self.missing_mix == if ROMS_MISSING.load(Ordering::Acquire) { 1.0 } else { 0.0 }
            && self.cart_render.is_idle();
        CAROUSEL_QUIET.store(quiet, Ordering::Release);
    }
}

/// Room kept free each side of a legend.
const LEGEND_MARGIN: f32 = 8.0;

/// How wide a legend is drawn, as centred_hints lays it out.
fn legend_width(hints: &[(dslot_gfx::TexId, u32)]) -> f32 {
    hints.iter().map(|&(_, w)| w.saturating_sub(HINT_EDGE) as f32).sum::<f32>()
        + LEGEND_GAP * hints.len().saturating_sub(1) as f32
}

/// A legend too wide for the screen: true, and a hint the user can do
/// without should go (Siham 2026-11-09).
fn legend_too_wide(hints: &[(dslot_gfx::TexId, u32)]) -> bool {
    legend_width(hints) > out_w() as f32 - 2.0 * LEGEND_MARGIN
}

/// A library refresh may never terminate an inserted or pending game.
fn may_apply_library_update(inserted: bool, awaiting: bool) -> bool {
    !inserted && !awaiting
}

/// A clean install has three shelves but zero cartridges. Never enqueue
/// nonexistent artwork for the first draw (or after clearing the library).
fn selected_prefetch_entry(shelves: &[Shelf], active: usize) -> Option<(usize, usize)> {
    let shelf = shelves.get(active)?;
    shelf.carts.get(shelf.index).map(|_| (active, shelf.index))
}

/// Restart on the exact platform + cart when possible; if a hidden/removed
/// Recents or Favorites rack no longer contains it, recover the source cart.
fn restore_saved_focus(shelves:&mut [Shelf], focus:&crate::selection::Focus)->Option<usize> {
    let candidate=shelves.get(focus.rack).and_then(|shelf|
        shelf.carts.iter().position(|cart|cart.rom.to_string_lossy()==focus.uri.as_str()));
    if let Some(index)=candidate {
        shelves[focus.rack].select(index);
        return Some(focus.rack);
    }
    for rack in (0..Platform::ALL.len()).chain(std::iter::once(VIDEO_RACK)) {
        if let Some(index)=shelves.get(rack).and_then(|shelf|
            shelf.carts.iter().position(|cart|cart.rom.to_string_lossy()==focus.uri.as_str())) {
            shelves[rack].select(index);
            return Some(rack);
        }
    }
    None
}

/// A rebuilt carousel (launch, update, scan) opens on the GBA shelf rather
/// than GBA Video behind it, when the GBA shelf has carts (Siham 2026-11-10).
pub(super) fn gba_before_video(shelves: &[Shelf], active: usize) -> usize {
    if active == VIDEO_RACK && shelves.first().is_some_and(|s| !s.carts.is_empty()) { 0 } else { active }
}

/// Preserve stable ROM identity and platform on a Cart Studio shelf rebuild.
/// Missing/removed games safely fall back to the first available cartridge.
fn restore_shelf_focus(shelves: &mut [Shelf], active: usize, uris: &[Option<PathBuf>]) -> usize {
    for (shelf, wanted) in shelves.iter_mut().zip(uris.iter()) {
        if let Some(path) = wanted {
            if let Some(index) = shelf.carts.iter().position(|cart| cart.rom == *path) {
                shelf.select(index);
            }
        }
    }
    if shelves.get(active).is_some_and(|shelf| !shelf.carts.is_empty()) {
        active
    } else {
        next_nonempty_shelf(shelves, active.min(shelves.len().saturating_sub(1)), 1)
    }
}

fn platform_name_running(elapsed_ms: u64) -> bool {
    elapsed_ms < 200 + 1200 + 800
}

/// Official upstream v1.7 name / title animation is full opacity (1.0).
/// Hide titles until 1400ms, then crossfade during the 800ms fade-out.
fn slot_title_alpha(elapsed_ms: u64) -> f32 {
    if elapsed_ms < 1400 { return 0.0; }
    (1.0 - slot_name_alpha(elapsed_ms)).clamp(0.0, 1.0)
}

fn slot_name_alpha(elapsed_ms: u64) -> f32 {
    let level = if elapsed_ms < 200 {
        elapsed_ms as f32 / 200.0
    } else if elapsed_ms < 1400 {
        1.0
    } else {
        (1.0 - (elapsed_ms - 1400) as f32 / 800.0).max(0.0)
    };
    dslot_ui::ease(level)
}

/// Native About rows share one cursor. The third status line never receives focus.
/// The About sticker on screen (x, y, w, h): the canvas' width at most,
/// never above its own size (720 on the KONKR's 3:2, 480 on the RG Rotate).
fn about_sticker_box() -> (f32, f32, f32, f32) {
    let width = out_w() as f32;
    let sticker_w = about_sticker_width() as f32;
    let scale = ((width - 24.0) / sticker_w).min(1.0);
    let (w, h) = (sticker_w * scale, STICKER_H as f32 * scale);
    ((width - w) / 2.0, 30.0, w, h)
}

/// The About sticker's own width: the screen's, less its margins, from
/// dslot_ui::STICKER_MIN_W to STICKER_W. A handheld's label is printed that
/// wide rather than shrunk (the KONKR's keeps its 660).
fn about_sticker_width() -> u32 {
    if is_konkr() { return STICKER_W; }
    (out_w().saturating_sub(24)).clamp(dslot_ui::STICKER_MIN_W, STICKER_W)
}
/// The About rows start just under the sticker: where they always were on a
/// full-size sticker, higher as it shrinks (Siham 2026-11-15).
fn about_row_top() -> f32 {
    let (_, y, _, h) = about_sticker_box();
    (y + h + 14.0).min(270.0)
}

/// The KONKR keeps its own logos; every other handheld gets slot.'s
/// wordmark and its own name (Siham, 2026-11-04).
fn about_sticker(fields: &StickerFields) -> dslot_ui::UndoFace {
    if is_konkr() {
        sticker_face_konkr(fields)
    } else {
        let (name, model) = DEVICE_NAME.lock().unwrap_or_else(|e| e.into_inner()).clone();
        dslot_ui::sticker_face_handheld_w(fields, &name, &model, about_sticker_width())
    }
}

/// A verified downloaded release (READY=5) remains eligible for installation.
fn about_primary_action(status: u8) -> i32 {
    if matches!(status, 1 | 5) { 21 } else { 19 }
}

/// Physical D-pad UP and DOWN must move the selection in opposite
/// directions, including wraparound; never leak navigation to libretro.
/// Rows that L1 / R1 skip in a list menu: one screen (Siham 2026-11-15).
const MENU_PAGE_ROWS: usize = 6;

fn move_menu_row(row: usize, key: i32, count: usize, repeating: bool) -> usize {
    if count == 0 { return 0; }
    // L1 / R1: a screen up / down, stopping at the first and last rows (a
    // short page goes straight to them).
    match key {
        102 => return row.min(count - 1).saturating_sub(MENU_PAGE_ROWS),
        103 => return (row + MENU_PAGE_ROWS).min(count - 1),
        _ => {}
    }
    if repeating {
        return match key {
            19 => row.saturating_sub(1),
            20 => (row + 1).min(count - 1),
            _ => row.min(count - 1),
        };
    }
    match key {
        19 => (row + count - 1) % count,
        20 => (row + 1) % count,
        _ => row % count,
    }
}

fn settings_row_top(rows: usize) -> f32 {
    ((OUT_H as f32 - QUICK_PITCH * rows as f32) / 2.0).round()
}

/// Same easing timeline for the shelf and CRT-composited exit frames.
/// Separating progress from rendering makes the animation durations testable.
fn advance_cart(progress: f32, inserted: bool, dt: f32) -> f32 {
    if inserted {
        (progress + dt / SEATED_AT).min(1.0)
    } else {
        (progress - dt / EJECT_S).max(0.0)
    }
}

/// Return the current shelf if it is the only populated one, and never
/// select an empty GB/GBC/GBA shelf. Safe even if all libraries are empty.
fn next_nonempty_shelf(shelves: &[Shelf], current: usize, delta: i32) -> usize {
    let mut counts: Vec<usize> = shelves.iter().map(|s| s.carts.len()).collect();
    // GBA Video sits behind the GBA shelf: never a stop of its own, the
    // GBA's place one even when only GBA Video has carts.
    let current = if current == VIDEO_RACK { 0 } else { current };
    if let Some(video) = counts.get_mut(VIDEO_RACK).map(std::mem::take) {
        if let Some(gba) = counts.first_mut() { *gba += video; }
    }
    crate::library::next_populated(current, delta, &counts)
}

/// The slot bar a cart goes into: its console's own for NES, Famicom, Super
/// Nintendo and Mega Drive carts. Custom theme colours keep the drawn bar
/// for every system.
/// The GBA's bar in `home_slot`'s order.
const GBA_SLOT: usize = 6;

/// A picture the cold renderer needs from its first frame, made off the GL
/// thread (beta41): the slot bars in both themes, every console's bars in
/// the three bar themes, the GB and GBC bezels, the carts' shadows. In
/// upload order.
enum StartJob { Band(&'static [u8]), Shadow(Option<GbShell>), HomeShadow(dslot_ui::HomeMould) }

/// A StartJob's result, ready for the GPU.
enum StartPicture { Texture(Vec<u8>, u32, u32), Face(dslot_ui::CartFace) }

impl StartJob {
    fn all() -> Vec<StartJob> {
        use dslot_ui::bitmaps::{home_slot_png, slot_bar_png};
        let mut jobs = Vec::new();
        for light in [false, true] {
            let (back, front) = slot_bar_png(light);
            jobs.extend([StartJob::Band(back), StartJob::Band(front)]);
        }
        for theme in 0..3 {
            for family in 0..dslot_ui::bitmaps::CONSOLE_SLOTS {
                let (back, front) = home_slot_png(family, theme);
                jobs.extend([StartJob::Band(back), StartJob::Band(front)]);
            }
        }
        jobs.extend([StartJob::Shadow(None), StartJob::Shadow(Some(GbShell::Notched)),
            StartJob::Shadow(Some(GbShell::Rounded))]);
        jobs.extend(dslot_ui::HomeMould::ALL.map(StartJob::HomeShadow));
        jobs
    }

    fn make(&self) -> StartPicture {
        match *self {
            StartJob::Band(png) => {
                let (rgba, w, h) = dslot_ui::native_png(
                    png, dslot_ui::bitmaps::SLOT_W, dslot_ui::bitmaps::SLOT_H);
                let wide = (w as f32 * out_w() as f32 / dslot_ui::bitmaps::SLOT_W as f32)
                    .round() as u32;
                StartPicture::Texture(dslot_ui::refit_band(&rgba, w, h, wide), wide, h)
            }
            StartJob::Shadow(None) => StartPicture::Face(cart_shadow()),
            StartJob::Shadow(Some(shell)) => StartPicture::Face(gb_cart_shadow(shell)),
            StartJob::HomeShadow(mould) => StartPicture::Face(dslot_ui::home_cart_shadow(mould)),
        }
    }
}

impl StartJob {
    /// Its cache name: what it is drawn from and at what size. Only the
    /// pictures decoded from a PNG are kept (the shadows are quick).
    fn cache_key(&self, scale: f32) -> Option<String> {
        // The shadows are drawn by code, not from a PNG: kept per build (the
        // CI's commit), so a changed shadow is never read from an old cache.
        let build = option_env!("GITHUB_SHA").unwrap_or("dev");
        let shadow = match *self {
            StartJob::Shadow(shell) => format!("shadow {shell:?} {build}"),
            StartJob::HomeShadow(mould) => format!("home shadow {mould:?} {build}"),
            _ => String::new(),
        };
        let (png, what): (&[u8], &str) = match *self {
            StartJob::Band(png) => (png, "band"),
            StartJob::Shadow(_) | StartJob::HomeShadow(_) => (&[], shadow.as_str()),
        };
        if build == "dev" && png.is_empty() { return None; }
        let mut input = format!("slot-start-v1:{what}:{}:{}:", scale.to_bits(), out_w()).into_bytes();
        input.extend_from_slice(png);
        let hash = ring::digest::digest(&ring::digest::SHA256, &input);
        Some(hash.as_ref().iter().map(|b| format!("{b:02x}")).collect())
    }

    /// From the cache when drawn there before at this size (beta42: the
    /// KONKR spent 2.2 s on these on every start), else made and kept.
    fn make_cached(&self, cache: Option<&crate::cart_disk_cache::DiskCache>, scale: f32) -> StartPicture {
        let key = cache.and(self.cache_key(scale));
        let face_kind = matches!(self, StartJob::Shadow(_) | StartJob::HomeShadow(_));
        if let (Some(cache), Some(key)) = (cache, key.as_deref()) {
            if let Some(face) = cache.read(key) {
                return if face_kind { StartPicture::Face(face) }
                    else { StartPicture::Texture(face.rgba, face.w, face.h) };
            }
        }
        let picture = self.make();
        if let (Some(cache), Some(key)) = (cache, key.as_deref()) {
            let _ = match &picture {
                StartPicture::Texture(rgba, w, h) =>
                    cache.write(key, &dslot_ui::CartFace { rgba: rgba.clone(), w: *w, h: *h }),
                StartPicture::Face(face) => cache.write(key, face),
            };
        }
        picture
    }
}

/// Makes StartJob::all() on up to four threads; joined once GL is up.
fn start_pixels() -> std::thread::JoinHandle<Vec<StartPicture>> {
    let scale = dslot_ui::density::scale();
    let cache = PATHS.lock().unwrap_or_else(|e| e.into_inner()).as_ref()
        .map(|(root, _)| crate::cart_disk_cache::DiskCache::at(root.join("Cache").join("start-pictures")));
    std::thread::spawn(move || {
        let cache = cache.as_ref();
        let jobs = StartJob::all();
        let n = std::thread::available_parallelism().map_or(2, |n| n.get()).clamp(1, 4);
        let mut out: Vec<Option<StartPicture>> = (0..jobs.len()).map(|_| None).collect();
        std::thread::scope(|scope| {
            let workers: Vec<_> = (0..n).map(|k| {
                let jobs = &jobs;
                scope.spawn(move || dslot_ui::density::with_scale(scale, || {
                    jobs.iter().enumerate().skip(k).step_by(n)
                        .map(|(i, job)| (i, job.make_cached(cache, scale))).collect::<Vec<_>>()
                }))
            }).collect();
            for worker in workers {
                for (i, picture) in worker.join().expect("a start picture worker") { out[i] = Some(picture); }
            }
        });
        out.into_iter().map(|p| p.expect("every start picture made")).collect()
    })
}

fn pick_slot_faces(
    faces: Option<(dslot_gfx::TexId, dslot_gfx::TexId)>,
    home: [(dslot_gfx::TexId, dslot_gfx::TexId); dslot_ui::bitmaps::CONSOLE_SLOTS],
    cart: Option<&dslot_store::Cart>,
) -> Option<(dslot_gfx::TexId, dslot_gfx::TexId)> {
    faces?;
    // No cart yet (a fresh install): the GBA's bar, in the chosen theme
    // (Siham 2026-11-09). The old plain bar is no longer shown.
    Some(home[cart.map_or(GBA_SLOT, dslot_ui::bitmaps::console_slot_family)])
}

/// What closes the slot a cart goes into: the NES flap, the Super Nintendo's
/// flaps, the Mega Drive's doors, the Famicom's open slot. None for the GBA /
/// Game Boy bar and for custom theme colours.
fn pick_closer(
    faces: Option<(dslot_gfx::TexId, dslot_gfx::TexId)>,
    closers: [Option<dslot_ui::SlotCloser>; 4],
    cart: Option<&dslot_store::Cart>,
) -> Option<dslot_ui::SlotCloser> {
    faces?;
    closers.get(cart.and_then(dslot_ui::bitmaps::home_slot_family)?).copied().flatten()
}

#[cfg(test)]
mod ui_feedback_tests;
#[cfg(test)]
mod settings_pages_tests;
#[cfg(all(test, target_os = "linux"))]
mod select_menu_tests;
#[cfg(all(test, target_os = "linux"))]
mod shelf_grid_tests;
#[cfg(all(test, target_os = "linux"))]
mod accent_bar_tests;
#[cfg(all(test, target_os = "linux"))]
mod glass_look_tests;

mod jni_exports;
mod controls_ui;
mod menu_look;
mod cart_studio;
mod cart_library;
mod romm;
mod carousel_delete;
mod touch;
mod shelves_grid;
mod profile_page;
mod community_page;
mod shelf_badge;
mod shelf_grid;
mod shelf_list;
use carousel_delete::VIDEO_RACK;
#[cfg(all(test, target_os = "linux"))]

/// Every row of every Settings and game menu shows its value, on every
/// screen shape and for every choice the row cycles through. A key missing
/// from setting_face would draw a blank value (the NES/SNES/MD Shader row,
/// 2026-11-04, after the Default Core rows on 2026-11-02).
#[cfg(test)]
mod texture_pool_tests {
    use super::cyclic_distance;

    #[test]
    fn the_first_carts_left_neighbour_is_the_last_cart() {
        assert_eq!(cyclic_distance(0, 9, 10), 1);
        assert_eq!(cyclic_distance(9, 0, 10), 1);
        assert_eq!(cyclic_distance(0, 5, 10), 5);
        assert_eq!(cyclic_distance(3, 4, 10), 1);
        assert_eq!(cyclic_distance(0, 0, 1), 0);
        assert_eq!(cyclic_distance(0, 0, 0), 0);
    }
}

#[cfg(test)]
mod settings_value_tests {
    use super::*;

    /// Every key a shelf menu page lists, with the page it is on.
    fn menu_keys() -> Vec<(String, usize)> {
        let mut keys = Vec::new();
        for key in INTERFACE_KEYS.into_iter().chain(16..=20)
            // 85 is Android's "Lock the screen" right, not a setting.
            .chain(ROTATE_KEYS.into_iter().filter(|&key| key != 85)) {
            keys.push(("Interface / Status Bar / Handheld".into(), key));
        }
        assert_eq!(INTERFACE_ROWS.len(), INTERFACE_KEYS.len());
        assert_eq!(ROTATE_ROWS.len(), ROTATE_KEYS.len());
        keys
    }

    fn face(settings: &Settings, key: usize) -> Option<usize> {
        setting_face(key, settings)
    }

    #[test]
    fn interface_shelves_reads_scroll_grid_or_off() {
        let mut s = Settings::default();
        let name = |s: &Settings| SETTING_VALUE_NAMES[face(s, SHELVES_LAYOUT_KEY).unwrap()];
        // A new install starts on the carousel.
        assert_eq!(name(&s), "CAROUSEL");
        s.shelves_row = false;
        assert_eq!(name(&s), "SCROLL");
        s.shelves_grid = true;
        assert_eq!(name(&s), "GRID");
        s.shelves_grid = false;
        s.shelves_row = true;
        assert_eq!(name(&s), "CAROUSEL");
        s.shelves_row = false;
        s.shelves_off = true;
        assert_eq!(name(&s), "OFF");
        let old: Settings = serde_json::from_str(r#"{"shelves_grid":true}"#).unwrap();
        assert!(old.shelves_grid && !old.shelves_off && !old.shelves_row);
    }

    #[test]
    fn every_settings_row_shows_its_value() {
        for (menu, key) in menu_keys() {
            let mut settings = Settings::default();
            let mut seen = std::collections::BTreeSet::new();
            // Walk every choice the row offers, both ways.
            for step in 0..40 {
                let value = face(&settings, key).unwrap_or_else(||
                    panic!("{menu}: key {key} shows no value"));
                assert!(value < SETTING_VALUE_NAMES.len(),
                    "{menu}: key {key} points at value {value}, past the names");
                seen.insert(value);
                settings.change(key, step < 20);
            }
            // General (16-20) changes through cycle_general_row, not
            // Settings::change.
            assert!((16..=20).contains(&key) || seen.len() > 1,
                "{menu}: key {key} never changes its value");
        }
        assert_eq!(SETTING_VALUE_NAMES[ROTATE_VALUES], "INSERTED CART");
    }
}

#[cfg(all(test, target_os = "linux"))]
mod library_update_tests {
    use super::*;

    fn entries(names: &[&str]) -> Vec<RomEntry> {
        let json: Vec<String> = names.iter().map(|n| format!(
            r#"{{"title":"{n}","platform":"GBA","uri":"content://roms/{n}.gba","code":"A{n}E"}}"#)).collect();
        serde_json::from_str(&format!("[{}]", json.join(","))).unwrap()
    }

    #[test]
    fn new_roms_join_the_shelves_in_place_and_the_same_roms_rebuild() {
        // The same ROMs with another title: everything is built again.
        let renamed = |names: &[&str], title: &str| {
            let mut list = entries(names);
            list[0].title = title.into();
            list
        };
        let _surface = dslot_gfx::TestEgl::new();
        let mut engine = Engine::new(1, Some(&entries(&["AA", "CC"]))).unwrap();
        let gba = Platform::Gba as usize;
        assert_eq!(engine.shelves[gba].carts.len(), 2);
        engine.shelves[gba].select(1);
        assert!(engine.update_library(2, Some(&entries(&["AA", "BB", "CC"]))));
        assert_eq!(engine.library_version, 2);
        let stems: Vec<&str> = engine.shelves[gba].carts.iter().map(|c| c.stem.as_str()).collect();
        assert_eq!(stems.len(), 3);
        assert_eq!(engine.shelves[gba].carts[engine.shelves[gba].index].rom,
                   PathBuf::from("content://roms/CC.gba"), "the selected cart stays selected");
        assert!(engine.update_library(3, Some(&entries(&["CC", "BB", "AA"]))),
                "the very same carts sent again: nothing to rebuild");
        assert_eq!(engine.library_version, 3);
        assert!(!engine.update_library(4, Some(&renamed(&["CC", "BB", "AA"], "Other"))),
                "the same ROMs with another title build everything again");
    }
}

#[cfg(test)]
mod audio_and_refresh_parity_tests {
    use super::*;

    #[test]
    fn audio_values_preserve_rotate_value_offsets() {
        assert_eq!(MENU_TEXT[176], "Audio Filter");
        assert_eq!(SETTING_VALUE_NAMES[AUDIO_OPTION_VALUES], "RF");
        assert_eq!(SETTING_VALUE_NAMES[AUDIO_OPTION_VALUES + 1], "Soft");
        assert_eq!(SETTING_VALUE_NAMES[AUDIO_OPTION_VALUES + 2], "MAME");
        assert_eq!(SETTING_VALUE_NAMES[AUDIO_OPTION_VALUES + 3], "Nuked");
        assert_eq!(SETTING_VALUE_NAMES[AUDIO_OPTION_VALUES + 4], "Analog");
        assert_eq!(SETTING_VALUE_NAMES[ROTATE_VALUES], "INSERTED CART");
    }

}
