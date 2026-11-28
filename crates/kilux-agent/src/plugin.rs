//! 插件目录：读 DSH bundle 包格式（`package.json` + `cordis.patch.yml` + `skills/`），
//! 报告哪些能力在 Kilux 原生可用、哪些必须放弃。
//!
//! 判断只看磁盘上的文件，不执行插件的 JS：
//!
//! * `skills/` 目录 → 原生可用（交给 [`crate::skill`] 发现）
//! * `dsh.client` → 浏览器侧插件，原生界面不渲染
//! * Host 入口（`exports` / `main`）→ 插件的工具与提示词由 JS 注册，内核不执行
//! * `dsh.bundle.patch` → 解析出挂载行 id，让用户能对照 DSH 的 profile
//!
//! 插件目录就是 `$HOME/.kilux/plugins/<id>/`，一个 DSH 的 package 原样拷进来即可。

use crate::config::Config;
use anyhow::{Context, Result};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};

/// 一个已安装的插件及其兼容性结论。
#[derive(Debug, Clone)]
pub struct Plugin {
    pub id: String,
    pub name: String,
    pub title: String,
    pub description: String,
    pub version: String,
    pub dir: PathBuf,
    pub enabled: bool,
    /// `native` / `partial` / `none`
    pub compat: &'static str,
    pub capabilities: Vec<Capability>,
    /// 插件自带的技能（原始列表，未与其它根合并）。
    pub skills: Vec<PluginSkill>,
    /// `cordis.patch.yml` 里 insert 的行 id。
    pub rows: Vec<String>,
}

#[derive(Debug, Clone)]
pub struct Capability {
    pub kind: &'static str,
    pub label: &'static str,
    pub support: &'static str,
    pub detail: String,
}

#[derive(Debug, Clone)]
pub struct PluginSkill {
    pub name: String,
}

/// 插件根目录。
pub fn plugins_root(cfg: &Config) -> PathBuf {
    cfg.state_dir().join("plugins")
}

/// 开关状态文件：`{"disabled": ["id", ...]}`。
///
/// 状态放在插件目录**外**：重新安装（整体替换目录）不会把「用户关过它」这件事
/// 一起清掉，也不会污染 `settings.json`（那里是模型/权限等运行期选择）。
fn state_path(cfg: &Config) -> PathBuf {
    cfg.state_dir().join("plugins.json")
}

fn disabled_ids(cfg: &Config) -> std::collections::BTreeSet<String> {
    let Ok(text) = std::fs::read_to_string(state_path(cfg)) else {
        return std::collections::BTreeSet::new();
    };
    let Ok(value) = serde_json::from_str::<Value>(&text) else {
        return std::collections::BTreeSet::new();
    };
    value["disabled"]
        .as_array()
        .map(|items| {
            items
                .iter()
                .filter_map(Value::as_str)
                .map(str::to_string)
                .collect()
        })
        .unwrap_or_default()
}

fn write_disabled(cfg: &Config, ids: &std::collections::BTreeSet<String>) -> Result<()> {
    let path = state_path(cfg);
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).with_context(|| format!("create {}", parent.display()))?;
    }
    let body = json!({"disabled": ids.iter().cloned().collect::<Vec<String>>()});
    std::fs::write(&path, serde_json::to_vec_pretty(&body)?)
        .with_context(|| format!("write {}", path.display()))?;
    Ok(())
}

/// 扫描全部插件；坏的目录（缺 `package.json`）跳过，不让一个插件拖垮整页。
pub fn scan(cfg: &Config) -> Vec<Plugin> {
    let root = plugins_root(cfg);
    let Ok(entries) = std::fs::read_dir(&root) else {
        return Vec::new();
    };
    let disabled = disabled_ids(cfg);
    let mut plugins: Vec<Plugin> = entries
        .flatten()
        .filter(|entry| entry.path().is_dir())
        .filter_map(|entry| {
            let name = entry.file_name().to_string_lossy().to_string();
            if name.starts_with('.') || name == "node_modules" {
                return None;
            }
            load(&entry.path(), &disabled)
        })
        .collect();
    plugins.sort_by(|left, right| left.title.to_lowercase().cmp(&right.title.to_lowercase()));
    plugins
}

fn load(dir: &Path, disabled: &std::collections::BTreeSet<String>) -> Option<Plugin> {
    let id = dir.file_name()?.to_string_lossy().to_string();
    let manifest = std::fs::read_to_string(dir.join("package.json")).ok()?;
    let manifest: Value = serde_json::from_str(&manifest).ok()?;
    let text = |value: &Value| value.as_str().map(str::trim).filter(|text| !text.is_empty()).map(str::to_string);
    let name = text(&manifest["name"]).unwrap_or_else(|| id.clone());
    let dsh = &manifest["dsh"];
    let title = text(&dsh["meta"]["title"])
        .or_else(|| text(&manifest["title"]))
        .unwrap_or_else(|| name.rsplit('/').next().unwrap_or(&name).to_string());
    let description = text(&manifest["description"])
        .or_else(|| text(&dsh["meta"]["description"]))
        .unwrap_or_default();
    let version = text(&manifest["version"]).unwrap_or_default();

    let skills = plugin_skills(dir);
    let mut capabilities = Vec::new();
    if !skills.is_empty() {
        capabilities.push(Capability {
            kind: "skill",
            label: "技能",
            support: "native",
            detail: format!("{} 个技能可被 Agent 使用", skills.len()),
        });
    }
    if !dsh["client"].is_null() {
        capabilities.push(Capability {
            kind: "client",
            label: "Web 界面",
            support: "none",
            detail: "dsh.client 声明了浏览器侧插件，原生界面不渲染".to_string(),
        });
    }
    if has_host_entry(dir, &manifest) {
        capabilities.push(Capability {
            kind: "tool",
            label: "工具与提示词",
            support: "none",
            detail: "Host 插件用 JS 注册工具与提示词，Kilux 内核不执行插件 JS".to_string(),
        });
    }
    let native = capabilities.iter().any(|capability| capability.support == "native");
    let blocked = capabilities.iter().any(|capability| capability.support == "none");
    let compat = if native && !blocked {
        "native"
    } else if native {
        "partial"
    } else {
        "none"
    };
    Some(Plugin {
        enabled: !disabled.contains(&id),
        id,
        name,
        title,
        description,
        version,
        dir: dir.to_path_buf(),
        compat,
        capabilities,
        skills,
        rows: patch_rows(dir, &dsh["bundle"]["patch"]),
    })
}

/// 插件 `skills/` 下的技能摘要；解析失败的文件直接略过。
fn plugin_skills(dir: &Path) -> Vec<PluginSkill> {
    let skills_dir = dir.join("skills");
    let Ok(entries) = std::fs::read_dir(&skills_dir) else {
        return Vec::new();
    };
    let mut paths: Vec<PathBuf> = entries.flatten().map(|entry| entry.path()).collect();
    paths.sort();
    let mut skills: Vec<PluginSkill> = Vec::new();
    for entry in paths {
        let file = if entry.is_dir() {
            entry.join("SKILL.md")
        } else if entry
            .extension()
            .map(|ext| ext.eq_ignore_ascii_case("md"))
            .unwrap_or(false)
        {
            entry
        } else {
            continue;
        };
        let Some(parsed) = crate::skill::parse_skill_file(&file) else {
            continue;
        };
        skills.push(PluginSkill { name: parsed.name });
    }
    skills.sort_by(|left, right| left.name.cmp(&right.name));
    skills
}

/// 有没有 Host 半：`main`、带 `"."` 的 `exports`，或者根目录的 `index.js`。
fn has_host_entry(dir: &Path, manifest: &Value) -> bool {
    if manifest["main"].is_string() {
        return true;
    }
    if manifest["exports"]
        .as_object()
        .map(|exports| exports.contains_key("."))
        .unwrap_or(false)
    {
        return true;
    }
    dir.join("index.js").is_file()
}

/// `cordis.patch.yml` 是 YAML，但这里只认 `id:` 这一形状；不引第三方 YAML 库。
fn patch_rows(dir: &Path, patch: &Value) -> Vec<String> {
    let Some(relative) = patch.as_str() else {
        return Vec::new();
    };
    let Ok(text) = std::fs::read_to_string(dir.join(relative)) else {
        return Vec::new();
    };
    let mut rows: Vec<String> = Vec::new();
    for line in text.lines() {
        let line = line.trim();
        if line.starts_with('#') {
            continue;
        }
        let candidate = line.strip_prefix("- ").unwrap_or(line);
        let Some(rest) = candidate.strip_prefix("id:") else {
            continue;
        };
        let id = unquote(rest.trim());
        if !id.is_empty() && !rows.contains(&id) {
            rows.push(id);
        }
    }
    rows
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

/// `GET /v1/plugins` 的响应体：插件列表 + 真正生效的技能数。
pub fn report(cfg: &Config) -> Value {
    let plugins = scan(cfg);
    let winners = crate::skill::discover_with(cfg, &plugins);
    let items: Vec<Value> = plugins
        .iter()
        .map(|plugin| {
            let provider = format!("plugin:{}", plugin.id);
            let usable: Vec<&crate::skill::Skill> = winners
                .iter()
                .filter(|skill| skill.provider == provider)
                .collect();
            let capabilities: Vec<Value> = plugin
                .capabilities
                .iter()
                .map(|capability| {
                    let detail = if capability.kind == "skill" {
                        // 关掉的插件根本没进发现流程，别把「没发现」说成「被覆盖」。
                        if plugin.enabled {
                            let shadowed = plugin.skills.len().saturating_sub(usable.len());
                            if shadowed == 0 {
                                capability.detail.clone()
                            } else {
                                format!(
                                    "{} 个技能可被 Agent 使用（{} 个被更高优先级的同名技能覆盖）",
                                    usable.len(),
                                    shadowed
                                )
                            }
                        } else {
                            format!("已暂停：{} 个技能不参与发现", plugin.skills.len())
                        }
                    } else {
                        capability.detail.clone()
                    };
                    json!({
                        "kind": capability.kind,
                        "label": capability.label,
                        "support": capability.support,
                        "detail": detail,
                    })
                })
                .collect();
            json!({
                "id": plugin.id,
                "name": plugin.name,
                "title": plugin.title,
                "description": plugin.description,
                "version": plugin.version,
                "dir": plugin.dir.display().to_string(),
                "enabled": plugin.enabled,
                "compat": plugin.compat,
                "capabilities": capabilities,
                "skills": usable
                    .iter()
                    .map(|skill| json!({"name": skill.name, "description": skill.description}))
                    .collect::<Vec<Value>>(),
                "rows": plugin.rows,
            })
        })
        .collect();
    json!({
        "root": plugins_root(cfg).display().to_string(),
        "skills": winners.len(),
        "plugins": items,
    })
}

/// 开/关插件：状态写进 `settings.json`，下一轮请求立刻生效。
pub fn set_enabled(cfg: &Config, id: &str, enabled: bool) -> Result<()> {
    let plugins = scan(cfg);
    if !plugins.iter().any(|plugin| plugin.id == id) {
        anyhow::bail!("unknown plugin: {id}");
    }
    let mut disabled = disabled_ids(cfg);
    if enabled {
        disabled.remove(id);
    } else {
        disabled.insert(id.to_string());
    }
    write_disabled(cfg, &disabled)
}

/// 把一个 DSH bundle 目录拷进插件根；已存在同名插件时整体替换（升级）。
pub fn install(cfg: &Config, source: &Path) -> Result<String> {
    let manifest_path = source.join("package.json");
    if !manifest_path.is_file() {
        anyhow::bail!("not a DSH plugin directory: missing package.json");
    }
    let manifest: Value = serde_json::from_str(
        &std::fs::read_to_string(&manifest_path)
            .with_context(|| format!("read {}", manifest_path.display()))?,
    )
    .context("package.json is not valid JSON")?;
    let name = manifest["name"]
        .as_str()
        .map(str::trim)
        .filter(|text| !text.is_empty())
        .ok_or_else(|| anyhow::anyhow!("package.json has no name"))?;
    let id = sanitize_id(name);
    if id.is_empty() {
        anyhow::bail!("cannot derive a plugin id from name: {name}");
    }
    let root = plugins_root(cfg);
    std::fs::create_dir_all(&root).with_context(|| format!("create {}", root.display()))?;
    let target = root.join(&id);
    if target.exists() {
        std::fs::remove_dir_all(&target).with_context(|| format!("replace {}", target.display()))?;
    }
    copy_tree(source, &target, 0)?;
    // 装一次就等于用户想用它：清掉之前的关闭状态。
    let mut disabled = disabled_ids(cfg);
    if disabled.remove(&id) {
        write_disabled(cfg, &disabled)?;
    }
    Ok(id)
}

/// 删掉插件根目录里的那份拷贝。
pub fn uninstall(cfg: &Config, id: &str) -> Result<()> {
    let plugins = scan(cfg);
    if !plugins.iter().any(|plugin| plugin.id == id) {
        anyhow::bail!("unknown plugin: {id}");
    }
    let target = plugins_root(cfg).join(id);
    std::fs::remove_dir_all(&target).with_context(|| format!("remove {}", target.display()))?;
    let mut disabled = disabled_ids(cfg);
    if disabled.remove(id) {
        write_disabled(cfg, &disabled)?;
    }
    Ok(())
}

/// `@local/dsh-superpowers` → `dsh-superpowers`；只留下文件系统安全的字符。
fn sanitize_id(name: &str) -> String {
    let tail = name.rsplit('/').next().unwrap_or(name);
    tail.chars()
        .map(|ch| {
            if ch.is_ascii_alphanumeric() || ch == '.' || ch == '_' || ch == '-' {
                ch
            } else {
                '-'
            }
        })
        .collect()
}

fn copy_tree(source: &Path, target: &Path, depth: usize) -> Result<()> {
    if depth > 8 {
        anyhow::bail!("plugin directory nests too deeply at {}", source.display());
    }
    std::fs::create_dir_all(target).with_context(|| format!("create {}", target.display()))?;
    for entry in std::fs::read_dir(source)
        .with_context(|| format!("read {}", source.display()))?
        .flatten()
    {
        let name = entry.file_name().to_string_lossy().to_string();
        if name == "node_modules" || name == ".git" || name == "test" || name == "tests" {
            continue;
        }
        let path = entry.path();
        let destination = target.join(&name);
        let kind = entry.file_type().ok();
        if kind.map(|kind| kind.is_dir()).unwrap_or(false) {
            copy_tree(&path, &destination, depth + 1)?;
        } else if kind.map(|kind| kind.is_file()).unwrap_or(false) {
            std::fs::copy(&path, &destination)
                .with_context(|| format!("copy {} -> {}", path.display(), destination.display()))?;
        }
        // 符号链接不跟：插件目录来自用户设备，越界链接没有意义。
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    fn write(path: &Path, text: &str) {
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(path, text).unwrap();
    }

    /// 一个 skills + client + host 三半齐全的插件，覆盖分类的每个分支。
    fn sample_plugin(root: &Path) -> PathBuf {
        let dir = root.join("dsh-superpowers");
        write(
            &dir.join("package.json"),
            r#"{
                "name": "@local/dsh-superpowers",
                "version": "5.1.0",
                "description": "14 composable methodology skills",
                "exports": {".": "./index.js", "./icon": "./icon.svg"},
                "dsh": {
                    "bundle": {"patch": "./cordis.patch.yml"},
                    "client": {"platform": "web"}
                }
            }"#,
        );
        write(
            &dir.join("cordis.patch.yml"),
            "# mount\n- insert:\n    - id: superpowers\n      name: '@local/dsh-superpowers'\n",
        );
        write(&dir.join("index.js"), "export function apply() {}\n");
        write(
            &dir.join("skills/brainstorming/SKILL.md"),
            "---\nname: brainstorming\ndescription: Explore intent before building.\n---\nbody",
        );
        write(
            &dir.join("skills/systematic-debugging/SKILL.md"),
            "---\nname: systematic-debugging\ndescription: Debug before fixing.\n---\nbody",
        );
        dir
    }

    #[test]
    fn scan_classifies_capabilities_and_reads_mount_rows() {
        let cfg = Config::for_tests();
        sample_plugin(&plugins_root(&cfg));
        let plugins = scan(&cfg);
        assert_eq!(plugins.len(), 1);
        let plugin = &plugins[0];
        assert_eq!(plugin.id, "dsh-superpowers");
        assert_eq!(plugin.name, "@local/dsh-superpowers");
        assert_eq!(plugin.title, "dsh-superpowers");
        assert_eq!(plugin.version, "5.1.0");
        assert_eq!(plugin.skills.len(), 2);
        assert_eq!(plugin.rows, vec!["superpowers".to_string()]);
        assert_eq!(plugin.compat, "partial");
        let supports: Vec<(&str, &str)> = plugin
            .capabilities
            .iter()
            .map(|capability| (capability.kind, capability.support))
            .collect();
        assert!(supports.contains(&("skill", "native")));
        assert!(supports.contains(&("client", "none")));
        assert!(supports.contains(&("tool", "none")));
    }

    #[test]
    fn report_lists_only_skills_that_win_their_name() {
        let cfg = Config::for_tests();
        sample_plugin(&plugins_root(&cfg));
        // 项目根用同名技能盖掉插件里的一个。
        write(
            &cfg.workspace.join(".dsh/skills/brainstorming/SKILL.md"),
            "---\nname: brainstorming\ndescription: project wins\n---\nbody",
        );
        let report = report(&cfg);
        assert_eq!(report["skills"], 2);
        let plugin = &report["plugins"][0];
        let skills = plugin["skills"].as_array().unwrap();
        assert_eq!(skills.len(), 1);
        assert_eq!(skills[0]["name"], "systematic-debugging");
        assert!(plugin["capabilities"][0]["detail"]
            .as_str()
            .unwrap()
            .contains("1 个被更高优先级的同名技能覆盖"));
    }

    #[test]
    fn install_copies_a_bundle_without_node_modules_and_uninstall_removes_it() {
        let cfg = Config::for_tests();
        let source = cfg.home.join("downloads/dsh-superpowers");
        sample_plugin(source.parent().unwrap());
        write(&source.join("node_modules/left-pad/package.json"), "{}");
        let id = install(&cfg, &source).unwrap();
        assert_eq!(id, "dsh-superpowers");
        let target = plugins_root(&cfg).join(&id);
        assert!(target.join("skills/brainstorming/SKILL.md").is_file());
        assert!(!target.join("node_modules").exists());
        assert_eq!(scan(&cfg).len(), 1);
        uninstall(&cfg, &id).unwrap();
        assert!(scan(&cfg).is_empty());
        assert!(uninstall(&cfg, "dsh-superpowers").is_err());
    }

    #[test]
    fn toggle_persists_to_the_state_file_and_survives_a_restart() {
        let cfg = Config::for_tests();
        sample_plugin(&plugins_root(&cfg));
        assert!(scan(&cfg)[0].enabled);
        set_enabled(&cfg, "dsh-superpowers", false).unwrap();
        assert!(!scan(&cfg)[0].enabled);
        // 关掉之后技能不再进入目录。
        assert!(crate::skill::discover(&cfg).is_empty());
        let state: Value = serde_json::from_str(
            &std::fs::read_to_string(cfg.state_dir().join("plugins.json")).unwrap(),
        )
        .unwrap();
        assert_eq!(state["disabled"][0], "dsh-superpowers");
        set_enabled(&cfg, "dsh-superpowers", true).unwrap();
        assert!(scan(&cfg)[0].enabled);
        assert_eq!(crate::skill::discover(&cfg).len(), 2);
        assert!(set_enabled(&cfg, "missing", true).is_err());
    }

    #[test]
    fn a_paused_plugin_reports_its_skills_as_not_discovered() {
        let cfg = Config::for_tests();
        sample_plugin(&plugins_root(&cfg));
        set_enabled(&cfg, "dsh-superpowers", false).unwrap();
        let report = report(&cfg);
        assert_eq!(report["skills"], 0);
        let detail = report["plugins"][0]["capabilities"][0]["detail"]
            .as_str()
            .unwrap()
            .to_string();
        assert!(detail.contains("已暂停"), "{detail}");
        assert!(!detail.contains("覆盖"), "{detail}");
    }

    #[test]
    fn install_reports_a_directory_that_is_not_a_bundle() {
        let cfg = Config::for_tests();
        let source = cfg.home.join("downloads/random");
        fs::create_dir_all(&source).unwrap();
        let error = install(&cfg, &source).unwrap_err().to_string();
        assert!(error.contains("missing package.json"));
    }
}
