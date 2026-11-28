//! DSH 兼容的技能：发现、目录注入、`skill` 工具取回的正文。
//!
//! 规则照 `@deepseek-ai/dsh-skill-filesystem` 与 `@deepseek-ai/dsh-tool-skill`：
//! 目录式技能 `<root>/<name>/SKILL.md`、单文件技能 `<root>/<name>.md`；
//! `---` 包住的 frontmatter 里 `name` 与 `description` 必填；同名技能由 rank 小的根胜出；
//! 模型每次请求先看到 `<available_skills>` 目录，再用 `skill` 工具按名字取全文。
//!
//! 这样 DSH 的插件只要把 `skills/` 目录带在身上，Kilux 不需要执行插件的 JS
//! 就能把技能交给模型。

use crate::config::Config;
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

/// DSH 的目录里一条描述最多 500 字（`catalogDescriptionMaxLength`）。
pub const CATALOG_DESCRIPTION_MAX: usize = 500;

/// 一个可用的技能（已合并同名、已按 rank 取胜出者）。
#[derive(Debug, Clone)]
pub struct Skill {
    pub name: String,
    pub description: String,
    /// 指令文件本身（`SKILL.md` 或 `<name>.md`）。
    pub path: PathBuf,
    /// 技能自己的目录；正文里的相对路径照它解析。
    pub dir: PathBuf,
    /// 提供者：`filesystem` 或 `plugin:<id>`，报错与插件页都用它定位来源。
    pub provider: String,
    pub model_invocable: bool,
}

/// frontmatter 解析结果；`body` 是去掉 frontmatter 后的正文。
#[derive(Debug, Clone)]
pub(crate) struct ParsedSkill {
    pub name: String,
    pub description: String,
    /// DSH 的 `SkillSummary` 带这个字段；Kilux 暂不渲染，但解析保留，未来技能页能直接用。
    #[allow(dead_code)]
    pub when_to_use: Option<String>,
    pub model_invocable: bool,
    pub body: String,
}

/// 技能名语法：小写字母数字，段间用单个 `-`（DSH 的 `SKILL_NAME`）。
pub fn is_skill_name(name: &str) -> bool {
    if name.is_empty() || name.len() > 64 {
        return false;
    }
    name.split('-').all(|segment| {
        !segment.is_empty()
            && segment
                .chars()
                .all(|ch| ch.is_ascii_lowercase() || ch.is_ascii_digit())
    })
}

/// 技能根目录，按 rank 从高优先级到低优先级排列（DSH 的 `roots()`）。
///
/// 插件根插在项目根与用户根之间：插件是用户显式安装的，比 `~/.dsh/skills`
/// 里散落的单文件更具体。
fn roots(cfg: &Config, plugins: &[crate::plugin::Plugin]) -> Vec<(PathBuf, String)> {
    let mut roots = vec![
        (cfg.workspace.join(".dsh/skills"), "filesystem".to_string()),
        (cfg.workspace.join(".agents/skills"), "filesystem".to_string()),
    ];
    for plugin in plugins.iter().filter(|plugin| plugin.enabled) {
        roots.push((plugin.dir.join("skills"), format!("plugin:{}", plugin.id)));
    }
    roots.push((cfg.state_dir().join("skills"), "filesystem".to_string()));
    roots.push((cfg.home.join(".dsh/skills"), "filesystem".to_string()));
    roots.push((cfg.home.join(".agents/skills"), "filesystem".to_string()));
    roots
}

/// 扫描所有根，同名先到先得，结果按名字排序。
pub fn discover(cfg: &Config) -> Vec<Skill> {
    let plugins = crate::plugin::scan(cfg);
    discover_with(cfg, &plugins)
}

/// 已经知道插件列表时复用它们，别重复扫盘。
pub fn discover_with(cfg: &Config, plugins: &[crate::plugin::Plugin]) -> Vec<Skill> {
    let mut found: Vec<Skill> = Vec::new();
    for (root, provider) in roots(cfg, plugins) {
        let Ok(entries) = std::fs::read_dir(&root) else {
            continue;
        };
        let mut paths: Vec<PathBuf> = entries.flatten().map(|entry| entry.path()).collect();
        paths.sort();
        for entry in paths {
            let Some((dir, file)) = skill_files(&root, &entry) else {
                continue;
            };
            let Some(parsed) = parse_skill_file(&file) else {
                continue;
            };
            if found.iter().any(|skill| skill.name == parsed.name) {
                continue;
            }
            found.push(Skill {
                name: parsed.name,
                description: parsed.description,
                path: file,
                dir,
                provider: provider.clone(),
                model_invocable: parsed.model_invocable,
            });
        }
    }
    found.sort_by(|left, right| left.name.cmp(&right.name));
    found
}

/// 目录式或单文件式布局：返回（解析相对路径用的目录，指令文件）。
fn skill_files(root: &Path, entry: &Path) -> Option<(PathBuf, PathBuf)> {
    let name = entry.file_name()?.to_string_lossy().to_string();
    if name.starts_with('.') || name == "node_modules" {
        return None;
    }
    if entry.is_dir() {
        let file = entry.join("SKILL.md");
        return file.is_file().then(|| (entry.to_path_buf(), file));
    }
    let is_markdown = entry
        .extension()
        .map(|ext| ext.eq_ignore_ascii_case("md"))
        .unwrap_or(false);
    if !is_markdown {
        return None;
    }
    // 平铺技能也在根目录里找相对资源，与 DSH 的 `directory` 资源基址一致。
    Some((root.to_path_buf(), entry.to_path_buf()))
}

/// 解析一个技能文件；缺 frontmatter / 缺 `name` 或 `description` / 名字不合语法都返回 `None`。
pub(crate) fn parse_skill_file(path: &Path) -> Option<ParsedSkill> {
    let text = std::fs::read_to_string(path).ok()?;
    parse_skill_text(&text)
}

pub(crate) fn parse_skill_text(text: &str) -> Option<ParsedSkill> {
    let text = text.strip_prefix('\u{feff}').unwrap_or(text);
    let (head, body) = split_frontmatter(text)?;
    let fields = parse_frontmatter(head);
    let name = fields.get("name")?.trim().to_string();
    let description = fields.get("description").map(|value| value.trim())
        .filter(|value| !value.is_empty())?
        .to_string();
    if !is_skill_name(&name) {
        return None;
    }
    Some(ParsedSkill {
        name,
        description,
        when_to_use: fields
            .get("when-to-use")
            .map(|value| value.trim())
            .filter(|value| !value.is_empty())
            .map(str::to_string),
        model_invocable: !frontmatter_flag(&fields, "disable-model-invocation"),
        body: body.to_string(),
    })
}

/// `disable-model-invocation: true` 这类开关；YAML 的 true/false/yes/no 都认。
fn frontmatter_flag(fields: &BTreeMap<String, String>, key: &str) -> bool {
    match fields.get(key).map(|value| value.trim().to_ascii_lowercase()) {
        Some(value) => matches!(value.as_str(), "true" | "yes" | "on" | "1"),
        None => false,
    }
}

/// 只认文件开头的 `---` 围栏，和 DSH 一样不做 YAML 全文解析。
fn split_frontmatter(text: &str) -> Option<(&str, &str)> {
    let after = text.strip_prefix("---")?;
    let after = after.strip_prefix('\r').unwrap_or(after);
    let after = after.strip_prefix('\n')?;
    let mut index = 0usize;
    while index <= after.len() {
        let line_end = after[index..].find('\n').map(|offset| index + offset);
        let end = line_end.unwrap_or(after.len());
        let line = after[index..end].trim_end_matches('\r');
        if line.trim() == "---" {
            let head = &after[..index];
            let body = line_end.map(|end| &after[end + 1..]).unwrap_or("");
            return Some((head, body));
        }
        match line_end {
            Some(end) => index = end + 1,
            None => break,
        }
    }
    None
}

/// 最小 YAML：顶层 `key: value`、引号、`|` / `>` 块，够 frontmatter 用。
///
/// 完整的 YAML 需要第三方 crate，而这里只需要 DSH 技能 frontmatter 的字段；
/// 认不出的行直接跳过，不因为一个陌生字段连累整个技能。
fn parse_frontmatter(head: &str) -> BTreeMap<String, String> {
    let lines: Vec<&str> = head.lines().collect();
    let mut fields = BTreeMap::new();
    let mut index = 0usize;
    while index < lines.len() {
        let raw = lines[index];
        index += 1;
        let line = raw.trim_end();
        if line.trim().is_empty() || line.trim_start().starts_with('#') {
            continue;
        }
        if line.starts_with(' ') || line.starts_with('\t') {
            continue;
        }
        let Some((key, value)) = line.split_once(':') else {
            continue;
        };
        let key = key.trim().to_string();
        if key.is_empty() {
            continue;
        }
        let value = value.trim();
        let folded = matches!(value, "|" | "|-" | "|+" | ">" | ">-" | ">+");
        if folded {
            let mut collected: Vec<String> = Vec::new();
            while index < lines.len() {
                let candidate = lines[index];
                if candidate.trim().is_empty() {
                    collected.push(String::new());
                    index += 1;
                    continue;
                }
                if !candidate.starts_with(' ') && !candidate.starts_with('\t') {
                    break;
                }
                collected.push(candidate.trim_start().to_string());
                index += 1;
            }
            let joined = if value.starts_with('>') {
                collected
                    .split(|line: &String| line.is_empty())
                    .map(|paragraph| paragraph.join(" "))
                    .collect::<Vec<String>>()
                    .join("\n")
            } else {
                collected.join("\n")
            };
            fields.insert(key, joined.trim().to_string());
        } else {
            fields.insert(key, unquote(value));
        }
    }
    fields
}

fn unquote(value: &str) -> String {
    let bytes = value.as_bytes();
    if bytes.len() >= 2 {
        let first = bytes[0];
        let last = bytes[bytes.len() - 1];
        if (first == b'"' && last == b'"') || (first == b'\'' && last == b'\'') {
            return value[1..value.len() - 1].to_string();
        }
    }
    value.to_string()
}

/// 目录消息：DSH 把目录作为一条 user 消息放在消息末尾，模型每步都能看到。
pub fn catalog_message(skills: &[Skill]) -> Option<Value> {
    let entries: Vec<&Skill> = skills.iter().filter(|skill| skill.model_invocable).collect();
    if entries.is_empty() {
        return None;
    }
    let mut text = String::from("<system-reminder>\n");
    text.push_str("A skill is a reusable set of task-specific instructions. The following skills are available in this session:\n\n<available_skills>\n");
    for skill in &entries {
        text.push_str(&format!(
            "- `{}`: {}\n",
            escape_text(&skill.name),
            escape_text(&catalog_description(&skill.description))
        ));
    }
    text.push_str("</available_skills>\n\n");
    text.push_str("If the user names a skill, or the task clearly matches a skill's description, call the `skill` tool with the exact skill name before taking task actions. Load all applicable skills, then follow their full instructions. This catalog contains summaries only; do not infer or follow a skill's instructions until it has been loaded.\n");
    text.push_str("A user may also invoke a skill directly; its <skill_content> block then appears in this conversation. Follow it, and do not call the `skill` tool again for that skill.\n");
    text.push_str("</system-reminder>");
    Some(json!({"role": "user", "content": text}))
}

/// `skill` 工具的返回体：`<skill_content>` + 资源目录提示 + 正文。
pub fn render_content(skill: &Skill, body: &str) -> String {
    format!(
        "<skill_content name=\"{name}\">\n<skill_resources>\nBase directory for this skill: {dir}\nResolve relative paths mentioned by this skill against the base directory before using them. Load referenced resources only as needed.\n</skill_resources>\n\n<skill_instructions>\n{body}\n</skill_instructions>\n</skill_content>",
        name = escape_attr(&skill.name),
        dir = escape_text(&skill.dir.display().to_string()),
        body = body.trim_end(),
    )
}

/// 按名字取技能：工具调用的全部逻辑都在这里，测试可以脱离 HTTP 覆盖。
pub fn invoke(cfg: &Config, name: &str) -> anyhow::Result<String> {
    if !is_skill_name(name) {
        anyhow::bail!("invalid skill name \"{name}\"");
    }
    let skills = discover(cfg);
    let Some(skill) = skills.iter().find(|skill| skill.name == name) else {
        anyhow::bail!("skill \"{name}\" is unknown or no longer available");
    };
    if !skill.model_invocable {
        anyhow::bail!("skill \"{name}\" is not available for model invocation");
    }
    let parsed = parse_skill_file(&skill.path)
        .ok_or_else(|| anyhow::anyhow!("skill \"{name}\" could not be read; it may have been removed"))?;
    Ok(render_content(skill, &parsed.body))
}

fn catalog_description(value: &str) -> String {
    let normalized = value.split_whitespace().collect::<Vec<_>>().join(" ");
    if normalized.chars().count() <= CATALOG_DESCRIPTION_MAX {
        return normalized;
    }
    let mut cut: String = normalized.chars().take(CATALOG_DESCRIPTION_MAX - 3).collect();
    cut.push_str("...");
    cut
}

fn escape_text(value: &str) -> String {
    value
        .replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
}

fn escape_attr(value: &str) -> String {
    value
        .replace('&', "&amp;")
        .replace('"', "&quot;")
        .replace('<', "&lt;")
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    fn write(path: &Path, text: &str) {
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(path, text).unwrap();
    }

    #[test]
    fn frontmatter_accepts_quoted_and_block_descriptions() {
        let parsed = parse_skill_text(
            "---\nname: writing-plans\ndescription: >-\n  Plan first,\n  code second.\nwhen-to-use: 写计划时\n---\n\n# Body\n",
        )
        .unwrap();
        assert_eq!(parsed.name, "writing-plans");
        assert_eq!(parsed.description, "Plan first, code second.");
        assert_eq!(parsed.when_to_use.as_deref(), Some("写计划时"));
        assert!(parsed.body.contains("# Body"));
        assert!(parsed.model_invocable);
    }

    #[test]
    fn frontmatter_rejects_missing_fields_and_bad_names() {
        assert!(parse_skill_text("---\nname: ok\n---\nbody").is_none());
        assert!(parse_skill_text("no frontmatter").is_none());
        assert!(parse_skill_text("---\nname: Not_Kebab\ndescription: x\n---\n").is_none());
        assert!(parse_skill_text("---\nname: a\ndescription: x\n---\n").is_some());
    }

    #[test]
    fn disable_model_invocation_hides_the_skill_from_the_tool() {
        let parsed =
            parse_skill_text("---\nname: hidden\ndescription: x\ndisable-model-invocation: true\n---\n").unwrap();
        assert!(!parsed.model_invocable);
    }

    #[test]
    fn discovery_prefers_project_over_user_and_plugin() {
        let cfg = Config::for_tests();
        write(
            &cfg.workspace.join(".dsh/skills/brainstorming/SKILL.md"),
            "---\nname: brainstorming\ndescription: project\n---\nproject body",
        );
        write(
            &cfg.state_dir().join("skills/brainstorming.md"),
            "---\nname: brainstorming\ndescription: user\n---\nuser body",
        );
        write(
            &cfg.workspace.join(".dsh/skills/verification/SKILL.md"),
            "---\nname: verification-before-completion\ndescription: verify\n---\nverify body",
        );
        let skills = discover(&cfg);
        let names: Vec<&str> = skills.iter().map(|skill| skill.name.as_str()).collect();
        assert!(names.contains(&"brainstorming"));
        assert!(names.contains(&"verification-before-completion"));
        let brainstorming = skills.iter().find(|skill| skill.name == "brainstorming").unwrap();
        assert_eq!(brainstorming.description, "project");
    }

    #[test]
    fn plugin_skills_join_the_catalog_and_render_content() {
        let cfg = Config::for_tests();
        let plugin_dir = crate::plugin::plugins_root(&cfg).join("dsh-superpowers");
        write(
            &plugin_dir.join("package.json"),
            r#"{"name":"@local/dsh-superpowers","version":"5.1.0"}"#,
        );
        write(
            &plugin_dir.join("skills/brainstorming/SKILL.md"),
            "---\nname: brainstorming\ndescription: Explore intent before building.\n---\n# Brainstorming\nAsk first.",
        );
        let skills = discover(&cfg);
        assert_eq!(skills.len(), 1);
        assert_eq!(skills[0].provider, "plugin:dsh-superpowers");
        let catalog = catalog_message(&skills).unwrap();
        let text = catalog["content"].as_str().unwrap();
        assert!(text.contains("<available_skills>"));
        assert!(text.contains("- `brainstorming`: Explore intent before building."));
        let body = invoke(&cfg, "brainstorming").unwrap();
        assert!(body.contains("<skill_content name=\"brainstorming\">"));
        assert!(body.contains("Base directory for this skill:"));
        assert!(body.contains("# Brainstorming"));
        assert!(invoke(&cfg, "missing-skill").is_err());
        assert!(invoke(&cfg, "Bad_Name").is_err());
    }

    #[test]
    fn catalog_escapes_markup_and_truncates_long_descriptions() {
        let long = "x".repeat(CATALOG_DESCRIPTION_MAX + 10);
        let skills = vec![Skill {
            name: "demo".to_string(),
            description: format!("<b>{long}"),
            path: PathBuf::from("/tmp/demo/SKILL.md"),
            dir: PathBuf::from("/tmp/demo"),
            provider: "filesystem".to_string(),
            model_invocable: true,
        }];
        let text = catalog_message(&skills).unwrap()["content"].as_str().unwrap().to_string();
        assert!(text.contains("&lt;b&gt;"));
        assert!(text.contains("..."));
    }
}
