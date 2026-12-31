use blocker::lists::{header, rule_lines, share_out, Left, List, Shares};

fn share(text: &str) -> Shares {
    share_out(&[List { text, cookie_banners: false }])
}

fn lines(text: &str) -> Vec<&str> {
    text.lines().collect()
}

/// The fixture and its count are shared with tools/tests/test_blocklists.py; the count is what the pinned Swift function gives for it.
#[test]
fn the_rule_lines_are_the_iphones() {
    let text = include_str!("../../../../../tools/blocklists/fixture/lines.txt");
    let wanted: usize = include_str!("../../../../../tools/blocklists/fixture/lines-count.txt").trim().parse().unwrap();
    assert_eq!(rule_lines(text).count(), wanted);
    assert!(rule_lines(text).all(|line| line.starts_with("keep")), "{:?}", rule_lines(text).collect::<Vec<_>>());
}

#[test]
fn the_header_is_read_from_the_first_forty_lines() {
    assert_eq!(header("Title", "[Adblock]\n! Title:  EasyList \n! Title: Two"), Some("EasyList"));
    let late = "x\n".repeat(40) + "! Title: Late";
    assert_eq!(header("Title", &late), None);
    let just = "x\n".repeat(39) + "\n\n! Title: Just";
    assert_eq!(header("Title", &just), Some("Just"));
    assert_eq!(header("Title", "! Titles: no"), None);
}

#[test]
fn a_line_of_an_earlier_list_is_skipped_and_exceptions_go_everywhere() {
    let first = "||a.example^\n@@||a.example/ok\n##.ad\nsite.example#@#.ad\n";
    let second = "||a.example^\n||c.example^\n@@||c.example/ok\n##.cookie\n##.ad\n";
    let shares = share_out(&[List { text: first, cookie_banners: false }, List { text: second, cookie_banners: true }]);
    assert_eq!(lines(&shares.network), ["||a.example^$all", "@@||a.example/ok$all", "##.ad", "site.example#@#.ad", "@@||c.example/ok$all"]);
    assert_eq!(lines(&shares.cookies), ["@@||a.example/ok$all", "site.example#@#.ad", "||c.example^$all", "@@||c.example/ok$all", "##.cookie"]);
    assert_eq!(lines(&shares.pages), ["@@||a.example/ok", "@@||c.example/ok"]);
    assert!(shares.left.is_empty());
}

#[test]
fn a_rule_for_pages_alone_goes_to_the_page_and_its_iframes() {
    for types in ["document", "doc", "popup", "document,popup"] {
        let shares = share(&format!("||a.example^${types},third-party"));
        assert_eq!(lines(&shares.pages), ["||a.example^$document,third-party"], "{types}");
        assert_eq!(lines(&shares.network), ["||a.example^$subdocument,third-party"], "{types}");
    }
}

#[test]
fn a_rule_for_pages_and_other_loads_never_stops_the_page() {
    let shares = share("||a.example^$script,popup\n/earn.php?z=$popup,subdocument");
    assert_eq!(shares.pages, "");
    assert_eq!(lines(&shares.network), ["||a.example^$subdocument,script", "/earn.php?z=$subdocument"]);
}

#[test]
fn a_rule_for_all_but_documents_is_written_so_that_the_crate_reads_it() {
    let shares = share("/track/*$~document,~subdocument,domain=~a.example\n/count/$~doc");
    assert_eq!(lines(&shares.network), ["/track/*$~subdocument,domain=~a.example", "/count/$~subdocument"]);
    assert_eq!(shares.pages, "");
}

#[test]
fn a_site_with_other_letters_is_written_as_a_browser_names_it() {
    let shares = share("a.example,Bücher.example,~shop.bücher.example##.ü\nbücher.example#@#.ad");
    assert_eq!(lines(&shares.network), ["a.example,xn--bcher-kva.example,~shop.xn--bcher-kva.example##.ü", "xn--bcher-kva.example#@#.ad"]);
}

#[test]
fn a_host_with_a_port_is_written_as_an_expression_that_keeps_its_anchor() {
    let shares = share("||a.example:8080/x.php?\n||b.example/y:80\n@@||C.example:81^*z|$script");
    assert_eq!(lines(&shares.network), [
        r"/^[a-z]+:\/\/([^\/?#:]*\.)?a\.example:8080\/x\.php\?/$all",
        "||b.example/y:80$all",
        r"@@/^[a-z]+:\/\/([^\/?#:]*\.)?c\.example:81([^a-z0-9_.%-]|$).*z$/$script,popup",
    ]);
}

#[test]
fn a_site_under_any_ending_is_written_out_where_the_crate_knows_whole_sites_only() {
    let shares = share("@@||a.example^$script,domain=b.example|shop.*|~c.*\n||d.example^$domain=e.example\nshop.*##.ad");
    let lines = lines(&shares.network);
    assert!(lines[0].starts_with("@@||a.example^$script,domain=b.example|shop.com|shop.de|"), "{}", lines[0]);
    assert!(lines[0].contains("|shop.co.uk|") && lines[0].contains("|~c.com|~c.de|") && !lines[0].contains('*'), "{}", lines[0]);
    assert_eq!(lines[1..], ["||d.example^$domain=e.example,all", "shop.*##.ad"]);
}

#[test]
fn an_exception_for_pages_reaches_iframes_too_and_one_for_scripts_stays_out_of_the_pages() {
    let shares = share("@@||a.example^$popup\n@@||b.example/x$script\n@@||c.example^$generichide\n@@||d.example/$~script");
    assert_eq!(lines(&shares.pages), ["@@||a.example^$document,subdocument", "@@||d.example/$~script"]);
    assert_eq!(lines(&shares.network), ["@@||a.example^$document,subdocument,popup", "@@||b.example/x$script,popup", "@@||c.example^$generichide", "@@||d.example/$~script,popup"]);
    assert_eq!(shares.network, shares.cookies);
}

#[test]
fn an_exception_for_a_whole_page_frees_its_loads() {
    for types in ["document", "doc"] {
        let shares = share(&format!("@@||a.example^${types}"));
        assert_eq!(lines(&shares.pages), ["@@*$domain=a.example"]);
        for engine in [&shares.network, &shares.cookies] {
            assert_eq!(lines(engine), ["@@*$domain=a.example,all"]);
        }
    }
    // Not a whole site: only that document.
    assert_eq!(lines(&share("@@||a.example/x$document").network), ["@@||a.example/x$document"]);
}

#[test]
fn a_badfilter_line_goes_where_the_line_it_takes_back_could_be() {
    for (line, network, pages) in [
        ("||a.example^$badfilter,script", "||a.example^$script,badfilter", ""),
        ("||a.example^$badfilter", "||a.example^$all,badfilter", ""),
        ("||a.example^$third-party,badfilter,popup", "||a.example^$subdocument,third-party,badfilter", "||a.example^$document,third-party,badfilter"),
        ("@@||a.example/x$badfilter,~third-party", "@@||a.example/x$~third-party,all,badfilter", "@@||a.example/x$~third-party,badfilter"),
        ("@@||a.example/x$script,badfilter", "@@||a.example/x$script,popup,badfilter", ""),
    ] {
        let shares = share(line);
        assert_eq!((lines(&shares.network), shares.pages.trim_end()), (vec![network], pages), "{line}");
        assert_eq!(shares.cookies, shares.network);
    }
}

#[test]
fn what_the_iphone_has_no_rule_for_is_left_out_and_named() {
    let given = [
        (Left::Replaces, "||a.example/x$redirect=noop.js,script"),
        (Left::Replaces, "||a.example/x$rewrite=abp-resource:blank-js,domain=b.example"),
        (Left::Replaces, "||a.example^$csp=script-src 'self'"),
        (Left::Replaces, "@@||a.example/x$redirect-rule,script"),
        (Left::Replaces, "||a.example/x$removeparam=id"),
        (Left::Expression, r"/https:\/\/\w+\.example/$script"),
        (Left::Expression, "/[a-z]{10}/"),
        (Left::Expression, "/a|b/$image"),
        (Left::NotHiding, "a.example##+js(cookie-remover, x)"),
        (Left::NotHiding, "a.example#$#abort-on-property-read x"),
    ];
    for (why, line) in given {
        let shares = share(line);
        assert_eq!(shares.left, [(why, line.to_owned())]);
        assert_eq!((shares.network.as_str(), shares.pages.as_str(), shares.cookies.as_str()), ("", "", ""), "{line}");
    }
    for line in [r"/\.a\.example\/[0-9]+\.[a-z]+\?s?Search=/$xmlhttprequest", "/path/", "/", "||a.example/a|b/$script"] {
        let shares = share(line);
        let marked = if line.contains('$') { line.to_owned() } else { format!("{line}$all") };
        assert_eq!((lines(&shares.network), shares.left.len()), (vec![marked.as_str()], 0));
    }
}
