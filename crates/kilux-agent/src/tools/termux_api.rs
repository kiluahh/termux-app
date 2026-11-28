//! `termux_api` tool: call one Termux:API command.
//!
//! Kilux bundles the whole Termux:API script set as app assets
//! (`apps/android/app/src/main/assets/termux-api/scripts`), so every command
//! below exists in `$PREFIX/bin` on a real install. The table is generated
//! from those scripts' own `show_usage` lines: each command still documents
//! its flags with `-h`, which the tool description points the model at instead
//! of duplicating 50 argument parsers.
//!
//! Gating: reading device state is always allowed (like file reads); anything
//! that changes the device or blocks on the user escalates to the approval
//! gate. The file sandbox does not apply — these are not file effects.

use crate::config::Config;
use anyhow::{bail, Result};
use serde_json::{json, Value};
use std::time::Duration;

use super::Escalation;

/// Whether a command only observes the device or changes it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Effect {
    /// Reads device state; safe in every sandbox.
    Read,
    /// Changes device state, opens system UI, or blocks on the user.
    Device,
}

/// One Termux:API command: binary name, one-line summary, effect.
pub struct Api {
    pub name: &'static str,
    pub summary: &'static str,
    pub effect: Effect,
}

const READ: Effect = Effect::Read;
const DEVICE: Effect = Effect::Device;

/// Every bundled command with the summary its own script prints.
pub const COMMANDS: &[Api] = &[
    Api { name: "termux-audio-info", summary: "Get information about audio capabilities.", effect: READ },
    Api { name: "termux-battery-status", summary: "Get the status of the device battery.", effect: READ },
    Api { name: "termux-call-log", summary: "List call log history.", effect: READ },
    Api { name: "termux-camera-info", summary: "Get information about the device camera(s).", effect: READ },
    Api { name: "termux-clipboard-get", summary: "Get the system clipboard text.", effect: READ },
    Api { name: "termux-contact-list", summary: "List all contacts.", effect: READ },
    Api { name: "termux-infrared-frequencies", summary: "Query the infrared transmitter's supported carrier frequencies.", effect: READ },
    Api { name: "termux-location", summary: "Get the last known or requested device location.", effect: READ },
    Api { name: "termux-notification-list", summary: "Show the list of currently shown notifications.", effect: READ },
    Api { name: "termux-saf-dirs", summary: "List the folders Termux:API has been granted access to.", effect: READ },
    Api { name: "termux-saf-ls", summary: "List files and folders in a SAF folder identified by a URI.", effect: READ },
    Api { name: "termux-saf-read", summary: "Read a SAF file identified by a URI to stdout.", effect: READ },
    Api { name: "termux-saf-stat", summary: "Return SAF file or folder info as JSON.", effect: READ },
    Api { name: "termux-sensor", summary: "List sensor types and read live sensor data.", effect: READ },
    Api { name: "termux-sms-list", summary: "List SMS messages (termux-sms-inbox is deprecated).", effect: READ },
    Api { name: "termux-telephony-cellinfo", summary: "Get cell information from all radios on the device.", effect: READ },
    Api { name: "termux-telephony-deviceinfo", summary: "Get information about the telephony device.", effect: READ },
    Api { name: "termux-tts-engines", summary: "List the available text-to-speech engines.", effect: READ },
    Api { name: "termux-wifi-connectioninfo", summary: "Get information about the current wifi connection.", effect: READ },
    Api { name: "termux-wifi-scaninfo", summary: "Get information about the last wifi scan.", effect: READ },
    Api { name: "termux-brightness", summary: "Set the screen brightness between 0 and 255, or `auto`.", effect: DEVICE },
    Api { name: "termux-camera-photo", summary: "Take a photo and save it to a file in JPEG format.", effect: DEVICE },
    Api { name: "termux-clipboard-set", summary: "Set the system clipboard text (argument or stdin).", effect: DEVICE },
    Api { name: "termux-dialog", summary: "Ask the user for input with a system dialog; blocks until answered.", effect: DEVICE },
    Api { name: "termux-download", summary: "Download a resource through the system download manager.", effect: DEVICE },
    Api { name: "termux-fingerprint", summary: "Ask the fingerprint sensor to authenticate the user.", effect: DEVICE },
    Api { name: "termux-infrared-transmit", summary: "Transmit an infrared pattern such as '20,50,20,30'.", effect: DEVICE },
    Api { name: "termux-job-scheduler", summary: "Schedule a script to run at specified intervals.", effect: DEVICE },
    Api { name: "termux-keystore", summary: "Store, list or delete secrets in the Android keystore.", effect: DEVICE },
    Api { name: "termux-media-player", summary: "Play, pause or stop an audio file.", effect: DEVICE },
    Api { name: "termux-media-scan", summary: "Scan files and add them to the media content provider.", effect: DEVICE },
    Api { name: "termux-microphone-record", summary: "Record audio from the microphone.", effect: DEVICE },
    Api { name: "termux-nfc", summary: "Read from or write to an NFC tag.", effect: DEVICE },
    Api { name: "termux-notification", summary: "Display a system notification (content from -c or stdin).", effect: DEVICE },
    Api { name: "termux-notification-channel", summary: "Create or edit a notification channel.", effect: DEVICE },
    Api { name: "termux-notification-remove", summary: "Remove a notification previously shown with --id.", effect: DEVICE },
    Api { name: "termux-saf-create", summary: "Create a file in a SAF folder granted to Termux:API.", effect: DEVICE },
    Api { name: "termux-saf-managedir", summary: "Open the system file explorer to grant a SAF folder.", effect: DEVICE },
    Api { name: "termux-saf-mkdir", summary: "Create a directory through SAF.", effect: DEVICE },
    Api { name: "termux-saf-rm", summary: "Remove the SAF file or folder at a URI.", effect: DEVICE },
    Api { name: "termux-saf-write", summary: "Overwrite a SAF file with stdin.", effect: DEVICE },
    Api { name: "termux-share", summary: "Share a file (or stdin text) through the system share sheet.", effect: DEVICE },
    Api { name: "termux-sms-send", summary: "Send an SMS to the given number(s).", effect: DEVICE },
    Api { name: "termux-speech-to-text", summary: "Convert speech to text, streaming partial matches.", effect: DEVICE },
    Api { name: "termux-storage-get", summary: "Request a file from the system and write it to a path.", effect: DEVICE },
    Api { name: "termux-telephony-call", summary: "Call a telephony number.", effect: DEVICE },
    Api { name: "termux-toast", summary: "Show a short transient popup.", effect: DEVICE },
    Api { name: "termux-torch", summary: "Toggle the LED torch on or off.", effect: DEVICE },
    Api { name: "termux-tts-speak", summary: "Speak text with a system text-to-speech engine.", effect: DEVICE },
    Api { name: "termux-usb", summary: "List or request access to USB devices.", effect: DEVICE },
    Api { name: "termux-vibrate", summary: "Vibrate the device.", effect: DEVICE },
    Api { name: "termux-volume", summary: "Change the volume of an audio stream.", effect: DEVICE },
    Api { name: "termux-wallpaper", summary: "Set the wallpaper from a file.", effect: DEVICE },
    Api { name: "termux-wifi-enable", summary: "Toggle Wi-Fi on or off.", effect: DEVICE },
];

/// One command by name.
pub fn command(name: &str) -> Option<&'static Api> {
    COMMANDS.iter().find(|api| api.name == name)
}

pub fn schema() -> Value {
    let names: Vec<&str> = COMMANDS.iter().map(|api| api.name).collect();
    super::schema(
        "termux_api",
        "Call one Termux:API command on the Android device (battery, clipboard, notification, sms, camera, sensors, wifi, tts, ...). Pass the command name and its own CLI arguments; every command documents its flags with `-h`, so run `<command> -h` first when unsure. Commands that change the device or block on the user need approval.",
        json!({
            "command": {
                "type": "string",
                "enum": names,
                "description": "Termux:API command to run."
            },
            "args": {
                "type": "array",
                "items": {"type": "string"},
                "description": "Arguments passed to the command, one array entry per argv item."
            },
            "timeout_ms": {"type": "integer", "description": "Optional timeout in milliseconds (default 30000)."}
        }),
        &["command"],
    )
}

/// Run one Termux:API command.
///
/// `escaped` marks the post-approval retry; a device effect that has not been
/// approved escalates instead of running.
pub async fn run(cfg: &Config, args: &Value, escaped: bool) -> Result<String> {
    let name = args
        .get("command")
        .and_then(Value::as_str)
        .ok_or_else(|| anyhow::anyhow!("missing `command`"))?;
    let Some(api) = command(name) else {
        bail!("unknown termux api command `{name}`");
    };
    if api.effect == Effect::Device && !escaped {
        return Err(Escalation::new(format!(
            "`{}` changes the device ({}); approve to run it",
            api.name, api.summary
        )));
    }
    let argv: Vec<String> = args
        .get("args")
        .and_then(Value::as_array)
        .map(|list| {
            list.iter()
                .filter_map(Value::as_str)
                .map(str::to_string)
                .collect()
        })
        .unwrap_or_default();
    let timeout_ms = args
        .get("timeout_ms")
        .and_then(Value::as_u64)
        .unwrap_or(30_000)
        .min(600_000);

    let child = tokio::process::Command::new(api.name)
        .args(&argv)
        .current_dir(&cfg.workspace)
        .stdin(std::process::Stdio::null())
        .output();
    let output = match tokio::time::timeout(Duration::from_millis(timeout_ms), child).await {
        Err(_) => bail!("{} timed out after {timeout_ms}ms", api.name),
        Ok(Err(err)) => {
            if err.kind() == std::io::ErrorKind::NotFound {
                bail!(
                    "{} is not installed; the Kilux Termux:API package provides it (pkg install termux-api)",
                    api.name
                )
            }
            bail!("spawn {}: {err}", api.name)
        }
        Ok(Ok(output)) => output,
    };

    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    let code = output.status.code().unwrap_or(-1);
    let mut rendered = String::new();
    if !stdout.trim().is_empty() {
        rendered.push_str(stdout.trim_end());
        rendered.push('\n');
    }
    if !stderr.trim().is_empty() {
        rendered.push_str("[stderr]\n");
        rendered.push_str(stderr.trim_end());
        rendered.push('\n');
    }
    rendered.push_str(&format!("[exit {code}]"));
    Ok(rendered)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn table_has_unique_bundled_commands() {
        let mut names: Vec<&str> = COMMANDS.iter().map(|api| api.name).collect();
        names.sort_unstable();
        let count = names.len();
        names.dedup();
        assert_eq!(names.len(), count, "duplicate command in the table");
        assert!(count >= 50, "expected the full bundled set, got {count}");
        for api in COMMANDS {
            assert!(api.name.starts_with("termux-"), "bad name {}", api.name);
            assert!(!api.summary.is_empty(), "missing summary for {}", api.name);
        }
    }

    #[test]
    fn schema_offers_every_command_as_an_enum_value() {
        let schema = schema();
        let values = schema["function"]["parameters"]["properties"]["command"]["enum"]
            .as_array()
            .unwrap();
        assert_eq!(values.len(), COMMANDS.len());
        assert!(values.iter().any(|value| value.as_str() == Some("termux-battery-status")));
    }

    #[test]
    fn device_effects_escalate_until_approved() {
        let cfg = Config::for_tests();
        let toast = json!({"command": "termux-toast", "args": ["hi"]});
        let error = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(run(&cfg, &toast, false))
            .unwrap_err();
        let escalation = error.downcast::<Escalation>().expect("escalation");
        assert!(escalation.reason.contains("changes the device"));
    }

    #[test]
    fn unknown_commands_are_refused() {
        let cfg = Config::for_tests();
        let bogus = json!({"command": "termux-nope"});
        let error = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(run(&cfg, &bogus, true))
            .unwrap_err();
        assert!(error.to_string().contains("unknown termux api command"));
    }
}
