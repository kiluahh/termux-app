//! Tool registry: JSON schemas for the model and the dispatch table.

pub mod bash;
pub mod fs;
pub mod schedule;
pub mod search;
pub mod subagent;
pub mod terminal;
pub mod termux_api;
pub mod web;

use crate::config::Config;
use crate::permission::Access;
use serde_json::{json, Value};
use std::collections::BTreeSet;

/// Every tool schema advertised to the model.
pub fn schemas() -> Vec<Value> {
    let mut schemas = vec![
        bash::schema(),
        fs::read_schema(),
        fs::write_schema(),
        fs::edit_schema(),
        search::glob_schema(),
        search::grep_schema(),
        web::fetch_schema(),
        web::search_schema(),
        subagent::schema(),
        terminal::sessions_schema(),
        terminal::terminal_schema(),
        terminal::input_schema(),
        termux_api::schema(),
    ];
    schemas.extend(schedule::schemas());
    schemas
}

/// 按「预设挂载的能力」裁剪后的工具表：装配层每轮用它决定模型能看见什么。
///
/// `skill` 工具要两个条件同时成立：`tool-skill` 能力挂载了，且会话里真有技能。
/// 没有对应能力名的工具（理论上不存在）保持可见，避免一个漏登记的映射把工具吞掉。
pub fn schemas_mounted(
    _cfg: &Config,
    mounted: &BTreeSet<String>,
    skills: &[crate::skill::Skill],
) -> Vec<Value> {
    let mut schemas = schemas();
    if mounted.contains("tool-skill") && skills.iter().any(|skill| skill.model_invocable) {
        schemas.push(skill_schema());
    }
    schemas.retain(|schema| {
        let name = schema["function"]["name"].as_str().unwrap_or_default();
        match crate::capability::tool_capability(name) {
            Some(capability) => mounted.contains(capability),
            None => true,
        }
    });
    schemas
}

/// 工具表里的名字，执行层用它拒绝「没有挂载却被模型硬调」的工具。
pub fn names(schemas: &[Value]) -> Vec<String> {
    schemas
        .iter()
        .filter_map(|schema| schema["function"]["name"].as_str().map(str::to_string))
        .collect()
}

fn skill_schema() -> Value {
    schema(
        "skill",
        "Load the full instructions for a skill. Call it before acting on a task that names or clearly matches a skill in the session skill catalog.",
        json!({
            "name": {
                "type": "string",
                "description": "The exact skill name from the available skills list."
            }
        }),
        &["name"],
    )
}

/// What one tool call produced.
pub enum Outcome {
    /// The rendered result for the transcript.
    Content(String),
    /// The standing sandbox cannot run this; the caller decides whether to ask
    /// the user and, if allowed, retry with `escaped = true`.
    Escalate(String),
}

/// Execute one tool call under the session's sandbox and render its result.
///
/// `escaped` marks the post-approval retry: the action runs with the daemon's
/// full access instead of the standing sandbox.
pub async fn execute(name: &str, args: &Value, cfg: &Config, access: Access, escaped: bool) -> Outcome {
    let sandbox = if escaped { crate::config::Policy::DangerFullAccess } else { access.sandbox };
    let result = match name {
        "bash" => bash::run(cfg, args, sandbox).await,
        "read" => fs::read(cfg, args, sandbox),
        "write" => fs::write(cfg, args, sandbox),
        "edit" => fs::edit(cfg, args, sandbox),
        "glob" => search::glob(cfg, args),
        "grep" => search::grep(cfg, args),
        "web_fetch" => web::fetch(cfg, args).await,
        "web_search" => web::search(cfg, args).await,
        "subagent" => subagent::run(cfg, args, access).await,
        "termux_sessions" => terminal::sessions(cfg).await,
        "termux_terminal" => terminal::terminal(cfg, args, escaped).await,
        "termux_input" => terminal::input(cfg, args, escaped).await,
        "termux_api" => termux_api::run(cfg, args, escaped).await,
        "schedule_create" => schedule::create(cfg, args),
        "schedule_list" => schedule::list(cfg),
        "schedule_delete" => schedule::delete(cfg, args),
        "skill" => crate::skill::invoke(
            cfg,
            args.get("name").and_then(Value::as_str).unwrap_or_default(),
        ),
        other => Err(anyhow::anyhow!("unknown tool `{other}`")),
    };
    match result {
        Ok(text) => Outcome::Content(truncate(&text, 48_000)),
        Err(err) => match err.downcast::<Escalation>() {
            Ok(escalation) => Outcome::Escalate(escalation.reason),
            Err(err) => Outcome::Content(format!("ERROR: {err:#}")),
        },
    }
}

/// A sandbox refusal that a user approval can lift.
#[derive(Debug)]
pub struct Escalation {
    /// One sentence shown to the user and to the model.
    pub reason: String,
}

impl std::fmt::Display for Escalation {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str(&self.reason)
    }
}

impl std::error::Error for Escalation {}

impl Escalation {
    pub fn new(reason: impl Into<String>) -> anyhow::Error {
        anyhow::Error::new(Escalation { reason: reason.into() })
    }
}

/// Keep tool results inside a model-friendly budget.
pub fn truncate(text: &str, max: usize) -> String {
    if text.len() <= max {
        return text.to_string();
    }
    let mut cut = max;
    while cut > 0 && !text.is_char_boundary(cut) {
        cut -= 1;
    }
    format!("{}\n…[truncated {} bytes]", &text[..cut], text.len() - cut)
}

pub(crate) fn schema(name: &str, description: &str, properties: Value, required: &[&str]) -> Value {
    serde_json::json!({
        "type": "function",
        "function": {
            "name": name,
            "description": description,
            "parameters": {
                "type": "object",
                "properties": properties,
                "required": required,
            }
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::Config;

    #[test]
    fn mounted_capabilities_filter_the_tool_schemas() {
        let cfg = Config::for_tests();
        let mut mounted = BTreeSet::new();
        mounted.insert("tool-bash".to_string());
        let schemas = schemas_mounted(&cfg, &mounted, &[]);
        let advertised = names(&schemas);
        assert_eq!(advertised, vec!["bash"]);
        // 没挂 tool-skill 时即使有技能也不广告 skill。
        let skills = vec![crate::skill::Skill {
            name: "demo".to_string(),
            description: "d".to_string(),
            path: std::path::PathBuf::from("/tmp/demo/SKILL.md"),
            dir: std::path::PathBuf::from("/tmp/demo"),
            provider: "filesystem".to_string(),
            model_invocable: true,
        }];
        assert_eq!(names(&schemas_mounted(&cfg, &mounted, &skills)), vec!["bash"]);
        mounted.insert("tool-skill".to_string());
        assert_eq!(names(&schemas_mounted(&cfg, &mounted, &skills)), vec!["bash", "skill"]);
    }

    #[test]
    fn terminal_tools_are_advertised_together_when_the_capability_is_mounted() {
        let cfg = Config::for_tests();
        let mut mounted = BTreeSet::new();
        mounted.insert("tool-termux-terminal".to_string());
        assert_eq!(
            names(&schemas_mounted(&cfg, &mounted, &[])),
            vec!["termux_sessions", "termux_terminal", "termux_input"]
        );
    }

    #[test]
    fn chat_preset_advertises_only_network_tools() {
        let cfg = Config::for_tests();
        let chat = crate::preset::get(&cfg, "chat").unwrap();
        let mounted = crate::preset::mounted(&cfg, &chat);
        // 对话模式只让模型看见联网工具：没有 bash、文件、手机能力或技能。
        assert_eq!(names(&schemas_mounted(&cfg, &mounted, &[])), vec!["web_fetch", "web_search"]);
    }

    #[test]
    fn skill_tool_is_advertised_only_when_a_skill_exists() {
        let cfg = Config::for_tests();
        let mut mounted: BTreeSet<String> = BTreeSet::new();
        mounted.insert("tool-skill".to_string());
        assert!(!schemas_mounted(&cfg, &mounted, &[])
            .iter()
            .any(|item| item["function"]["name"] == "skill"));
        let dir = cfg.state_dir().join("skills/demo");
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(
            dir.join("SKILL.md"),
            "---\nname: demo\ndescription: A demo skill.\n---\nbody",
        )
        .unwrap();
        let skills = crate::skill::discover(&cfg);
        let schemas = schemas_mounted(&cfg, &mounted, &skills);
        let skill = schemas
            .iter()
            .find(|item| item["function"]["name"] == "skill")
            .expect("skill tool advertised");
        assert!(skill["function"]["description"].as_str().unwrap().contains("skill"));
    }
}
