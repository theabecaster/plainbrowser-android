//! Plain's content blocker. All of it is safe Rust but for one call in `shared`; the edge to the JVM is the crate `blocker-jni`.
//!
//! No error, no panic text and no log of this crate may hold an address or a rule a page matched (docs/plan/02, 2.4).
#![deny(unsafe_code)]

pub mod engines;
pub mod lists;
pub mod live;
mod shared;

pub use engines::{Broken, Decision, EngineSet, Fault, HideRules, Kind, Switches};
