//! Launcher state: pinned favourites (the left dock), recent apps (the spread)
//! and launch counts (search tie-breaks). Persisted as a small text file.
//! Format, one record per line:  F<TAB>pkg  |  R<TAB>pkg  |  C<TAB>pkg<TAB>n  |  S
//!   | B<TAB>bootId  |  X<TAB>pkg<TAB>dismissedAtMs

use std::collections::HashMap;
use std::path::{Path, PathBuf};

pub const MAX_RECENTS: usize = 24;

#[derive(Debug, Default, Clone, PartialEq)]
pub struct Store {
    favs: Vec<String>,
    recents: Vec<String>,
    counts: HashMap<String, u32>,
    seeded: bool,
    boot: String,
    dismissed: HashMap<String, u64>,
}

impl Store {
    pub fn parse(text: &str) -> Store {
        let mut s = Store::default();
        for line in text.lines() {
            let mut it = line.split('\t');
            match (it.next(), it.next(), it.next()) {
                (Some("F"), Some(p), _) if !p.is_empty() && !s.favs.iter().any(|x| x == p) => {
                    s.favs.push(p.to_string())
                }
                (Some("R"), Some(p), _) if !p.is_empty() && !s.recents.iter().any(|x| x == p) => {
                    s.recents.push(p.to_string())
                }
                (Some("C"), Some(p), Some(n)) => {
                    if let Ok(n) = n.parse::<u32>() {
                        s.counts.insert(p.to_string(), n);
                    }
                }
                (Some("S"), _, _) => s.seeded = true,
                (Some("B"), Some(id), _) => s.boot = id.to_string(),
                (Some("X"), Some(p), Some(n)) => {
                    if let Ok(n) = n.parse::<u64>() {
                        s.dismissed.insert(p.to_string(), n);
                    }
                }
                _ => {}
            }
        }
        s.recents.truncate(MAX_RECENTS);
        s
    }

    pub fn serialize(&self) -> String {
        let mut out = String::new();
        if self.seeded {
            out.push_str("S\n");
        }
        if !self.boot.is_empty() {
            out.push_str(&format!("B\t{}\n", self.boot));
        }
        let mut x: Vec<_> = self.dismissed.iter().collect();
        x.sort();
        for (p, n) in x {
            out.push_str(&format!("X\t{p}\t{n}\n"));
        }
        for p in &self.favs {
            out.push_str(&format!("F\t{p}\n"));
        }
        for p in &self.recents {
            out.push_str(&format!("R\t{p}\n"));
        }
        let mut c: Vec<_> = self.counts.iter().collect();
        c.sort();
        for (p, n) in c {
            out.push_str(&format!("C\t{p}\t{n}\n"));
        }
        out
    }

    pub fn favourites(&self) -> &[String] {
        &self.favs
    }
    pub fn recents(&self) -> &[String] {
        &self.recents
    }
    pub fn uses(&self, pkg: &str) -> u32 {
        self.counts.get(pkg).copied().unwrap_or(0)
    }
    pub fn is_seeded(&self) -> bool {
        self.seeded
    }
    pub fn mark_seeded(&mut self) {
        self.seeded = true;
    }

    pub fn set_favourite(&mut self, pkg: &str, on: bool) {
        self.favs.retain(|p| p != pkg);
        if on {
            self.favs.push(pkg.to_string());
        }
    }

    /// Move a pinned app to `to` (clamped). No-op if it isn't pinned.
    pub fn move_favourite(&mut self, pkg: &str, to: usize) {
        if let Some(i) = self.favs.iter().position(|p| p == pkg) {
            let p = self.favs.remove(i);
            let to = to.min(self.favs.len());
            self.favs.insert(to, p);
        }
    }

    pub fn record_launch(&mut self, pkg: &str) {
        self.recents.retain(|p| p != pkg);
        self.recents.insert(0, pkg.to_string());
        self.recents.truncate(MAX_RECENTS);
        *self.counts.entry(pkg.to_string()).or_insert(0) += 1;
    }

    /// Call once per app start with an id that changes on reboot. A new id means the
    /// phone restarted, so nothing is open any more: forget recents and dismissals.
    pub fn sync_boot(&mut self, id: &str) -> bool {
        if self.boot == id {
            return false;
        }
        self.boot = id.to_string();
        self.recents.clear();
        self.dismissed.clear();
        true
    }

    /// The user closed this app from the spread at `at_ms` (epoch millis).
    pub fn dismiss(&mut self, pkg: &str, at_ms: u64) {
        self.recents.retain(|p| p != pkg);
        self.dismissed.insert(pkg.to_string(), at_ms);
    }

    /// 0 if never dismissed. Usage events newer than this mean the app was reopened.
    pub fn dismissed_at(&self, pkg: &str) -> u64 {
        self.dismissed.get(pkg).copied().unwrap_or(0)
    }

    pub fn remove_recent(&mut self, pkg: &str) {
        self.recents.retain(|p| p != pkg);
    }
    pub fn clear_recents(&mut self) {
        self.recents.clear();
    }
}

/// Store bound to a file; every change is written through atomically.
pub struct Persisted {
    pub store: Store,
    path: PathBuf,
}

impl Persisted {
    pub fn open(dir: &Path) -> Persisted {
        let _ = std::fs::create_dir_all(dir);
        let path = dir.join("shell_state.txt");
        let store = std::fs::read_to_string(&path).map(|t| Store::parse(&t)).unwrap_or_default();
        Persisted { store, path }
    }

    pub fn save(&self) {
        let tmp = self.path.with_extension("tmp");
        if std::fs::write(&tmp, self.store.serialize()).is_ok() {
            let _ = std::fs::rename(&tmp, &self.path);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip() {
        let mut s = Store::default();
        s.set_favourite("a", true);
        s.set_favourite("b", true);
        s.record_launch("b");
        s.record_launch("a");
        s.record_launch("b");
        s.mark_seeded();
        let t = Store::parse(&s.serialize());
        assert_eq!(t, s);
        assert_eq!(t.recents(), &["b".to_string(), "a".to_string()]);
        assert_eq!(t.uses("b"), 2);
    }

    #[test]
    fn favourites_pin_unpin_move() {
        let mut s = Store::default();
        for p in ["a", "b", "c"] {
            s.set_favourite(p, true);
        }
        s.set_favourite("a", true); // re-pin moves to the end, no dupes
        assert_eq!(s.favourites(), &["b", "c", "a"]);
        s.move_favourite("a", 0);
        assert_eq!(s.favourites(), &["a", "b", "c"]);
        s.move_favourite("c", 99);
        assert_eq!(s.favourites(), &["a", "b", "c"]);
        s.move_favourite("zzz", 0);
        s.set_favourite("b", false);
        assert_eq!(s.favourites(), &["a", "c"]);
    }

    #[test]
    fn recents_capped_and_removable() {
        let mut s = Store::default();
        for i in 0..40 {
            s.record_launch(&format!("p{i}"));
        }
        assert_eq!(s.recents().len(), MAX_RECENTS);
        assert_eq!(s.recents()[0], "p39");
        s.remove_recent("p39");
        assert_eq!(s.recents()[0], "p38");
        s.clear_recents();
        assert!(s.recents().is_empty());
        assert_eq!(s.uses("p39"), 1); // counts survive clearing the spread
    }

    #[test]
    fn boot_reset_and_dismissals() {
        let mut s = Store::default();
        assert!(s.sync_boot("7")); // first run adopts the id
        s.record_launch("a");
        s.record_launch("b");
        s.dismiss("a", 1234);
        assert_eq!(s.recents(), &["b"]);
        assert_eq!(s.dismissed_at("a"), 1234);
        assert_eq!(s.dismissed_at("zzz"), 0);
        let t = Store::parse(&s.serialize());
        assert_eq!(t, s);
        let mut t = t;
        assert!(!t.sync_boot("7")); // same boot: keep everything
        assert_eq!(t.recents(), &["b"]);
        assert!(t.sync_boot("8")); // rebooted: nothing is open now
        assert!(t.recents().is_empty());
        assert_eq!(t.dismissed_at("a"), 0);
        assert_eq!(t.uses("b"), 1); // launch counts survive
    }

    #[test]
    fn parse_tolerates_garbage() {
        let s = Store::parse("junk\nF\t\nF\tx\nF\tx\nC\tx\tnotnum\nC\ty\t3\n");
        assert_eq!(s.favourites(), &["x"]);
        assert_eq!(s.uses("y"), 3);
        assert!(!s.is_seeded());
    }

    #[test]
    fn persists_to_disk() {
        let dir = std::env::temp_dir().join(format!("aub_test_{}", std::process::id()));
        let mut p = Persisted::open(&dir);
        p.store.set_favourite("x.y", true);
        p.save();
        let q = Persisted::open(&dir);
        assert_eq!(q.store.favourites(), &["x.y"]);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
