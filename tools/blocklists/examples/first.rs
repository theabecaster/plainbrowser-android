//! `first <raw lists> <blocking-cases.json>`: what the first match of an address costs, over the addresses of the iPhone's vectors, which are of real
//! pages. One set of rules is read anew for each round, so nothing in it is ready yet. Then the same addresses with another query, which are new
//! to a set that has been used, and then the same ones again.

use blocker::lists::List;
use blocker::{EngineSet, Kind, Switches};
use std::collections::BTreeMap;
use std::time::Instant;

const ON: Switches = Switches { content_blocking: true, cookie_banner_blocking: true, opened_anyway: false };
const ROUNDS: usize = 200;

fn spread(all: &[f64]) -> String {
    let mut all = all.to_vec();
    all.sort_by(f64::total_cmp);
    let at = |part: f64| all[((all.len() - 1) as f64 * part) as usize];
    let mean = all.iter().sum::<f64>() / all.len() as f64;
    format!("median {:7.2} us, p95 {:7.2}, p99 {:7.2}, most {:8.2}, mean {mean:6.2}", at(0.5), at(0.95), at(0.99), at(1.0))
}

fn main() {
    let words: Vec<String> = std::env::args().skip(1).collect();
    let read = |path: String| std::fs::read_to_string(&path).unwrap_or_else(|_| panic!("no {path}"));
    let raw = |file: &str| read(format!("{}/{file}", words[0]));
    let record: serde_json::Value = serde_json::from_str(&raw("inputs.json")).unwrap();
    let texts: Vec<(String, bool)> = record["sources"].as_array().unwrap().iter()
        .map(|s| (raw(s["file"].as_str().unwrap()), s["name"] == "EasyList Cookie List")).collect();
    let lists: Vec<List> = texts.iter().map(|(text, cookies)| List { text, cookie_banners: *cookies }).collect();
    let files = EngineSet::from_lists(&lists).write();

    let cases: serde_json::Value = serde_json::from_str(&read(words[1].clone())).unwrap();
    let mut loads: Vec<(String, String, Kind)> = Vec::new();
    for case in cases["pages"].as_array().unwrap() {
        for load in case["loads"].as_array().unwrap() {
            let kind = match load["kind"].as_str().unwrap() {
                "script" => Kind::Script,
                "image" => Kind::Image,
                "fetch" => Kind::Fetch,
                "document" => Kind::Frame,
                "style-sheet" => Kind::Style,
                other => panic!("{other}"),
            };
            let load = (load["url"].as_str().unwrap().to_owned(), case["page"].as_str().unwrap().to_owned(), kind);
            if !loads.contains(&load) {
                loads.push(load);
            }
        }
    }
    let changed: Vec<(String, String, Kind)> =
        loads.iter().map(|(url, page, kind)| (format!("{url}{}n=1", if url.contains('?') { "&" } else { "?" }), page.clone(), *kind)).collect();

    let mut passes: [Vec<f64>; 3] = Default::default();
    let mut opening = Vec::new();
    let mut own: BTreeMap<usize, Vec<f64>> = BTreeMap::new();
    for round in 0..ROUNDS {
        let set = EngineSet::read(&files[0], &files[1], &files[2]).unwrap();
        for (pass, loads) in [&loads, &changed, &changed].into_iter().enumerate() {
            for step in 0..loads.len() {
                // Another one begins in each round, so that no address pays for being the first of all.
                let n = (step + round) % loads.len();
                let (url, page, kind) = &loads[n];
                let before = Instant::now();
                std::hint::black_box(set.decide(url, page, *kind, ON).unwrap());
                let took = before.elapsed().as_secs_f64() * 1e6;
                passes[pass].push(took);
                if pass == 0 {
                    if step == 0 { opening.push(took) } else { own.entry(n).or_default().push(took) }
                }
            }
        }
    }
    println!("{} addresses, {ROUNDS} times", loads.len());
    println!("the very first of a set : {}", spread(&opening));
    println!("each address, new set   : {}", spread(&passes[0]));
    println!("new addresses, used set : {}", spread(&passes[1]));
    println!("the same once more      : {}", spread(&passes[2]));
    let mut own: Vec<(usize, Vec<f64>)> = own.into_iter().collect();
    let middle = |all: &Vec<f64>| { let mut all = all.clone(); all.sort_by(f64::total_cmp); all[all.len() / 2] };
    own.sort_by(|a, b| middle(&b.1).total_cmp(&middle(&a.1)));
    for (n, all) in own.iter().take(8) {
        println!("    {} {}", spread(all), loads[*n].0);
    }
}
