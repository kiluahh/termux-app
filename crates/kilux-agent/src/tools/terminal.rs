//! `termux_sessions` / `termux_terminal`：让模型看见 Kilux 自己开着的终端会话。
//!
//! 内核进程看不到 App 里的 `TerminalSession`，所以借 App 自带的 Termux:API 通道：
//! `$PREFIX/libexec/termux-api Session ...` → 广播 → App 进程里的 `SessionAPI`。
//! 列表是 `序号\t名字\t标题` 一行一个，内容是会话尾部正文。

use crate::config::Config;
use anyhow::{bail, Result};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::time::Duration;

use super::Escalation;

/// 不指定 `lines` 时读多少条逻辑行，和 App 侧 `SessionAPI.DEFAULT_LINES` 一致。
pub const DEFAULT_LINES: u64 = 10;
/// `lines` 的上限，和 App 侧 `SessionAPI.MAX_LINES` 一致。
pub const MAX_LINES: u64 = 1000;

/// 询问 App 的超时；`am broadcast` 本身就要一两秒。
const QUERY_TIMEOUT: Duration = Duration::from_secs(30);
/// 注入的等待上限：失败要早报，不能挂 30 秒。
const INPUT_TIMEOUT: Duration = Duration::from_secs(10);
/// 一次注入最多的步骤数。
const MAX_STEPS: usize = 64;

pub fn sessions_schema() -> Value {
    super::schema(
        "termux_sessions",
        "List the user's open Termux terminal sessions in drawer order: index, name and title. Pass an index to `termux_terminal` to read what is on that screen. Reading only titles is always allowed.",
        json!({}),
        &[],
    )
}

pub fn terminal_schema() -> Value {
    super::schema(
        "termux_terminal",
        "Read the tail of one Termux terminal session by index (default 10 lines, at most 1000); the cursor position is marked with ☜. Lines that the screen width wrapped count as one line; the newest lines are selected first but printed in screen order (oldest to newest). Reading asks the user for approval each time.",
        json!({
            "index": {
                "type": "integer",
                "description": "Session index from `termux_sessions` (1-based, same as the drawer's [N])."
            },
            "lines": {
                "type": "integer",
                "description": "How many lines to read back from the newest one (default 10, max 1000)."
            }
        }),
        &["index"],
    )
}

pub fn input_schema() -> Value {
    super::schema(
        "termux_input",
        "Type into a Termux terminal session by index as an ordered list of steps. Each step has exactly one of `text` (written verbatim, spaces and newlines preserved) or `keys` (pressed in order); steps run top to bottom, so [{\"keys\":[\"esc\"]},{\"text\":\":wq\"},{\"keys\":[\"enter\"]}] exits insert mode, types `:wq`, then presses Enter. No Enter is added automatically. Key syntax: `ctrl+c`, `alt+shift+up`, `f5`, `esc`; also `tab`, `enter`, `space`, `backspace`, `delete`, `insert`, `home`, `end`, `pageup`, `pagedown`, `up`/`down`/`left`/`right`, `f1`..`f12`. Every injection asks the user for approval.",
        json!({
            "index": {
                "type": "integer",
                "description": "Session index from `termux_sessions` (1-based, same as the drawer's [N])."
            },
            "steps": {
                "type": "array",
                "description": "Ordered steps; each is {\"text\": \"...\"} or {\"keys\": [\"...\"]}.",
                "items": {
                    "type": "object",
                    "properties": {
                        "text": {"type": "string", "description": "Characters written exactly as given."},
                        "keys": {
                            "type": "array",
                            "items": {"type": "string"},
                            "description": "Key combinations pressed in order."
                        }
                    }
                }
            }
        }),
        &["index", "steps"],
    )
}

/// 注入的一步：一段原样文本，或者一串按顺序按下的键。
#[derive(Debug, PartialEq)]
pub(crate) enum Step {
    Text(String),
    Keys(Vec<String>),
}

/// 解析并校验 `steps`；顺序就是数组顺序。
fn read_steps(args: &Value) -> Result<Vec<Step>> {
    let Some(list) = args.get("steps").and_then(Value::as_array) else {
        bail!("`steps` must be an array of {{\"text\": …}} / {{\"keys\": […]}}");
    };
    if list.is_empty() {
        bail!("`steps` cannot be empty");
    }
    if list.len() > MAX_STEPS {
        bail!("`steps` holds at most {MAX_STEPS} steps");
    }

    let mut steps = Vec::with_capacity(list.len());
    for (position, item) in list.iter().enumerate() {
        let number = position + 1;
        match (item.get("text"), item.get("keys")) {
            (Some(text), None) => {
                let text = text
                    .as_str()
                    .ok_or_else(|| anyhow::anyhow!("step {number}: `text` must be a string"))?;
                if text.is_empty() {
                    bail!("step {number}: `text` cannot be empty");
                }
                steps.push(Step::Text(text.to_string()));
            }
            (None, Some(keys)) => {
                let list = keys
                    .as_array()
                    .ok_or_else(|| anyhow::anyhow!("step {number}: `keys` must be an array"))?;
                if list.is_empty() {
                    bail!("step {number}: `keys` cannot be empty");
                }
                let mut specs = Vec::with_capacity(list.len());
                for spec in list {
                    let spec = spec
                        .as_str()
                        .ok_or_else(|| anyhow::anyhow!("step {number}: every key must be a string"))?;
                    if spec.trim().is_empty() {
                        bail!("step {number}: empty key");
                    }
                    if spec.contains(',') {
                        bail!("step {number}: key `{spec}` cannot contain a comma");
                    }
                    specs.push(spec.to_string());
                }
                steps.push(Step::Keys(specs));
            }
            _ => bail!("step {number} must have exactly one of `text` or `keys`"),
        }
    }
    Ok(steps)
}

/// 编码成 stdin 上的二进制分段：类型字节 + 4 字节大端长度 + UTF-8 负载。
fn encode_steps(steps: &[Step]) -> Vec<u8> {
    let mut body = Vec::new();
    for step in steps {
        let (kind, payload) = match step {
            Step::Text(text) => (b'T', text.clone()),
            Step::Keys(keys) => (b'K', keys.join(",")),
        };
        let bytes = payload.as_bytes();
        body.push(kind);
        body.extend_from_slice(&(bytes.len() as u32).to_be_bytes());
        body.extend_from_slice(bytes);
    }
    body
}

/// 往第 `index` 个会话里按顺序写文本和按键。
///
/// `escaped` 标记审批通过后的重试：每次注入都要先批准。
pub async fn input(cfg: &Config, args: &Value, escaped: bool) -> Result<String> {
    let index = args
        .get("index")
        .and_then(Value::as_u64)
        .filter(|index| *index >= 1)
        .ok_or_else(|| anyhow::anyhow!("missing or invalid `index` (1-based session number)"))?;
    let steps = read_steps(args)?;

    if !escaped {
        return Err(Escalation::new(format!(
            "type into terminal [{index}]: {}; approve to send it",
            preview(&steps)
        )));
    }

    let raw = call_with_stdin(cfg, &input_arguments(index), &encode_steps(&steps), INPUT_TIMEOUT).await?;
    if raw.is_empty() {
        return Ok(format!("sent input to terminal [{index}]"));
    }
    Ok(raw)
}

/// 审批卡上的摘要：按执行顺序列出文本和按键。
fn preview(steps: &[Step]) -> String {
    let rendered: Vec<String> = steps
        .iter()
        .map(|step| match step {
            Step::Text(text) => format!("`{}`", truncate_chars(&visible_text(text), 40)),
            Step::Keys(keys) => keys.join(" "),
        })
        .collect();
    truncate_chars(&rendered.join(" → "), 120)
}

fn visible_text(text: &str) -> String {
    text.chars()
        .flat_map(|character| match character {
            '\n' => "⏎".chars().collect::<Vec<_>>(),
            '\r' => "␍".chars().collect(),
            '\t' => "⇥".chars().collect(),
            other => vec![other],
        })
        .collect()
}

fn truncate_chars(text: &str, max: usize) -> String {
    if text.chars().count() <= max {
        return text.to_string();
    }
    let mut shortened: String = text.chars().take(max).collect();
    shortened.push('…');
    shortened
}

/// 列出终端会话，渲染成 `[序号] 名字 — 标题`。
pub async fn sessions(cfg: &Config) -> Result<String> {
    let raw = call(cfg, &list_arguments()).await?;
    Ok(render_sessions(&raw))
}

/// 读第 `index` 个会话最近 `lines` 条逻辑行。
///
/// `escaped` 标记审批通过后的重试：每次读取都要先批准，未批准就升级给用户。
pub async fn terminal(cfg: &Config, args: &Value, escaped: bool) -> Result<String> {
    let index = args
        .get("index")
        .and_then(Value::as_u64)
        .filter(|index| *index >= 1)
        .ok_or_else(|| anyhow::anyhow!("missing or invalid `index` (1-based session number)"))?;
    let lines = clamp_lines(args.get("lines").and_then(Value::as_u64));

    if !escaped {
        return Err(Escalation::new(format!(
            "read the last {lines} lines of terminal [{index}]; approve to read it"
        )));
    }

    let raw = call(cfg, &content_arguments(index, lines)).await?;
    let text = raw.trim_end();
    if text.is_empty() {
        return Ok(format!("(terminal [{index}] has no content)"));
    }
    Ok(text.to_string())
}

fn list_arguments() -> Vec<String> {
    ["Session", "--es", "action", "list"]
        .iter()
        .map(|argument| argument.to_string())
        .collect()
}

fn input_arguments(index: u64) -> Vec<String> {
    [
        "Session", "--es", "action", "input", "--ei", "index",
    ]
    .iter()
    .map(|argument| argument.to_string())
    .chain(std::iter::once(index.to_string()))
    .collect()
}

fn content_arguments(index: u64, lines: u64) -> Vec<String> {
    [
        "Session".to_string(),
        "--es".to_string(),
        "action".to_string(),
        "content".to_string(),
        "--ei".to_string(),
        "index".to_string(),
        index.to_string(),
        "--ei".to_string(),
        "lines".to_string(),
        lines.to_string(),
    ]
    .to_vec()
}

fn clamp_lines(lines: Option<u64>) -> u64 {
    match lines {
        None => DEFAULT_LINES,
        Some(0) => 1,
        Some(lines) => lines.min(MAX_LINES),
    }
}

/// 把 `序号\t名字\t标题` 的原始行渲染成模型爱读的一行一个会话。
fn render_sessions(raw: &str) -> String {
    let mut rendered = Vec::new();
    for line in raw.lines() {
        let mut parts = line.splitn(3, '\t');
        let Some(index) = parts
            .next()
            .map(str::trim)
            .filter(|index| !index.is_empty())
        else {
            continue;
        };
        let name = parts.next().unwrap_or_default().trim();
        let title = parts.next().unwrap_or_default().trim();
        let label = if name.is_empty() {
            title.to_string()
        } else if title.is_empty() || title == name {
            name.to_string()
        } else {
            format!("{name} — {title}")
        };
        rendered.push(format!("[{index}] {label}"));
    }
    if rendered.is_empty() {
        return "(no terminal sessions are open)".to_string();
    }
    rendered.join("\n")
}

/// 调一次 App 侧的 `Session` 接口，拿回它写在标准输出上的文本。
async fn call(cfg: &Config, argv: &[String]) -> Result<String> {
    call_with_stdin(cfg, argv, &[], QUERY_TIMEOUT).await
}

/// 调 `Session`，把 `body` 写到子进程 stdin（文本走 stdin 才不会被命令行切分）。
async fn call_with_stdin(
    cfg: &Config,
    argv: &[String],
    body: &[u8],
    timeout: Duration,
) -> Result<String> {
    let binary = api_binary();
    if !binary.is_file() {
        bail!(
            "Termux:API client not found at {}; reinstall Kilux so the app can answer session queries",
            binary.display()
        );
    }

    let mut command = tokio::process::Command::new(&binary);
    command
        .args(argv)
        .current_dir(&cfg.workspace)
        .stdin(if body.is_empty() {
            std::process::Stdio::null()
        } else {
            std::process::Stdio::piped()
        })
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::piped());
    let mut child = command
        .spawn()
        .map_err(|err| anyhow::anyhow!("spawn {}: {err}", binary.display()))?;
    let mut stdin = child.stdin.take();

    let output = tokio::time::timeout(timeout, async move {
        if let Some(mut pipe) = stdin.take() {
            use tokio::io::AsyncWriteExt;
            // 写失败也要拿到子进程的 stderr，交给下面的错误分支统一处理。
            let _ = pipe.write_all(body).await;
            let _ = pipe.shutdown().await;
        }
        child.wait_with_output().await
    })
    .await;

    let output = match output {
        Err(_) => bail!("session query timed out after {}s", timeout.as_secs()),
        Ok(Err(err)) => bail!("wait for {}: {err}", binary.display()),
        Ok(Ok(output)) => output,
    };

    let stdout = String::from_utf8_lossy(&output.stdout).trim_end().to_string();
    if !output.status.success() && stdout.is_empty() {
        let stderr = String::from_utf8_lossy(&output.stderr);
        bail!(
            "termux-api Session exited with {}: {}",
            output.status.code().unwrap_or(-1),
            stderr.trim()
        );
    }
    Ok(stdout)
}

/// Termux 前缀下的 API 客户端；`PREFIX` 由 Termux 会话环境提供。
fn api_binary() -> PathBuf {
    let prefix = std::env::var_os("PREFIX")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("/data/data/com.termux/files/usr"));
    prefix.join("libexec").join("termux-api")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sessions_schema_takes_no_parameters() {
        let schema = sessions_schema();
        assert_eq!(schema["function"]["name"], "termux_sessions");
        assert_eq!(schema["function"]["parameters"]["properties"], json!({}));
        assert_eq!(schema["function"]["parameters"]["required"], json!([]));
    }

    #[test]
    fn terminal_schema_takes_index_and_optional_lines() {
        let schema = terminal_schema();
        assert_eq!(schema["function"]["name"], "termux_terminal");
        assert_eq!(schema["function"]["parameters"]["properties"]["index"]["type"], "integer");
        assert_eq!(schema["function"]["parameters"]["properties"]["lines"]["type"], "integer");
        assert_eq!(schema["function"]["parameters"]["required"], json!(["index"]));
        let description = schema["function"]["description"].as_str().unwrap();
        assert!(description.contains("10"), "description should name the default: {description}");
        assert!(description.contains("1000"), "description should name the cap: {description}");
    }

    #[test]
    fn lines_default_to_ten_and_clamp_to_the_high_cap() {
        assert_eq!(clamp_lines(None), DEFAULT_LINES);
        assert_eq!(clamp_lines(Some(15)), 15);
        assert_eq!(clamp_lines(Some(0)), 1);
        assert_eq!(clamp_lines(Some(9_000)), MAX_LINES);
    }

    #[test]
    fn sessions_render_with_index_name_and_title() {
        let raw = "1\tbash\t~/proj\n2\tpython\t\n\n3\t\tsrc\n";
        assert_eq!(render_sessions(raw), "[1] bash — ~/proj\n[2] python\n[3] src");
    }

    #[test]
    fn duplicate_name_and_title_are_printed_once() {
        assert_eq!(render_sessions("1\tbash\tbash\n"), "[1] bash");
    }

    #[test]
    fn empty_session_list_says_so() {
        assert_eq!(render_sessions(""), "(no terminal sessions are open)");
        assert_eq!(render_sessions("\n\n"), "(no terminal sessions are open)");
    }

    #[test]
    fn content_arguments_target_the_session_api() {
        assert_eq!(
            content_arguments(2, 40),
            vec![
                "Session",
                "--es",
                "action",
                "content",
                "--ei",
                "index",
                "2",
                "--ei",
                "lines",
                "40"
            ]
        );
        assert_eq!(list_arguments(), vec!["Session", "--es", "action", "list"]);
    }

    #[test]
    fn reading_terminal_content_escalates_until_approved() {
        let cfg = Config::for_tests();
        let args = json!({"index": 1, "lines": 5});
        let error = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(terminal(&cfg, &args, false))
            .unwrap_err();
        let escalation = error.downcast::<Escalation>().expect("escalation");
        assert!(escalation.reason.contains("terminal [1]"), "{}", escalation.reason);
        assert!(escalation.reason.contains("5 lines"), "{}", escalation.reason);
        assert!(escalation.reason.contains("approve"), "{}", escalation.reason);
    }

    #[test]
    fn input_schema_takes_an_ordered_steps_array() {
        let schema = input_schema();
        assert_eq!(schema["function"]["name"], "termux_input");
        assert_eq!(schema["function"]["parameters"]["properties"]["steps"]["type"], "array");
        assert_eq!(schema["function"]["parameters"]["required"], json!(["index", "steps"]));
        let description = schema["function"]["description"].as_str().unwrap();
        assert!(description.contains("ordered"), "description should say steps are ordered: {description}");
        assert!(description.contains("ctrl+c"), "description should show the key syntax: {description}");
        assert!(description.contains("No Enter"), "description should say Enter is not automatic: {description}");
    }

    #[test]
    fn steps_keep_their_order_and_shape() {
        let args = json!({"index": 1, "steps": [
            {"keys": ["esc"]},
            {"text": ":wq"},
            {"keys": ["enter"]}
        ]});
        assert_eq!(
            read_steps(&args).unwrap(),
            vec![
                Step::Keys(vec!["esc".to_string()]),
                Step::Text(":wq".to_string()),
                Step::Keys(vec!["enter".to_string()]),
            ]
        );
    }

    #[test]
    fn a_step_with_both_text_and_keys_is_rejected() {
        let args = json!({"index": 1, "steps": [{"text": "a", "keys": ["enter"]}]});
        let error = read_steps(&args).unwrap_err();
        assert!(error.to_string().contains("exactly one"), "{error}");
    }

    #[test]
    fn empty_steps_and_empty_values_are_rejected() {
        assert!(read_steps(&json!({"index": 1, "steps": []})).is_err());
        assert!(read_steps(&json!({"index": 1})).is_err());
        assert!(read_steps(&json!({"index": 1, "steps": [{"text": ""}]})).is_err());
        assert!(read_steps(&json!({"index": 1, "steps": [{"keys": []}]})).is_err());
    }

    #[test]
    fn encode_steps_uses_length_prefixed_segments() {
        let steps = vec![
            Step::Text("a b".to_string()),
            Step::Keys(vec!["ctrl+c".to_string()]),
        ];
        let body = encode_steps(&steps);
        assert_eq!(
            body,
            vec![
                b'T', 0, 0, 0, 3, b'a', b' ', b'b',
                b'K', 0, 0, 0, 6, b'c', b't', b'r', b'l', b'+', b'c',
            ]
        );
        // 文本里的换行不会打断分段。
        let newline = encode_steps(&[Step::Text("a\nb\n".to_string())]);
        assert_eq!(newline, vec![b'T', 0, 0, 0, 4, b'a', b'\n', b'b', b'\n']);
    }

    #[test]
    fn input_arguments_only_carry_the_action_and_index() {
        assert_eq!(
            input_arguments(3),
            vec!["Session", "--es", "action", "input", "--ei", "index", "3"]
        );
    }

    #[test]
    fn typing_escalates_with_an_ordered_preview() {
        let cfg = Config::for_tests();
        let args = json!({"index": 1, "steps": [
            {"keys": ["esc"]},
            {"text": ":wq"},
            {"keys": ["enter"]}
        ]});
        let error = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(input(&cfg, &args, false))
            .unwrap_err();
        let escalation = error.downcast::<Escalation>().expect("escalation");
        assert!(escalation.reason.contains("esc → `:wq` → enter"), "{}", escalation.reason);
        assert!(escalation.reason.contains("terminal [1]"), "{}", escalation.reason);
        assert!(escalation.reason.contains("approve"), "{}", escalation.reason);
    }

    #[test]
    fn typing_without_steps_is_refused_before_asking() {
        let cfg = Config::for_tests();
        let error = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(input(&cfg, &json!({"index": 1}), false))
            .unwrap_err();
        assert!(error.to_string().contains("steps"), "{error}");
    }

    #[test]
    fn reading_without_an_index_is_refused_before_asking() {
        let cfg = Config::for_tests();
        let error = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(terminal(&cfg, &json!({}), false))
            .unwrap_err();
        assert!(error.to_string().contains("index"));
    }
}
