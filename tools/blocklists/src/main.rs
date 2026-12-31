//! `blocklists engines <raw lists> <out>`: the three engines, their index, and the raw lists that stand in for them.
//! `blocklists left <raw lists>`: how many lines are in no engine, and why.
//! `blocklists bench <raw lists>`: times on this computer.
//! `blocklists memory <engines>`: what a loaded set takes, in a process that does nothing else.

use adblock::lists::{ParseOptions, parse_filter};
use blocker::lists::{List, Shares, is_cosmetic, share_out};
use blocker::live::Live;
use blocker::{EngineSet, Kind, Switches};
use blocklists::{Result, read};
use std::collections::BTreeMap;
use std::path::Path;
use std::time::Instant;

const ENGINES: [&str; 3] = ["network.engine", "pages.engine", "cookies.engine"];
const ON: Switches = Switches { content_blocking: true, cookie_banner_blocking: true, opened_anyway: false };

fn main() -> Result<()> {
    let words: Vec<String> = std::env::args().skip(1).collect();
    match words.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["engines", raw, out] => engines(Path::new(raw), Path::new(out)),
        ["left", raw] => {
            let texts = raw_lists(Path::new(raw))?;
            let (counts, unexpected) = left(&share_out(&lists(&texts)));
            counts.iter().for_each(|(why, n)| println!("{n}\t{why}"));
            unexpected.iter().for_each(|line| println!("NOT EXPECTED\t{line}"));
            Ok(())
        }
        ["bench", raw] => bench(Path::new(raw)),
        ["memory", engines] => memory(Path::new(engines)),
        _ => Err("blocklists engines <raw lists> <out> | left <raw lists> | bench <raw lists> | memory <engines>".into()),
    }
}

/// The lists of the record, in its order: the name, the text, whether it is the Cookie List.
fn raw_lists(folder: &Path) -> Result<Vec<(String, String, bool)>> {
    let record: serde_json::Value = serde_json::from_str(&read(&folder.join("inputs.json"))?)?;
    let sources = record["sources"].as_array().ok_or("inputs.json has no sources")?;
    let mut all = Vec::new();
    for source in sources {
        let file = source["file"].as_str().ok_or("a source without a file")?;
        all.push((file.to_owned(), read(&folder.join(file))?, source["name"] == "EasyList Cookie List"));
    }
    if all.iter().filter(|(_, _, cookies)| *cookies).count() != 1 {
        return Err("inputs.json names no Cookie List".into());
    }
    Ok(all)
}

fn lists(texts: &[(String, String, bool)]) -> Vec<List<'_>> {
    texts.iter().map(|(_, text, cookies)| List { text, cookie_banners: *cookies }).collect()
}

/// Lines that no engine has, by reason, and those among them that the iPhone may well have a rule for: they stop the build.
fn left(shares: &Shares) -> (BTreeMap<String, usize>, Vec<String>) {
    let mut counts = BTreeMap::new();
    let mut unexpected = Vec::new();
    for (why, _) in &shares.left {
        *counts.entry(format!("left out: {why:?}")).or_default() += 1;
    }
    let mut seen = std::collections::HashSet::new();
    for line in [&shares.network, &shares.pages, &shares.cookies].into_iter().flat_map(|text| text.lines()).filter(|line| seen.insert(*line)) {
        let Err(why) = parse_filter(line, true, ParseOptions::default()) else { continue };
        let why = format!("{why:?}");
        *counts.entry(format!("refused by the crate: {why}")).or_default() += 1;
        // Hiding by a page's text and the like: the iPhone's converter drops these too.
        let is_procedural = [":has-text(", ":-abp-", ":contains(", ":matches-", ":xpath(", ":upward(", ":remove(", ":style("].iter().any(|word| line.contains(word));
        if !(is_cosmetic(line) || line.contains("#@")) || !is_procedural {
            unexpected.push(format!("{why}\t{line}"));
        }
    }
    (counts, unexpected)
}

fn engines(raw: &Path, out: &Path) -> Result<()> {
    let texts = raw_lists(raw)?;
    let shares = share_out(&lists(&texts));
    let (counts, unexpected) = left(&shares);
    if !unexpected.is_empty() {
        return Err(format!("the crate refuses lines that the iPhone may have a rule for:\n{}", unexpected.join("\n")).into());
    }
    std::fs::create_dir_all(out)?;
    for (name, bytes) in ENGINES.iter().zip(EngineSet::from_shares(&shares).write()) {
        std::fs::write(out.join(name), &bytes)?;
        println!("{name}: {} bytes", bytes.len());
    }
    for (name, text, _) in &texts {
        std::fs::write(out.join(name), text)?;
    }
    counts.iter().for_each(|(why, n)| println!("{n} lines {why}"));
    Ok(())
}

/// Loads of ordinary pages. None is anybody's: the hosts are well known, or of example domains.
const LOADS: [(&str, Kind); 16] = [
    ("https://www.example.com/", Kind::Page),
    ("https://cdn.example.net/assets/app.3f2c1a.js", Kind::Script),
    ("https://www.googletagmanager.com/gtag/js?id=G-ABC", Kind::Script),
    ("https://securepubads.g.doubleclick.net/tag/js/gpt.js", Kind::Script),
    ("https://images.example.net/photos/2026/12/a-long-name-of-a-photo-1600x900.jpg?w=800&q=75", Kind::Image),
    ("https://fonts.gstatic.com/s/roboto/v30/x.woff2", Kind::Font),
    ("https://api.example.com/v2/items?cursor=eyJpZCI6MTIzNDU2Nzg5MH0&limit=50&sort=newest", Kind::Fetch),
    ("https://www.google-analytics.com/g/collect?v=2&tid=G-ABC&cid=1.2", Kind::Ping),
    ("https://cdn.cookielaw.org/scripttemplates/otSDKStub.js", Kind::Script),
    ("https://www.youtube.com/embed/abc", Kind::Frame),
    ("https://static.example.com/css/main.css", Kind::Style),
    ("https://video.example.net/live/segment-000123.ts", Kind::Media),
    ("https://connect.facebook.net/en_US/fbevents.js", Kind::Script),
    ("https://upload.wikimedia.org/wikipedia/commons/thumb/a/a9/Example.jpg/220px-Example.jpg", Kind::Image),
    ("https://shop.example.org/basket/add?item=1&back=%2Fproducts%2Flist%3Fpage%3D2", Kind::Unknown),
    ("wss://live.example.com/socket", Kind::WebSocket),
];

fn bench(raw: &Path) -> Result<()> {
    let texts = raw_lists(raw)?;
    let before = Instant::now();
    let made = EngineSet::from_lists(&lists(&texts));
    println!("build from the raw lists: {:.0} ms", ms(before));
    let files = made.write();
    drop(made);
    println!("engine files: {:?} bytes", files.each_ref().map(Vec::len));
    let mut loads = Vec::new();
    for _ in 0..20 {
        let before = Instant::now();
        let set = EngineSet::read(&files[0], &files[1], &files[2]).map_err(|e| format!("{e:?}"))?;
        loads.push(ms(before));
        drop(set);
    }
    println!("load the three files: {}", spread(&mut loads, "ms"));

    let live = Live::new();
    live.replace(Some(EngineSet::read(&files[0], &files[1], &files[2]).map_err(|e| format!("{e:?}"))?));
    // As the worker does it in the app.
    live.current().expect("a set").widen();
    let ask = |n: usize| {
        let (url, kind) = LOADS[n % LOADS.len()];
        let before = Instant::now();
        let set = live.current().expect("a set");
        std::hint::black_box(set.decide(url, "https://www.example.com/story", kind, ON).expect("an answer"));
        drop(set);
        before.elapsed().as_secs_f64() * 1e6
    };
    let mut first: Vec<f64> = (0..LOADS.len()).map(ask).collect();
    println!("first match of each load: {}", spread(&mut first, "us"));
    let mut one: Vec<f64> = (0..200_000).map(ask).collect();
    println!("one thread, warm: {}", spread(&mut one, "us"));
    for (n, (url, kind)) in LOADS.iter().enumerate() {
        let mut own: Vec<f64> = (0..5_000).map(|_| ask(n)).collect();
        println!("    {kind:?} {url}: {}", spread(&mut own, "us"));
    }
    for threads in [2, 4, 8] {
        let before = Instant::now();
        let mut all: Vec<f64> = std::thread::scope(|scope| {
            let all: Vec<_> = (0..threads).map(|t| scope.spawn(move || (0..50_000).map(|n| ask(n + t * 3)).collect::<Vec<_>>())).collect();
            all.into_iter().flat_map(|t| t.join().unwrap()).collect()
        });
        let rate = all.len() as f64 / before.elapsed().as_secs_f64();
        println!("{threads} threads at once: {}, {rate:.0} matches a second", spread(&mut all, "us"));
    }
    let set = live.current().expect("a set");
    let mut hide: Vec<f64> = (0..200)
        .map(|_| {
            let before = Instant::now();
            std::hint::black_box(set.hide_rules("https://www.example.com/story", ON).expect("rules"));
            ms(before)
        })
        .collect();
    println!("hide rules of a page: {}", spread(&mut hide, "ms"));
    Ok(())
}

fn memory(engines: &Path) -> Result<()> {
    let resident = || -> Result<f64> {
        let told = std::process::Command::new("ps").args(["-o", "rss=", "-p", &std::process::id().to_string()]).output()?;
        Ok(String::from_utf8(told.stdout)?.trim().parse::<f64>()? / 1024.0)
    };
    let load = || -> Result<EngineSet> {
        let [network, pages, cookies] = ENGINES.map(|name| std::fs::read(engines.join(name)));
        EngineSet::read(&network?, &pages?, &cookies?).map_err(|e| format!("{e:?}").into())
    };
    let before = resident()?;
    let set = load()?;
    println!("resident: {before:.1} MB before, {:.1} MB with a loaded set", resident()?);
    set.widen();
    println!("resident: {:.1} MB with {} lanes", resident()?, set.width());
    for (url, kind) in LOADS.iter().cycle().take(1_000) {
        std::hint::black_box(set.decide(url, "https://www.example.com/story", *kind, ON).expect("an answer"));
    }
    std::hint::black_box(set.hide_rules("https://www.example.com/story", ON).expect("rules"));
    println!("resident: {:.1} MB after 1000 matches and one page's hide rules", resident()?);
    let other = load()?;
    println!("resident: {:.1} MB with a second set beside it, as while the lists are replaced", resident()?);
    drop((set, other));
    println!("resident: {:.1} MB after both are freed (the allocator keeps some)", resident()?);
    Ok(())
}

fn ms(from: Instant) -> f64 {
    from.elapsed().as_secs_f64() * 1e3
}

fn spread(times: &mut [f64], unit: &str) -> String {
    times.sort_by(f64::total_cmp);
    let at = |part: f64| times[((times.len() - 1) as f64 * part) as usize];
    format!("median {:.2} {unit}, p95 {:.2}, p99 {:.2}, most {:.2}", at(0.5), at(0.95), at(0.99), at(1.0))
}
