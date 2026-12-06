//! Tells consoles.rs whether the Switch's photo is in the tree yet: the
//! Console photos workflow commits it (tools/console-photos), and until
//! then the Switch shows its controller picture like any system without one.
fn main() {
    let photo = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../assets/consoles/photos/SWITCH.webp");
    println!("cargo::rustc-check-cfg=cfg(switch_photo)");
    println!("cargo::rerun-if-changed=build.rs");
    println!("cargo::rerun-if-changed={}", photo.display());
    if photo.is_file() { println!("cargo::rustc-cfg=switch_photo"); }
}
