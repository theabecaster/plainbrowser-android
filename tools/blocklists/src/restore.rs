//! Turns the iPhone's compiled lists back into filter lines. Its raw lists of that day are gone, so this is the only way to ask Android's
//! engines about the same rules. It is a stand-in for tests: no app is built from it.

use crate::webkit::{ANY_SUBDOMAIN, Action, Rule};
use crate::{COMPILED, Result};
use std::collections::{BTreeMap, HashSet};

#[derive(Default)]
pub struct Restored {
    /// What came from the blocking lists and the pages list.
    pub blocking: Vec<String>,
    pub cookies: Vec<String>,
    /// What the way back changed, and how many rules.
    pub changed: BTreeMap<&'static str, usize>,
}

/// `popups`: patterns that a raw list has with `$popup`. The compiled form cannot say it.
pub fn restore(lists: &[Vec<Rule>], popups: &HashSet<String>) -> Result<Restored> {
    let mut out = Restored::default();
    let pages = &lists[COMPILED.iter().position(|n| *n == "blocklist-pages").unwrap()];
    // The iframe copies of the pages' rules come from the same line, so sharing out makes them again.
    let whole: HashSet<String> = pages.iter().filter(|r| r.action == Action::Block).map(same_but_frame).collect();
    let mut seen = HashSet::new();
    for (name, rules) in COMPILED.iter().zip(lists) {
        let cookies = name.contains("cookies");
        // `$important` rules stand below the exceptions for loads, and nothing else that blocks does.
        let first_exception = rules.iter().position(|r| r.action == Action::Ignore && r.filter != ".*" && r.types != ["document"]);
        let last_hide = rules.iter().rposition(|r| r.action == Action::Hide);
        for (n, rule) in rules.iter().enumerate() {
            if is_the_generators_own(rule) {
                continue;
            }
            if !cookies && *name != "blocklist-pages" && rule.action == Action::Block && rule.types == ["document"] && whole.contains(&same_but_frame(rule)) {
                continue;
            }
            let important = rule.action == Action::Block && first_exception.is_some_and(|first| n > first);
            for line in lines(rule, important, last_hide.is_some_and(|last| n < last), popups, &mut out.changed)? {
                if seen.insert((cookies, line.clone())) {
                    if cookies { out.cookies.push(line) } else { out.blocking.push(line) }
                }
            }
        }
    }
    Ok(out)
}

/// The rule that keeps every list but the pages list from stopping a page itself.
fn is_the_generators_own(rule: &Rule) -> bool {
    rule.filter == ".*" && rule.types == ["document"] && rule.top_frame == Some(true) && rule.action == Action::Ignore
}

fn same_but_frame(rule: &Rule) -> String {
    format!("{} {:?} {:?} {:?}", rule.filter, rule.first_party, rule.if_domain, rule.unless_domain)
}

/// `above_hiding`: a hide rule comes later in its list.
fn lines(rule: &Rule, important: bool, above_hiding: bool, popups: &HashSet<String>, changed: &mut BTreeMap<&'static str, usize>) -> Result<Vec<String>> {
    if rule.action == Action::Hide {
        // A site with a part left out (`a.example,~b.a.example##`) is a pattern for the one and an unless-domain for the other.
        let own = match (rule.filter.as_str(), rule.filter.strip_prefix(ANY_SUBDOMAIN).and_then(|f| f.strip_suffix("[/:]"))) {
            (".*", _) => String::new(),
            (_, Some(host)) => host.replace(r"\.", ".") + ",",
            (other, _) => return Err(format!("a hide rule for {other}").into()),
        };
        let site = own + &site_of(rule)?;
        return Ok(selectors(rule.selector.as_deref().unwrap_or_default()).into_iter().map(|s| format!("{site}##{s}")).collect());
    }
    if rule.action == Action::Ignore && rule.filter == ".*" && rule.types.is_empty() {
        // On a site, everything above it: `$generichide` stands between the general hiding and the sites' own, `$document` below all.
        let kind = if above_hiding { "generichide" } else { "document" };
        return Ok(rule.if_domain.iter().map(|site| format!("@@||{site}^${kind}")).collect());
    }
    let written = written_pattern(&rule.filter);
    let mut options: Vec<String> = Vec::new();
    let lifts = rule.action == Action::Ignore;
    let page_only = rule.types == ["document"] && if lifts { rule.top_frame != Some(false) } else { rule.top_frame == Some(true) };
    if page_only {
        options.push(if lifts || popups.contains(&written) { "popup" } else { "document" }.into());
    } else if rule.top_frame == Some(true) {
        // `$~subdocument`: only in the page's own frame. An engine knows no frames, so a load inside an iframe is blocked too.
        *changed.entry("top frame alone becomes every load but iframes").or_default() += 1;
        options.push("~subdocument".into());
        options.extend(TYPES.iter().filter(|(webkit, _)| !rule.types.is_empty() && !rule.types.iter().any(|t| t == webkit)).map(|(_, own)| format!("~{own}")));
    } else {
        if rule.top_frame == Some(false) && !rule.types.iter().any(|t| t == "document") {
            // `$subdocument`: any load inside an iframe. An engine knows the iframe's document alone.
            *changed.entry("any load in an iframe becomes the iframe's document").or_default() += 1;
            options.push("subdocument".into());
        }
        options.extend(rule.types.iter().filter_map(|t| match t.as_str() {
            // An exception without a frame reaches the page too.
            "document" if lifts && rule.top_frame.is_none() => Some("popup"),
            "document" => Some("subdocument"),
            "svg-document" => None,
            t => TYPES.iter().find(|(webkit, _)| *webkit == t).map(|(_, own)| *own),
        }).map(str::to_owned));
    }
    if important {
        options.push("important".into());
    }
    if let Some(first) = rule.first_party {
        options.push(if first { "~third-party" } else { "third-party" }.into());
    }
    if let Some(method) = &rule.method {
        options.push(format!("method={method}"));
    }
    let sites = site_of(rule)?;
    if !sites.is_empty() {
        options.push(format!("domain={}", sites.replace(',', "|")));
    }
    let start = if lifts { "@@" } else { "" };
    let end = if options.is_empty() { String::new() } else { format!("${}", options.join(",")) };
    // `$` cuts the options off, so a pattern that holds one needs them, even if they say nothing.
    let end = if end.is_empty() && written.contains('$') { "$third-party,~third-party".into() } else { end };
    if end == "$third-party,~third-party" {
        return Ok(vec![format!("{start}{written}$third-party"), format!("{start}{written}$~third-party")]);
    }
    Ok(vec![format!("{start}{written}{end}")])
}

const TYPES: [(&str, &str); 9] = [
    ("image", "image"), ("style-sheet", "stylesheet"), ("script", "script"), ("font", "font"), ("media", "media"), ("ping", "ping"),
    ("fetch", "xmlhttprequest"), ("websocket", "websocket"), ("other", "other"),
];

fn site_of(rule: &Rule) -> Result<String> {
    // `^[^:]+://+([^:/]+\.)?name\.[^/:]+([/:?#].*)?$` was written `name.*`.
    let named = |pattern: &String| -> Result<String> {
        let rest = pattern.strip_prefix(ANY_SUBDOMAIN).and_then(|r| r.strip_suffix(r"\.[^/:]+([/:?#].*)?$")).ok_or("a frame's address of another form")?;
        Ok(format!("{}.*", rest.replace(r"\.", ".")))
    };
    let mut sites = rule.if_domain.clone();
    for pattern in &rule.if_frame_url {
        sites.push(match named(pattern) {
            Ok(site) => site,
            // A plain site beside a `name.*` is written as an address too.
            Err(_) => plain_site(pattern).ok_or_else(|| format!("a frame's address of another form: {pattern}"))?,
        });
    }
    sites.extend(rule.unless_domain.iter().map(|d| format!("~{d}")));
    for pattern in &rule.unless_frame_url {
        sites.push(format!("~{}", named(pattern).or_else(|_| plain_site(pattern).ok_or("a frame's address of another form"))?));
    }
    Ok(sites.join(","))
}

fn plain_site(pattern: &str) -> Option<String> {
    let rest = pattern.strip_prefix(ANY_SUBDOMAIN)?;
    let host = rest.find("([/:").or_else(|| rest.find("[/:")).map(|at| &rest[..at])?;
    Some(host.replace(r"\.", "."))
}

/// The pattern as a filter list writes it, or the expression itself between slashes where no other form says the same.
pub fn written_pattern(filter: &str) -> String {
    let (mut out, mut rest) = match filter.strip_prefix(ANY_SUBDOMAIN) {
        Some(rest) => ("||".to_owned(), rest),
        None => match filter.strip_prefix('^') {
            Some(rest) => ("|".to_owned(), rest),
            None => (String::new(), filter),
        },
    };
    let whole = || format!("/{filter}/");
    while let Some(sign) = rest.chars().next() {
        let taken = if rest.starts_with("[/:&?]") {
            out.push('^');
            6
        } else if rest.starts_with("[/:]") {
            out.push('^');
            4
        } else if rest.starts_with(".*") {
            out.push('*');
            2
        } else if rest == "$" {
            out.push('|');
            1
        } else if sign == '\\' {
            let Some(next) = rest[1..].chars().next().filter(|c| !c.is_ascii_alphanumeric() && *c != '*' && *c != '^') else { return whole() };
            out.push(next);
            1 + next.len_utf8()
        } else if ".*+?()[]{}|^$".contains(sign) {
            return whole();
        } else {
            out.push(sign);
            sign.len_utf8()
        };
        rest = &rest[taken..];
        if rest.starts_with(['?', '*', '+']) {
            return whole();
        }
    }
    // A pattern between slashes would be read as an expression.
    if out.len() > 1 && out.starts_with('/') && out.ends_with('/') { format!("{out}*") } else { out }
}

/// The converter joined rules of one place into one selector list. Commas inside brackets, quotes and after a backslash stay.
pub fn selectors(all: &str) -> Vec<&str> {
    let (mut found, mut from, mut depth, mut quote, mut escaped) = (Vec::new(), 0, 0, None, false);
    for (at, sign) in all.char_indices() {
        if escaped {
            escaped = false;
            continue;
        }
        match (sign, quote) {
            ('\\', _) => escaped = true,
            (c, Some(q)) => if c == q { quote = None },
            ('"' | '\'', None) => quote = Some(sign),
            ('(' | '[', None) => depth += 1,
            (')' | ']', None) => depth -= 1,
            (',', None) if depth == 0 => {
                found.push(all[from..at].trim());
                from = at + 1;
            }
            _ => {}
        }
    }
    found.push(all[from..].trim());
    found
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn patterns_come_back() {
        for (filter, written) in [
            (r"a\.example[/:]", "||a.example^"), (r"a\.example\/x\?y=.*z", "||a.example/x?y=*z"), (r"a\.example\/$", "||a.example/|"),
        ] {
            assert_eq!(written_pattern(&format!("{ANY_SUBDOMAIN}{filter}")), written);
        }
        for (filter, written) in [
            (r"\/x\/", "/x/*"), (r"^http:\/\/r\.i", "|http://r.i"), ("[/:&?]utm=aff[/:&?]", "^utm=aff^"), (r"\?\[AQB\]&n", "?[AQB]&n"),
            (r"^wss?:\/\/.*\/x", r"/^wss?:\/\/.*\/x/"), (r"\.g\/[0-9]+", r"/\.g\/[0-9]+/"),
        ] {
            assert_eq!(written_pattern(filter), written);
        }
    }

    #[test]
    fn selector_lists_are_taken_apart_at_the_right_commas() {
        assert_eq!(selectors(r#".a, div[x="1,2"], .b:not(.c, .d), .e\,f"#), [".a", r#"div[x="1,2"]"#, ".b:not(.c, .d)", r".e\,f"]);
    }
}
