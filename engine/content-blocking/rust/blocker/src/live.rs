//! The set in use, and how a new one takes its place while others match.

use crate::engines::EngineSet;
use std::ops::Deref;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::atomic::{AtomicUsize, Ordering::SeqCst};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError, RwLock};

/// Holds the set that every match asks. The lock is there for the moment of taking a count on the set, never for a match.
#[derive(Default)]
pub struct Live {
    set: RwLock<Option<Arc<EngineSet>>>,
    /// Sets that nobody uses any more. Freeing one takes milliseconds, so a worker does it.
    old: Mutex<Vec<EngineSet>>,
    /// How many there are, so that a match can say it without the lock.
    waiting: AtomicUsize,
    renewing: Mutex<()>,
}

impl Live {
    pub const fn new() -> Live {
        Live { set: RwLock::new(None), old: Mutex::new(Vec::new()), waiting: AtomicUsize::new(0), renewing: Mutex::new(()) }
    }

    /// Puts a set in place, or takes the one in use away. The old one goes on for the matches that have it.
    pub fn replace(&self, set: Option<EngineSet>) {
        let set = set.map(Arc::new);
        let before = std::mem::replace(&mut *self.set.write().unwrap_or_else(PoisonError::into_inner), set);
        self.give_back(before);
    }

    /// After a panic in a match with `failed`: a lock of the crate inside it may be broken, and then each later match in it would panic too.
    /// The same rules are made anew from its own memory, and take its place if it is still the set in use. Another set is not touched. Takes
    /// about as long as loading, on the thread that failed. The new one has one lane until somebody widens it. `false`: it could not be made,
    /// and `failed` stays.
    pub fn renew(&self, failed: &InUse) -> bool {
        self.renew_by(failed, EngineSet::again)
    }

    /// The same with the way to make them, for the tests: what happens meanwhile can be put into it.
    pub fn renew_by(&self, failed: &InUse, make: impl FnOnce(&EngineSet) -> Option<EngineSet>) -> bool {
        let _one_at_a_time = self.renewing.lock().unwrap_or_else(PoisonError::into_inner);
        let is_in_use = |set: &Option<Arc<EngineSet>>| set.as_ref().zip(failed.set.as_ref()).is_some_and(|(a, b)| Arc::ptr_eq(a, b));
        if !is_in_use(&self.set.read().unwrap_or_else(PoisonError::into_inner)) {
            return true;
        }
        let Ok(Some(anew)) = catch_unwind(AssertUnwindSafe(|| make(failed))) else { return false };
        let anew = Some(Arc::new(anew));
        let mut set = self.set.write().unwrap_or_else(PoisonError::into_inner);
        // Somebody may have put other rules in place meanwhile. Then nobody needs these.
        let unused = if is_in_use(&set) { std::mem::replace(&mut *set, anew) } else { anew };
        drop(set);
        self.give_back(unused);
        true
    }

    /// The set in use, counted. `None` before the first one.
    pub fn current(&self) -> Option<InUse<'_>> {
        let set = self.set.read().unwrap_or_else(PoisonError::into_inner).clone()?;
        Some(InUse { live: self, set: Some(set) })
    }

    /// Whether [Live::free_old] has something to do.
    pub fn has_old(&self) -> bool {
        self.waiting.load(SeqCst) > 0
    }

    /// Frees the sets nobody uses any more, on the thread that calls. Never the main thread and never one of WebView's.
    pub fn free_old(&self) -> usize {
        let old = std::mem::take(&mut *self.old());
        self.waiting.fetch_sub(old.len(), SeqCst);
        old.len()
    }

    /// `into_inner` gives the set to exactly one of those who had a count: the last.
    fn give_back(&self, set: Option<Arc<EngineSet>>) {
        if let Some(last) = set.and_then(Arc::into_inner) {
            let mut old = self.old();
            old.push(last);
            self.waiting.fetch_add(1, SeqCst);
        }
    }

    fn old(&self) -> MutexGuard<'_, Vec<EngineSet>> {
        self.old.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

/// One match's count on the set.
pub struct InUse<'a> {
    live: &'a Live,
    set: Option<Arc<EngineSet>>,
}

impl InUse<'_> {
    pub fn is_same(&self, other: &InUse) -> bool {
        self.set.as_ref().zip(other.set.as_ref()).is_some_and(|(a, b)| Arc::ptr_eq(a, b))
    }
}

impl Deref for InUse<'_> {
    type Target = EngineSet;
    fn deref(&self) -> &EngineSet {
        self.set.as_ref().expect("the set is there until the drop")
    }
}

impl Drop for InUse<'_> {
    fn drop(&mut self) {
        self.live.give_back(self.set.take());
    }
}
