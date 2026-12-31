#![forbid(unsafe_code)]

pub mod restore;
pub mod sample;
pub mod webkit;

use std::error::Error;
use std::path::Path;

pub type Result<T> = std::result::Result<T, Box<dyn Error>>;

/// The iPhone's compiled lists, by the names in its manifest, in its order.
pub const COMPILED: [&str; 7] =
    ["blocklist-01", "blocklist-02", "blocklist-03", "blocklist-04", "blocklist-05", "blocklist-pages", "blocklist-cookies-01"];

pub fn read(path: &Path) -> Result<String> {
    std::fs::read_to_string(path).map_err(|e| format!("{}: {e}", path.display()).into())
}

/// The compiled lists of a folder that `compiled.sh` filled.
pub fn compiled(folder: &Path) -> Result<Vec<Vec<webkit::Rule>>> {
    COMPILED.iter().map(|name| webkit::rules(&read(&folder.join(format!("{name}.json")))?)).collect()
}
