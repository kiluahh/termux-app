//! `web_fetch` tool: download a page and reduce it to readable text.
//!
//! The HTML reduction is deliberately simple string processing: no parser
//! dependency, just enough to keep the model from drowning in markup.

use crate::config::Config;
use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

/// Hard cap for one page body, independent of the model-provided `max_chars`.
const MAX_BODY_CHARS: usize = 200_000;

pub fn fetch_schema() -> Value {
    super::schema(
        "web_fetch",
        "Fetch a web page over HTTP(S) and return its readable text. HTML is reduced to plain text; the result starts with the final URL and HTTP status.",
        json!({
            "url": {"type": "string", "description": "Absolute http:// or https:// URL to fetch."},
            "max_chars": {"type": "integer", "description": "Maximum characters of page text to return (default 20000)."}
        }),
        &["url"],
    )
}

/// Fetch `args.url` and render it as `URL` / `HTTP` header plus plain text.
pub async fn fetch(_cfg: &Config, args: &Value) -> Result<String> {
    let raw = args
        .get("url")
        .and_then(Value::as_str)
        .ok_or_else(|| anyhow::anyhow!("missing `url`"))?;
    let url = check_url(raw)?;
    let max_chars = args
        .get("max_chars")
        .and_then(Value::as_u64)
        .map(|value| value as usize)
        .unwrap_or(20_000)
        .clamp(1, MAX_BODY_CHARS);

    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(30))
        .user_agent("kilux-agent/0.1")
        .build()
        .context("build HTTP client")?;
    let response = client
        .get(url.clone())
        .send()
        .await
        .with_context(|| format!("fetch {url}"))?;

    let status = response.status();
    let final_url = response.url().clone();
    if !status.is_success() {
        bail!("HTTP {status} fetching {final_url}");
    }
    let body = response
        .text()
        .await
        .with_context(|| format!("read body of {final_url}"))?;

    let text = strip_html(&body);
    let text = truncate_chars(&text, max_chars);
    Ok(format!("URL: {final_url}\nHTTP {status}\n\n{text}"))
}

/// `web_search` hard caps, matching the bounded shape ref agents use.
const SEARCH_MAX_RESULTS: usize = 10;
const SEARCH_DEFAULT_RESULTS: usize = 5;
const SEARCH_MAX_QUERY_CHARS: usize = 500;
const SEARCH_SNIPPET_CHARS: usize = 320;
const SEARCH_CACHE_TTL: Duration = Duration::from_secs(300);
const EXA_MCP_ENDPOINT: &str = "https://mcp.exa.ai/mcp";
const TAVILY_ENDPOINT: &str = "https://api.tavily.com/search";

/// One normalized search hit plus the provider that returned it.
#[derive(Debug, Clone, PartialEq, Eq)]
struct SearchHit {
    title: String,
    url: String,
    snippet: String,
}

#[derive(Debug, Clone)]
struct SearchOutput {
    provider: String,
    hits: Vec<SearchHit>,
}

fn search_cache() -> &'static Mutex<HashMap<String, (Instant, SearchOutput)>> {
    static CACHE: OnceLock<Mutex<HashMap<String, (Instant, SearchOutput)>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

pub fn search_schema() -> Value {
    super::schema(
        "web_search",
        "Search the live web and return ranked results (title, URL, snippet). Use it for current facts, news, documentation discovery, or when you need URLs to fetch with web_fetch. Describe the ideal page rather than typing bare keywords.",
        json!({
            "query": {"type": "string", "description": "Search query, 1-500 characters."},
            "max_results": {"type": "integer", "description": "Number of results, 1-10 (default 5)."}
        }),
        &["query"],
    )
}

/// Search via Exa's keyless MCP endpoint, then Tavily when an explicit key is
/// configured. Results are bounded and cached briefly like the ref agents.
pub async fn search(_cfg: &Config, args: &Value) -> Result<String> {
    let query = args
        .get("query")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .ok_or_else(|| anyhow::anyhow!("missing `query`"))?;
    if query.chars().count() > SEARCH_MAX_QUERY_CHARS {
        bail!("query is longer than {SEARCH_MAX_QUERY_CHARS} characters");
    }
    let count = args
        .get("max_results")
        .and_then(Value::as_u64)
        .map(|value| value as usize)
        .unwrap_or(SEARCH_DEFAULT_RESULTS)
        .clamp(1, SEARCH_MAX_RESULTS);

    let key = format!("{count}:{query}");
    if let Some((at, cached)) = search_cache().lock().unwrap().get(&key).cloned() {
        if at.elapsed() < SEARCH_CACHE_TTL {
            return Ok(render_search(query, &cached));
        }
    }

    let tavily_key = std::env::var("TAVILY_API_KEY")
        .ok()
        .filter(|value| !value.trim().is_empty());
    let primary = match tavily_key.as_deref() {
        Some(key) => tavily_search(query, count, key.trim().to_string()).await,
        None => exa_search(query, count).await,
    };
    let output = match primary {
        Ok(output) => output,
        Err(primary_error) => {
            if tavily_key.is_some() {
                // A keyed Tavily failure may still be served by keyless Exa.
                exa_search(query, count)
                    .await
                    .with_context(|| format!("web_search failed: Tavily: {primary_error}"))?
            } else {
                return Err(primary_error);
            }
        }
    };

    search_cache()
        .lock()
        .unwrap()
        .insert(key, (Instant::now(), output.clone()));
    Ok(render_search(query, &output))
}

fn render_search(query: &str, output: &SearchOutput) -> String {
    let mut out = format!("Search: {query}\nProvider: {}\n", output.provider);
    for (index, hit) in output.hits.iter().enumerate() {
        out.push_str(&format!(
            "\n{}. {}\n   {}\n   {}\n",
            index + 1,
            hit.title,
            hit.url,
            hit.snippet
        ));
    }
    if output.hits.is_empty() {
        out.push_str("\nNo results.");
    }
    out
}

async fn exa_search(query: &str, count: usize) -> Result<SearchOutput> {
    let mut endpoint = reqwest::Url::parse(EXA_MCP_ENDPOINT)?;
    if let Ok(key) = std::env::var("EXA_API_KEY") {
        if !key.trim().is_empty() {
            endpoint.query_pairs_mut().append_pair("exaApiKey", key.trim());
        }
    }
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(30))
        .user_agent("kilux-agent/0.1 (web_search)")
        .build()
        .context("build search HTTP client")?;

    let init = client
        .post(endpoint.clone())
        .header("Content-Type", "application/json")
        .header("Accept", "application/json, text/event-stream")
        .json(&json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": "initialize",
            "params": {
                "protocolVersion": "2024-11-05",
                "capabilities": {},
                "clientInfo": {"name": "kilux-agent", "version": "0.1"}
            }
        }))
        .send()
        .await
        .context("initialize Exa search")?;
    let status = init.status();
    let session = init
        .headers()
        .get("mcp-session-id")
        .and_then(|value| value.to_str().ok())
        .map(str::to_string);
    let init_body = init.text().await.unwrap_or_default();
    if !status.is_success() {
        bail!("Exa initialize failed: HTTP {status} {}", init_body.chars().take(200).collect::<String>());
    }
    let session = session.ok_or_else(|| anyhow::anyhow!("Exa did not return an MCP session"))?;

    let response = client
        .post(endpoint)
        .header("Content-Type", "application/json")
        .header("Accept", "application/json, text/event-stream")
        .header("Mcp-Session-Id", &session)
        .json(&json!({
            "jsonrpc": "2.0",
            "id": 2,
            "method": "tools/call",
            "params": {
                "name": "web_search_exa",
                "arguments": {
                    "query": query,
                    "numResults": count,
                    "objective": query
                }
            }
        }))
        .send()
        .await
        .context("call Exa web search")?;
    let status = response.status();
    let body = response.text().await.context("read Exa search response")?;
    if !status.is_success() {
        bail!("Exa search failed: HTTP {status} {}", body.chars().take(200).collect::<String>());
    }
    let payload = jsonrpc_payload(&body)?;
    if payload.get("error").is_some() {
        bail!("Exa search error: {}", payload["error"]);
    }
    if payload.pointer("/result/isError").and_then(Value::as_bool).unwrap_or(false) {
        let message = payload
            .pointer("/result/content/0/text")
            .and_then(Value::as_str)
            .unwrap_or("tool returned an error");
        bail!("Exa search error: {message}");
    }
    let text = payload
        .pointer("/result/content/0/text")
        .and_then(Value::as_str)
        .ok_or_else(|| anyhow::anyhow!("Exa returned no text content"))?;
    Ok(SearchOutput { provider: "Exa".to_string(), hits: parse_exa_text(text, count) })
}

/// MCP responses may be plain JSON or an SSE frame with one `data:` line.
fn jsonrpc_payload(body: &str) -> Result<Value> {
    for line in body.lines() {
        let data = line.strip_prefix("data: ").unwrap_or(line).trim();
        if data.is_empty() || data == "[DONE]" {
            continue;
        }
        if let Ok(value) = serde_json::from_str::<Value>(data) {
            if value.get("result").is_some() || value.get("error").is_some() {
                return Ok(value);
            }
        }
    }
    bail!("invalid MCP response: {}", body.chars().take(200).collect::<String>())
}

fn parse_exa_text(text: &str, limit: usize) -> Vec<SearchHit> {
    let mut hits = Vec::new();
    for block in text.split("\n\n---\n\n") {
        let url = field(block, "URL:");
        let Some(url) = url else { continue };
        if hits.len() >= limit {
            break;
        }
        let title = field(block, "Title:").unwrap_or_else(|| url.clone());
        let snippet = block
            .split_once("Highlights:")
            .or_else(|| block.split_once("Text:"))
            .map(|(_, rest)| collapse_whitespace(rest))
            .map(|value| truncate_chars(&value, SEARCH_SNIPPET_CHARS))
            .unwrap_or_default();
        hits.push(SearchHit { title, url, snippet });
    }
    hits
}

fn field(block: &str, name: &str) -> Option<String> {
    block
        .lines()
        .find_map(|line| line.strip_prefix(name).map(str::trim))
        .filter(|value| !value.is_empty() && *value != "N/A")
        .map(|value| collapse_whitespace(value))
}

async fn tavily_search(query: &str, count: usize, key: String) -> Result<SearchOutput> {
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(25))
        .user_agent("kilux-agent/0.1 (web_search)")
        .build()
        .context("build search HTTP client")?;
    let response = client
        .post(TAVILY_ENDPOINT)
        .json(&json!({
            "api_key": key,
            "query": query,
            "max_results": count,
            "search_depth": "basic",
            "include_answer": false
        }))
        .send()
        .await
        .context("call Tavily search")?;
    let status = response.status();
    let body = response.text().await.context("read Tavily response")?;
    if !status.is_success() {
        bail!("Tavily search failed: HTTP {status} {}", body.chars().take(200).collect::<String>());
    }
    let value: Value = serde_json::from_str(&body).context("parse Tavily response")?;
    let mut hits = Vec::new();
    for item in value.get("results").and_then(Value::as_array).into_iter().flatten() {
        let Some(url) = item.get("url").and_then(Value::as_str) else { continue };
        hits.push(SearchHit {
            title: item.get("title").and_then(Value::as_str).unwrap_or(url).to_string(),
            url: url.to_string(),
            snippet: item
                .get("content")
                .and_then(Value::as_str)
                .map(collapse_whitespace)
                .map(|value| truncate_chars(&value, SEARCH_SNIPPET_CHARS))
                .unwrap_or_default(),
        });
        if hits.len() >= count {
            break;
        }
    }
    Ok(SearchOutput { provider: "Tavily".to_string(), hits })
}

/// Accept only absolute http(s) URLs; reject `file://` and friends.
pub(crate) fn check_url(raw: &str) -> Result<reqwest::Url> {
    let url = reqwest::Url::parse(raw.trim()).with_context(|| format!("invalid URL `{raw}`"))?;
    match url.scheme() {
        "http" | "https" => Ok(url),
        other => bail!("unsupported URL scheme `{other}`; only http and https are allowed"),
    }
}

/// Reduce HTML to readable text: drop script/style/comment blocks, drop tags,
/// decode the handful of entities that matter, collapse runs of whitespace.
pub(crate) fn strip_html(html: &str) -> String {
    let without_scripts = remove_block(html, "script");
    let without_styles = remove_block(&without_scripts, "style");
    let without_comments = remove_delimited(&without_styles, "<!--", "-->");
    let without_tags = remove_tags(&without_comments);
    let decoded = decode_entities(&without_tags);
    collapse_whitespace(&decoded)
}

/// Remove every `<tag ...> ... </tag>` block, case-insensitively.
fn remove_block(html: &str, tag: &str) -> String {
    let lower = html.to_ascii_lowercase();
    let open = format!("<{tag}");
    let close = format!("</{tag}");
    let mut out = String::with_capacity(html.len());
    let mut cursor = 0;

    while let Some(relative) = lower[cursor..].find(&open) {
        let start = cursor + relative;
        out.push_str(&html[cursor..start]);
        match lower[start..].find(&close) {
            Some(close_relative) => {
                let close_start = start + close_relative;
                match lower[close_start..].find('>') {
                    Some(gt) => cursor = close_start + gt + 1,
                    None => cursor = html.len(),
                }
            }
            None => cursor = html.len(),
        }
    }
    out.push_str(&html[cursor..]);
    out
}

/// Remove everything between `open` and `close` delimiters (used for comments).
fn remove_delimited(input: &str, open: &str, close: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut cursor = 0;
    while let Some(relative) = input[cursor..].find(open) {
        let start = cursor + relative;
        out.push_str(&input[cursor..start]);
        match input[start + open.len()..].find(close) {
            Some(close_relative) => cursor = start + open.len() + close_relative + close.len(),
            None => return out,
        }
    }
    out.push_str(&input[cursor..]);
    out
}

/// Drop tags while keeping their text. Lone `<` characters stay as text.
fn remove_tags(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(position) = rest.find('<') {
        out.push_str(&rest[..position]);
        let after = &rest[position + 1..];
        let begins_tag = after
            .chars()
            .next()
            .map(|c| c.is_ascii_alphabetic() || c == '/' || c == '!' || c == '?')
            .unwrap_or(false);
        if !begins_tag {
            out.push('<');
            rest = after;
            continue;
        }
        match after.find('>') {
            Some(end) => {
                out.push(' ');
                rest = &after[end + 1..];
            }
            // Unterminated tag: treat the remainder as markup, not text.
            None => rest = "",
        }
    }
    out.push_str(rest);
    out
}

/// Decode the few entities that would otherwise litter extracted text.
fn decode_entities(input: &str) -> String {
    input
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&amp;", "&")
}

fn collapse_whitespace(input: &str) -> String {
    input.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Cut `text` to at most `max` characters, noting how much was dropped.
fn truncate_chars(text: &str, max: usize) -> String {
    let total = text.chars().count();
    if total <= max {
        return text.to_string();
    }
    let kept: String = text.chars().take(max).collect();
    format!("{kept}\n…[truncated {} chars]", total - max)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    #[ignore = "live network smoke test"]
    async fn live_exa_search_returns_hits() {
        let output = exa_search("Rust programming language official site", 3)
            .await
            .expect("Exa search");
        assert!(!output.hits.is_empty());
        assert!(output.hits.iter().all(|hit| hit.url.starts_with("http")));
    }

    #[test]
    fn parses_exa_result_blocks_and_ignores_na_fields() {
        let text = "Title: Rust Programming Language\nURL: https://rust-lang.org/\nPublished: N/A\nAuthor: N/A\nHighlights:\nRust is fast.\n\n---\n\nTitle: cargo\nURL: https://doc.rust-lang.org/cargo/\nHighlights:\nCargo is the package manager.";
        let hits = parse_exa_text(text, 5);
        assert_eq!(hits.len(), 2);
        assert_eq!(hits[0].title, "Rust Programming Language");
        assert_eq!(hits[0].url, "https://rust-lang.org/");
        assert_eq!(hits[0].snippet, "Rust is fast.");
        assert_eq!(hits[1].title, "cargo");
        assert_eq!(hits[1].url, "https://doc.rust-lang.org/cargo/");
    }

    #[test]
    fn parses_sse_jsonrpc_payload_and_caps_results() {
        let body = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"x\"}]}}\n";
        let value = jsonrpc_payload(body).unwrap();
        assert_eq!(value.pointer("/result/content/0/text").unwrap(), "x");
        assert!(jsonrpc_payload("not json").is_err());
    }

    #[test]
    fn strips_scripts_styles_and_tags() {
        let html = r#"<html><head>
            <style>body { color: red }</style>
            <script type="text/javascript">alert("boo")</script>
        </head><body>
            <h1>Hello</h1><p>World &amp; friends</p>
            <!-- hidden note -->
        </body></html>"#;
        let text = strip_html(html);
        assert!(!text.contains("color: red"), "style leaked: {text}");
        assert!(!text.contains("alert"), "script leaked: {text}");
        assert!(!text.contains("hidden note"), "comment leaked: {text}");
        assert!(!text.contains('<') && !text.contains('>'), "tags leaked: {text}");
        assert!(text.contains("Hello"), "missing heading: {text}");
        assert!(text.contains("World & friends"), "entity not decoded: {text}");
    }

    #[test]
    fn collapses_runs_of_whitespace() {
        assert_eq!(strip_html("<p>a\n\n   b\t c</p>"), "a b c");
    }

    #[test]
    fn keeps_comparison_text() {
        // A bare `<` that does not start a tag should survive.
        assert_eq!(strip_html("1 < 2 and 3 > 2"), "1 < 2 and 3 > 2");
    }

    #[test]
    fn rejects_non_http_schemes() {
        assert!(check_url("file:///etc/passwd").is_err());
        assert!(check_url("ftp://example.com/x").is_err());
        assert!(check_url("not a url").is_err());
        assert!(check_url("https://example.com/ok").is_ok());
    }

    #[test]
    fn truncates_to_character_budget() {
        let text = truncate_chars("abcdef", 3);
        assert!(text.starts_with("abc"));
        assert!(text.contains("truncated 3 chars"));
    }
}
