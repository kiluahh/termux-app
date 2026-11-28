//! Replay-aware context compaction.
//!
//! The policy, the checkpoint framing and the summarization directive are
//! `@deepseek-ai/dsh-compaction-basic`'s: pressure is measured against the
//! model's context window, a recent tail is kept verbatim, and the older span
//! is replaced by one framed checkpoint message. The log keeps every original
//! message, so replay stays exact and only the model surface shrinks.

use crate::config::Config;
use serde_json::{json, Value};

/// Tags wrapping the structured summary inside the checkpoint message.
const SUMMARY_OPEN_TAG: &str = "<compacted-summary>";
const SUMMARY_CLOSE_TAG: &str = "</compacted-summary>";

/// Framing that makes the replacement user message established context.
const CHECKPOINT_PREAMBLE: &str = "This is an automatically generated checkpoint condensing an earlier span of the conversation to free up context. Treat the captured context as established background and build on it without restating it. Continue the task directly from the messages that follow, without acknowledging this checkpoint.";

/// The summarization directive, sent as the final user message after the
/// replayed conversation so the call reuses the conversation's own prefix.
const COMPACTION_INSTRUCTION: &str = "You are now acting as a compaction engine for this AI coding assistant. Condense the conversation ABOVE into a structured checkpoint that lets another model resume the work with no loss of essential context.

Output EXACTLY the Markdown structure below: keep every section, in order. Use terse bullets, not prose paragraphs. Write \"(none)\" for an empty section — never drop a section.

## Primary Request and Intent
- [the user's original and evolving goals; quote verbatim where the exact wording matters]

## Key Technical Concepts
- [technologies, frameworks, patterns, and conventions in play]

## Files and Code
- [exact path: why it matters, key changes or snippets]

## Errors and Fixes
- [error: how it was resolved, plus any related user feedback]

## Pending Jobs
- [explicitly requested work not yet completed]

## Current Work
- [precisely what was in progress at this checkpoint]

## Next Step
- [the single next action, directly in line with the most recent request, or \"(none)\"]

## Critical Context
- [decisions and their rationale, constraints, user preferences, open questions, data needed to continue]

Rules:
- Write concise English engineering prose. Preserve exact file paths, commands, error strings, identifiers, numeric values, function signatures, and syntax fragments.
- Capture user feedback and explicit instructions faithfully, especially corrections.
- Do NOT mention this summarization request or that the context was compacted.
- Output only the checkpoint text: do not call any tool or take any other action.
- If the conversation already contains a <compacted-summary> block, it is a PRIOR checkpoint. Do not copy it forward verbatim: preserve still-true facts, drop stale ones, and merge newer information into a single consolidated summary under the same structure.";

/// The message that replaces a compacted span.
pub fn checkpoint_message(summary: &str) -> String {
    format!("{CHECKPOINT_PREAMBLE}\n\n{SUMMARY_OPEN_TAG}\n{}\n{SUMMARY_CLOSE_TAG}", summary.trim())
}

/// Approximate the provider's token count for one serialized value.
///
/// `bytes / 4` is the same estimator Codex uses (`approx_token_count`); it
/// over-counts Latin prose slightly and under-counts CJK, which the ratio and
/// headroom in [`Spec`] absorb.
pub fn estimate_tokens(value: &Value) -> usize {
    let text = match value {
        Value::String(text) => text.len(),
        other => serde_json::to_string(other).map(|text| text.len()).unwrap_or(0),
    };
    text.div_ceil(4)
}

/// Approximate the provider's token count for a whole message list.
pub fn estimate_messages(messages: &[Value]) -> usize {
    messages.iter().map(estimate_tokens).sum()
}

/// Pressure and retention for one routed model.
#[derive(Debug, Clone, Copy)]
pub struct Spec {
    /// Total prompt tokens that make compaction mandatory.
    pub threshold_tokens: usize,
    /// Recent tail kept verbatim.
    pub retain_tokens: usize,
}

/// Resolve the threshold and retained tail from the context window.
///
/// `threshold = min(window * ratio, window - reserved output - headroom)`,
/// where the headroom is the retained tail: the summary plus the verbatim tail
/// must still fit the window the request will be sent to.
pub fn spec(cfg: &Config) -> Spec {
    let window = cfg.context_window as f64;
    let headroom = window * cfg.compact_retain_ratio;
    // A reservation larger than the window itself would leave no message
    // budget at all; DSH rejects that configuration, so clamp it instead of
    // inventing a threshold that the static prompt already exceeds.
    let reserved = (cfg.max_output_tokens as f64).min(window * 0.25);
    let budget = (window - reserved - headroom).max(window * 0.1);
    let threshold = (window * cfg.compact_threshold_ratio).min(budget);
    Spec {
        threshold_tokens: threshold.max(1.0) as usize,
        retain_tokens: headroom.max(1.0) as usize,
    }
}

/// The inclusive message range to summarize, or `None` when nothing is safe.
///
/// The tail is accumulated newest-first until it reaches the retention budget,
/// then moved back to a position where no assistant tool call is separated
/// from its result.
pub fn select_range(messages: &[Value], retain_tokens: usize) -> Option<(usize, usize)> {
    if messages.len() < 2 {
        return None;
    }
    let mut accumulated = 0usize;
    let mut keep_from = messages.len();
    for index in (0..messages.len()).rev() {
        accumulated += estimate_tokens(&messages[index]);
        keep_from = index;
        if accumulated >= retain_tokens {
            break;
        }
    }
    while keep_from > 0 {
        let role = messages[keep_from].get("role").and_then(Value::as_str).unwrap_or("");
        // A result must stay with the call that produced it.
        if role != "tool" {
            break;
        }
        keep_from -= 1;
    }
    if keep_from == 0 || keep_from >= messages.len() {
        return None;
    }
    Some((0, keep_from - 1))
}

/// Whether the surface is under enough pressure to compact.
pub fn needed(spec: Spec, used_tokens: usize) -> bool {
    used_tokens >= spec.threshold_tokens
}

/// The summarization request body: the compacted span, then the directive.
pub fn summarization_messages(system: &str, span: &[Value]) -> Vec<Value> {
    let mut messages = Vec::with_capacity(span.len() + 2);
    messages.push(json!({"role": "system", "content": system}));
    messages.extend(span.iter().cloned());
    messages.push(json!({"role": "user", "content": COMPACTION_INSTRUCTION}));
    messages
}

#[cfg(test)]
mod tests {
    use super::*;

    fn user(text: &str) -> Value {
        json!({"role": "user", "content": text})
    }

    #[test]
    fn keeps_a_recent_tail_and_summarizes_the_head() {
        let messages = vec![user("a"), user("b"), user("c"), user("d")];
        // A tiny budget keeps only the newest message.
        let (start, end) = select_range(&messages, 1).unwrap();
        assert_eq!((start, end), (0, 2));
    }

    #[test]
    fn keeps_a_call_and_its_result_together() {
        // The newest message is the result, so the tail must reach back past it
        // to the assistant call instead of orphaning the result.
        let messages = vec![
            user("old"),
            json!({"role": "assistant", "content": "", "tool_calls": [{"id": "1"}]}),
            json!({"role": "tool", "tool_call_id": "1", "content": "x"}),
        ];
        let (_, end) = select_range(&messages, 1).unwrap();
        assert_eq!(end, 0);
        assert_eq!(messages[end + 1].get("role").and_then(Value::as_str), Some("assistant"));
    }

    #[test]
    fn refuses_to_compact_a_single_message() {
        assert!(select_range(&[user("only")], 1).is_none());
    }

    #[test]
    fn threshold_leaves_room_for_the_summary_and_the_tail() {
        let mut cfg = Config::for_tests();
        cfg.context_window = 100_000;
        cfg.max_output_tokens = 8_000;
        let spec = spec(&cfg);
        assert!(spec.threshold_tokens < cfg.context_window - cfg.max_output_tokens);
        assert!(spec.retain_tokens > 0);
    }

    #[test]
    fn checkpoint_framing_wraps_the_summary() {
        let text = checkpoint_message("## Primary Request\n- build");
        assert!(text.starts_with(CHECKPOINT_PREAMBLE));
        assert!(text.contains(SUMMARY_OPEN_TAG) && text.ends_with(SUMMARY_CLOSE_TAG));
    }
}
