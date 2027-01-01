use blocker::engines::{LANES, LONGEST_ADDRESS};
use blocker::lists::List;
use std::collections::HashSet;
use blocker::{Broken, Decision, EngineSet, Fault, Kind, Switches};

const ON: Switches = Switches { content_blocking: true, cookie_banner_blocking: true, opened_anyway: false };
const BLOCKING: Switches = Switches { cookie_banner_blocking: false, ..ON };
const COOKIES: Switches = Switches { content_blocking: false, ..ON };
const OFF: Switches = Switches { cookie_banner_blocking: false, ..COOKIES };
const PAGE: &str = "https://www.site.example/story";

fn set(ads: &str, cookies: &str) -> EngineSet {
    EngineSet::from_lists(&[List { text: ads, cookie_banners: false }, List { text: cookies, cookie_banners: true }])
}

fn load(set: &EngineSet, url: &str, kind: Kind) -> Decision {
    set.decide(url, PAGE, kind, ON).unwrap()
}

fn page(set: &EngineSet, url: &str) -> Decision {
    set.decide(url, "", Kind::Page, ON).unwrap()
}

/// iOS: `bundledListOpensTheReportedPageAndStillBlocksItsAds`.
#[test]
fn a_rule_that_does_not_say_document_never_blocks_a_page() {
    let set = set(".com/adv/\n||ads.example^\n", "||consent.example^\n");
    for url in ["https://www.shop.com/adv/christmas2?utm_source=ig", "https://ads.example/", "https://consent.example/"] {
        assert_eq!(page(&set, url), Decision::Load, "{url}");
    }
    assert_eq!(load(&set, "https://img.shop.com/adv/banner.png", Kind::Image), Decision::Network);
    assert_eq!(load(&set, "https://frames.shop.com/adv/frame.html", Kind::Frame), Decision::Network);
}

/// SP-17: ordinary load, Open Anyway, the matching iframe. iOS: `openAnywayOpensTheSiteAndKeepsItsAdsBlocked`.
#[test]
fn open_anyway_opens_the_page_and_nothing_else() {
    let set = set("||bad.example^$document\n||ads.example^\n", "");
    let url = "https://bad.example/x";
    let opened = Switches { opened_anyway: true, ..ON };
    assert_eq!(page(&set, url), Decision::Pages);
    assert_eq!(set.decide(url, "", Kind::Page, opened), Ok(Decision::Load));
    assert_eq!(set.decide(url, url, Kind::Frame, opened), Ok(Decision::Network));
    assert_eq!(set.decide("https://ads.example/a.js", url, Kind::Script, opened), Ok(Decision::Network));
    assert_eq!(set.decide(url, url, Kind::Script, ON), Ok(Decision::Load), "the rule names documents only");
}

#[test]
fn each_switch_takes_its_own_engine() {
    let set = set("||ads.example^\n||bad.example^$popup\n", "||consent.example^\n");
    let ask = |url, kind, on| set.decide(url, PAGE, kind, on).unwrap();
    let ad = "https://ads.example/a.js";
    let banner = "https://consent.example/a.js";
    assert_eq!([ON, BLOCKING, COOKIES, OFF].map(|on| ask(ad, Kind::Script, on)), [Decision::Network, Decision::Network, Decision::Load, Decision::Load]);
    assert_eq!([ON, BLOCKING, COOKIES, OFF].map(|on| ask(banner, Kind::Script, on)), [Decision::Cookies, Decision::Load, Decision::Cookies, Decision::Load]);
    assert_eq!([ON, BLOCKING, COOKIES, OFF].map(|on| ask("https://bad.example/", Kind::Page, on)), [Decision::Pages, Decision::Pages, Decision::Load, Decision::Load]);
}

#[test]
fn an_exception_of_one_list_lifts_a_rule_of_another() {
    let set = set("@@||consent.example/ok\n", "||consent.example^\n@@||consent.example/fine\n");
    assert_eq!(load(&set, "https://consent.example/ok", Kind::Script), Decision::Load);
    assert_eq!(load(&set, "https://consent.example/fine", Kind::Script), Decision::Load);
    assert_eq!(load(&set, "https://consent.example/no", Kind::Script), Decision::Cookies);
}

#[test]
fn an_exception_for_scripts_does_not_open_a_page() {
    let set = set("||bad.example^$document\n@@||bad.example^$script\n||worse.example^$document\n@@||worse.example/fine\n", "");
    assert_eq!(page(&set, "https://bad.example/"), Decision::Pages);
    assert_eq!(page(&set, "https://worse.example/"), Decision::Pages);
    assert_eq!(page(&set, "https://worse.example/fine"), Decision::Load);
}

#[test]
fn an_exception_for_a_whole_site_frees_its_page_its_loads_and_its_hiding() {
    let set = set("||free.example^$document\n@@||free.example^$document\n||ads.example^\n##.ad\nfree.example##.own\n", "||ads.example^$image\n##.banner");
    let site = "https://www.free.example/x";
    assert_eq!(page(&set, site), Decision::Load);
    assert_eq!(set.decide("https://ads.example/a.js", site, Kind::Script, ON), Ok(Decision::Load));
    assert_eq!(load(&set, "https://ads.example/a.js", Kind::Script), Decision::Network);
    for rules in set.hide_rules(site, ON).unwrap() {
        assert_eq!(rules, Some(Default::default()));
    }
    assert!(set.hide_rules(PAGE, ON).unwrap()[0].as_ref().unwrap().by_name);
}

#[test]
fn an_important_rule_beats_the_exceptions() {
    let set = set("||ads.example^$important\n@@||ads.example/ok\n", "");
    assert_eq!(load(&set, "https://ads.example/ok", Kind::Script), Decision::Network);
}

#[test]
fn a_badfilter_line_takes_its_rule_back() {
    assert_eq!(load(&set("||ads.example^$script\n||ads.example^$script,badfilter\n", ""), "https://ads.example/a", Kind::Script), Decision::Load);
}

#[test]
fn each_kind_is_asked_as_its_type() {
    let kinds = [
        (Kind::Frame, "subdocument"), (Kind::Script, "script"), (Kind::Style, "stylesheet"), (Kind::Image, "image"), (Kind::Font, "font"),
        (Kind::Media, "media"), (Kind::Fetch, "xmlhttprequest"), (Kind::Ping, "ping"), (Kind::WebSocket, "websocket"), (Kind::Object, "object"),
        (Kind::Other, "other"),
    ];
    for (asked, _) in kinds {
        for (ruled, name) in kinds {
            let found = load(&set(&format!("||t.example^${name}"), ""), "https://t.example/x", asked);
            assert_eq!(found == Decision::Network, asked == ruled, "{asked:?} by {name}");
        }
    }
    for number in 0..15 {
        assert_eq!(Kind::from_number(number).unwrap() as i32, number);
    }
    assert_eq!((Kind::from_number(15), Kind::from_number(-1)), (None, None));
}

/// A load that nobody named is stopped by a rule for one of the types it may have, and freed by an exception for one. What may be a beacon is stopped only as a fetch.
#[test]
fn a_load_of_two_possible_kinds() {
    let other = ["subdocument", "stylesheet", "image", "font", "media", "websocket", "object", "other"];
    let url = "https://t.example/x";
    for (kind, own, stop) in [(Kind::ScriptOrFetch, ["script", "xmlhttprequest"], &["script", "xmlhttprequest"][..]), (Kind::FetchOrPing, ["xmlhttprequest", "ping"], &["xmlhttprequest"])] {
        let decided = |ads: &str| load(&set(ads, ""), url, kind);
        for name in other.into_iter().chain(["script", "xmlhttprequest", "ping"]) {
            let rule = format!("||t.example^${name}");
            assert_eq!(decided(&rule) == Decision::Network, stop.contains(&name), "{kind:?} by {name}");
            assert_eq!(load(&set("", &rule), url, kind) == Decision::Cookies, stop.contains(&name), "{kind:?} by {name}");
            assert_eq!(decided(&format!("||t.example^\n@@{rule}")) == Decision::Load, own.contains(&name), "{kind:?} but for {name}");
            assert_eq!(decided(&format!("{rule},important\n@@||t.example^")) == Decision::Network, stop.contains(&name), "{kind:?} by an important rule for {name}");
        }
        // An exception for the one frees it from a rule for the other.
        for own in own {
            assert_eq!(decided(&format!("||t.example^${}\n@@||t.example^${own}", if own == "xmlhttprequest" { "script,ping" } else { "xmlhttprequest" })), Decision::Load, "{own}");
        }
        assert_eq!(decided("||t.example^"), Decision::Network);
        assert_eq!(decided("||o.example^"), Decision::Load);
        assert_eq!(decided(&format!("||t.example^${}\n||t.example^${}", own[0], own[1])), Decision::Network);
        for name in ["image", "script", "xmlhttprequest", "ping"] {
            assert_eq!(decided(&format!("||t.example^$~{name}")) == Decision::Network, stop.iter().any(|one| *one != name), "{kind:?} by all but {name}");
        }
    }
    // Where the type is known, the other types say nothing.
    let rules = set("||t.example^$script,important\n||t.example^$ping\n@@||t.example^$image\n@@||t.example/free$script,xmlhttprequest", "");
    for (kind, stopped) in [(Kind::Script, true), (Kind::Ping, true), (Kind::Fetch, false), (Kind::Image, false)] {
        assert_eq!(load(&rules, "https://t.example/free", kind) == Decision::Network, stopped, "{kind:?}");
    }
}

/// Lines of the shipped list, on addresses that pages use.
#[test]
fn loads_of_two_possible_kinds_and_a_shipped_list() {
    let list = std::fs::read_to_string(concat!(env!("CARGO_MANIFEST_DIR"), "/../../../../tools/blocklists/raw/easyprivacy.txt")).unwrap();
    let set = set(&list, "");
    for (url, stopped) in [
        // `/_blazor/*$ping`: a page that is refused this fetch has no connection.
        ("https://site.example/_blazor/negotiate?negotiateVersion=1", &[Kind::Ping][..]),
        // `/client_204?$image,other,ping,script`
        ("https://t.example/client_204?x=1", &[Kind::Image, Kind::Other, Kind::Ping, Kind::Script, Kind::ScriptOrFetch]),
    ] {
        for kind in [Kind::Image, Kind::Other, Kind::Ping, Kind::Script, Kind::Fetch, Kind::ScriptOrFetch, Kind::FetchOrPing] {
            assert_eq!(load(&set, url, kind) == Decision::Network, stopped.contains(&kind), "{url} as {kind:?}");
        }
    }
}

/// `gov.br##` is for every site below that suffix, also where another one (`sp.gov.br`) stands between.
#[test]
fn a_hide_rule_for_a_public_suffix() {
    let rules = "gov.br##.bar\ngov.br##.foot\nfree.sp.gov.br#@#.bar\nwww.gov.uk##.own\ngov.uk#@#.ad\ngov.pl#@#.ad\n##.ad\n###box\n##div[ad]\n@@||quiet.sp.gov.br^$generichide\n";
    let set = set(rules, "gov.br##.banner");
    let hidden = |page: &str| {
        let [ads, cookies] = set.hide_rules(page, ON).unwrap().map(Option::unwrap);
        let mut all = ads.selectors.clone();
        if ads.by_name {
            all.extend(set.hide_by_name(false, ["ad"], ["box"], &ads.exceptions));
        }
        all.extend(cookies.selectors);
        all.join(" ")
    };
    assert_eq!(hidden("https://www.site.gov.br/a"), ".bar .foot div[ad] .ad #box .banner");
    assert_eq!(hidden("https://site.gov.br/"), hidden("https://www.site.gov.br/a"));
    assert_eq!(hidden("https://gov.br/"), hidden("https://www.site.gov.br/a"));
    assert_eq!(hidden("https://www.site.sp.gov.br/"), hidden("https://www.site.gov.br/a"));
    assert_eq!(hidden("https://free.sp.gov.br/"), ".foot div[ad] .ad #box .banner");
    // The rules for every site do not come back with those of the suffix.
    assert_eq!(hidden("https://quiet.sp.gov.br/"), ".bar .foot .banner");
    assert_eq!(hidden("https://www.site.gov.uk/"), "div[ad] #box");
    assert_eq!(hidden("https://www.site.ap.gov.pl/"), "div[ad] #box");
    for page in ["https://site.example.br/", "https://notgov.br/", "https://gov.br.example.com/"] {
        assert_eq!(hidden(page), "div[ad] .ad #box", "{page}");
    }
}

#[test]
fn an_unknown_kind_meets_only_the_rules_for_every_type() {
    for name in ["subdocument", "script", "stylesheet", "image", "font", "media", "xmlhttprequest", "ping", "websocket", "object", "other"] {
        assert_eq!(load(&set(&format!("||t.example^${name}"), ""), "https://t.example/x", Kind::Unknown), Decision::Load, "{name}");
        assert_eq!(load(&set(&format!("||t.example^\n@@||t.example^${name}"), ""), "https://t.example/x", Kind::Script) == Decision::Load, name == "script");
    }
    assert_eq!(load(&set("||t.example^", ""), "https://t.example/x", Kind::Unknown), Decision::Network);
    // A rule for all types but one names types too, and two rules that share the types between them are not one for all.
    assert_eq!(load(&set("||t.example^$~stylesheet", ""), "https://t.example/x", Kind::Unknown), Decision::Load);
    assert_eq!(load(&set("", "/cookiebar_$~stylesheet"), "https://t.example/cookiebar_1", Kind::Unknown), Decision::Load);
    assert_eq!(load(&set("||t.example^$script,image\n||t.example^$~script,~image", ""), "https://t.example/x", Kind::Unknown), Decision::Load);
    assert_eq!(load(&set("||t.example^$third-party,domain=site.example", ""), "https://t.example/x", Kind::Unknown), Decision::Network);
    assert_eq!(load(&set("||t.example^$important\n@@||t.example^", ""), "https://t.example/x", Kind::Unknown), Decision::Network);
    for exception in ["@@||t.example^", "@@||t.example/x$~font", "@@||site.example^$document", "@@||t.example^$~third-party\n@@||t.example^$websocket"] {
        assert_eq!(load(&set(&format!("||t.example^\n{exception}"), ""), "https://t.example/x", Kind::Unknown), Decision::Load, "{exception}");
    }
    assert_eq!(load(&set("||t.example^\n@@||other.example^", ""), "https://t.example/x", Kind::Unknown), Decision::Network);
    // One of the types it could be is free: the page must not break.
    assert_eq!(load(&set("||t.example^\n@@||t.example^$script", ""), "https://t.example/x", Kind::Unknown), Decision::Load);
}

#[test]
fn a_socket_is_a_socket_whatever_the_caller_says() {
    let set = set("||t.example^$websocket", "");
    assert_eq!(load(&set, "wss://t.example/live", Kind::Other), Decision::Network);
    assert_eq!(load(&set, "https://t.example/live", Kind::Other), Decision::Load);
}

#[test]
fn a_load_without_a_page_is_third_party_and_meets_no_rule_of_a_site() {
    let set = set("||third.example^$third-party\n||own.example^$domain=site.example\n||first.example^$~third-party\n", "");
    for source in ["", "about:blank", "data:text/html,x", "nonsense"] {
        let ask = |url| set.decide(url, source, Kind::Script, ON).unwrap();
        assert_eq!([ask("https://third.example/a"), ask("https://own.example/a"), ask("https://first.example/a")], [Decision::Network, Decision::Load, Decision::Load], "{source}");
    }
    assert_eq!(load(&set, "https://own.example/a", Kind::Script), Decision::Network);
    assert_eq!(set.decide("https://third.example/a", "https://www.third.example/", Kind::Script, ON), Ok(Decision::Load));
}

/// A page is on its own site, whatever the caller gives as its source.
#[test]
fn a_page_is_first_party_to_itself() {
    let set = set("||third.example^$document,third-party\n*$document,domain=own.example\n", "");
    assert_eq!(set.decide("https://third.example/", PAGE, Kind::Page, ON), Ok(Decision::Load));
    assert_eq!(set.decide("https://own.example/", PAGE, Kind::Page, ON), Ok(Decision::Pages));
}

#[test]
fn hiding_by_site_by_class_and_by_id() {
    let set = set(
        "##.ad\n###ad-box\n##.ad-row > .inner\n##div[data-ad]\nsite.example##.own\nsite.example#@#.ad\n~site.example##.elsewhere\n@@||quiet.example^$generichide\nquiet.example##.its\n",
        "##.cookie\n##.ad\n",
    );
    let [ads, cookies] = set.hide_rules(PAGE, ON).unwrap();
    let (ads, cookies) = (ads.unwrap(), cookies.unwrap());
    assert_eq!(ads.selectors, [".own", "div[data-ad]"]);
    assert!(ads.by_name && cookies.by_name && cookies.selectors.is_empty());
    let names = |cookie_banners, classes: &[&'static str], ids: &[&'static str], rules: &blocker::HideRules| {
        set.hide_by_name(cookie_banners, classes.iter().copied(), ids.iter().copied(), &rules.exceptions)
    };
    assert_eq!(names(false, &["ad", "ad-row", "elsewhere", "cookie", "none"], &["ad-box", "ad"], &ads), [".ad-row > .inner", "#ad-box"]);
    assert_eq!(names(true, &["ad", "cookie"], &["ad-box"], &cookies), [".cookie"], "the exception lifts the Cookie List's rule too");

    let other = set.hide_rules("https://other.example/", BLOCKING).unwrap();
    assert!(other[1].is_none());
    assert_eq!(names(false, &["ad", "elsewhere"], &[], other[0].as_ref().unwrap()), [".ad", ".elsewhere"]);

    let quiet = set.hide_rules("https://quiet.example/", ON).unwrap()[0].take().unwrap();
    assert_eq!((quiet.selectors, quiet.by_name), (vec![".its".to_owned()], false));
    assert_eq!(set.hide_rules(PAGE, OFF).unwrap(), [None, None]);
}

#[test]
fn bad_input_is_a_fault_and_never_a_panic() {
    let set = set("||ads.example^\n/x*y$script\n", "");
    let ask = |url: &str| set.decide(url, PAGE, Kind::Script, ON);
    for url in ["", " ", "nonsense", "about:blank", "data:image/png;base64,xx", "https://", "://", "https:///x", "\u{0}", "\u{1F600}"] {
        assert!(matches!(ask(url), Err(Fault::Address) | Ok(Decision::Load)), "{url:?}");
    }
    assert_eq!(ask(""), Err(Fault::Address));
    let long = "x".repeat(2 << 20);
    assert_eq!(ask(&long), Err(Fault::Address));
    assert_eq!(set.hide_rules("nonsense", ON), Err(Fault::Address));
    // Odd ones that are addresses.
    for url in ["https://ADS.example/%F0%9F%98%80?q=\u{1F600}#x", "https://user:word@ads.example:8443/x", "https://ads.example./x", "http://ads.example"] {
        assert_eq!(ask(url).is_ok(), true, "{url}");
    }
}

/// What a page writes into an address, its own or a load's, never switches the rules off.
#[test]
fn an_address_of_any_length_is_judged() {
    let set = set("||ads.example^\n||bad.example^$document\n||own.example^$domain=site.example\nsite.example##.own\n", "||consent.example^\n");
    for end in ["x", "é", "/", "%41"] {
        for length in [LONGEST_ADDRESS - 30, LONGEST_ADDRESS, LONGEST_ADDRESS + 1, 2 << 20] {
            let tail = end.repeat(length / end.len() + 1);
            let source = format!("https://www.site.example/?q={tail}");
            assert_eq!(set.decide("https://ads.example/a.js", &source, Kind::Script, ON), Ok(Decision::Network), "{end} {length}");
            assert_eq!(set.decide("https://own.example/a.js", &source, Kind::Script, ON), Ok(Decision::Network), "{end} {length}");
            assert_eq!(set.decide("https://consent.example/a.js", &source, Kind::Script, ON), Ok(Decision::Cookies));
            assert_eq!(set.decide(&format!("https://ads.example/{tail}"), PAGE, Kind::Script, ON), Ok(Decision::Network));
            assert_eq!(set.decide(&format!("https://bad.example/{tail}"), &source, Kind::Page, ON), Ok(Decision::Pages));
            assert_eq!(set.hide_rules(&source, ON).unwrap()[0].as_ref().unwrap().selectors, [".own"]);
        }
    }
    // Judged by its first part: a rule for what comes later does not count, and a sign on the edge is left out whole.
    let marked = self::set("/late-mark/\n||ads.example^\n", "");
    let ask = |url: String| std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| marked.decide(&url, PAGE, Kind::Script, ON))).ok();
    assert_eq!(ask(format!("https://a.example/{}/late-mark/", "x".repeat(1_000))), Some(Ok(Decision::Network)));
    assert_eq!(ask(format!("https://a.example/{}/late-mark/", "x".repeat(LONGEST_ADDRESS))), Some(Ok(Decision::Load)));
    for before in ["", "x"] {
        assert_eq!(ask(format!("https://ads.example/{before}{}", "é".repeat(LONGEST_ADDRESS))), Some(Ok(Decision::Network)), "{before}");
    }
    // Before the host too: then nobody knows the page, and the rules that need no page hold.
    let user = format!("https://{}@www.site.example/", "u".repeat(2 << 20));
    assert_eq!(set.decide("https://ads.example/a.js", &user, Kind::Script, ON), Ok(Decision::Network));
}

#[test]
fn a_host_in_capitals_is_the_same_host() {
    let set = set("||ads.example^\n||own.example^$domain=site.example\n/Big[0-9]/$match-case\n", "##.x\nsite.example#@#.x\n");
    assert_eq!(load(&set, "HTTPS://ADS.example/A", Kind::Script), Decision::Network);
    assert_eq!(set.decide("https://own.example/", "https://WWW.Site.example", Kind::Script, ON), Ok(Decision::Network));
    assert_eq!(set.hide_rules("https://SITE.example/", ON).unwrap()[1].as_ref().unwrap().exceptions.len(), 1);
    assert_eq!([load(&set, "https://B.example/Big1", Kind::Script), load(&set, "https://B.example/big1", Kind::Script)], [Decision::Network, Decision::Load]);
}

#[test]
fn a_fault_does_not_hold_the_address() {
    let set = set("", "");
    let said = format!("{:?}", set.decide("secret-word", PAGE, Kind::Script, ON));
    assert!(!said.contains("secret"), "{said}");
}

#[test]
fn a_written_set_is_read_back_and_a_cut_or_foreign_file_is_refused() {
    let made = set("||ads.example^\n||bad.example^$document\n##.ad\n", "||consent.example^\n");
    let [network, pages, cookies] = made.write();
    let read = EngineSet::read(&network, &pages, &cookies).ok().unwrap();
    assert_eq!(read.decide("https://ads.example/x", PAGE, Kind::Script, ON), Ok(Decision::Network));
    assert_eq!(read.decide("https://bad.example/x", "", Kind::Page, ON), Ok(Decision::Pages));
    assert_eq!(read.decide("https://consent.example/x", PAGE, Kind::Script, ON), Ok(Decision::Cookies));
    assert_eq!(read.write(), [network.clone(), pages.clone(), cookies.clone()]);

    let refused = |bytes: &[u8]| {
        assert_eq!(EngineSet::read(bytes, &pages, &cookies).err(), Some(Broken::Network));
        assert_eq!(EngineSet::read(&network, bytes, &cookies).err(), Some(Broken::Pages));
        assert_eq!(EngineSet::read(&network, &pages, bytes).err(), Some(Broken::Cookies));
    };
    for at in [0, 1, 8, network.len() / 2, network.len() - 1] {
        refused(&network[..at]);
        let mut changed = network.clone();
        changed[at] ^= 1;
        refused(&changed);
    }
    refused(b"!DOCTYPE html");
    refused(&[0; 4096]);
}

/// Why lists.rs writes some lines otherwise. If this fails after a new version of the crate, a rewrite there may go.
#[test]
fn what_the_crate_itself_does_not_read() {
    use adblock::{Engine, request::Request};
    let blocks = |line: &str, url: &str, page: &str| Engine::new_with_list_text(line).check_network_request(&Request::new(url, page, "script", "").unwrap()).filter.is_some();
    let page = "https://www.shop.example/";
    for (line, url, page, written) in [
        ("||a.example:8080/x.js", "https://a.example:8080/x.js", page, r"/^[a-z]+:\/\/([^\/?#:]*\.)?a\.example:8080\/x\.js/"),
        ("||a.example^$domain=shop.*", "https://a.example/", "https://www.shop.com/", "||a.example^$domain=shop.com"),
        ("/count/$~document", "https://a.example/count/", page, "/count/$~subdocument"),
    ] {
        assert!(!blocks(line, url, page), "{line}");
        assert!(blocks(written, url, page), "{written}");
    }
}

/// `||etwun.com:8080/counter.php?` of EasyPrivacy: that host and its subdomains at that port, and no other address that holds the text.
#[test]
fn a_host_with_a_port_is_that_host_at_that_port() {
    let set = set("||etwun.example:8080/counter.php?\n||any.example:81^*/y|\n||free.example^\n@@||free.example:82^\n", "");
    for url in ["https://etwun.example:8080/counter.php?x=1", "http://www.Etwun.example:8080/Counter.php?", "https://any.example:81/a/y"] {
        assert_eq!(load(&set, url, Kind::Script), Decision::Network, "{url}");
        assert_eq!(load(&set, url, Kind::Unknown), Decision::Network, "{url}");
    }
    for url in [
        "https://notetwun.example:8080/counter.php?x=1", "https://etwun.example/counter.php?x=1", "https://etwun.example:80800/counter.php?", "https://etwunxexample:8080/counter.php?",
        "https://a.example/?to=etwun.example:8080/counter.php?x", "https://a.example/https://etwun.example:8080/counter.php?x", "https://a.example/#.etwun.example:8080/counter.php?",
        "https://etwun.example.org:8080/counter.php?", "https://any.example:81/y/z", "https://any.example:810/y", "https://free.example:82/x",
    ] {
        assert_eq!(load(&set, url, Kind::Script), Decision::Load, "{url}");
    }
    assert_eq!(load(&set, "https://free.example/x?free.example:82/", Kind::Script), Decision::Network);
}

/// The app hands over a part of its own file, wherever it lies in it.
#[test]
fn engines_are_read_from_any_place_in_memory() {
    let [n, p, c] = set("||a.example^\n||b.example^$document\n##.ad", "").write();
    for at in 0..9 {
        let moved = |bytes: &[u8]| [&vec![7; at], bytes].concat();
        let (n, p, c) = (moved(&n), moved(&p), moved(&c));
        let set = EngineSet::read(&n[at..], &p[at..], &c[at..]).unwrap_or_else(|which| panic!("{which:?} at {at}"));
        assert_eq!(set.decide("https://a.example/x", "", Kind::Script, ON), Ok(Decision::Network));
        assert_eq!(set.decide("https://b.example/x", "", Kind::Page, ON), Ok(Decision::Pages));
    }
}

/// Runs `work` beside this thread and gives up after a while: a match that waits for somebody who waits for it would hang for ever.
fn within_seconds<T: Send + 'static>(work: impl FnOnce() -> T + Send + 'static) -> Option<T> {
    let (tell, told) = std::sync::mpsc::channel();
    std::thread::spawn(move || tell.send(work()));
    told.recv_timeout(std::time::Duration::from_secs(20)).ok()
}

/// `held` lanes are taken by this thread, one inside the other, and then somebody else asks.
fn asked_while_held(set: &std::sync::Arc<EngineSet>, held: usize) -> Option<Decision> {
    if held > 0 {
        return set.in_lane(|_| asked_while_held(set, held - 1));
    }
    let set = std::sync::Arc::clone(set);
    within_seconds(move || load(&set, "https://ads.example/a", Kind::Script))
}

#[test]
fn a_match_waits_for_no_other_while_a_lane_is_free() {
    let set = std::sync::Arc::new(set("||ads.example^\n", ""));
    assert_eq!(set.width(), 1);
    set.widen();
    assert_eq!(set.width(), LANES);
    for held in 0..LANES {
        let set = std::sync::Arc::clone(&set);
        assert_eq!(within_seconds(move || asked_while_held(&set, held)), Some(Some(Decision::Network)), "{held} lanes are taken");
    }
}

#[test]
fn a_match_without_a_free_lane_waits_and_is_answered() {
    let set = std::sync::Arc::new(set("||ads.example^\n", ""));
    let (tell, told) = std::sync::mpsc::channel();
    let other = std::sync::Arc::clone(&set);
    set.in_lane(|_| {
        std::thread::spawn(move || tell.send(load(&other, "https://ads.example/a", Kind::Script)));
        assert!(told.recv_timeout(std::time::Duration::from_millis(200)).is_err(), "the only lane is taken");
    });
    assert_eq!(told.recv_timeout(std::time::Duration::from_secs(20)), Ok(Decision::Network));
}

/// Every lane has the same rules, of all three engines and for hiding too, and a second call makes nothing more.
#[test]
fn every_lane_answers_alike() {
    assert_eq!(within_seconds(lanes_that_answer), Some(LANES));
}

fn lanes_that_answer() -> usize {
    let set = set("||ads.example^\n||bad.example^$document\n/one*two^\n##.ad\n", "||consent.example^\n##.banner\n");
    set.widen();
    set.widen();
    fn every(set: &EngineSet, lanes: usize, look: &dyn Fn(&blocker::engines::Lane)) {
        if lanes > 0 {
            set.in_lane(|lane| { look(lane); every(set, lanes - 1, look) });
        }
    }
    let seen = std::cell::RefCell::new(HashSet::new());
    every(&set, LANES, &|lane| {
        seen.borrow_mut().insert(std::ptr::from_ref(lane) as usize);
        let ask = |url: &str, kind| lane.decide(url, PAGE, kind, ON).unwrap();
        assert_eq!(ask("https://ads.example/a", Kind::Script), Decision::Network);
        assert_eq!(ask("https://a.example/one-two/", Kind::Script), Decision::Network);
        assert_eq!(ask("https://bad.example/", Kind::Page), Decision::Pages);
        assert_eq!(ask("https://consent.example/a", Kind::Script), Decision::Cookies);
        assert_eq!(ask("https://a.example/a", Kind::Script), Decision::Load);
        let none = HashSet::new();
        assert_eq!(lane.hide_by_name(false, ["ad"], [], &none), [".ad"]);
        assert_eq!(lane.hide_by_name(true, ["banner"], [], &none), [".banner"]);
    });
    seen.borrow().len()
}

/// What `renew` makes after a panic: the same rules, and nothing of the lanes that may be broken.
#[test]
fn a_set_made_again_has_the_same_rules() {
    let first = set("||ads.example^\n", "||consent.example^\n");
    let broken = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| first.in_lane(|_| panic!("in a lane"))));
    assert!(broken.is_err());
    let again = first.again().unwrap();
    assert_eq!(again.write(), first.write());
    for set in [&first, &again] {
        assert_eq!(load(set, "https://ads.example/a", Kind::Script), Decision::Network);
        assert_eq!(load(set, "https://consent.example/a", Kind::Script), Decision::Cookies);
    }
}
