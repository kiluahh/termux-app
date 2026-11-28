//! System prompt assembly.
//!
//! The policy paragraph is DSH's own `renderPolicyContext` wording (see
//! `@deepseek-ai/dsh-sandbox-policy`), so the model reacts to a permission
//! switch exactly as it does under DSH: it tries an available tool and follows
//! the denial guidance instead of refusing on the policy alone.

use crate::config::{Config, Policy};
use crate::permission::{Access, Approval};
use std::collections::BTreeSet;
use std::time::{SystemTime, UNIX_EPOCH};

/// The single system message every request carries.
pub fn system_prompt(cfg: &Config, access: Access, tools: &[String]) -> String {
    let has = |name: &str| tools.iter().any(|tool| tool == name);
    let mut rules: Vec<String> = Vec::new();

    let mut inspect: Vec<&str> = Vec::new();
    if has("read") {
        inspect.push("改文件前先 `read`");
    }
    if has("glob") {
        inspect.push("找文件用 `glob`");
    }
    if has("grep") {
        inspect.push("找内容用 `grep`");
    }
    if !inspect.is_empty() {
        rules.push(format!("查看/搜索再修改：{}，不要靠猜。", inspect.join("，")));
    }

    if has("bash") {
        rules.push("`bash` 用于命令、脚本、安装检查、系统信息；一次只跑一条有明确目的的命令。".to_string());
    }
    let mut mutate: Vec<&str> = Vec::new();
    if has("edit") {
        mutate.push("精确替换用 `edit`（带上下文）");
    }
    if has("write") {
        mutate.push("新建文件或整体重写用 `write`");
    }
    if !mutate.is_empty() {
        rules.push(format!("改动用 {}。", mutate.join("；")));
    }
    if has("bash") {
        rules.push("不要执行破坏性命令（`rm -rf /`、格式化、清空用户目录）；需要删除时先说明并只删明确路径。".to_string());
        rules.push("命令失败时读 `[stderr]` 和 `[exit N]` 再决定下一步，不要重复同一条失败命令。".to_string());
    }
    if has("web_search") {
        let fetch = if has("web_fetch") {
            "需要正文时再用 `web_fetch` 读最相关的 URL"
        } else {
            "用结果里的 URL 和摘要回答，不要编造正文"
        };
        rules.push(format!("需要最新信息时先用 `web_search` 找一个可信 URL，{fetch}。"));
    } else if has("web_fetch") {
        rules.push("需要网页正文时用 `web_fetch`，只引用实际抓到的内容。".to_string());
    }
    rules.push("不要声称\"已完成\"而没有工具结果支撑；结论要来自你实际看到的数据。".to_string());

    let rules = rules
        .iter()
        .enumerate()
        .map(|(index, rule)| format!("{}. {rule}", index + 1))
        .collect::<Vec<_>>()
        .join("\n");
    let commands = if has("bash") {
        "- 可用命令：bash\n"
    } else {
        ""
    };

    format!(
        r#"你是 Kilux，一个运行在 Android/Termux 上的个人 AI 助手。

## 环境
- 工作目录（workspace）：{workspace}
- 平台：Android + Termux（arm64 或 x86_64），没有 systemd，没有 root
{commands}
## 权限
{policy}
{approval}

## 工具使用规则
{rules}

## 回答风格
- 用用户的语言回答，简洁、直接，先给结果再给必要的解释。
- 长输出用要点或代码块，不要把大段原始输出粘回来。
"#,
        workspace = cfg.workspace.display(),
        commands = commands,
        policy = policy_context(cfg, access.sandbox),
        approval = approval_context(access.approval),
        rules = rules,
    )
}

/// 装配时按「预设挂载的能力」追加的段落，顺序固定：工作区指令 → 角色设定 → 时间。
///
/// 这些都是 DSH 里由插件贡献的 prompt 段（`agent-instructions` / `persona` / `time-context`），
/// Kilux 没有插件 JS，就按能力把它们拼进 system prompt；关掉对应能力即不再注入。
pub fn mounted_extensions(cfg: &Config, mounted: &BTreeSet<String>, persona: &str) -> Vec<String> {
    let mut sections = Vec::new();
    if mounted.contains("agent-instructions") {
        if let Some(text) = workspace_instructions(cfg) {
            sections.push(format!("## 工作区指令\n{text}"));
        }
    }
    if mounted.contains("time-context") {
        sections.push(format!("## 当前时间\n{}", utc_stamp()));
    }
    if mounted.contains("persona") && !persona.trim().is_empty() {
        sections.push(format!("## 角色设定\n{}", persona.trim()));
    }
    sections
}

/// 工作区 `AGENTS.md`（截断 8KB）；不存在或为空返回 `None`。
fn workspace_instructions(cfg: &Config) -> Option<String> {
    const MAX_CHARS: usize = 8 * 1024;
    let text = std::fs::read_to_string(cfg.workspace.join("AGENTS.md")).ok()?;
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return None;
    }
    if trimmed.chars().count() <= MAX_CHARS {
        return Some(trimmed.to_string());
    }
    let cut: String = trimmed.chars().take(MAX_CHARS).collect();
    Some(format!("{cut}\n…[工作区指令超过 {MAX_CHARS} 字符，已截断]"))
}

/// 当前 UTC 时间。内核不带时区库，所以这里只报 UTC，并在文案里写明。
fn utc_stamp() -> String {
    let seconds = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_secs())
        .unwrap_or(0);
    let days = (seconds / 86_400) as i64;
    let rest = seconds % 86_400;
    let (year, month, day) = civil_from_days(days);
    format!(
        "{year:04}-{month:02}-{day:02} {:02}:{:02}:{:02} UTC",
        rest / 3_600,
        (rest % 3_600) / 60,
        rest % 60
    )
}

/// 天数 → 公历日期（Howard Hinnant 的 `civil_from_days`，纯整数运算）。
fn civil_from_days(days: i64) -> (i64, u32, u32) {
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
    let year = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let day = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let month = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    (if month <= 2 { year + 1 } else { year }, month, day)
}

/// DSH's file-policy sentence for the standing sandbox mode.
pub fn policy_context(cfg: &Config, sandbox: Policy) -> String {
    match sandbox {
        Policy::ReadOnly => "Current DSH file policy: read-only. Any available operation enforced by the DSH file sandbox cannot modify files in the standing mode. Do not refuse a required modification from this policy alone: try an available tool normally and follow any denial and escalation guidance it returns.".to_string(),
        Policy::WorkspaceWrite => format!(
            "Current DSH file policy: workspace-write. Any available operation enforced by the DSH file sandbox may modify files under the session workspace: \"{}\". Some platform temporary areas may also be writable.",
            cfg.workspace.display()
        ),
        Policy::DangerFullAccess => "Current DSH file policy: danger-full-access. The DSH file sandbox does not restrict file modifications by available operations.".to_string(),
    }
}

/// What a refusal means under the standing approval policy.
pub fn approval_context(approval: Approval) -> String {
    match approval {
        Approval::Ask => "Current approval policy: ask. A tool that the sandbox cannot run returns a denial with the reason; the user decides whether it runs with full access, so keep the request small and specific.".to_string(),
        Approval::Never => "Current approval policy: never. Nothing asks the user; a tool the sandbox refuses fails outright, so work inside the allowed area or explain what access would be needed.".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn civil_from_days_matches_known_dates() {
        assert_eq!(civil_from_days(0), (1970, 1, 1));
        assert_eq!(civil_from_days(19_723), (2024, 1, 1));
        assert_eq!(civil_from_days(20_000), (2024, 10, 4));
    }

    #[test]
    fn mounted_extensions_follow_the_mounted_capabilities() {
        let cfg = Config::for_tests();
        let mut mounted: BTreeSet<String> = BTreeSet::new();
        mounted.insert("time-context".to_string());
        let sections = mounted_extensions(&cfg, &mounted, "");
        assert_eq!(sections.len(), 1);
        assert!(sections[0].contains("UTC"));

        mounted.insert("persona".to_string());
        let sections = mounted_extensions(&cfg, &mounted, "你是一条鲸鱼娘");
        assert!(sections.iter().any(|section| section.contains("你是一条鲸鱼娘")));

        std::fs::write(cfg.workspace.join("AGENTS.md"), "先读文档再改代码。").unwrap();
        mounted.insert("agent-instructions".to_string());
        let sections = mounted_extensions(&cfg, &mounted, "");
        let joined = sections.join("\n");
        assert!(joined.contains("工作区指令"));
        assert!(joined.contains("先读文档再改代码。"));
    }

    #[test]
    fn policy_sentence_tracks_the_sandbox_mode() {
        let cfg = Config::for_tests();
        assert!(policy_context(&cfg, Policy::ReadOnly).contains("read-only"));
        assert!(policy_context(&cfg, Policy::WorkspaceWrite).contains("workspace-write"));
        assert!(policy_context(&cfg, Policy::DangerFullAccess).contains("danger-full-access"));
    }

    #[test]
    fn prompt_names_the_workspace_and_both_knobs() {
        let cfg = Config::for_tests();
        let text = system_prompt(
            &cfg,
            Access { sandbox: Policy::ReadOnly, approval: Approval::Ask, preset: "read-only" },
            &["read".to_string(), "bash".to_string()],
        );
        assert!(text.contains("read-only"));
        assert!(text.contains("approval policy: ask"));
        assert!(text.contains(&cfg.workspace.display().to_string()));
        assert!(text.contains("`read`"));
        assert!(text.contains("`bash`"));
        assert!(!text.contains("`edit`"));
        assert!(!text.contains("`glob`"));
        assert!(!text.contains("git"));
        assert!(!text.contains("ssh"));
        assert!(!text.contains("python"));
        assert!(!text.contains("curl"));
    }
}
