//! JNI entry points called by MainActivity, plus the EGL recovery test fixture.
use super::*;

/// The same page and selected-row colours for Android-owned forms and Apps.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeMenuPalette(
    _env: *mut c_void, _activity: *mut c_void,
) -> jni::sys::jlong {
    let rgb = |c: [u8; 3]| (u64::from(c[0]) << 16) | (u64::from(c[1]) << 8) | u64::from(c[2]);
    ((rgb(menu_style::menu_ground_rgb()) << 24) | rgb(menu_style::pill_rgb())) as i64
}

/// The menus' dark text in Light and Original (RGB), or -1 for white.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeMenuDarkInk(
    _env: *mut c_void, _activity: *mut c_void,
) -> jni::sys::jint {
    menu_style::palette().and_then(|p| p.ink)
        .map_or(-1, |c| (i32::from(c[0]) << 16) | (i32::from(c[1]) << 8) | i32::from(c[2]))
}

// The primitive JNI ABI is sufficient for this stage; no Java objects are touched.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSurfaceCreated(
    _env: *mut c_void,
    _activity: *mut c_void,
) -> u8 {
    ENGINE.with(|holder| {
        let started = Instant::now();
        FIRST_FRAME_SINCE.store(uptime_ms(), Ordering::Release);
        LIBRARY_UPDATE_SAFE.store(false, Ordering::Release);
        if let Some(engine) = holder.borrow_mut().as_mut() {
            // GLSurfaceView calls this on its existing owner thread after EGL
            // context recreation. Do not reload settings.
            let result = engine.gpu.restore_after_context_loss(&AndroidSurface { size: engine.size });
            if let Err(error) = result {
                crate::log_warn(&format!("graphics recovery failed; session retained: {error}"));
                return 0;
            }
            engine.last = Instant::now();
            crate::log_info(&format!(
                "Graphics recovered in {}ms; retained UI pixels={} bytes",
                started.elapsed().as_millis(), engine.gpu.recovery_bytes()));
            return 1;
        }
        CAROUSEL_QUIET.store(false, Ordering::Release);
        *SELECTED_CART.lock().unwrap_or_else(|e|e.into_inner()) = None;
        let (version, snapshot) = {
            let state = LIBRARY.lock().unwrap_or_else(|err| err.into_inner());
            (state.version, state.entries.clone())
        };
        match Engine::new(version, snapshot.as_deref()) {
            Ok(engine) => {
                *holder.borrow_mut() = Some(engine);
                LIBRARY_UPDATE_SAFE.store(true, Ordering::Release);
                crate::log_info(&format!(
                    "Cold renderer ready in {}ms", started.elapsed().as_millis()));
                1
            }
            Err(error) => {
                crate::log_warn(&format!("OpenGL renderer initialization failed: {error}"));
                0
            }
        }
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativePresentationResume(
    _env: *mut c_void, _activity: *mut c_void,
) {
    ENGINE.with(|holder| {
        if let Some(engine) = holder.borrow_mut().as_mut() {
            engine.last = Instant::now();
        }
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSurfaceChanged(
    _env: *mut c_void,
    _activity: *mut c_void,
    width: i32,
    height: i32,
) {
    ENGINE.with(|holder| {
        if let Some(engine) = holder.borrow_mut().as_mut() {
            engine.size = (width.max(1) as u32, height.max(1) as u32);
        }
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativePollCartLabelUri(
    env: JNIEnv<'_>, _this: JObject<'_>,
) -> jstring {
    let uri = LABEL_PICK_REQUEST.lock().unwrap_or_else(|e| e.into_inner()).take();
    uri.and_then(|s| env.new_string(s).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeWallpaperTarget(
    env: JNIEnv<'_>, _this: JObject<'_>,
) -> jstring {
    let target = WALLPAPER_TARGET.lock().unwrap_or_else(|e| e.into_inner()).clone();
    target.and_then(|s| env.new_string(s).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// Cart Studio's pictures for the cart it edits: the real label PNG and the
/// logo PNG, either null when Android found none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeStudioArt(
    mut env: JNIEnv<'_>, _this: JObject<'_>, uri: JString<'_>,
    real: jni::objects::JByteArray<'_>, logo: jni::objects::JByteArray<'_>, kind: jint, name: JString<'_>,
) {
    let Ok(uri) = env.get_string(&uri).map(|s| s.to_string_lossy().into_owned()) else { return };
    let name = env.get_string(&name).map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
    let mut bytes = |array: &jni::objects::JByteArray<'_>| -> Option<Vec<u8>> {
        if array.is_null() { return None; }
        env.convert_byte_array(array).ok().filter(|b| b.len() <= 16 * 1024 * 1024)
    };
    let real = bytes(&real);
    let logo = bytes(&logo);
    INPUT.lock().unwrap_or_else(|e| e.into_inner())
        .push_back(Input::StudioArt { uri, real, logo, kind, name });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeReloadCartLabel(
    mut env: JNIEnv<'_>, _this: JObject<'_>, uri: JString<'_>,
) {
    if let Ok(uri) = env.get_string(&uri) {
        INPUT.lock().unwrap_or_else(|e| e.into_inner())
            .push_back(Input::ReloadCartLabel {
                uri: uri.to_string_lossy().into_owned()
            });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeReloadVisualAssets(
    _env: *mut c_void,
    _activity: *mut c_void,
) {
    INPUT.lock().unwrap_or_else(|e| e.into_inner()).push_back(Input::ReloadVisuals);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeDrawFrame(
    _env: JNIEnv<'_>,
    _activity: JObject<'_>,
    vsync_frame_ns: jni::sys::jlong,
) {
    let frame_at = Instant::now();
    ENGINE.with(|holder| {
        // Even a direct JNI draw must not advance or save while recovery failed.
        if holder.borrow().as_ref().is_some_and(|e| !e.gpu.graphics_ready()) { return; }
        let safe = holder.borrow().as_ref().is_some_and(|e|
            may_apply_library_update(e.inserted, e.awaiting_game)
                // Library > RomM's page waits: a rebuild of an empty shelf
                // would close it under the player (ROM folder chosen there).
                && !matches!(e.overlay, ShelfOverlay::Romm));
        LIBRARY_UPDATE_SAFE.store(safe, Ordering::Release);
        let current = holder.borrow().as_ref().map(|engine| engine.library_version);
        // The slot. folder brought settings, favourites or labels in: the
        // shelf is built again from them (DSlotFolder.kt, 2.5).
        let reload = safe && current.is_some() && RELOAD_ALL.swap(false, Ordering::AcqRel);
        let updated = {
            let state = LIBRARY.lock().unwrap_or_else(|err| err.into_inner());
            if safe && current.is_some_and(|version| version != state.version || reload) {
                Some((state.version, state.entries.clone()))
            } else {
                None
            }
        };
        if let Some((version, snapshot)) = updated {
            crate::frame_watch::did(crate::frame_watch::WORK_LIBRARY);
            // Preserve each system's selected URI before the Library update
            // destroys the old shelf. Cart Studio changes artwork, not focus.
            // On cold Android launch, the engine may be created before the
            // cached SAF library arrives. Do not overwrite the restored
            // on-disk U2 shelf position with that empty placeholder engine.
            let selected_uris = holder.borrow().as_ref()
                .filter(|engine|engine.shelves.iter().any(|s|!s.carts.is_empty()))
                .map(|engine| (
                    engine.active,
                    engine.shelves.iter().map(|shelf|
                        shelf.carts.get(shelf.index).map(|cart| cart.rom.clone())
                    ).collect::<Vec<_>>(),
                ));
            // Other ROMs: the shelves take them in place, their faces kept.
            let library_page = holder.borrow().as_ref().and_then(|engine| {
                matches!(engine.overlay, ShelfOverlay::Library { .. } | ShelfOverlay::SavesStates { .. }
                    | ShelfOverlay::Menu { .. })
                    .then_some((engine.overlay, engine.external_pending))
            });
            let in_place = !reload && holder.borrow_mut().as_mut()
                // An empty list on the cold start's placeholder: nothing to
                // show, so nothing to rebuild (5 s: 2.4.1-beta16 log).
                .is_some_and(|engine| (engine.has_library || engine.shelves.iter().any(|s| !s.carts.is_empty())
                        || snapshot.as_deref().is_some_and(|games| games.is_empty()))
                    && engine.update_library(version, snapshot.as_deref()));
            if !in_place {
                // Destruct old GL resources on the GL thread before recreating them.
                let size = holder.borrow().as_ref().map(|engine| engine.size).unwrap_or_else(panel_size);
                *holder.borrow_mut() = None;
                match Engine::new(version, snapshot.as_deref()) {
                    Ok(mut engine) => {
                        engine.size = size;
                        if let Some((overlay, pending)) = library_page {
                            engine.overlay = overlay;
                            engine.external_pending = pending;
                        }
                        if let Some((active, uris)) = selected_uris {
                            let active = restore_shelf_focus(&mut engine.shelves, active, &uris);
                            engine.active = super::gba_before_video(&engine.shelves, active);
                        }
                        *holder.borrow_mut() = Some(engine);
                    }
                    Err(error) => crate::log_warn(&format!("could not reload library: {error}")),
                }
            }
        }
        if let Some(engine) = holder.borrow_mut().as_mut() {
            // Collections.kt saved collections.json: 2 shows the rack too.
            match COLLECTIONS_CHANGED.swap(0, Ordering::AcqRel) {
                0 => {}
                changed => engine.rebuild_collection(changed == 2),
            }
            engine.draw(vsync_frame_ns);
            let moment = crate::frame_watch::Moment {
                playing: false,
                scrolling: engine.shelves.get(engine.active).is_some_and(|s| s.is_scrolling()),
                menu: !matches!(engine.overlay, ShelfOverlay::None),
                inserting: engine.inserted,
                ejecting: !engine.inserted && engine.progress > 0.0,
            };
            crate::frame_watch::frame(frame_at.elapsed(), moment);
            let now = uptime_ms();
            let since = FIRST_FRAME_SINCE.swap(0, Ordering::AcqRel);
            if since != 0 {
                crate::log_info(&format!(
                    "[{now}] first frame {} ms after the surface came", now - since));
            }
            let last = LAST_FRAME_AT.swap(now, Ordering::AcqRel);
            if last != 0 && now - last > 1_500 {
                crate::log_info(&format!(
                    "[{now}] a frame again after {} ms without any", now - last));
            }
        }
        let now_safe = holder.borrow().as_ref().is_some_and(|e|
            may_apply_library_update(e.inserted, e.awaiting_game)
                // Library > RomM's page waits: a rebuild of an empty shelf
                // would close it under the player (ROM folder chosen there).
                && !matches!(e.overlay, ShelfOverlay::Romm));
        LIBRARY_UPDATE_SAFE.store(now_safe, Ordering::Release);
    });
}

/// The UI only stages library updates while the renderer is idle; the
/// renderer itself independently enforces that invariant before rebuilding.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeCanRefreshLibrary(
    _env: *mut c_void, _activity: *mut c_void,
) -> jboolean {
    if LIBRARY_UPDATE_SAFE.load(Ordering::Acquire) { 1 } else { 0 }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeKey(
    _env: *mut c_void,
    _activity: *mut c_void,
    key: i32,
    pressed: u8,
) {
    INPUT
        .lock()
        .unwrap_or_else(|poison| poison.into_inner())
        .push_back(Input::Key(key, pressed != 0));
}

/// Kotlin reports a compact, predefined library status. The renderer alone
/// owns the typography and START keycap; no Android TextView is overlaid.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetShelfStatus(
    _env: *mut c_void, _activity: *mut c_void, status: i32,
) {
    let safe = if (0..SHELF_STATUS_TEXT.len() as i32).contains(&status) {
        status as u8
    } else { 0 };
    INPUT.lock().unwrap_or_else(|poison| poison.into_inner())
        .push_back(Input::ShelfStatus(safe));
}

/// The scan's progress, at most ten times a second: carts read of how many,
/// or carts found so far with a total of 0 while the folders are listed.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetScanProgress(
    _env: *mut c_void, _activity: *mut c_void, done: i32, total: i32,
) {
    INPUT.lock().unwrap_or_else(|poison| poison.into_inner())
        .push_back(Input::ScanProgress(done.max(0) as u32, total.max(0) as u32));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeExternalReturn(
    _env: *mut c_void, _activity: *mut c_void,
) {
    push(Input::ExternalReturn);
}

/// An Android page opens over a slot. page that must stay behind it (the
/// ROM folder picker over Library > RomM). A flag, not an Input: onPause's
/// nativeResetInput empties the queue before the renderer could read it.
pub(super) static EXTERNAL_BEGIN: AtomicBool = AtomicBool::new(false);

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeExternalBegin(
    _env: *mut c_void, _activity: *mut c_void,
) {
    EXTERNAL_BEGIN.store(true, Ordering::Release);
}

/// A ROM, BIOS or slot. folder was chosen from Library.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeExternalClose(
    _env: *mut c_void, _activity: *mut c_void,
) {
    push(Input::ExternalClose);
}

/// The shelf's selected cart for SecondScreen: "platform\ttitle\turi\tdir", or
/// null in a game, a menu, or before the shelf draws.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSelectedCart(
    env: JNIEnv<'_>, _this: JObject<'_>,
) -> jstring {
    SELECTED_CART.lock().unwrap_or_else(|e|e.into_inner())
        .clone()
        .and_then(|line|env.new_string(line).ok())
        .map_or(std::ptr::null_mut(),|value|value.into_raw())
}

/// Search's list of the library (SEARCH_INDEX), or null before Search
/// first opened. Read off the UI thread.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSearchIndex(
    env: JNIEnv<'_>, _this: JObject<'_>,
) -> jstring {
    SEARCH_INDEX.lock().unwrap_or_else(|e|e.into_inner())
        .clone()
        .and_then(|text|env.new_string(text).ok())
        .map_or(std::ptr::null_mut(),|value|value.into_raw())
}

/// A system's console picture (assets/consoles) for the second screen's
/// system page, by its shelf key ("PSX"); lettered in dark ink for a light
/// ground. Null for a system with no picture.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeConsolePng(
    mut env: JNIEnv<'_>, _this: JObject<'_>, dir: JString<'_>, light: jboolean,
) -> jni::sys::jbyteArray {
    let name: Option<String> = env.get_string(&dir).ok().map(|s| s.to_string_lossy().into_owned());
    name.and_then(|name| Platform::parse(&name))
        .and_then(|p| if light != 0 { dslot_ui::consoles::console_ink_png(p) }
            else { dslot_ui::consoles::console_png(p) })
        .and_then(|png| env.byte_array_from_slice(png).ok())
        .map_or(std::ptr::null_mut(), |array| array.into_raw())
}

/// A photo of a system's console (WebP, assets/consoles/photos) by its
/// shelf key, or null when D-Slot has none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeConsolePhoto(
    mut env: JNIEnv<'_>, _this: JObject<'_>, dir: JString<'_>,
) -> jni::sys::jbyteArray {
    let name: Option<String> = env.get_string(&dir).ok().map(|s| s.to_string_lossy().into_owned());
    name.and_then(|name| Platform::parse(&name))
        .and_then(dslot_ui::consoles::console_photo)
        .and_then(|photo| env.byte_array_from_slice(photo).ok())
        .map_or(std::ptr::null_mut(), |array| array.into_raw())
}

/// Search chose a game: queued for the renderer, which moves the shelf.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSelectCart(
    mut env: JNIEnv<'_>, _this: JObject<'_>, uri: JString<'_>,
) {
    if let Ok(uri) = env.get_string(&uri) {
        push(Input::SelectCart { uri: uri.to_string_lossy().into_owned() });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeCarouselQuiet(
    _env: *mut c_void, _activity: *mut c_void,
) -> u8 {
    u8::from(CAROUSEL_QUIET.load(Ordering::Acquire))
}

/// Bitmask: bit0 carousel idle, bit1 Wi-Fi, bit2 Bluetooth,
/// bit3 integrations. Never query the GL-only Engine from the UI thread.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeShelfIndicatorFlags(
    _env: *mut c_void, _this: *mut c_void,
) -> jint { SHELF_INDICATOR_FLAGS.load(Ordering::Acquire) }

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeResetInput(
    _env: *mut c_void,
    _activity: *mut c_void,
) {
    let mut input = INPUT.lock().unwrap_or_else(|poison| poison.into_inner());
    input.clear();
    input.push_back(Input::Reset);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeCoreForUri(
    mut env: JNIEnv<'_>, _this: JObject<'_>, uri: JString<'_>,
) -> jni::sys::jstring {
    let name = env.get_string(&uri).ok()
        .map(|uri| {
            let uri = uri.to_string_lossy().into_owned();
            let launch = LAUNCH_CORE.lock().unwrap_or_else(|e| e.into_inner()).clone();
            if let Some((_, core)) = launch.filter(|(launched, _)| *launched == uri) {
                return core.as_str();
            }
            let paths=PATHS.lock().unwrap_or_else(|e|e.into_inner()).clone();
            paths.map(|(storage,_)| core_selection::selected(&storage, &uri))
                .unwrap_or(Core::Mgba).as_str()
        }).unwrap_or("mgba");
    env.new_string(name).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// A Neo Geo cart's .neo when its game is also a .zip set (Geolith plays
/// it), else "": MainActivity.loadGameFromSaf.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeTwinUri(
    mut env: JNIEnv<'_>, _this: JObject<'_>, uri: JString<'_>,
) -> jni::sys::jstring {
    let twin = env.get_string(&uri).ok()
        .and_then(|uri| crate::library::twin_of(&uri.to_string_lossy()))
        .unwrap_or_default();
    env.new_string(twin).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// The display size, before the first surface: the canvas follows its shape.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetPanelSize(
    _env: *mut c_void, _this: *mut c_void, width: jint, height: jint,
) {
    let (w, h) = (width.max(0) as u64, height.max(0) as u64);
    PANEL_SIZE.store(w << 32 | h, Ordering::Release);
}

/// Metadata is delivered from Android through the existing render-thread queue.
/// No JNI thread may create a texture or mutate the GL-owned Engine directly.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeUpdateStatus(
    mut env: JNIEnv<'_>, _this: JObject<'_>,
    status: jint, installed: JString<'_>, available: JString<'_>, automatic: jboolean,
) {
    let Ok(current) = env.get_string(&installed) else {return;};
    let Ok(candidate) = env.get_string(&available) else {return;};
    let current = current.to_string_lossy().into_owned();
    let candidate = candidate.to_string_lossy().into_owned();
    if current.is_empty() || current.len() > 48 || !current.is_ascii() ||
        candidate.len() > 48 || !candidate.is_ascii() {return;}
    push(Input::UpdateStatus(status.clamp(0,5) as u8,current,candidate,automatic != 0));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativePollUiAction(
    _env: *mut c_void, _this: *mut c_void,
) -> jint {
    UI_ACTION.lock().unwrap_or_else(|e| e.into_inner()).pop_front().unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativePollCartSfx(
    _env: *mut c_void, _this: *mut c_void,
) -> jint {
    CART_SFX.lock().unwrap_or_else(|e| e.into_inner()).pop_front().unwrap_or(0)
}

fn push(input: Input) {
    INPUT.lock().unwrap_or_else(|e| e.into_inner()).push_back(input);
}

/// Android provides the local clock and device battery to the original Slot footer.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSystemStatus(
    mut env: JNIEnv<'_>, _this: JObject<'_>, clock: JString<'_>,
    percent: jint, charging: jboolean,
) {
    let Ok(clock) = env.get_string(&clock) else { return; };
    let clock = clock.to_string_lossy().into_owned();
    if clock.len() > 16 || !clock.chars().all(|c| c.is_ascii_digit() || c == ':') { return; }
    let battery = if (0..=100).contains(&percent) {
        Some(Battery { percent: percent as u8,
            charge: if charging != 0 { Charge::Charging } else { Charge::Discharging } })
    } else { None };
    {
        let mut status = SYSTEM_STATUS.lock().unwrap_or_else(|p| p.into_inner());
        status.clock = clock;
        status.battery = battery;
    }
    SYSTEM_STATUS_REV.fetch_add(1, Ordering::Release);
}

/// Today's date in Android's language, sent just before nativeSystemStatus
/// (which bumps the revision): the closed RG Rotate's clocks show it.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSystemDate(
    mut env: JNIEnv<'_>, _this: JObject<'_>, date: JString<'_>,
) {
    let Ok(date) = env.get_string(&date) else { return; };
    let date = date.to_string_lossy().chars().take(32).collect::<String>();
    SYSTEM_STATUS.lock().unwrap_or_else(|p| p.into_inner()).date = date;
}

/// App-private files directory and nativeLibraryDir (where mGBA is packaged).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeConfigure(
    mut env: JNIEnv<'_>, _this: JObject<'_>, root: JString<'_>, libraries: JString<'_>,
    is_retroid_pocket_classic: jboolean,
) {
    RPC_DEFAULT_RESPONSIVE.store(is_retroid_pocket_classic != 0, Ordering::Release);
    if let (Ok(root), Ok(libraries)) = (env.get_string(&root), env.get_string(&libraries)) {
        let root = PathBuf::from(root.to_string_lossy().as_ref());
        dslot_gfx::set_program_cache(root.join("Cache").join("shader-programs"));
        let libraries = PathBuf::from(libraries.to_string_lossy().as_ref());
        *PATHS.lock().unwrap_or_else(|e| e.into_inner()) = Some((root, libraries));
    }
}

/// How the handheld names itself and its Android model, for the About sticker.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetDevice(
    mut env: JNIEnv<'_>, _this: JObject<'_>, name: JString<'_>, model: JString<'_>,
) {
    let read = |env: &mut JNIEnv<'_>, value: &JString<'_>| env.get_string(value)
        .map(|s| s.to_string_lossy().chars().take(64).collect::<String>())
        .unwrap_or_default();
    let (name, model) = (read(&mut env, &name), read(&mut env, &model));
    *DEVICE_NAME.lock().unwrap_or_else(|e| e.into_inner()) = (name, model);
}

/// A launch request waits for Android (3.2 perf): asked by the GL thread
/// after each frame, so the request is taken at once instead of at the
/// next 100 ms pulse. Nothing is taken here.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeLaunchWaiting(
    _env: JNIEnv<'_>, _this: JObject<'_>,
) -> jni::sys::jboolean {
    let waiting = REQUEST.lock().unwrap_or_else(|e| e.into_inner()).is_some();
    if waiting { jni::sys::JNI_TRUE } else { jni::sys::JNI_FALSE }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativePollLaunchUri(
    env: JNIEnv<'_>, _this: JObject<'_>,
) -> jstring {
    let next = REQUEST.lock().unwrap_or_else(|e| e.into_inner()).take();
    if next.is_some() { crate::frame_watch::handed(); }
    match next.and_then(|v| env.new_string(v).ok()) {
        Some(v) => v.into_raw(), None => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeGameError(
    mut env: JNIEnv<'_>, _this: JObject<'_>, uri: JString<'_>, message: JString<'_>,
) {
    if let (Ok(uri), Ok(message)) = (env.get_string(&uri), env.get_string(&message)) {
        push(Input::GameError {
            uri: uri.to_string_lossy().into_owned(),
            message: message.to_string_lossy().into_owned(),
        });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSlotButtonReleased(
    _env: *mut c_void, _this: *mut c_void, _held: jboolean,
) { push(Input::SlotButtonReleased); }

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeLidCover(
    _env: *mut c_void, _this: *mut c_void, closed: jboolean,
) { push(Input::LidCover(closed != 0, false)); }

/// The lid with no cover animation: the RG Rotate opened out of sleep.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeLidCoverNow(
    _env: *mut c_void, _this: *mut c_void, closed: jboolean,
) { push(Input::LidCover(closed != 0, true)); }

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeRotateSleepState(
    _env: *mut c_void, _this: *mut c_void, state: jint,
) { ROTATE_SLEEP_STATE.store(state.clamp(0, 2) as u8, Ordering::Release); }

/// Settings > Interface > RG Rotate: [dim after s, sleep after s (0 never),
/// black cover with no game, animations].
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeRotateDelays<'a>(
    mut env: JNIEnv<'a>, _this: JObject<'a>,
) -> jni::sys::jintArray {
    let packed = ROTATE_DELAYS.load(Ordering::Acquire);
    let values = [((packed >> 16) & 0x3fff) as i32, (packed & 0xffff) as i32,
        ((packed >> 30) & 1) as i32, ((packed >> 31) & 1) as i32];
    match env.new_int_array(4) {
        Ok(array) => {
            let _ = env.set_int_array_region(&array, 0, &values);
            array.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeLidStep(
    _env: *mut c_void, _this: *mut c_void,
) { push(Input::LidStep); }

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSuspend(
    _env: *mut c_void, _this: *mut c_void,
) {
    ENGINE.with(|holder| {
        if let Some(engine) = holder.borrow_mut().as_mut() { engine.handle(Input::Suspend); }
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativePollMessage(
    env: JNIEnv<'_>, _this: JObject<'_>,
) -> jstring {
    match MESSAGE.lock().unwrap_or_else(|e| e.into_inner()).take().and_then(|v| env.new_string(v).ok()) {
        Some(v) => v.into_raw(), None => std::ptr::null_mut(),
    }
}

/// A key of an Android input device (a controller). Settings > Controls
/// decides which port it plays on and which slot. button it is. `stick`: a
/// D-pad direction Android made from the left stick.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativePadKey(
    _env: *mut c_void, _activity: *mut c_void,
    device: i32, key: i32, pressed: u8, stick: u8,
) {
    INPUT.lock().unwrap_or_else(|poison| poison.into_inner())
        .push_back(Input::PadKey { device, code: key, pressed: pressed != 0, stick: stick != 0 });
}

/// A controller key as slot.'s menus read it (Settings > Controls), for
/// Android's own pages: Apps, slot.'s dialogs, the RetroAchievements account.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_DSlotKeys_nativeMenuKey(
    _env: *mut c_void, _class: *mut c_void, device: i32, key: i32,
) -> i32 {
    super::controls_ui::menu_key(device, key)
}

/// Every controller connected now, as JSON: [{"id","name","fp"}].
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeControllers(
    mut env: JNIEnv<'_>, _this: JObject<'_>, json: JString<'_>,
) {
    if let Ok(value) = env.get_string(&json) {
        let devices = crate::controls::devices(&value.to_string_lossy());
        INPUT.lock().unwrap_or_else(|e| e.into_inner()).push_back(Input::Controllers(devices));
    }
}

// ---------------------------------------------------------------------------
// Library > RomM (runtime/romm.rs, RommPage.kt).

/// The page's next request to Android, or null.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativePollRommRequest(
    env: JNIEnv<'_>, _this: JObject<'_>,
) -> jstring {
    let request = romm::ROMM_REQUEST.lock().unwrap_or_else(|e| e.into_inner()).pop_front();
    request.and_then(|s| env.new_string(s).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// The server's games: [{id, platform, title, label}].
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeRommCatalog(
    mut env: JNIEnv<'_>, _this: JObject<'_>, json: JString<'_>,
) {
    let Ok(text) = env.get_string(&json).map(|s| s.to_string_lossy().into_owned()) else { return };
    match serde_json::from_str::<Vec<romm::RommEntry>>(&text) {
        Ok(entries) => push(Input::RommCatalog(entries)),
        Err(error) => push(Input::RommStatus(1, format!("RomM's list wasn't understood ({error}).")
            .chars().take(100).collect())),
    }
}

/// One game again, with its header read from the server: {id, platform,
/// title, label, code, gb_title, gb_code, gb_japan, gb_cgb_flag}.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeRommHeader(
    mut env: JNIEnv<'_>, _this: JObject<'_>, json: JString<'_>,
) {
    let Ok(text) = env.get_string(&json).map(|s| s.to_string_lossy().into_owned()) else { return };
    if let Ok(entry) = serde_json::from_str::<romm::RommEntry>(&text) {
        push(Input::RommHeader(entry));
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeRommStatus(
    mut env: JNIEnv<'_>, _this: JObject<'_>, kind: jint, text: JString<'_>,
) {
    let text = env.get_string(&text).map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
    push(Input::RommStatus(kind, text));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeRommLabel(
    _env: *mut c_void, _this: *mut c_void, id: jni::sys::jlong,
) {
    push(Input::RommLabel(id));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeRommProgress(
    _env: *mut c_void, _this: *mut c_void, done: jint, total: jint, percent: jint,
) {
    push(Input::RommProgress(done, total, percent));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeRommDownloaded(
    _env: *mut c_void, _this: *mut c_void, id: jni::sys::jlong, ok: jboolean,
) {
    push(Input::RommDownloaded(id, ok != 0));
}

// ---------------------------------------------------------------------------
// L2 + R2 held on the carousel: a game to delete (carousel_delete.rs).

/// The next game's URI to delete, or null.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativePollDeleteRequest(
    env: JNIEnv<'_>, _this: JObject<'_>,
) -> jstring {
    let request = carousel_delete::DELETE_REQUEST.lock().unwrap_or_else(|e| e.into_inner()).pop_front();
    request.and_then(|s| env.new_string(s).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// Android's answer: the ROM file was deleted, or not.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeGameDeleted(
    mut env: JNIEnv<'_>, _this: JObject<'_>, uri: JString<'_>, ok: jboolean,
) {
    let uri = env.get_string(&uri).map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
    push(Input::GameDeleted(uri, ok != 0));
}

/// Library > RomM's filters: {search, region, official, hide_shelf, favorites}.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeRommFilter(
    mut env: JNIEnv<'_>, _this: JObject<'_>, json: JString<'_>,
) {
    let Ok(text) = env.get_string(&json).map(|s| s.to_string_lossy().into_owned()) else { return };
    if let Ok(filter) = serde_json::from_str::<romm::RommFilter>(&text) {
        push(Input::RommFilter(filter));
    }
}

/// A finger on the screen (runtime/touch.rs): `action` 0 down, 1 move,
/// 2 up, 3 cancel; `x` and `y` from 0 to 1 across the view; Android's event
/// time in milliseconds.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeTouch(
    _env: *mut c_void, _this: *mut c_void, action: i32, x: f32, y: f32, ms: i64,
) {
    if !(0..=3).contains(&action) || !x.is_finite() || !y.is_finite() { return; }
    push(Input::Touch(action as u8, x.clamp(0.0, 1.0), y.clamp(0.0, 1.0), ms));
}

/// The update's download, 0 to 100 % (About shows DOWNLOADING 42%).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeUpdateProgress(
    _env: *mut c_void, _this: *mut c_void, percent: i32,
) {
    push(Input::UpdateProgress(percent.clamp(0, 100) as u8));
}

/// A game's portable name (library::game_key), for GameKeys.kt.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_GameKeys_nativeGameKey(
    mut env: JNIEnv<'_>, _class: JObject<'_>, uri: JString<'_>,
) -> jni::sys::jstring {
    let Ok(uri) = env.get_string(&uri) else { return std::ptr::null_mut() };
    let name = crate::library::game_key(&uri.to_string_lossy());
    env.new_string(name).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// Where the slot. folder is (Library's first row): 0 none, 1 internal
/// storage, 2 SD card.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetSlotFolder(
    _env: *mut c_void, _this: *mut c_void, place: i32,
) {
    SLOT_FOLDER.store(place.clamp(0, 2) as u8, Ordering::Release);
}

/// The slot. folder's first copy, as Library shows it: 0-100, -1 none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetSlotFolderCopy(
    _env: *mut c_void, _this: *mut c_void, percent: i32,
) {
    SLOT_FOLDER_COPY.store(percent.clamp(-1, 101), Ordering::Release);
}

/// Whether the handheld has a touchscreen (beta41).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetHasTouchscreen(
    _env: *mut c_void, _this: *mut c_void, has: u8,
) {
    HAS_TOUCHSCREEN.store(has != 0, Ordering::Release);
}

/// The player answered a window before the game, after `ms` (beta39): the
/// insertion's line leaves it out.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeLaunchAsked(
    _env: *mut c_void, _this: *mut c_void, ms: i64,
) {
    crate::frame_watch::asked(ms.max(0) as u128);
}

/// The task pill's tasks (beta39), most important first: a line each,
/// "kind<TAB>progress<TAB>words"; empty when nothing runs. Sent only when
/// it changes.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetTaskPill(
    mut env: JNIEnv<'_>, _this: JObject<'_>, spec: JString<'_>,
) {
    let Ok(spec) = env.get_string(&spec) else { return };
    *TASK_PILL.lock().unwrap_or_else(|e| e.into_inner()) = spec.to_string_lossy().into_owned();
    TASK_PILL_REV.fetch_add(1, Ordering::AcqRel);
}

/// Settings > Artwork's wallpaper style (dslot_ui::MosaicStyle): the
/// drawing on every shelf, its colour and its tone, and whether the slot
/// bar keeps its theme's colours under that colour (Bar Colour: Theme).
/// The app follows it with nativeReloadVisualAssets, which remakes the
/// wallpapers.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetWallpaperStyle(
    _env: *mut c_void, _this: *mut c_void, drawing: i32, accent: i32, tone: i32, bar: i32,
) {
    // Interface > Theme keeps the style now (Settings): this is the
    // choice made in Android's Artwork window before it, which the
    // engine takes over once (Engine::adopt_android_style).
    let style = dslot_ui::MosaicStyle {
        drawing: drawing.clamp(0, dslot_ui::MOSAIC_KEYS.len() as i32) as u8,
        accent: accent.clamp(0, dslot_ui::ACCENTS.len() as i32) as u8,
        tone: tone.clamp(0, 2) as u8,
        theme_bar: bar == 1,
    };
    ANDROID_STYLE.store(style.bits() | 0x8000_0000, Ordering::Release);
}

/// Sync Saves with RomM: 0 RomM not connected, 1 off, 2 on.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetRommSync(
    _env: *mut c_void, _this: *mut c_void, state: i32,
) {
    ROMM_SYNC.store(state.clamp(0, 2) as u8, Ordering::Release);
}

/// The ROM folder's SD card isn't in: the shelf greys its carts and
/// won't insert one (Siham 2026-11-16).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetRomsMissing(
    _env: *mut c_void, _this: *mut c_void, missing: jboolean,
) {
    ROMS_MISSING.store(missing != 0, Ordering::Release);
}

/// Everything slot. read at start (settings, favourites, labels, controls)
/// changed on disk: build the shelf again from it when no game is on.
static RELOAD_ALL: AtomicBool = AtomicBool::new(false);
static COLLECTIONS_CHANGED: std::sync::atomic::AtomicU8 = std::sync::atomic::AtomicU8::new(0);

/// Collections.kt changed collections.json; `show` takes the shelf to the
/// Collection rack.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeCollectionsChanged(
    _env: *mut c_void, _this: *mut c_void, show: jboolean,
) {
    COLLECTIONS_CHANGED.fetch_max(if show != 0 { 2 } else { 1 }, Ordering::AcqRel);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeReloadAll(
    _env: *mut c_void, _this: *mut c_void,
) {
    RELOAD_ALL.store(true, Ordering::Release);
}

/// The bench's end (DSlotBench): the shelf's frames since the last line.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeFrameWatchFlush(
    _env: *mut c_void,
    _activity: *mut c_void,
) {
    crate::frame_watch::flush("bench");
}

/// slot.'s native journal for About's X Logs (DSlotLog), "epoch-ms|line" each.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeJournal(
    env: JNIEnv<'_>, _this: JObject<'_>,
) -> jstring {
    env.new_string(crate::journal_text()).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// Wi-Fi and Bluetooth's width on the status line (canvas pixels): the task
/// pill sits before them (Siham 2026-11-19).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dmussi_dslot_MainActivity_nativeSetStatusIconsWidth(
    _env: *mut c_void, _this: *mut c_void, width: jint,
) { STATUS_ICONS_W.store(width.clamp(0, 400) as u32, Ordering::Release); }
