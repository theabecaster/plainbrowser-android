//! From the raw filter lists to the lines of the three engines, as the iPhone's `plain-blocklists` shares them out
//! (`tools/blocklists/Sources/plain-blocklists/main.swift` at the pin).

use std::borrow::Cow;
use std::collections::HashSet;

/// The header value for `key` ("! Version: ..."), from the first 40 lines.
pub fn header<'a>(key: &str, text: &'a str) -> Option<&'a str> {
    let start = format!("! {key}:");
    // For Swift "\r\n" is one sign and no "\n", so it does not end a line there.
    let mut lines = Vec::new();
    let mut from = 0;
    for (at, _) in text.match_indices('\n') {
        if at > 0 && text.as_bytes()[at - 1] == b'\r' {
            continue;
        }
        lines.push(&text[from..at]);
        from = at + 1;
        if lines.len() > 80 {
            break;
        }
    }
    lines.push(&text[from..]);
    lines.into_iter().filter(|l| !l.is_empty()).take(40).find_map(|l| l.strip_prefix(&start)).map(str::trim)
}

/// Swift's `Character.isNewline`.
fn is_newline(c: char) -> bool {
    matches!(c, '\n' | '\r' | '\u{0B}' | '\u{0C}' | '\u{85}' | '\u{2028}' | '\u{2029}')
}

/// Swift's `CharacterSet.whitespaces`: the space separators and the tab.
fn is_horizontal(c: char) -> bool {
    matches!(c, '\t' | ' ' | '\u{A0}' | '\u{1680}' | '\u{2000}'..='\u{200A}' | '\u{202F}' | '\u{205F}' | '\u{3000}')
}

/// The filter lines without comments, headers and `!#if` blocks.
pub fn rule_lines(text: &str) -> impl Iterator<Item = &str> {
    let mut depth = 0usize;
    text.split(is_newline).map(|raw| raw.trim_matches(is_horizontal)).filter(move |line| {
        if line.starts_with("!#if") {
            depth += 1;
            return false;
        }
        if line.starts_with("!#endif") {
            depth = depth.saturating_sub(1);
            return false;
        }
        depth == 0 && !line.is_empty() && !line.starts_with('!') && !line.starts_with('[')
    })
}

pub fn is_cosmetic(line: &str) -> bool {
    ["##", "#?#", "#$#", "#%#"].iter().any(|sign| line.contains(sign))
}

/// A line that takes something back from other lines. Every engine needs it, because it reaches only its own.
pub fn is_exception(line: &str) -> bool {
    line.starts_with("@@") || line.contains("#@")
}

/// One raw list. `cookie_banners`: its rules go into the engine of their own switch.
#[derive(Clone, Copy)]
pub struct List<'a> {
    pub text: &'a str,
    pub cookie_banners: bool,
}

/// Why a line of the lists is in no engine.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Left {
    /// It puts another file or header in place of the load. The iPhone has no rule for it, and blocking instead would break the page.
    Replaces,
    /// A pattern in full regular expression that WebKit cannot read, so the iPhone has no rule for it.
    Expression,
    /// It adds a style or a script to the page instead of hiding a part of it.
    NotHiding,
}

/// The lines of the three engines, one rule each.
#[derive(Default)]
pub struct Shares {
    /// Everything but whole pages and the Cookie List.
    pub network: String,
    /// The block rules for a page that a person opens.
    pub pages: String,
    /// The Cookie List's own rules, network and hiding.
    pub cookies: String,
    pub left: Vec<(Left, String)>,
}

/// Shares the lists out, in their order: a line that came before is skipped, an exception goes into every engine where it can lift something.
pub fn share_out(lists: &[List]) -> Shares {
    let mut shares = Shares::default();
    let mut seen = HashSet::new();
    for list in lists {
        for line in rule_lines(list.text) {
            if !seen.insert(line) {
                continue;
            }
            if let Some(why) = left_out(line) {
                shares.left.push((why, line.to_owned()));
                continue;
            }
            let written = readable(line);
            let (line, bad) = match without_badfilter(&written) {
                Some(line) => (Cow::from(line), ",badfilter"),
                None => (written, ""),
            };
            let line = &*line;
            if !bad.is_empty() && !line.starts_with("@@") {
                // It takes a block rule back, so it is written as that rule is, in every engine that may hold it.
                let block = Block::of(line);
                for engine in [&mut shares.network, &mut shares.cookies] {
                    block.others.iter().for_each(|rule| add(engine, &(rule.to_owned() + bad)));
                }
                block.page.iter().for_each(|rule| add(&mut shares.pages, &(rule.to_owned() + bad)));
            } else if is_exception(line) {
                let written = exception(line);
                if reaches_pages(&written) {
                    add(&mut shares.pages, &(written.clone() + bad));
                }
                let written = for_unknown_loads(&written) + bad;
                add(&mut shares.network, &written);
                add(&mut shares.cookies, &written);
            } else {
                let own = if list.cookie_banners { &mut shares.cookies } else { &mut shares.network };
                if is_cosmetic(line) {
                    add(own, line);
                    continue;
                }
                let block = Block::of(line);
                if let Some(rule) = block.others {
                    add(own, &rule);
                }
                // The iPhone splits only the blocking lists, so a cookie rule for whole pages never stops the page itself.
                if let Some(rule) = block.page.filter(|_| !list.cookie_banners) {
                    add(&mut shares.pages, &rule);
                }
            }
        }
    }
    shares
}

/// The line in a form that `adblock` reads as it is meant. Almost every line is that already.
fn readable(line: &str) -> Cow<'_, str> {
    if let Some(at) = line.find('#').filter(|_| is_cosmetic(line) || line.contains("#@")) {
        let (sites, rest) = line.split_at(at);
        return if sites.is_ascii() { line.into() } else { (sites.split(',').map(ascii_host).collect::<Vec<_>>().join(",") + rest).into() };
    }
    // It takes the port for a part of the host, and then no address has that host.
    let (start, body) = line.strip_prefix("@@").map_or(("", line), |body| ("@@", body));
    if let Some(body) = body.strip_prefix("||")
        && body[..body.find(['/', '^', '*', '$']).unwrap_or(body.len())].contains(':')
    {
        return format!("{start}{}", with_port(body)).into();
    }
    match cut(line) {
        (pattern, Some(options)) if options.contains(".*") => format!("{pattern}${}", options.split(',').map(written_out).collect::<Vec<_>>().join(",")).into(),
        _ => line.into(),
    }
}

/// `||host:port...` as an expression: that host and its subdomains at that port, as the iPhone's converter anchors it.
fn with_port(body: &str) -> String {
    let (pattern, options) = cut(body);
    let (pattern, end) = pattern.strip_suffix('|').map_or((pattern, ""), |p| (p, "$"));
    let mut written = String::from(r"/^[a-z]+:\/\/([^\/?#:]*\.)?");
    for sign in pattern.chars().map(|c| c.to_ascii_lowercase()) {
        match sign {
            '*' => written.push_str(".*"),
            '^' => written.push_str("([^a-z0-9_.%-]|$)"),
            '.' | '/' | '?' | '+' | '|' | '(' | ')' | '[' | ']' | '{' | '}' | '\\' | '$' => written.extend(['\\', sign]),
            _ => written.push(sign),
        }
    }
    // `cut` asks for the last `$`: the options must be there, and a rule for every type may say so.
    format!("{written}{end}/${}", options.unwrap_or("all"))
}

/// The line without that option, if it has it.
fn without_badfilter(line: &str) -> Option<String> {
    let (pattern, options) = cut(line);
    let rest: Vec<&str> = options?.split(',').filter(|o| *o != "badfilter").collect();
    if rest.len() == options?.split(',').count() || line.contains("#@") || is_cosmetic(line) {
        return None;
    }
    Some(if rest.is_empty() { pattern.to_owned() } else { format!("{pattern}${}", rest.join(",")) })
}

/// Endings for `domain=name.*`, which the crate reads in hide rules alone. The few lines that have it name shops and services with a site for
/// each country, so these are the endings of countries with such sites.
const ENDINGS: [&str; 44] = [
    "com", "de", "fr", "co.uk", "it", "es", "nl", "pl", "be", "at", "ch", "ie", "pt", "se", "dk", "fi", "no", "cz", "sk", "hu", "ro", "bg", "hr", "si", "gr",
    "lt", "lv", "ee", "lu", "eu", "net", "org", "ca", "com.au", "com.br", "com.mx", "com.tr", "co.nz", "co.za", "co.jp", "jp", "in", "us", "io",
];

fn written_out(option: &str) -> String {
    let Some(sites) = option.strip_prefix("domain=") else { return option.to_owned() };
    let all = sites.split('|').flat_map(|site| match site.strip_suffix(".*") {
        Some(name) => ENDINGS.iter().map(|end| format!("{name}.{end}")).collect(),
        None => vec![site.to_owned()],
    });
    format!("domain={}", all.collect::<Vec<_>>().join("|"))
}

/// A browser names a host in its ASCII form, and `adblock` has no table here to make it (Cargo.toml, `idna_adapter`).
fn ascii_host(host: &str) -> String {
    let label = |label: &str| match idna::punycode::encode_str(&label.to_lowercase()) {
        Some(written) if !label.is_ascii() => format!("xn--{written}"),
        _ => label.to_owned(),
    };
    let (not, host) = host.strip_prefix('~').map_or(("", host), |host| ("~", host));
    not.to_owned() + &host.split('.').map(label).collect::<Vec<_>>().join(".")
}

fn add(to: &mut String, line: &str) {
    to.push_str(line);
    to.push('\n');
}

/// The pattern and the options behind the last `$`, as `adblock` cuts them.
fn cut(line: &str) -> (&str, Option<&str>) {
    match line.rsplit_once('$') {
        Some((pattern, options)) => (pattern, Some(options)),
        None => (line, None),
    }
}

fn name(option: &str) -> &str {
    option.split_once('=').map_or(option, |(name, _)| name)
}

fn is_page(option: &str) -> bool {
    matches!(option, "document" | "doc" | "popup")
}

/// Whether the option names a type of load, negated or not.
fn is_type(option: &str) -> bool {
    matches!(
        option.trim_start_matches('~'),
        "document" | "doc" | "popup" | "subdocument" | "frame" | "script" | "image" | "stylesheet" | "css" | "font" | "media" | "object"
            | "object-subrequest" | "other" | "ping" | "beacon" | "xmlhttprequest" | "xhr" | "websocket" | "all"
    )
}

fn left_out(line: &str) -> Option<Left> {
    if line.contains("#$#") || line.contains("#%#") || line.contains("##+js(") {
        return Some(Left::NotHiding);
    }
    if is_cosmetic(line) || line.contains("#@") {
        return None;
    }
    let (pattern, options) = cut(line);
    let replaces = |o: &str| matches!(name(o), "redirect" | "redirect-rule" | "rewrite" | "csp" | "removeparam");
    if options.is_some_and(|all| all.split(',').any(replaces)) {
        return Some(Left::Replaces);
    }
    let body = pattern.trim_start_matches("@@");
    (body.len() > 1 && body.starts_with('/') && body.ends_with('/') && !webkit_reads(body)).then_some(Left::Expression)
}

/// WebKit's patterns have no counts, no choices and no classes with a letter.
fn webkit_reads(expression: &str) -> bool {
    let mut signs = expression.chars();
    while let Some(sign) = signs.next() {
        match sign {
            '{' | '|' => return false,
            '\\' if signs.next().is_some_and(|c| c.is_ascii_alphanumeric()) => return false,
            _ => {}
        }
    }
    true
}

/// A block line in the two engines that a page and its loads ask.
struct Block {
    others: Option<String>,
    page: Option<String>,
}

impl Block {
    /// `$document` and `$popup` are one type for the iPhone: a document, in the top frame or an iframe. A line with that type alone stops
    /// the page and its iframes. With other types beside it, it never stops the page itself (`isPageBlock`, `protectTopFrameDocuments`).
    fn of(line: &str) -> Block {
        let (pattern, options) = cut(line);
        let mut all: Vec<&str> = options.map_or(Vec::new(), |o| o.split(',').collect());
        // The crate knows no `~document`. For the iPhone it is no document at all, and the page itself is never asked here.
        if all.iter().any(|o| matches!(*o, "~document" | "~doc")) {
            all.retain(|o| !matches!(*o, "~document" | "~doc" | "~subdocument"));
            all.insert(0, "~subdocument");
            return Block { others: Some(format!("{pattern}${}", all.join(","))), page: None };
        }
        if !all.iter().any(|o| is_type(o)) {
            return Block { others: Some(with(line, "all")), page: None };
        }
        if !all.iter().any(|o| is_page(o)) {
            return Block { others: Some(line.to_owned()), page: None };
        }
        let types: Vec<&str> = all.iter().copied().filter(|o| is_type(o) && !is_page(o)).collect();
        let rest: Vec<&str> = all.iter().copied().filter(|o| !is_type(o)).collect();
        let write = |types: &[&str]| format!("{pattern}${}", [types, &rest].concat().join(","));
        if types.is_empty() {
            Block { others: Some(write(&["subdocument"])), page: Some(write(&["document"])) }
        } else if types.contains(&"subdocument") {
            Block { others: Some(write(&types)), page: None }
        } else {
            Block { others: Some(write(&[&["subdocument"], types.as_slice()].concat())), page: None }
        }
    }
}

/// The line with one option more.
fn with(line: &str, option: &str) -> String {
    format!("{line}{}{option}", if cut(line).1.is_some() { "," } else { "$" })
}

/// `Kind::Unknown` is asked as a pop-up, a type that no load has here. A block line for every type has it through `$all`, one that names
/// types does not. An exception gets it whatever it names: the load could be that. One for a whole document cannot be meant.
fn for_unknown_loads(exception: &str) -> String {
    let (_, options) = cut(exception);
    let all: Vec<&str> = options.map_or(Vec::new(), |o| o.split(',').collect());
    if exception.contains("#@") || all.iter().any(|o| matches!(name(o), "generichide" | "ghide")) {
        return exception.to_owned();
    }
    let types: Vec<&&str> = all.iter().filter(|o| is_type(o)).collect();
    if types.is_empty() {
        with(exception, "all")
    } else if types.iter().all(|o| matches!(**o, "document" | "doc")) || types.iter().any(|o| **o == "all") {
        exception.to_owned()
    } else {
        with(exception, "popup")
    }
}

/// An exception as the engines need it.
fn exception(line: &str) -> String {
    if line.contains("#@") {
        return line.to_owned();
    }
    let (pattern, Some(options)) = cut(line) else { return line.to_owned() };
    // `$document` alone frees everything on the page: the converter writes it as a rule for any address on that site.
    if matches!(options, "document" | "doc")
        && let Some(host) = pattern.strip_prefix("@@||").and_then(|p| p.strip_suffix('^'))
        && is_host(host)
    {
        return format!("@@*$domain={host}");
    }
    let all: Vec<&str> = options.split(',').collect();
    if !all.contains(&"popup") {
        return line.to_owned();
    }
    let mut written = vec!["document", "subdocument"];
    written.extend(all.into_iter().filter(|o| !is_page(o) && *o != "subdocument"));
    format!("{pattern}${}", written.join(","))
}

fn is_host(text: &str) -> bool {
    !text.is_empty() && text.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-')
}

/// Whether a written exception can lift the block of a page that a person opens. `adblock` would let one for scripts alone do it too.
fn reaches_pages(line: &str) -> bool {
    if line.contains("#@") {
        return false;
    }
    let (_, options) = cut(line);
    let all: Vec<&str> = options.map_or(Vec::new(), |o| o.split(',').collect());
    if all.iter().any(|o| matches!(name(o), "generichide" | "ghide")) {
        return false;
    }
    let types: Vec<&&str> = all.iter().filter(|o| is_type(o)).collect();
    types.is_empty() || types.iter().any(|o| matches!(**o, "document" | "doc" | "all")) || types.iter().all(|o| o.starts_with('~'))
}
