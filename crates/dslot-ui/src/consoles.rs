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
    fn every_system_has_its_console() {
        for platform in Platform::ALL {
            for light in [false, true] {
                let face = console_face(platform, light).expect("decodes");
                assert!(face.w > 100 && face.h > 100, "{platform:?}");
            }
        }
    }
}
