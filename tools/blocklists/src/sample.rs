//! An address that a WebKit pattern matches, made from the pattern. The caller asks the judge whether it does.

use crate::webkit::ANY_SUBDOMAIN;
use adblock::request::Request;
use regex::RegexBuilder;

/// `host`: where the address is, if the pattern does not say. None too for `about:`, `data:` and `blob:`: no engine asks about them.
pub fn address(filter: &str, host: &str) -> Option<String> {
    let pattern = RegexBuilder::new(filter).case_insensitive(true).build().ok()?;
    let body = filter.strip_prefix(ANY_SUBDOMAIN).or_else(|| filter.strip_prefix('^')).unwrap_or(filter);
    let starts: Vec<String> = if filter.starts_with(ANY_SUBDOMAIN) {
        vec!["https://".into()]
    } else if filter.starts_with('^') {
        vec!["".into()]
    } else if body.starts_with(r":\/\/") {
        vec!["https".into()]
    } else {
        ["/", "/a", "/a?b=1&", "", "a", "a."].iter().map(|s| format!("https://{host}{s}")).chain(["https://".into(), "https://a".into()]).collect()
    };
    let body = body.strip_prefix("http.*:").map_or(body.to_owned(), |rest| format!("http:{rest}"));
    for filler in ["", "x", "x.example/", "x.example/x", "/x/", ".x"] {
        let written = write(&body, filler)?;
        for start in &starts {
            for end in ["", "/", "/x", "x", ".example/", "=1", "0"] {
                let made = format!("{start}{written}{end}");
                if pattern.is_match(&made) && is_natural(&made) && Request::new(&made, "", "other", "").is_ok_and(|r| !r.hostname.is_empty()) {
                    return Some(made);
                }
            }
        }
    }
    None
}

/// Whether a browser could ask for it: a scheme of the web and a host of whole labels.
fn is_natural(address: &str) -> bool {
    let Some((scheme, rest)) = address.split_once("://") else { return false };
    let host = rest.split(['/', '?', ':']).next().unwrap_or_default();
    matches!(scheme, "https" | "http" | "wss" | "ws")
        && host.contains('.')
        && host.split('.').all(|l| !l.is_empty() && l.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_'))
}

/// The shortest text for the pattern, with `filler` for each `.*`.
fn write(pattern: &str, filler: &str) -> Option<String> {
    let signs: Vec<char> = pattern.chars().collect();
    let mut out = String::new();
    let mut at = 0;
    while at < signs.len() {
        let from = out.len();
        match signs[at] {
            '\\' => {
                at += 1;
                out.push(*signs.get(at)?);
            }
            '[' => {
                let end = at + signs[at..].iter().position(|c| *c == ']')?;
                let mut inside: Vec<char> = signs[at + 1..end].iter().copied().filter(|c| *c != '\\').collect();
                if inside.first() == Some(&'^') {
                    inside.remove(0);
                    out.push("a0-_x".chars().find(|c| !inside.contains(c))?);
                } else {
                    out.push(*inside.first()?);
                }
                at = end;
            }
            '(' => {
                let end = at + signs[at..].iter().position(|c| *c == ')')?;
                let inside: String = signs[at + 1..end].iter().collect();
                out.push_str(&write(inside.trim_start_matches("?:").split('|').next()?, filler)?);
                at = end;
            }
            '.' if signs.get(at + 1) == Some(&'*') => {
                out.push_str(filler);
                at += 2;
                continue;
            }
            '.' => out.push('a'),
            '$' if at + 1 == signs.len() => {}
            '^' => {}
            c => out.push(c),
        }
        at += 1;
        match signs.get(at) {
            Some('?' | '*') => {
                out.truncate(from);
                at += 1;
            }
            Some('+') => at += 1,
            _ => {}
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::address;

    #[test]
    fn an_address_for_a_pattern() {
        let made = |p: &str| address(p, "www.example.net");
        assert_eq!(made(r"^[^:]+://+([^:/]+\.)?a\.example[/:]").as_deref(), Some("https://a.example/"));
        assert_eq!(made(r"^[^:]+://+([^:/]+\.)?a\.example\/x.*\/y$").as_deref(), Some("https://a.example/x/y"));
        assert_eq!(made(r"\.com\/adv\/").as_deref(), Some("https://www.example.net/.com/adv/"));
        assert_eq!(made(r"^wss?:\/\/a\.example").as_deref(), Some("ws://a.example"));
        assert_eq!(made(r"\/[0-9]+\.js").as_deref(), Some("https://www.example.net//0.js"));
        assert_eq!(made(r"^http.*:\/\/.*\?").as_deref(), Some("http://x.example/?"));
        assert_eq!(made(r"^about:blank"), None);
        assert_eq!(made("(a"), None);
    }
}
