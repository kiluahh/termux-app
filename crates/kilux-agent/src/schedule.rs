//! 自动化任务：定时把一段指令送进会话跑一轮 Agent。
//!
//! 一条任务 =「标题 + 指令 + 重复规则 + 投递记录」。重复规则只做 Kilux 内核能算的
//! RFC 5545 子集（`FREQ` / `INTERVAL` / `DTSTART`）：时区由客户端在 `DTSTART` 里算成
//! epoch 毫秒，内核只做「上一次 + INTERVAL」的纯毫秒加法，不处理夏令时——Android 设备
//! 换时区是极少数，换过之后用户重存一次任务即可。
//!
//! 文件落在 `$HOME/.kilux/schedules.json`，和 `plugins.json` 同级；写盘先写 `.tmp`
//! 再 rename，进程被杀也不会留下半截 JSON。真正的投递（建会话、跑一轮、写记录）
//! 在 [`crate::server`]，这里只负责数据与排期算术。

use crate::config::Config;
use anyhow::{anyhow, bail, Context, Result};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};

/// 标题字数上限，和契约一致（字符数，不是字节数）。
pub const MAX_TITLE_CHARS: usize = 80;

/// 每条任务保留的投递记录条数。
pub const MAX_RECORDS: usize = 20;

const DAY_MS: u64 = 86_400_000;
const HOUR_MS: u64 = 3_600_000;
const MINUTE_MS: u64 = 60_000;

/// 进程内计数：同一毫秒内连建两条任务也不会撞 id。
static COUNTER: AtomicU64 = AtomicU64::new(0);

/// 一条自动化任务；字段名与接口契约一致（camelCase）。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Schedule {
    pub id: String,
    pub title: String,
    pub prompt: String,
    /// 原始规则文本，页面要按它显示「每 15 分钟 / 每天 09:00」。
    pub rrule: String,
    /// 规则所在的 IANA 时区；界面据此显示「UTC+08:00 · 中国标准时间」。
    /// 排期算术仍以 `DTSTART` 的 epoch 毫秒为准，这里只是显示与回填。
    #[serde(default)]
    pub time_zone: String,
    /// 执行位置：`new_once` 首次运行建会话并复用，`new` 每次运行新建会话。
    #[serde(default = "default_target")]
    pub target: String,
    /// 关联工作区路径；空串表示默认工作区。
    #[serde(default)]
    pub workspace: String,
    #[serde(default)]
    pub enabled: bool,
    #[serde(default)]
    pub created_at: u64,
    /// 0 表示不会再跑：一次性任务已执行，或任务被暂停。
    #[serde(default)]
    pub next_fire_at: u64,
    #[serde(default)]
    pub last_fired_at: u64,
    #[serde(default)]
    pub last_session_id: String,
    #[serde(default)]
    pub last_error: String,
    #[serde(default)]
    pub records: Vec<Record>,
}

fn default_target() -> String {
    "new_once".to_string()
}

/// 新建任务时与规则无关的三项展示/去向字段。
#[derive(Debug, Clone, Default)]
pub struct Meta {
    pub time_zone: String,
    pub target: String,
    pub workspace: String,
}

/// 一次投递的留痕：什么时候、投进了哪个会话、有没有真的跑起来。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Record {
    pub time: u64,
    pub session_id: String,
    pub ok: bool,
}

/// 支持的重复频率。`ONCE` 只在 `DTSTART` 那一刻跑一次。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Freq {
    Once,
    Minutely,
    Hourly,
    Daily,
    Weekly,
    /// 周一至周五，按 `INTERVAL` 周重复。
    Weekdays,
    /// 每月同一日同一时刻；当月没有该日时落在月末。
    Monthly,
}

impl Freq {
    /// 契约里每一档 `INTERVAL` 的上限：挡住「每 1441 分钟」这种会把排期算到很远的输入。
    fn max_interval(self) -> u64 {
        match self {
            Freq::Once => 1,
            Freq::Minutely => 1_440,
            Freq::Hourly => 168,
            Freq::Daily => 365,
            Freq::Weekly => 52,
            Freq::Weekdays => 52,
            Freq::Monthly => 120,
        }
    }

    fn name(self) -> &'static str {
        match self {
            Freq::Once => "ONCE",
            Freq::Minutely => "MINUTELY",
            Freq::Hourly => "HOURLY",
            Freq::Daily => "DAILY",
            Freq::Weekly => "WEEKLY",
            Freq::Weekdays => "WEEKDAYS",
            Freq::Monthly => "MONTHLY",
        }
    }

    /// 一档的毫秒跨度；`ONCE` 没有跨度（由 [`next_fire`] 单独处理）。
    fn span_ms(self) -> u64 {
        match self {
            Freq::Once => 0,
            Freq::Minutely => MINUTE_MS,
            Freq::Hourly => HOUR_MS,
            Freq::Daily => DAY_MS,
            Freq::Weekly => 7 * DAY_MS,
            Freq::Weekdays => 7 * DAY_MS,
            Freq::Monthly => 30 * DAY_MS,
        }
    }
}

/// 解析出来的规则。
#[derive(Debug, Clone)]
pub struct Rule {
    pub freq: Freq,
    pub interval: u64,
    /// 第一次要跑的时刻（epoch 毫秒，由客户端按设备本地时区算好）。
    pub start: u64,
    /// 每月任务期望的日号（`BYMONTHDAY`），缺省取 `DTSTART` 的日号。
    pub month_day: Option<u32>,
}

/// 解析 RFC 5545 子集；`FREQ` 与 `DTSTART` 必填，`INTERVAL` 缺省 1。
///
/// 字段名大小写不敏感（手写 curl 时不必和契约完全一致），值必须是大写契约形态。
pub fn parse_rrule(text: &str) -> Result<Rule> {
    let mut freq: Option<Freq> = None;
    let mut interval: Option<u64> = None;
    let mut start: Option<u64> = None;
    let mut month_day: Option<u32> = None;
    for field in text.split(';') {
        let field = field.trim();
        if field.is_empty() {
            continue;
        }
        let Some((key, value)) = field.split_once('=') else {
            bail!("RRULE field `{field}` must be KEY=VALUE");
        };
        match key.trim().to_ascii_uppercase().as_str() {
            "FREQ" => freq = Some(parse_freq(value.trim())?),
            "INTERVAL" => {
                interval = Some(
                    value
                        .trim()
                        .parse::<u64>()
                        .map_err(|_| anyhow!("INTERVAL must be a positive integer: {}", value.trim()))?,
                );
            }
            "DTSTART" => {
                start = Some(
                    value
                        .trim()
                        .parse::<u64>()
                        .map_err(|_| anyhow!("DTSTART must be epoch milliseconds"))?,
                );
            }
            "BYMONTHDAY" => {
                let day = value
                    .trim()
                    .parse::<u32>()
                    .map_err(|_| anyhow!("BYMONTHDAY must be a day of the month: {}", value.trim()))?;
                if !(1..=31).contains(&day) {
                    bail!("BYMONTHDAY must be between 1 and 31: {day}");
                }
                month_day = Some(day);
            }
            other => bail!("unknown RRULE field `{other}`"),
        }
    }
    let freq = freq.ok_or_else(|| anyhow!("RRULE is missing FREQ"))?;
    let start = start.ok_or_else(|| anyhow!("RRULE is missing DTSTART"))?;
    let interval = interval.unwrap_or(1);
    if interval == 0 || interval > freq.max_interval() {
        bail!(
            "INTERVAL for FREQ={} must be between 1 and {}",
            freq.name(),
            freq.max_interval()
        );
    }
    if month_day.is_some() && freq != Freq::Monthly {
        bail!("BYMONTHDAY is only supported for FREQ=MONTHLY");
    }
    Ok(Rule { freq, interval, start, month_day })
}

fn parse_freq(value: &str) -> Result<Freq> {
    match value.trim().to_ascii_uppercase().as_str() {
        "ONCE" => Ok(Freq::Once),
        "MINUTELY" => Ok(Freq::Minutely),
        "HOURLY" => Ok(Freq::Hourly),
        "DAILY" => Ok(Freq::Daily),
        "WEEKLY" => Ok(Freq::Weekly),
        "WEEKDAYS" => Ok(Freq::Weekdays),
        "MONTHLY" => Ok(Freq::Monthly),
        other => bail!(
            "unknown FREQ={other} (expected ONCE, MINUTELY, HOURLY, DAILY, WEEKLY, WEEKDAYS or MONTHLY)"
        ),
    }
}

/// 第一个不早于 `after_ms` 的触发时刻；一次性任务跑过之后返回 `None`。
///
/// 纯毫秒算术：从 `start` 按 `INTERVAL` 跳到第一个 `>= after_ms` 的时刻，所以
/// 「DTSTART 在过去」和「错过好几次」都一步跳过，由调用方保证「错过只补最近一次」。
pub fn next_fire(rule: &Rule, after_ms: u64) -> Option<u64> {
    if rule.freq == Freq::Weekdays {
        return next_weekday_fire(rule, after_ms);
    }
    if rule.freq == Freq::Monthly {
        return next_monthly_fire(rule, after_ms);
    }
    if rule.start >= after_ms {
        return Some(rule.start);
    }
    if rule.freq == Freq::Once {
        return None;
    }
    let span = rule.freq.span_ms().checked_mul(rule.interval)?;
    if span == 0 {
        return None;
    }
    let elapsed = after_ms - rule.start;
    // ceil(elapsed / span)：`after` 正好落在触发点上时仍返回它自己。
    let steps = elapsed / span + u64::from(elapsed % span != 0);
    rule.start.checked_add(steps.checked_mul(span)?)
}


/// 每月：从 `DTSTART` 的日号按 `INTERVAL` 个月推进；当月没有这一天时取月末。
///
/// 加法按 UTC 日序做（客户端给的 `DTSTART` 是本地时刻的毫秒），固定时区下本地
/// 「日号 + 时刻」不变；跨月夹取只看日号，不涉及时区数据库。
fn next_monthly_fire(rule: &Rule, after_ms: u64) -> Option<u64> {
    let start_day = rule.start / DAY_MS;
    let time_of_day = rule.start % DAY_MS;
    let (start_year, start_month, start_dom) = civil_from_days(start_day as i64);
    let start_dom = rule.month_day.unwrap_or(start_dom);
    let start_month_index = start_year * 12 + i64::from(start_month) - 1;

    // 从 after 所在月份往前退一个 INTERVAL，再逐个候选找第一个 >= after 的。
    let after_day = after_ms / DAY_MS;
    let (after_year, after_month, _) = civil_from_days(after_day as i64);
    let after_month_index = after_year * 12 + i64::from(after_month) - 1;
    let month_diff = after_month_index - start_month_index;
    let mut step = if month_diff <= 0 {
        0
    } else {
        (month_diff / rule.interval as i64) as u64
    };
    step = step.saturating_sub(1);

    for _ in 0..4 {
        let month_index = start_month_index + (step * rule.interval) as i64;
        let year = month_index.div_euclid(12);
        let month = (month_index.rem_euclid(12) + 1) as u32;
        let day = start_dom.min(days_in_month(year, month));
        let at = days_from_civil(year, month, day) as u64 * DAY_MS + time_of_day;
        if at >= rule.start && at >= after_ms {
            return Some(at);
        }
        step = step.checked_add(1)?;
    }
    None
}

fn is_leap_year(year: i64) -> bool {
    (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
}

fn days_in_month(year: i64, month: u32) -> u32 {
    match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 if is_leap_year(year) => 29,
        2 => 28,
        _ => 30,
    }
}

/// 天数 → 公历日期（Howard Hinnant 的 `civil_from_days`，纯整数运算）。
pub(crate) fn civil_from_days(days: i64) -> (i64, u32, u32) {
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
    let year = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let day = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let month = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    (year + i64::from(month <= 2), month, day)
}

/// 公历日期 → 天数（与 [`civil_from_days`] 互为反函数）。
pub(crate) fn days_from_civil(year: i64, month: u32, day: u32) -> i64 {
    let year = year - i64::from(month <= 2);
    let era = if year >= 0 { year } else { year - 399 } / 400;
    let yoe = year - era * 400;
    let month = i64::from(month);
    let doy = (153 * (if month > 2 { month - 3 } else { month + 9 }) + 2) / 5 + i64::from(day) - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

/// 周一至周五：每 `INTERVAL` 周的周一至周五在同一时刻触发。
///
/// 日期按 UTC 日序计算；`DTSTART` 是客户端按设备本地时区算出的毫秒，只要时区偏移
/// 是整小时，本地「日期 + 时刻」在日序加减里保持不变（DST 地区换时后按新偏移走）。
fn next_weekday_fire(rule: &Rule, after_ms: u64) -> Option<u64> {
    let start_day = rule.start / DAY_MS;
    let time_of_day = rule.start % DAY_MS;
    // ISO 周几：1970-01-01 是周四（4）。
    let weekday = ((start_day + 3) % 7) as u64 + 1;
    let week_start = start_day - (weekday - 1);
    let target_day = after_ms / DAY_MS;
    let mut week = target_day.saturating_sub(week_start) / 7;
    // 对齐到起始周所在的 INTERVAL 周期：不对齐会提前产生一个「不该跑的那周」。
    week -= week % rule.interval;
    for _ in 0..=2 {
        for offset in 0..5u64 {
            let at = (week_start + week * 7 + offset) * DAY_MS + time_of_day;
            if at >= rule.start && at >= after_ms {
                return Some(at);
            }
        }
        week = week.checked_add(rule.interval)?;
    }
    None
}

/// `PATCH /v1/schedules` 的增量：`None` 表示这个字段保持不变。
#[derive(Debug, Default, Clone)]
pub struct Patch {
    pub title: Option<String>,
    pub prompt: Option<String>,
    pub rrule: Option<String>,
    pub enabled: Option<bool>,
    pub time_zone: Option<String>,
    pub target: Option<String>,
    pub workspace: Option<String>,
}

// ── 存储 ────────────────────────────────────────────────────────────────────

fn state_path(cfg: &Config) -> PathBuf {
    cfg.state_dir().join("schedules.json")
}

/// 读全部任务；文件缺失或损坏时当成空列表，不让一个坏文件拖垮整页。
pub fn load(cfg: &Config) -> Vec<Schedule> {
    let Ok(text) = std::fs::read_to_string(state_path(cfg)) else {
        return Vec::new();
    };
    let Ok(value) = serde_json::from_str::<Value>(&text) else {
        eprintln!("kilux-agent: ignoring unreadable {}", state_path(cfg).display());
        return Vec::new();
    };
    value
        .get("schedules")
        .and_then(Value::as_array)
        .map(|items| {
            items
                .iter()
                .filter_map(|item| serde_json::from_value::<Schedule>(item.clone()).ok())
                .collect()
        })
        .unwrap_or_default()
}

/// 原子写：先写 `schedules.json.tmp` 再 rename，同目录 rename 在 POSIX 上是原子的，
/// 不会出现「读到一半的 JSON」。
pub fn save(cfg: &Config, rows: &[Schedule]) -> Result<()> {
    let path = state_path(cfg);
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent)
            .with_context(|| format!("create {}", parent.display()))?;
    }
    let tmp = path.with_file_name("schedules.json.tmp");
    let body = json!({ "schedules": rows });
    std::fs::write(&tmp, serde_json::to_vec_pretty(&body)?)
        .with_context(|| format!("write {}", tmp.display()))?;
    std::fs::rename(&tmp, &path)
        .with_context(|| format!("rename {} -> {}", tmp.display(), path.display()))?;
    Ok(())
}

/// `GET /v1/schedules` 的响应体：当前时间 + 按下次触发排序的任务。
pub fn report(cfg: &Config) -> Value {
    json!({ "now": crate::session::now_ms(), "schedules": list(cfg) })
}

/// 任务列表：`nextFireAt` 升序，已结束/已暂停（0）的排在最后。
pub fn list(cfg: &Config) -> Vec<Schedule> {
    let mut rows = load(cfg);
    rows.sort_by(|left, right| {
        // 0 是「不会再跑」，排序时当成最大的时间，自然沉到最后。
        let rank = |row: &Schedule| {
            if row.next_fire_at == 0 {
                u64::MAX
            } else {
                row.next_fire_at
            }
        };
        rank(left)
            .cmp(&rank(right))
            .then_with(|| left.created_at.cmp(&right.created_at))
    });
    rows
}

/// 按 id 取一条任务。
pub fn find(cfg: &Config, id: &str) -> Option<Schedule> {
    load(cfg).into_iter().find(|row| row.id == id)
}

// ── 增删改 ──────────────────────────────────────────────────────────────────

/// 新建任务；`DTSTART` 已过去时 `nextFireAt` 直接推进到下一个未来时刻。
///
/// 不带走展示字段的旧签名：服务端改用 [`create_with`]，这里留给测试和手写调用。
#[allow(dead_code)]
pub fn create(
    cfg: &Config,
    title: &str,
    prompt: &str,
    rrule: &str,
    enabled: bool,
) -> Result<Schedule> {
    create_with(cfg, title, prompt, rrule, enabled, &Meta::default())
}

/// 新建任务，并带上时区、执行位置与关联工作区。
pub fn create_with(
    cfg: &Config,
    title: &str,
    prompt: &str,
    rrule: &str,
    enabled: bool,
    meta: &Meta,
) -> Result<Schedule> {
    let title = valid_title(title)?;
    let prompt = valid_prompt(prompt)?;
    let rule = parse_rrule(rrule)?;
    let now = crate::session::now_ms();
    let mut rows = load(cfg);
    let schedule = Schedule {
        id: make_id(&rows),
        title,
        prompt,
        rrule: rrule.trim().to_string(),
        time_zone: meta.time_zone.trim().to_string(),
        target: valid_target(&meta.target)?,
        workspace: meta.workspace.trim().to_string(),
        enabled,
        created_at: now,
        // 暂停中的任务不排期，重新启用时再算（契约：nextFireAt=0 表示不会再跑）。
        next_fire_at: if enabled {
            next_fire(&rule, now).unwrap_or(0)
        } else {
            0
        },
        last_fired_at: 0,
        last_session_id: String::new(),
        last_error: String::new(),
        records: Vec::new(),
    };
    rows.push(schedule.clone());
    save(cfg, &rows)?;
    Ok(schedule)
}

/// 改任务的若干字段；改 `rrule` 会重算排期，重新启用时若排期为 0 也重算。
pub fn update(cfg: &Config, id: &str, patch: &Patch) -> Result<Schedule> {
    let mut rows = load(cfg);
    let index = rows
        .iter()
        .position(|row| row.id == id)
        .ok_or_else(|| anyhow!("unknown schedule: {id}"))?;
    // 先全部校验再落字段：任何一项非法都让整次 PATCH 不生效，不会留下改了一半的任务。
    let title = match &patch.title {
        Some(text) => Some(valid_title(text)?),
        None => None,
    };
    let prompt = match &patch.prompt {
        Some(text) => Some(valid_prompt(text)?),
        None => None,
    };
    let parsed = match &patch.rrule {
        Some(text) => Some(parse_rrule(text)?),
        None => None,
    };
    let target = match &patch.target {
        Some(text) => Some(valid_target(text)?),
        None => None,
    };
    let now = crate::session::now_ms();
    let row = &mut rows[index];
    if let Some(title) = title {
        row.title = title;
    }
    if let Some(prompt) = prompt {
        row.prompt = prompt;
    }
    let mut rule_changed = false;
    if let Some(text) = &patch.rrule {
        row.rrule = text.trim().to_string();
        rule_changed = true;
    }
    if let Some(time_zone) = &patch.time_zone {
        row.time_zone = time_zone.trim().to_string();
    }
    if let Some(target) = target {
        row.target = target;
    }
    if let Some(workspace) = &patch.workspace {
        row.workspace = workspace.trim().to_string();
    }
    if let Some(enabled) = patch.enabled {
        row.enabled = enabled;
    }
    let rule = match parsed {
        Some(rule) => rule,
        None => parse_rrule(&row.rrule)?,
    };
    if !row.enabled {
        row.next_fire_at = 0;
    } else if rule_changed || row.next_fire_at == 0 {
        row.next_fire_at = next_fire(&rule, now).unwrap_or(0);
    }
    let saved = row.clone();
    save(cfg, &rows)?;
    Ok(saved)
}

/// 删除任务；只动任务表，已经由它产生的会话保留。
pub fn delete(cfg: &Config, id: &str) -> Result<()> {
    let mut rows = load(cfg);
    let before = rows.len();
    rows.retain(|row| row.id != id);
    if rows.len() == before {
        bail!("unknown schedule: {id}");
    }
    save(cfg, &rows)
}

/// 持久化单条任务的改动：重新读文件再合并。
///
/// 调度循环和「立即运行」都可能和用户操作并发；整表回写会把别人的改动盖掉，
/// 这里只替换自己那一行。
pub fn save_one(cfg: &Config, schedule: &Schedule) -> Result<()> {
    let mut rows = load(cfg);
    match rows.iter_mut().find(|row| row.id == schedule.id) {
        Some(row) => *row = schedule.clone(),
        None => rows.push(schedule.clone()),
    }
    save(cfg, &rows)
}

// ── 投递记录与排期推进（调度循环用） ────────────────────────────────────────

/// 记一次投递：更新 `last*` 字段，记录只保留最近 [`MAX_RECORDS`] 条。
///
/// 投递记录是给用户看「这个任务最近有没有真的在跑」的，不是审计日志，所以截断即可。
pub fn mark_fired(
    schedule: &mut Schedule,
    at: u64,
    session_id: &str,
    ok: bool,
    error: &str,
) {
    schedule.last_fired_at = at;
    if !session_id.is_empty() {
        schedule.last_session_id = session_id.to_string();
    }
    schedule.last_error = error.to_string();
    schedule.records.push(Record {
        time: at,
        session_id: session_id.to_string(),
        ok,
    });
    let extra = schedule.records.len().saturating_sub(MAX_RECORDS);
    if extra > 0 {
        schedule.records.drain(0..extra);
    }
}

/// 投递后推进排期：一次性任务归零（页面标「已执行」），其余跳到下一个未来时刻。
///
/// `now` 用实际投递时间 + 1 毫秒去算，保证同一毫秒不会被重复触发。
pub fn advance(schedule: &mut Schedule, now: u64) {
    if !schedule.enabled {
        schedule.next_fire_at = 0;
        return;
    }
    schedule.next_fire_at = match parse_rrule(&schedule.rrule) {
        Ok(rule) => next_fire(&rule, now.saturating_add(1)).unwrap_or(0),
        Err(err) => {
            // 规则坏了就别每 15 秒重试一次：停下并把原因留给页面。
            schedule.last_error = format!("invalid rrule: {err}");
            0
        }
    };
}

/// `serve` 启动时调用：把持久化里无法自愈的排期修好。
///
/// 注意**不丢弃过期的排期**：契约要求错过多次只补最近一次，所以过期的任务留给
/// 第一次扫描补投一次。这里只修两种状态：
/// * 暂停中的任务排期归零；
/// * 启用中但排期为 0 的周期任务（文件被手改过）按规则重算——一次性任务排期为 0
///   表示已经执行完，不能复活。
pub fn normalize(cfg: &Config) -> Result<()> {
    let now = crate::session::now_ms();
    let mut rows = load(cfg);
    let mut changed = false;
    for row in rows.iter_mut() {
        if !row.enabled {
            if row.next_fire_at != 0 {
                row.next_fire_at = 0;
                changed = true;
            }
            continue;
        }
        if row.next_fire_at != 0 {
            continue;
        }
        let Ok(rule) = parse_rrule(&row.rrule) else {
            continue;
        };
        if rule.freq == Freq::Once {
            continue;
        }
        row.next_fire_at = next_fire(&rule, now).unwrap_or(0);
        changed = true;
    }
    if changed {
        save(cfg, &rows)?;
    }
    Ok(())
}

// ── 校验与 id ───────────────────────────────────────────────────────────────

/// 执行位置只有「首跑建会话并复用」和「每次新建」两种。
fn valid_target(value: &str) -> Result<String> {
    match value.trim() {
        "" | "new_once" => Ok("new_once".to_string()),
        "new" => Ok("new".to_string()),
        other => bail!("unknown target `{other}` (expected new_once or new)"),
    }
}

fn valid_title(text: &str) -> Result<String> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        bail!("title is empty");
    }
    if trimmed.chars().count() > MAX_TITLE_CHARS {
        bail!("title is longer than {MAX_TITLE_CHARS} characters");
    }
    Ok(trimmed.to_string())
}

fn valid_prompt(text: &str) -> Result<String> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        bail!("prompt is empty");
    }
    Ok(trimmed.to_string())
}

/// `sch-<8 hex>`：纳秒时间戳低位 + 进程内计数；撞了就再取一个。
fn make_id(rows: &[Schedule]) -> String {
    for _ in 0..16 {
        let seq = COUNTER.fetch_add(1, Ordering::Relaxed);
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|duration| duration.as_nanos() as u64)
            .unwrap_or(0);
        let value = (nanos as u32) ^ ((seq as u32).wrapping_mul(0x9E37_79B9));
        let id = format!("sch-{value:08x}");
        if !rows.iter().any(|row| row.id == id) {
            return id;
        }
    }
    // 16 次都撞上的概率可以忽略；退化用毫秒值也仍然是 8 位十六进制。
    format!("sch-{:08x}", (crate::session::now_ms() as u32) ^ 0xA5A5_A5A5)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cfg() -> Config {
        Config::for_tests()
    }

    fn sample(id: &str, next: u64, created: u64) -> Schedule {
        Schedule {
            id: id.to_string(),
            title: "t".to_string(),
            prompt: "p".to_string(),
            rrule: "FREQ=ONCE;DTSTART=1".to_string(),
            time_zone: "Asia/Shanghai".to_string(),
            target: "new_once".to_string(),
            workspace: String::new(),
            enabled: true,
            created_at: created,
            next_fire_at: next,
            last_fired_at: 0,
            last_session_id: String::new(),
            last_error: String::new(),
            records: Vec::new(),
        }
    }

    #[test]
    fn parses_every_supported_frequency() {
        let rule = parse_rrule("FREQ=ONCE;DTSTART=1790000000000").unwrap();
        assert_eq!(rule.freq, Freq::Once);
        assert_eq!(rule.interval, 1);
        assert_eq!(rule.start, 1_790_000_000_000);

        let rule = parse_rrule("FREQ=MINUTELY;INTERVAL=15;DTSTART=1000").unwrap();
        assert_eq!((rule.freq, rule.interval), (Freq::Minutely, 15));

        // 手写 curl 时字段名大小写不必严格；值仍然按契约大写解析。
        let rule = parse_rrule("freq=hourly;dtstart=42").unwrap();
        assert_eq!((rule.freq, rule.interval), (Freq::Hourly, 1));

        assert_eq!(parse_rrule("FREQ=DAILY;INTERVAL=3;DTSTART=7").unwrap().interval, 3);
        assert_eq!(parse_rrule("FREQ=WEEKLY;INTERVAL=2;DTSTART=7").unwrap().freq, Freq::Weekly);
        assert_eq!(
            parse_rrule("FREQ=WEEKDAYS;DTSTART=7").unwrap().freq,
            Freq::Weekdays
        );
    }

    #[test]
    fn rejects_malformed_rules_with_readable_errors() {
        let error = parse_rrule("FREQ=SOMETIMES;DTSTART=1").unwrap_err().to_string();
        assert!(error.contains("unknown FREQ=SOMETIMES"), "{error}");
        let error = parse_rrule("INTERVAL=2;DTSTART=1").unwrap_err().to_string();
        assert!(error.contains("missing FREQ"), "{error}");
        let error = parse_rrule("FREQ=DAILY").unwrap_err().to_string();
        assert!(error.contains("missing DTSTART"), "{error}");
        let error = parse_rrule("FREQ=DAILY;DTSTART=tomorrow").unwrap_err().to_string();
        assert!(error.contains("DTSTART must be epoch milliseconds"), "{error}");
        let error = parse_rrule("FREQ=DAILY;DTSTART=1;INTERVAL=0").unwrap_err().to_string();
        assert!(error.contains("INTERVAL"), "{error}");
        // 每小时的 INTERVAL 上限是 168。
        let error = parse_rrule("FREQ=HOURLY;DTSTART=1;INTERVAL=169").unwrap_err().to_string();
        assert!(error.contains("INTERVAL"), "{error}");
        let error = parse_rrule("FREQ=DAILY;DTSTART=1;COUNT=2").unwrap_err().to_string();
        assert!(error.contains("unknown RRULE field"), "{error}");
        assert!(parse_rrule("FREQ=DAYLY;DTSTART=1").is_err());
    }

    #[test]
    fn one_shot_has_no_next_fire_after_it_ran() {
        let rule = parse_rrule("FREQ=ONCE;DTSTART=1000000").unwrap();
        assert_eq!(next_fire(&rule, 999_000), Some(1_000_000));
        assert_eq!(next_fire(&rule, 1_000_000), Some(1_000_000));
        assert_eq!(next_fire(&rule, 1_000_001), None);
    }

    #[test]
    fn recurring_rules_advance_by_interval() {
        let start = 1_000_000;
        let daily = parse_rrule(&format!("FREQ=DAILY;INTERVAL=2;DTSTART={start}")).unwrap();
        assert_eq!(next_fire(&daily, start + 1), Some(start + 2 * DAY_MS));
        assert_eq!(next_fire(&daily, start + 2 * DAY_MS), Some(start + 2 * DAY_MS));
        assert_eq!(next_fire(&daily, start + 2 * DAY_MS + 1), Some(start + 4 * DAY_MS));

        let weekly = parse_rrule(&format!("FREQ=WEEKLY;INTERVAL=1;DTSTART={start}")).unwrap();
        assert_eq!(next_fire(&weekly, start + 1), Some(start + 7 * DAY_MS));

        let minutely = parse_rrule(&format!("FREQ=MINUTELY;INTERVAL=15;DTSTART={start}")).unwrap();
        assert_eq!(next_fire(&minutely, start + MINUTE_MS), Some(start + 15 * MINUTE_MS));
        // 错过 100 次也只返回最近的下一个未来时刻。
        assert_eq!(
            next_fire(&minutely, start + 100 * MINUTE_MS + 1),
            Some(start + 105 * MINUTE_MS)
        );
    }

    #[test]
    fn weekdays_runs_monday_through_friday_only() {
        // 周五 2026-11-27 10:00 UTC 起，每 1 周的周一至周五。
        let friday = 1_795_773_600_000;
        let saturday = 1_795_860_000_000;
        let monday = 1_796_032_800_000;
        let rule = parse_rrule(&format!("FREQ=WEEKDAYS;INTERVAL=1;DTSTART={friday}")).unwrap();
        assert_eq!(next_fire(&rule, friday), Some(friday));
        // 周五跑过之后跳过周末，落在下周一同一时刻。
        assert_eq!(next_fire(&rule, friday + 1), Some(monday));
        assert_eq!(next_fire(&rule, saturday), Some(monday));
        // 周四的起点也会被沿用到下一周。
        let thursday = 1_795_685_400_000;
        let rule = parse_rrule(&format!("FREQ=WEEKDAYS;INTERVAL=1;DTSTART={thursday}")).unwrap();
        assert_eq!(next_fire(&rule, thursday + 1), Some(thursday + DAY_MS));

        // INTERVAL=2：起始周的下一个周周期从两周后的周一开始。
        let rule = parse_rrule(&format!("FREQ=WEEKDAYS;INTERVAL=2;DTSTART={friday}")).unwrap();
        assert_eq!(next_fire(&rule, friday + 1), Some(monday + 7 * DAY_MS));
    }

    #[test]
    fn weekdays_skips_a_weekend_dtstart() {
        // 周六起点：第一次触发是随后的周一。
        let saturday = 1_795_860_000_000;
        let monday = 1_796_032_800_000;
        let rule = parse_rrule(&format!("FREQ=WEEKDAYS;INTERVAL=1;DTSTART={saturday}")).unwrap();
        assert_eq!(next_fire(&rule, saturday), Some(monday));
    }

    #[test]
    fn monthly_clamps_to_month_end_and_steps_by_interval() {
        // 2026-01-31 10:00 UTC 起每月一次。
        let jan31 = 1_769_853_600_000;
        let rule = parse_rrule(&format!("FREQ=MONTHLY;INTERVAL=1;DTSTART={jan31}")).unwrap();
        assert_eq!(next_fire(&rule, jan31), Some(jan31));
        // 2 月只有 28 天：落在 2 月 28 日 10:00。
        let feb28 = 1_772_272_800_000;
        assert_eq!(next_fire(&rule, jan31 + 1), Some(feb28));
        assert_eq!(next_fire(&rule, feb28), Some(feb28));
        // 3 月回到 31 日。
        let mar31 = 1_774_951_200_000;
        assert_eq!(next_fire(&rule, feb28 + 1), Some(mar31));

        // 间隔 2 个月：1 月 → 3 月 → 5 月。
        let rule = parse_rrule(&format!("FREQ=MONTHLY;INTERVAL=2;DTSTART={jan31}")).unwrap();
        assert_eq!(next_fire(&rule, jan31 + 1), Some(mar31));
        assert_eq!(
            parse_rrule("FREQ=MONTHLY;INTERVAL=121;DTSTART=1").is_err(),
            true
        );
    }

    #[test]
    fn monthly_bymonthday_keeps_the_requested_day_across_short_months() {
        // 2 月 10 日创建「每月 31 日」：首次落在 2 月 28 日，之后回到 3 月 31 日。
        let feb10 = 1_770_717_600_000;
        let feb28 = 1_772_272_800_000;
        let mar31 = 1_774_951_200_000;
        let rule = parse_rrule(&format!(
            "FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=31;DTSTART={feb10}"
        ))
        .unwrap();
        assert_eq!(next_fire(&rule, feb10), Some(feb28));
        assert_eq!(next_fire(&rule, feb28 + 1), Some(mar31));
        assert_eq!(
            parse_rrule("FREQ=DAILY;BYMONTHDAY=1;DTSTART=1").is_err(),
            true
        );
        assert!(parse_rrule("FREQ=MONTHLY;BYMONTHDAY=32;DTSTART=1").is_err());
    }

    #[test]
    fn monthly_keeps_the_clock_time_across_days() {
        // 2026-02-15 09:30 UTC 起每月 15 日 09:30。
        let feb15 = 1_771_147_800_000;
        let rule = parse_rrule(&format!("FREQ=MONTHLY;INTERVAL=1;DTSTART={feb15}")).unwrap();
        let after = feb15 + 10 * DAY_MS;
        let next = next_fire(&rule, after).unwrap();
        assert_eq!((next % DAY_MS) / 60_000, (9 * 60 + 30) as u64);
    }

    #[test]
    fn create_with_keeps_display_metadata_and_patch_updates_it() {
        let cfg = cfg();
        let meta = Meta {
            time_zone: "Asia/Shanghai".to_string(),
            target: "new".to_string(),
            workspace: "/home/kilua/project".to_string(),
        };
        let created = create_with(
            &cfg,
            "t",
            "p",
            "FREQ=DAILY;INTERVAL=1;DTSTART=1",
            true,
            &meta,
        )
        .unwrap();
        assert_eq!(created.time_zone, "Asia/Shanghai");
        assert_eq!(created.target, "new");
        assert_eq!(created.workspace, "/home/kilua/project");

        let patched = update(
            &cfg,
            &created.id,
            &Patch {
                target: Some("new_once".to_string()),
                workspace: Some(String::new()),
                ..Default::default()
            },
        )
        .unwrap();
        assert_eq!(patched.target, "new_once");
        assert_eq!(patched.workspace, "");
        // 非法执行位置整次 PATCH 都不生效。
        assert!(update(
            &cfg,
            &created.id,
            &Patch { target: Some("session".to_string()), ..Default::default() },
        )
        .is_err());
    }

    #[test]
    fn a_past_dtstart_jumps_to_the_next_future_occurrence() {
        let rule = parse_rrule(&format!("FREQ=DAILY;INTERVAL=1;DTSTART={}", 2 * DAY_MS)).unwrap();
        let next = next_fire(&rule, 10 * DAY_MS + 123).unwrap();
        assert_eq!(next, 11 * DAY_MS);
        assert!(next > 10 * DAY_MS + 123);
    }

    #[test]
    fn create_update_and_delete_round_trip_on_disk() {
        let cfg = cfg();
        let created = create(
            &cfg,
            " 每日站会 ",
            " 汇总昨天的提交 ",
            "FREQ=DAILY;INTERVAL=1;DTSTART=1",
            true,
        )
        .unwrap();
        assert!(created.id.starts_with("sch-"));
        assert_eq!(created.id.len(), 12);
        // 过去的 DTSTART 已被推进到未来。
        assert!(created.next_fire_at > crate::session::now_ms());

        let on_disk = list(&cfg);
        assert_eq!(on_disk.len(), 1);
        assert_eq!(on_disk[0].title, "每日站会");
        let text = std::fs::read_to_string(state_path(&cfg)).unwrap();
        let value: Value = serde_json::from_str(&text).unwrap();
        assert_eq!(value["schedules"][0]["prompt"], "汇总昨天的提交");
        // 原子写不应该留下临时文件。
        assert!(!cfg.state_dir().join("schedules.json.tmp").exists());

        let patched = update(
            &cfg,
            &created.id,
            &Patch {
                title: Some("改过的标题".to_string()),
                enabled: Some(false),
                ..Default::default()
            },
        )
        .unwrap();
        assert_eq!(patched.title, "改过的标题");
        assert!(!patched.enabled);
        assert_eq!(patched.next_fire_at, 0);

        // 重新启用：排期为 0 时按规则重算。
        let resumed = update(
            &cfg,
            &created.id,
            &Patch {
                enabled: Some(true),
                ..Default::default()
            },
        )
        .unwrap();
        assert!(resumed.next_fire_at > 0);
        // 只改标题不能把排期改掉。
        let renamed = update(
            &cfg,
            &created.id,
            &Patch {
                title: Some("再改一次".to_string()),
                ..Default::default()
            },
        )
        .unwrap();
        assert_eq!(renamed.next_fire_at, resumed.next_fire_at);

        delete(&cfg, &created.id).unwrap();
        assert!(list(&cfg).is_empty());
        assert!(delete(&cfg, &created.id).is_err());
        assert!(update(&cfg, "sch-missing", &Patch::default()).is_err());
    }

    #[test]
    fn rejects_empty_prompt_and_overlong_titles() {
        let cfg = cfg();
        let too_long = "x".repeat(MAX_TITLE_CHARS + 1);
        let error = create(&cfg, &too_long, "p", "FREQ=ONCE;DTSTART=1", true)
            .unwrap_err()
            .to_string();
        assert!(error.contains("80"), "{error}");
        assert!(create(&cfg, "  ", "p", "FREQ=ONCE;DTSTART=1", true).is_err());
        assert!(create(&cfg, "t", "  ", "FREQ=ONCE;DTSTART=1", true).is_err());
        assert!(create(&cfg, "t", "p", "FREQ=NOPE;DTSTART=1", true).is_err());
        // 80 个字符正好允许。
        assert!(create(&cfg, &"x".repeat(MAX_TITLE_CHARS), "p", "FREQ=ONCE;DTSTART=1", true).is_ok());
        // 中文按字符数算：40 个汉字 = 40 字，不是 120 字节。
        assert!(create(&cfg, &"汉".repeat(40), "p", "FREQ=ONCE;DTSTART=1", true).is_ok());
    }

    #[test]
    fn delivery_keeps_the_twenty_most_recent_records() {
        let mut schedule = sample("sch-1", 5, 0);
        for index in 0..25u64 {
            mark_fired(&mut schedule, 1_000 + index, "s", index % 2 == 0, "");
        }
        assert_eq!(schedule.records.len(), MAX_RECORDS);
        assert_eq!(schedule.records.last().unwrap().time, 1_024);
        assert_eq!(schedule.last_fired_at, 1_024);

        mark_fired(&mut schedule, 2_000, "s2", false, "target session is busy");
        assert_eq!(schedule.last_error, "target session is busy");
        assert_eq!(schedule.last_session_id, "s2");
        assert!(!schedule.records.last().unwrap().ok);
    }

    #[test]
    fn advance_reschedules_recurring_rules_and_finishes_one_shots() {
        let now = crate::session::now_ms();
        let mut recurring = sample("sch-1", 0, 0);
        recurring.rrule = format!("FREQ=MINUTELY;INTERVAL=15;DTSTART={now}");
        advance(&mut recurring, now);
        let next = recurring.next_fire_at;
        assert!(next > now, "next={next} now={now}");

        let mut once = sample("sch-2", now, 0);
        once.rrule = format!("FREQ=ONCE;DTSTART={now}");
        advance(&mut once, now);
        assert_eq!(once.next_fire_at, 0);

        // 规则坏了：排期归零并把原因写进 lastError，不再每 15 秒重试。
        let mut broken = sample("sch-3", now, 0);
        broken.rrule = "FREQ=BROKEN;DTSTART=1".to_string();
        advance(&mut broken, now);
        assert_eq!(broken.next_fire_at, 0);
        assert!(broken.last_error.contains("invalid rrule"), "{}", broken.last_error);
    }

    #[test]
    fn listing_puts_finished_tasks_last_and_sorts_by_next_fire() {
        let cfg = cfg();
        save(
            &cfg,
            &[
                sample("sch-b", 300, 1),
                sample("sch-ended", 0, 2),
                sample("sch-a", 200, 3),
            ],
        )
        .unwrap();
        let ids: Vec<String> = list(&cfg).into_iter().map(|row| row.id).collect();
        assert_eq!(ids, vec!["sch-a", "sch-b", "sch-ended"]);
    }

    #[test]
    fn normalize_zeroes_paused_rows_and_reschedules_enabled_ones() {
        let cfg = cfg();
        let now = crate::session::now_ms();
        let mut paused = sample("sch-paused", 123, 0);
        paused.enabled = false;
        let mut recurring = sample("sch-recurring", 0, 0);
        recurring.rrule = format!("FREQ=HOURLY;INTERVAL=1;DTSTART={now}");
        // 一次性排期为 0 = 已执行，不能复活。
        let finished = sample("sch-once", 0, 0);
        save(&cfg, &[paused, recurring, finished]).unwrap();

        normalize(&cfg).unwrap();
        let rows = list(&cfg);
        assert_eq!(rows.iter().find(|row| row.id == "sch-paused").unwrap().next_fire_at, 0);
        // DTSTART 正好落在 now 时算出来的排期就是 now（下一轮扫描会立刻投递）。
        assert!(rows.iter().find(|row| row.id == "sch-recurring").unwrap().next_fire_at >= now);
        assert_eq!(rows.iter().find(|row| row.id == "sch-once").unwrap().next_fire_at, 0);
    }
}
