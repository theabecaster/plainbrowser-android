#!/usr/bin/env python3
"""Breaks the rules of the blocker's Rust one by one, in a copy, and checks that its tests notice each.

scripts/blocker-rust-mutants.py [part of a name ...]

Runs in the job queue, on a Mac with the Rust of engine/content-blocking/rust. A break is noticed when an assertion of a test fails: a copy that
does not compile, a test that does not end and a run without tests do not count. Exit 1: a break that no test noticed, or one whose line is gone.
"""
import os
import pathlib
import re
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts/lib"))
import mutants  # noqa: E402

RUST = "engine/content-blocking/rust"
LISTS, ENGINES, LIVE, JNI = "blocker/src/lists.rs", "blocker/src/engines.rs", "blocker/src/live.rs", "jni/src/lib.rs"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("lists: a block never closes", LISTS, "depth = depth.saturating_sub(1);", ""),
    ("lists: an end too many ends the program's count", LISTS, "depth.saturating_sub(1)", "depth.wrapping_sub(1)"),
    ("lists: blocks do not nest", LISTS, "depth += 1;", "depth = 1;"),
    ("lists: a header is a rule", LISTS, " && !line.starts_with('[')", ""),
    ("lists: only \\n ends a line", LISTS, "matches!(c, '\\n' | '\\r'", "matches!(c, '\\n'"),
    ("lists: the header from any line", LISTS, ".take(40)", ".take(400)"),
    ("share: a line comes twice", LISTS, "if !seen.insert(line) {", "if !seen.insert(line) && line.is_empty() {"),
    ("share: the Cookie List keeps its exceptions", LISTS, "                add(&mut shares.network, &written);\n                add(&mut shares.cookies", "                if !list.cookie_banners { add(&mut shares.network, &written); }\n                add(&mut shares.cookies"),
    ("share: the Cookie List gets no exceptions", LISTS, "                add(&mut shares.cookies, &written);\n", ""),
    ("share: cookie rules go to the blocking engine", LISTS, "if list.cookie_banners { &mut shares.cookies } else { &mut shares.network }", "&mut shares.network"),
    ("share: hiding exceptions are block rules", LISTS, 'line.starts_with("@@") || line.contains("#@")', 'line.starts_with("@@")'),
    ("share: a page rule leaves its iframes out", LISTS, 'others: Some(write(&["subdocument"])), page: Some', "others: None, page: Some"),
    ("share: a rule for scripts and pages stops the page", LISTS, 'Block { others: Some(write(&[&["subdocument"], types.as_slice()].concat())), page: None }', 'Block { others: Some(write(&[&["subdocument"], types.as_slice()].concat())), page: Some(write(&["document"])) }'),
    ("share: popup is no page", LISTS, 'matches!(option, "document" | "doc" | "popup")', 'matches!(option, "document" | "doc")'),
    ("share: a script's exception opens the page", LISTS, "if reaches_pages(&written) {", "if true {"),
    ("share: generichide opens the page", LISTS, 'matches!(name(o), "generichide" | "ghide")) {\n        return false', "o.is_empty()) {\n        return false"),
    ("share: a whole page's exception is for its document", LISTS, 'return format!("@@*$domain={host}");', "return line.to_owned();"),
    ("share: a replacement blocks", LISTS, "return Some(Left::Replaces);", "return None;"),
    ("share: every expression is taken", LISTS, "'{' | '|' => return false", "'\\0' => return false"),
    ("share: ~document is refused", LISTS, 'if all.iter().any(|o| matches!(*o, "~document" | "~doc")) {', "if all.is_empty() && !line.is_empty() && line.is_empty() {"),
    ("share: a site under any ending has none", LISTS, "Some(name) => ENDINGS.iter().map(|end| format!(\"{name}.{end}\")).collect(),", "Some(name) => vec![name.to_owned()],"),
    ("share: a host with a port loses its anchor", LISTS, "/^[a-z]+:\\/\\/([^\\/?#:]*\\.)?\"", "/\""),
    ("share: a host with a port has no subdomains", LISTS, "([^\\/?#:]*\\.)?\"", "\""),
    ("share: any host that ends so has the port's rule", LISTS, "([^\\/?#:]*\\.)?\"", "[^\\/?#:]*\""),
    ("share: a dot of the pattern is any sign", LISTS, "'.' | '/' | '?' | '+'", "'/' | '?' | '+'"),
    ("share: the pattern's end is forgotten", LISTS, "|p| (p, \"$\")", "|p| (p, \"\")"),
    ("share: badfilter stays where it stood", LISTS, ".filter(|o| *o != \"badfilter\")", ""),
    ("share: badfilter names no iframe", LISTS, "block.others.iter().for_each(|rule| add(engine, &(rule.to_owned() + bad)));", "add(engine, &(line.to_owned() + bad));"),
    ("share: badfilter for a page is left out", LISTS, "                block.page.iter().for_each(|rule| add(&mut shares.pages, &(rule.to_owned() + bad)));\n", ""),
    ("unknown: a block rule for every type is not for it", LISTS, "return Block { others: Some(with(line, \"all\")), page: None };", "return Block { others: Some(line.to_owned()), page: None };"),
    ("unknown: an exception for scripts is not for it", LISTS, "        with(exception, \"popup\")\n", "        exception.to_owned()\n"),
    ("unknown: an exception for every type is not for it", LISTS, "        with(exception, \"all\")\n", "        exception.to_owned()\n"),
    ("unknown: an exception for a document is for it", LISTS, "types.iter().all(|o| matches!(**o, \"document\" | \"doc\")) || ", ""),
    ("share: a site in other letters stays so", LISTS, "return if sites.is_ascii()", "return if !sites.is_empty()"),
    ("engines: the page asks the network engine too", ENGINES, "        if kind == Kind::Page {\n            return Ok(if", "        if kind == Kind::Page && !blocks(&self.network) {\n            return Ok(if"),
    ("engines: Open Anyway does nothing", ENGINES, " && !on.opened_anyway", ""),
    ("engines: Open Anyway opens everything", ENGINES, "if on.content_blocking && blocks(&self.network)", "if on.content_blocking && !on.opened_anyway && blocks(&self.network)"),
    ("engines: the page rules ask no switch", ENGINES, "if on.content_blocking && !on.opened_anyway", "if !on.opened_anyway"),
    ("engines: cookie rules hang on content blocking", ENGINES, "if on.cookie_banner_blocking && blocks", "if on.content_blocking && on.cookie_banner_blocking && blocks"),
    ("engines: a page has a source", ENGINES, "if kind == Kind::Page { url } else { source }", "source"),
    ("engines: an unknown load is of the type other", ENGINES, "Kind::Unknown => &[RequestType::Popup]", "Kind::Unknown => &[RequestType::Other]"),
    ("engines: an unknown load is a script", ENGINES, "Kind::Unknown => &[RequestType::Popup]", "Kind::Unknown => &[RequestType::Script]"),
    ("either: a script or a fetch is a script", ENGINES, "Kind::ScriptOrFetch => &[RequestType::Script, RequestType::Xmlhttprequest]", "Kind::ScriptOrFetch => &[RequestType::Script]"),
    ("either: a script or a fetch is a fetch", ENGINES, "Kind::ScriptOrFetch => &[RequestType::Script, RequestType::Xmlhttprequest]", "Kind::ScriptOrFetch => &[RequestType::Xmlhttprequest]"),
    ("either: a fetch or a beacon is a fetch", ENGINES, "Kind::FetchOrPing => &[RequestType::Xmlhttprequest, RequestType::Ping]", "Kind::FetchOrPing => &[RequestType::Xmlhttprequest]"),
    ("either: an exception without a rule beside it is not asked", ENGINES, "&request, false, types.len() > 1)", "&request, false, false)"),
    ("either: the exception for the last type counts alone", ENGINES, "is_free |= ", "is_free = "),
    ("either: the rule for the last type counts alone", ENGINES, "is_stopped |= ", "is_stopped = "),
    ("either: no exception counts", ENGINES, "is_stopped && !is_free", "is_stopped"),
    ("either: an important rule is as any other", ENGINES, "if found.important {", "if false {"),
    ("either: a rule for beacons stops a fetch", ENGINES, "if kind == Kind::FetchOrPing && *one == RequestType::Ping {", "if false {"),
    ("either: a rule for beacons stops none", ENGINES, "if kind == Kind::FetchOrPing && *one", "if *one"),
    ("suffix: its rules are not asked", ENGINES, "for suffix in &suffixes {", "for suffix in &suffixes[..0] {"),
    ("suffix: the site's exceptions do not reach them", ENGINES, ".filter(|one| !found.exceptions.contains(one))", ""),
    ("suffix: its exceptions do not count", ENGINES, "                found.exceptions.extend(more.exceptions);\n", ""),
    ("suffix: the rules for every site come back", ENGINES, "{lines}{SUFFIXES_ASKED}\\n", "{lines}"),
    ("suffix: any page is asked without them", ENGINES, "@@|https://*:1/|$generichide", "@@|https://$generichide"),
    ("engines: a socket is what the caller says", ENGINES, "let kind = if request.request_type == RequestType::Websocket { Kind::WebSocket } else { kind };", ""),
    ("engines: capitals are another host", ENGINES, "small[..end].make_ascii_lowercase();", ""),
    ("engines: capitals in the path go too", ENGINES, "small[..end].make_ascii_lowercase();", "small.make_ascii_lowercase();"),
    ("engines: any length", ENGINES, "&address[..address.floor_char_boundary(LONGEST_ADDRESS)]", "address"),
    ("engines: a long address is no address", ENGINES, "&address[..address.floor_char_boundary(LONGEST_ADDRESS)]", "if address.len() > LONGEST_ADDRESS { \"\" } else { address }"),
    ("engines: a sign is cut in two", ENGINES, "&address[..address.floor_char_boundary(LONGEST_ADDRESS)]", "&address[..address.len().min(LONGEST_ADDRESS)]"),
    ("engines: a source without a host is a fault", ENGINES, 'Request::new(url, "", "other", "").map_err(|_| Fault::Address)?', "return Err(Fault::Address)"),
    ("engines: generichide is not said", ENGINES, "by_name: !found.generichide", "by_name: true"),
    ("engines: a free page hides", ENGINES, "if engine.check_network_request_subset(&anything, true, true).exception.is_some() {", "if false {"),
    ("engines: names of the other engine", ENGINES, "let engine = if cookie_banners { &self.cookies } else { &self.network };", "let engine = &self.network;"),
    ("engines: a broken file is an empty engine", ENGINES, "shared::engine(file).ok_or(which)", "{ let _: Broken = which; Ok::<_, Broken>(shared::engine(file).unwrap_or_default()) }"),
    ("lanes: only the first is tried", ENGINES, "Err(TryLockError::WouldBlock) => {}", "Err(TryLockError::WouldBlock) => break,"),
    ("lanes: none is added", ENGINES, "if place.get().is_none()", "if place.get().is_some()"),
    ("lanes: the pages' rules for the cookies", ENGINES, "cookies: engine(cookies, Broken::Cookies)?", "cookies: engine(pages, Broken::Cookies)?"),
    ("lanes: a set made again shares the broken ones", LIVE, "self.renew_by(failed, EngineSet::again)", "self.renew_by(failed, |_| None)"),
    ("live: the last match frees the set", LIVE, "            let mut old = self.old();\n            old.push(last);\n            self.waiting.fetch_add(1, SeqCst);", "            drop(last);"),
    ("live: the one who replaces frees it", LIVE, "        self.give_back(before);", "        drop(before);"),
    ("live: the count of old sets stays", LIVE, "        self.waiting.fetch_sub(old.len(), SeqCst);\n", ""),
    ("jni: after a panic the broken set stays", JNI, "Err(_) if live.renew(&set) => {}", "Err(_) => {}"),
    ("jni: a panic takes the rules away", JNI, "Err(_) if live.renew(&set) => {}", "Err(_) => live.replace(None),"),
    ("jni: it is not asked again", JNI, "for _ in 0..2 {", "for _ in 0..1 {"),
    ("jni: engines of any build", JNI, "if build != std::hint::black_box(BUILD).as_bytes() {", "if false {"),
    ("jni: a cut inside of a sign is a fault", JNI, "Err(at) if is_cut && at.error_len().is_none()", "Err(at) if !is_cut && is_cut && at.error_len().is_none()"),
    ("jni: an address that ends inside of a sign is taken", JNI, "if is_cut && at.error_len()", "if at.error_len()"),
    ("live: a fault in an old set costs the new one", LIVE, "        if !is_in_use(&self.set.read().unwrap_or_else(PoisonError::into_inner)) {\n            return true;\n        }\n", ""),
    ("live: a set that came meanwhile is overwritten", LIVE, "if is_in_use(&set) { std::mem", "if set.is_some() { std::mem"),
    ("jni: Open Anyway is another bit", JNI, "opened_anyway: bits & 4 != 0", "opened_anyway: bits & 2 != 0"),
    ("jni: nobody hears of old sets", JNI, "if live.has_old() { OLD_WAITS } else { 0 }", "0"),
    ("jni: an answer of bytes does not say it", JNI, "if live.has_old() { OLD_IN_BYTES } else { 0 }", "0"),
]


def run(copy):
    environment = {**os.environ, "CARGO_TARGET_DIR": str(ROOT / "build/cargo-mutants")}
    out = subprocess.run(["cargo", "test", "--locked", "--offline", "-j", "4", "-p", "blocker", "-p", "blocker-jni", "--no-fail-fast"], cwd=copy / RUST,
                         capture_output=True, text=True, timeout=240, env=environment)
    text = out.stdout + out.stderr
    count = sum(int(n) for n in re.findall(r"^running (\d+) tests?$", text, re.M))
    failed = re.findall(r"^test (\S+) \.\.\. FAILED$", text, re.M)
    return out.returncode, count, failed, "assertion" in text or "panicked at blocker/tests" in text, text


def main():
    copy, breaks, bad = ROOT / "build/blocker-rust-mutants", mutants.pick(BREAKS), []
    shutil.rmtree(copy, ignore_errors=True)
    for part in (RUST, "tools/blocklists"):
        # New times on the files: cargo would take what the last run left of a broken rule for up to date.
        shutil.copytree(ROOT / part, copy / part, ignore=shutil.ignore_patterns("target"), copy_function=shutil.copyfile)
    try:
        code, count, failed, _, text = run(copy)
        if code or not count:
            print(f"FAILED before anything was broken: {failed} {text[-1500:]}")
            return 1
        print(f"as it is: {count} tests pass", flush=True)
        for name, file, old, new in breaks:
            path = copy / RUST / file
            good = path.read_text()
            if good.count(old) != 1:
                bad.append(name)
                print(f"GONE     {name}: its line is there {good.count(old)} times", flush=True)
                continue
            path.write_text(good.replace(old, new))
            try:
                code, count, failed, asserted, text = run(copy)
                if code and failed and asserted:
                    print(f"noticed  {name}: {', '.join(failed[:3])}", flush=True)
                else:
                    bad.append(name)
                    why = "no test noticed" if not code else "it does not compile: " + "".join(re.findall(r"^error.*$", text, re.M)[:2]) if not count else "failed without an assertion"
                    print(f"MISSED   {name}: {why}", flush=True)
            except subprocess.TimeoutExpired:
                bad.append(name)
                print(f"MISSED   {name}: did not end", flush=True)
            finally:
                path.write_text(good)
    finally:
        shutil.rmtree(copy, ignore_errors=True)
    print(f"{len(breaks) - len(bad)} of {len(breaks)} breaks noticed")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
