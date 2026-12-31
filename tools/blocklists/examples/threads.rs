//! `threads <engines>`: where threads that match at once wait for each other. The same 16 loads, one thing changed at a time.

use blocker::live::Live;
use blocker::{EngineSet, Kind, Switches};
use std::sync::Barrier;
use std::time::Instant;

const ON: Switches = Switches { content_blocking: true, cookie_banner_blocking: true, opened_anyway: false };
const EACH: usize = 50_000;
const LOADS: [(&str, Kind); 8] = [
    ("https://cdn.example.net/assets/app.3f2c1a.js", Kind::Script),
    ("https://securepubads.g.doubleclick.net/tag/js/gpt.js", Kind::Script),
    ("https://images.example.net/photos/2026/12/a-long-name-of-a-photo-1600x900.jpg?w=800&q=75", Kind::Image),
    ("https://fonts.gstatic.com/s/roboto/v30/x.woff2", Kind::Font),
    ("https://api.example.com/v2/items?cursor=eyJpZCI6MTIzNDU2Nzg5MH0&limit=50&sort=newest", Kind::Fetch),
    ("https://www.google-analytics.com/g/collect?v=2&tid=G-ABC&cid=1.2", Kind::Ping),
    ("https://static.example.com/css/main.css", Kind::Style),
    ("https://shop.example.org/basket/add?item=1&back=%2Fproducts%2Flist%3Fpage%3D2", Kind::Unknown),
];

fn ask(set: &EngineSet, n: usize) {
    let (url, kind) = LOADS[n % LOADS.len()];
    std::hint::black_box(set.decide(url, "https://www.example.com/story", kind, ON).unwrap());
}

fn measure(what: &str, one: impl Fn(usize, usize) + Sync) {
    for threads in [1, 2, 4, 8] {
        let gate = Barrier::new(threads);
        let all: Vec<(f64, Vec<f64>)> = std::thread::scope(|scope| {
            let all: Vec<_> = (0..threads).map(|t| {
                let (gate, one) = (&gate, &one);
                scope.spawn(move || {
                    (0..1_000).for_each(|n| one(t, n));
                    gate.wait();
                    let begin = Instant::now();
                    let took = (0..EACH).map(|n| { let before = Instant::now(); one(t, n + t); before.elapsed().as_secs_f64() * 1e6 }).collect();
                    (begin.elapsed().as_secs_f64(), took)
                })
            }).collect();
            all.into_iter().map(|t| t.join().unwrap()).collect()
        });
        let longest = all.iter().map(|(s, _)| *s).fold(0.0, f64::max);
        let mut took: Vec<f64> = all.into_iter().flat_map(|(_, t)| t).collect();
        took.sort_by(f64::total_cmp);
        let at = |p: f64| took[((took.len() - 1) as f64 * p) as usize];
        println!("{what:<44} {threads} threads: median {:6.2} us, p95 {:7.2}, p99 {:7.2}, {:9.0} matches a second", at(0.5), at(0.95), at(0.99), took.len() as f64 / longest);
    }
}

fn main() {
    let folder = std::env::args().nth(1).expect("the folder of the engines");
    let files = ["network", "pages", "cookies"].map(|name| std::fs::read(format!("{folder}/{name}.engine")).unwrap());
    let set = || EngineSet::read(&files[0], &files[1], &files[2]).unwrap();
    let live = Live::new();
    live.replace(Some(set()));
    let one = set();
    // Read as before: the crate's own copy for each.
    let own: Vec<EngineSet> = (0..8).map(|_| set()).collect();
    measure("one lane", |_, n| ask(&live.current().unwrap(), n));
    let before = Instant::now();
    live.current().unwrap().widen();
    println!("{} more lanes took {:.1} ms", live.current().unwrap().width() - 1, before.elapsed().as_secs_f64() * 1e3);
    measure("as in the app: lanes, counted", |_, n| ask(&live.current().unwrap(), n));
    measure("one lane, not counted", |_, n| ask(&one, n));
    measure("a set for each thread, and the count", |t, n| { let _count = live.current().unwrap(); ask(&own[t], n) });
    measure("a set for each thread, not counted", |t, n| ask(&own[t], n));
}
