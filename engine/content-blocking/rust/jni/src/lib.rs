//! The edge to the JVM: `BlockerNative.kt` names these functions, with the same numbers.
//!
//! Of this crate only [env] has unsafe code. No panic crosses into the JVM, and none is written down: its text could hold
//! an address.

mod env;

use blocker::engines::LONGEST_ADDRESS;
use blocker::live::Live;
use blocker::lists::List;
use blocker::{Broken, Decision, EngineSet, Fault, Kind, Switches};
use env::{Buffer, ByteArray, Env, ObjectArray, Unused};
use std::collections::HashSet;
use std::panic::{AssertUnwindSafe, catch_unwind};

/// The set of this process. Nothing of it is given to the JVM, so nothing there can outlive it or free it twice.
static LIVE: Live = Live::new();

/// What this library and the engine files were built from (tools/blocklists/identity.py), as rust/build.sh says it. The app packs both, and
/// engines of another build are refused: the crate reads any file of its own version, also one with rules that another lists.rs wrote.
const BUILD: &str = match option_env!("PLAIN_BLOCKER_BUILD") {
    Some(build) => build,
    None => "plain-blocker-build:none",
};

// What a call answers, in its low byte. A decision, or why there is none.
const LOAD: i32 = 0;
const BY_NETWORK: i32 = 1;
const BY_PAGES: i32 = 2;
const BY_COOKIES: i32 = 3;
const BAD_ADDRESS: i32 = 16;
const TOO_LONG: i32 = 17;
const NO_SET: i32 = 18;
/// The set in use fails and could not be made anew.
const BROKEN: i32 = 19;
const BAD_CALL: i32 = 20;
/// The matcher failed at this very address, twice. The rules are in use for every other one.
const NOT_JUDGED: i32 = 21;
const NETWORK_FILE: i32 = 32;
const PAGES_FILE: i32 = 33;
const COOKIES_FILE: i32 = 34;
const OTHER_BUILD: i32 = 35;
/// It failed while a set was made. The one in use stays.
const NOT_MADE: i32 = 36;
/// Beside it: a set that nobody uses waits for a worker to free it. In an answer of bytes it is the first one's highest bit.
const OLD_WAITS: i32 = 0x100;
const OLD_IN_BYTES: u8 = 0x80;

/// The most bytes of class names, ids and exceptions in one question.
const MOST_NAMES: usize = 256 * 1024;

impl From<Fault> for Failure {
    fn from(fault: Fault) -> Failure {
        Failure(match fault {
            Fault::Address => BAD_ADDRESS,
        })
    }
}

/// The number that a call gives back instead of its answer.
#[derive(Debug, PartialEq)]
pub struct Failure(i32);

/// Runs `work` so that no panic gets out. The set in use is not touched.
fn guarded<T>(work: impl FnOnce() -> Result<T, Failure>) -> Result<T, Failure> {
    catch_unwind(AssertUnwindSafe(work)).unwrap_or(Err(Failure(NOT_MADE)))
}

/// Asks the set in use. A page picks the addresses that are asked, so one that makes the matcher panic must cost nobody else an answer: the
/// set is made anew, and the question is asked once more. It may only have met a lock that somebody else's address broke.
fn asked<T>(live: &Live, work: impl Fn(&EngineSet) -> Result<T, Failure>) -> Result<T, Failure> {
    for _ in 0..2 {
        let set = live.current().ok_or(Failure(NO_SET))?;
        match catch_unwind(AssertUnwindSafe(|| work(&set))) {
            Ok(found) => return found,
            Err(_) if live.renew(&set) => {}
            Err(_) => return Err(Failure(BROKEN)),
        }
    }
    Err(Failure(NOT_JUDGED))
}

/// Puts engines of this build in place.
fn put(live: &Live, build: &[u8], network: &[u8], pages: &[u8], cookies: &[u8]) -> Result<i32, Failure> {
    // black_box: the text stays in the library as it is, for identity.py to find.
    if build != std::hint::black_box(BUILD).as_bytes() {
        return Err(Failure(OTHER_BUILD));
    }
    let set = EngineSet::read(network, pages, cookies).map_err(|which| {
        Failure(match which {
            Broken::Network => NETWORK_FILE,
            Broken::Pages => PAGES_FILE,
            Broken::Cookies => COOKIES_FILE,
        })
    })?;
    live.replace(Some(set));
    Ok(LOAD)
}

fn switches(bits: i32) -> Switches {
    Switches { content_blocking: bits & 1 != 0, cookie_banner_blocking: bits & 2 != 0, opened_anyway: bits & 4 != 0 }
}

fn text(bytes: &[u8]) -> Result<&str, Failure> {
    std::str::from_utf8(bytes).map_err(|_| Failure(BAD_CALL))
}

/// An address, of which `is_cut` says that it goes on. The cut may be inside of a sign.
fn address(bytes: &[u8], is_cut: bool) -> Result<&str, Failure> {
    match std::str::from_utf8(bytes) {
        Err(at) if is_cut && at.error_len().is_none() => text(&bytes[..at.valid_up_to()]),
        _ => text(bytes),
    }
}

/// Called by the JVM when it loads the library.
#[unsafe(no_mangle)]
pub extern "system" fn JNI_OnLoad(_: Unused, _: Unused) -> i32 {
    // The usual hook writes a panic's text to stderr.
    std::panic::set_hook(Box::new(|_| {}));
    0x0001_0006
}

/// Puts the three engines of the build in place, read from direct buffers. A worker calls this.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plainbrowser_engine_contentblocking_BlockerNative_load(
    env: Env, _: Unused, build: ByteArray, network: Buffer, pages: Buffer, cookies: Buffer,
) -> i32 {
    answer(&LIVE, guarded(|| put(&LIVE, &env.bytes(build, 1024)?, env.direct(&network)?, env.direct(&pages)?, env.direct(&cookies)?)))
}

/// Builds the engines from raw lists, for the case that a file of the build cannot be read. Bit n of `cookie_banners`: list n is of that kind.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plainbrowser_engine_contentblocking_BlockerNative_build(
    env: Env, _: Unused, lists: ObjectArray, cookie_banners: i32,
) -> i32 {
    answer(&LIVE, guarded(|| {
        let raw = env.byte_arrays(lists, 31)?;
        let mut all = Vec::new();
        for (n, bytes) in raw.iter().enumerate() {
            all.push(List { text: text(bytes)?, cookie_banners: cookie_banners & (1 << n) != 0 });
        }
        if all.is_empty() {
            return Err(Failure(BAD_CALL));
        }
        LIVE.replace(Some(EngineSet::from_lists(&all)));
        Ok(LOAD)
    }))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plainbrowser_engine_contentblocking_BlockerNative_unload(_: Env, _: Unused) -> i32 {
    answer(&LIVE, guarded(|| {
        LIVE.replace(None);
        Ok(LOAD)
    }))
}

/// Frees the sets that nobody uses any more, and says how many. A worker calls this.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plainbrowser_engine_contentblocking_BlockerNative_freeOld(_: Env, _: Unused) -> i32 {
    guarded(|| Ok(LIVE.free_old() as i32)).unwrap_or(0)
}

/// Lets more matches run at once in the set in use, and makes ready what the first ones would wait for ([EngineSet::widen]). A worker calls this;
/// for a set that has it already it costs a few matches.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plainbrowser_engine_contentblocking_BlockerNative_widen(_: Env, _: Unused) -> i32 {
    answer(&LIVE, guarded(|| {
        LIVE.current().ok_or(Failure(NO_SET))?.widen();
        Ok(LOAD)
    }))
}

/// Whether a load goes through. Any thread, also several at once.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plainbrowser_engine_contentblocking_BlockerNative_decide(
    env: Env, _: Unused, url: ByteArray, source: ByteArray, kind: i32, on: i32,
) -> i32 {
    let found = guarded(|| {
        let kind = Kind::from_number(kind).ok_or(Failure(BAD_CALL))?;
        let ((url, url_is_cut), (source, source_is_cut)) = (env.beginning(url, LONGEST_ADDRESS)?, env.beginning(source, LONGEST_ADDRESS)?);
        let url = address(&url, url_is_cut)?;
        // A source that is no text is a page that nobody knows.
        let source = address(&source, source_is_cut).unwrap_or("");
        asked(&LIVE, |set| {
            Ok(match set.decide(url, source, kind, switches(on))? {
                Decision::Load => LOAD,
                Decision::Network => BY_NETWORK,
                Decision::Pages => BY_PAGES,
                Decision::Cookies => BY_COOKIES,
            })
        })
    });
    answer(&LIVE, found)
}

/// With the word that an old set waits, if one does. Said after the set was given back: this very call may have been the last to use it.
fn answer(live: &Live, found: Result<i32, Failure>) -> i32 {
    found.unwrap_or_else(|Failure(why)| why) | if live.has_old() { OLD_WAITS } else { 0 }
}

/// The same for an answer of bytes.
fn told(live: &Live, found: Result<Vec<u8>, Failure>) -> Vec<u8> {
    let mut bytes = found.unwrap_or_else(|Failure(why)| vec![why as u8]);
    bytes[0] |= if live.has_old() { OLD_IN_BYTES } else { 0 };
    bytes
}

/// The hide rules of a page. First a byte that is 0 or says why there are none, with [OLD_IN_BYTES] beside it, then for each engine: 0 for off, 1 for rules without
/// names, 2 with them; its selectors, a line each; a zero byte; its exceptions, a line each; a zero byte.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plainbrowser_engine_contentblocking_BlockerNative_hideRules(
    env: Env, _: Unused, page: ByteArray, on: i32,
) -> ByteArray {
    let found = guarded(|| {
        let (page, is_cut) = env.beginning(page, LONGEST_ADDRESS)?;
        let page = address(&page, is_cut)?;
        asked(&LIVE, |set| {
            let mut out = vec![0];
            for rules in set.hide_rules(page, switches(on))? {
                out.push(rules.as_ref().map_or(0, |r| 1 + u8::from(r.by_name)));
                let rules = rules.unwrap_or_default();
                write_lines(&mut out, rules.selectors.iter());
                write_lines(&mut out, rules.exceptions.iter());
            }
            Ok(out)
        })
    });
    env.array(&told(&LIVE, found))
}

/// The selectors for names on the page. `names`: classes, a line each, a zero byte, ids, a line each. Answers as [hideRules], one list.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plainbrowser_engine_contentblocking_BlockerNative_hideByName(
    env: Env, _: Unused, cookie_banners: u8, names: ByteArray, exceptions: ByteArray,
) -> ByteArray {
    let found = guarded(|| {
        let (names, exceptions) = (env.bytes(names, MOST_NAMES)?, env.bytes(exceptions, MOST_NAMES)?);
        let (classes, ids) = text(&names)?.split_once('\0').ok_or(Failure(BAD_CALL))?;
        let exceptions: HashSet<String> = text(&exceptions)?.lines().map(str::to_owned).collect();
        asked(&LIVE, |set| {
            let mut out = vec![0];
            write_lines(&mut out, set.hide_by_name(cookie_banners != 0, classes.lines(), ids.lines(), &exceptions).iter());
            Ok(out)
        })
    });
    env.array(&told(&LIVE, found))
}

/// A selector is one line of a list, so it holds neither sign.
fn write_lines<'a>(out: &mut Vec<u8>, lines: impl Iterator<Item = &'a String>) {
    for line in lines {
        out.extend_from_slice(line.as_bytes());
        out.push(b'\n');
    }
    out.push(0);
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::Cell;

    const ON: Switches = Switches { content_blocking: true, cookie_banner_blocking: true, opened_anyway: false };

    fn set(host: &str) -> EngineSet {
        EngineSet::from_lists(&[List { text: &format!("||{host}^"), cookie_banners: false }])
    }

    fn decide(set: &EngineSet, host: &str) -> Result<Decision, Failure> {
        Ok(set.decide(&format!("https://{host}/x"), "", Kind::Script, ON)?)
    }

    /// The orders are forced: each step waits in the closure that fails, so nothing here hangs on luck.
    #[test]
    fn a_panic_costs_one_answer_at_most_and_never_the_rules() {
        let live = Live::new();
        assert_eq!(asked(&live, |set| decide(set, "a.example")), Err(Failure(NO_SET)));
        live.replace(Some(set("a.example")));
        let blocks = |host| decide(&live.current().unwrap(), host) == Ok(Decision::Network);

        // Once: the question is asked again of the same rules, and has its answer.
        let times = Cell::new(0);
        let once = |set: &EngineSet| {
            times.set(times.get() + 1);
            if times.get() == 1 { panic!("a word that must not get out") }
            decide(set, "a.example")
        };
        assert_eq!(asked(&live, once), Ok(Decision::Network));
        assert_eq!((times.get(), live.free_old()), (2, 1));

        // At every try: this one question has no answer, every other one still has.
        times.set(0);
        assert_eq!(asked::<()>(&live, |_| { times.set(times.get() + 1); panic!("again") }), Err(Failure(NOT_JUDGED)));
        assert_eq!(times.get(), 2);
        assert!(blocks("a.example"));

        // While it is asked the rules are replaced: the new ones stay, and they answer.
        times.set(0);
        let late = |set: &EngineSet| {
            times.set(times.get() + 1);
            if times.get() == 1 {
                live.replace(Some(self::set("b.example")));
                panic!("in the old set")
            }
            decide(set, "b.example")
        };
        assert_eq!(asked(&live, late), Ok(Decision::Network));
        assert!(blocks("b.example") && !blocks("a.example"));

        // A set that cannot be made leaves the one in use.
        assert_eq!(guarded::<()>(|| panic!("while it is built")), Err(Failure(NOT_MADE)));
        assert!(blocks("b.example"));
    }

    #[test]
    fn every_answer_says_that_an_old_set_waits() {
        let live = Live::new();
        live.replace(Some(set("a.example")));
        assert_eq!((answer(&live, Ok(BY_NETWORK)), told(&live, Ok(vec![0, 1])), told(&live, Err(Failure(NO_SET)))), (BY_NETWORK, vec![0, 1], vec![NO_SET as u8]));
        // The last one who used it asked for hide rules: its answer is the only one that can say it.
        let found = asked(&live, |_| { live.replace(Some(set("b.example"))); Ok(vec![0, 7]) });
        assert_eq!(told(&live, found), [OLD_IN_BYTES, 7]);
        assert_eq!(told(&live, Err(Failure(BAD_ADDRESS))), [BAD_ADDRESS as u8 | OLD_IN_BYTES]);
        assert_eq!(answer(&live, Err(Failure(BAD_ADDRESS))), BAD_ADDRESS | OLD_WAITS);
        assert_eq!(live.free_old(), 1);
        assert_eq!(answer(&live, Ok(LOAD)), LOAD);
    }

    #[test]
    fn a_cut_address_ends_with_a_whole_sign() {
        assert_eq!(address("https://a.example/é".as_bytes(), false), Ok("https://a.example/é"));
        assert_eq!(address(&"https://a.example/é".as_bytes()[..19], true), Ok("https://a.example/"));
        for bad in [&b"https://a.example/\xc3"[..], b"\xff\xfehttps"] {
            assert_eq!(address(bad, false), Err(Failure(BAD_CALL)));
        }
        assert_eq!(address(b"\xff\xfehttps", true), Err(Failure(BAD_CALL)));
    }

    #[test]
    fn only_engines_of_this_build_are_read() {
        let live = Live::new();
        let [n, p, c] = set("a.example").write();
        assert_eq!(put(&live, b"another build", &n, &p, &c), Err(Failure(OTHER_BUILD)));
        assert!(live.current().is_none());
        assert_eq!(put(&live, BUILD.as_bytes(), &n, &p, &c), Ok(LOAD));
        assert_eq!(put(&live, b"another build", &n, &p, &c), Err(Failure(OTHER_BUILD)));
        assert_eq!(put(&live, BUILD.as_bytes(), &n, &n[..9], &c), Err(Failure(PAGES_FILE)));
        assert!(live.current().is_some());
    }

    #[test]
    fn the_switches_are_three_bits() {
        let on = |a, b, c| Switches { content_blocking: a, cookie_banner_blocking: b, opened_anyway: c };
        assert_eq!([0, 1, 2, 4].map(switches), [on(false, false, false), on(true, false, false), on(false, true, false), on(false, false, true)]);
    }

    #[test]
    fn lines_end_and_lists_end() {
        let mut out = Vec::new();
        write_lines(&mut out, ["a".to_owned(), "b, c".to_owned()].iter());
        write_lines(&mut out, [].iter());
        assert_eq!(out, b"a\nb, c\n\0\0");
    }
}
