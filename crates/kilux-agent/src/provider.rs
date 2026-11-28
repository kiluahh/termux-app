//! Streaming clients for the provider protocols the registry can route.
//!
//! The kernel's transcript is OpenAI-shaped (`assistant.tool_calls` and `tool`
//! messages); each protocol module converts it at the edge and folds its own
//! stream frames back into [`StreamResult`].

use anyhow::{anyhow, bail, Context, Result};
use futures_util::StreamExt;
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::time::Duration;

use crate::providers::{Backoff, Protocol, Resolved, RetryPolicy};

/// One tool call requested by the model, with fully accumulated arguments.
#[derive(Debug, Clone, Default)]
pub struct ToolCall {
    pub id: String,
    pub name: String,
    pub arguments: String,
}

/// Everything a completed stream produced.
#[derive(Debug, Default)]
pub struct StreamResult {
    pub content: String,
    /// Chain-of-thought text (`delta.reasoning_content`) the provider streamed.
    pub reasoning: String,
    pub tool_calls: Vec<ToolCall>,
    pub finish_reason: Option<String>,
    /// Provider-reported prompt tokens for this request, when it sent usage.
    pub prompt_tokens: Option<usize>,
    /// Prompt tokens served from the provider's cache (`prompt_cache_hit_tokens`).
    pub cache_hit_tokens: usize,
}

/// Receives assistant text deltas as they arrive.
pub type DeltaSink<'a> = &'a mut (dyn FnMut(&str) + Send);

/// Receives reasoning (`delta.reasoning_content`) deltas as they arrive.
pub type ReasoningSink<'a> = &'a mut (dyn FnMut(&str) + Send);

/// One model a provider's listing endpoint returned.
#[derive(Debug, Clone)]
pub struct ListedModel {
    pub id: String,
    pub name: String,
    pub description: String,
}

/// Minimal chat client bound to one provider route.
pub struct Provider {
    client: reqwest::Client,
    /// Route id (`deepseek`, a declared `local`, …); selects protocol quirks.
    provider_id: std::sync::RwLock<String>,
    protocol: std::sync::RwLock<Protocol>,
    /// Endpoint root the settings screen can repoint at runtime.
    base_url: std::sync::RwLock<String>,
    model: std::sync::RwLock<String>,
    /// `reasoning_effort` forwarded to the provider when set.
    reasoning: std::sync::RwLock<Option<String>>,
    /// Bearer credential the settings screen can replace at runtime.
    api_key: std::sync::RwLock<String>,
    /// Output-token ceiling sent as `max_tokens` to protocols that require it.
    max_tokens: std::sync::RwLock<usize>,
    retry_policy: std::sync::RwLock<RetryPolicy>,
    /// Echo assistant text deltas to stdout as they arrive.
    pub verbose: bool,
}

impl Provider {
    pub fn new(base_url: impl Into<String>, model: impl Into<String>, api_key: impl Into<String>) -> Self {
        Self::with_protocol(Protocol::OpenAiCompletions, String::new(), base_url, model, api_key)
    }

    /// Build the client for one fully resolved route.
    pub fn from_route(route: &Resolved, max_tokens: usize) -> Self {
        let provider = Provider::with_protocol(
            route.protocol,
            route.provider.clone(),
            route.base_url.clone(),
            route.model.clone(),
            route.api_key.clone(),
        );
        *provider.retry_policy.write().unwrap() = route.retry_policy.clone();
        *provider.max_tokens.write().unwrap() = max_tokens.max(1);
        provider.set_reasoning(Some(route.effort.as_str()));
        provider
    }

    fn with_protocol(
        protocol: Protocol,
        provider_id: String,
        base_url: impl Into<String>,
        model: impl Into<String>,
        api_key: impl Into<String>,
    ) -> Self {
        let client = reqwest::Client::builder()
            .user_agent("kilux-agent/0.1")
            .read_timeout(Duration::from_secs(300))
            .build()
            .expect("build http client");
        Provider {
            client,
            provider_id: std::sync::RwLock::new(provider_id),
            protocol: std::sync::RwLock::new(protocol),
            base_url: std::sync::RwLock::new(base_url.into().trim_end_matches('/').to_string()),
            model: std::sync::RwLock::new(model.into()),
            reasoning: std::sync::RwLock::new(None),
            api_key: std::sync::RwLock::new(api_key.into()),
            max_tokens: std::sync::RwLock::new(8_192),
            retry_policy: std::sync::RwLock::new(RetryPolicy::default()),
            verbose: true,
        }
    }

    /// Switch the model for subsequent requests.
    pub fn set_model(&self, model: &str) {
        *self.model.write().unwrap() = model.to_string();
    }

    pub fn model(&self) -> String {
        self.model.read().unwrap().clone()
    }

    pub fn protocol(&self) -> Protocol {
        *self.protocol.read().unwrap()
    }

    pub fn set_protocol(&self, protocol: Protocol) {
        *self.protocol.write().unwrap() = protocol;
    }

    pub fn provider_id(&self) -> String {
        self.provider_id.read().unwrap().clone()
    }

    /// Set or clear `reasoning_effort`.
    pub fn set_reasoning(&self, reasoning: Option<&str>) {
        *self.reasoning.write().unwrap() = reasoning.map(str::to_string);
    }

    pub fn reasoning(&self) -> Option<String> {
        self.reasoning.read().unwrap().clone()
    }

    /// Repoint the provider at another endpoint.
    pub fn set_base_url(&self, base_url: &str) {
        *self.base_url.write().unwrap() = base_url.trim_end_matches('/').to_string();
    }

    pub fn base_url(&self) -> String {
        self.base_url.read().unwrap().clone()
    }

    /// Replace the bearer credential; an empty string clears it.
    pub fn set_api_key(&self, api_key: &str) {
        *self.api_key.write().unwrap() = api_key.trim().to_string();
    }

    pub fn set_retry_policy(&self, policy: RetryPolicy) {
        *self.retry_policy.write().unwrap() = policy;
    }

    /// Whether a credential is stored, without disclosing it.
    pub fn api_key_configured(&self) -> bool {
        !self.api_key.read().unwrap().is_empty()
    }

    fn api_key_value(&self) -> String {
        self.api_key.read().unwrap().clone()
    }

    fn max_tokens_value(&self) -> usize {
        *self.max_tokens.read().unwrap()
    }

    fn retry_policy_value(&self) -> RetryPolicy {
        self.retry_policy.read().unwrap().clone()
    }

    /// Stream one request, retrying per the route's policy while nothing has
    /// been shown to the user yet. A partial answer is never replayed: the
    /// transcript would show it twice.
    pub async fn stream(
        &self,
        messages: &[Value],
        tools: &[Value],
        on_delta: DeltaSink<'_>,
        on_reasoning: ReasoningSink<'_>,
    ) -> Result<StreamResult> {
        let mut attempt = 0u32;
        loop {
            let emitted = std::sync::atomic::AtomicBool::new(false);
            let mut delta = |text: &str| {
                emitted.store(true, std::sync::atomic::Ordering::Relaxed);
                on_delta(text);
            };
            let mut reasoning = |text: &str| {
                emitted.store(true, std::sync::atomic::Ordering::Relaxed);
                on_reasoning(text);
            };
            let result = self.stream_once(messages, tools, &mut delta, &mut reasoning).await;
            match result {
                Ok(result) => return Ok(result),
                Err(err) => {
                    let policy = self.retry_policy_value();
                    let code = error_code(&err);
                    if emitted.load(std::sync::atomic::Ordering::Relaxed) || !policy.retries(code, attempt) {
                        return Err(err);
                    }
                    attempt += 1;
                    let delay = retry_delay(policy.backoff(), attempt);
                    tokio::time::sleep(delay).await;
                }
            }
        }
    }

    async fn stream_once(
        &self,
        messages: &[Value],
        tools: &[Value],
        on_delta: DeltaSink<'_>,
        on_reasoning: ReasoningSink<'_>,
    ) -> Result<StreamResult> {
        match self.protocol() {
            Protocol::OpenAiCompletions => {
                self.stream_openai(messages, tools, on_delta, on_reasoning).await
            }
            Protocol::AnthropicMessages => {
                self.stream_anthropic(messages, tools, on_delta, on_reasoning).await
            }
            Protocol::OpenAiResponses => {
                self.stream_responses(messages, tools, on_delta, on_reasoning).await
            }
            Protocol::GoogleGenerativeAi => {
                self.stream_gemini(messages, tools, on_delta, on_reasoning).await
            }
        }
    }

    // ── OpenAI Chat Completions ──────────────────────────────────────────

    async fn stream_openai(
        &self,
        messages: &[Value],
        tools: &[Value],
        on_delta: DeltaSink<'_>,
        on_reasoning: ReasoningSink<'_>,
    ) -> Result<StreamResult> {
        let base_url = self.base_url();
        let url = format!("{base_url}/chat/completions");
        let mut body = json!({
            "model": self.model(),
            "messages": openai_messages(messages),
            "stream": true,
            "stream_options": {"include_usage": true},
        });
        if !tools.is_empty() {
            body["tools"] = Value::Array(tools.to_vec());
            body["tool_choice"] = json!("auto");
        }
        if let Some(reasoning) = self.reasoning() {
            body["reasoning_effort"] = json!(reasoning);
        }

        let api_key = self.api_key_value();
        let mut request = self.client.post(&url);
        if !api_key.is_empty() {
            request = request.bearer_auth(&api_key);
        }
        let response = request
            .json(&body)
            .send()
            .await
            .with_context(|| format!("POST {url}"))?;

        let status = response.status();
        if !status.is_success() {
            let text = response.text().await.unwrap_or_default();
            bail!("provider returned {status}: {}", text.chars().take(800).collect::<String>());
        }

        let mut stream = response.bytes_stream();
        let mut buf = String::new();
        let mut out = StreamResult::default();
        let mut calls: BTreeMap<usize, ToolCall> = BTreeMap::new();

        while let Some(chunk) = stream.next().await {
            let chunk = chunk.context("read sse chunk")?;
            buf.push_str(&String::from_utf8_lossy(&chunk));
            while let Some(pos) = buf.find('\n') {
                let line: String = buf.drain(..pos + 1).collect();
                let line = line.trim_end_matches(['\r', '\n']);
                let Some(data) = line.strip_prefix("data:") else { continue };
                let data = data.trim();
                if data.is_empty() || data == "[DONE]" {
                    continue;
                }
                let frame: Value = match serde_json::from_str(data) {
                    Ok(value) => value,
                    Err(_) => continue,
                };
                self.fold_openai_frame(&frame, &mut out, &mut calls, on_delta, on_reasoning)?;
            }
        }

        out.tool_calls = calls.into_values().collect();
        if out.finish_reason.is_none() && out.tool_calls.is_empty() && out.content.is_empty() {
            return Err(anyhow!("empty stream (check model, key and network)"));
        }
        Ok(out)
    }

    fn fold_openai_frame(
        &self,
        frame: &Value,
        out: &mut StreamResult,
        calls: &mut BTreeMap<usize, ToolCall>,
        on_delta: DeltaSink<'_>,
        on_reasoning: ReasoningSink<'_>,
    ) -> Result<()> {
        if let Some(err) = frame.get("error") {
            bail!("provider error: {err}");
        }
        if let Some(usage) = frame.get("usage").filter(|usage| !usage.is_null()) {
            if let Some(prompt) = usage.get("prompt_tokens").and_then(Value::as_u64) {
                out.prompt_tokens = Some(prompt as usize);
            }
            if let Some(hit) = usage.get("prompt_cache_hit_tokens").and_then(Value::as_u64) {
                out.cache_hit_tokens = hit as usize;
            }
        }
        let Some(choice) = frame.get("choices").and_then(|choices| choices.get(0)) else {
            return Ok(());
        };
        if let Some(reason) = choice.get("finish_reason").and_then(Value::as_str) {
            out.finish_reason = Some(reason.to_string());
        }
        let Some(delta) = choice.get("delta") else { return Ok(()) };

        for key in ["reasoning_content", "reasoning"] {
            if let Some(text) = delta.get(key).and_then(Value::as_str) {
                if text.is_empty() {
                    continue;
                }
                out.reasoning.push_str(text);
                on_reasoning(text);
            }
        }
        if let Some(text) = delta.get("content").and_then(Value::as_str) {
            out.content.push_str(text);
            on_delta(text);
            if self.verbose {
                print!("{text}");
                use std::io::Write;
                let _ = std::io::stdout().flush();
            }
        }
        if let Some(list) = delta.get("tool_calls").and_then(Value::as_array) {
            for item in list {
                let index = item.get("index").and_then(Value::as_u64).unwrap_or(0) as usize;
                let entry = calls.entry(index).or_default();
                if let Some(id) = item.get("id").and_then(Value::as_str) {
                    entry.id = id.to_string();
                }
                if let Some(function) = item.get("function") {
                    if let Some(name) = function.get("name").and_then(Value::as_str) {
                        entry.name.push_str(name);
                    }
                    if let Some(args) = function.get("arguments").and_then(Value::as_str) {
                        entry.arguments.push_str(args);
                    }
                }
            }
        }
        Ok(())
    }

    // ── OpenAI Responses ─────────────────────────────────────────────────

    async fn stream_responses(
        &self,
        messages: &[Value],
        tools: &[Value],
        on_delta: DeltaSink<'_>,
        on_reasoning: ReasoningSink<'_>,
    ) -> Result<StreamResult> {
        let base_url = self.base_url();
        let url = format!("{base_url}/responses");
        let (instructions, input) = responses_input(messages);
        let mut body = json!({
            "model": self.model(),
            "input": input,
            "stream": true,
            "store": false,
            "max_output_tokens": self.max_tokens_value(),
        });
        if let Some(instructions) = instructions {
            body["instructions"] = json!(instructions);
        }
        if !tools.is_empty() {
            body["tools"] = Value::Array(tools.iter().map(responses_tool).collect());
        }
        if let Some(effort) = self.reasoning() {
            if effort != "off" {
                body["reasoning"] = json!({"effort": effort});
            }
        }

        let api_key = self.api_key_value();
        let mut request = self.client.post(&url);
        if !api_key.is_empty() {
            request = request.bearer_auth(&api_key);
        }
        let response = request
            .json(&body)
            .send()
            .await
            .with_context(|| format!("POST {url}"))?;
        let status = response.status();
        if !status.is_success() {
            let text = response.text().await.unwrap_or_default();
            bail!("provider returned {status}: {}", text.chars().take(800).collect::<String>());
        }

        let mut stream = response.bytes_stream();
        let mut buf = String::new();
        let mut out = StreamResult::default();
        // Keyed by the output item id (`fc_...`), which deltas address.
        let mut calls: BTreeMap<String, ToolCall> = BTreeMap::new();
        while let Some(chunk) = stream.next().await {
            let chunk = chunk.context("read sse chunk")?;
            buf.push_str(&String::from_utf8_lossy(&chunk));
            while let Some(pos) = buf.find('\n') {
                let line: String = buf.drain(..pos + 1).collect();
                let line = line.trim_end_matches(['\r', '\n']);
                let Some(data) = line.strip_prefix("data:") else { continue };
                let data = data.trim();
                if data.is_empty() || data == "[DONE]" {
                    continue;
                }
                let frame: Value = match serde_json::from_str(data) {
                    Ok(value) => value,
                    Err(_) => continue,
                };
                fold_responses_frame(&frame, &mut out, &mut calls, on_delta, on_reasoning)?;
            }
        }
        out.tool_calls = calls.into_values().collect();
        if !out.tool_calls.is_empty() {
            out.finish_reason = Some("tool_calls".into());
        }
        if out.finish_reason.is_none() && out.tool_calls.is_empty() && out.content.is_empty() {
            return Err(anyhow!("empty stream (check model, key and network)"));
        }
        Ok(out)
    }

    // ── Google Gemini ────────────────────────────────────────────────────

    async fn stream_gemini(
        &self,
        messages: &[Value],
        tools: &[Value],
        on_delta: DeltaSink<'_>,
        on_reasoning: ReasoningSink<'_>,
    ) -> Result<StreamResult> {
        let base_url = self.base_url();
        let model = self.model();
        let url = format!(
            "{base_url}/models/{model}:streamGenerateContent?alt=sse"
        );
        let body = gemini_body(&model, messages, tools, self.max_tokens_value(), self.reasoning().as_deref())?;
        let api_key = self.api_key_value();
        let mut request = self.client.post(&url).header("content-type", "application/json");
        if !api_key.is_empty() {
            request = request.header("x-goog-api-key", &api_key);
        }
        let response = request
            .json(&body)
            .send()
            .await
            .with_context(|| format!("POST {url}"))?;
        let status = response.status();
        if !status.is_success() {
            let text = response.text().await.unwrap_or_default();
            bail!("provider returned {status}: {}", text.chars().take(800).collect::<String>());
        }

        let mut stream = response.bytes_stream();
        let mut buf = String::new();
        let mut out = StreamResult::default();
        let mut call_index = 0usize;
        while let Some(chunk) = stream.next().await {
            let chunk = chunk.context("read sse chunk")?;
            buf.push_str(&String::from_utf8_lossy(&chunk));
            while let Some(pos) = buf.find('\n') {
                let line: String = buf.drain(..pos + 1).collect();
                let line = line.trim_end_matches(['\r', '\n']);
                let Some(data) = line.strip_prefix("data:") else { continue };
                let data = data.trim();
                if data.is_empty() || data == "[DONE]" {
                    continue;
                }
                let frame: Value = match serde_json::from_str(data) {
                    Ok(value) => value,
                    Err(_) => continue,
                };
                fold_gemini_frame(&frame, &mut out, &mut call_index, on_delta, on_reasoning)?;
            }
        }
        if !out.tool_calls.is_empty() {
            out.finish_reason = Some("tool_calls".into());
        }
        if out.finish_reason.is_none() && out.tool_calls.is_empty() && out.content.is_empty() {
            return Err(anyhow!("empty stream (check model, key and network)"));
        }
        Ok(out)
    }

    // ── Anthropic Messages ───────────────────────────────────────────────

    async fn stream_anthropic(
        &self,
        messages: &[Value],
        tools: &[Value],
        on_delta: DeltaSink<'_>,
        on_reasoning: ReasoningSink<'_>,
    ) -> Result<StreamResult> {
        let base_url = self.base_url();
        let url = format!("{base_url}/v1/messages");
        let (system, converted) = anthropic_messages(messages)?;
        let mut body = json!({
            "model": self.model(),
            "max_tokens": self.max_tokens_value(),
            "messages": converted,
            "stream": true,
        });
        if let Some(system) = system {
            body["system"] = json!(system);
        }
        if !tools.is_empty() {
            body["tools"] = Value::Array(tools.iter().map(anthropic_tool).collect());
        }
        apply_anthropic_thinking(&mut body, &self.provider_id(), &base_url, self.reasoning().as_deref());

        let api_key = self.api_key_value();
        let mut request = self
            .client
            .post(&url)
            .header("anthropic-version", "2023-06-01")
            .header("content-type", "application/json");
        if !api_key.is_empty() {
            request = request.header("x-api-key", &api_key).bearer_auth(&api_key);
        }
        let response = request
            .json(&body)
            .send()
            .await
            .with_context(|| format!("POST {url}"))?;

        let status = response.status();
        if !status.is_success() {
            let text = response.text().await.unwrap_or_default();
            bail!("provider returned {status}: {}", text.chars().take(800).collect::<String>());
        }

        let mut stream = response.bytes_stream();
        let mut buf = String::new();
        let mut out = StreamResult::default();
        let mut calls: BTreeMap<usize, ToolCall> = BTreeMap::new();
        // Partial `input_json_delta` text per content block, joined at stop.
        let mut partial: BTreeMap<usize, String> = BTreeMap::new();

        while let Some(chunk) = stream.next().await {
            let chunk = chunk.context("read sse chunk")?;
            buf.push_str(&String::from_utf8_lossy(&chunk));
            while let Some(pos) = buf.find('\n') {
                let line: String = buf.drain(..pos + 1).collect();
                let line = line.trim_end_matches(['\r', '\n']);
                let Some(data) = line.strip_prefix("data:") else { continue };
                let data = data.trim();
                if data.is_empty() {
                    continue;
                }
                let frame: Value = match serde_json::from_str(data) {
                    Ok(value) => value,
                    Err(_) => continue,
                };
                fold_anthropic_frame(&frame, &mut out, &mut calls, &mut partial, on_delta, on_reasoning)?;
            }
        }

        out.tool_calls = calls
            .into_values()
            .map(|mut call| {
                if call.arguments.trim().is_empty() {
                    call.arguments = "{}".into();
                }
                call
            })
            .collect();
        if out.finish_reason.is_none() && out.tool_calls.is_empty() && out.content.is_empty() {
            return Err(anyhow!("empty stream (check model, key and network)"));
        }
        Ok(out)
    }
}

/// OpenAI-compatible chat needs `content` as an array when a user message has
/// images; text-only messages keep the plain string so providers that predate
/// multimodal input still accept them.
fn openai_messages(messages: &[Value]) -> Vec<Value> {
    messages
        .iter()
        .map(|message| {
            let Some(images) = message.get("images").and_then(Value::as_array) else {
                return message.clone();
            };
            if images.is_empty() {
                return message.clone();
            }
            let text = message.get("content").and_then(Value::as_str).unwrap_or_default();
            let mut content: Vec<Value> = Vec::new();
            if !text.is_empty() {
                content.push(json!({"type": "text", "text": text}));
            }
            for image in images {
                let mime = image.get("mime").and_then(Value::as_str).unwrap_or("image/png");
                let data = image.get("data").and_then(Value::as_str).unwrap_or_default();
                content.push(json!({
                    "type": "image_url",
                    "image_url": {"url": format!("data:{mime};base64,{data}")},
                }));
            }
            let mut message = message.clone();
            message["content"] = Value::Array(content);
            if let Some(object) = message.as_object_mut() {
                object.remove("images");
            }
            message
        })
        .collect()
}

/// Build the Anthropic request transcript from OpenAI-shaped messages.
fn anthropic_messages(messages: &[Value]) -> Result<(Option<String>, Vec<Value>)> {
    let mut system: Vec<String> = Vec::new();
    let mut out: Vec<Value> = Vec::new();
    let mut pending_tools: Vec<Value> = Vec::new();

    let flush = |out: &mut Vec<Value>, pending: &mut Vec<Value>| {
        if pending.is_empty() {
            return;
        }
        let blocks = std::mem::take(pending);
        push_anthropic_message(out, "user", Value::Array(blocks));
    };

    for message in messages {
        let role = message.get("role").and_then(Value::as_str).unwrap_or("user");
        match role {
            "system" => {
                if let Some(text) = content_text(&message["content"]) {
                    if !text.trim().is_empty() {
                        system.push(text);
                    }
                }
            }
            "tool" => {
                let id = message.get("tool_call_id").and_then(Value::as_str).unwrap_or("");
                let text = content_text(&message["content"]).unwrap_or_default();
                pending_tools.push(json!({
                    "type": "tool_result",
                    "tool_use_id": id,
                    "content": text,
                }));
            }
            "assistant" => {
                flush(&mut out, &mut pending_tools);
                let mut blocks: Vec<Value> = Vec::new();
                if let Some(text) = message.get("content").and_then(Value::as_str) {
                    if !text.is_empty() {
                        blocks.push(json!({"type": "text", "text": text}));
                    }
                }
                if let Some(calls) = message.get("tool_calls").and_then(Value::as_array) {
                    for call in calls {
                        let id = call.get("id").and_then(Value::as_str).unwrap_or("");
                        let name = call
                            .get("function")
                            .and_then(|function| function.get("name"))
                            .and_then(Value::as_str)
                            .unwrap_or("");
                        let raw = call
                            .get("function")
                            .and_then(|function| function.get("arguments"))
                            .and_then(Value::as_str)
                            .unwrap_or("{}");
                        let input = serde_json::from_str::<Value>(raw).unwrap_or_else(|_| json!({}));
                        blocks.push(json!({
                            "type": "tool_use",
                            "id": id,
                            "name": name,
                            "input": input,
                        }));
                    }
                }
                if !blocks.is_empty() {
                    push_anthropic_message(&mut out, "assistant", Value::Array(blocks));
                }
            }
            _ => {
                flush(&mut out, &mut pending_tools);
                let mut blocks: Vec<Value> = Vec::new();
                if let Some(text) = message.get("content").and_then(Value::as_str) {
                    if !text.is_empty() {
                        blocks.push(json!({"type": "text", "text": text}));
                    }
                } else if let Some(content) = message.get("content").and_then(Value::as_array) {
                    blocks.extend(content.iter().cloned());
                }
                if let Some(images) = message.get("images").and_then(Value::as_array) {
                    for image in images {
                        let mime = image.get("mime").and_then(Value::as_str).unwrap_or("image/png");
                        let data = image.get("data").and_then(Value::as_str).unwrap_or_default();
                        blocks.push(json!({
                            "type": "image",
                            "source": {"type": "base64", "media_type": mime, "data": data},
                        }));
                    }
                }
                push_anthropic_message(&mut out, "user", Value::Array(blocks));
            }
        }
    }
    flush(&mut out, &mut pending_tools);
    if out.is_empty() {
        bail!("request has no messages");
    }
    Ok(((!system.is_empty()).then(|| system.join("\n\n")), out))
}

/// Append one message, folding a repeated role into the previous message
/// because Anthropic expects alternating turns.
fn push_anthropic_message(out: &mut Vec<Value>, role: &str, content: Value) {
    if let Some(last) = out.last_mut() {
        if last.get("role").and_then(Value::as_str) == Some(role) {
            let previous = last["content"].clone();
            let mut blocks = match previous {
                Value::Array(blocks) => blocks,
                Value::String(text) => vec![json!({"type": "text", "text": text})],
                _ => Vec::new(),
            };
            match content {
                Value::Array(mut next) => blocks.append(&mut next),
                Value::String(text) => blocks.push(json!({"type": "text", "text": text})),
                _ => {}
            }
            last["content"] = Value::Array(blocks);
            return;
        }
    }
    out.push(json!({"role": role, "content": content}));
}

fn content_text(content: &Value) -> Option<String> {
    match content {
        Value::String(text) => Some(text.clone()),
        Value::Array(blocks) => {
            let parts: Vec<String> = blocks
                .iter()
                .filter_map(|block| {
                    if block.get("type").and_then(Value::as_str) == Some("text") {
                        block.get("text").and_then(Value::as_str).map(str::to_string)
                    } else {
                        None
                    }
                })
                .collect();
            (!parts.is_empty()).then(|| parts.join("\n"))
        }
        _ => None,
    }
}

fn anthropic_tool(tool: &Value) -> Value {
    let function = tool.get("function").unwrap_or(tool);
    let name = function.get("name").and_then(Value::as_str).unwrap_or("");
    let description = function.get("description").and_then(Value::as_str).unwrap_or("");
    let schema = function
        .get("parameters")
        .cloned()
        .unwrap_or_else(|| json!({"type": "object", "properties": {}}));
    json!({"name": name, "description": description, "input_schema": schema})
}

/// DeepSeek's Messages endpoint takes `thinking` plus `output_config.effort`;
/// anthropic.com takes an enabled thinking budget.
fn apply_anthropic_thinking(body: &mut Value, provider_id: &str, base_url: &str, effort: Option<&str>) {
    let Some(effort) = effort else { return };
    let deepseek = provider_id == "deepseek" || base_url.contains("deepseek");
    if deepseek {
        if effort == "off" {
            body["thinking"] = json!({"type": "disabled"});
        } else {
            body["thinking"] = json!({"type": "enabled"});
            body["output_config"] = json!({"effort": effort});
        }
        return;
    }
    let budget = match effort {
        "off" => return,
        "low" => 2_048,
        "high" => 8_192,
        "max" => 16_384,
        _ => 8_192,
    };
    body["thinking"] = json!({"type": "enabled", "budget_tokens": budget});
}

fn fold_anthropic_frame(
    frame: &Value,
    out: &mut StreamResult,
    calls: &mut BTreeMap<usize, ToolCall>,
    partial: &mut BTreeMap<usize, String>,
    on_delta: DeltaSink<'_>,
    on_reasoning: ReasoningSink<'_>,
) -> Result<()> {
    let kind = frame.get("type").and_then(Value::as_str).unwrap_or("");
    match kind {
        "error" => {
            let message = frame
                .get("error")
                .and_then(|error| error.get("message"))
                .and_then(Value::as_str)
                .unwrap_or("anthropic stream error");
            bail!("provider error: {message}");
        }
        "message_start" => {
            if let Some(usage) = frame.get("message").and_then(|message| message.get("usage")) {
                let input = usage.get("input_tokens").and_then(Value::as_u64).unwrap_or(0) as usize;
                let read = usage.get("cache_read_input_tokens").and_then(Value::as_u64).unwrap_or(0) as usize;
                let created = usage.get("cache_creation_input_tokens").and_then(Value::as_u64).unwrap_or(0) as usize;
                if input + read + created > 0 {
                    out.prompt_tokens = Some(input + read + created);
                }
                out.cache_hit_tokens = read;
            }
        }
        "content_block_start" => {
            let index = frame.get("index").and_then(Value::as_u64).unwrap_or(0) as usize;
            let block = frame.get("content_block").cloned().unwrap_or(Value::Null);
            if block.get("type").and_then(Value::as_str) == Some("tool_use") {
                let entry = calls.entry(index).or_default();
                entry.id = block.get("id").and_then(Value::as_str).unwrap_or("").to_string();
                entry.name = block.get("name").and_then(Value::as_str).unwrap_or("").to_string();
                if let Some(input) = block.get("input") {
                    if input.as_object().is_some_and(|object| !object.is_empty()) {
                        entry.arguments = input.to_string();
                    }
                }
            }
        }
        "content_block_delta" => {
            let index = frame.get("index").and_then(Value::as_u64).unwrap_or(0) as usize;
            let delta = frame.get("delta").cloned().unwrap_or(Value::Null);
            match delta.get("type").and_then(Value::as_str).unwrap_or("") {
                "text_delta" => {
                    if let Some(text) = delta.get("text").and_then(Value::as_str) {
                        out.content.push_str(text);
                        on_delta(text);
                    }
                }
                "thinking_delta" => {
                    if let Some(text) = delta.get("thinking").and_then(Value::as_str) {
                        out.reasoning.push_str(text);
                        on_reasoning(text);
                    }
                }
                "input_json_delta" => {
                    if let Some(text) = delta.get("partial_json").and_then(Value::as_str) {
                        partial.entry(index).or_default().push_str(text);
                    }
                }
                _ => {}
            }
        }
        "content_block_stop" => {
            let index = frame.get("index").and_then(Value::as_u64).unwrap_or(0) as usize;
            if let Some(arguments) = partial.remove(&index) {
                if let Some(call) = calls.get_mut(&index) {
                    call.arguments = arguments;
                }
            }
        }
        "message_delta" => {
            if let Some(reason) = frame
                .get("delta")
                .and_then(|delta| delta.get("stop_reason"))
                .and_then(Value::as_str)
            {
                out.finish_reason = Some(if reason == "tool_use" {
                    "tool_calls".to_string()
                } else {
                    reason.to_string()
                });
            }
        }
        _ => {}
    }
    Ok(())
}

/// OpenAI Responses input: message items plus standalone function calls and
/// outputs, with the system prompt folded into `instructions`.
fn responses_input(messages: &[Value]) -> (Option<String>, Vec<Value>) {
    let mut instructions: Vec<String> = Vec::new();
    let mut input: Vec<Value> = Vec::new();
    for message in messages {
        let role = message.get("role").and_then(Value::as_str).unwrap_or("user");
        match role {
            "system" => {
                if let Some(text) = content_text(&message["content"]) {
                    if !text.trim().is_empty() {
                        instructions.push(text);
                    }
                }
            }
            "tool" => {
                let call_id = message
                    .get("tool_call_id")
                    .and_then(Value::as_str)
                    .unwrap_or("call-unknown");
                let output = content_text(&message["content"]).unwrap_or_default();
                input.push(json!({
                    "type": "function_call_output",
                    "call_id": call_id,
                    "output": output,
                }));
            }
            "assistant" => {
                if let Some(text) = message.get("content").and_then(Value::as_str) {
                    if !text.is_empty() {
                        input.push(json!({
                            "role": "assistant",
                            "content": [{"type": "output_text", "text": text}],
                        }));
                    }
                }
                if let Some(calls) = message.get("tool_calls").and_then(Value::as_array) {
                    for call in calls {
                        let call_id = call.get("id").and_then(Value::as_str).unwrap_or("call-unknown");
                        let name = call
                            .get("function")
                            .and_then(|function| function.get("name"))
                            .and_then(Value::as_str)
                            .unwrap_or("");
                        let arguments = call
                            .get("function")
                            .and_then(|function| function.get("arguments"))
                            .and_then(Value::as_str)
                            .unwrap_or("{}");
                        input.push(json!({
                            "type": "function_call",
                            "call_id": call_id,
                            "name": name,
                            "arguments": arguments,
                        }));
                    }
                }
            }
            _ => {
                let text = content_text(&message["content"]).unwrap_or_default();
                let mut content = vec![json!({"type": "input_text", "text": text})];
                if let Some(images) = message.get("images").and_then(Value::as_array) {
                    for image in images {
                        let mime = image.get("mime").and_then(Value::as_str).unwrap_or("image/png");
                        let data = image.get("data").and_then(Value::as_str).unwrap_or_default();
                        content.push(json!({
                            "type": "input_image",
                            "image_url": format!("data:{mime};base64,{data}"),
                        }));
                    }
                }
                input.push(json!({"role": "user", "content": content}));
            }
        }
    }
    ((!instructions.is_empty()).then(|| instructions.join("\n\n")), input)
}

fn responses_tool(tool: &Value) -> Value {
    let function = tool.get("function").unwrap_or(tool);
    let name = function.get("name").and_then(Value::as_str).unwrap_or("");
    let description = function.get("description").and_then(Value::as_str).unwrap_or("");
    let parameters = function
        .get("parameters")
        .cloned()
        .unwrap_or_else(|| json!({"type": "object", "properties": {}}));
    json!({
        "type": "function",
        "name": name,
        "description": description,
        "parameters": parameters,
    })
}

fn fold_responses_frame(
    frame: &Value,
    out: &mut StreamResult,
    calls: &mut BTreeMap<String, ToolCall>,
    on_delta: DeltaSink<'_>,
    on_reasoning: ReasoningSink<'_>,
) -> Result<()> {
    let kind = frame.get("type").and_then(Value::as_str).unwrap_or("");
    match kind {
        "response.output_text.delta" => {
            if let Some(text) = frame.get("delta").and_then(Value::as_str) {
                out.content.push_str(text);
                on_delta(text);
            }
        }
        "response.reasoning_summary_text.delta" | "response.reasoning_text.delta" => {
            if let Some(text) = frame.get("delta").and_then(Value::as_str) {
                out.reasoning.push_str(text);
                on_reasoning(text);
            }
        }
        "response.output_item.added" => {
            let item = frame.get("item").cloned().unwrap_or(Value::Null);
            if item.get("type").and_then(Value::as_str) == Some("function_call") {
                let key = item
                    .get("id")
                    .or_else(|| item.get("call_id"))
                    .and_then(Value::as_str)
                    .unwrap_or("call")
                    .to_string();
                let entry = calls.entry(key).or_default();
                entry.id = item.get("call_id").and_then(Value::as_str).unwrap_or("").to_string();
                entry.name = item.get("name").and_then(Value::as_str).unwrap_or("").to_string();
                entry.arguments = item.get("arguments").and_then(Value::as_str).unwrap_or("").to_string();
            }
        }
        "response.function_call_arguments.delta" => {
            let key = frame.get("item_id").and_then(Value::as_str).unwrap_or("call");
            if let Some(text) = frame.get("delta").and_then(Value::as_str) {
                calls.entry(key.to_string()).or_default().arguments.push_str(text);
            }
        }
        "response.output_item.done" => {
            let item = frame.get("item").cloned().unwrap_or(Value::Null);
            if item.get("type").and_then(Value::as_str) == Some("function_call") {
                let key = item
                    .get("id")
                    .or_else(|| item.get("call_id"))
                    .and_then(Value::as_str)
                    .unwrap_or("call")
                    .to_string();
                let entry = calls.entry(key).or_default();
                if let Some(id) = item.get("call_id").and_then(Value::as_str) {
                    entry.id = id.to_string();
                }
                if let Some(name) = item.get("name").and_then(Value::as_str) {
                    entry.name = name.to_string();
                }
                if let Some(arguments) = item.get("arguments").and_then(Value::as_str) {
                    entry.arguments = arguments.to_string();
                }
            }
        }
        "response.completed" | "response.incomplete" => {
            let response = frame.get("response").cloned().unwrap_or(Value::Null);
            if let Some(usage) = response.get("usage") {
                if let Some(input) = usage.get("input_tokens").and_then(Value::as_u64) {
                    out.prompt_tokens = Some(input as usize);
                }
                if let Some(cached) = usage
                    .get("input_tokens_details")
                    .and_then(|details| details.get("cached_tokens"))
                    .and_then(Value::as_u64)
                {
                    out.cache_hit_tokens = cached as usize;
                }
            }
            if kind == "response.incomplete" {
                out.finish_reason = Some("length".into());
            } else if out.finish_reason.is_none() {
                out.finish_reason = Some("stop".into());
            }
        }
        "response.failed" => {
            let message = frame
                .get("response")
                .and_then(|response| response.get("error"))
                .and_then(|error| error.get("message"))
                .and_then(Value::as_str)
                .unwrap_or("OpenAI Responses request failed");
            bail!("provider error: {message}");
        }
        "error" => {
            let message = frame
                .get("message")
                .or_else(|| frame.get("error").and_then(|error| error.get("message")))
                .and_then(Value::as_str)
                .unwrap_or("OpenAI Responses stream error");
            bail!("provider error: {message}");
        }
        _ => {}
    }
    Ok(())
}

/// Build the Gemini request. Message roles are user/model; assistant tool
/// calls become functionCall parts and tool results become functionResponse
/// parts, with the call id mapped back to the tool name Gemini requires.
fn gemini_body(
    model: &str,
    messages: &[Value],
    tools: &[Value],
    max_tokens: usize,
    effort: Option<&str>,
) -> Result<Value> {
    let mut system: Vec<String> = Vec::new();
    let mut contents: Vec<Value> = Vec::new();
    let mut names: std::collections::HashMap<String, String> = std::collections::HashMap::new();

    fn push(contents: &mut Vec<Value>, role: &str, parts: Vec<Value>) {
        if parts.is_empty() {
            return;
        }
        if let Some(last) = contents.last_mut() {
            if last.get("role").and_then(Value::as_str) == Some(role) {
                if let Some(existing) = last.get_mut("parts").and_then(Value::as_array_mut) {
                    existing.extend(parts);
                    return;
                }
            }
        }
        contents.push(json!({"role": role, "parts": parts}));
    }

    for message in messages {
        let role = message.get("role").and_then(Value::as_str).unwrap_or("user");
        match role {
            "system" => {
                if let Some(text) = content_text(&message["content"]) {
                    if !text.trim().is_empty() {
                        system.push(text);
                    }
                }
            }
            "assistant" => {
                let mut parts: Vec<Value> = Vec::new();
                if let Some(text) = message.get("content").and_then(Value::as_str) {
                    if !text.is_empty() {
                        parts.push(json!({"text": text}));
                    }
                }
                if let Some(calls) = message.get("tool_calls").and_then(Value::as_array) {
                    for call in calls {
                        let id = call.get("id").and_then(Value::as_str).unwrap_or("");
                        let name = call
                            .get("function")
                            .and_then(|function| function.get("name"))
                            .and_then(Value::as_str)
                            .unwrap_or("");
                        let raw = call
                            .get("function")
                            .and_then(|function| function.get("arguments"))
                            .and_then(Value::as_str)
                            .unwrap_or("{}");
                        let args = serde_json::from_str::<Value>(raw).unwrap_or_else(|_| json!({}));
                        if !id.is_empty() && !name.is_empty() {
                            names.insert(id.to_string(), name.to_string());
                        }
                        parts.push(json!({"functionCall": {"name": name, "args": args}}));
                    }
                }
                push(&mut contents, "model", parts);
            }
            "tool" => {
                let id = message.get("tool_call_id").and_then(Value::as_str).unwrap_or("");
                let name = names.get(id).cloned().unwrap_or_else(|| "tool".into());
                let output = content_text(&message["content"]).unwrap_or_default();
                push(&mut contents, "user", vec![json!({
                    "functionResponse": {"name": name, "response": {"content": output}},
                })]);
            }
            _ => {
                let text = content_text(&message["content"]).unwrap_or_default();
                let mut parts = vec![json!({"text": text})];
                if let Some(images) = message.get("images").and_then(Value::as_array) {
                    for image in images {
                        let mime = image.get("mime").and_then(Value::as_str).unwrap_or("image/png");
                        let data = image.get("data").and_then(Value::as_str).unwrap_or_default();
                        parts.push(json!({"inline_data": {"mime_type": mime, "data": data}}));
                    }
                }
                push(&mut contents, "user", parts);
            }
        }
    }
    if contents.is_empty() {
        bail!("request has no messages");
    }
    let mut body = json!({
        "contents": contents,
        "generationConfig": {"maxOutputTokens": max_tokens},
    });
    if !system.is_empty() {
        body["systemInstruction"] = json!({"parts": [{"text": system.join("\n\n")}]});
    }
    if !tools.is_empty() {
        let declarations: Vec<Value> = tools
            .iter()
            .map(|tool| {
                let function = tool.get("function").unwrap_or(tool);
                let name = function.get("name").and_then(Value::as_str).unwrap_or("");
                let description = function.get("description").and_then(Value::as_str).unwrap_or("");
                let parameters = function
                    .get("parameters")
                    .map(sanitize_gemini_schema)
                    .unwrap_or_else(|| json!({"type": "object", "properties": {}}));
                json!({"name": name, "description": description, "parameters": parameters})
            })
            .collect();
        body["tools"] = json!([{"functionDeclarations": declarations}]);
    }
    let thinking_model = model.contains("2.5") || model.contains("gemini-3") || model.contains("thinking");
    if thinking_model {
        let budget = match effort.unwrap_or("high") {
            "off" => 0,
            "low" => 1_024,
            "medium" => 4_096,
            "max" => 16_384,
            _ => 8_192,
        };
        body["generationConfig"]["thinkingConfig"] = json!({"thinkingBudget": budget});
    }
    Ok(body)
}

/// Gemini rejects a few JSON-Schema keywords the OpenAI tool schema carries.
fn sanitize_gemini_schema(value: &Value) -> Value {
    match value {
        Value::Object(object) => {
            let mut out = serde_json::Map::new();
            for (key, value) in object {
                if matches!(key.as_str(), "additionalProperties" | "$schema" | "strict") {
                    continue;
                }
                out.insert(key.clone(), sanitize_gemini_schema(value));
            }
            Value::Object(out)
        }
        Value::Array(items) => Value::Array(items.iter().map(sanitize_gemini_schema).collect()),
        other => other.clone(),
    }
}

fn fold_gemini_frame(
    frame: &Value,
    out: &mut StreamResult,
    call_index: &mut usize,
    on_delta: DeltaSink<'_>,
    on_reasoning: ReasoningSink<'_>,
) -> Result<()> {
    if let Some(error) = frame.get("error") {
        let message = error.get("message").and_then(Value::as_str).unwrap_or("Gemini stream error");
        bail!("provider error: {message}");
    }
    if let Some(usage) = frame.get("usageMetadata") {
        if let Some(prompt) = usage.get("promptTokenCount").and_then(Value::as_u64) {
            out.prompt_tokens = Some(prompt as usize);
        }
        if let Some(cached) = usage.get("cachedContentTokenCount").and_then(Value::as_u64) {
            out.cache_hit_tokens = cached as usize;
        }
    }
    let Some(candidate) = frame.get("candidates").and_then(|list| list.get(0)) else {
        return Ok(());
    };
    if let Some(reason) = candidate.get("finishReason").and_then(Value::as_str) {
        out.finish_reason = Some(match reason {
            "STOP" => "stop".to_string(),
            "MAX_TOKENS" => "length".to_string(),
            "SAFETY" | "RECITATION" | "BLOCKLIST" | "PROHIBITED_CONTENT" => "content_filter".to_string(),
            other => other.to_ascii_lowercase(),
        });
    }
    let Some(parts) = candidate
        .get("content")
        .and_then(|content| content.get("parts"))
        .and_then(Value::as_array)
    else {
        return Ok(());
    };
    for part in parts {
        if let Some(text) = part.get("text").and_then(Value::as_str) {
            if part.get("thought").and_then(Value::as_bool).unwrap_or(false) {
                out.reasoning.push_str(text);
                on_reasoning(text);
            } else if !text.is_empty() {
                out.content.push_str(text);
                on_delta(text);
            }
        }
        if let Some(call) = part.get("functionCall") {
            let name = call.get("name").and_then(Value::as_str).unwrap_or("");
            let args = call.get("args").cloned().unwrap_or_else(|| json!({}));
            out.tool_calls.push(ToolCall {
                id: format!("call_{}", *call_index),
                name: name.to_string(),
                arguments: args.to_string(),
            });
            *call_index += 1;
        }
    }
    Ok(())
}

fn error_code(error: &anyhow::Error) -> &'static str {
    if let Some(reqwest) = error.chain().find_map(|cause| cause.downcast_ref::<reqwest::Error>()) {
        if reqwest.is_timeout() {
            return "timeout";
        }
        return "transport";
    }
    let message = format!("{error:#}");
    if message.contains("empty stream") {
        "empty-response"
    } else if message.contains("status 429") || message.to_ascii_lowercase().contains("rate limit") {
        "rate-limit"
    } else if message.contains("status 5") {
        "server"
    } else {
        "other"
    }
}

fn retry_delay(backoff: &Backoff, attempt: u32) -> Duration {
    let exponent = attempt.saturating_sub(1).min(16);
    let base = backoff
        .initial_delay_ms
        .saturating_mul(1u64 << exponent)
        .min(backoff.max_delay_ms)
        .max(1);
    let jitter = backoff.jitter_ratio.clamp(0.0, 1.0);
    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|duration| duration.subsec_nanos() as f64 / 1e9)
        .unwrap_or(0.5);
    let multiplier = 1.0 + (nanos * 2.0 - 1.0) * jitter;
    Duration::from_millis((base as f64 * multiplier).round().max(1.0) as u64)
}

impl Provider {
    /// Ask a provider's listing endpoint which models it offers. Uses the
    /// draft endpoint and key so the settings card can probe before saving.
    pub async fn fetch_models(
        protocol: Protocol,
        base_url: &str,
        api_key: &str,
    ) -> Result<Vec<ListedModel>> {
        let base = base_url.trim_end_matches('/');
        let client = reqwest::Client::builder()
            .user_agent("kilux-agent/0.1")
            .timeout(Duration::from_secs(30))
            .build()
            .expect("build http client");
        let mut request = match protocol {
            Protocol::OpenAiCompletions | Protocol::OpenAiResponses => client.get(format!("{base}/models")),
            Protocol::AnthropicMessages => client
                .get(format!("{base}/v1/models"))
                .header("anthropic-version", "2023-06-01"),
            Protocol::GoogleGenerativeAi => client.get(format!("{base}/models")),
        };
        if !api_key.is_empty() {
            request = request.bearer_auth(api_key);
            if protocol == Protocol::AnthropicMessages {
                request = request.header("x-api-key", api_key);
            }
            if protocol == Protocol::GoogleGenerativeAi {
                request = request.header("x-goog-api-key", api_key);
            }
        }
        let response = request.send().await.context("GET models")?;
        let status = response.status();
        let text = response.text().await.unwrap_or_default();
        if !status.is_success() {
            bail!("provider returned {status}: {}", text.chars().take(400).collect::<String>());
        }
        let body: Value = serde_json::from_str(&text).context("parse model listing")?;
        let rows = body
            .get("data")
            .or_else(|| body.get("models"))
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        let mut models = Vec::new();
        for row in rows {
            let raw_id = row.get("id").and_then(Value::as_str).unwrap_or("").trim();
            // Gemini lists `models/gemini-...`; the wire model id is the suffix.
            let id = raw_id.strip_prefix("models/").unwrap_or(raw_id);
            if id.is_empty() {
                continue;
            }
            let name = row
                .get("display_name")
                .or_else(|| row.get("displayName"))
                .or_else(|| row.get("name"))
                .and_then(Value::as_str)
                .map(|name| name.strip_prefix("models/").unwrap_or(name))
                .unwrap_or(id)
                .to_string();
            let description = row.get("description").and_then(Value::as_str).unwrap_or("").to_string();
            models.push(ListedModel { id: id.to_string(), name, description });
        }
        models.sort_by(|left, right| left.id.cmp(&right.id));
        Ok(models)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn message(role: &str, content: Value) -> Value {
        json!({"role": role, "content": content})
    }

    #[test]
    fn anthropic_request_folds_tools_and_system() {
        let messages = vec![
            message("system", json!("You are Kilux.")),
            message("user", json!("read a file")),
            json!({
                "role": "assistant",
                "content": "Reading.",
                "tool_calls": [{
                    "id": "call_1",
                    "type": "function",
                    "function": {"name": "read", "arguments": "{\"path\":\"a.txt\"}"}
                }]
            }),
            json!({"role": "tool", "tool_call_id": "call_1", "content": "hello"}),
            message("user", json!("thanks")),
        ];
        let (system, converted) = anthropic_messages(&messages).unwrap();
        assert_eq!(system.as_deref(), Some("You are Kilux."));
        assert_eq!(converted.len(), 3);
        assert_eq!(converted[1]["content"][1]["type"], "tool_use");
        assert_eq!(converted[1]["content"][1]["input"]["path"], "a.txt");
        assert_eq!(converted[2]["content"][0]["type"], "tool_result");
        assert_eq!(converted[2]["content"][0]["tool_use_id"], "call_1");
        assert_eq!(converted[2]["content"][1]["text"], "thanks");
    }

    #[test]
    fn anthropic_request_sends_images_as_base64_blocks() {
        let messages = vec![json!({
            "role": "user",
            "content": "what is this?",
            "images": [{"mime": "image/png", "data": "AAAA"}],
        })];
        let (_, converted) = anthropic_messages(&messages).unwrap();
        let blocks = converted[0]["content"].as_array().unwrap();
        assert_eq!(blocks[0]["type"], "text");
        assert_eq!(blocks[1]["type"], "image");
        assert_eq!(blocks[1]["source"]["type"], "base64");
        assert_eq!(blocks[1]["source"]["media_type"], "image/png");
        assert_eq!(blocks[1]["source"]["data"], "AAAA");
    }

    #[test]
    fn openai_request_converts_images_to_data_urls() {
        let messages = vec![json!({
            "role": "user",
            "content": "what is this?",
            "images": [{"mime": "image/png", "data": "AAAA"}],
        })];
        let converted = openai_messages(&messages);
        let content = converted[0]["content"].as_array().unwrap();
        assert_eq!(content[0]["type"], "text");
        assert_eq!(content[1]["type"], "image_url");
        assert_eq!(content[1]["image_url"]["url"], "data:image/png;base64,AAAA");
        assert!(converted[0].get("images").is_none());
    }

    #[test]
    fn anthropic_request_merges_consecutive_tool_results() {
        let messages = vec![
            message("assistant", json!("")),
            json!({"role": "tool", "tool_call_id": "a", "content": "one"}),
            json!({"role": "tool", "tool_call_id": "b", "content": "two"}),
        ];
        let (_, converted) = anthropic_messages(&messages).unwrap();
        assert_eq!(converted.len(), 1);
        assert_eq!(converted[0]["content"].as_array().unwrap().len(), 2);
    }

    #[test]
    fn tool_schema_converts_to_anthropic_input_schema() {
        let tool = json!({
            "type": "function",
            "function": {
                "name": "read",
                "description": "Read a file",
                "parameters": {"type": "object", "properties": {"path": {"type": "string"}}}
            }
        });
        let converted = anthropic_tool(&tool);
        assert_eq!(converted["name"], "read");
        assert_eq!(converted["input_schema"]["properties"]["path"]["type"], "string");
    }

    #[test]
    fn anthropic_stream_frames_fold_text_thinking_and_tool_calls() {
        let mut out = StreamResult::default();
        let mut calls = BTreeMap::new();
        let mut partial = BTreeMap::new();
        let mut text = String::new();
        let mut thinking = String::new();
        let mut delta = |chunk: &str| text.push_str(chunk);
        let mut reason = |chunk: &str| thinking.push_str(chunk);
        let frames = [
            json!({"type": "message_start", "message": {"usage": {"input_tokens": 10, "cache_read_input_tokens": 4}}}),
            json!({"type": "content_block_start", "index": 0, "content_block": {"type": "thinking"}}),
            json!({"type": "content_block_delta", "index": 0, "delta": {"type": "thinking_delta", "thinking": "plan"}}),
            json!({"type": "content_block_start", "index": 1, "content_block": {"type": "text"}}),
            json!({"type": "content_block_delta", "index": 1, "delta": {"type": "text_delta", "text": "hi"}}),
            json!({"type": "content_block_start", "index": 2, "content_block": {"type": "tool_use", "id": "tool_1", "name": "read", "input": {}}}),
            json!({"type": "content_block_delta", "index": 2, "delta": {"type": "input_json_delta", "partial_json": "{\"path\":"}}),
            json!({"type": "content_block_delta", "index": 2, "delta": {"type": "input_json_delta", "partial_json": "\"a.txt\"}"}}),
            json!({"type": "content_block_stop", "index": 2}),
            json!({"type": "message_delta", "delta": {"stop_reason": "tool_use"}}),
        ];
        for frame in frames {
            fold_anthropic_frame(&frame, &mut out, &mut calls, &mut partial, &mut delta, &mut reason).unwrap();
        }
        assert_eq!(text, "hi");
        assert_eq!(thinking, "plan");
        assert_eq!(out.prompt_tokens, Some(14));
        assert_eq!(out.finish_reason.as_deref(), Some("tool_calls"));
        let calls: Vec<ToolCall> = calls.into_values().collect();
        assert_eq!(calls[0].name, "read");
        assert_eq!(calls[0].arguments, "{\"path\":\"a.txt\"}");
    }

    #[test]
    fn retry_policy_limits_attempts_and_honours_codes() {
        let normal = RetryPolicy::Normal {
            max_retries: 2,
            retryable_codes: vec!["rate-limit".into()],
            backoff: Backoff::default(),
        };
        assert!(normal.retries("rate-limit", 0));
        assert!(normal.retries("rate-limit", 1));
        assert!(!normal.retries("rate-limit", 2));
        assert!(!normal.retries("server", 0));
        let always = RetryPolicy::Always { backoff: Backoff::default() };
        assert!(always.retries("other", 99));
    }

    #[test]
    fn retry_delay_stays_within_bounds() {
        let backoff = Backoff { initial_delay_ms: 100, max_delay_ms: 1_000, jitter_ratio: 0.0 };
        assert_eq!(retry_delay(&backoff, 1), Duration::from_millis(100));
        assert_eq!(retry_delay(&backoff, 3), Duration::from_millis(400));
        assert_eq!(retry_delay(&backoff, 9), Duration::from_millis(1_000));
    }

    #[test]
    fn thinking_config_matches_deepseek_and_anthropic() {
        let mut body = json!({});
        apply_anthropic_thinking(&mut body, "deepseek", "https://api.deepseek.com/anthropic", Some("max"));
        assert_eq!(body["thinking"]["type"], "enabled");
        assert_eq!(body["output_config"]["effort"], "max");
        let mut body = json!({});
        apply_anthropic_thinking(&mut body, "anthropic", "https://api.anthropic.com", Some("low"));
        assert_eq!(body["thinking"]["budget_tokens"], 2_048);
        let mut body = json!({});
        apply_anthropic_thinking(&mut body, "deepseek", "https://api.deepseek.com/anthropic", Some("off"));
        assert_eq!(body["thinking"]["type"], "disabled");
    }

    #[test]
    fn responses_request_uses_instructions_and_flat_function_items() {
        let messages = vec![
            json!({"role": "system", "content": "Be brief."}),
            json!({"role": "user", "content": "run"}),
            json!({"role": "assistant", "content": "ok", "tool_calls": [
                {"id": "call_1", "type": "function", "function": {"name": "bash", "arguments": "{\"command\":\"ls\"}"}}
            ]}),
            json!({"role": "tool", "tool_call_id": "call_1", "content": "a.txt"}),
        ];
        let (instructions, input) = responses_input(&messages);
        assert_eq!(instructions.as_deref(), Some("Be brief."));
        assert_eq!(input.len(), 4);
        assert_eq!(input[0]["role"], "user");
        assert_eq!(input[0]["content"][0]["type"], "input_text");
        assert_eq!(input[1]["content"][0]["type"], "output_text");
        assert_eq!(input[2]["type"], "function_call");
        assert_eq!(input[2]["call_id"], "call_1");
        assert_eq!(input[3]["type"], "function_call_output");
    }

    #[test]
    fn responses_stream_folds_text_arguments_and_usage() {
        let mut out = StreamResult::default();
        let mut calls = BTreeMap::new();
        let mut text = String::new();
        let mut reasoning = String::new();
        let mut delta = |chunk: &str| text.push_str(chunk);
        let mut think = |chunk: &str| reasoning.push_str(chunk);
        let frames = [
            json!({"type": "response.reasoning_summary_text.delta", "delta": "plan"}),
            json!({"type": "response.output_text.delta", "delta": "hello"}),
            json!({"type": "response.output_item.added", "item": {"id": "fc_1", "type": "function_call", "call_id": "call_1", "name": "bash", "arguments": ""}}),
            json!({"type": "response.function_call_arguments.delta", "item_id": "fc_1", "delta": "{\"command\":"}),
            json!({"type": "response.function_call_arguments.delta", "item_id": "fc_1", "delta": "\"ls\"}"}),
            json!({"type": "response.output_item.done", "item": {"id": "fc_1", "type": "function_call", "call_id": "call_1", "name": "bash", "arguments": "{\"command\":\"ls\"}"}}),
            json!({"type": "response.completed", "response": {"usage": {"input_tokens": 12, "input_tokens_details": {"cached_tokens": 3}}}}),
        ];
        for frame in frames {
            fold_responses_frame(&frame, &mut out, &mut calls, &mut delta, &mut think).unwrap();
        }
        assert_eq!(text, "hello");
        assert_eq!(reasoning, "plan");
        assert_eq!(out.prompt_tokens, Some(12));
        assert_eq!(out.cache_hit_tokens, 3);
        assert_eq!(out.finish_reason.as_deref(), Some("stop"));
        let calls: Vec<ToolCall> = calls.into_values().collect();
        assert_eq!(calls[0].name, "bash");
        assert_eq!(calls[0].arguments, "{\"command\":\"ls\"}");
    }

    #[test]
    fn gemini_request_maps_tools_results_and_strips_openai_schema_keys() {
        let messages = vec![
            json!({"role": "system", "content": "Be brief."}),
            json!({"role": "user", "content": "run"}),
            json!({"role": "assistant", "content": "", "tool_calls": [
                {"id": "call_1", "type": "function", "function": {"name": "bash", "arguments": "{\"command\":\"ls\"}"}}
            ]}),
            json!({"role": "tool", "tool_call_id": "call_1", "content": "a.txt"}),
        ];
        let tools = vec![json!({
            "type": "function",
            "function": {
                "name": "bash",
                "description": "Run a command",
                "parameters": {
                    "type": "object",
                    "additionalProperties": false,
                    "properties": {"command": {"type": "string"}},
                    "required": ["command"]
                }
            }
        })];
        let body = gemini_body("gemini-2.5-pro", &messages, &tools, 4096, Some("medium")).unwrap();
        assert_eq!(body["systemInstruction"]["parts"][0]["text"], "Be brief.");
        assert_eq!(body["contents"][0]["role"], "user");
        assert_eq!(body["contents"][1]["role"], "model");
        assert_eq!(body["contents"][1]["parts"][0]["functionCall"]["name"], "bash");
        assert_eq!(body["contents"][2]["parts"][0]["functionResponse"]["name"], "bash");
        assert!(body["tools"][0]["functionDeclarations"][0]["parameters"]
            .get("additionalProperties")
            .is_none());
        assert_eq!(body["generationConfig"]["thinkingConfig"]["thinkingBudget"], 4096);
    }

    #[test]
    fn gemini_stream_folds_thought_text_calls_and_usage() {
        let mut out = StreamResult::default();
        let mut call_index = 0;
        let mut text = String::new();
        let mut reasoning = String::new();
        let mut delta = |chunk: &str| text.push_str(chunk);
        let mut think = |chunk: &str| reasoning.push_str(chunk);
        let frame = json!({
            "candidates": [{
                "content": {"parts": [
                    {"text": "plan", "thought": true},
                    {"text": "hello"},
                    {"functionCall": {"name": "bash", "args": {"command": "ls"}}}
                ]},
                "finishReason": "STOP"
            }],
            "usageMetadata": {"promptTokenCount": 20, "cachedContentTokenCount": 5}
        });
        fold_gemini_frame(&frame, &mut out, &mut call_index, &mut delta, &mut think).unwrap();
        assert_eq!(text, "hello");
        assert_eq!(reasoning, "plan");
        assert_eq!(out.prompt_tokens, Some(20));
        assert_eq!(out.cache_hit_tokens, 5);
        assert_eq!(out.finish_reason.as_deref(), Some("stop"));
        assert_eq!(out.tool_calls[0].name, "bash");
        assert_eq!(out.tool_calls[0].arguments, "{\"command\":\"ls\"}");
    }

}
