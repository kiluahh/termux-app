//! Session Markdown export.
//!
//! Port of DSH's `session-log-export` formatter: one complete committed log in,
//! one Markdown document out. User turns are quoted, everything the agent did
//! between the question and the final reply is folded into a `<details>` block,
//! and reasoning / system prompts / knobs never reach the document.

use serde_json::Value;
use std::collections::HashMap;

/// One piece of a turn, in log order.
enum Segment {
    User(String),
    Assistant { text: String, tool_calls: bool },
    Tool { name: String, arguments: String, result: Option<String> },
}

/// Everything recorded between one user message and the next.
struct Turn {
    segments: Vec<Segment>,
}

/// Render one session log as Markdown.
///
/// @param title - display title; blank falls back to DSH's `Untitled Session`.
/// @param messages - `message` rows in file order (system already filtered).
/// @param source_path - absolute log path, emitted verbatim in a `text` fence.
/// @returns Markdown ending in exactly one newline.
pub fn format(title: &str, messages: &[Value], source_path: Option<&str>) -> String {
    let mut sections = vec![format!("# {}", normalized_title(title))];
    if let Some(path) = source_path.filter(|path| !path.is_empty()) {
        sections.push(format!("Session file:\n\n{}", fenced(path, "text", false)));
    }
    for turn in collect_turns(messages) {
        let final_index = match turn.segments.last() {
            Some(Segment::Assistant { tool_calls: false, .. }) => Some(turn.segments.len() - 1),
            _ => None,
        };
        let end = final_index.unwrap_or(turn.segments.len());
        let mut pending: Vec<&Segment> = Vec::new();
        for segment in &turn.segments[..end] {
            match segment {
                Segment::User(text) => {
                    if !pending.is_empty() {
                        sections.push(collapsible(&pending));
                        pending.clear();
                    }
                    sections.push(quote(text));
                }
                other => pending.push(other),
            }
        }
        if !pending.is_empty() {
            sections.push(collapsible(&pending));
        }
        if let Some(index) = final_index {
            if let Segment::Assistant { text, .. } = &turn.segments[index] {
                let body = close_unfinished_fence(&trim_blank_edge_lines(text));
                if !body.is_empty() {
                    sections.push(body);
                }
            }
        }
    }
    let mut out = sections.join("\n\n");
    let trimmed = out.trim_end().len();
    out.truncate(trimmed);
    out.push('\n');
    out
}

/// Group the log into turns. The log has no turn markers, so a user message
/// opens a turn (an interjection mid-turn opens the next one) and everything
/// else lands in the turn that is open.
fn collect_turns(messages: &[Value]) -> Vec<Turn> {
    let mut turns: Vec<Turn> = Vec::new();
    let mut calls: HashMap<String, (usize, usize)> = HashMap::new();
    let mut current: Option<usize> = None;
    for message in messages {
        match message.get("role").and_then(Value::as_str).unwrap_or_default() {
            "user" => {
                let text = visible_content(message.get("content"));
                if text.is_empty() {
                    continue;
                }
                turns.push(Turn { segments: vec![Segment::User(text)] });
                current = Some(turns.len() - 1);
            }
            "assistant" => {
                let text = visible_content(message.get("content"));
                let index = open_turn(&mut turns, &mut current);
                if !trim_blank_edge_lines(&text).is_empty() {
                    turns[index]
                        .segments
                        .push(Segment::Assistant { text, tool_calls: has_tool_calls(message) });
                }
                for (id, name, arguments) in tool_calls(message) {
                    let position = turns[index].segments.len();
                    turns[index]
                        .segments
                        .push(Segment::Tool { name, arguments, result: None });
                    if !id.is_empty() {
                        calls.insert(id, (index, position));
                    }
                }
            }
            "tool" => {
                let text = visible_content(message.get("content"));
                let id = message
                    .get("tool_call_id")
                    .and_then(Value::as_str)
                    .unwrap_or_default()
                    .to_string();
                match calls.get(&id).copied() {
                    Some((turn, segment)) => {
                        if let Segment::Tool { result, .. } = &mut turns[turn].segments[segment] {
                            *result = Some(text);
                        }
                    }
                    None => {
                        let index = open_turn(&mut turns, &mut current);
                        turns[index].segments.push(Segment::Tool {
                            name: "unknown".to_string(),
                            arguments: String::new(),
                            result: Some(text),
                        });
                    }
                }
            }
            _ => {}
        }
    }
    turns.retain(|turn| !turn.segments.is_empty());
    turns
}

fn open_turn(turns: &mut Vec<Turn>, current: &mut Option<usize>) -> usize {
    if let Some(index) = *current {
        return index;
    }
    turns.push(Turn { segments: Vec::new() });
    let index = turns.len() - 1;
    *current = Some(index);
    index
}

fn content_blocks(message: &Value) -> &[Value] {
    message
        .get("content")
        .and_then(Value::as_array)
        .map(Vec::as_slice)
        .unwrap_or(&[])
}

fn has_tool_calls(message: &Value) -> bool {
    message
        .get("tool_calls")
        .and_then(Value::as_array)
        .is_some_and(|calls| !calls.is_empty())
        || content_blocks(message)
            .iter()
            .any(|block| block.get("type").and_then(Value::as_str) == Some("tool-call"))
}

/// `(call id, tool name, arguments text)` for both native `tool_calls` rows and
/// DSH-style `tool-call` content blocks.
fn tool_calls(message: &Value) -> Vec<(String, String, String)> {
    let mut out = Vec::new();
    if let Some(calls) = message.get("tool_calls").and_then(Value::as_array) {
        for call in calls {
            let id = call.get("id").and_then(Value::as_str).unwrap_or_default().to_string();
            let function = call.get("function");
            let name = function
                .and_then(|function| function.get("name"))
                .and_then(Value::as_str)
                .unwrap_or("unknown")
                .to_string();
            let arguments = function
                .and_then(|function| function.get("arguments"))
                .map(arguments_text)
                .unwrap_or_default();
            out.push((id, name, arguments));
        }
    }
    for block in content_blocks(message) {
        if block.get("type").and_then(Value::as_str) != Some("tool-call") {
            continue;
        }
        out.push((
            block.get("id").and_then(Value::as_str).unwrap_or_default().to_string(),
            block.get("name").and_then(Value::as_str).unwrap_or("unknown").to_string(),
            block.get("arguments").map(arguments_text).unwrap_or_default(),
        ));
    }
    out
}

fn arguments_text(value: &Value) -> String {
    match value {
        Value::String(text) => text.clone(),
        other => other.to_string(),
    }
}

/// Visible text of one message: text blocks plus attachment labels, joined the
/// same way DSH joins them.
fn visible_content(content: Option<&Value>) -> String {
    match content {
        Some(Value::String(text)) => text.clone(),
        Some(Value::Array(blocks)) => {
            let mut parts = Vec::new();
            for block in blocks {
                match block.get("type").and_then(Value::as_str).unwrap_or_default() {
                    "text" => {
                        let text = block.get("text").and_then(Value::as_str).unwrap_or_default();
                        if !text.is_empty() {
                            parts.push(text.to_string());
                        }
                    }
                    "image" => {
                        let attachment = block.get("attachment");
                        parts.push(format!(
                            "[Image: {} ({}×{}, {} bytes)]",
                            label_name(attachment.and_then(|a| a.get("name"))),
                            number(attachment.and_then(|a| a.get("width"))),
                            number(attachment.and_then(|a| a.get("height"))),
                            number(attachment.and_then(|a| a.get("bytes"))),
                        ));
                    }
                    "file" => {
                        let attachment = block.get("attachment");
                        parts.push(format!(
                            "[File: {} ({} bytes)]",
                            label_name(attachment.and_then(|a| a.get("name"))),
                            number(attachment.and_then(|a| a.get("bytes"))),
                        ));
                    }
                    _ => {}
                }
            }
            parts.join("\n\n")
        }
        _ => String::new(),
    }
}

fn number(value: Option<&Value>) -> u64 {
    value.and_then(Value::as_u64).unwrap_or(0)
}

fn label_name(value: Option<&Value>) -> String {
    let raw = value.and_then(Value::as_str).unwrap_or_default();
    let collapsed = raw.split_whitespace().collect::<Vec<_>>().join(" ");
    let escaped = collapsed.replace(']', "\\]");
    if escaped.is_empty() {
        "attachment".to_string()
    } else {
        escaped
    }
}

fn collapsible(entries: &[&Segment]) -> String {
    let summary = if entries.len() == 1 {
        "1 previous message".to_string()
    } else {
        format!("{} previous messages", entries.len())
    };
    let body = entries
        .iter()
        .map(|entry| render_entry(entry))
        .collect::<Vec<_>>()
        .join("\n\n");
    format!("<details><summary>{summary}</summary>\n\n{body}\n\n</details>")
}

fn render_entry(entry: &Segment) -> String {
    match entry {
        Segment::Assistant { text, .. } => format!(
            "**Assistant**\n\n{}",
            escape_wrapper_tags_outside_fences(&close_unfinished_fence(&trim_blank_edge_lines(text)))
        ),
        Segment::Tool { name, arguments, result } => {
            let arguments_text = if arguments.is_empty() {
                "(no arguments)".to_string()
            } else {
                fenced(&json_arguments(arguments), "json", true)
            };
            let result_body = match result {
                None => "(no result recorded)".to_string(),
                Some(text) if text.is_empty() => "(no output)".to_string(),
                Some(text) => fenced(text, "", true),
            };
            format!(
                "**Tool: `{}`**\n\n{}\n\n**Result**\n\n{}",
                escape_wrapper_tags(name),
                arguments_text,
                result_body
            )
        }
        Segment::User(_) => String::new(),
    }
}

fn normalized_title(title: &str) -> String {
    let line = title.replace(['\r', '\n'], " ").trim().to_string();
    if line.is_empty() {
        "Untitled Session".to_string()
    } else {
        line
    }
}

fn json_arguments(text: &str) -> String {
    match serde_json::from_str::<Value>(text) {
        Ok(value) => serde_json::to_string_pretty(&value).unwrap_or_else(|_| text.to_string()),
        Err(_) => text.to_string(),
    }
}

fn fenced(text: &str, language: &str, trim_trailing: bool) -> String {
    let content = if trim_trailing { text.trim_end_matches('\n') } else { text };
    let mut longest = 0;
    let mut run = 0;
    for character in content.chars() {
        if character == '`' {
            run += 1;
            longest = longest.max(run);
        } else {
            run = 0;
        }
    }
    let fence = "`".repeat(longest.max(2) + 1);
    format!("{fence}{language}\n{content}\n{fence}")
}

fn quote(text: &str) -> String {
    let normalized = normalize_newlines(text);
    let trimmed = normalized.trim_end_matches('\n');
    trimmed
        .split('\n')
        .map(|line| if line.is_empty() { ">".to_string() } else { format!("> {line}") })
        .collect::<Vec<_>>()
        .join("\n")
}

fn normalize_newlines(text: &str) -> String {
    text.replace("\r\n", "\n").replace('\r', "\n")
}

fn trim_blank_edge_lines(text: &str) -> String {
    let normalized = normalize_newlines(text);
    let lines: Vec<&str> = normalized.split('\n').collect();
    let mut start = 0;
    let mut end = lines.len();
    while start < end && lines[start].trim().is_empty() {
        start += 1;
    }
    while end > start && lines[end - 1].trim().is_empty() {
        end -= 1;
    }
    lines[start..end].join("\n")
}

#[derive(Clone, Copy)]
struct Fence {
    character: char,
    length: usize,
}

fn opening_fence(line: &str) -> Option<Fence> {
    let rest = line.strip_prefix("   ").or_else(|| line.strip_prefix("  ")).or_else(|| line.strip_prefix(' ')).unwrap_or(line);
    let character = rest.chars().next()?;
    if character != '`' && character != '~' {
        return None;
    }
    let length = rest.chars().take_while(|value| *value == character).count();
    if length < 3 {
        return None;
    }
    let info = &rest[length..];
    if character == '`' && info.contains('`') {
        return None;
    }
    Some(Fence { character, length })
}

fn closes_fence(line: &str, fence: &Fence) -> bool {
    let rest = line
        .strip_prefix("   ")
        .or_else(|| line.strip_prefix("  "))
        .or_else(|| line.strip_prefix(' '))
        .unwrap_or(line);
    let length = rest.chars().take_while(|value| *value == fence.character).count();
    length >= fence.length && rest[length..].trim().is_empty()
}

/// Mark each line with whether it belongs to a code block, and report a fence
/// still open at the end of the text.
fn scan_markdown(markdown: &str) -> (Vec<(String, bool)>, Option<Fence>) {
    let mut scanned = Vec::new();
    let mut fence: Option<Fence> = None;
    let mut indented = false;
    for line in markdown.split('\n') {
        if let Some(open) = fence {
            scanned.push((line.to_string(), true));
            if closes_fence(line, &open) {
                fence = None;
            }
            continue;
        }
        if let Some(opening) = opening_fence(line) {
            fence = Some(opening);
            indented = false;
            scanned.push((line.to_string(), true));
            continue;
        }
        if line.starts_with("    ") || line.starts_with('\t') {
            indented = true;
            scanned.push((line.to_string(), true));
            continue;
        }
        scanned.push((line.to_string(), indented && line.trim().is_empty()));
        if !line.trim().is_empty() {
            indented = false;
        }
    }
    (scanned, fence)
}

fn close_unfinished_fence(markdown: &str) -> String {
    let (_, open) = scan_markdown(markdown);
    match open {
        None => markdown.to_string(),
        Some(fence) => format!(
            "{}\n{}",
            markdown.trim_end_matches('\n'),
            fence.character.to_string().repeat(fence.length)
        ),
    }
}

/// Authored commentary must not close the generated `<details>` wrapper; fenced
/// and indented code keeps its exact text.
fn escape_wrapper_tags_outside_fences(markdown: &str) -> String {
    let (lines, _) = scan_markdown(markdown);
    lines
        .iter()
        .map(|(line, code)| if *code { line.clone() } else { escape_wrapper_tags(line) })
        .collect::<Vec<_>>()
        .join("\n")
}

fn escape_wrapper_tags(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut rest = text;
    while let Some(index) = rest.find('<') {
        out.push_str(&rest[..index]);
        let tail = &rest[index + 1..];
        let after_slash = tail.strip_prefix('/').unwrap_or(tail);
        let lowered = after_slash.to_ascii_lowercase();
        let tag = if lowered.starts_with("details") {
            Some(7)
        } else if lowered.starts_with("summary") {
            Some(7)
        } else {
            None
        };
        let matches = tag.is_some_and(|length| {
            after_slash[length..]
                .chars()
                .next()
                .map_or(true, |next| next == '/' || next == '>' || next.is_whitespace())
        });
        if matches {
            out.push_str("&lt;");
        } else {
            out.push('<');
        }
        rest = tail;
    }
    out.push_str(rest);
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn user(text: &str) -> Value {
        json!({"role": "user", "content": text})
    }

    fn assistant(text: &str) -> Value {
        json!({"role": "assistant", "content": text})
    }

    fn assistant_tools(text: &str, calls: &[(&str, &str, &str)]) -> Value {
        let calls: Vec<Value> = calls
            .iter()
            .map(|(id, name, arguments)| {
                json!({
                    "id": id,
                    "type": "function",
                    "function": {"name": name, "arguments": arguments}
                })
            })
            .collect();
        json!({"role": "assistant", "content": text, "tool_calls": calls})
    }

    fn tool(id: &str, text: &str) -> Value {
        json!({"role": "tool", "tool_call_id": id, "content": text})
    }

    #[test]
    fn renders_title_question_and_answer() {
        let out = format("Greeting", &[user("Question"), assistant("Answer")], None);
        assert_eq!(out, "# Greeting\n\n> Question\n\nAnswer\n");
    }

    #[test]
    fn blank_title_and_empty_log() {
        assert_eq!(
            format("   ", &[user("Question")], None),
            "# Untitled Session\n\n> Question\n"
        );
        assert_eq!(format("One\nTwo", &[], None), "# One Two\n");
        assert_eq!(format("", &[], None), "# Untitled Session\n");
    }

    #[test]
    fn emits_fenced_source_path_and_grows_the_fence() {
        let path = "/tmp/Session files/```\nsecond";
        let expected = [
            "# Source path",
            "",
            "Session file:",
            "",
            "````text",
            path,
            "````",
            "",
            "> Question",
            "",
            "Answer",
            "",
        ]
        .join("\n");
        assert_eq!(
            format("Source path", &[user("Question"), assistant("Answer")], Some(path)),
            expected
        );
        assert_eq!(
            format("Source path", &[user("Question"), assistant("Answer")], Some("")),
            "# Source path\n\n> Question\n\nAnswer\n"
        );
    }

    #[test]
    fn folds_commentary_and_tools_into_details() {
        let out = format(
            "Turn layout",
            &[
                user("Please inspect"),
                assistant_tools("I will inspect.", &[("call-1", "bash", "{\"command\":\"echo hi\"}")]),
                tool("call-1", "hi\n"),
                assistant("Done."),
            ],
            None,
        );
        assert_eq!(
            out,
            [
                "# Turn layout",
                "",
                "> Please inspect",
                "",
                "<details><summary>2 previous messages</summary>",
                "",
                "**Assistant**",
                "",
                "I will inspect.",
                "",
                "**Tool: `bash`**",
                "",
                "```json",
                "{",
                "  \"command\": \"echo hi\"",
                "}",
                "```",
                "",
                "**Result**",
                "",
                "```",
                "hi",
                "```",
                "",
                "</details>",
                "",
                "Done.",
                "",
            ]
            .join("\n")
        );
    }

    #[test]
    fn skips_blank_assistant_sections() {
        let out = format(
            "Whitespace",
            &[user("Question"), assistant("   \n\t"), assistant("Answer")],
            None,
        );
        assert_eq!(out, "# Whitespace\n\n> Question\n\nAnswer\n");
    }

    #[test]
    fn keeps_indented_code_verbatim() {
        let out = format(
            "Indented code",
            &[
                user("Show code"),
                assistant("    <details>\n    <summary>literal code</summary>"),
                assistant("\tif (ready) {\n\t  run()\n\t}"),
            ],
            None,
        );
        assert!(out.contains("**Assistant**\n\n    <details>\n    <summary>literal code</summary>"));
        assert!(out.contains("\tif (ready) {\n\t  run()\n\t}"));
        assert!(!out.contains("&lt;details>"));
        assert!(out.ends_with("\t}\n"));
    }

    #[test]
    fn closes_unfinished_commentary_fences() {
        let backtick = format(
            "Backtick fence",
            &[
                user("Question"),
                assistant("Before\n\n```ts\nconst x = 1"),
                assistant("After backtick"),
            ],
            None,
        );
        assert!(backtick.contains("const x = 1\n```\n\n</details>\n\nAfter backtick"));

        let tilde = format(
            "Tilde fence",
            &[user("Question"), assistant("~~~js\nconst y = 2"), assistant("After tilde")],
            None,
        );
        assert!(tilde.contains("const y = 2\n~~~\n\n</details>\n\nAfter tilde"));

        let longer = format(
            "Longer fence",
            &[user("Question"), assistant("````md\nlonger fence"), assistant("After longer")],
            None,
        );
        assert!(longer.contains("longer fence\n````\n\n</details>\n\nAfter longer"));
    }

    #[test]
    fn ignores_invalid_backtick_info_string() {
        let out = format(
            "Invalid fence",
            &[
                user("Question"),
                assistant("```bad`info\nstill prose"),
                assistant("After invalid"),
            ],
            None,
        );
        assert!(out.contains("```bad`info\nstill prose"));
        assert_eq!(out.matches("```").count(), 1);
        assert!(out.contains("still prose\n\n</details>\n\nAfter invalid"));
    }

    #[test]
    fn closes_unfinished_final_fence_between_turns() {
        let out = format(
            "Final fence",
            &[
                user("First question"),
                assistant("```sh\necho hi"),
                user("Second question"),
            ],
            None,
        );
        assert!(out.contains("echo hi\n```\n\n> Second question"));
        assert!(out.find("echo hi").unwrap() < out.find("> Second question").unwrap());
    }

    #[test]
    fn trims_blank_edges_but_keeps_indented_blank_lines() {
        let out = format(
            "Edge blanks",
            &[user("Question"), assistant("\n    first\n\n    second\n\n")],
            None,
        );
        assert_eq!(out, "# Edge blanks\n\n> Question\n\n    first\n\n    second\n");
    }

    #[test]
    fn escapes_wrapper_tags_and_grows_tool_fences() {
        let out = format(
            "Escaping",
            &[
                user("Run it"),
                assistant("Before\n\n</details>\n\n```md\n</details>\n```\n\n```bad`info"),
                assistant_tools("", &[("call-1", "</summary>", "{\"value\":\"````\"}")]),
                tool("call-1", "`````\n</details>"),
                assistant("Finished"),
            ],
            None,
        );
        assert!(out.contains("&lt;/details>"));
        assert!(out.contains("```md\n</details>\n```"));
        assert!(out.contains("`````json"));
        assert!(out.contains("``````"));
        assert!(out.contains("**Tool: `&lt;/summary>`**"));
        assert!(out.ends_with("</details>\n\nFinished\n"));
    }

    #[test]
    fn labels_attachments_and_drops_reasoning() {
        let messages = [
            json!({"role": "user", "content": [
                {"type": "text", "text": "See the attachments."},
                {"type": "image", "attachment": {
                    "mediaType": "image/png", "bytes": 123, "width": 640, "height": 480,
                    "name": "diagram.png"
                }},
                {"type": "file", "attachment": {"name": "notes.txt", "bytes": 42}}
            ]}),
            json!({"role": "assistant", "content": "Visible answer"}),
        ];
        let out = format("Hidden input", &messages, None);
        assert!(out.contains("> See the attachments."));
        assert!(out.contains("> [Image: diagram.png (640×480, 123 bytes)]"));
        assert!(out.contains("> [File: notes.txt (42 bytes)]"));
        assert!(out.contains("Visible answer"));
    }

    #[test]
    fn renders_tool_without_result_and_empty_output() {
        let out = format(
            "Incomplete",
            &[
                user("Run the tool"),
                assistant_tools("", &[("call-1", "bash", "{}"), ("call-2", "bash", "not-json")]),
                tool("call-2", ""),
                assistant("Done"),
            ],
            None,
        );
        assert!(out.contains("(no result recorded)"));
        assert!(out.contains("(no output)"));
        assert!(out.contains("not-json"));
        assert!(out.ends_with("Done\n"));
    }

    #[test]
    fn renders_orphan_tool_result_as_unknown() {
        let out = format(
            "Orphan",
            &[user("Question"), tool("missing-call", "orphan output"), assistant("Answer")],
            None,
        );
        assert!(out.contains("**Tool: `unknown`**"));
        assert!(out.contains("orphan output"));
        assert!(out.contains("<details><summary>1 previous message</summary>"));
    }

    #[test]
    fn keeps_chronology_across_turns() {
        let out = format(
            "Chronology",
            &[
                user("Original question"),
                assistant("Original working note"),
                assistant_tools("", &[("call-1", "read", "{\"file_path\":\"a.md\"}")]),
                tool("call-1", "alpha"),
                assistant("Original answer"),
                user("Follow-up question"),
                assistant("Second answer"),
            ],
            None,
        );
        assert!(out.find("Original answer").unwrap() < out.find("Second answer").unwrap());
        assert_eq!(out.matches("Original answer").count(), 1);
        assert!(out.ends_with("\n"));
        assert!(!out.ends_with("\n\n"));
    }
}
