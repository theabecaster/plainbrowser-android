//! One copy of an engine file, read by several engines. The only unsafe code of this crate.
#![allow(unsafe_code)]

use adblock::Engine;
use std::sync::Arc;

/// The bytes that `Engine::serialize` wrote.
pub(crate) type File = Arc<[u8]>;

/// An engine that reads `file` where it lies, so that the next one costs its checksum and no memory. `None`: the crate refuses it.
pub(crate) fn engine(file: &File) -> Option<Engine> {
    let mut engine = Engine::default();
    // SAFETY: the crate asks that `as_ref` always gives the same bytes and that nobody changes them while the engine lives. The engine keeps a
    // count of its own on the Arc, so they stay where they are. Nobody can change what is in it: the type has no way to do so from inside, and
    // `Arc::get_mut` is called nowhere and would refuse while a second count is there.
    unsafe { engine.deserialize_from_owner(Arc::clone(file)) }.ok()?;
    Some(engine)
}
