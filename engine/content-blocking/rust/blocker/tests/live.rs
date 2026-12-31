use blocker::live::Live;
use blocker::lists::List;
use blocker::{Decision, EngineSet, Kind, Switches};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering::SeqCst};

const ON: Switches = Switches { content_blocking: true, cookie_banner_blocking: true, opened_anyway: false };

fn set(host: &str) -> EngineSet {
    EngineSet::from_lists(&[List { text: &format!("||{host}^\n/both*x^\n"), cookie_banners: false }])
}

fn blocks(set: &EngineSet, host: &str) -> bool {
    set.decide(&format!("https://{host}/x"), "https://site.example/", Kind::Script, ON).unwrap() == Decision::Network
}

#[test]
fn nothing_is_there_before_the_first_set() {
    let live = Live::new();
    assert!(live.current().is_none() && !live.has_old());
    live.replace(Some(set("a.example")));
    assert!(blocks(&live.current().unwrap(), "a.example") && !live.has_old());
}

#[test]
fn an_old_set_serves_its_matches_and_is_freed_by_the_worker_alone() {
    let live = Live::new();
    live.replace(Some(set("a.example")));
    let (first, second) = (live.current().unwrap(), live.current().unwrap());
    live.replace(Some(set("b.example")));
    assert!(blocks(&first, "a.example") && !blocks(&first, "b.example"));
    assert!(blocks(&live.current().unwrap(), "b.example"));
    drop(first);
    assert!(!live.has_old(), "one match still has it");
    drop(second);
    assert!(live.has_old(), "the last match does not free it");
    assert_eq!((live.free_old(), live.has_old(), live.free_old()), (1, false, 0));
    // Nobody matches: the one who replaces puts it on the queue.
    live.replace(None);
    assert!(live.current().is_none());
    assert_eq!(live.free_old(), 1);
}

/// A match in the old set fails after a new one is in place: the new one is not touched.
#[test]
fn a_fault_in_an_old_set_leaves_the_new_one() {
    let live = Live::new();
    live.replace(Some(set("a.example")));
    let old = live.current().unwrap();
    live.replace(Some(set("b.example")));
    assert!(live.renew(&old));
    assert!(blocks(&live.current().unwrap(), "b.example"));
    drop(old);
    assert_eq!(live.free_old(), 1);
}

/// A match in the set in use fails: the same rules, made again from its own memory, take its place. Two threads that fail in it do it once.
#[test]
fn a_fault_in_the_set_in_use_makes_it_anew() {
    let live = Live::new();
    live.replace(Some(set("a.example")));
    let (first, second) = (live.current().unwrap(), live.current().unwrap());
    assert!(first.is_same(&second));
    assert!(live.renew(&first));
    let anew = live.current().unwrap();
    assert!(blocks(&anew, "a.example") && !anew.is_same(&first));
    assert!(live.renew(&second));
    assert!(live.current().unwrap().is_same(&anew), "the second one finds it done");
    drop((first, second, anew));
    assert_eq!(live.free_old(), 1);
}

/// While the rules are made anew, others come. And: they cannot be made at all.
#[test]
fn what_is_made_anew_takes_no_place_but_its_own() {
    let live = Live::new();
    live.replace(Some(set("a.example")));
    let failed = live.current().unwrap();
    assert!(!live.renew_by(&failed, |_| None));
    assert!(!live.renew_by(&failed, |_| panic!("no memory")));
    assert!(live.current().unwrap().is_same(&failed), "it stays, whatever it is worth");
    assert!(live.renew_by(&failed, |_| {
        live.replace(Some(set("b.example")));
        Some(set("a.example"))
    }));
    assert!(blocks(&live.current().unwrap(), "b.example"), "newer rules are not overwritten");
    drop(failed);
    assert_eq!(live.free_old(), 2);
}

/// Eight threads match while the set is replaced 200 times. Each answer comes whole from one set, and every set is freed once.
#[test]
fn eight_threads_match_while_the_set_is_replaced() {
    const CHANGES: usize = 200;
    let live = Live::new();
    live.replace(Some(set("a.example")));
    let (stop, asked, freed, seen) = (AtomicBool::new(false), AtomicUsize::new(0), AtomicUsize::new(0), [AtomicUsize::new(0), AtomicUsize::new(0)]);
    std::thread::scope(|threads| {
        for _ in 0..8 {
            threads.spawn(|| {
                while !stop.load(SeqCst) {
                    let set = live.current().unwrap();
                    let (a, b) = (blocks(&set, "a.example"), blocks(&set, "b.example"));
                    assert!(a != b, "an answer from two sets");
                    assert!(set.decide("https://c.example/both/1x/", "", Kind::Image, ON) == Ok(Decision::Network));
                    seen[usize::from(b)].fetch_add(1, SeqCst);
                    asked.fetch_add(1, SeqCst);
                }
            });
        }
        for n in 0..CHANGES {
            let before = asked.load(SeqCst);
            live.replace(Some(set(if n % 2 == 0 { "b.example" } else { "a.example" })));
            while asked.load(SeqCst) < before + 8 {
                std::thread::yield_now();
            }
            freed.fetch_add(live.free_old(), SeqCst);
        }
        stop.store(true, SeqCst);
    });
    freed.fetch_add(live.free_old(), SeqCst);
    assert_eq!(freed.load(SeqCst), CHANGES, "every set but the one in use");
    assert!(seen.iter().all(|n| n.load(SeqCst) > 100), "both sets were asked");
}
