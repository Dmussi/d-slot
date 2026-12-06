//! The shelves page's console pictures (Dmussi fork): each system's
//! console or controller, from the Aura ES-DE theme (assets/consoles,
//! CREDITS.md there).

use dslot_store::Platform;

/// The PNG of a system's console, by its shelf: none for a system the
/// theme has no picture of here, whose shelf shows its carts instead.
pub fn console_png(platform: Platform) -> Option<&'static [u8]> {
    Some(match platform {
        Platform::Gba => include_bytes!("../../../assets/consoles/GBA.png"),
        Platform::Gb => include_bytes!("../../../assets/consoles/GB.png"),
        Platform::Gbc => include_bytes!("../../../assets/consoles/GBC.png"),
        Platform::Nes => include_bytes!("../../../assets/consoles/NES.png"),
        Platform::Snes => include_bytes!("../../../assets/consoles/SNES.png"),
        Platform::Md => include_bytes!("../../../assets/consoles/MD.png"),
        Platform::Sms => include_bytes!("../../../assets/consoles/SMS.png"),
        Platform::Gg => include_bytes!("../../../assets/consoles/GG.png"),
        Platform::Ngp => include_bytes!("../../../assets/consoles/NGP.png"),
        Platform::Ws => include_bytes!("../../../assets/consoles/WS.png"),
        Platform::Lynx => include_bytes!("../../../assets/consoles/LYNX.png"),
        Platform::Pokemini => include_bytes!("../../../assets/consoles/POKEMINI.png"),
        Platform::Pico8 => include_bytes!("../../../assets/consoles/PICO8.png"),
        Platform::NeoGeo => include_bytes!("../../../assets/consoles/NEOGEO.png"),
        Platform::Pce => include_bytes!("../../../assets/consoles/PCE.png"),
        Platform::Nds => include_bytes!("../../../assets/consoles/NDS.png"),
        Platform::N3ds => include_bytes!("../../../assets/consoles/N3DS.png"),
        // D-Slot's later systems (tools/consoles/make.py).
        Platform::Psx => include_bytes!("../../../assets/consoles/PSX.png"),
        Platform::N64 => include_bytes!("../../../assets/consoles/N64.png"),
        Platform::Psp => include_bytes!("../../../assets/consoles/PSP.png"),
        Platform::Dc => include_bytes!("../../../assets/consoles/DC.png"),
        Platform::Gc => include_bytes!("../../../assets/consoles/GC.png"),
        Platform::Switch => include_bytes!("../../../assets/consoles/SWITCH.png"),
        Platform::Ps2 => include_bytes!("../../../assets/consoles/PS2.png"),
        Platform::Wii => include_bytes!("../../../assets/consoles/WII.png"),
    })
}

/// The same picture with its name and year in dark ink, for light grounds
/// (made from the white-lettered one; see CREDITS.md).
pub fn console_ink_png(platform: Platform) -> Option<&'static [u8]> {
    Some(match platform {
        Platform::Gba => include_bytes!("../../../assets/consoles/GBA_ink.png"),
        Platform::Gb => include_bytes!("../../../assets/consoles/GB_ink.png"),
        Platform::Gbc => include_bytes!("../../../assets/consoles/GBC_ink.png"),
        Platform::Nes => include_bytes!("../../../assets/consoles/NES_ink.png"),
        Platform::Snes => include_bytes!("../../../assets/consoles/SNES_ink.png"),
        Platform::Md => include_bytes!("../../../assets/consoles/MD_ink.png"),
        Platform::Sms => include_bytes!("../../../assets/consoles/SMS_ink.png"),
        Platform::Gg => include_bytes!("../../../assets/consoles/GG_ink.png"),
        Platform::Ngp => include_bytes!("../../../assets/consoles/NGP_ink.png"),
        Platform::Ws => include_bytes!("../../../assets/consoles/WS_ink.png"),
        Platform::Lynx => include_bytes!("../../../assets/consoles/LYNX_ink.png"),
        Platform::Pokemini => include_bytes!("../../../assets/consoles/POKEMINI_ink.png"),
        Platform::Pico8 => include_bytes!("../../../assets/consoles/PICO8_ink.png"),
        Platform::NeoGeo => include_bytes!("../../../assets/consoles/NEOGEO_ink.png"),
        Platform::Pce => include_bytes!("../../../assets/consoles/PCE_ink.png"),
        Platform::Nds => include_bytes!("../../../assets/consoles/NDS_ink.png"),
        Platform::N3ds => include_bytes!("../../../assets/consoles/N3DS_ink.png"),
        Platform::Psx => include_bytes!("../../../assets/consoles/PSX_ink.png"),
        Platform::N64 => include_bytes!("../../../assets/consoles/N64_ink.png"),
        Platform::Psp => include_bytes!("../../../assets/consoles/PSP_ink.png"),
        Platform::Dc => include_bytes!("../../../assets/consoles/DC_ink.png"),
        Platform::Gc => include_bytes!("../../../assets/consoles/GC_ink.png"),
        Platform::Switch => include_bytes!("../../../assets/consoles/SWITCH_ink.png"),
        Platform::Ps2 => include_bytes!("../../../assets/consoles/PS2_ink.png"),
        Platform::Wii => include_bytes!("../../../assets/consoles/WII_ink.png"),
    })
}

/// A photo of the console itself (WebP), for the second screen's system
/// page: Evan Amos's public-domain photographs (assets/consoles/photos,
/// PHOTOS.md there; tools/console-photos). None for a system without one,
/// which shows its controller picture instead.
pub fn console_photo(platform: Platform) -> Option<&'static [u8]> {
    Some(match platform {
        Platform::Gba => include_bytes!("../../../assets/consoles/photos/GBA.webp"),
        Platform::Gb => include_bytes!("../../../assets/consoles/photos/GB.webp"),
        Platform::Gbc => include_bytes!("../../../assets/consoles/photos/GBC.webp"),
        Platform::Nes => include_bytes!("../../../assets/consoles/photos/NES.webp"),
        Platform::Snes => include_bytes!("../../../assets/consoles/photos/SNES.webp"),
        Platform::Md => include_bytes!("../../../assets/consoles/photos/MD.webp"),
        Platform::Sms => include_bytes!("../../../assets/consoles/photos/SMS.webp"),
        Platform::Gg => include_bytes!("../../../assets/consoles/photos/GG.webp"),
        Platform::Ngp => include_bytes!("../../../assets/consoles/photos/NGP.webp"),
        Platform::Ws => include_bytes!("../../../assets/consoles/photos/WS.webp"),
        Platform::Lynx => include_bytes!("../../../assets/consoles/photos/LYNX.webp"),
        Platform::NeoGeo => include_bytes!("../../../assets/consoles/photos/NEOGEO.webp"),
        Platform::Pce => include_bytes!("../../../assets/consoles/photos/PCE.webp"),
        Platform::Nds => include_bytes!("../../../assets/consoles/photos/NDS.webp"),
        Platform::N3ds => include_bytes!("../../../assets/consoles/photos/N3DS.webp"),
        Platform::Psx => include_bytes!("../../../assets/consoles/photos/PSX.webp"),
        Platform::N64 => include_bytes!("../../../assets/consoles/photos/N64.webp"),
        Platform::Psp => include_bytes!("../../../assets/consoles/photos/PSP.webp"),
        Platform::Dc => include_bytes!("../../../assets/consoles/photos/DC.webp"),
        Platform::Gc => include_bytes!("../../../assets/consoles/photos/GC.webp"),
        // The Switch's once the Console photos workflow has fetched it
        // (build.rs looks for the file).
        #[cfg(switch_photo)]
        Platform::Switch => include_bytes!("../../../assets/consoles/photos/SWITCH.webp"),
        #[cfg(not(switch_photo))]
        Platform::Switch => return None,
        Platform::Pokemini | Platform::Pico8 | Platform::Ps2 | Platform::Wii => return None,
    })
}

/// A system's console, decoded: (rgba, width, height).
pub fn console_face(platform: Platform, light_ground: bool) -> Option<crate::UndoFace> {
    let png = if light_ground { console_ink_png(platform) } else { console_png(platform) }?;
    let (rgba, w, h) = crate::art::decode_png_bytes(png)?;
    Some(crate::UndoFace { rgba, w, h })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn console_photos_are_webp() {
        let with = Platform::ALL.into_iter().filter_map(console_photo).inspect(|photo| {
            assert!(photo.len() > 1000 && &photo[..4] == b"RIFF" && &photo[8..12] == b"WEBP");
        }).count();
        // All but the Pokemon mini, PICO-8, the PlayStation 2 and the Wii,
        // which have none yet, and the Switch until its photo is fetched.
        assert_eq!(with, Platform::ALL.len() - 5 + usize::from(cfg!(switch_photo)));
    }

    #[test]
    fn every_system_has_its_console() {
        for platform in Platform::ALL {
            for light in [false, true] {
                let face = console_face(platform, light).expect("decodes");
                assert!(face.w > 100 && face.h > 100, "{platform:?}");
            }
        }
    }
}
