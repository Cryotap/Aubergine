//! App-drawer search: fuzzy scoring and ranking. Pure std, no Android types.

/// Score `label` against `query` (both compared case-insensitively).
/// `None` means "does not match". Higher is better.
pub fn score(query: &str, label: &str) -> Option<u32> {
    let q: Vec<char> = query.trim().to_lowercase().chars().collect();
    if q.is_empty() {
        return Some(0);
    }
    let l: Vec<char> = label.to_lowercase().chars().collect();
    if l.is_empty() {
        return None;
    }
    let qs: String = q.iter().collect();
    let ls: String = l.iter().collect();

    if ls == qs {
        return Some(1000);
    }
    if ls.starts_with(&qs) {
        // Shorter labels win ties ("Maps" beats "Maps Go" for "map").
        return Some(900u32.saturating_sub((l.len() - q.len()).min(60) as u32));
    }
    if word_starts(&l).any(|i| l[i..].starts_with(&q)) {
        return Some(700);
    }
    // Initials: "gm" -> "Google Maps".
    let initials: Vec<char> = word_starts(&l).map(|i| l[i]).collect();
    if initials.len() >= q.len() && initials.starts_with(&q) {
        return Some(600);
    }
    if ls.contains(&qs) {
        return Some(500);
    }
    // Subsequence ("ctm" -> "Contacts Manager"); fewer gaps scores higher.
    let mut qi = 0;
    let mut gaps = 0u32;
    let mut last: Option<usize> = None;
    for (i, c) in l.iter().enumerate() {
        if qi < q.len() && *c == q[qi] {
            if let Some(p) = last {
                gaps += (i - p - 1) as u32;
            }
            last = Some(i);
            qi += 1;
        }
    }
    if qi == q.len() {
        return Some(300u32.saturating_sub(gaps.min(250)).max(1));
    }
    None
}

/// Indices where a word begins (start of string, or after a space, '-', '_', '.').
fn word_starts(l: &[char]) -> impl Iterator<Item = usize> + '_ {
    (0..l.len()).filter(move |&i| i == 0 || matches!(l[i - 1], ' ' | '-' | '_' | '.'))
}

/// One app: package id and display label.
#[derive(Debug, Clone, PartialEq)]
pub struct App {
    pub pkg: String,
    pub label: String,
}

/// Parse "pkg\tlabel" lines (the format the Kotlin side sends).
pub fn parse_apps(text: &str) -> Vec<App> {
    text.lines()
        .filter_map(|line| {
            let (pkg, label) = line.split_once('\t')?;
            if pkg.is_empty() {
                return None;
            }
            Some(App { pkg: pkg.to_string(), label: label.to_string() })
        })
        .collect()
}

/// Rank apps for a query. Empty query returns everything alphabetically.
/// `uses` gives launch counts so frequently-used apps win ties.
pub fn rank(query: &str, apps: &[App], uses: &dyn Fn(&str) -> u32) -> Vec<String> {
    let mut hits: Vec<(u32, u32, String, &App)> = apps
        .iter()
        .filter_map(|a| {
            score(query, &a.label).map(|s| (s, uses(&a.pkg), a.label.to_lowercase(), a))
        })
        .collect();
    if query.trim().is_empty() {
        hits.sort_by(|a, b| a.2.cmp(&b.2).then(a.3.pkg.cmp(&b.3.pkg)));
    } else {
        hits.sort_by(|a, b| {
            b.0.cmp(&a.0)
                .then(b.1.cmp(&a.1))
                .then(a.2.cmp(&b.2))
                .then(a.3.pkg.cmp(&b.3.pkg))
        });
    }
    hits.into_iter().map(|h| h.3.pkg.clone()).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn apps() -> Vec<App> {
        parse_apps("a.maps\tMaps\na.gmaps\tGoogle Maps\na.cam\tCamera\na.cal\tCalendar\na.cont\tContacts Manager\na.zed\tZed")
    }

    #[test]
    fn exact_beats_prefix_beats_word_start() {
        assert_eq!(score("maps", "Maps"), Some(1000));
        assert!(score("map", "Maps").unwrap() > score("map", "Google Maps").unwrap());
        assert!(score("map", "Google Maps").unwrap() > score("ap", "Google Maps").unwrap());
    }

    #[test]
    fn initials_and_subsequence() {
        assert_eq!(score("gm", "Google Maps"), Some(600));
        assert!(score("ctm", "Contacts Manager").is_some());
        assert_eq!(score("xyz", "Camera"), None);
    }

    #[test]
    fn empty_query_is_alphabetical() {
        let r = rank("", &apps(), &|_| 0);
        assert_eq!(r, vec!["a.cal", "a.cam", "a.cont", "a.gmaps", "a.maps", "a.zed"]);
    }

    #[test]
    fn ranking_and_usage_tiebreak() {
        let r = rank("ca", &apps(), &|_| 0);
        // Both are prefix hits; the shorter label (Camera) wins the tie.
        assert_eq!(&r[..2], &["a.cam".to_string(), "a.cal".to_string()]);
        // Equal scores fall back to launch count.
        let tie = parse_apps("x.one\tNotes\ny.two\tNotes");
        let r = rank("notes", &tie, &|p| if p == "y.two" { 5 } else { 0 });
        assert_eq!(r, vec!["y.two", "x.one"]);
        let r = rank("map", &apps(), &|_| 0);
        assert_eq!(r[0], "a.maps");
    }

    #[test]
    fn parse_skips_bad_lines() {
        let a = parse_apps("nope\n\tNoPkg\nok\tOK App\n");
        assert_eq!(a.len(), 1);
        assert_eq!(a[0].label, "OK App");
    }
}
