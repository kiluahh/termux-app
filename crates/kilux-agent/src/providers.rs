//! Model providers and their catalogs.
//!
//! DSH keeps one profile per provider route and reads the model catalog from
//! the adapter or the profile's own list. Kilux keeps the same shape in
//! `~/.kilux/providers.json`: one entry per route with its endpoint, protocol,
//! credential reference, editable model catalog, reasoning levels and retry
//! policy. The settings screen and the composer both read this registry, so
//! neither owns a hard-coded model list.

use anyhow::{bail, Context, Result};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::path::{Path, PathBuf};

/// Wire protocols the kernel can speak.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "kebab-case")]
pub enum Protocol {
    #[serde(rename = "openai-completions")]
    OpenAiCompletions,
    #[serde(rename = "openai-responses")]
    OpenAiResponses,
    #[serde(rename = "anthropic-messages")]
    AnthropicMessages,
    #[serde(rename = "google-generative-ai")]
    GoogleGenerativeAi,
}

impl Protocol {
    pub fn parse(value: &str) -> Option<Protocol> {
        Some(match value.trim() {
            "openai-completions" => Protocol::OpenAiCompletions,
            "openai-responses" => Protocol::OpenAiResponses,
            "anthropic-messages" => Protocol::AnthropicMessages,
            "google-generative-ai" => Protocol::GoogleGenerativeAi,
            _ => return None,
        })
    }

    /// Whether this build can actually stream this protocol.
    pub fn implemented(self) -> bool {
        true
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Protocol::OpenAiCompletions => "openai-completions",
            Protocol::OpenAiResponses => "openai-responses",
            Protocol::AnthropicMessages => "anthropic-messages",
            Protocol::GoogleGenerativeAi => "google-generative-ai",
        }
    }
}

/// One reasoning level a model offers, matching DSH's `efforts` entries.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Effort {
    pub id: String,
    pub name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
}

/// The levels one provider's models offer, and the one a fresh selection uses.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Reasoning {
    pub efforts: Vec<Effort>,
    #[serde(rename = "defaultEffort")]
    pub default_effort: String,
}

impl Reasoning {
    pub fn deepseek() -> Reasoning {
        Reasoning {
            efforts: vec![
                Effort {
                    id: "off".into(),
                    name: "Off".into(),
                    description: Some("Use for simple tasks that do not need reasoning.".into()),
                },
                Effort {
                    id: "low".into(),
                    name: "Low".into(),
                    description: Some("Prefer for routine or latency-sensitive tasks.".into()),
                },
                Effort {
                    id: "high".into(),
                    name: "High".into(),
                    description: Some("The default balance for most tasks.".into()),
                },
                Effort {
                    id: "max".into(),
                    name: "Max".into(),
                    description: Some("Reserve for the hardest quality-first tasks.".into()),
                },
            ],
            default_effort: "high".into(),
        }
    }

    pub fn standard() -> Reasoning {
        Reasoning {
            efforts: vec![
                Effort { id: "off".into(), name: "Off".into(), description: None },
                Effort { id: "low".into(), name: "Low".into(), description: None },
                Effort { id: "medium".into(), name: "Medium".into(), description: None },
                Effort { id: "high".into(), name: "High".into(), description: None },
            ],
            default_effort: "high".into(),
        }
    }

    pub fn contains(&self, id: &str) -> bool {
        self.efforts.iter().any(|effort| effort.id == id)
    }
}

/// One model in a provider's editable catalog.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ModelEntry {
    pub id: String,
    #[serde(default, rename = "displayName", skip_serializing_if = "Option::is_none")]
    pub display_name: Option<String>,
    /// Per-model override; `None` inherits the provider's levels.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reasoning: Option<Reasoning>,
    /// Context window these models accept; `None` inherits the kernel default.
    #[serde(default, rename = "contextWindow", skip_serializing_if = "Option::is_none")]
    pub context_window: Option<usize>,
    /// Output-token ceiling; `None` inherits the kernel default.
    #[serde(default, rename = "maxTokens", skip_serializing_if = "Option::is_none")]
    pub max_tokens: Option<usize>,
    /// Modalities this model accepts ("text"/"image").
    #[serde(default)]
    pub input: Vec<String>,
}

impl ModelEntry {
    pub fn new(id: impl Into<String>, display_name: Option<String>) -> ModelEntry {
        ModelEntry {
            id: id.into(),
            display_name,
            reasoning: None,
            context_window: None,
            max_tokens: None,
            input: vec!["text".to_string()],
        }
    }

    pub fn name(&self) -> &str {
        self.display_name.as_deref().filter(|name| !name.is_empty()).unwrap_or(&self.id)
    }
}

/// Default retry backoff, mirroring DSH's resolved defaults.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Backoff {
    #[serde(rename = "initialDelayMs", default = "default_initial_delay")]
    pub initial_delay_ms: u64,
    #[serde(rename = "maxDelayMs", default = "default_max_delay")]
    pub max_delay_ms: u64,
    #[serde(rename = "jitterRatio", default = "default_jitter")]
    pub jitter_ratio: f64,
}

fn default_initial_delay() -> u64 {
    500
}

fn default_max_delay() -> u64 {
    10_000
}

fn default_jitter() -> f64 {
    0.1
}

impl Default for Backoff {
    fn default() -> Backoff {
        Backoff { initial_delay_ms: 500, max_delay_ms: 10_000, jitter_ratio: 0.1 }
    }
}

/// How a failed model request is retried.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "mode", rename_all = "camelCase")]
pub enum RetryPolicy {
    /// Retry only transient failures, a bounded number of times.
    Normal {
        #[serde(rename = "maxRetries", default = "default_max_retries")]
        max_retries: u32,
        #[serde(rename = "retryableCodes", default = "default_retry_codes")]
        retryable_codes: Vec<String>,
        #[serde(default)]
        backoff: Backoff,
    },
    /// Retry every failure until it succeeds or the turn is stopped.
    Always {
        #[serde(default)]
        backoff: Backoff,
    },
}

fn default_max_retries() -> u32 {
    5
}

fn default_retry_codes() -> Vec<String> {
    ["empty-response", "rate-limit", "server", "timeout", "transport"]
        .into_iter()
        .map(str::to_string)
        .collect()
}

impl Default for RetryPolicy {
    fn default() -> RetryPolicy {
        RetryPolicy::Normal {
            max_retries: 5,
            retryable_codes: default_retry_codes(),
            backoff: Backoff::default(),
        }
    }
}

impl RetryPolicy {
    pub fn backoff(&self) -> &Backoff {
        match self {
            RetryPolicy::Normal { backoff, .. } | RetryPolicy::Always { backoff } => backoff,
        }
    }

    pub fn mode(&self) -> &'static str {
        match self {
            RetryPolicy::Normal { .. } => "normal",
            RetryPolicy::Always { .. } => "always",
        }
    }

    /// The code names a failure is classified under before retrying.
    pub fn retries(&self, code: &str, attempt: u32) -> bool {
        match self {
            RetryPolicy::Always { .. } => true,
            RetryPolicy::Normal { max_retries, retryable_codes, .. } => {
                attempt < *max_retries && retryable_codes.iter().any(|entry| entry == code)
            }
        }
    }
}

/// One provider route: DSH's `providers` profile plus the endpoint facts the
/// catalog supplies.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Provider {
    pub id: String,
    #[serde(rename = "displayName")]
    pub display_name: String,
    pub protocol: Protocol,
    /// Stored endpoint override; absent means "use the catalog default".
    #[serde(default, rename = "baseUrl", skip_serializing_if = "Option::is_none")]
    pub base_url: Option<String>,
    /// Stored credential; never serialized into a settings view.
    #[serde(default, rename = "apiKey", skip_serializing_if = "Option::is_none")]
    pub api_key: Option<String>,
    /// Environment variables the adapter reads for authentication.
    #[serde(default, rename = "apiKeyEnv", skip_serializing_if = "Vec::is_empty")]
    pub api_key_env: Vec<String>,
    /// Environment variables a provider uses to build its endpoint.
    #[serde(default, rename = "baseUrlEnv", skip_serializing_if = "Vec::is_empty")]
    pub base_url_env: Vec<String>,
    #[serde(default)]
    pub models: Vec<ModelEntry>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reasoning: Option<Reasoning>,
    #[serde(default, rename = "retryPolicy")]
    pub retry_policy: RetryPolicy,
    /// Whether the policy is user-stored rather than the inherited default.
    #[serde(default, rename = "retryCustomized")]
    pub retry_customized: bool,
    /// True for a route the user declared instead of adopting from the catalog.
    #[serde(default)]
    pub declared: bool,
    /// Whether the model list differs from the catalog default.
    #[serde(default, rename = "modelsCustomized")]
    pub models_customized: bool,
}

impl Provider {
    /// Endpoint actually used: the stored override, else the catalog default.
    pub fn effective_base_url(&self, catalog_default: Option<&str>) -> String {
        self.base_url
            .clone()
            .filter(|url| !url.trim().is_empty())
            .or_else(|| catalog_default.map(str::to_string))
            .unwrap_or_default()
    }

    /// Why a key is or is not available, without disclosing it.
    pub fn key_state(&self) -> (&'static str, bool) {
        if self.api_key.as_deref().map(str::trim).is_some_and(|key| !key.is_empty()) {
            return ("stored", true);
        }
        if self.api_key_env.iter().any(|name| {
            std::env::var(name).map(|value| !value.trim().is_empty()).unwrap_or(false)
        }) {
            return ("environment", true);
        }
        ("missing", false)
    }

    /// Resolved credential: the stored key wins over the environment.
    pub fn resolved_key(&self) -> String {
        if let Some(key) = self.api_key.as_deref().filter(|key| !key.trim().is_empty()) {
            return key.trim().to_string();
        }
        self.api_key_env
            .iter()
            .find_map(|name| std::env::var(name).ok().filter(|value| !value.trim().is_empty()))
            .unwrap_or_default()
    }

    pub fn reasoning(&self) -> Reasoning {
        self.reasoning.clone().unwrap_or_else(Reasoning::standard)
    }

    pub fn model(&self, id: &str) -> Option<&ModelEntry> {
        self.models.iter().find(|model| model.id == id)
    }

    pub fn default_model(&self) -> Option<&str> {
        self.models.first().map(|model| model.id.as_str())
    }

    /// A view for the settings screen and the composer: no secrets, all the
    /// facts the cards render.
    pub fn view(&self, catalog_default: Option<&str>, removable: bool) -> Value {
        let (source, configured) = self.key_state();
        let effective_base = self.effective_base_url(catalog_default);
        let env_detected = self.api_key_env.iter().any(|name| {
            std::env::var(name).map(|value| !value.trim().is_empty()).unwrap_or(false)
        });
        serde_json::json!({
            "id": self.id,
            "displayName": self.display_name,
            "protocol": self.protocol.as_str(),
            "baseUrl": effective_base,
            "baseUrlConfigured": self.base_url.as_deref().is_some_and(|url| !url.trim().is_empty()),
            "defaultBaseUrl": catalog_default,
            "baseUrlEnv": self.base_url_env,
            "apiKeyEnv": self.api_key_env.first().cloned().unwrap_or_default(),
            "apiKeyEnvNames": self.api_key_env,
            "keyConfigured": configured,
            "keySource": source,
            "envDetected": env_detected,
            "removable": removable,
            "declared": self.declared,
            "modelsCustomized": self.models_customized,
            "models": self.models.iter().map(|model| serde_json::json!({
                "id": model.id,
                "displayName": model.name(),
                "reasoning": model.reasoning.clone().unwrap_or_else(|| self.reasoning()),
                "contextWindow": model.context_window,
                "maxTokens": model.max_tokens,
                "input": model.input,
            })).collect::<Vec<_>>(),
            "defaultModels": defaults_for(self).iter().map(|model| serde_json::json!({
                "id": model.id,
                "displayName": model.name(),
                "reasoning": model.reasoning.clone().unwrap_or_else(|| self.reasoning()),
                "contextWindow": model.context_window,
                "maxTokens": model.max_tokens,
                "input": model.input,
            })).collect::<Vec<_>>(),
            "reasoning": self.reasoning(),
            "retryPolicy": self.retry_policy,
            "retryCustomized": self.retry_customized,
        })
    }
}

/// A provider the add dialog can adopt without storing it yet.
#[derive(Debug, Clone)]
pub struct CatalogProvider {
    pub id: &'static str,
    pub display_name: &'static str,
    pub protocol: Protocol,
    pub default_base_url: &'static str,
    pub api_key_env: &'static [&'static str],
    pub base_url_env: &'static [&'static str],
    pub reasoning: fn() -> Reasoning,
}

/// DSH's built-in directory, limited to routes this kernel can speak.
pub fn catalog() -> &'static [CatalogProvider] {
    &[
        CatalogProvider { id: "deepseek", display_name: "DeepSeek", protocol: Protocol::AnthropicMessages, default_base_url: "https://api.deepseek.com/anthropic", api_key_env: &["DEEPSEEK_API_KEY"], base_url_env: &["DEEPSEEK_BASE_URL"], reasoning: Reasoning::deepseek },
        CatalogProvider { id: "openai", display_name: "OpenAI", protocol: Protocol::OpenAiResponses, default_base_url: "https://api.openai.com/v1", api_key_env: &["OPENAI_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "anthropic", display_name: "Anthropic", protocol: Protocol::AnthropicMessages, default_base_url: "https://api.anthropic.com", api_key_env: &["ANTHROPIC_AUTH_TOKEN", "ANTHROPIC_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "kimi-coding", display_name: "Kimi For Coding", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.kimi.com/coding/v1", api_key_env: &["KIMI_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "moonshotai", display_name: "Moonshot AI", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.moonshot.ai/v1", api_key_env: &["MOONSHOT_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "moonshotai-cn", display_name: "Moonshot AI CN", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.moonshot.cn/v1", api_key_env: &["MOONSHOT_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "openrouter", display_name: "OpenRouter", protocol: Protocol::OpenAiCompletions, default_base_url: "https://openrouter.ai/api/v1", api_key_env: &["OPENROUTER_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "groq", display_name: "Groq", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.groq.com/openai/v1", api_key_env: &["GROQ_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "xai", display_name: "xAI", protocol: Protocol::OpenAiResponses, default_base_url: "https://api.x.ai/v1", api_key_env: &["XAI_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "google", display_name: "Google", protocol: Protocol::GoogleGenerativeAi, default_base_url: "https://generativelanguage.googleapis.com/v1beta", api_key_env: &["GEMINI_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "meta", display_name: "Meta", protocol: Protocol::OpenAiResponses, default_base_url: "https://api.meta.ai/v1", api_key_env: &["META_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "vercel-ai-gateway", display_name: "Vercel AI Gateway", protocol: Protocol::AnthropicMessages, default_base_url: "https://ai-gateway.vercel.sh", api_key_env: &["AI_GATEWAY_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "mistral", display_name: "Mistral", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.mistral.ai/v1", api_key_env: &["MISTRAL_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "minimax", display_name: "MiniMax", protocol: Protocol::AnthropicMessages, default_base_url: "https://api.minimax.io/anthropic", api_key_env: &["MINIMAX_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "minimax-cn", display_name: "MiniMax CN", protocol: Protocol::AnthropicMessages, default_base_url: "https://api.minimaxi.com/anthropic", api_key_env: &["MINIMAX_CN_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "zai", display_name: "Z.AI", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.z.ai/api/coding/paas/v4", api_key_env: &["ZAI_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "zai-coding-cn", display_name: "Z.AI Coding CN", protocol: Protocol::OpenAiCompletions, default_base_url: "https://open.bigmodel.cn/api/coding/paas/v4", api_key_env: &["ZAI_CODING_CN_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "together", display_name: "Together", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.together.ai/v1", api_key_env: &["TOGETHER_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "fireworks", display_name: "Fireworks", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.fireworks.ai/inference/v1", api_key_env: &["FIREWORKS_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "cerebras", display_name: "Cerebras", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.cerebras.ai/v1", api_key_env: &["CEREBRAS_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "nvidia", display_name: "NVIDIA", protocol: Protocol::OpenAiCompletions, default_base_url: "https://integrate.api.nvidia.com/v1", api_key_env: &["NVIDIA_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "huggingface", display_name: "Hugging Face", protocol: Protocol::OpenAiCompletions, default_base_url: "https://router.huggingface.co/v1", api_key_env: &["HF_TOKEN"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "baseten", display_name: "Baseten", protocol: Protocol::OpenAiCompletions, default_base_url: "https://inference.baseten.co/v1", api_key_env: &["BASETEN_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "ant-ling", display_name: "Ant Ling", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.ant-ling.com/v1", api_key_env: &["ANT_LING_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "xiaomi", display_name: "Xiaomi", protocol: Protocol::OpenAiCompletions, default_base_url: "https://api.xiaomimimo.com/v1", api_key_env: &["XIAOMI_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "qwen-token-plan", display_name: "Qwen Token Plan", protocol: Protocol::OpenAiCompletions, default_base_url: "https://token-plan.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1", api_key_env: &["QWEN_TOKEN_PLAN_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
        CatalogProvider { id: "qwen-token-plan-cn", display_name: "Qwen Token Plan CN", protocol: Protocol::OpenAiCompletions, default_base_url: "https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1", api_key_env: &["QWEN_TOKEN_PLAN_CN_API_KEY"], base_url_env: &[], reasoning: Reasoning::standard },
    ]
}

pub fn catalog_provider(id: &str) -> Option<&'static CatalogProvider> {
    catalog().iter().find(|entry| entry.id == id)
}

/// Catalog entries the registry has not adopted yet.
pub fn addable(registry: &Registry) -> Vec<Value> {
    catalog()
        .iter()
        .filter(|entry| registry.get(entry.id).is_none())
        .map(|entry| {
            serde_json::json!({
                "id": entry.id,
                "displayName": entry.display_name,
                "protocol": entry.protocol.as_str(),
                "defaultBaseUrl": entry.default_base_url,
                "apiKeyEnv": entry.api_key_env.first().cloned().unwrap_or_default(),
                "apiKeyEnvNames": entry.api_key_env,
                "baseUrlEnv": entry.base_url_env,
            })
        })
        .collect()
}

/// Provider definitions plus their persisted file.
pub struct Registry {
    path: PathBuf,
    providers: Vec<Provider>,
}

fn providers_path(home: &Path) -> PathBuf {
    home.join(".kilux/providers.json")
}

#[derive(Serialize, Deserialize)]
struct File {
    #[serde(default)]
    version: u32,
    #[serde(default)]
    providers: Vec<Provider>,
}

impl Registry {
    /// Read the registry, seeding it from the catalog on first start.
    ///
    /// An existing `config.toml` `[provider]` section keeps working: its key
    /// becomes the DeepSeek key, and a custom endpoint/protocol is adopted so
    /// an upgraded install still talks to the endpoint it did before.
    pub fn load(home: &Path) -> Result<Registry> {
        let path = providers_path(home);
        if path.exists() {
            let text = std::fs::read_to_string(&path)
                .with_context(|| format!("read {}", path.display()))?;
            let file: File = serde_json::from_str(&text)
                .with_context(|| format!("parse {}", path.display()))?;
            return Ok(Registry { path, providers: file.providers });
        }
        let registry = Registry { path: path.clone(), providers: seed() };
        registry.save()?;
        Ok(registry)
    }

    /// Seed from the built-in directory without writing a file (tests).
    pub fn seeded(home: &Path) -> Registry {
        Registry { path: providers_path(home), providers: seed() }
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    pub fn save(&self) -> Result<()> {
        let file = File { version: 1, providers: self.providers.clone() };
        let text = serde_json::to_string_pretty(&file)?;
        if let Some(parent) = self.path.parent() {
            std::fs::create_dir_all(parent)
                .with_context(|| format!("create {}", parent.display()))?;
        }
        // A per-write suffix keeps two writers (or parallel tests sharing a
        // home) from renaming the same temp file out from under each other.
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|duration| duration.as_nanos())
            .unwrap_or(0);
        let tmp = self.path.with_extension(format!("json.{nanos}.tmp"));
        std::fs::write(&tmp, text).with_context(|| format!("write {}", tmp.display()))?;
        std::fs::rename(&tmp, &self.path)
            .with_context(|| format!("rename {}", self.path.display()))?;
        Ok(())
    }

    pub fn list(&self) -> &[Provider] {
        &self.providers
    }

    pub fn get(&self, id: &str) -> Option<&Provider> {
        self.providers.iter().find(|provider| provider.id == id)
    }

    pub fn get_mut(&mut self, id: &str) -> Option<&mut Provider> {
        self.providers.iter_mut().find(|provider| provider.id == id)
    }

    /// Insert a fixture without persisting; tests use this to avoid racing the
    /// on-disk registry while sharing the process.
    pub fn insert_in_memory(&mut self, provider: Provider) {
        self.providers.push(provider);
    }

    /// A view of every provider, resolved against the catalog defaults.
    pub fn views(&self) -> Vec<Value> {
        self.providers
            .iter()
            .map(|provider| {
                let default = catalog_provider(&provider.id).map(|entry| entry.default_base_url);
                provider.view(default, provider.declared)
            })
            .collect()
    }

    /// Every model across the registry, in provider order.
    pub fn models_view(&self) -> Vec<Value> {
        self.providers
            .iter()
            .flat_map(|provider| {
                let reasoning = provider.reasoning();
                provider.models.iter().map(move |model| {
                    serde_json::json!({
                        "provider": provider.id,
                        "providerName": provider.display_name,
                        "id": model.id,
                        "name": model.name(),
                        "reasoning": model.reasoning.clone().unwrap_or_else(|| reasoning.clone()),
                        "contextWindow": model.context_window,
                        "maxTokens": model.max_tokens,
                        "input": model.input,
                    })
                })
            })
            .collect()
    }

    /// Adopt a catalog provider, or create a declared one.
    pub fn create(&mut self, body: &Value) -> Result<Provider> {
        let id = body.get("id").and_then(Value::as_str).unwrap_or("").trim();
        if id.is_empty() {
            bail!("provider id is required");
        }
        if !valid_route(id) {
            bail!("provider id must start with a lowercase letter and contain only lowercase letters, digits and dashes");
        }
        if self.get(id).is_some() {
            bail!("provider {id} already exists");
        }
        let declared = body.get("declared").and_then(Value::as_bool).unwrap_or(false);
        let entry = catalog_provider(id);
        if !declared && entry.is_none() {
            bail!("unknown provider {id}");
        }
        let protocol = match body.get("protocol").and_then(Value::as_str) {
            Some(value) => Protocol::parse(value)
                .ok_or_else(|| anyhow::anyhow!("unknown protocol {value}"))?,
            None => entry.map(|entry| entry.protocol).unwrap_or(Protocol::OpenAiCompletions),
        };
        if !protocol.implemented() {
            bail!("protocol {} is not available in this build", protocol.as_str());
        }
        let display_name = body
            .get("displayName")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|name| !name.is_empty())
            .map(str::to_string)
            .or_else(|| entry.map(|entry| entry.display_name.to_string()))
            .unwrap_or_else(|| id.to_string());
        let api_key_env = entry
            .map(|entry| entry.api_key_env.iter().map(|name| name.to_string()).collect())
            .unwrap_or_else(|| vec![derive_key_ref(id)]);
        let base_url_env = entry
            .map(|entry| entry.base_url_env.iter().map(|name| name.to_string()).collect())
            .unwrap_or_default();
        let base_url = body
            .get("baseUrl")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|url| !url.is_empty())
            .map(str::to_string);
        if declared && base_url.is_none() {
            bail!("a custom provider needs a base URL");
        }
        let api_key = body
            .get("apiKey")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|key| !key.is_empty())
            .map(str::to_string);
        let models = body
            .get("models")
            .and_then(Value::as_array)
            .map(|rows| parse_models(rows))
            .transpose()?
            .unwrap_or_else(|| {
                if id == "deepseek" {
                    deepseek_defaults()
                } else {
                    Vec::new()
                }
            });
        if declared && models.is_empty() {
            bail!("a custom provider needs at least one model");
        }
        let reasoning = entry.map(|entry| (entry.reasoning)()).or_else(|| Some(Reasoning::standard()));
        let retry_policy = body
            .get("retryPolicy")
            .map(|value| serde_json::from_value::<RetryPolicy>(value.clone()))
            .transpose()
            .context("invalid retry policy")?
            .unwrap_or_default();
        let models_customized = declared || !models.is_empty();
        let provider = Provider {
            id: id.to_string(),
            display_name,
            protocol,
            base_url,
            api_key,
            api_key_env,
            base_url_env,
            models,
            reasoning,
            retry_policy,
            retry_customized: body.get("retryPolicy").is_some(),
            declared,
            models_customized,
        };
        self.providers.push(provider.clone());
        self.save()?;
        Ok(provider)
    }

    /// Apply a partial edit to one provider.
    pub fn update(&mut self, id: &str, body: &Value) -> Result<Provider> {
        let index = self
            .providers
            .iter()
            .position(|provider| provider.id == id)
            .ok_or_else(|| anyhow::anyhow!("unknown provider {id}"))?;
        let mut provider = self.providers[index].clone();
        if let Some(name) = body.get("displayName").and_then(Value::as_str) {
            let name = name.trim();
            if !name.is_empty() {
                provider.display_name = name.to_string();
            }
        }
        if let Some(protocol) = body.get("protocol").and_then(Value::as_str) {
            let parsed = Protocol::parse(protocol)
                .ok_or_else(|| anyhow::anyhow!("unknown protocol {protocol}"))?;
            if !parsed.implemented() {
                bail!("protocol {} is not available in this build", parsed.as_str());
            }
            provider.protocol = parsed;
        }
        if let Some(base_url) = body.get("baseUrl") {
            match base_url.as_str().map(str::trim) {
                Some(url) if !url.is_empty() => provider.base_url = Some(url.to_string()),
                Some(_) | None => provider.base_url = None,
            }
        }
        if body.get("clearApiKey").and_then(Value::as_bool).unwrap_or(false) {
            provider.api_key = None;
        }
        if let Some(api_key) = body.get("apiKey").and_then(Value::as_str) {
            let api_key = api_key.trim();
            if !api_key.is_empty() {
                provider.api_key = Some(api_key.to_string());
            }
        }
        if let Some(rows) = body.get("models").and_then(Value::as_array) {
            provider.models = parse_models(rows)?;
            provider.models_customized = true;
        }
        if body.get("resetModels").and_then(Value::as_bool).unwrap_or(false) {
            provider.models = defaults_for(&provider);
            provider.models_customized = false;
        }
        if body.get("resetRetryPolicy").and_then(Value::as_bool).unwrap_or(false) {
            provider.retry_policy = RetryPolicy::default();
            provider.retry_customized = false;
        } else if let Some(policy) = body.get("retryPolicy") {
            provider.retry_policy = serde_json::from_value(policy.clone())
                .context("invalid retry policy")?;
            provider.retry_customized = true;
        }
        self.providers[index] = provider.clone();
        self.save()?;
        Ok(provider)
    }

    pub fn remove(&mut self, id: &str) -> Result<()> {
        let index = self
            .providers
            .iter()
            .position(|provider| provider.id == id)
            .ok_or_else(|| anyhow::anyhow!("unknown provider {id}"))?;
        if !self.providers[index].declared {
            bail!("provider {id} is part of the built-in directory");
        }
        self.providers.remove(index);
        self.save()?;
        Ok(())
    }

    /// Resolve the route a selection names, validating the effort against
    /// the model's levels.
    pub fn resolve(&self, provider_id: &str, model_id: &str, effort: Option<&str>) -> Result<Resolved> {
        let provider = self
            .get(provider_id)
            .ok_or_else(|| anyhow::anyhow!("unknown provider {provider_id}"))?;
        let default = catalog_provider(provider_id).map(|entry| entry.default_base_url);
        let base_url = provider.effective_base_url(default);
        if base_url.is_empty() {
            bail!("provider {provider_id} has no API address");
        }
        let model = provider
            .model(model_id)
            .map(|model| model.id.clone())
            .unwrap_or_else(|| model_id.to_string());
        if model.is_empty() {
            bail!("model is required");
        }
        let reasoning = provider.resolved_reasoning(model_id);
        let effort = reasoning.effective(effort);
        let entry = provider.model(model_id);
        Ok(Resolved {
            provider: provider.id.clone(),
            display_name: provider.display_name.clone(),
            protocol: provider.protocol,
            base_url,
            api_key: provider.resolved_key(),
            model,
            reasoning,
            effort,
            context_window: entry.and_then(|model| model.context_window),
            max_tokens: entry.and_then(|model| model.max_tokens),
            retry_policy: provider.retry_policy.clone(),
        })
    }

    /// The provider the configured selection names, or the first route that
    /// actually has a model. Keeps a fresh install pointed at DeepSeek even
    /// when the stored selection predates the registry.
    pub fn selected(&self, provider_id: Option<&str>, model_id: Option<&str>) -> Option<(&Provider, String)> {
        if let Some(provider) = provider_id.and_then(|id| self.get(id)) {
            // Out-of-catalog ids still send; only an empty selection falls back.
            let model = model_id
                .map(str::trim)
                .filter(|model| !model.is_empty())
                .map(str::to_string)
                .or_else(|| provider.default_model().map(str::to_string));
            if let Some(model) = model {
                return Some((provider, model));
            }
        }
        self.providers.iter().find_map(|provider| {
            provider.default_model().map(|model| (provider, model.to_string()))
        })
    }

    /// Reasoning levels a model offers, after validating the stored effort.
    pub fn reasoning_for(&self, provider_id: &str, model_id: &str) -> Option<Reasoning> {
        self.get(provider_id).map(|provider| provider.resolved_reasoning(model_id))
    }
}

impl Provider {
    pub fn resolved_reasoning(&self, model_id: &str) -> Reasoning {
        self.model(model_id)
            .and_then(|model| model.reasoning.clone())
            .unwrap_or_else(|| self.reasoning())
    }
}

impl Reasoning {
    /// The stored effort when the model offers it, else the model default.
    pub fn effective(&self, requested: Option<&str>) -> String {
        match requested {
            Some(id) if self.contains(id) => id.to_string(),
            _ => self.default_effort.clone(),
        }
    }
}

/// A fully resolved route the request layer can execute.
#[derive(Debug, Clone)]
pub struct Resolved {
    pub provider: String,
    pub display_name: String,
    pub protocol: Protocol,
    pub base_url: String,
    pub api_key: String,
    pub model: String,
    pub reasoning: Reasoning,
    /// Effective effort id sent to the provider.
    pub effort: String,
    pub context_window: Option<usize>,
    pub max_tokens: Option<usize>,
    pub retry_policy: RetryPolicy,
}

/// Default DeepSeek catalog, matching DSH's advisory entries.
pub fn deepseek_defaults() -> Vec<ModelEntry> {
    let mut flash = ModelEntry::new("deepseek-flash", Some("DeepSeek-V4.1-Flash".into()));
    flash.context_window = Some(1_048_576);
    flash.input = vec!["text".into(), "image".into()];
    let mut pro = ModelEntry::new("deepseek-v4-pro", Some("DeepSeek-V4-Pro".into()));
    pro.context_window = Some(1_048_576);
    vec![flash, pro]
}

fn defaults_for(provider: &Provider) -> Vec<ModelEntry> {
    if provider.id == "deepseek" {
        deepseek_defaults()
    } else {
        Vec::new()
    }
}

/// First start: DeepSeek plus any endpoint the config file already customized.
fn seed() -> Vec<Provider> {
    let cfg = crate::config::Config::load().ok();
    let mut deepseek = Provider {
        id: "deepseek".into(),
        display_name: "DeepSeek".into(),
        protocol: Protocol::AnthropicMessages,
        base_url: None,
        api_key: None,
        api_key_env: vec!["DEEPSEEK_API_KEY".into()],
        base_url_env: vec!["DEEPSEEK_BASE_URL".into()],
        models: deepseek_defaults(),
        reasoning: Some(Reasoning::deepseek()),
        retry_policy: RetryPolicy::default(),
        retry_customized: false,
        declared: false,
        models_customized: false,
    };
    if let Some(cfg) = cfg {
        let base = cfg.base_url.trim();
        let default = "https://api.deepseek.com/v1";
        if !base.is_empty() && base != default && !base.contains("api.deepseek.com/anthropic") {
            // An install that already pointed the kernel at a gateway keeps
            // that endpoint; the OpenAI-compatible protocol is the only one
            // the legacy `[provider]` shape could have meant.
            deepseek.base_url = Some(base.to_string());
            deepseek.protocol = Protocol::OpenAiCompletions;
            deepseek.base_url_env.clear();
            if !cfg.model.trim().is_empty() && deepseek.model(&cfg.model).is_none() {
                deepseek.models.insert(0, ModelEntry::new(cfg.model.clone(), None));
            }
        }
        if !cfg.api_key.trim().is_empty() {
            deepseek.api_key = Some(cfg.api_key.clone());
        } else if let Some(env) = std::env::var("DEEPSEEK_BASE_URL").ok().filter(|url| !url.trim().is_empty()) {
            deepseek.base_url = Some(env);
        }
    }
    vec![deepseek]
}

fn valid_route(id: &str) -> bool {
    let mut chars = id.chars();
    match chars.next() {
        Some(first) if first.is_ascii_lowercase() => {}
        _ => return false,
    }
    id.len() <= 64
        && chars.all(|ch| ch.is_ascii_lowercase() || ch.is_ascii_digit() || ch == '-')
}

/// DSH's derived credential name for a declared route.
pub fn derive_key_ref(route: &str) -> String {
    format!("{}_API_KEY", route.replace('-', "_").to_ascii_uppercase())
}

fn parse_models(rows: &[Value]) -> Result<Vec<ModelEntry>> {
    let mut models = Vec::new();
    for row in rows {
        let id = row.get("id").and_then(Value::as_str).unwrap_or("").trim();
        if id.is_empty() {
            bail!("model id cannot be empty");
        }
        if models.iter().any(|model: &ModelEntry| model.id == id) {
            bail!("model id {id} is duplicated");
        }
        let display_name = row
            .get("displayName")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|name| !name.is_empty())
            .map(str::to_string);
        let reasoning = row
            .get("reasoning")
            .filter(|value| !value.is_null())
            .map(|value| serde_json::from_value::<Reasoning>(value.clone()))
            .transpose()
            .context("invalid model reasoning")?;
        let context_window = row
            .get("contextWindow")
            .and_then(Value::as_u64)
            .map(|value| value as usize);
        let max_tokens = row
            .get("maxTokens")
            .and_then(Value::as_u64)
            .map(|value| value as usize);
        let mut input: Vec<String> = row
            .get("input")
            .and_then(Value::as_array)
            .map(|values| {
                values
                    .iter()
                    .filter_map(Value::as_str)
                    .map(str::to_string)
                    .collect()
            })
            .unwrap_or_else(|| vec!["text".to_string()]);
        if input.is_empty() {
            input.push("text".to_string());
        }
        models.push(ModelEntry { id: id.to_string(), display_name, reasoning, context_window, max_tokens, input });
    }
    Ok(models)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_home(tag: &str) -> PathBuf {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|duration| duration.as_nanos())
            .unwrap_or(0);
        let dir = std::env::temp_dir().join(format!("kilux-providers-{tag}-{}-{nanos}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn seeded_registry_lists_deepseek_with_dsh_models() {
        let registry = Registry::seeded(&temp_home("seed"));
        let views = registry.views();
        assert_eq!(views.len(), 1);
        let view = &views[0];
        assert_eq!(view["id"], "deepseek");
        assert_eq!(view["protocol"], "anthropic-messages");
        assert_eq!(view["models"][0]["id"], "deepseek-flash");
        assert_eq!(view["models"][0]["displayName"], "DeepSeek-V4.1-Flash");
        assert_eq!(view["models"][1]["id"], "deepseek-v4-pro");
        assert_eq!(view["reasoning"]["defaultEffort"], "high");
        assert_eq!(view["reasoning"]["efforts"][3]["id"], "max");
        assert_eq!(view["baseUrl"], "https://api.deepseek.com/anthropic");
        assert_eq!(view["apiKeyEnv"], "DEEPSEEK_API_KEY");
    }

    #[test]
    fn models_view_spans_providers_and_keeps_reasoning() {
        let mut registry = Registry::seeded(&temp_home("models"));
        registry
            .create(&serde_json::json!({
                "id": "local",
                "declared": true,
                "displayName": "Local",
                "protocol": "openai-completions",
                "baseUrl": "http://127.0.0.1:9/v1",
                "models": [{"id": "mock-1"}],
            }))
            .unwrap();
        let models = registry.models_view();
        assert_eq!(models.len(), 3);
        assert_eq!(models[2]["provider"], "local");
        assert_eq!(models[2]["name"], "mock-1");
        assert_eq!(models[0]["reasoning"]["efforts"][0]["name"], "Off");
    }

    #[test]
    fn create_validates_route_and_custom_fields() {
        let mut registry = Registry::seeded(&temp_home("create"));
        assert!(registry.create(&serde_json::json!({"id": "Bad"})).is_err());
        assert!(registry.create(&serde_json::json!({"id": "local", "declared": true})).is_err());
        assert!(registry
            .create(&serde_json::json!({
                "id": "local",
                "declared": true,
                "baseUrl": "https://example.test/v1",
            }))
            .is_err());
        let created = registry
            .create(&serde_json::json!({
                "id": "local",
                "declared": true,
                "displayName": "Local",
                "protocol": "openai-completions",
                "baseUrl": "https://example.test/v1",
                "models": [{"id": "m1", "displayName": "M One"}],
            }))
            .unwrap();
        assert_eq!(created.display_name, "Local");
        assert!(created.declared);
        assert_eq!(registry.resolve("local", "m1", None).unwrap().base_url, "https://example.test/v1");
    }

    #[test]
    fn update_replaces_models_and_clears_the_key() {
        let mut registry = Registry::seeded(&temp_home("update"));
        registry
            .update(
                "deepseek",
                &serde_json::json!({
                    "apiKey": "sk-test",
                    "models": [{"id": "a"}, {"id": "b", "displayName": "B"}],
                    "retryPolicy": {"mode": "always"},
                }),
            )
            .unwrap();
        let provider = registry.get("deepseek").unwrap();
        assert_eq!(provider.api_key.as_deref(), Some("sk-test"));
        assert!(provider.models_customized);
        assert_eq!(provider.models[1].name(), "B");
        assert!(matches!(provider.retry_policy, RetryPolicy::Always { .. }));
        registry
            .update("deepseek", &serde_json::json!({"clearApiKey": true, "resetModels": true}))
            .unwrap();
        let provider = registry.get("deepseek").unwrap();
        assert!(provider.api_key.is_none());
        assert_eq!(provider.models.len(), 2);
        assert!(!provider.models_customized);
    }

    #[test]
    fn resolve_falls_back_to_the_first_model_and_default_effort() {
        let registry = Registry::seeded(&temp_home("resolve"));
        let route = registry.resolve("deepseek", "deepseek-v4-pro", None).unwrap();
        assert_eq!(route.protocol, Protocol::AnthropicMessages);
        assert_eq!(route.base_url, "https://api.deepseek.com/anthropic");
        assert_eq!(route.reasoning.effective(None), "high");
        assert_eq!(route.reasoning.effective(Some("max")), "max");
        assert_eq!(route.reasoning.effective(Some("bogus")), "high");
    }

    #[test]
    fn selected_prefers_the_requested_route_then_the_first_catalog_model() {
        let registry = Registry::seeded(&temp_home("selected"));
        let (provider, model) = registry.selected(Some("deepseek"), Some("deepseek-v4-pro")).unwrap();
        assert_eq!(provider.id, "deepseek");
        assert_eq!(model, "deepseek-v4-pro");
        let (provider, model) = registry.selected(Some("deepseek"), Some("out-of-catalog")).unwrap();
        assert_eq!(provider.id, "deepseek");
        assert_eq!(model, "out-of-catalog");
    }

    #[test]
    fn round_trip_persists_and_reloads() {
        let home = temp_home("roundtrip");
        let mut registry = Registry::load(&home).unwrap();
        registry
            .update("deepseek", &serde_json::json!({"apiKey": "sk-round-trip"}))
            .unwrap();
        let reloaded = Registry::load(&home).unwrap();
        assert_eq!(reloaded.get("deepseek").unwrap().api_key.as_deref(), Some("sk-round-trip"));
    }

    #[test]
    fn built_in_providers_cannot_be_removed() {
        let mut registry = Registry::seeded(&temp_home("remove"));
        assert!(registry.remove("deepseek").is_err());
        registry
            .create(&serde_json::json!({
                "id": "local",
                "declared": true,
                "baseUrl": "https://example.test/v1",
                "models": [{"id": "m"}],
            }))
            .unwrap();
        registry.remove("local").unwrap();
        assert!(registry.get("local").is_none());
    }

    #[test]
    fn addable_excludes_adopted_providers() {
        let mut registry = Registry::seeded(&temp_home("addable"));
        let before = addable(&registry);
        assert!(!before.iter().any(|row| row["id"] == "deepseek"));
        assert!(before.iter().any(|row| row["id"] == "openai"));
        registry
            .create(&serde_json::json!({"id": "openai"}))
            .unwrap();
        let after = addable(&registry);
        assert!(!after.iter().any(|row| row["id"] == "openai"));
    }

    #[test]
    fn derived_key_refs_match_the_route() {
        assert_eq!(derive_key_ref("kimi-coding"), "KIMI_CODING_API_KEY");
        assert_eq!(derive_key_ref("local"), "LOCAL_API_KEY");
    }
}
