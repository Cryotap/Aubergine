//! Aubergine core. Search ranking and launcher state live here in Rust; the
//! Kotlin shell draws the UI and calls in through JNI.

pub mod search;
pub mod store;

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::path::PathBuf;
use std::sync::Mutex;

static STATE: Mutex<Option<store::Persisted>> = Mutex::new(None);

fn with_state<T>(default: T, f: impl FnOnce(&mut store::Persisted) -> T) -> T {
    let mut g = STATE.lock().unwrap_or_else(|e| e.into_inner());
    match g.as_mut() {
        Some(s) => f(s),
        None => default,
    }
}

fn get(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(|s| s.into()).unwrap_or_default()
}

fn ret(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_init(mut env: JNIEnv, _c: JClass, data_dir: JString) {
    let dir = PathBuf::from(get(&mut env, &data_dir));
    let mut g = STATE.lock().unwrap_or_else(|e| e.into_inner());
    if g.is_none() {
        *g = Some(store::Persisted::open(&dir));
    }
}

/// `apps` is "pkg<TAB>label" per line. Returns package ids, best match first, one per line.
#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_rank(
    mut env: JNIEnv,
    _c: JClass,
    query: JString,
    apps: JString,
) -> jstring {
    let q = get(&mut env, &query);
    let list = search::parse_apps(&get(&mut env, &apps));
    let out = with_state(Vec::new(), |s| search::rank(&q, &list, &|p| s.store.uses(p)));
    let out = if out.is_empty() && q.trim().is_empty() {
        // State not initialised yet: still return alphabetical order.
        search::rank(&q, &list, &|_| 0)
    } else {
        out
    };
    ret(&mut env, &out.join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_favourites(mut env: JNIEnv, _c: JClass) -> jstring {
    let s = with_state(String::new(), |s| s.store.favourites().join("\n"));
    ret(&mut env, &s)
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_setFavourite(
    mut env: JNIEnv,
    _c: JClass,
    pkg: JString,
    on: jboolean,
) {
    let p = get(&mut env, &pkg);
    with_state((), |s| {
        s.store.set_favourite(&p, on != JNI_FALSE);
        s.save();
    });
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_moveFavourite(
    mut env: JNIEnv,
    _c: JClass,
    pkg: JString,
    to: jint,
) {
    let p = get(&mut env, &pkg);
    with_state((), |s| {
        s.store.move_favourite(&p, to.max(0) as usize);
        s.save();
    });
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_recordLaunch(mut env: JNIEnv, _c: JClass, pkg: JString) {
    let p = get(&mut env, &pkg);
    with_state((), |s| {
        s.store.record_launch(&p);
        s.save();
    });
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_recents(mut env: JNIEnv, _c: JClass) -> jstring {
    let s = with_state(String::new(), |s| s.store.recents().join("\n"));
    ret(&mut env, &s)
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_removeRecent(mut env: JNIEnv, _c: JClass, pkg: JString) {
    let p = get(&mut env, &pkg);
    with_state((), |s| {
        s.store.remove_recent(&p);
        s.save();
    });
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_clearRecents(_env: JNIEnv, _c: JClass) {
    with_state((), |s| {
        s.store.clear_recents();
        s.save();
    });
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_isSeeded(_env: JNIEnv, _c: JClass) -> jboolean {
    if with_state(false, |s| s.store.is_seeded()) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_markSeeded(_env: JNIEnv, _c: JClass) {
    with_state((), |s| {
        s.store.mark_seeded();
        s.save();
    });
}

/// Pass an id that changes on reboot. When it changes, recents and dismissals are cleared.
#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_syncBoot(mut env: JNIEnv, _c: JClass, id: JString) {
    let id = get(&mut env, &id);
    with_state((), |s| {
        if s.store.sync_boot(&id) {
            s.save();
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_dismiss(
    mut env: JNIEnv,
    _c: JClass,
    pkg: JString,
    at_ms: jlong,
) {
    let p = get(&mut env, &pkg);
    with_state((), |s| {
        s.store.dismiss(&p, at_ms.max(0) as u64);
        s.save();
    });
}

#[no_mangle]
pub extern "system" fn Java_com_aubergine_launcher_Native_dismissedAt(mut env: JNIEnv, _c: JClass, pkg: JString) -> jlong {
    let p = get(&mut env, &pkg);
    with_state(0, |s| s.store.dismissed_at(&p) as jlong)
}
