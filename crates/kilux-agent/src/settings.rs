//! Runtime settings the UI can change without restarting the daemon.
//!
//! They live in `$HOME/.kilux/settings.json` so a restart keeps the user's
//! choices; the process caches them in a global for cheap per-turn reads.

use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};

/// Model / reasoning / subagent switches, all optional so the config file
/// remains the source of truth for anything the user never touched.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct Settings {
    /// Provider route the selected model belongs to.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub provider: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub model: Option<String>,
    /// `low` / `medium` / `high`, forwarded as `reasoning_effort`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reasoning: Option<String>,
    /// Whether the `subagent` tool is available.
    #[serde(default = "default_subagents")]
    pub subagents: bool,
    /// Provider endpoint the settings screen wrote; empty means "use config.toml".
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub base_url: Option<String>,
    /// API key the settings screen wrote; kept out of every HTTP response.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub api_key: Option<String>,
    /// Preset new sessions start from; empty means "use config.toml".
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub preset: Option<String>,
}

fn default_subagents() -> bool {
    true
}

static SETTINGS: OnceLock<Mutex<Settings>> = OnceLock::new();

fn cell() -> &'static Mutex<Settings> {
    SETTINGS.get_or_init(|| Mutex::new(Settings { subagents: true, ..Settings::default() }))
}

fn path() -> PathBuf {
    crate::config::home_dir().join(".kilux/settings.json")
}

/// Load persisted settings into the process cache; missing file means defaults.
pub fn load() -> Settings {
    let mut loaded = Settings { subagents: true, ..Settings::default() };
    if let Ok(text) = std::fs::read_to_string(path()) {
        if let Ok(parsed) = serde_json::from_str::<Settings>(&text) {
            loaded = parsed;
        }
    }
    *cell().lock().unwrap() = loaded.clone();
    loaded
}

/// Current settings (cheap clone of a small struct).
pub fn current() -> Settings {
    cell().lock().unwrap().clone()
}

/// A partial settings write: every field is `None` when the caller left it
/// alone, and `Some(None)` when it cleared it.
#[derive(Debug, Default)]
pub struct Patch {
    pub provider: Option<Option<String>>,
    pub model: Option<Option<String>>,
    pub reasoning: Option<Option<String>>,
    pub subagents: Option<bool>,
    pub base_url: Option<Option<String>>,
    pub api_key: Option<Option<String>>,
    pub preset: Option<Option<String>>,
}

/// Apply a partial update, persist it, and return the merged result.
pub fn update(patch: Patch) -> Result<Settings> {
    let base = current();
    update_from(base, patch)
}

/// Apply a partial update over the given snapshot (rather than the process
/// cache) and persist the merged result. The server owns one snapshot per
/// state, so a write never resurrects values from another one.
pub fn update_from(settings: Settings, patch: Patch) -> Result<Settings> {
    fn text(value: Option<String>) -> Option<String> {
        value.filter(|text| !text.trim().is_empty())
    }
    let mut guard = settings;
    if let Some(value) = patch.provider {
        guard.provider = text(value);
    }
    if let Some(value) = patch.model {
        guard.model = text(value);
    }
    if let Some(value) = patch.reasoning {
        guard.reasoning = text(value);
    }
    if let Some(value) = patch.subagents {
        guard.subagents = value;
    }
    if let Some(value) = patch.base_url {
        guard.base_url = text(value);
    }
    if let Some(value) = patch.api_key {
        guard.api_key = text(value);
    }
    if let Some(value) = patch.preset {
        guard.preset = text(value);
    }
    save(&guard)?;
    *cell().lock().unwrap() = guard.clone();
    Ok(guard)
}

fn save(settings: &Settings) -> Result<()> {
    let target = path();
    if let Some(parent) = target.parent() {
        std::fs::create_dir_all(parent).with_context(|| format!("create {}", parent.display()))?;
    }
    std::fs::write(&target, serde_json::to_vec_pretty(settings)?)
        .with_context(|| format!("write {}", target.display()))?;
    // The file may carry an API key; keep it owner-only.
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(&target, std::fs::Permissions::from_mode(0o600))
            .with_context(|| format!("chmod {}", target.display()))?;
    }
    Ok(())
}
