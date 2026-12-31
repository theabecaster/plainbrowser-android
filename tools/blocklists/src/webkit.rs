//! What WebKit does with the iPhone's compiled lists: the judge for addresses that nobody asked WebKit about. It is a reading of its own of
//! WebKit's content rules, and shares only the public suffix data with `adblock`. `tests/vectors.rs` holds it against every answer
//! that WebKit itself gave.

use crate::Result;
use adblock::request::Request;
use regex::{Regex, RegexBuilder};
use serde_json::Value;
use std::collections::{BTreeSet, HashMap};
use std::sync::OnceLock;

/// The start that the converter writes for `||`.
pub const ANY_SUBDOMAIN: &str = r"^[^:]+://+([^:/]+\.)?";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Action {
    Block,
    Hide,
    Ignore,
}

#[derive(Clone, Debug)]
pub struct Rule {
    pub action: Action,
    pub selector: Option<String>,
    pub filter: String,
    pub types: Vec<String>,
    pub first_party: Option<bool>,
    pub top_frame: Option<bool>,
    pub if_domain: Vec<String>,
    pub unless_domain: Vec<String>,
    pub if_frame_url: Vec<String>,
    pub unless_frame_url: Vec<String>,
    pub method: Option<String>,
}

/// Reads a compiled list. Anything it does not know is a fault: a rule must not be judged by half of it.
pub fn rules(json: &str) -> Result<Vec<Rule>> {
    let all: Vec<Value> = serde_json::from_str(json)?;
    all.iter().map(rule).collect()
}

fn rule(value: &Value) -> Result<Rule> {
    let trigger = value["trigger"].as_object().ok_or("a rule without a trigger")?;
    let words = |key: &str| -> Vec<String> {
        trigger.get(key).and_then(Value::as_array).into_iter().flatten().filter_map(Value::as_str).map(str::to_owned).collect()
    };
    for key in trigger.keys() {
        if !["url-filter", "resource-type", "load-type", "load-context", "if-domain", "unless-domain", "if-frame-url", "unless-frame-url", "request-method"].contains(&key.as_str()) {
            return Err(format!("a trigger with {key}").into());
        }
    }
    let one = |key: &str, yes: &str, no: &str| -> Result<Option<bool>> {
        match words(key).as_slice() {
            [] => Ok(None),
            [only] if only == yes => Ok(Some(true)),
            [only] if only == no => Ok(Some(false)),
            other => Err(format!("{key} {other:?}").into()),
        }
    };
    let domains = |key: &str| -> Result<Vec<String>> {
        words(key).into_iter().map(|d| d.strip_prefix('*').map(str::to_owned).ok_or_else(|| format!("{key} without its star").into())).collect()
    };
    Ok(Rule {
        action: match value["action"]["type"].as_str() {
            Some("block") => Action::Block,
            Some("css-display-none") => Action::Hide,
            Some("ignore-previous-rules") => Action::Ignore,
            other => return Err(format!("an action {other:?}").into()),
        },
        selector: value["action"]["selector"].as_str().map(str::to_owned),
        filter: trigger.get("url-filter").and_then(Value::as_str).ok_or("a trigger without url-filter")?.to_owned(),
        types: words("resource-type"),
        first_party: one("load-type", "first-party", "third-party")?,
        top_frame: one("load-context", "top-frame", "child-frame")?,
        if_domain: domains("if-domain")?,
        unless_domain: domains("unless-domain")?,
        if_frame_url: words("if-frame-url"),
        unless_frame_url: words("unless-frame-url"),
        method: trigger.get("request-method").and_then(Value::as_str).map(str::to_owned),
    })
}

/// One load, in WebKit's words: `document`, `script`, `fetch`, `style-sheet` and so on.
#[derive(Clone, Debug)]
pub struct Load<'a> {
    pub url: &'a str,
    pub kind: &'a str,
    /// The page in the tab.
    pub page: &'a str,
    /// What the frame shows while it asks, for `if-frame-url`. For a page itself that is still the one before it.
    pub frame: &'a str,
    /// Whether the load is of the page's own frame. An iframe's document counts as the iframe's.
    pub top_frame: bool,
}

/// One compiled list.
pub struct List {
    rules: Vec<Compiled>,
    /// Rules whose pattern begins with a whole host, by that host.
    by_host: HashMap<String, Vec<usize>>,
    /// The others, by four signs of their piece.
    by_piece: HashMap<[u8; 4], Vec<usize>>,
    others: Vec<usize>,
}

struct Compiled {
    rule: Rule,
    /// A piece that every address it matches holds, in small letters.
    piece: String,
    pattern: OnceLock<Regex>,
    /// `if-frame-url`, then `unless-frame-url`.
    frames: OnceLock<[Vec<Regex>; 2]>,
}

impl List {
    pub fn new(rules: Vec<Rule>) -> List {
        let mut list = List { rules: Vec::new(), by_host: HashMap::new(), by_piece: HashMap::new(), others: Vec::new() };
        for (n, rule) in rules.into_iter().enumerate() {
            let piece = longest_piece(&rule.filter);
            match (whole_host(&rule.filter), piece.as_bytes().last_chunk::<4>()) {
                (Some(host), _) => list.by_host.entry(host).or_default().push(n),
                (None, Some(end)) => list.by_piece.entry(*end).or_default().push(n),
                (None, None) => list.others.push(n),
            }
            list.rules.push(Compiled { piece, rule, pattern: OnceLock::new(), frames: OnceLock::new() });
        }
        list
    }

    /// Whether the list stops the load. The last rule that fits and is about loads decides.
    pub fn blocks(&self, load: &Load) -> bool {
        matches!(self.fitting(load, |a| a != Action::Hide).into_iter().max(), Some(n) if self.rules[n].rule.action == Action::Block)
    }

    /// The selectors that this one load brings to its page. WebKit asks the hide rules at every load, not only at the page's own, and what
    /// one load brought no other takes back.
    pub fn hides(&self, load: &Load) -> Vec<&str> {
        let fits = self.fitting(load, |a| a != Action::Block);
        let from = fits.iter().copied().filter(|&n| self.rules[n].rule.action == Action::Ignore).max();
        fits.into_iter().filter(|&n| from.is_none_or(|from| n > from)).filter_map(|n| self.rules[n].rule.selector.as_deref()).collect()
    }

    fn fitting(&self, load: &Load, wanted: impl Fn(Action) -> bool) -> Vec<usize> {
        let Ok(request) = Request::new(load.url, load.page, "other", "") else { return Vec::new() };
        let page_host = Request::new(load.page, "", "other", "").map(|r| r.hostname).unwrap_or_default();
        let url = load.url.to_ascii_lowercase();
        let own = suffixes(&request.hostname).filter_map(|host| self.by_host.get(host)).flatten();
        let ends: BTreeSet<[u8; 4]> = url.as_bytes().windows(4).map(|w| w.try_into().unwrap()).collect();
        own.chain(ends.iter().filter_map(|end| self.by_piece.get(end)).flatten())
            .chain(&self.others)
            .copied()
            .filter(|&n| {
                let one = &self.rules[n];
                wanted(one.rule.action)
                    && url.contains(&one.piece)
                    && fits(one, load, &request, &page_host)
                    && one.pattern.get_or_init(|| pattern(&one.rule.filter)).is_match(load.url)
            })
            .collect()
    }
}

fn pattern(filter: &str) -> Regex {
    RegexBuilder::new(filter).case_insensitive(true).build().expect("WebKit read this pattern")
}

fn fits(one: &Compiled, load: &Load, request: &Request, page_host: &str) -> bool {
    let on = |domains: &[String]| domains.iter().any(|d| page_host == d || page_host.strip_suffix(d.as_str()).is_some_and(|rest| rest.ends_with('.')));
    let rule = &one.rule;
    let all = |patterns: &[String]| patterns.iter().map(|p| pattern(p)).collect();
    let framed = |which: usize| {
        let frames = one.frames.get_or_init(|| [all(&rule.if_frame_url), all(&rule.unless_frame_url)]);
        frames[which].iter().any(|p| p.is_match(load.frame))
    };
    (rule.types.is_empty() || rule.types.iter().any(|t| t == load.kind))
        && rule.first_party.is_none_or(|first| first != request.is_third_party)
        && rule.top_frame.is_none_or(|top| top == load.top_frame)
        && (rule.if_domain.is_empty() || on(&rule.if_domain))
        && !on(&rule.unless_domain)
        && (rule.if_frame_url.is_empty() || framed(0))
        && (rule.unless_frame_url.is_empty() || !framed(1))
        && rule.method.as_deref().is_none_or(|m| m == "get")
}

fn suffixes(host: &str) -> impl Iterator<Item = &str> {
    std::iter::once(host).chain(host.match_indices('.').map(|(at, _)| &host[at + 1..]))
}

/// The host of a pattern that `||host^` or `||host/` made.
fn whole_host(filter: &str) -> Option<String> {
    let rest = filter.strip_prefix(ANY_SUBDOMAIN)?;
    let mut host = String::new();
    let mut signs = rest.char_indices();
    while let Some((at, sign)) = signs.next() {
        match sign {
            '\\' => match signs.next()?.1 {
                '.' => host.push('.'),
                '/' => return Some(host),
                _ => return None,
            },
            '[' if rest[at..].starts_with("[/:") => return Some(host),
            c if c.is_ascii_alphanumeric() || c == '-' || c == '_' => host.push(c.to_ascii_lowercase()),
            _ => return None,
        }
    }
    None
}

/// The longest run of plain signs, in small letters. A sign before `?`, `*` or `+` may be missing, so it ends a run.
fn longest_piece(filter: &str) -> String {
    let mut best = String::new();
    let mut run = String::new();
    let signs: Vec<char> = filter.strip_prefix(ANY_SUBDOMAIN).unwrap_or(filter).chars().collect();
    let mut at = 0;
    let mut depth = 0;
    while at < signs.len() {
        let (sign, plain) = match signs[at] {
            '\\' if at + 1 < signs.len() => {
                at += 1;
                (signs[at], !signs[at].is_ascii_alphanumeric())
            }
            '[' => {
                while at < signs.len() && signs[at] != ']' {
                    at += if signs[at] == '\\' { 2 } else { 1 };
                }
                (' ', false)
            }
            c @ ('.' | '*' | '+' | '?' | '^' | '$' | '|' | ')') => {
                depth -= i32::from(c == ')');
                (c, false)
            }
            '(' => {
                depth += 1;
                ('(', false)
            }
            c => (c, true),
        };
        at += 1;
        let loose = matches!(signs.get(at), Some('?' | '*' | '+' | '{'));
        if plain && !loose && depth == 0 {
            run.push(sign.to_ascii_lowercase());
        } else {
            if run.len() > best.len() {
                best = std::mem::take(&mut run);
            }
            run.clear();
        }
    }
    if run.len() > best.len() { run } else { best }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_whole_host_is_found_and_half_a_one_is_not() {
        let host = |rest: &str| whole_host(&format!("{ANY_SUBDOMAIN}{rest}"));
        assert_eq!(host(r"a-b\.example[/:]"), Some("a-b.example".into()));
        assert_eq!(host(r"a\.example\/x\?"), Some("a.example".into()));
        assert_eq!(host(r"a\.example[/:&?]"), Some("a.example".into()));
        assert_eq!([host(r"a\.exam"), host(r"a\.example.*x"), host(r"a\.example$"), whole_host(r"\/x\/")], [None, None, None, None]);
    }

    #[test]
    fn the_piece_is_in_every_address_that_fits() {
        assert_eq!(longest_piece(r"\/zig_x\/.*\/CookieBar\.js"), "/cookiebar.js");
        assert_eq!(longest_piece(r"^https?:\/\/ab"), "://ab");
        assert_eq!(longest_piece(r"[/:&?]utm=aff$"), "utm=aff");
        assert_eq!(longest_piece(r"(abcdef\.)?x"), "x");
        assert_eq!(longest_piece(".*"), "");
    }
}
