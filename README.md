<p align="center"><img src="assets/branding/d-slot-icon-art.png" alt="D-Slot" width="220"></p>

# D-Slot

**A cartridge-shelf game launcher for Android handhelds, built on [slot. for Android](https://github.com/Baggio94/slot-for-android).**

Your games are cartridges on a shelf, with their real labels, as in slot. D-Slot keeps that heart and turns it into a full frontend: every system plays in **your own emulators**, dual-screen handhelds get a second screen full of art, info and guides, and your library comes from your folders, RomM, ScreenScraper and ES-DE.

**[Download the latest D-Slot](https://github.com/Dmussi/d-slot/releases/latest)** — it installs beside the official slot., and updates itself from this page's releases.

## What D-Slot adds

- **Your emulators, per system and per game.** *Library › Emulators* sends each system to RetroArch (with your own `retroarch.cfg`, shaders, overlays, hotkeys and synced saves, and the core you pick) or a standalone app: melonDS, MelonDualDS, DraStic, Pizza Boy, Azahar, Borked3DS, Citra MMJ, DuckStation, M64Plus FZ, Mupen64Plus AE, PPSSPP, Flycast, Redream, Dolphin, Dolphin MMJR. **START** on a game opens *Game Options*. Choose *Launch With* to override its emulator or core, or manage the disc, play status, collections, screenshots and artwork. D-Slot carries no cores of its own, like ES-DE.
- **Nintendo DS and 3DS shelves**, with their own game cards, slots and wallpapers, and **PlayStation, Nintendo 64, PSP, Dreamcast and GameCube shelves**: discs with the game's cover printed on them, the Nintendo 64's cartridge and the UMD, made for D-Slot. Disc games are found in their ES-DE folders (`psx`, `n64`, `psp`, `dreamcast`, `gc`).
- **The second screen** (AYN Thor, Retroid Pocket Dual, any Android with a second display): swipe between the selected game's label, box art, screenshot, title screen, logo and game info, and a **Guide** page that keeps a GameFAQs or Neoseeker walkthrough beside the game while you play, offline too.
- **ScreenScraper sign-in** with your own account, for labels, art and info.
- **ES-DE media.** Point it at your ES-DE folder and its scraped labels (`physicalmedia`), covers, screenshots, marquees and `gamelist.xml` info are used first.
- **Get Apps.** *Library › Get Apps* installs and updates emulators and other apps from inside D-Slot, like [Obtainium](https://github.com/ImranR98/Obtainium): it reads Obtainium JSON lists, the [Obtainium Emulation Pack](https://github.com/RJNY/Obtainium-Emulation-Pack) by default, and finds each app's newest APK on GitHub, Codeberg, F-Droid, IzzyOnDroid or its download page.
- **Consoles on the shelves page**: each system's console or controller picture.
- **Over-the-air updates** from this repository's releases.

Everything else is slot.'s: the cartridge shelf and its animations, Cart Studio, themes and wallpapers, RomM, the slot. folder and Syncthing-friendly saves. slot.'s built-in emulation (its cores, game menu, screen options, save states, RetroAchievements, multiplayer and cheats) is not part of D-Slot: your emulators do all of that.

## Setting up

1. Install the APK from [Releases](https://github.com/Dmussi/d-slot/releases/latest).
2. Choose your ROM folder (on internal storage or an SD card, so emulators can open the games).
3. *Library › Saves & States*: point them at your synced RetroArch folders if you use Syncthing.
4. *Library › Get Apps*: install the emulators you need.
5. In *Library › Emulators*, use left and right or tap a system to change its default. Choose *Get Apps* for missing emulators. Download RetroArch cores in RetroArch.
6. In *Settings › Artwork*, choose your sources and select **Scrape Missing Artwork**. ScreenScraper sign-in and an ES-DE folder are optional.

### Artwork without an account

The second screen fetches missing images and details as you browse. Use **Scrape Missing Artwork** for a library pass, including on single-screen devices. **Wi-Fi Only** restricts online artwork downloads. Large libraries can take time and storage. Back stops the media pass. The usual cartridge label queue runs independently.

- Choose a preferred region, info language and media types. Coverage varies by game and system. Public image lookups send the requested title or disc ID to the artwork host. Catalogs are downloaded per system and matched locally.
- Open **Review Unmatched Games** for games without cached pictures. Press START on a game and choose **Scrape This Game** to correct a match. Without ScreenScraper, enter the release name and region used by Libretro.
- **Missing Labels › Use Covers** prepares substitutes during a library pass. Custom and authentic labels take priority. Switch back to handwriting and restart to refresh cached cartridges.
- Wii and GameCube covers and details use a six-character disc ID in the filename, such as `[GMSE01]`, or the header of supported disc images.

### Installing from Get Apps

Choose a trusted project and press **Download**. D-Slot checks the APK package and compares signatures for updates. Android may ask you to allow installs from D-Slot and confirms the installation. If a source only tracks releases or has no compatible standalone APK, **Open Release Page** remains available. Split packages and ZIP bundles require the publisher's own instructions.

## Building

Every push to `retroarch-launch` builds a signed ARM64 APK and publishes it as a release (`.github/workflows/fork-apk.yml`). The workflow needs the `FORK_KEYSTORE_BASE64`, `FORK_KEYSTORE_PASSWORD` and `FORK_KEY_ALIAS` secrets for a stable signature, and optionally `SCREENSCRAPER_DEV_ID`, `SCREENSCRAPER_DEV_PASSWORD` and `SCREENSCRAPER_SOFTNAME`.

## Credits

- **[slot. for Android](https://github.com/Baggio94/slot-for-android)** by Baggio94, the port D-Slot is built on, and **[slot.](https://slot-cfw.fyi/)**, the original it ports. D-Slot is unofficial and not affiliated with either.
- Console pictures on the shelves page: the **[Aura](https://github.com/Siddy212/aura-es-de)** ES-DE theme by Siddy212, artwork largely by fagnerpc (CC BY-NC-SA; see `assets/consoles/CREDITS.md`).
- Get Apps reads **[Obtainium](https://github.com/ImranR98/Obtainium)**'s list format; its default list is RJNY's **[Obtainium Emulation Pack](https://github.com/RJNY/Obtainium-Emulation-Pack)**.
- The second screen's console photos are **Evan Amos**'s photographs from Wikimedia Commons, which he released into the public domain (`assets/consoles/photos/PHOTOS.md`).
- Emulator launch rules follow **[Argosy](https://github.com/rommapp/argosy-launcher)** and ES-DE.
- Game artwork and metadata come from ScreenScraper, local ES-DE media, [Libretro Thumbnails](https://github.com/libretro-thumbnails/libretro-thumbnails), [Libretro Database](https://github.com/libretro/libretro-database), [GameTDB](https://www.gametdb.com/) and [Niema Moshiri’s GameDB](https://github.com/niemasd/GameDB). GameDB’s per-system repositories credit their original data contributors, including No-Intro and Redump. See the Sources sections linked from the GameDB index.

D-Slot is free software under the GPL-3.0, like slot. for Android. Console names and logos belong to their makers.

## Notice

D-Slot is derived from [slot. for Android](https://github.com/Baggio94/slot-for-android) and, like it, is licensed under the [GPL-3.0](LICENSE). On 6 December 2026 D-Slot's copy of slot.'s built-in emulation (its emulator cores and everything that ran games inside the app) was removed, and its internal code names were changed from slot. to D-Slot. All original copyright notices, the licence and the credits are kept.

---

The original slot. for Android README follows, for everything D-Slot inherits. Its parts about playing games inside slot. (cores, the game menu, shaders, save states, RetroAchievements, multiplayer, cheats, Splore) describe slot., not D-Slot.

<p align="center"><img src=".github/resources/slot-for-android-hero.png" alt="slot. for Android on an Anbernic RG Rotate, a KONKR Pocket Advance, a Retroid Pocket Classic and a KONKR Pocket Block" width="100%"></p>

# slot. for Android

**A cartridge-first playshell for Android handhelds.**

An unofficial Android port of [slot.](https://slot-cfw.fyi/#hero). Your games appear as cartridges on a shelf: pick one, insert it and play.

**[Download the latest version](https://github.com/Baggio94/slot-for-android/releases/latest)** · **[Read the Wiki](https://github.com/Baggio94/slot-for-android/wiki)**

## Why I made this port

When I watched [Russ from Retro Game Corps showcase slot.](https://www.youtube.com/watch?v=vndbnpH0QoE&t=1167s), I thought it would be perfect for the KONKR Pocket Advance, a handheld I mostly use for Game Boy Advance games.

The round button on top of the KONKR fits slot. naturally: press it to insert a cartridge, hold it while playing to eject it. It feels close to handling a real cartridge.

The port has since grown to other Android handhelds and more systems. The goal stays the same as the original: less time in menus, more time playing.

## Highlights

- **Cartridges first.** Your library is a shelf of cartridges with their real labels, insertion and ejection animations and sounds.
- **15 systems.** Game Boy, Game Boy Color, Game Boy Advance, NES, Super Nintendo, Mega Drive, Master System, Game Gear, Neo Geo Pocket/Color, WonderSwan/Color, Atari Lynx, Pokémon mini, Neo Geo, PC Engine/TurboGrafx-16 and PICO-8 (played by fake-08, or by your own copy of PICO-8), with multiple emulation cores where available.
- **PokéDaisy.** A core for Pokémon games and ROM hacks on Game Boy, Game Boy Color and Game Boy Advance, with its companion, HUD, minimap and palettes, sharing its save with mGBA.
- **Any screen shape.** The interface adapts to square, 4:3, 3:2 and widescreen handhelds at their native resolution.
- **Cart Studio.** Change a cartridge's label, shell colour, finish and shape, right on the handheld.
- **Themes.** Dark, OLED, Light and Original, with a wallpaper for each shelf.
- **Screen options.** LCD and CRT shaders, overlays, colour correction, Frame Blending and LCD effects, per system or per game.
- **Your slot. on every handheld.** The slot. folder carries your saves, states, labels, favorites and settings from one handheld to another, on an SD card or in a synced folder.
- **RetroArch & Syncthing compatibility.** Use your existing RetroArch save and save state folders to keep your progress in sync with slot.
- **RetroAchievements.** Online or offline, with achievements synced when you reconnect.
- **Multiplayer.** Link Cable, Wireless Adapter and two-player netplay, on the same Wi-Fi or over the Internet.
- **RomM.** Download games and supported BIOS files, and sync saves and save states with your own RomM server.
- **Cheats.** RetroArch's cheat database is built in, with support for your own custom cheats.

## Getting Started

1. Download the APK from [Releases](https://github.com/Baggio94/slot-for-android/releases/latest) and install it on your Android handheld (Android 12 or later).
2. Open slot., press **START → Library → Choose ROM Folder**, and select your games folder.
3. Pick a cartridge, insert it, and play!

For supported formats, BIOS files, controls, updates, and optional features, see the [Getting Started guide](https://github.com/Baggio94/slot-for-android/wiki/Getting-Started).

For PICO-8, place your Raspberry Pi build (`pico-8_*_raspi.zip`) in your BIOS folder and refresh your library to unlock the Splore cartridge. Games you add to your favorites in Splore will automatically appear on your PICO-8 shelf.

## Essential Controls

The KONKR's round top button is the **slot. cap**. On a Retroid Pocket, it's the round centre key. On the Anbernic RG Rotate, it's the middle button.

| Button | Action |
|---|---|
| slot. cap or **A** | Insert a cartridge |
| Hold the slot. cap or **A** (on the shelf) | Start the game fresh, without its save state |
| Tap the slot. cap or **SELECT + X** | Open the game menu |
| Hold the slot. cap or **SELECT + START** | Save and eject |
| **SELECT + Y** | Screen menu |
| **SELECT** (on the shelf) | Main menu |
| **B** (on the shelf) | Open Shelves, to jump to another system |

On a touchscreen, swipe through your cartridges, tap or pull down the middle cart to insert it, push it up to select a core, or hold a cartridge to open Cart Studio.

All shortcuts can be customized in **SELECT → Settings → Controls → Hotkeys**.

## Documentation

The [slot. for Android Wiki](https://github.com/Baggio94/slot-for-android/wiki) covers everything from installation to advanced emulation settings.

**Getting started:** [Installation & Setup](https://github.com/Baggio94/slot-for-android/wiki/Getting-Started) · [Controls & Hotkeys](https://github.com/Baggio94/slot-for-android/wiki/Controls-and-Hotkeys) · [Cores & Saves](https://github.com/Baggio94/slot-for-android/wiki/Cores-and-Saves)

**Customization:** [Settings](https://github.com/Baggio94/slot-for-android/wiki/Settings) · [Screen, Shaders & Effects](https://github.com/Baggio94/slot-for-android/wiki/Screen-Shaders-and-Effects) · [Cart Studio](https://github.com/Baggio94/slot-for-android/wiki/Cart-Studio)

**Features:** [RomM](https://github.com/Baggio94/slot-for-android/wiki/RomM) · [slot. Folder](https://github.com/Baggio94/slot-for-android/wiki/slot.-Folder) · [RetroAchievements](https://github.com/Baggio94/slot-for-android/wiki/RetroAchievements) · [Multiplayer](https://github.com/Baggio94/slot-for-android/wiki/Multiplayer)

**Handhelds:** [KONKR Pocket Advance](https://github.com/Baggio94/slot-for-android/wiki/KONKR-Pocket-Advance) · [Retroid Pocket Classic](https://github.com/Baggio94/slot-for-android/wiki/Retroid-Pocket-Classic) · [RG Rotate](https://github.com/Baggio94/slot-for-android/wiki/RG-Rotate)

## Credits & License

Thanks to **[Brandon Kowalski](https://github.com/BrandonKowalski/slot)**, creator of the original [slot.](https://slot-cfw.fyi/), **[Markus](https://github.com/MarkusMaribu)** for its artwork, and to the authors of the emulation cores, shaders, overlays and tools slot. for Android uses.

The Stripes wallpaper follows the Pocket Light, Medium and Dark wallpapers of **[Siddy212](https://github.com/Siddy212)**'s [Canvas theme for ES-DE](https://github.com/Siddy212/canvas-es-de) (CC BY-NC-SA); D-Slot draws its own copy of their design, with their colours.

The full list of contributors and third-party acknowledgements is available on the [Credits](https://github.com/Baggio94/slot-for-android/wiki/Credits) page.

This is an unofficial community port, not affiliated with or endorsed by the original Slot developers or any handheld manufacturer. The Slot-derived source code is distributed under the [GNU GPL-3.0](LICENSE). Third-party components keep their own licenses, listed in [licenses](licenses).
