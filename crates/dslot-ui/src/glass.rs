//! Liquid glass for the menus (Diego 2026-12-18): the wallpaper blurred
//! far past Wallpaper Options' Blur, for a page to show through, and a
//! glass panel to lay over it: a faint fill, a sheen from the top and a
//! bright hairline edge, as light catching glass.

/// The wallpaper at an eighth of its size, softened: the GPU's linear
/// filter stretches it back smoothly, and a page's glass needs no detail.
pub fn glass_backdrop(rgba: &[u8], w: u32, h: u32) -> Option<(Vec<u8>, u32, u32)> {
    let (w, h) = (w as usize, h as usize);
    if w < 8 || h < 8 || rgba.len() < w * h * 4 { return None; }
    const STEP: usize = 8;
    let (gw, gh) = (w / STEP, h / STEP);
    let mut out = vec![0u8; gw * gh * 4];
    for gy in 0..gh {
        for gx in 0..gw {
            let mut sum = [0u32; 4];
            for y in gy * STEP..(gy + 1) * STEP {
                let row = y * w * 4;
                for x in gx * STEP..(gx + 1) * STEP {
                    let at = row + x * 4;
                    for c in 0..4 { sum[c] += rgba[at + c] as u32; }
                }
            }
            let at = (gy * gw + gx) * 4;
            for c in 0..4 { out[at + c] = (sum[c] / (STEP * STEP) as u32) as u8; }
            // The backdrop is always opaque.
            out[at + 3] = 255;
        }
    }
    crate::mosaic::soften(&mut out, gw, gh, 2);
    Some((out, gw as u32, gh as u32))
}

/// The glass panel over a whole `w` x `h` screen, `inset` in from its
/// edges with corners of `radius` (all in panel pixels). Outside it is
/// clear. White throughout: the page's tint below gives it its colour.
pub fn glass_panel(w: u32, h: u32, inset: f32, radius: f32, edge: f32) -> Vec<u8> {
    let (wf, hf) = (w as f32, h as f32);
    let (x0, y0, x1, y1) = (inset, inset, wf - inset, hf - inset);
    let r = radius.min((x1 - x0) / 2.0).min((y1 - y0) / 2.0).max(1.0);
    let mut out = vec![0u8; (w * h * 4) as usize];
    for y in 0..h {
        let py = y as f32 + 0.5;
        // The sheen: brightest at the top, gone a third of the way down.
        let sheen = (1.0 - (py - y0) / ((y1 - y0) * 0.34)).clamp(0.0, 1.0);
        for x in 0..w {
            let px = x as f32 + 0.5;
            // Signed distance to the rounded rectangle, negative inside.
            let qx = (x0 + r - px).max(px - (x1 - r)).max(0.0);
            let qy = (y0 + r - py).max(py - (y1 - r)).max(0.0);
            let inner = (x0 + r - px).max(px - (x1 - r)).max((y0 + r - py).max(py - (y1 - r))).min(0.0);
            let d = (qx * qx + qy * qy).sqrt() + inner - r;
            let cover = (0.5 - d).clamp(0.0, 1.0);
            if cover <= 0.0 { continue; }
            let rim = (1.0 - (d + edge).abs() / edge.max(0.5)).clamp(0.0, 1.0);
            let a = (0.06 + 0.12 * sheen * sheen + 0.34 * rim).min(1.0) * cover;
            let at = ((y * w + x) * 4) as usize;
            out[at..at + 4].copy_from_slice(&[255, 255, 255, (a * 255.0).round() as u8]);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn backdrop_is_an_eighth_and_opaque() {
        let rgba = vec![128u8; 64 * 48 * 4];
        let (out, w, h) = glass_backdrop(&rgba, 64, 48).unwrap();
        assert_eq!((w, h), (8, 6));
        assert!(out.chunks(4).all(|p| p[3] == 255));
        assert!(glass_backdrop(&rgba, 4, 4).is_none());
    }

    #[test]
    fn panel_is_clear_outside_bright_at_the_edge() {
        let (w, h) = (200, 120);
        let px = glass_panel(w, h, 10.0, 20.0, 1.5);
        let alpha = |x: u32, y: u32| px[((y * w + x) * 4 + 3) as usize];
        assert_eq!(alpha(2, 60), 0, "outside the inset");
        assert_eq!(alpha(12, 12), 0, "outside the round corner");
        assert!(alpha(11, 60) > alpha(100, 100), "the edge outshines the middle");
        assert!(alpha(100, 20) > alpha(100, 100), "the sheen fades downwards");
    }
}
