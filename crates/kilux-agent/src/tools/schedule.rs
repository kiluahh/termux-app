//! Model-facing automation-task tools: `schedule_create`, `schedule_list`,
//! `schedule_delete`.
//!
//! The model speaks local wall-clock time (`YYYY-MM-DDTHH:MM:SS`); the App
//! writes the device zone and its current UTC offset to `~/.kilux/timezone.json`
//! before launching kilux-agent, and this module converts that local time to the
//! `DTSTART` epoch milliseconds the scheduler stores.

use crate::config::Config;
use crate::schedule::{self, Meta};
use anyhow::{anyhow, bail, Context, Result};
use serde::Deserialize;
use serde_json::{json, Value};
use std::fs;

/// `~/.kilux/timezone.json` written by the Android app before spawning kilux-agent.
#[derive(Debug, Deserialize)]
struct DeviceZone {
    id: String,
    #[serde(rename = "offsetMinutes")]
    offset_minutes: i64,
}

fn device_zone(cfg: &Config) -> Result<DeviceZone> {
    let path = cfg.state_dir().join("timezone.json");
    let text = fs::read_to_string(&path)
        .with_context(|| format!("device time zone is unavailable ({})", path.display()))?;
    serde_json::from_str(&text).map_err(|error| anyhow!("cannot read {}: {error}", path.display()))
}

fn string_arg<'a>(args: &'a Value, name: &str) -> Result<&'a str> {
    args.get(name)
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .ok_or_else(|| anyhow!("`{name}` is required"))
}

fn frequency_name(value: &str) -> Result<&'static str> {
    match value {
        "once" => Ok("ONCE"),
        "minutely" => Ok("MINUTELY"),
        "hourly" => Ok("HOURLY"),
        "daily" => Ok("DAILY"),
        "weekly" => Ok("WEEKLY"),
        "weekdays" => Ok("WEEKDAYS"),
        "monthly" => Ok("MONTHLY"),
        other => bail!(
            "unknown frequency `{other}` (expected once, minutely, hourly, daily, weekly, weekdays or monthly)"
        ),
    }
}

/// Parse `YYYY-MM-DDTHH:MM[:SS]` or a space-separated form.
fn parse_local_time(text: &str) -> Result<(i64, u32, u32, u32, u32, u32)> {
    let (date, time) = text
        .split_once('T')
        .or_else(|| text.split_once(' '))
        .ok_or_else(|| anyhow!("`start` must look like 2026-11-28T09:00:00"))?;
    let mut dates = date.split('-');
    let year = dates
        .next()
        .and_then(|value| value.parse::<i64>().ok())
        .ok_or_else(|| anyhow!("`start` has an invalid year"))?;
    let month = dates
        .next()
        .and_then(|value| value.parse::<u32>().ok())
        .ok_or_else(|| anyhow!("`start` has an invalid month"))?;
    let day = dates
        .next()
        .and_then(|value| value.parse::<u32>().ok())
        .ok_or_else(|| anyhow!("`start` has an invalid day"))?;
    let mut times = time.split(':');
    let hour = times
        .next()
        .and_then(|value| value.parse::<u32>().ok())
        .ok_or_else(|| anyhow!("`start` has an invalid hour"))?;
    let minute = times
        .next()
        .and_then(|value| value.parse::<u32>().ok())
        .ok_or_else(|| anyhow!("`start` has an invalid minute"))?;
    let second = times
        .next()
        .map(|value| value.parse::<u32>())
        .transpose()
        .map_err(|_| anyhow!("`start` has an invalid second"))?
        .unwrap_or(0);
    if !(1..=12).contains(&month) || !(1..=31).contains(&day) || hour > 23 || minute > 59 || second > 59 {
        bail!("`start` has an out-of-range date or time");
    }
    Ok((year, month, day, hour, minute, second))
}

fn local_ms(
    year: i64,
    month: u32,
    day: u32,
    hour: u32,
    minute: u32,
    second: u32,
    offset_minutes: i64,
) -> Result<u64> {
    let days = schedule::days_from_civil(year, month, day);
    let seconds = days
        .checked_mul(86_400)
        .and_then(|value| value.checked_add(i64::from(hour) * 3_600 + i64::from(minute) * 60 + i64::from(second)))
        .and_then(|value| value.checked_sub(offset_minutes * 60))
        .ok_or_else(|| anyhow!("`start` is outside the supported range"))?;
    if seconds < 0 {
        bail!("`start` must be after 1970");
    }
    Ok(seconds as u64 * 1_000)
}

fn format_local(ms: u64, offset_minutes: i64) -> String {
    let seconds = ms / 1_000;
    let local = seconds as i64 + offset_minutes * 60;
    let days = local.div_euclid(86_400);
    let rest = local.rem_euclid(86_400);
    let (year, month, day) = schedule::civil_from_days(days);
    format!(
        "{year:04}-{month:02}-{day:02}T{:02}:{:02}:{:02}",
        rest / 3_600,
        (rest % 3_600) / 60,
        rest % 60
    )
}

fn status(schedule: &crate::schedule::Schedule) -> &'static str {
    if !schedule.enabled {
        "paused"
    } else if schedule.next_fire_at == 0 {
        "ended"
    } else {
        "active"
    }
}

fn create_schema() -> Value {
    super::schema(
        "schedule_create",
        "Create an automation task. The task sends `prompt` to an Agent session at the chosen local time and repeats by `frequency`. Use the device's local wall-clock time for `start`.",
        json!({
            "title": {
                "type": "string",
                "description": "Short task name shown in the automation list (1-80 characters)."
            },
            "prompt": {
                "type": "string",
                "description": "The instruction the Agent runs each time the task fires."
            },
            "frequency": {
                "type": "string",
                "enum": ["once", "minutely", "hourly", "daily", "weekly", "weekdays", "monthly"],
                "description": "once, every N minutes, every N hours, every N days, every N weeks on the start weekday, Monday-Friday, or every N months."
            },
            "start": {
                "type": "string",
                "description": "First run in device local time, formatted YYYY-MM-DDTHH:MM:SS."
            },
            "interval": {
                "type": "integer",
                "description": "Repeat interval for the frequency (default 1)."
            },
            "monthDay": {
                "type": "integer",
                "description": "Day of the month for monthly tasks (1-31; defaults to the start day; short months use the month end)."
            },
            "target": {
                "type": "string",
                "enum": ["new_once", "new"],
                "description": "new_once creates one session on the first run and reuses it; new creates a session for every run."
            }
        }),
        &["title", "prompt", "frequency", "start"],
    )
}

fn list_schema() -> Value {
    super::schema(
        "schedule_list",
        "List the automation tasks on this device with their state and next run.",
        json!({}),
        &[],
    )
}

fn delete_schema() -> Value {
    super::schema(
        "schedule_delete",
        "Delete an automation task by id. Sessions the task already created are kept.",
        json!({
            "id": {
                "type": "string",
                "description": "Task id from schedule_list, such as sch-6f1c2a9b."
            }
        }),
        &["id"],
    )
}

pub fn schemas() -> Vec<Value> {
    vec![create_schema(), list_schema(), delete_schema()]
}

/// Create a task from local wall-clock arguments.
pub fn create(cfg: &Config, args: &Value) -> Result<String> {
    let title = string_arg(args, "title")?;
    let prompt = string_arg(args, "prompt")?;
    let frequency = frequency_name(string_arg(args, "frequency")?)?;
    let start = string_arg(args, "start")?;
    let interval = args
        .get("interval")
        .and_then(Value::as_u64)
        .unwrap_or(1);
    let target = args
        .get("target")
        .and_then(Value::as_str)
        .unwrap_or("new_once");
    let zone = device_zone(cfg)?;
    let (year, month, day, hour, minute, second) = parse_local_time(start)?;
    let ms = local_ms(year, month, day, hour, minute, second, zone.offset_minutes)?;

    let mut rrule = format!("FREQ={frequency};INTERVAL={}", if frequency == "ONCE" { 1 } else { interval });
    if let Some(day_of_month) = args.get("monthDay").and_then(Value::as_u64) {
        if frequency != "MONTHLY" {
            bail!("`monthDay` is only valid with frequency `monthly`");
        }
        if !(1..=31).contains(&day_of_month) {
            bail!("`monthDay` must be between 1 and 31");
        }
        rrule.push_str(&format!(";BYMONTHDAY={day_of_month}"));
    }
    rrule.push_str(&format!(";DTSTART={ms}"));

    let schedule = schedule::create_with(
        cfg,
        title,
        prompt,
        &rrule,
        true,
        &Meta {
            time_zone: zone.id.clone(),
            target: target.to_string(),
            workspace: String::new(),
        },
    )?;
    let next = if schedule.next_fire_at == 0 {
        "not scheduled".to_string()
    } else {
        format!(
            "next run {} ({})",
            format_local(schedule.next_fire_at, zone.offset_minutes),
            schedule.time_zone
        )
    };
    Ok(format!(
        "Created automation task `{}` ({}): {}, {}.",
        schedule.id,
        schedule.title,
        format!("{frequency} every {interval}"),
        next
    ))
}

/// List tasks without requiring the device zone (falls back to raw epoch text).
pub fn list(cfg: &Config) -> Result<String> {
    let zone = device_zone(cfg).ok();
    let rows = schedule::list(cfg);
    if rows.is_empty() {
        return Ok("No automation tasks.".to_string());
    }
    let mut lines = Vec::new();
    for row in rows {
        let next = if row.next_fire_at == 0 {
            "no next run".to_string()
        } else if let Some(zone) = &zone {
            format!("next {}", format_local(row.next_fire_at, zone.offset_minutes))
        } else {
            format!("next {}", row.next_fire_at)
        };
        lines.push(format!(
            "- {} · {} · {} · {} · {}",
            row.id,
            row.title,
            status(&row),
            next,
            row.rrule
        ));
    }
    Ok(lines.join("\n"))
}

/// Delete a task by id.
pub fn delete(cfg: &Config, args: &Value) -> Result<String> {
    let id = string_arg(args, "id")?;
    schedule::delete(cfg, id)?;
    Ok(format!("Deleted automation task `{id}`. Sessions it created are kept."))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn cfg() -> Config {
        let cfg = Config::for_tests();
        std::fs::create_dir_all(cfg.state_dir()).unwrap();
        std::fs::write(
            cfg.state_dir().join("timezone.json"),
            r#"{"id":"Asia/Shanghai","offsetMinutes":480}"#,
        )
        .unwrap();
        cfg
    }

    #[test]
    fn local_time_conversion_uses_the_device_offset() {
        let ms = local_ms(2026, 11, 28, 9, 0, 0, 480).unwrap();
        assert_eq!(ms, 1_795_827_600_000);
        assert_eq!(format_local(ms, 480), "2026-11-28T09:00:00");
        assert_eq!(format_local(ms, 0), "2026-11-28T01:00:00");
        // 日期跨月的边界也由 days_from_civil 统一处理。
        let ms = local_ms(2027, 1, 1, 0, 0, 0, 480).unwrap();
        assert_eq!(format_local(ms, 480), "2027-01-01T00:00:00");
    }

    #[test]
    fn create_list_and_delete_round_trip() {
        let cfg = cfg();
        let created = create(
            &cfg,
            &json!({
                "title": "晨间摘要",
                "prompt": "总结昨天的提交",
                "frequency": "daily",
                "start": "2099-01-01T09:00:00",
            }),
        )
        .unwrap();
        assert!(created.contains("Created automation task"), "{created}");
        assert!(created.contains("晨间摘要"), "{created}");

        let listed = list(&cfg).unwrap();
        assert!(listed.contains("晨间摘要"), "{listed}");
        assert!(listed.contains("active"), "{listed}");
        let id = listed
            .lines()
            .find(|line| line.contains("晨间摘要"))
            .and_then(|line| line.split(' ').nth(1))
            .unwrap()
            .to_string();
        assert!(id.starts_with("sch-"), "{id}");

        delete(&cfg, &json!({ "id": id })).unwrap();
        assert_eq!(list(&cfg).unwrap(), "No automation tasks.");
    }

    #[test]
    fn monthly_accepts_month_day_and_rejects_it_elsewhere() {
        let cfg = cfg();
        let created = create(
            &cfg,
            &json!({
                "title": "月底结算",
                "prompt": "p",
                "frequency": "monthly",
                "start": "2099-01-31T09:00:00",
                "monthDay": 31,
            }),
        )
        .unwrap();
        assert!(created.contains("MONTHLY"), "{created}");
        assert_eq!(
            schedule::list(&cfg)[0].rrule.contains("BYMONTHDAY=31"),
            true
        );
        let error = create(
            &cfg,
            &json!({
                "title": "t",
                "prompt": "p",
                "frequency": "daily",
                "start": "2099-01-01T09:00:00",
                "monthDay": 1,
            }),
        )
        .unwrap_err()
        .to_string();
        assert!(error.contains("monthDay"), "{error}");
    }

    #[test]
    fn a_missing_timezone_file_is_reported() {
        let cfg = Config::for_tests();
        let error = create(
            &cfg,
            &json!({
                "title": "t",
                "prompt": "p",
                "frequency": "today",
                "start": "2099-01-01T09:00:00",
            }),
        )
        .unwrap_err()
        .to_string();
        assert!(error.contains("frequency"), "{error}");
        let error = create(
            &cfg,
            &json!({
                "title": "t",
                "prompt": "p",
                "frequency": "daily",
                "start": "2099-01-01T09:00:00",
            }),
        )
        .unwrap_err()
        .to_string();
        assert!(error.contains("time zone"), "{error}");
    }
}
