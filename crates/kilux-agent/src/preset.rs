//! Agent 预设：一组会话能力 + 角色设定的命名组合。
//!
//! 和 [`crate::permission::PRESETS`] 是两回事：那是**权限预设**（沙箱模式 + 审批
//! 策略），这里决定 Agent 拿到哪些工具、注入哪些提示词段、扮演什么角色。新会话
//! 按 `presets.json` 的默认预设装配，会话自己把选中的 id 记成旋钮 `agent/preset`，
//! 所以之后改默认值只影响新会话，旧会话不变。
//!
//! 内置预设（`standard` / `chat` / `cordis`）只读，顺序固定；自定义预设落在
//! `$HOME/.kilux/presets.json`：`{"default": "standard", "custom": [...]}`。
//! 写盘先写 `.tmp` 再 rename，进程被杀也不会留下半截 JSON。

use crate::capability;
use crate::config::Config;
use crate::session::Session;
use anyhow::{bail, Context, Result};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::BTreeSet;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};

/// 默认预设：没有记录、记录被删、或者文件坏掉时的兜底。
pub const DEFAULT_PRESET_ID: &str = "standard";

/// 标题字数上限（字符数，不是字节数）。
pub const MAX_TITLE_CHARS: usize = 40;
/// 描述字数上限。
pub const MAX_DESCRIPTION_CHARS: usize = 200;

/// 一个 Agent 预设。
///
/// `badge` / `tag` / `is_default` 是界面要的形状：内置徽章 `builtin`、右上角小字
/// 内置用 id、自定义用 `custom`；`is_default` 是相对 `presets.json` 的默认值算出来的。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Preset {
    pub id: String,
    pub title: String,
    /// `builtin` / `custom`。
    pub badge: &'static str,
    /// 卡片右上角小字：内置用 id，自定义用 `custom`。
    pub tag: String,
    pub description: String,
    /// `persona` 能力注入的角色设定；空字符串表示这个预设不额外设定角色。
    pub persona: String,
    /// 挂载的能力 id；构造时已解析成注册表里的静态 id。
    pub mounts: Vec<&'static str>,
    /// 内置预设只读（不能改、不能删），自定义可改可删。
    pub builtin: bool,
    /// 是不是当前的新会话默认预设。
    pub is_default: bool,
}

impl Preset {
    /// `GET/POST/PATCH /v1/presets` 里的预设形状。
    pub fn to_json(&self) -> Value {
        json!({
            "id": self.id,
            "title": self.title,
            "badge": self.badge,
            "tag": self.tag,
            "description": self.description,
            "mounts": self.mounts,
            "persona": self.persona,
            // DSH 的「查看配置」展示的是 preset 声明的 YAML 子插件列表；
            // 这里用同一形状输出，字段是 id / name / config。
            "config": self.config(),
            "isDefault": self.is_default,
        })
    }
    /// 按 DSH 的 preset 声明形状输出 YAML：顶层 id/name/description，
    /// 下面 `plugins:` 是每个会话能力的 `id` / `name`，有真实配置的再带 `config`。
    ///
    /// `name` 用 DSH 对应的插件包名；Kilux 自己新增的能力用 `@kilux/...`。
    /// 只列预设真实挂载的能力，不把未实现的 DSH 工具塞进来。
    pub fn config(&self) -> String {
        let mut out = String::new();
        out.push_str(&format!("id: {}\n", self.id));
        out.push_str(&format!("name: {}\n", yaml_plain(&self.title)));
        out.push_str(&format!("description: {}\n", yaml_quote(&self.description)));
        if self.mounts.is_empty() {
            out.push_str("plugins: []\n");
            return out;
        }
        out.push_str("plugins:\n");
        for id in &self.mounts {
            out.push_str(&format!("  - id: {id}\n"));
            out.push_str(&format!("    name: {}\n", yaml_single_quote(plugin_name(id))));
            if *id == "persona" && !self.persona.trim().is_empty() {
                out.push_str("    config:\n");
                out.push_str(&format!("      prefix: {}\n", yaml_quote(self.persona.trim())));
            } else if *id == "tool-fs" {
                out.push_str("    config:\n      applyPatch: false\n");
            } else if *id == "tool-web" {
                out.push_str("    config:\n      fetch: true\n");
            } else if *id == "tool-subagent" {
                out.push_str("    config:\n      provider: spawn\n      toolName: subagent\n");
            }
        }
        out
    }
}

/// 能力 id → DSH 的插件包名；Kilux 独有的能力放在 `@kilux/` 命名空间。
fn plugin_name(id: &str) -> &'static str {
    match id {
        "agent-instructions" => "@deepseek-ai/dsh-agent-instructions",
        "persona" => "@deepseek-ai/dsh-persona",
        "time-context" => "@deepseek-ai/dsh-time-context",
        "tool-bash" => "@deepseek-ai/dsh-tool-bash",
        "tool-fs" => "@deepseek-ai/dsh-tool-fs",
        "tool-fs-search" => "@deepseek-ai/dsh-tool-fs-search",
        "tool-web" => "@deepseek-ai/dsh-tool-web",
        "tool-subagent" => "@deepseek-ai/dsh-tool-subagent",
        "tool-termux-api" => "@kilux/dsh-tool-termux-api",
        "tool-termux-terminal" => "@kilux/dsh-tool-termux-terminal",
        "tool-skill" => "@deepseek-ai/dsh-tool-skill",
        "tool-schedule" => "@deepseek-ai/dsh-tool-schedule",
        "skill-filesystem" => "@deepseek-ai/dsh-skill-filesystem",
        "context-compaction" => "@deepseek-ai/dsh-compaction-basic",
        "usage-tracking" => "@kilux/dsh-usage-tracking",
        _ => "kilux-agent/unknown",
    }
}

/// YAML 普通标量：标题这类短文本直接输出；含特殊字符时退回双引号。
fn yaml_plain(value: &str) -> String {
    let text = value.trim();
    if !text.is_empty()
        && !text.contains([':', '#', '\n', '"', '\'', '[', ']', '{', '}'])
    {
        return text.to_string();
    }
    yaml_quote(value)
}

/// JSON 字符串是合法的 YAML 双引号标量，复用它处理描述与 persona。
fn yaml_quote(value: &str) -> String {
    serde_json::to_string(value).unwrap_or_else(|_| "\"\"".to_string())
}

/// 单引号标量：DSH 的插件包名用这种写法，`@` 不会触发 YAML 指示符。
fn yaml_single_quote(value: &str) -> String {
    format!("'{}'", value.replace('\'', "''"))
}

/// 内置预设的挂载规则。`AllSession` 让「全部能力」跟着注册表走：以后新增会话能力，
/// 工作/定制模式自动拥有，不需要改这张表。
enum MountSpec {
    AllSession,
    Ids(&'static [&'static str]),
}

/// 一个内置预设的静态定义。
struct Builtin {
    id: &'static str,
    title: &'static str,
    description: &'static str,
    persona: &'static str,
    mounts: MountSpec,
}

/// 对话模式的挂载：只保留联网读取（web_search + web_fetch）。
///
/// 不挂 `persona` / `time-context` / `agent-instructions`，也不挂任何本地工具，
/// 让这一模式真的像聊天应用：能查资料，但碰不到文件、命令和手机能力。
const CHAT_MOUNTS: &[&str] = &["tool-web"];

/// 内置预设，顺序固定（界面按这个顺序渲染，测试锁定它）。
static BUILTINS: &[Builtin] = &[
    Builtin {
        id: "standard",
        title: "工作模式",
        description: "处理代码、文件和任务，Agent 可以按需要使用全部内置工具。",
        persona: "",
        mounts: MountSpec::AllSession,
    },
    Builtin {
        id: "chat",
        title: "对话模式",
        description: "只保留联网搜索和网页读取，像 AI 聊天应用一样对话、查资料；不读写文件，也不执行命令。",
        persona: "",
        mounts: MountSpec::Ids(CHAT_MOUNTS),
    },
    Builtin {
        id: "cordis",
        title: "定制模式",
        description: "用对话定制 Kilux：让 Agent 编写插件、添加新功能或界面；也能组合工具和提示词，创建自己的模式。",
        persona: "你擅长用对话和插件扩展自己：优先编写可复用的插件或技能，再把工具和提示词组合成新的工作方式。",
        mounts: MountSpec::AllSession,
    },
];

/// 一个内置预设展开成运行期形状；`is_default` 由调用方补齐。
fn builtin_preset(spec: &Builtin) -> Preset {
    let mounts = match spec.mounts {
        MountSpec::AllSession => capability::session_ids(),
        MountSpec::Ids(ids) => ids.to_vec(),
    };
    Preset {
        id: spec.id.to_string(),
        title: spec.title.to_string(),
        badge: "builtin",
        tag: spec.id.to_string(),
        description: spec.description.to_string(),
        persona: spec.persona.to_string(),
        mounts,
        builtin: true,
        is_default: false,
    }
}

fn find_builtin(id: &str) -> Option<Preset> {
    BUILTINS.iter().find(|spec| spec.id == id).map(builtin_preset)
}

/// 磁盘上的一个自定义预设；字段缺省都按空处理，手改文件不会让整个列表读不出来。
#[derive(Debug, Clone, Serialize, Deserialize)]
struct CustomPreset {
    id: String,
    #[serde(default)]
    title: String,
    #[serde(default)]
    description: String,
    #[serde(default)]
    mounts: Vec<String>,
    #[serde(default)]
    persona: String,
}

/// `presets.json` 的形状；`default` 是 Rust 关键字，序列化时改名。
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct PresetFile {
    #[serde(default, rename = "default")]
    default_id: String,
    #[serde(default)]
    custom: Vec<CustomPreset>,
}

fn state_path(cfg: &Config) -> PathBuf {
    cfg.state_dir().join("presets.json")
}

/// 读文件；缺失或坏掉都当「只有内置预设」，不让坏文件把预设页变成错误页。
fn load(cfg: &Config) -> PresetFile {
    let Ok(text) = std::fs::read_to_string(state_path(cfg)) else {
        return PresetFile::default();
    };
    serde_json::from_str(&text).unwrap_or_default()
}

/// 原子写：先写 `presets.json.tmp` 再 rename（同目录 rename 在 POSIX 上是原子的）。
fn save(cfg: &Config, file: &PresetFile) -> Result<()> {
    // 第一次写文件时 `default` 还是空的：落盘就写清 `standard`，别让文件里留一个
    // 只能靠读取时兜底才成立的空值（排障时看文件会以为坏了）。
    let mut normalized = file.clone();
    if normalized.default_id.trim().is_empty() {
        normalized.default_id = DEFAULT_PRESET_ID.to_string();
    }
    let file = &normalized;
    let path = state_path(cfg);
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).with_context(|| format!("create {}", parent.display()))?;
    }
    let tmp = path.with_file_name("presets.json.tmp");
    std::fs::write(&tmp, serde_json::to_vec_pretty(file)?)
        .with_context(|| format!("write {}", tmp.display()))?;
    std::fs::rename(&tmp, &path)
        .with_context(|| format!("rename {} -> {}", tmp.display(), path.display()))?;
    Ok(())
}

/// 文件里的自定义预设 → 运行期形状：未知或全局能力 id 直接丢掉（写接口已校验过，
/// 这里只是防手改文件），保证装配层只会拿到真实存在的会话能力。
fn custom_to_preset(row: &CustomPreset) -> Preset {
    let mounts = row
        .mounts
        .iter()
        .filter_map(|id| {
            let capability = capability::get(id.trim())?;
            (capability.group == capability::SESSION).then_some(capability.id)
        })
        .collect();
    Preset {
        id: row.id.clone(),
        title: row.title.clone(),
        badge: "custom",
        tag: "custom".to_string(),
        description: row.description.clone(),
        persona: row.persona.clone(),
        mounts,
        builtin: false,
        is_default: false,
    }
}

/// 把一个预设的 `is_default` 按当前默认值补齐。
fn with_default(mut preset: Preset, default_id: &str) -> Preset {
    preset.is_default = preset.id == default_id;
    preset
}

/// 兜底预设 `standard`：它永远存在（内置不可删），所以 `expect` 是安全的。
fn standard() -> Preset {
    builtin_preset(BUILTINS.first().expect("standard is the first builtin preset"))
}

/// 全部预设：内置在前（固定顺序），自定义在后（创建顺序）。
pub fn list(cfg: &Config) -> Vec<Preset> {
    let default_id = default_id(cfg);
    let mut presets: Vec<Preset> = BUILTINS
        .iter()
        .map(builtin_preset)
        .map(|preset| with_default(preset, &default_id))
        .collect();
    presets.extend(
        load(cfg)
            .custom
            .iter()
            .map(custom_to_preset)
            .map(|preset| with_default(preset, &default_id)),
    );
    presets
}

/// 按 id 取预设（内置优先）。
pub fn get(cfg: &Config, id: &str) -> Option<Preset> {
    let found = find_builtin(id).or_else(|| {
        load(cfg)
            .custom
            .iter()
            .find(|row| row.id == id)
            .map(custom_to_preset)
    });
    found.map(|preset| with_default(preset, &default_id(cfg)))
}

/// 新会话默认预设的 id；文件里的默认值未知（被删/手改）时回退 `standard`。
pub fn default_id(cfg: &Config) -> String {
    let file = load(cfg);
    let recorded = file.default_id.trim();
    let known = find_builtin(recorded).is_some() || file.custom.iter().any(|row| row.id == recorded);
    if !recorded.is_empty() && known {
        recorded.to_string()
    } else {
        DEFAULT_PRESET_ID.to_string()
    }
}

/// 默认预设本体。

/// 会话的预设：记录还在就用它；没记录或已被删就回退默认（旧会话不受影响）。
pub fn resolve(cfg: &Config, recorded: Option<&str>) -> Preset {
    recorded
        .and_then(|id| get(cfg, id))
        .or_else(|| get(cfg, &default_id(cfg)))
        .unwrap_or_else(|| with_default(standard(), &default_id(cfg)))
}

/// 一次装配：预设 `mounts` 里的会话能力。
///
/// 内置插件没有用户级开关（与 DSH 的内置插件页一致），所以这里不再读
/// `capabilities.json`；旧版本留下的禁用记录不会继续静默吞掉能力。全局能力
/// （`context-compaction` / `usage-tracking`）不参与预设组成，直接过滤掉。
pub fn mounted(_cfg: &Config, preset: &Preset) -> BTreeSet<String> {
    preset
        .mounts
        .iter()
        .copied()
        .filter(|id| capability::is_session(id))
        .map(str::to_string)
        .collect()
}

/// 给会话换预设：写旋钮 `agent/preset`，下一轮装配生效。
pub fn select(cfg: &Config, session: &Session, id: &str) -> Result<Preset> {
    let Some(preset) = get(cfg, id.trim()) else {
        bail!("unknown preset: {}", id.trim());
    };
    session.record_knob("agent/preset", &preset.id)?;
    Ok(preset)
}

/// 标题校验：去空白后 1..40 个字。
fn validate_title(title: &str) -> Result<String> {
    let trimmed = title.trim();
    let count = trimmed.chars().count();
    if count == 0 || count > MAX_TITLE_CHARS {
        bail!("标题需要 1 到 {MAX_TITLE_CHARS} 个字（现在 {count} 个字）");
    }
    Ok(trimmed.to_string())
}

/// 描述校验：去空白后 ≤200 个字（可以为空）。
fn validate_description(description: &str) -> Result<String> {
    let trimmed = description.trim();
    let count = trimmed.chars().count();
    if count > MAX_DESCRIPTION_CHARS {
        bail!("描述最多 {MAX_DESCRIPTION_CHARS} 个字（现在 {count} 个字）");
    }
    Ok(trimmed.to_string())
}

/// 挂载校验：每一项都必须是已知的**会话**能力 id；顺序保留、去重。
fn validate_mounts(mounts: &[String]) -> Result<Vec<&'static str>> {
    let mut ids: Vec<&'static str> = Vec::new();
    for raw in mounts {
        let id = raw.trim();
        let Some(capability) = capability::get(id) else {
            bail!("未知能力 id: {id}");
        };
        if capability.group != capability::SESSION {
            bail!("能力 {id} 是全局能力，不能挂进预设");
        }
        if !ids.contains(&capability.id) {
            ids.push(capability.id);
        }
    }
    Ok(ids)
}

/// 进程内计数：同一毫秒内连建多个自定义预设也不会撞 id。
static COUNTER: AtomicU64 = AtomicU64::new(0);

/// `custom-<8 hex>`；和已有 id 撞了就重来（理论上不会，防御手改文件）。
fn new_id(existing: &[CustomPreset]) -> String {
    loop {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|duration| duration.as_nanos() as u64)
            .unwrap_or(0);
        let count = COUNTER.fetch_add(1, Ordering::Relaxed);
        let mixed = nanos ^ count.wrapping_mul(0x9e37_79b9_7f4a_7c15) ^ u64::from(std::process::id());
        let id = format!("custom-{:08x}", mixed as u32);
        if !existing.iter().any(|row| row.id == id) {
            return id;
        }
    }
}

/// 新建一个自定义预设；校验失败不改磁盘。
pub fn create(
    cfg: &Config,
    title: &str,
    description: &str,
    persona: &str,
    mounts: &[String],
) -> Result<Preset> {
    let title = validate_title(title)?;
    let description = validate_description(description)?;
    let persona = persona.trim().to_string();
    let mounts = validate_mounts(mounts)?;
    let mut file = load(cfg);
    let id = new_id(&file.custom);
    file.custom.push(CustomPreset {
        id: id.clone(),
        title: title.clone(),
        description: description.clone(),
        mounts: mounts.iter().map(|id| id.to_string()).collect(),
        persona: persona.clone(),
    });
    save(cfg, &file)?;
    Ok(with_default(
        Preset {
            id,
            title,
            badge: "custom",
            tag: "custom".to_string(),
            description,
            persona,
            mounts,
            builtin: false,
            is_default: false,
        },
        &default_id(cfg),
    ))
}

/// 改自定义预设的部分字段；内置预设拒绝。
///
/// 参数逐个是 `Option`：`None` 表示这次不动该字段（空字符串是合法的新值）。
pub fn update(
    cfg: &Config,
    id: &str,
    title: Option<&str>,
    description: Option<&str>,
    persona: Option<&str>,
    mounts: Option<&[String]>,
) -> Result<Preset> {
    if find_builtin(id).is_some() {
        bail!("内置预设不能修改");
    }
    let mut file = load(cfg);
    let Some(row) = file.custom.iter_mut().find(|row| row.id == id) else {
        bail!("unknown preset: {id}");
    };
    if let Some(title) = title {
        row.title = validate_title(title)?;
    }
    if let Some(description) = description {
        row.description = validate_description(description)?;
    }
    if let Some(mounts) = mounts {
        row.mounts = validate_mounts(mounts)?.iter().map(|id| id.to_string()).collect();
    }
    if let Some(persona) = persona {
        row.persona = persona.trim().to_string();
    }
    let updated = custom_to_preset(row);
    save(cfg, &file)?;
    Ok(with_default(updated, &default_id(cfg)))
}

/// 删自定义预设；内置拒绝。删掉的正好是默认预设时，默认回退 `standard`。
pub fn delete(cfg: &Config, id: &str) -> Result<()> {
    if find_builtin(id).is_some() {
        bail!("内置预设不能删除");
    }
    let mut file = load(cfg);
    let Some(index) = file.custom.iter().position(|row| row.id == id) else {
        bail!("unknown preset: {id}");
    };
    file.custom.remove(index);
    if file.default_id == id {
        file.default_id = DEFAULT_PRESET_ID.to_string();
    }
    save(cfg, &file)
}

/// 把某个预设设为新会话默认。
pub fn set_default(cfg: &Config, id: &str) -> Result<()> {
    let id = id.trim();
    let mut file = load(cfg);
    let known = find_builtin(id).is_some() || file.custom.iter().any(|row| row.id == id);
    if !known {
        bail!("unknown preset: {id}");
    }
    file.default_id = id.to_string();
    save(cfg, &file)
}

/// `GET /v1/presets` 的响应体。
pub fn report(cfg: &Config) -> Value {
    json!({
        "default": default_id(cfg),
        "presets": list(cfg).iter().map(Preset::to_json).collect::<Vec<_>>(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cfg() -> Config {
        Config::for_tests()
    }

    fn mounts(ids: &[&str]) -> Vec<String> {
        ids.iter().map(|id| id.to_string()).collect()
    }

    #[test]
    fn builtins_have_a_fixed_order_and_mount_session_capabilities() {
        let cfg = cfg();
        let presets = list(&cfg);
        let ids: Vec<&str> = presets.iter().map(|preset| preset.id.as_str()).collect();
        assert_eq!(ids, vec!["standard", "chat", "cordis"]);
        assert!(presets.iter().all(|preset| preset.builtin));
        // 工作/定制 = 全部会话能力；对话只挂联网工具。
        let session = capability::session_ids();
        assert_eq!(presets[0].mounts, session);
        assert_eq!(presets[1].mounts, vec!["tool-web"]);
        assert_eq!(presets[2].mounts, session);
        // 默认预设、badge、tag 都对得上契约。
        assert_eq!(default_id(&cfg), "standard");
        assert_eq!(presets[0].badge, "builtin");
        assert_eq!(presets[0].tag, "standard");
        assert!(presets[0].is_default);
        assert!(!presets[1].is_default);
        assert_eq!(presets[0].title, "工作模式");
        assert_eq!(presets[1].title, "对话模式");
        assert_eq!(presets[2].title, "定制模式");
        assert!(presets[2].persona.contains("插件"));
        // 旧的 PTC / 极简模式已经下线，不再出现在列表或按 id 查找里。
        assert!(get(&cfg, "ptc").is_none());
        assert!(get(&cfg, "minimal").is_none());
    }

    #[test]
    fn preset_config_uses_the_dsh_plugins_shape() {
        let cfg = cfg();
        let standard = get(&cfg, "standard").unwrap().config();
        assert!(standard.starts_with("id: standard\nname: 工作模式\n"));
        assert!(standard.contains("plugins:\n"));
        assert!(standard.contains("  - id: agent-instructions\n    name: '@deepseek-ai/dsh-agent-instructions'\n"));
        assert!(standard.contains("  - id: tool-web\n    name: '@deepseek-ai/dsh-tool-web'\n"));

        let chat = get(&cfg, "chat").unwrap().config();
        assert!(chat.contains("  - id: tool-web\n"));
        assert!(!chat.contains("tool-bash"));

        let cordis = get(&cfg, "cordis").unwrap().config();
        assert!(cordis.contains("  - id: persona\n    name: '@deepseek-ai/dsh-persona'\n    config:\n      prefix: "));
    }

    #[test]
    fn custom_presets_round_trip_create_update_delete() {
        let cfg = cfg();
        let created = create(
            &cfg,
            "  代码审查员 ",
            "只读代码并挑毛病。",
            "  你只做代码审查。 ",
            &mounts(&["tool-fs", "tool-fs-search", "tool-fs"]),
        )
        .unwrap();
        assert!(created.id.starts_with("custom-"));
        assert_eq!(created.id.len(), "custom-".len() + 8);
        assert!(!created.builtin);
        assert_eq!(created.tag, "custom");
        assert_eq!(created.badge, "custom");
        assert!(!created.is_default);
        // mounts 去重且保持顺序。
        assert_eq!(created.mounts, vec!["tool-fs", "tool-fs-search"]);
        assert_eq!(created.persona, "你只做代码审查。");

        // 列表里自定义排在内置后面。
        let listed = list(&cfg);
        assert_eq!(listed.len(), 4);
        assert_eq!(listed[3].id, created.id);
        assert_eq!(get(&cfg, &created.id).unwrap().title, "代码审查员");

        // 落盘往返：文件里的键名是契约的 default/custom。
        let text = std::fs::read_to_string(cfg.state_dir().join("presets.json")).unwrap();
        let value: Value = serde_json::from_str(&text).unwrap();
        assert_eq!(value["custom"][0]["id"], created.id);
        assert_eq!(value["custom"][0]["mounts"], json!(["tool-fs", "tool-fs-search"]));
        assert!(!cfg.state_dir().join("presets.json.tmp").exists());

        let updated = update(
            &cfg,
            &created.id,
            Some("新名字"),
            None,
            Some("新角色"),
            None,
        )
        .unwrap();
        assert_eq!(updated.title, "新名字");
        assert_eq!(updated.persona, "新角色");
        assert_eq!(updated.mounts, created.mounts);
        // 只改部分字段时其它字段不动。
        assert_eq!(updated.description, "只读代码并挑毛病。");

        delete(&cfg, &created.id).unwrap();
        assert!(get(&cfg, &created.id).is_none());
        assert_eq!(list(&cfg).len(), 3);
        assert!(delete(&cfg, &created.id).is_err());
    }

    #[test]
    fn validation_rejects_bad_titles_descriptions_and_mounts() {
        let cfg = cfg();
        let long_title = "标".repeat(MAX_TITLE_CHARS + 1);
        assert!(create(&cfg, "", "d", "", &[]).is_err());
        assert!(create(&cfg, "   ", "d", "", &[]).is_err());
        assert!(create(&cfg, &long_title, "d", "", &[]).is_err());
        let long_description = "描".repeat(MAX_DESCRIPTION_CHARS + 1);
        assert!(create(&cfg, "ok", &long_description, "", &[]).is_err());
        // 未知能力和全局能力都不能挂进预设。
        assert!(create(&cfg, "ok", "d", "", &mounts(&["tool-pwsh"])).is_err());
        assert!(create(&cfg, "ok", "d", "", &mounts(&["context-compaction"])).is_err());
        // 失败的创建不能写盘。
        assert!(list(&cfg).iter().all(|preset| preset.builtin));
        assert!(!cfg.state_dir().join("presets.json").exists());
        // 正好 40 字 / 200 字是可以的。
        let max_title = "标".repeat(MAX_TITLE_CHARS);
        let max_description = "描".repeat(MAX_DESCRIPTION_CHARS);
        let created = create(&cfg, &max_title, &max_description, "", &[]).unwrap();
        assert_eq!(created.title, max_title);
        assert_eq!(created.description, max_description);
    }

    #[test]
    fn builtins_refuse_edits_and_deletes_but_can_be_default() {
        let cfg = cfg();
        assert!(update(&cfg, "standard", Some("x"), None, None, None).is_err());
        assert!(delete(&cfg, "standard").is_err());
        set_default(&cfg, "cordis").unwrap();
        assert_eq!(default_id(&cfg), "cordis");
        let presets = list(&cfg);
        assert!(presets[2].is_default);
        assert!(!presets[0].is_default);
        assert_eq!(report(&cfg)["presets"][2]["isDefault"], true);
        assert_eq!(report(&cfg)["presets"][0]["isDefault"], false);
    }

    #[test]
    fn deleting_the_default_custom_preset_falls_back_to_standard() {
        let cfg = cfg();
        let created = create(&cfg, "临时默认", "d", "p", &mounts(&["persona"])).unwrap();
        set_default(&cfg, &created.id).unwrap();
        assert_eq!(default_id(&cfg), created.id);
        assert!(get(&cfg, &created.id).unwrap().is_default);
        delete(&cfg, &created.id).unwrap();
        assert_eq!(default_id(&cfg), "standard");
    }

    #[test]
    fn resolve_falls_back_to_the_default_for_missing_or_deleted_presets() {
        let cfg = cfg();
        // 没有旋钮 → 默认。
        assert_eq!(resolve(&cfg, None).id, "standard");
        // 未知 id（预设被删）→ 默认。
        assert_eq!(resolve(&cfg, Some("custom-deadbeef")).id, "standard");
        // 已下线的旧内置预设也回默认，不会凭空恢复。
        assert_eq!(resolve(&cfg, Some("ptc")).id, "standard");
        assert_eq!(resolve(&cfg, Some("minimal")).id, "standard");
        // 改默认后，没有旋钮的会话跟默认走，但未知 id 仍然回默认（不是随便挑一个）。
        set_default(&cfg, "chat").unwrap();
        assert_eq!(resolve(&cfg, None).id, "chat");
        assert_eq!(resolve(&cfg, Some("custom-deadbeef")).id, "chat");
        // 记录的预设还在 → 用记录的，不受默认值影响。
        assert_eq!(resolve(&cfg, Some("cordis")).id, "cordis");
    }

    #[test]
    fn a_broken_presets_file_still_yields_the_builtins() {
        let cfg = cfg();
        std::fs::create_dir_all(cfg.state_dir()).unwrap();
        std::fs::write(cfg.state_dir().join("presets.json"), "not json at all").unwrap();
        assert_eq!(list(&cfg).len(), 3);
        assert_eq!(default_id(&cfg), "standard");
        assert_eq!(resolve(&cfg, Some("standard")).id, "standard");
    }

    #[test]
    fn mounted_follows_the_preset_mounts() {
        let cfg = cfg();
        let preset = get(&cfg, "standard").unwrap();
        let mounted_ids = mounted(&cfg, &preset);
        assert_eq!(mounted_ids.len(), capability::session_ids().len());
        assert!(mounted_ids.contains("tool-bash"));

        // 内置能力没有用户开关：演示预设照样拿到全部会话能力。
        assert_eq!(mounted_ids.len(), capability::session_ids().len());

        // 对话模式只挂 tool-web；内建能力没有用户开关，旧 capabilities.json
        // 即使还记着 tool-web 已停用，也不能把能力从装配里拿掉。
        std::fs::create_dir_all(cfg.state_dir()).unwrap();
        std::fs::write(
            cfg.state_dir().join("capabilities.json"),
            r#"{"disabled":["tool-web"]}"#,
        )
        .unwrap();
        let chat = get(&cfg, "chat").unwrap();
        let chat_ids = mounted(&cfg, &chat);
        assert_eq!(chat_ids, ["tool-web"].into_iter().map(str::to_string).collect());
    }

}
