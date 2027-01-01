//! The three engines, and which of them is asked for what (docs/plan/02, 2.4, "Dispatch").

use crate::lists::{self, List, Shares};
use adblock::lists::ParseOptions;
use adblock::request::{Request, RequestType};
use adblock::url_parser::parse_url;
use adblock::{Engine, FilterSet};
use crate::shared;
use std::borrow::Cow;
use std::collections::HashSet;
use std::sync::atomic::{AtomicUsize, Ordering::Relaxed};
use std::sync::{Mutex, OnceLock, PoisonError, TryLockError};

/// How much of an address is looked at. A longer one is judged by its beginning: a page writes addresses, and no length of one may free a load.
pub const LONGEST_ADDRESS: usize = 64 * 1024;

/// What is loaded.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum Kind {
    /// A page that a person opens: the document of the top frame.
    Page = 0,
    Frame = 1,
    Script = 2,
    Style = 3,
    Image = 4,
    Font = 5,
    Media = 6,
    Fetch = 7,
    Ping = 8,
    WebSocket = 9,
    Object = 10,
    Other = 11,
    /// Nobody said. Only a rule for every type of load decides.
    Unknown = 12,
    /// Nobody said, but it was asked for with GET: a script or a fetch.
    ScriptOrFetch = 13,
    /// Nobody said, and it was sent with POST: a fetch or a beacon.
    FetchOrPing = 14,
}

impl Kind {
    pub fn from_number(number: i32) -> Option<Kind> {
        use Kind::*;
        [Page, Frame, Script, Style, Image, Font, Media, Fetch, Ping, WebSocket, Object, Other, Unknown, ScriptOrFetch, FetchOrPing].into_iter().find(|k| *k as i32 == number)
    }

    /// What the load is, or may be where nobody named it.
    fn asked_as(self) -> &'static [RequestType] {
        match self {
            Kind::Page => &[RequestType::Document],
            Kind::Frame => &[RequestType::Subdocument],
            Kind::Script => &[RequestType::Script],
            Kind::Style => &[RequestType::Stylesheet],
            Kind::Image => &[RequestType::Image],
            Kind::Font => &[RequestType::Font],
            Kind::Media => &[RequestType::Media],
            Kind::Fetch => &[RequestType::Xmlhttprequest],
            Kind::Ping => &[RequestType::Ping],
            Kind::WebSocket => &[RequestType::Websocket],
            Kind::Object => &[RequestType::Object],
            Kind::Other => &[RequestType::Other],
            // No load is a pop-up for these engines, so lists.rs uses that type as the mark of a rule for every type, and of the exceptions.
            Kind::Unknown => &[RequestType::Popup],
            Kind::ScriptOrFetch => &[RequestType::Script, RequestType::Xmlhttprequest],
            Kind::FetchOrPing => &[RequestType::Xmlhttprequest, RequestType::Ping],
        }
    }
}

/// What the person chose for the site of the page.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Switches {
    pub content_blocking: bool,
    pub cookie_banner_blocking: bool,
    /// Open Anyway.
    pub opened_anyway: bool,
}

/// Which engine stopped the load.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Decision {
    Load,
    Network,
    Pages,
    Cookies,
}

/// An address that nobody can judge: it has no host. It is not in the fault.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Fault {
    Address,
}

/// Why no set came of the files. It says which file, never what was in it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Broken {
    Network,
    Pages,
    Cookies,
}

/// The rules that hide parts of a page, from one engine.
#[derive(Debug, Default, PartialEq, Eq)]
pub struct HideRules {
    pub selectors: Vec<String>,
    /// Whether the classes and ids of the page are asked for too.
    pub by_name: bool,
    /// Goes back with those questions.
    pub exceptions: HashSet<String>,
}

/// For a public suffix the crate is asked with a page of that name at port 1, which no browser opens, and this keeps the rules for every site out of the answer.
const SUFFIXES_ASKED: &str = "@@|https://*:1/|$generichide";

/// How many matches run at once without waiting: one for each core of a phone. The crate has a lock in each engine and holds it for a whole match,
/// for the expressions that it makes ready there: eight threads on one engine did half of what one does alone, and on four lanes a third of what
/// they do on eight (docs/research/blocker-2026-12-28.md, 8).
pub const LANES: usize = 8;

/// Three engines of one snapshot, in several lanes that all read the same bytes. What they answer never changes after it was made.
pub struct EngineSet {
    files: [shared::File; 3],
    /// The first is there from the start, the others come with [EngineSet::widen].
    lanes: [OnceLock<Mutex<Lane>>; LANES],
}

/// The engines that one match has for itself.
pub struct Lane {
    network: Engine,
    pages: Engine,
    cookies: Engine,
}

impl Lane {
    fn of([network, pages, cookies]: &[shared::File; 3]) -> Result<Lane, Broken> {
        let engine = |file, which| shared::engine(file).ok_or(which);
        Ok(Lane { network: engine(network, Broken::Network)?, pages: engine(pages, Broken::Pages)?, cookies: engine(cookies, Broken::Cookies)? })
    }

    /// The first match in an engine makes the expressions that every load meets, and the first of the process those that the crate itself needs:
    /// together a hundred times as long as a match. No list names this host.
    fn warm(&self) {
        for kind in [Kind::Page, Kind::Script, Kind::Image, Kind::Fetch, Kind::Frame, Kind::ScriptOrFetch, Kind::FetchOrPing] {
            let _ = self.decide("https://nobody.invalid/", "https://somebody.invalid/", kind, Switches { content_blocking: true, cookie_banner_blocking: true, opened_anyway: false });
        }
    }
}

// WebView asks from several threads of its own. With the crate's feature "single-thread" this does not compile.
const _: () = {
    const fn needs<T: Send + Sync>() {}
    needs::<Engine>();
    needs::<EngineSet>();
};

impl EngineSet {
    /// Builds the engines from the raw lists.
    pub fn from_lists(lists: &[List]) -> EngineSet {
        EngineSet::from_shares(&lists::share_out(lists))
    }

    pub fn from_shares(shares: &Shares) -> EngineSet {
        let hiding = |lines: &str| written(&format!("{lines}{SUFFIXES_ASKED}\n"));
        EngineSet::of([hiding(&shares.network), written(&shares.pages), hiding(&shares.cookies)]).expect("the crate reads what it wrote")
    }

    /// Reads the engines that [EngineSet::write] wrote. The caller has compared their hashes with the ones made at the build: the crate
    /// trusts a file whose own checksum fits, and that checksum is no protection from somebody who can write files.
    pub fn read(network: &[u8], pages: &[u8], cookies: &[u8]) -> Result<EngineSet, Broken> {
        EngineSet::of([network, pages, cookies].map(shared::File::from))
    }

    fn of(files: [shared::File; 3]) -> Result<EngineSet, Broken> {
        let first = Lane::of(&files)?;
        let lanes: [OnceLock<Mutex<Lane>>; LANES] = Default::default();
        let _ = lanes[0].set(Mutex::new(first));
        Ok(EngineSet { files, lanes })
    }

    /// The same rules in a set of its own, with nothing of this one's state.
    pub fn again(&self) -> Option<EngineSet> {
        EngineSet::of(self.files.clone()).ok()
    }

    /// Makes the first lane ready, then the ones that are not there yet, each as soon as it is made. For a worker: a lane costs a checksum over the
    /// files. Nothing is wrong before or without it, matches at the same time only wait for each other.
    pub fn widen(&self) {
        self.in_lane(Lane::warm);
        for place in &self.lanes {
            if place.get().is_none()
                && let Ok(lane) = Lane::of(&self.files)
            {
                lane.warm();
                let _ = place.set(Mutex::new(lane));
            }
        }
    }

    /// How many matches can run at once now.
    pub fn width(&self) -> usize {
        self.lanes.iter().filter(|place| place.get().is_some()).count()
    }

    /// Does `work` with the first lane that is free. When none is, it waits for one of them, each thread for another.
    pub fn in_lane<T>(&self, work: impl FnOnce(&Lane) -> T) -> T {
        // A lane that somebody panicked in is no worse here: the crate's own lock in it says so again, and then live.rs makes the set anew.
        let there = || self.lanes.iter().filter_map(OnceLock::get);
        for lane in there() {
            match lane.try_lock() {
                Ok(lane) => return work(&lane),
                Err(TryLockError::Poisoned(lane)) => return work(&lane.into_inner()),
                Err(TryLockError::WouldBlock) => {}
            }
        }
        let own = there().nth(thread_number() % there().count()).expect("the first lane is always there");
        work(&own.lock().unwrap_or_else(PoisonError::into_inner))
    }

    /// Network, pages and cookies, in this order.
    pub fn write(&self) -> [Vec<u8>; 3] {
        self.files.each_ref().map(|file| file.to_vec())
    }

    /// See [Lane::decide].
    pub fn decide(&self, url: &str, source: &str, kind: Kind, on: Switches) -> Result<Decision, Fault> {
        self.in_lane(|lane| lane.decide(url, source, kind, on))
    }

    /// See [Lane::hide_rules].
    pub fn hide_rules(&self, page: &str, on: Switches) -> Result<[Option<HideRules>; 2], Fault> {
        self.in_lane(|lane| lane.hide_rules(page, on))
    }

    /// See [Lane::hide_by_name].
    pub fn hide_by_name<'a>(
        &self,
        cookie_banners: bool,
        classes: impl IntoIterator<Item = &'a str>,
        ids: impl IntoIterator<Item = &'a str>,
        exceptions: &HashSet<String>,
    ) -> Vec<String> {
        self.in_lane(|lane| lane.hide_by_name(cookie_banners, classes, ids, exceptions))
    }
}

impl Lane {

    /// `source` is the address of the page in the tab, or of the worker; empty when nobody knows it. One that cannot be read counts as unknown.
    /// For a page itself it does not count.
    pub fn decide(&self, url: &str, source: &str, kind: Kind, on: Switches) -> Result<Decision, Fault> {
        let (url, source) = (&*small_host(beginning(url)), &*small_host(beginning(if kind == Kind::Page { url } else { source })));
        let mut request = match Request::new(url, source, "other", "") {
            Ok(request) => request,
            // A page like about:blank or data: has no site.
            Err(adblock::request::RequestError::SourceHostnameParseError) => Request::new(url, "", "other", "").map_err(|_| Fault::Address)?,
            Err(_) => return Err(Fault::Address),
        };
        // The crate has found out by itself that ws: and wss: are sockets.
        let kind = if request.request_type == RequestType::Websocket { Kind::WebSocket } else { kind };
        let types = kind.asked_as();
        let mut blocks = |engine: &Engine| {
            let (mut is_stopped, mut is_free) = (false, false);
            for one in types {
                request.request_type = one.clone();
                // Where a load may be of two types, an exception for one counts though no rule stops that one.
                let found = engine.check_network_request_subset(&request, false, types.len() > 1);
                is_free |= found.exception.is_some();
                // What may be a fetch or a beacon is stopped only as a fetch: a page that loses one may break.
                if kind == Kind::FetchOrPing && *one == RequestType::Ping {
                    continue;
                }
                if found.important {
                    return true;
                }
                is_stopped |= found.filter.is_some();
            }
            is_stopped && !is_free
        };
        if kind == Kind::Page {
            return Ok(if on.content_blocking && !on.opened_anyway && blocks(&self.pages) { Decision::Pages } else { Decision::Load });
        }
        if on.content_blocking && blocks(&self.network) {
            return Ok(Decision::Network);
        }
        Ok(if on.cookie_banner_blocking && blocks(&self.cookies) { Decision::Cookies } else { Decision::Load })
    }

    /// The rules for a page: from Content Blocking, then from Cookie Banner Blocking. `None` where the switch is off.
    pub fn hide_rules(&self, page: &str, on: Switches) -> Result<[Option<HideRules>; 2], Fault> {
        let page = &*small_host(beginning(page));
        // An address that no rule names. An exception that still fits it frees everything on the page, hiding too.
        let anything = Request::new("https://any.invalid/", page, "other", "").map_err(|_| Fault::Address)?;
        let suffixes = suffixes(page);
        let rules = |engine: &Engine| {
            if engine.check_network_request_subset(&anything, true, true).exception.is_some() {
                return HideRules::default();
            }
            let mut found = engine.url_cosmetic_resources(page);
            for suffix in &suffixes {
                let more = engine.url_cosmetic_resources(suffix);
                found.hide_selectors.extend(more.hide_selectors);
                found.exceptions.extend(more.exceptions);
            }
            let mut selectors: Vec<String> = found.hide_selectors.into_iter().filter(|one| !found.exceptions.contains(one)).collect();
            selectors.sort_unstable();
            HideRules { selectors, by_name: !found.generichide, exceptions: found.exceptions }
        };
        Ok([on.content_blocking.then(|| rules(&self.network)), on.cookie_banner_blocking.then(|| rules(&self.cookies))])
    }

    /// More selectors, for classes and ids that are on the page. Only where [HideRules::by_name] said so.
    pub fn hide_by_name<'a>(
        &self,
        cookie_banners: bool,
        classes: impl IntoIterator<Item = &'a str>,
        ids: impl IntoIterator<Item = &'a str>,
        exceptions: &HashSet<String>,
    ) -> Vec<String> {
        let engine = if cookie_banners { &self.cookies } else { &self.network };
        engine.hidden_class_id_selectors(classes, ids, exceptions)
    }
}

/// Pages that stand for the public suffixes above that of `page`: `gov.br` for `www.site.sp.gov.br`. The crate asks from the host down to the suffix right above the
/// site (`sp.gov.br`), and never comes to a rule for the next one (`gov.br##`). One without a dot has no rule in any list, so most pages have none here.
fn suffixes(page: &str) -> Vec<String> {
    let Some(page) = parse_url(page) else { return Vec::new() };
    let above = std::iter::successors(page.domain().split_once('.'), |(_, rest)| rest.split_once('.'));
    above.skip(1).map(|(_, rest)| rest).filter(|rest| rest.contains('.')).map(|suffix| format!("https://{suffix}:1/")).collect()
}

fn beginning(address: &str) -> &str {
    &address[..address.floor_char_boundary(LONGEST_ADDRESS)]
}

/// The address with its scheme and host in small letters. The rules are kept that way, but the crate compares the host as it
/// comes. A browser has done it already, so this costs a look and no copy.
fn small_host(url: &str) -> Cow<'_, str> {
    let host = url.find("://").map_or(0, |at| at + 3);
    let end = url[host..].find(['/', '?', '#']).map_or(url.len(), |at| host + at);
    if !url[..end].bytes().any(|b| b.is_ascii_uppercase()) {
        return Cow::Borrowed(url);
    }
    let mut small = url.to_owned();
    small[..end].make_ascii_lowercase();
    Cow::Owned(small)
}

fn written(lines: &str) -> shared::File {
    let mut set = FilterSet::new(false);
    set.add_filter_list(lines.to_owned(), ParseOptions::default());
    Engine::new_with_filter_set(set).serialize().into()
}

/// Another number for each thread.
fn thread_number() -> usize {
    static NEXT: AtomicUsize = AtomicUsize::new(0);
    thread_local! { static OWN: usize = NEXT.fetch_add(1, Relaxed); }
    OWN.with(|own| *own)
}
