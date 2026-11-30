//! kilux-agent — Kilux personal agent (DeepSeek-only).

mod agent;
mod approval;
mod capability;
mod compaction;
mod config;
mod markdown;
mod permission;
mod plugin;
mod preset;
mod prompt;
mod provider;
mod providers;
mod schedule;
mod server;
mod session;
mod settings;
mod skill;
mod tools;

use anyhow::{bail, Context, Result};
use clap::{Parser, Subcommand};
use std::path::PathBuf;

#[derive(Parser)]
#[command(name = "kilux-agent", version, about = "Kilux personal agent (DeepSeek-only)")]
struct Cli {
    #[command(subcommand)]
    cmd: Cmd,
}

#[derive(Subcommand)]
enum Cmd {
    /// Run one task to completion and print the final answer.
    Run {
        /// The task. Quote it when it contains punctuation: `kilux-agent run --yes "..."`.
        #[arg(required = true, num_args = 1..)]
        task: Vec<String>,
        /// Auto-approve every gated action.
        #[arg(long)]
        yes: bool,
        /// Continue an existing session id instead of starting a new one.
        #[arg(long)]
        session: Option<String>,
        /// Run in this directory instead of the configured workspace.
        #[arg(long)]
        cwd: Option<String>,
        /// Print the session id only (for scripts).
        #[arg(long)]
        quiet: bool,
    },
    /// Print the effective configuration and environment findings.
    Doctor,
    /// List recorded sessions, newest first.
    Sessions,
    /// Serve the local HTTP + SSE API (for the WebView front end).
    Serve {
        /// Port to bind on 127.0.0.1; 0 lets the OS pick and prints the real one.
        #[arg(long, default_value_t = 0)]
        port: u16,
        /// Auto-approve gated tool calls (bring-up only; the real flow is the
        /// UI's POST /v1/approvals).
        #[arg(long)]
        auto_approve: bool,
    },
}

/// On Android the agent inherits the launcher's environment, which lacks the
/// Termux prefix. Prepend it so `bash`, `git`, `python3` resolve like they do
/// in a Termux shell.
fn ensure_termux_path() {
    let bin = "/data/data/com.termux/files/usr/bin";
    if !std::path::Path::new(bin).is_dir() {
        return;
    }
    let current = std::env::var("PATH").unwrap_or_default();
    if !current.split(':').any(|entry| entry == bin) {
        std::env::set_var("PATH", format!("{bin}:{current}"));
    }
}

#[tokio::main]
async fn main() {
    ensure_termux_path();
    if let Err(err) = dispatch().await {
        eprintln!("kilux-agent: {err:#}");
        std::process::exit(1);
    }
}

async fn dispatch() -> Result<()> {
    match Cli::parse().cmd {
        Cmd::Run { task, yes, session, cwd, quiet } => run(task, yes, session, cwd, quiet).await,
        Cmd::Doctor => doctor(),
        Cmd::Sessions => sessions(),
        Cmd::Serve { port, auto_approve } => serve(port, auto_approve).await,
    }
}

async fn run(
    task: Vec<String>,
    yes: bool,
    session_id: Option<String>,
    cwd: Option<String>,
    quiet: bool,
) -> Result<()> {
    let mut cfg = config::Config::load()?;
    cfg.auto_yes = yes;
    if let Some(dir) = cwd {
        let path = PathBuf::from(&dir);
        let path = if path.is_absolute() { path } else { cfg.workspace.join(path) };
        if !path.is_dir() {
            bail!("--cwd is not a directory: {}", path.display());
        }
        cfg.workspace = std::fs::canonicalize(&path).with_context(|| format!("resolve {dir}"))?;
    }
    if cfg.api_key.trim().is_empty() {
        bail!("DEEPSEEK_API_KEY is not set (env or ~/.kilux/config.toml [provider] api_key)");
    }

    let state_dir = cfg.state_dir();
    let session = match session_id {
        Some(id) => session::Session::open(&state_dir, &id)?,
        None => session::Session::create(&state_dir, &cfg.workspace)?,
    };
    if !quiet {
        eprintln!("session {} · model {} · workspace {}", session.id, cfg.model, cfg.workspace.display());
    }

    let mut provider = provider::Provider::new(&cfg.base_url, &cfg.model, &cfg.api_key);
    // `--quiet` promises the session id alone on stdout.
    provider.verbose = !quiet;
    let task = task.join(" ");
    let gate = if cfg.auto_yes { approval::auto() } else { approval::console() };
    let result = agent::run(&cfg, &provider, &session, &task, &[], None, gate, None, None).await;
    if quiet {
        println!("{}", session.id);
    }
    result
}

async fn serve(port: u16, auto_approve: bool) -> Result<()> {
    let mut cfg = config::Config::load()?;
    cfg.auto_yes = auto_approve;
    server::serve(cfg, port).await
}

fn doctor() -> Result<()> {
    let cfg = config::Config::load()?;
    println!("kilux-agent {}", env!("CARGO_PKG_VERSION"));
    println!("home        {}", cfg.home.display());
    println!("workspace   {}", cfg.workspace.display());
    println!("sandbox     {}", cfg.default_sandbox.as_str());
    println!("approval    {}", cfg.default_approval.as_str());
    println!("preset      {}", permission::default_preset(&cfg));
    println!("context     {} tokens (compact at {:.0}%, keep {:.0}%)", cfg.context_window, cfg.compact_threshold_ratio * 100.0, cfg.compact_retain_ratio * 100.0);
    println!("model       {}", cfg.model);
    println!("base_url    {}", cfg.base_url);
    println!("api_key     {}", if cfg.api_key.is_empty() { "missing" } else { "set" });
    for tool in ["bash", "git", "python3", "curl", "ssh"] {
        let found = std::env::var_os("PATH")
            .map(|paths| {
                std::env::split_paths(&paths).any(|dir| {
                    let candidate = dir.join(tool);
                    candidate.is_file()
                })
            })
            .unwrap_or(false);
        println!("{:<11} {}", tool, if found { "ok" } else { "not found" });
    }
    Ok(())
}

fn sessions() -> Result<()> {
    let cfg = config::Config::load()?;
    for id in session::Session::list(&cfg.state_dir())? {
        println!("{id}");
    }
    Ok(())
}
