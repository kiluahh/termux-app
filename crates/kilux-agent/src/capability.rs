//! 内置插件（能力）注册表：内核里真实存在的一个个功能单元。
//!
//! 这些能力没有用户级开关。是否装配由 **Agent 预设**决定：预设挂载哪些会话能力，
//! 对应工具 schema 和提示词段才参与这一轮；这与 DSH 内置插件页的定位一致——页面
//! 展示与配置插件，而不是给每个内建功能再加一个总开关。
//!
//! 能力分两组，对应内置插件页的两个分节：
//!
//! * [`SESSION`]：由 Agent 预设按会话组成（`tool-*`、提示词注入段、技能发现）。
//! * [`GLOBAL`]：内核级服务，所有会话共用（自动压缩、用量统计），不参与预设组成。

use crate::config::Config;
use serde_json::{json, Value};

/// 会话插件分组：由 Agent 预设按会话组成。
pub const SESSION: &str = "session";
/// 全局插件分组：系统与所有会话共用，不参与预设组成。
pub const GLOBAL: &str = "global";

/// 一个内置能力；`tag` 就是 id（契约里两者同值），界面拿它做等宽小胶囊。
pub struct Capability {
    pub id: &'static str,
    pub group: &'static str,
    /// 卡片标题，中文。
    pub title: &'static str,
    /// 卡片描述，中文。
    pub description: &'static str,
}

/// 能力注册表，顺序即界面顺序：先会话插件（契约顺序），后全局插件。
///
/// 顺序是稳定的：测试固定它，避免界面每次打开都换行。
pub static CAPABILITIES: &[Capability] = &[
    Capability {
        id: "agent-instructions",
        group: SESSION,
        title: "工作区指令加载",
        description: "读取工作区的 AGENTS.md，作为长期指令注入每一轮对话。",
    },
    Capability {
        id: "persona",
        group: SESSION,
        title: "预设角色设定",
        description: "把当前 Agent 预设里的角色设定（persona）注入系统提示词，决定助手的说话方式与工作习惯。",
    },
    Capability {
        id: "time-context",
        group: SESSION,
        title: "当前时间上下文",
        description: "每一步注入当前 UTC 时间，让 Agent 知道今天几号、现在几点。",
    },
    Capability {
        id: "tool-bash",
        group: SESSION,
        title: "Bash 命令工具",
        description: "让 AI 执行 Bash 命令，并按配置管理后台运行和权限申请。",
    },
    Capability {
        id: "tool-fs",
        group: SESSION,
        title: "文件读写工具",
        description: "read / write / edit 三个文件工具，Agent 靠它们读写工作区里的文件。",
    },
    Capability {
        id: "tool-fs-search",
        group: SESSION,
        title: "文件检索工具",
        description: "glob 与 grep：按文件名模式查找文件、按内容搜索文本。",
    },
    Capability {
        id: "tool-web",
        group: SESSION,
        title: "联网读取工具",
        description: "web_search / web_fetch：搜索网络、抓取网址并转成可读文本，用于查资料和核对文档。",
    },
    Capability {
        id: "tool-subagent",
        group: SESSION,
        title: "子 Agent 工具",
        description: "把一段独立的调研或实现任务交给子 Agent，在它自己的上下文里跑完再回报。",
    },
    Capability {
        id: "tool-termux-api",
        group: SESSION,
        title: "Termux API 工具",
        description: "调用手机能力：剪贴板、通知、传感器、相机等 Termux:API 接口。",
    },
    Capability {
        id: "tool-termux-terminal",
        group: SESSION,
        title: "终端工具",
        description: "termux_sessions / termux_terminal / termux_input：列出抽屉里的终端会话（序号、名字、标题），读某个会话最近若干行，或把文本和 Ctrl/Alt/Shift、方向键、功能键等按键注入会话。读正文和注入每次都要审批。",
    },
    Capability {
        id: "tool-skill",
        group: SESSION,
        title: "技能调用工具",
        description: "skill 工具：按名字加载一份技能说明，再把里面的步骤做完。",
    },
    Capability {
        id: "tool-schedule",
        group: SESSION,
        title: "自动化任务工具",
        description: "schedule_create / schedule_list / schedule_delete：让 Agent 在对话里直接创建、查看和删除定时任务。",
    },
    Capability {
        id: "skill-filesystem",
        group: SESSION,
        title: "本地技能发现",
        description: "扫描本地与插件里的技能目录，把 available_skills 清单注入提示词，并广告 skill 工具。",
    },
    Capability {
        id: "context-compaction",
        group: GLOBAL,
        title: "上下文自动压缩",
        description: "接近上下文上限时，自动把较早的对话压缩成检查点，让长会话还能继续跑。",
    },
    Capability {
        id: "usage-tracking",
        group: GLOBAL,
        title: "用量统计",
        description: "每轮记录 token 用量与缓存命中，底部占比和 /stats 的数据都来自这里。",
    },
];

/// 能力注册表（顺序稳定）。
pub fn all() -> &'static [Capability] {
    CAPABILITIES
}

/// 按 id 取一个能力；未知 id 返回 `None`。
pub fn get(id: &str) -> Option<&'static Capability> {
    CAPABILITIES.iter().find(|capability| capability.id == id)
}

/// 全部会话能力 id，按注册顺序；预设的「全部能力」用它。
pub fn session_ids() -> Vec<&'static str> {
    CAPABILITIES
        .iter()
        .filter(|capability| capability.group == SESSION)
        .map(|capability| capability.id)
        .collect()
}

/// 这个 id 是不是会话能力（预设只能挂会话能力）。
pub fn is_session(id: &str) -> bool {
    get(id).map(|capability| capability.group == SESSION).unwrap_or(false)
}

/// 工具名 → 能力 id。装配层裁剪 schema、执行层拒绝被关掉的工具都查这张表。
///
/// 一个能力可能对应多个工具（`tool-fs` → read/write/edit），反查按工具名保持唯一。
pub fn tool_capability(tool: &str) -> Option<&'static str> {
    match tool {
        "bash" => Some("tool-bash"),
        "read" | "write" | "edit" => Some("tool-fs"),
        "glob" | "grep" => Some("tool-fs-search"),
        "web_fetch" => Some("tool-web"),
        "web_search" => Some("tool-web"),
        "subagent" => Some("tool-subagent"),
        "termux_api" => Some("tool-termux-api"),
        "termux_sessions" | "termux_terminal" | "termux_input" => Some("tool-termux-terminal"),
        "skill" => Some("tool-skill"),
        "schedule_create" | "schedule_list" | "schedule_delete" => Some("tool-schedule"),
        _ => None,
    }
}

/// 哪些预设挂载了这个能力（展示用）。
///
/// 全局能力不参与预设组成，返回空数组（界面显示「全局」）；自定义预设也算挂载。
pub fn mounted_by(cfg: &Config, id: &str) -> Vec<String> {
    if !is_session(id) {
        return Vec::new();
    }
    crate::preset::list(cfg)
        .iter()
        .filter(|preset| preset.mounts.iter().any(|mounted| *mounted == id))
        .map(|preset| preset.id.clone())
        .collect()
}

/// `GET /v1/capabilities` 的响应体：默认预设 + 每个能力被哪些预设挂载。
pub fn report(cfg: &Config) -> Value {
    let capabilities: Vec<Value> = all()
        .iter()
        .map(|capability| {
            json!({
                "id": capability.id,
                "group": capability.group,
                "title": capability.title,
                "description": capability.description,
                // 契约里 tag 与 id 同值，界面拿它做等宽小胶囊。
                "tag": capability.id,
                "mountedBy": mounted_by(cfg, capability.id),
            })
        })
        .collect();
    json!({
        "defaultPreset": crate::preset::default_id(cfg),
        "capabilities": capabilities,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cfg() -> Config {
        Config::for_tests()
    }

    #[test]
    fn registry_order_is_stable_and_groups_are_complete() {
        let ids: Vec<&str> = all().iter().map(|capability| capability.id).collect();
        assert_eq!(
            ids,
            vec![
                "agent-instructions",
                "persona",
                "time-context",
                "tool-bash",
                "tool-fs",
                "tool-fs-search",
                "tool-web",
                "tool-subagent",
                "tool-termux-api",
                "tool-termux-terminal",
                "tool-skill",
                "tool-schedule",
                "skill-filesystem",
                "context-compaction",
                "usage-tracking",
            ]
        );
        // 会话能力连续排在前面，全局能力排在后面：界面按分组渲染，顺序不能交错。
        assert_eq!(session_ids().len(), 13);
        assert!(!is_session("context-compaction"));
        assert!(!is_session("usage-tracking"));
        assert_eq!(
            all().iter().filter(|capability| capability.group == GLOBAL).count(),
            2
        );
        // 未知 id 不能落到某个默认能力上。
        assert!(get("tool-pwsh").is_none());
        assert!(get("").is_none());
    }

    #[test]
    fn tool_names_map_to_their_capability() {
        assert_eq!(tool_capability("bash"), Some("tool-bash"));
        assert_eq!(tool_capability("read"), Some("tool-fs"));
        assert_eq!(tool_capability("write"), Some("tool-fs"));
        assert_eq!(tool_capability("edit"), Some("tool-fs"));
        assert_eq!(tool_capability("glob"), Some("tool-fs-search"));
        assert_eq!(tool_capability("grep"), Some("tool-fs-search"));
        assert_eq!(tool_capability("web_fetch"), Some("tool-web"));
        assert_eq!(tool_capability("web_search"), Some("tool-web"));
        assert_eq!(tool_capability("termux_api"), Some("tool-termux-api"));
        assert_eq!(tool_capability("termux_sessions"), Some("tool-termux-terminal"));
        assert_eq!(tool_capability("termux_terminal"), Some("tool-termux-terminal"));
        assert_eq!(tool_capability("termux_input"), Some("tool-termux-terminal"));
        assert_eq!(tool_capability("skill"), Some("tool-skill"));
        assert_eq!(tool_capability("schedule_create"), Some("tool-schedule"));
        assert_eq!(tool_capability("schedule_list"), Some("tool-schedule"));
        assert_eq!(tool_capability("schedule_delete"), Some("tool-schedule"));
        assert_eq!(tool_capability("unknown"), None);
    }

    #[test]
    fn report_lists_every_capability_with_its_mounts() {
        let cfg = cfg();
        let report = report(&cfg);
        assert_eq!(report["defaultPreset"], "standard");
        let capabilities = report["capabilities"].as_array().unwrap();
        assert_eq!(capabilities.len(), all().len());
        let find = |id: &str| {
            capabilities
                .iter()
                .find(|row| row["id"] == id)
                .unwrap_or_else(|| panic!("missing {id}"))
        };
        // 三个内置预设都挂 tool-web；其它工具只有工作/定制模式挂。
        let web = find("tool-web");
        assert_eq!(web["group"], "session");
        assert_eq!(web["tag"], "tool-web");
        assert!(web.get("enabled").is_none());
        assert_eq!(web["mountedBy"], json!(["standard", "chat", "cordis"]));
        assert_eq!(find("tool-bash")["mountedBy"], json!(["standard", "cordis"]));
        let terminal = find("tool-termux-terminal");
        assert_eq!(terminal["group"], "session");
        assert_eq!(terminal["mountedBy"], json!(["standard", "cordis"]));
        // 全局能力不参与预设：mountedBy 为空数组。
        let compaction = find("context-compaction");
        assert_eq!(compaction["group"], "global");
        assert_eq!(compaction["mountedBy"], json!([]));
    }
}
