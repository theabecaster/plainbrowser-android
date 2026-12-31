//! Android's engines against the iPhone's compiled lists. The iPhone's raw lists of that day are gone, so the engines are built from its
//! compiled rules turned back into lines (`restore`). Nothing here is about the lists the app ships.
//!
//! Needs `tools/blocklists/compiled.sh <iOS repo>` first: `cargo test --profile quick -p blocklists --test parity -- --ignored --nocapture`.

use adblock::request::Request;
use blocker::lists::List as Raw;
use blocker::{Decision, EngineSet, HideRules, Kind, Switches};
use blocklists::restore::{Restored, restore, selectors};
use blocklists::webkit::{Action, List, Load, Rule};
use blocklists::{COMPILED, compiled, read, sample};
use serde_json::Value;
use std::collections::{BTreeMap, BTreeSet, HashSet};
use std::path::PathBuf;
use std::sync::OnceLock;

const ON: Switches = Switches { content_blocking: true, cookie_banner_blocking: true, opened_anyway: false };

fn root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../..")
}

/// The iPhone: WebKit with the compiled lists that a page has.
struct Phone {
    rules: Vec<Vec<Rule>>,
    lists: Vec<List>,
}

impl Phone {
    fn attached(&self, on: Switches) -> impl Iterator<Item = &List> {
        COMPILED.iter().zip(&self.lists).filter(move |(name, _)| match **name {
            "blocklist-pages" => on.content_blocking && !on.opened_anyway,
            "blocklist-cookies-01" => on.cookie_banner_blocking,
            _ => on.content_blocking,
        }).map(|(_, list)| list)
    }

    fn blocks(&self, load: &Load, on: Switches) -> bool {
        self.attached(on).any(|list| list.blocks(load))
    }

    /// What is hidden once a page and its loads are there. `before`: the page that the tab showed before it.
    fn hides(&self, page: &str, before: &str, loads: &[Load], on: Switches) -> BTreeSet<&str> {
        let own = Load { url: page, kind: "document", page, frame: before, top_frame: true };
        let all = || std::iter::once(&own).chain(loads);
        self.attached(on).flat_map(|list| all().flat_map(|load| list.hides(load))).flat_map(selectors).collect()
    }

    /// The same without the accidents of WebKit's, which asks the hide rules at every load: a page that loads nothing, a page judged by the
    /// one before it, and an exception for the page's own loads that lifts hiding too until another host is asked.
    fn means_to_hide(&self, page: &str, on: Switches) -> BTreeSet<&str> {
        let picture = "https://pictures.example.net/one-that-no-rule-names";
        self.hides(page, page, &[Load { url: picture, kind: "image", page, frame: page, top_frame: true }], on)
    }
}

struct Both {
    phone: Phone,
    restored: Restored,
    engines: EngineSet,
    /// Every class and id that a general rule names.
    names: (Vec<String>, Vec<String>),
}

fn both() -> &'static Both {
    static BOTH: OnceLock<Both> = OnceLock::new();
    BOTH.get_or_init(|| {
        let rules = compiled(&root().join("build/compiled-lists")).expect("run tools/blocklists/compiled.sh first");
        assert_eq!(rules.iter().map(Vec::len).sum::<usize>(), 141_715);
        let raw = read(&root().join("tools/blocklists/raw/easylist.txt")).unwrap() + &read(&root().join("tools/blocklists/raw/easyprivacy.txt")).unwrap();
        let popups = raw.lines().filter_map(|l| l.rsplit_once('$')).filter(|(_, o)| o.split(',').any(|o| o == "popup")).map(|(p, _)| p.trim_start_matches("@@").to_owned()).collect();
        let restored = restore(&rules, &popups).unwrap();
        let text = |lines: &[String]| lines.join("\n");
        let engines = EngineSet::from_lists(&[
            Raw { text: &text(&restored.blocking), cookie_banners: false },
            Raw { text: &text(&restored.cookies), cookie_banners: true },
        ]);
        let mut names = (BTreeSet::new(), BTreeSet::new());
        for selector in rules.iter().flatten().filter_map(|r| r.selector.as_deref()).flat_map(selectors) {
            match selector.as_bytes()[0] {
                b'.' => names.0.insert(name_in(&selector[1..])),
                b'#' => names.1.insert(name_in(&selector[1..])),
                _ => false,
            };
        }
        let lists = rules.iter().cloned().map(List::new).collect();
        Both { phone: Phone { rules, lists }, restored, engines, names: (names.0.into_iter().collect(), names.1.into_iter().collect()) }
    })
}

/// The class or id at the start of a selector, as the page has it: without the escapes of CSS.
fn name_in(selector: &str) -> String {
    let (mut name, mut rest) = (String::new(), selector);
    while let Some(sign) = rest.chars().next() {
        rest = &rest[sign.len_utf8()..];
        if sign == '\\' {
            let digits = rest.bytes().take(6).take_while(u8::is_ascii_hexdigit).count();
            if digits > 0 {
                name.extend(char::from_u32(u32::from_str_radix(&rest[..digits], 16).unwrap()));
                rest = rest[digits..].strip_prefix(' ').unwrap_or(&rest[digits..]);
            } else if let Some(own) = rest.chars().next() {
                name.push(own);
                rest = &rest[own.len_utf8()..];
            }
        } else if sign.is_ascii_alphanumeric() || "-_".contains(sign) || !sign.is_ascii() {
            name.push(sign);
        } else {
            break;
        }
    }
    name
}

fn kind(webkit: &str) -> Kind {
    match webkit {
        "document" => Kind::Frame,
        "script" => Kind::Script,
        "image" => Kind::Image,
        "style-sheet" => Kind::Style,
        "font" => Kind::Font,
        "media" => Kind::Media,
        "fetch" => Kind::Fetch,
        "ping" => Kind::Ping,
        "websocket" => Kind::WebSocket,
        "other" => Kind::Other,
        "svg-document" => Kind::Image,
        _ => panic!("a type nobody knows: {webkit}"),
    }
}

/// What Plain on Android hides on a page that has these names, as the script will ask for it.
fn hidden(engines: &EngineSet, page: &str, on: Switches, classes: &[String], ids: &[String]) -> BTreeSet<String> {
    let mut all = BTreeSet::new();
    for (cookies, rules) in engines.hide_rules(page, on).unwrap().into_iter().enumerate() {
        let Some(HideRules { selectors, by_name, exceptions }) = rules else { continue };
        all.extend(selectors);
        if by_name {
            all.extend(engines.hide_by_name(cookies == 1, classes.iter().map(String::as_str), ids.iter().map(String::as_str), &exceptions));
        }
    }
    all
}

/// Whether a selector takes a `div` in the page's body that has this one class or id and nothing else.
fn takes(selector: &str, name: &str) -> bool {
    let (sign, word) = name.split_at(1);
    let mut rest = selector.strip_prefix("div").unwrap_or(selector);
    if rest.is_empty() || rest.contains([' ', '>', '+', '~', ':']) && !rest.contains('"') {
        return false;
    }
    while !rest.is_empty() {
        let end = if rest.starts_with('[') { rest.find(']').map_or(rest.len(), |at| at + 1) } else { rest[1..].find(['.', '#', '[', ':', ' ']).map_or(rest.len(), |at| at + 1) };
        let part = &rest[..end];
        let fits = match part.as_bytes()[0] {
            b'[' => {
                let inside = &part[1..part.len() - 1];
                let (key, value) = inside.split_once('=').unwrap_or((inside, ""));
                let value = value.trim_matches(['"', '\'']);
                let same = key.trim_end_matches(['^', '*', '$', '~', '|']) == if sign == "." { "class" } else { "id" };
                same && match key.as_bytes()[key.len() - 1] {
                    b'^' => word.starts_with(value),
                    b'*' => word.contains(value),
                    b'$' => word.ends_with(value),
                    b'~' => word == value,
                    _ => !inside.contains('=') || word == value,
                }
            }
            _ => part == name,
        };
        if !fits {
            return false;
        }
        rest = &rest[end..];
    }
    true
}

struct Vectors {
    pages: Value,
    opened: Value,
}

fn vectors() -> Vectors {
    let get = |name: &str| serde_json::from_str(&read(&root().join("contract/vectors/browser").join(name)).unwrap()).unwrap();
    Vectors { pages: get("blocking-cases.json"), opened: get("page-protection.json") }
}

/// Asks one side every question of the vectors, and gives back the ones it answers otherwise than WebKit did, and how many there were.
fn asked(blocks: impl Fn(&Load, Switches) -> bool, hides: impl Fn(&str, &str, &[Load], Switches, &str) -> bool) -> (Vec<String>, usize) {
    let Vectors { pages, opened } = vectors();
    let (mut wrong, mut count) = (Vec::new(), 0);
    let mut one = |what: String, ours: bool, theirs: &Value| {
        count += 1;
        if ours != theirs.as_bool().expect("an answer") {
            wrong.push(format!("{what}: {ours}, WebKit {theirs}"));
        }
    };
    let text = |v: &Value| v.as_str().unwrap().to_owned();
    let mut before = String::new();
    for case in pages["pages"].as_array().unwrap() {
        let page = text(&case["page"]);
        let on = Switches { content_blocking: case["content_blocking"].as_bool().unwrap(), cookie_banner_blocking: case["cookie_banners_blocked"].as_bool().unwrap(), opened_anyway: false };
        let told = case["loads"].as_array().unwrap();
        let word = |load: &'_ Value, key: &str| load[key].as_str().unwrap().to_owned();
        let words: Vec<(String, String)> = told.iter().map(|load| (word(load, "url"), word(load, "kind"))).collect();
        let loads: Vec<Load> = words.iter().map(|(url, kind)| Load { url, kind, page: &page, frame: if kind == "document" { "" } else { &page }, top_frame: kind != "document" }).collect();
        for (load, answer) in loads.iter().zip(told) {
            one(format!("{page} loads {} {}", load.kind, load.url), blocks(load, on), &answer["blocked"]);
        }
        for shown in case["shows"].as_array().unwrap() {
            let name = text(&shown["name"]);
            one(format!("{page} hides {name}"), hides(&page, &before, &loads, on, &name), &shown["hidden"]);
        }
        before = page;
    }
    for case in opened["pages"].as_array().unwrap() {
        let url = text(&case["url"]);
        let top = Load { url: &url, kind: "document", page: &url, frame: "", top_frame: true };
        one(format!("{url} opens"), !blocks(&top, ON), &case["opens"]);
        one(format!("{url} opens anyway"), !blocks(&top, Switches { opened_anyway: true, ..ON }), &case["opens_after_open_anyway"]);
        one(format!("{url} opens without blocking"), !blocks(&top, Switches { content_blocking: false, ..ON }), &case["opens_with_content_blocking_off"]);
        one(format!("{url} in an iframe"), !blocks(&Load { page: "https://www.example.org/", top_frame: false, ..top }, ON), &case["loads_as_an_iframe"]);
    }
    (wrong, count)
}

fn android_blocks(engines: &EngineSet, load: &Load, on: Switches) -> bool {
    let kind = if load.kind == "document" && load.top_frame { Kind::Page } else { kind(load.kind) };
    engines.decide(load.url, load.page, kind, on).unwrap() != Decision::Load
}

/// What WebView 159 lets the app know of the same load (LoadKind.kt; seen on a phone, docs/research/blocker-2026-12-28.md): `Accept` names
/// images, styles and iframes, and the address's ending some of the others. `None`: it does not show the load at all.
fn kind_on_webview(load: &Load) -> Option<Kind> {
    let known = if load.kind == "document" && load.top_frame { Kind::Page } else { kind(load.kind) };
    Some(match known {
        Kind::Page | Kind::Frame | Kind::Image | Kind::Style => known,
        Kind::WebSocket => return None,
        _ => match load.url.split(['?', '#']).next().unwrap().rsplit('/').next().unwrap().rsplit_once('.').map(|(_, end)| end.to_ascii_lowercase()).as_deref() {
            Some("js" | "mjs") => Kind::Script,
            Some("css") => Kind::Style,
            Some("woff" | "woff2" | "ttf" | "otf") => Kind::Font,
            Some("png" | "gif" | "jpg" | "jpeg" | "webp" | "avif" | "svg" | "ico") => Kind::Image,
            Some("mp4" | "webm" | "mp3" | "m4a" | "ogg") => Kind::Media,
            _ => Kind::Unknown,
        },
    })
}

fn webview_blocks(engines: &EngineSet, load: &Load, on: Switches) -> bool {
    kind_on_webview(load).is_some_and(|kind| engines.decide(load.url, load.page, kind, on).unwrap() != Decision::Load)
}

/// The judge first: where nobody asked WebKit, it speaks for it.
#[test]
#[ignore = "needs compiled.sh"]
fn the_judge_gives_webkits_answers() {
    let phone = &both().phone;
    let (wrong, count) = asked(|load, on| phone.blocks(load, on), |page, before, loads, on, name| phone.hides(page, before, loads, on).iter().any(|s| takes(s, name)));
    assert_eq!(wrong, [String::new(); 0]);
    println!("judge: {count} answers of WebKit, all the same");
}

/// The iPhone's answers that come from the way the vectors were asked: in a tab that had another page before, on pages that load nothing.
/// Each is named with what the judge says it would be on a page with one picture that is loaded anew, and Android must say that.
#[test]
#[ignore = "needs compiled.sh"]
fn the_engines_give_webkits_answers() {
    let Both { phone, engines, .. } = both();
    let accidents = std::cell::RefCell::new([0, 0]);
    let (wrong, count) = asked(
        |load, on| android_blocks(engines, load, on),
        |page, before, loads, on, name| {
            let own = vec![name[1..].to_owned()];
            let (classes, ids): (&[String], &[String]) = if name.starts_with('.') { (&own, &[]) } else { (&[], &own) };
            let ours = hidden(engines, page, on, classes, ids).iter().any(|s| takes(s, name));
            let there = |all: BTreeSet<&str>| all.iter().any(|s| takes(s, name));
            let theirs = there(phone.hides(page, before, loads, on));
            if ours == theirs || ours != there(phone.means_to_hide(page, on)) {
                return ours;
            }
            // Only the page before is put right: does that alone explain it?
            let by_the_page_before = there(phone.hides(page, page, loads, on)) == ours;
            accidents.borrow_mut()[usize::from(by_the_page_before)] += 1;
            theirs
        },
    );
    let [no_loads, page_before] = accidents.into_inner();
    println!("engines: {count} answers of WebKit, {} others; {no_loads} because the page loads nothing, {page_before} because of the page before:\n{}", wrong.len(), wrong.join("\n"));
    assert_eq!(wrong, [String::new(); 0]);
    assert_eq!((count, no_loads, page_before), (592, 34, 5));
}

/// The same loads with what WebView tells of them. Each difference is a load that the iPhone blocks and WebView's arm cannot, or the reverse.
#[test]
#[ignore = "needs compiled.sh"]
fn what_webview_does_not_tell_costs_this_much() {
    let engines = &both().engines;
    let (all, _) = asked(|_, _| false, |_, _, _, _, _| false);
    let blocked = all.iter().filter(|l| l.contains(" loads ") && l.ends_with("WebKit true")).count();
    let (wrong, _) = asked(|load, on| webview_blocks(engines, load, on), |_, _, _, _, _| false);
    let wrong: Vec<&String> = wrong.iter().filter(|l| !l.contains(" hides ")).collect();
    println!("vectors as WebView shows them: WebKit blocks {blocked} loads, {} answers differ:", wrong.len());
    wrong.iter().for_each(|w| println!("      {w}"));
    assert_eq!((blocked, wrong.len()), (73, 6));
}

/// The proposal of docs/research/blocker-2026-12-28.md, section 7: what WebView names no type for is asked as a script, a fetch and a beacon, and
/// stopped if one of them says so. Built nowhere. Gives the answer of today and that one, or nothing for a load that has a type.
fn without_a_type(engines: &EngineSet, load: &Load, on: Switches) -> Option<(bool, bool)> {
    let stops = |kind| engines.decide(load.url, load.page, kind, on).unwrap() != Decision::Load;
    (kind_on_webview(load) == Some(Kind::Unknown)).then(|| (stops(Kind::Unknown), [Kind::Script, Kind::Fetch, Kind::Ping].into_iter().any(stops)))
}

/// Loads without a type, of one true type: how many the iPhone blocks, how many of those load today and with the proposal, and how many the
/// iPhone lets through that are stopped today and with the proposal.
#[derive(Default, Clone, Copy, Debug, PartialEq)]
struct Untyped {
    asked: usize,
    blocked: usize,
    missed: [usize; 2],
    wrongly: [usize; 2],
}

impl Untyped {
    fn add(&mut self, theirs: bool, (today, proposal): (bool, bool)) {
        self.asked += 1;
        self.blocked += usize::from(theirs);
        for (n, ours) in [today, proposal].into_iter().enumerate() {
            self.missed[n] += usize::from(theirs && !ours);
            self.wrongly[n] += usize::from(!theirs && ours);
        }
    }
}

/// What the proposal would stop that the iPhone does not: over the loads of the vectors, and over each rule's own address, asked as every type
/// that WebView may not name.
#[test]
#[ignore = "needs compiled.sh"]
fn a_load_without_a_type_asked_as_three() {
    let Both { phone, engines, .. } = both();
    let seen = std::cell::RefCell::new((BTreeMap::<String, Untyped>::new(), Vec::new()));
    // In the vectors the judge has WebKit's answers (the first test).
    asked(
        |load, on| {
            let theirs = phone.blocks(load, on);
            // The questions of page-protection.json are pages and iframes: they have a type.
            if let Some(ours) = without_a_type(engines, load, on) {
                let (rows, wrong) = &mut *seen.borrow_mut();
                rows.entry(load.kind.to_owned()).or_default().add(theirs, ours);
                if !theirs && ours.1 {
                    wrong.push(format!("{} {} on {}", load.kind, load.url, load.page));
                }
            }
            theirs
        },
        |_, _, _, _, _| false,
    );
    let (rows, wrong) = seen.into_inner();
    println!("vectors, the loads that WebView names no type for:");
    rows.iter().for_each(|(kind, row)| println!("  {kind}: {row:?}"));
    println!("  stopped by the proposal and not on the iPhone: {wrong:?}");
    let row = |asked, blocked, missed, wrongly| Untyped { asked, blocked, missed, wrongly };
    assert_eq!((&rows["fetch"], &rows["script"], rows.len(), wrong.len()), (&row(15, 8, [6, 0], [0, 0]), &row(1, 0, [0, 0], [0, 0]), 2, 0));

    const KINDS: [&str; 6] = ["script", "fetch", "ping", "other", "font", "media"];
    let mut once = HashSet::new();
    let addresses: Vec<(String, String)> = COMPILED.iter().zip(&phone.rules).filter(|(n, _)| **n != "blocklist-pages").flat_map(|(_, all)| all)
        .filter(|r| r.action != Action::Hide).filter_map(|r| sample::address(&r.filter, "www.example.net").map(|url| (page_for(r, &url), url)))
        .filter(|one| once.insert(one.clone())).collect();
    let parts: Vec<([Untyped; 6], Vec<String>)> = std::thread::scope(|threads| {
        let all: Vec<_> = addresses.chunks(addresses.len().div_ceil(4)).map(|part| threads.spawn(move || {
            let (mut rows, mut some) = ([Untyped::default(); 6], Vec::new());
            for (page, url) in part {
                for (row, kind) in rows.iter_mut().zip(KINDS) {
                    let load = Load { url, kind, page, frame: page, top_frame: true };
                    let Some(ours) = without_a_type(engines, &load, ON) else { continue };
                    let theirs = phone.blocks(&load, ON);
                    row.add(theirs, ours);
                    if !theirs && ours.1 && !ours.0 && some.len() < 12 {
                        some.push(format!("{kind} {url} on {page}"));
                    }
                }
            }
            (rows, some)
        })).collect();
        all.into_iter().map(|t| t.join().unwrap()).collect()
    });
    println!("rules: {} addresses, those that WebView names no type for:", addresses.len());
    for (n, kind) in KINDS.into_iter().enumerate() {
        let mut all = Untyped::default();
        for (rows, _) in &parts {
            let one = rows[n];
            all.asked += one.asked;
            all.blocked += one.blocked;
            for n in 0..2 {
                all.missed[n] += one.missed[n];
                all.wrongly[n] += one.wrongly[n];
            }
        }
        println!("  as {kind}: {all:?}");
        let (blocked, missed, wrongly) = [
            (103_053, [714, 0], [2, 390]), (102_734, [395, 0], [2, 709]), (102_910, [571, 0], [2, 533]), (102_844, [505, 0], [2, 599]),
            (102_840, [501, 0], [2, 603]), (102_838, [499, 5], [2, 610]),
        ][n];
        assert_eq!(all, row(106_108, blocked, missed, wrongly), "{kind}");
    }
    parts.iter().flat_map(|(_, some)| some).for_each(|one| println!("      {one}"));

    // The time on this computer, taking turns, each address once before.
    let times = |kinds: &[Kind]| {
        let mut all: Vec<f64> = addresses.iter().step_by(23).map(|(page, url)| {
            let from = std::time::Instant::now();
            for kind in kinds {
                if engines.decide(url, page, *kind, ON).unwrap() != Decision::Load {
                    break;
                }
            }
            from.elapsed().as_secs_f64() * 1e6
        }).collect();
        all.sort_by(f64::total_cmp);
        format!("median {:.2} us, p95 {:.2} us, p99 {:.2} us", all[all.len() / 2], all[all.len() * 95 / 100], all[all.len() * 99 / 100])
    };
    for round in 0..4 {
        let (one, three) = (times(&[Kind::Unknown]), times(&[Kind::Script, Kind::Fetch, Kind::Ping]));
        if round > 0 {
            println!("host time, {} addresses: one question {one}; three {three}", addresses.len().div_ceil(23));
        }
    }
    // The control: with the true type nothing differs, so what is counted above comes from the missing type.
    let (typed, _) = asked(|load, on| android_blocks(engines, load, on), |_, _, _, _, _| false);
    assert!(typed.iter().all(|l| l.contains(" hides ")), "{typed:?}");
    assert_eq!(rows.values().map(|r| r.missed[0]).sum::<usize>(), 6);
}

/// Differences by reason, with the first few of each.
#[derive(Default)]
struct Differences(BTreeMap<String, (usize, Vec<String>)>);

impl Differences {
    fn add(&mut self, reason: String, what: String) {
        let one = self.0.entry(reason).or_default();
        one.0 += 1;
        if one.1.len() < 6 {
            one.1.push(what);
        }
    }

    fn print(&self) {
        for (reason, (count, some)) in &self.0 {
            println!("  {count} {reason}");
            some.iter().for_each(|s| println!("      {s}"));
        }
    }
}

fn page_for(rule: &Rule, url: &str) -> String {
    let site = |host: &str| format!("https://{host}/");
    // A rule for `name.*` is asked on a site of that name.
    let by_name = rule.if_frame_url.iter().find(|p| p.contains("[^/:]+(")).or(rule.if_frame_url.first());
    if let Some(own) = by_name.and_then(|p| sample::address(&p.replace("[^/:]+(", "de("), "")) {
        return own.trim_end_matches('/').to_owned() + "/";
    }
    if let Some(own) = rule.if_domain.first() {
        return site(own);
    }
    if rule.first_party == Some(true) {
        return site(url.split("://").nth(1).unwrap_or(url).split(['/', '?', ':']).next().unwrap());
    }
    site("www.example.org")
}

/// `$document` and `$popup`: each of the iPhone's rules for pages gets an address of its own, asked as a page and as an iframe.
#[test]
#[ignore = "needs compiled.sh"]
fn every_page_rule_decides_as_on_the_iphone() {
    let Both { phone, restored, engines, .. } = both();
    let pages = &phone.rules[COMPILED.iter().position(|n| *n == "blocklist-pages").unwrap()];
    let popups: HashSet<&str> = restored.blocking.iter().filter(|l| !l.contains("##")).filter_map(|l| l.rsplit_once('$')).filter(|(_, o)| o.split(',').any(|o| o == "popup")).map(|(p, _)| p).collect();
    let (mut found, mut asked, mut stopped, mut from_popup, mut not_asked) = (Differences::default(), 0, 0, 0, Vec::new());
    let (mut not_for_itself, mut excepted, mut framed_too) = (0, 0, 0);
    for rule in pages.iter().filter(|r| r.action == Action::Block) {
        let Some(url) = sample::address(&rule.filter, "www.example.net") else {
            not_asked.push(rule.filter.as_str());
            continue;
        };
        asked += 1;
        from_popup += usize::from(popups.contains(blocklists::restore::written_pattern(&rule.filter).as_str()));
        let top = Load { url: &url, kind: "document", page: &url, frame: &url, top_frame: true };
        let (theirs, ours) = (phone.blocks(&top, ON), engines.decide(&url, "", Kind::Page, ON).unwrap());
        // The rule by itself, so an address that misses it cannot pass for one that is let through.
        let alone = List::new(vec![rule.clone()]);
        let (as_page, page) = (alone.blocks(&top), page_for(rule, &url));
        assert!(as_page || alone.blocks(&Load { page: &page, frame: "", ..top }), "{url} is no address for {rule:?}");
        match (theirs, as_page) {
            (true, _) => stopped += 1,
            (false, true) => excepted += 1,
            (false, false) => not_for_itself += 1,
        }
        assert!(matches!(ours, Decision::Load | Decision::Pages), "{ours:?} stopped the page {url}");
        if theirs != (ours == Decision::Pages) {
            found.add(format!("as a page: ours {ours:?}, theirs {theirs}"), format!("{url} for {rule:?}"));
        }
        let framed = Load { page: &page, frame: "", top_frame: false, ..top };
        let (theirs, ours) = (phone.blocks(&framed, ON), android_blocks(engines, &framed, ON));
        framed_too += usize::from(theirs);
        if theirs != ours {
            found.add(format!("as an iframe: ours {ours}, theirs {theirs}"), format!("{url} on {} for {rule:?}", framed.page));
        }
    }
    println!("page rules: {asked} asked, {stopped} stop their page on the iPhone, {from_popup} came from $popup; {excepted} are let through by an exception, {not_for_itself} are for other sites' pages alone; {framed_too} are stopped as an iframe; no request has an address for {not_asked:?}");
    found.print();
    assert!(found.0.is_empty());
    assert_eq!((asked, not_asked.len(), stopped, excepted + not_for_itself), (2_902, 6, 2_817, 85));
}

fn name_of(kind: &str) -> &'static str {
    ["document", "script", "image", "style-sheet", "font", "media", "fetch", "ping", "websocket", "other"].into_iter().find(|k| *k == kind).unwrap_or("svg-document")
}

#[test]
#[ignore = "needs compiled.sh"]
fn every_other_rule_decides_as_on_the_iphone() {
    let Both { phone, engines, .. } = both();
    let rules: Vec<(&str, &Rule)> = COMPILED.iter().zip(&phone.rules).filter(|(n, _)| **n != "blocklist-pages")
        .flat_map(|(n, all)| all.iter().map(move |r| (*n, r))).filter(|(_, r)| r.action != Action::Hide).collect();
    let mut seen = HashSet::new();
    let rules: Vec<_> = rules.into_iter().filter(|(_, r)| seen.insert(format!("{r:?}"))).collect();
    type Seen = BTreeMap<&'static str, [usize; 3]>;
    let parts: Vec<(usize, usize, Vec<&str>, Differences, Seen)> = std::thread::scope(|threads| {
        let all: Vec<_> = rules.chunks(rules.len().div_ceil(4)).map(|part| threads.spawn(move || {
            let (mut asked, mut inside_iframes, mut not_asked, mut found, mut seen) = (0, 0, Vec::new(), Differences::default(), Seen::new());
            for (list, rule) in part {
                let Some(url) = sample::address(&rule.filter, "www.example.net") else {
                    not_asked.push(rule.filter.as_str());
                    continue;
                };
                let page = page_for(rule, &url);
                let kinds: Vec<&str> = if rule.types.is_empty() { vec!["script", "image", "document"] } else { rule.types.iter().map(String::as_str).filter(|t| *t != "svg-document").collect() };
                for kind in kinds {
                    let load = Load { url: &url, kind, page: &page, frame: &page, top_frame: kind != "document" };
                    let (theirs, ours) = (phone.blocks(&load, ON), android_blocks(engines, &load, ON));
                    asked += 1;
                    let there = webview_blocks(engines, &load, ON);
                    let row = seen.entry(name_of(kind)).or_default();
                    row[0] += usize::from(ours);
                    row[1] += usize::from(ours && !there);
                    row[2] += usize::from(!ours && there);
                    if theirs != ours && rule.top_frame == Some(false) && !rule.types.iter().any(|t| t == "document") {
                        // `$script,subdocument`, whose two readings differ. They are counted by themselves.
                        inside_iframes += 1;
                    } else if theirs != ours {
                        found.add(format!("{:?} types {} {:?} top {:?} party {:?}: ours {ours}", rule.action, rule.types.join(","), if rule.if_domain.is_empty() { "" } else { "on a site" }, rule.top_frame, rule.first_party),
                            format!("{list} {kind} {url} on {page} for {}", rule.filter));
                    }
                }
            }
            (asked, inside_iframes, not_asked, found, seen)
        })).collect();
        all.into_iter().map(|t| t.join().unwrap()).collect()
    });
    let mut found = Differences::default();
    let (mut asked, mut inside_iframes, mut not_asked, mut seen) = (0, 0, Vec::new(), Seen::new());
    for (n, inside, none, part, there) in parts {
        for (kind, row) in there {
            seen.entry(kind).or_default().iter_mut().zip(row).for_each(|(all, one)| *all += one);
        }
        asked += n;
        not_asked.extend(none);
        inside_iframes += inside;
        for (reason, (count, some)) in part.0 {
            let one = found.0.entry(reason).or_default();
            one.0 += count;
            one.1.extend(some);
            one.1.truncate(6);
        }
    }
    println!("other rules: {} rules, {asked} loads; {inside_iframes} answers belong to rules for scripts and iframes together; no request has an address for {not_asked:?}", rules.len());
    found.print();
    for (kind, [ours, missed, more]) in seen {
        println!("  as WebView shows a {kind}: of {ours} blocked ones {missed} would load, and {more} others would not");
    }
    assert!(found.0.is_empty());
    assert_eq!((rules.len(), inside_iframes, not_asked.len()), (113_155, 49, 15));
}

/// Broken text in the Cookie List. The crate ends a class name at a sign that is no letter, so it never finds this one.
const NOT_A_NAME: &str = ".s\u{c2}\u{b7}footer-gdpr";

/// Where the crate reads a site otherwise than WebKit, each with the selector: these and no more.
const OTHER_SITES: [(&str, &str); 3] = [
    // `ticketmaster##`: nobody's host for WebKit, `ticketmaster.*` for the crate, and so meant by the list.
    ("sgcarmart.com", ".dealer_banner"),
    ("ticketmaster.ca", ".kOwduY"),
    ("ticketmaster.com", ".kOwduY"),
];
const SHOWN: &str = "shown here, hidden there";
/// `amazon.*` ends in a public suffix for the crate, and `com.be` is none: this one host gets the rules of `amazon.com` instead of those.
const HOST_OF_ITS_OWN: &str = "amazon.com.be";

/// The rules for a whole public suffix (`gov.br##`): the crate asks from the site's own name down and never comes there.
fn for_suffixes(rules: &[Vec<Rule>]) -> Vec<(&str, BTreeSet<&str>)> {
    let is_suffix = |d: &str| d.contains('.') && Request::new(&format!("https://one.{d}/"), &format!("https://other.{d}/"), "other", "").is_ok_and(|r| r.is_third_party);
    let mut found: BTreeMap<&str, BTreeSet<&str>> = BTreeMap::new();
    for rule in rules.iter().flatten().filter(|r| r.selector.is_some()) {
        for own in rule.if_domain.iter().filter(|d| is_suffix(d)) {
            found.entry(own).or_default().extend(selectors(rule.selector.as_deref().unwrap()));
        }
    }
    found.into_iter().collect()
}

/// All hide rules, on every site that a rule names and on one that none does.
#[test]
#[ignore = "needs compiled.sh"]
fn every_site_hides_as_on_the_iphone() {
    let Both { phone, engines, names, .. } = both();
    let mut sites: BTreeSet<String> = ["www.example.com".to_owned()].into();
    for rule in phone.rules.iter().flatten().filter(|r| r.selector.is_some() || r.filter == ".*") {
        sites.extend(rule.if_domain.iter().chain(&rule.unless_domain).cloned());
        sites.extend(rule.if_frame_url.iter().filter_map(|p| sample::address(p, "www.example.net")).filter_map(|u| u.split('/').nth(2).map(str::to_owned)));
    }
    let sites: Vec<String> = sites.into_iter().filter(|s| s.contains('.')).collect();
    let suffixes = &for_suffixes(&phone.rules);
    let parts: Vec<(Differences, usize, usize)> = std::thread::scope(|threads| {
        let all: Vec<_> = sites.chunks(sites.len().div_ceil(4)).map(|part| threads.spawn(move || {
            let (mut found, mut known, mut by_suffix) = (Differences::default(), 0, 0);
            let mut note = |site: &str, one: &str, what: &str| {
                if site == HOST_OF_ITS_OWN || OTHER_SITES.contains(&(site, one)) {
                    known += 1;
                } else if what == SHOWN && suffixes.iter().any(|(d, all)| all.contains(one) && site.strip_suffix(d).is_some_and(|s| s.is_empty() || s.ends_with('.'))) {
                    by_suffix += 1;
                } else {
                    found.add(what.into(), format!("{site} {one}"));
                }
            };
            for site in part {
                let page = format!("https://{site}/");
                // `.map {top:52px;}`: the converter kept a style as a selector, and WebKit reads none in it.
                let theirs: BTreeSet<&str> = phone.means_to_hide(&page, ON).into_iter().filter(|s| !s.contains(" {")).collect();
                let ours = hidden(engines, &page, ON, &names.0, &names.1);
                for one in theirs.iter().filter(|s| !ours.contains(**s) && **s != NOT_A_NAME) {
                    note(site, one, SHOWN);
                }
                for one in ours.iter().filter(|s| !theirs.contains(s.as_str())) {
                    note(site, one, "hidden here, shown there");
                }
            }
            (found, known, by_suffix)
        })).collect();
        all.into_iter().map(|t| t.join().unwrap()).collect()
    });
    println!("hiding: {} sites, {} classes, {} ids", sites.len(), names.0.len(), names.1.len());
    let [known, by_suffix]: [usize; 2] = [parts.iter().map(|p| p.1).sum(), parts.iter().map(|p| p.2).sum()];
    println!("  {known} known ones; {by_suffix} because the rule is for one of {:?}", suffixes.iter().map(|(d, _)| *d).collect::<Vec<_>>());
    parts.iter().for_each(|(found, ..)| found.print());
    assert!(parts.iter().all(|(found, ..)| found.0.is_empty()));
    // 67 on HOST_OF_ITS_OWN.
    assert_eq!((sites.len(), known), (25_752, 67 + OTHER_SITES.len()));
}

#[test]
#[ignore = "needs compiled.sh"]
fn what_the_way_back_changed() {
    let restored = &both().restored;
    println!("restored: {} blocking lines, {} cookie lines, {:?}", restored.blocking.len(), restored.cookies.len(), restored.changed);
    assert_eq!(restored.changed.values().copied().collect::<Vec<_>>(), [501, 4]);
}
