# DeepSeek Harness × Termux 源码分析报告

- **分析对象**
  - `refs/deepseek-harness-master/` — DeepSeek Harness（下称 DSH）monorepo，根 `package.json` 版本 `0.2.3-alpha.2`，约 2.3 万文件 / 229 MB
  - `refs/termux-app-master/` — Termux Android 应用，`versionName 0.118.0` / `versionCode 118`，346 文件 / 4.4 MB
- **分析目的**：判断「把 DSH 这个 AI Agent 跑进 Android / Termux」在代码层面到底卡在哪，以及最小可行路径
- **分析方法**：两仓库全文通读 + 关键路径逐文件核对 + 对已安装的 npm 版 `@deepseek-ai/dsh@0.2.2-rc.5` 做二进制/依赖实测
- **证据标记**：`【已核对】` = 本次逐行看过代码；`【实测】` = 在本机对安装产物做过命令验证；`【推断】` = 由代码逻辑推出但未在 Android 上运行验证

> **配套文档**：[DSH-Termux-已验证实现记录.md](DSH-Termux-已验证实现记录.md) —— 记录了真机验证通过的落地方案（glibc interpreter 重定向 + 官方 Node + 8 条 Android 补丁）。凡与本报告结论冲突处，以该文档为准，差异对照见其第十一节。

---

## 一、结论速览

### 1.1 一句话

DSH 是一棵**由 Cordis 插件树装配出来的 Node 24 应用**，它对「原生模块 = 预编译 glibc/musl 二进制」这一点是硬依赖；Termux 是**跑在 Android bionic libc 上的、靠 `targetSdkVersion=28` 换取「可在 `$PREFIX` 里 exec 任意 ELF」特权**的终端模拟器。两者的冲突不在 UI，而在 **libc 与 exec 模型**。

### 1.2 五个关键判断

1. **DSH 没有 Android 支持，也没有任何 Android 交付物**：`grep -ri termux|bionic` 在全仓 TypeScript/JSON/MD 中 0 命中；Python wheel 与 SEA 单文件只出 linux/macos/win 三平台。
2. **启动链路上有两处「非可选」原生依赖**：`node-addon-require-builtin`（启动即用，插件解析拦截）与 `@deepseek-ai/node-addon-system/flock`（写会话即用）。二者都只有 glibc/musl 预编译，**没有 bionic 版本**。
3. **DSH 的进程沙箱在 Android 上几乎必然不可用**：Linux 链是 `bwrap → landlock`，而 `landlock-run` 的授权参数里硬编码了 `/tmp`，Android 无 `/tmp` → 启动器直接 exit 125；且全链不可用时**fail-closed**（拒绝执行命令，而不是降级放行）。
4. **Termux 的 `targetSdkVersion=28` 不是懒，是命门**：Android 10+ 对 `targetSdk≥29` 的应用禁止从可写数据目录 `execve`，而 Termux 的整个包管理体系就是「把 ELF 放进 `/data/data/com.termux/files/usr/bin` 再 `execvp`」。一旦提到 29，Termux 立刻残废。
5. **最短可行路径不是移植 DSH，而是换 libc 环境**：在 Termux 里用 `proot-distro` 起一个 Debian/Ubuntu（glibc），在里面装 Node 24 + `@deepseek-ai/dsh`，所有预编译原生模块立刻可用；Android 侧只负责「起进程 + WebView 指向 127.0.0.1:3080」。

### 1.3 硬阻塞矩阵

| 编号 | 阻塞点 | 证据 | 后果 | 绕法难度 |
|---|---|---|---|---|
| **P0-a** | `node-addon-require-builtin` 无 bionic 构建，且启动必经 | `apps/cli/package.json:102`；安装产物只有 `node-addon-require-builtin-linux-x64-gnu`；`packages/boot/app-boot/src/profile-resolution/service.ts:70` 无 try/catch 调 `installRuntimeInterception()` | 插件树一行都加载不了 | 高（换 libc / 重编 / 打补丁） |
| **P0-b** | POSIX `flock` addon 无 bionic 构建 | `native/system/packages/entry/src/flock.ts:20-27`：按 `glibcVersionRuntime` 有无选 `glibc/` 或 `musl/`，Android 两者皆非 → 选 musl → 加载失败 | 任何 session 的写租约失败 → 无法建/写会话 | 中（单进程可用内存锁/O_EXCL 替代） |
| **P1-a** | 进程沙箱链在 Android 不可用且 fail-closed | `packages/sandbox/sandbox-local/src/index.ts:178-184`（`linux: ['bwrap','landlock']`）、`:548` 抛 `SandboxUnavailableError`；`profiles.ts:31-36` 的 landlock 授权含 `/tmp` | 默认 `workspace-write` 下模型没有 shell | 低（`DSH_PERMISSION_MODE=danger-full-access` 可整体绕过，见 `packages/shell/bash-sandbox/src/index.ts:92-96`） |
| **P1-b** | `node-pty` 预编译是 glibc 动态库 |【实测】`node-pty/prebuilds/linux-x64/pty.node` 的 `DT_NEEDED` = `libc.so.6 / libstdc++.so.6`，符号版本最高 `GLIBC_2.28` | terminal 工具 / 持久 bash 不可用（`SUBPROCESS_PTY_UNAVAILABLE`） | 中（源码 `node-gyp rebuild`，需验证 bionic 的 `forkpty`） |
| **P2-a** | `sharp` 预编译 glibc | `packages/attachment/attachment-local/src/sharp.ts:7` 惰性 require | 图片附件/`read_image` 失败，不影响启动 | 低（Termux 有 `libvips` 可源码装） |
| **P2-b** | Node 版本门槛 `^24.22.3 \|\| >=26.13.1` | 根 `package.json` engines；用了 `import.meta.main`、`node:sqlite`、zstd | Termux 的 nodejs 若低于 24.22.3 官方不支持 | 低（Termux 的 nodejs 包通常就是 24.x，需实测小版本） |
| **P2-c** | 运行时体积约 1.2 GB / 626 个包目录 |【实测】本机安装的 `0.2.2-rc.5` 闭包 | 手机上 `npm i -g` 慢、磁盘压力大 | 中（可裁剪 bundle） |
| **P3** | Android 12+ phantom process 限制 | Termux `README.md:20`、`PhantomProcessUtils.java:14-43` | node 子进程超 32 个或高 CPU 会被系统杀 | 中（adb 改 `max_phantom_processes`，或减少子进程） |

---

## 二、DSH 代码地图

### 2.1 顶层结构【已核对】

```
refs/deepseek-harness-master/
├── apps/            # 6 个应用：cli(唯一官方启动器) / web(前端壳) / desktop / desktop-host / desktop-publisher / plugin-market-generator
├── packages/        # 55 个分组、397 个 package，产品本体
├── vendor/          # 9 个被重新 scope 成 @deepseek-ai/* 的 Cordis 框架源码（cordis/loader/include/group/timer/hmr/logger-console/cosmokit/schemastery）
├── native/system/   # 唯一的原生代码：Landlock 启动器 + flock 绑定 + 平台预编译包
├── python/          # sdk（Python 客户端）+ sdk-runtime（把 dsh CLI 打成单文件可执行）
├── docs/            # 架构、子系统、config catalog、tool catalog（多为生成物）
├── scripts/         # 约 100 个 build/verify 门禁脚本
└── website/         # 文档站
```

### 2.2 apps 各自职责【已核对】

| 目录 | 职责 | 关键证据 |
|---|---|---|
| `apps/cli` | npm 包 `@deepseek-ai/dsh`，`bin` = `lib/bin.js`，**唯一受支持的 Node 应用入口** | `apps/cli/package.json:2-5`、`apps/cli/README.md:5` |
| `apps/web` | 只是 Vite 前端壳，产出 `dist/`，发布成 `@deepseek-ai/dsh-web-frontend` | `apps/web/package.json:3` |
| `apps/desktop` | Electron 壳，负责打包/签名/更新 | `docs/architecture.md:53-58` |
| `apps/desktop-host` | Electron 主进程里的 Host：调 CLI profile runner + 完整 Web 应用 | `apps/desktop-host/src/index.ts:1` |
| `apps/plugin-market-generator` | 独立 Node 小工具，生成插件市场 `index.json`，**不是 Cordis 应用** | `apps/plugin-market-generator/README.md:5` |

### 2.3 packages 中与运行时强相关的分组【已核对】

`core`（session / system-prompt / tools / agent / agent-loop / scope）、`llm`、`session`、`session-query`、`shell`、`subprocess`、`terminal`、`sandbox`、`fs`、`jobs`、`boot`（app-boot / plugin-manager / hmr）、`bundle`（base / web-app / headless / sdk-app / sdk-minimal / acp-app）、`preset`、`host`、`client`、`api`、`ptc-runtime`、`interaction`（approval / ask_user_question）、`storage`、`settings`、`credentials`、`account`、`skill`、`web`、`mcp`、`subagent`、`workflow`、`extensions`、`util`。

其余（`browser-use`、`computer-use`、`cua`、`feishu`、`dingtalk`、`notion`、`linear`…）是可选集成，不进最小运行时。

### 2.4 native/system 到底编了什么【已核对】

只有两个产物，平台只有 darwin/linux 的 x64/arm64：

```json
// native/system/packages/linux-arm64/prebuilds.json
{ "binaries": [
  { "tool": "landlock-run", "kind": "static-musl", "path": "bin/landlock-run" },
  { "tool": "flock", "kind": "node-api", "napi": 8, "libc": "glibc", "path": "bin/glibc/system.node" },
  { "tool": "flock", "kind": "node-api", "napi": 8, "libc": "musl",  "path": "bin/musl/system.node" } ] }
```

- **没有** pty、文件监听、进程快照 addon。`landlock-run` 是纯 C11 + 静态 musl，只依赖 libc 与内核 syscall（`native/system/packages/entry/src/main.c:1-35`）
- Linux 进程枚举走 `/proc`；Windows 进程快照靠 `koffi` 调 `tlhelp32`（`packages/subprocess/subprocess-local/src/linux-execve.ts:7`、`win32-process/src/koffi.ts:3`）

### 2.5 python/

- `python/sdk`：客户端 SDK，与运行时之间走 **换行分隔的 JSON-RPC over stdio**（`python/README.md:5`）
- `python/sdk-runtime`：把 `dsh` CLI 用 `@yao-pkg/pkg` 打成 SEA 单文件 + `-rg` 伴随文件，平台只有 `linux-x64/linux-arm64/macos-*/win-x64`（`python/sdk-runtime/platforms.json`）——**没有 Android**

---

## 三、DSH 启动链路

### 3.1 从命令到插件树【已核对】

```
dsh [web|headless|sdk|acp] [flags]
 └─ apps/cli/src/bin.ts:26  runCli()
     ├─ parseDshArgs()                      // 只解析 launcher 自己的 flag，其余透传给 app 插件
     │   └─ args.ts:206-209                 // `dsh web` 等价于 `dsh --profile web`
     └─ apps/cli/src/profile-boot.ts:279  runProfile()
         ├─ prepareProfile()                // 准备 $DSH_HOME/profiles/<name>，每次把根 cordis.yml 重写成 []
         │   └─ profile-boot.ts:192-198
         └─ packages/boot/app-boot/src/index.ts:1268  boot()
             ├─ ctx.plugin(Loader)          // Cordis 加载器
             ├─ mountRootInclude()          // index.ts:760-801，挂 `cordis:include`，config = { path, patches }
             └─ auditStartupEntries()       // index.ts:968-979，校验必需 entry id 是否齐
```

必需 entry id 白名单（`app-boot/src/index.ts:968-979`）：`agent-loop`、`tool-executor-native`、`tool-executor-ptc`、`webserver`、`web-runtime`、`modules`、`connection`、`headless-runner`、`acp`、`sdk-jsonrpc-server`。

### 3.2 profile 与层序【已核对】

**profile = 一个命名组合**，存在 `$DSH_HOME/profiles/<name>/`：`package.json` 里 `dsh.profile.bundles` 决定叠哪些 bundle，`cordis.patch.yml` 放用户补丁。

装配顺序（`apps/cli/src/profile-boot.ts:209-215`、`packages/boot/app-boot/src/profile.ts:4-14`）：

```
空 entry 列表
 → profile.bundles 顺序应用每个 bundle 的 patch 列表
 → profile 自己的 cordis.patch.yml
 → $DSH_HOME/cordis.patch.yml（home 层，优先级高于 per-profile）
 → --patch 覆盖层
 → 遥测开关
```

内置 5 个模板（`packages/util/official-bundles/src/bundles.ts:10-27`）：

| profile | 组成 | 用途 |
|---|---|---|
| `web` | `dsh-base` + `dsh-web-app` | 浏览器 GUI + API 服务（**Android WebView 的目标**） |
| `headless` | `dsh-base` + `dsh-headless` | 一次性执行，无端口，`--json` 出事件流 |
| `sdk` | `dsh-base` + `dsh-sdk-app` | **stdio NDJSON JSON-RPC**，给外部程序当后端（**App 集成的首选**） |
| `sdk-minimal` | 独立 bundle | 极简显式树，不套 base |
| `acp` | `dsh-base` + `dsh-acp-app` | 标准 ACP v1，自动化通道 |

`desktop` 这个名字被 Electron 预留，不能用 `--profile desktop` 直接起。

### 3.3 Web 服务面【已核对】

```yaml
# packages/bundle/web-app/cordis.patch.yml:194-201
- id: webserver
  name: '@deepseek-ai/dsh-host-webserver'
  inject: [webStartup]
  config:
    host: !!js ctx.webStartup.host ?? '127.0.0.1'
    port: !!js ctx.webStartup.port ?? 3080
```

- 默认 **只绑 `127.0.0.1:3080`**，且**拒绝通配地址**（`packages/bundle/web-app/src/startup.ts:65`）
- 可选 `--host / --port / --public-url / --trusted-host / --tls-cert / --tls-key / --no-open`（`startup.ts:65-70`）
- 路由由插件注册：`/api`（Typert RPC + `WebSocket /api/remote.mux`）、`/plugins/<id>/client.js`、`/connect`（launch-token 换 Cookie 303）、`/`（SPA），未匹配落 SPA fallback
- 前端 index 是**每请求渲染**并注入 `window.__DSH_BOOT__`（`packages/bundle/web-app/src/index.ts:126`、`packages/context/harness-dev-context/src/index.ts:49`）

> 对 Android 的含义：WebView 直接载入「`dsh web` 启动时打印的那个带 token 的 URL」即可，不要在 App 里自己当静态站托管 dist——`__DSH_BOOT__` 与 `/plugins/*/client.js` 必须由 Host 现场提供。

### 3.4 为什么 apps/web 不能独立部署

`apps/web` 的 Vite 产物没有 boot 注入，只有 `dsh web` 的 Host 会把 `window.__DSH_BOOT__` 写进 HTML。官方支持的替代方案是**反向代理**（`--public-url` + `--trusted-host`，见 `docs/user/guide/public-deployments.md:5`），而不是纯静态托管。

---

## 四、DSH 核心运行时

### 4.1 agent 主循环【已核对】

- `packages/core/agent-loop/src/index.ts:290` `class AgentLoop extends Service implements AgentFactory`，服务键 `ctx.agentLoop`
- `packages/core/agent-loop/src/agent.ts:111` `class ReactLoopAgent implements Agent`，`:323` `private async turn()`
- **turn = 0..n 个 step，step = 一次模型请求 + 它发起的工具调用**；驱动源是 Agent inbox（消息队列）+ waterfall 事件
- 关键事件（`docs/architecture.md:87-109`）：`turn/start → step/start → agent/pre-step → agent/request → llm/stream → tool/call* → tools/pre-execute|execute|post-execute → tool/result* → step/end → agent/turn-stopping → turn/end`

### 4.2 session 持久化【已核对】

- 根目录：`$DSH_HOME/sessions`（默认 `~/.dsh/sessions`），`dshHomePath('sessions')`（`packages/bundle/base/cordis.patch.yml:142-145`）
- 布局：`--<规范化 cwd>--/<编码后 session-id>/session.v<N>.jsonl[.zstd]`
- 当前逻辑格式 `SESSION_FORMAT_VERSION = 4`（`packages/core/session/src/types.ts:90`），即 `session.v4.jsonl(.zstd)`；README 的示例列到 v3 是已发布历史版本
- 压缩：默认 zstd（走 `node:zlib` 的 zstd）；写租约 = 同目录 `session.lock` 上的 **POSIX `flock(2)`**（`packages/session/session-persistence-jsonl/src/lease.ts:1-32`）
- 另有 `session-query-sqlite` 用 **`node:sqlite` 内置模块**建索引（`packages/session-query/session-query-sqlite/src/index.ts:9`）——这个不是原生依赖，是好事

### 4.3 LLM 适配【已核对】

- `packages/llm/llm/src/index.ts:336` `class LlmRuntime extends TypertRemoteService`（`ctx.llm`）+ `:190` `abstract class LlmAdapter`
- provider 实现：`llm-deepseek-api-key`、`llm-deepseek-account`、`llm-pi-ai`

### 4.4 工具注册与审批【已核对】

- `ctx.tools.register(defineTool({ name, description, parameters, output, execute }))`：注册即进入 system-prompt 的 schema 装配（`packages/core/tools/src/index.ts:128`、`schema.ts:555`）
- 执行走统一 pipeline：`tools/pre-execute → execute → tools/post-execute`（`pipeline.ts:201`），`ask` 决策交给 `ctx.approval.request()`（`pipeline.ts:457-470`）
- **无审批应答者时 fail-closed**，返回 unavailable

---

## 五、工具、沙箱、原生依赖

### 5.1 两种执行器【已核对】

| 执行器 | 模型看到什么 | 说明 |
|---|---|---|
| `tool-executor-native`（默认） | 每个可见工具直接可调 | 并行安全调用可重叠，排他调用形成屏障 |
| `tool-executor-ptc` | 只有 `run_code` | 在生成的 TS SDK 程序里回调工具 |

base 两个都挂，preset 决定哪个生效（`standard` = native）。

### 5.2 shell：按平台硬分支，不按可用性探测【已核对】

```yaml
# packages/bundle/base/cordis.patch.yml:255-263
- id: bash-sandbox
  disabled: !!js process.platform === 'win32'
- id: pwsh-sandbox
  disabled: !!js process.platform !== 'win32'
```

非 win32（**含 Android/Linux**）一律走 bash 族，命令形如 `bash -c <cmd>`（`packages/shell/bash-local/src/index.ts:188`），从 PATH 解析 `bash`。Termux 的 PATH 里有 `/data/data/com.termux/files/usr/bin/bash`，这一层**没问题**。

### 5.3 terminal 依赖 node-pty【已核对 + 实测】

- `packages/subprocess/subprocess-local/src/index.ts:55` `createLazyRequire('node-pty')`，`:57-63` 失败抛 `SUBPROCESS_PTY_UNAVAILABLE`
- `packages/terminal/terminal-bash/src/session.ts:237` `class LocalPtySession`
- **实测**：`node-pty/prebuilds/linux-x64/pty.node` 的 `DT_NEEDED` 是 `libutil.so.1`、`libstdc++.so.6`、`libgcc_s.so.1`、`libpthread.so.0`、`libc.so.6`，符号版本最高 `GLIBC_2.28` → **bionic 上无法 dlopen**

### 5.4 进程沙箱：Linux = bwrap → Landlock，全不可用则 fail-closed【已核对】

```ts
// packages/sandbox/sandbox-local/src/index.ts:178-184
const PLATFORM_CHAINS = { linux: ['bwrap', 'landlock'], darwin: ['seatbelt'], win32: ['windows-acl'] }
// :548
if (this.selectedRunner === 'unavailable') throw new SandboxUnavailableError(mode)
```

Landlock 的授权参数（`packages/sandbox/sandbox-local/src/profiles.ts:31-36`）：

```ts
const readWrite = ['/dev/null']
if (policy.mode === 'workspace-write') readWrite.push('/tmp', ...workspaceWritableRoots(policy))
return landlockGrantArgs({ readOnly: ['/'], readWrite })
```

- bwrap 需要**非特权 user namespace**，Android 常态关闭
- landlock-run 需要内核启用 Landlock LSM；即使启用，**授权路径 `/tmp` 在 Android 不存在**，launcher 打不开规则路径 → 按契约 exit 125
- 全链不可用 → `SANDBOX_UNAVAILABLE`，命令**根本不执行**

文件侧：`fs-sandbox` 按 `ctx.sandboxPolicy` 拦截写（`packages/fs/fs-sandbox/src/index.ts:161,175` 抛 `FS_SANDBOX_DENIED`），默认策略来自 `DSH_PERMISSION_MODE`（base patch `:252`，默认 `workspace-write`）。

**关键逃生阀**：`DSH_PERMISSION_MODE=danger-full-access` 时，`bash-sandbox` 直接 `super.execute()` 绕过所有 runner（`packages/shell/bash-sandbox/src/index.ts:92-96`）。Android 上很可能必须用它。

### 5.5 原生依赖全景【已核对 + 实测】

| 依赖 | 形式 | 是否启动必需 | bionic 可用性 |
|---|---|---|---|
| `node-addon-require-builtin` | N-API addon，平台包 `linux-{x64,arm64}-{gnu,musl}` | **是**（`app-boot/src/profile-resolution/service.ts:70`） | ❌ 无 bionic 目标 |
| `@deepseek-ai/node-addon-system/flock` | N-API addon，`glibc/` 与 `musl/` | **是**（写 session 时） | ❌ 无 bionic 目标 |
| `landlock-run` | 静态 musl 可执行 | 仅在沙箱模式下 | 二进制本身可跑（静态），但 Landlock/`/tmp` 不一定满足 |
| `node-pty` | 预编译 glibc `.node` | 否（惰性） | ❌ 需源码重编 |
| `sharp` | 预编译 glibc `.node` | 否（惰性） | ❌ 需源码/改用 libvips |
| `@vscode/ripgrep` | 平台包里的**静态二进制** | 否（glob/grep 用） | ✅ 大概率可直接跑 |
| `koffi` | FFI，Linux 只用于 execve bootstrap | 否（失败仅 PGML 降级） | ⚠️ 未验证 |
| `node:sqlite` / `node:zlib` zstd | Node 内置 | 部分是 | ✅ 取决于 Termux node 编译选项 |

【实测】本机安装的 `@deepseek-ai/dsh@0.2.2-rc.5` 闭包里有 19 个 `.node`，分布：`node-pty`(8)、`libreoffice-kit`(4)、`koffi-linux-x64`(2)、`node-addon-system-linux-x64`(2)、`sherpa-onnx-linux-x64`(1)、`node-addon-require-builtin-linux-x64-gnu`(1)、`@img/sharp-linux-x64`(1)。

### 5.6 require-builtin 在 Termux 上会怎么选【已核对，结论为推断】

`node-addon-native-custom-loader` 的 libc 判定顺序（`lib/index.js:266-300`）：

1. 看 `process.execPath` 的 ELF interpreter：是 `ld-musl-*` → musl，`ld-linux*` → glibc
2. 看 `/proc/self/maps`：`/libc.so.6` → glibc，`ld-musl` → musl
3. 兜底看 `process.report.header.glibcVersionRuntime`，**没有就当 musl**

Android 上：node 的 interpreter 是 `/system/bin/linker64`（两者都不是），maps 里是 `/apex/com.android.runtime/.../bionic/libc.so`（两者都不匹配）→ 兜底 → **选 musl** → 尝试加载 `node-addon-require-builtin-linux-arm64-musl` 的 `.node`。

这个 musl `.node` 在 bionic 上能否 `dlopen` 成功，取决于 bionic linker 是否接受它的 `DT_NEEDED`（musl 目标的 soname 是 `libc.so`）与符号版本匹配——**属于必须实机验证的灰区**，但从「无官方 bionic 产物」这点看，不能作为可依赖路径。

---

## 六、Termux App 代码地图

### 6.1 四模块与依赖链【已核对】

```groovy
// settings.gradle:1
include ':app', ':termux-shared', ':terminal-emulator', ':terminal-view'
```

- `:app` — UI（`TermuxActivity`）、前台服务（`TermuxService`）、安装器（`TermuxInstaller`）、`RunCommandService`、设置项
- `:termux-shared` — 常量（`TermuxConstants`）、执行框架（`AppShell`）、socket、插件协议、文件工具
- `:terminal-view` — `TerminalView` 渲染层（`api project(':terminal-emulator')`）
- `:terminal-emulator` — VT 解析（`TerminalEmulator`）+ PTY JNI（`JNI.java`、`termux.c`）

依赖方向：`app → terminal-view → terminal-emulator`，`app → termux-shared → terminal-view`。

### 6.2 构建参数【已核对】

```properties
# gradle.properties:18-21
minSdkVersion=21
targetSdkVersion=28
ndkVersion=29.0.14206865
compileSdkVersion=36
```

- AGP 8.13.2 / Gradle 9.2.1 / JDK 17（`build.gradle:7`、`.github/workflows/debug_build.yml:24-28`）
- ABI：`x86, x86_64, armeabi-v7a, arm64-v8a`；debug 分 ABI APK，release 默认 universal（`app/build.gradle:69-77`、`:23`）
- 全部 native 走 **ndkBuild**（`app/build.gradle:109-113`、`terminal-emulator/build.gradle:32-35`），无 CMake

### 6.3 三个 native 产物【已核对】

| 库 | 源码 | 作用 |
|---|---|---|
| `libtermux.so` | `terminal-emulator/src/main/jni/termux.c` | `open("/dev/ptmx")` + `fork()` + `setsid()` + `dup2` + `execvp`（`termux.c:36,65,78,80-85,108`） |
| `libtermux-bootstrap.so` | `app/src/main/cpp/termux-bootstrap.c` + `termux-bootstrap-zip.S` | 把 bootstrap zip 用 `.incbin` 编进 `.so`，JNI `getZip()` 取出 |
| `liblocal-socket.so` | `termux-shared/src/main/cpp/local-socket.cpp` | AF_UNIX 服务端（`termux-am` socket） |

---

## 七、Termux 启动、进程模型与外部接口

### 7.1 bootstrap 机制【已核对】

- **不在仓库里**：`bootstrap-*.zip` 被 `.gitignore` 忽略，构建期由 Gradle 下载
- 下载任务（`app/build.gradle:190`、`:218-243`）：
  - URL：`https://github.com/termux/termux-packages/releases/download/bootstrap-<version>/bootstrap-<arch>.zip`
  - 版本 `2026.02.12-r1+apt.android-7`（aarch64/arm/i686/x86_64 各带固定 sha256）
  - `javaCompile` 依赖 `downloadBootstraps`（`:239-243`）→ 本地构建**必须联网**
- 运行时安装（`TermuxInstaller.java:154-217`）：解压到 `files/usr-staging` → 按 `SYMLINKS.txt`（分隔符 `←`）建链接 → 对 `bin/` 等路径 `chmod 0700` → `renameTo($PREFIX)` 原子切换
- `$PREFIX` 常量（`TermuxConstants.java:581-601`）：`/data/data/com.termux/files/usr`

### 7.2 进程模型【已核对】

- `TermuxService`（`app/src/main/java/com/termux/app/TermuxService.java:68`）是单进程前台 Service，`LocalBinder` 不跨进程；`onCreate`/`onStartCommand` 都 `startForeground()`（`:206`）
- 会话创建：`createTermuxSession(...)`（`:565`）与后台任务 `createTermuxTask(...)`（`:458`）
- 前台终端走 JNI：`TerminalSession` 调 `JNI.createSubprocess(...)`（`terminal-emulator/.../JNI.java:26`），C 侧 fork+exec（`termux.c:65-108`）
- I/O：reader 线程 → `mProcessToTerminalIOQueue` → `mEmulator.append()` → `TerminalView.onScreenUpdated()`
- 环境变量：`TermuxShellEnvironment`（`termux-shared/.../TermuxShellEnvironment.java:78-92`）给 `HOME/PREFIX/TMPDIR/PATH`，并 `remove(LD_LIBRARY_PATH)`
- **保活注意**：wakelock 只在收到 `ACTION_WAKE_LOCK` 时获取；session/task 全空且无 wakelock 时服务会 `requestStopService()` 自杀（`:852-859`）→ 内置 Agent 必须自己挂前台 Service 或显式加锁

### 7.3 外部调用接口：RUN_COMMAND【已核对】

- `RunCommandService`，`exported=true`，受 `com.termux.permission.RUN_COMMAND`（dangerous）保护（`AndroidManifest.xml:16,200-207`）
- action = `com.termux.RUN_COMMAND`；**双重开关**：系统权限 + `~/termux.properties` 的 `allow-external-apps=true`（默认 false，`TermuxPluginUtils.java:457-467`）
- **有回调**：`EXTRA_PENDING_INTENT` 回传 result Bundle（stdout/stderr/exitCode/err/errmsg，单条约 100 KB 截断，`DataUtils.java:19`）；也可用 `EXTRA_RESULT_DIRECTORY` 落盘
- 可选 runner：`terminal-session`（默认，走 PTY）或 `app-shell`（无 PTY，`Runtime.exec` + StreamGobbler）
- 可执行文件**没有路径白名单**，只校验「是常规文件 + 权限够」→ `$PREFIX/bin/node`、`/system/bin/sh` 都能调
- 另一条通道：`$PREFIX/bin/termux-am` 连 `$PREFIX/../termux-am/am.sock`，`AmSocketServer` 在进程内执行 `am`，回包 `exit_code\0stdout\0stderr\0`

### 7.4 后台任务的 exec 路径【已核对】

`AppShell.java:128-136,179-180`：`Runtime.getRuntime().exec(commandArray, environmentArray, new File(cwd))`，stdout/stderr 由 `StreamGobbler` 收集。**这条路径不需要 PTY**，是「App 内起 node 服务」最轻的接入点。

---

## 八、Android 侧硬约束

### 8.1 `targetSdkVersion=28` 是命门【已核对 + 官方注释】

- Termux 把 ELF 放 `/data/data/com.termux/files/usr/bin` 并 `chmod 0700` 后 `execvp`（`TermuxInstaller.java:197-201`、`termux.c:108`）
- Android 10+ 对 `targetSdk≥29` 的应用**禁止从可写数据目录 execve** → 提到 29 等于废掉整个包管理体系
- 仓库里**没有任何 W^X/nativeLibraryDir 兼容代码**（全仓无 `nativeLibraryDir`、无 `execve` 调用）；README 只有一条 wiki 外链
- 对基于 Termux 做产品的影响：**必须永久留在 targetSdk 28**（F-Droid 可接受，Google Play 不接受——Google Play 版是另一个仓库、另一套改动）
- 若某天必须上 29+，唯一出路是把可执行文件放进 APK 的 `nativeLibraryDir`（`extractNativeLibs=true` 的 `lib/` 目录）再 exec，或改 in-process（nodejs-mobile）

### 8.2 Android 12+ phantom process【已核对注释】

`PhantomProcessUtils.java:14-43`、`README.md:20`：Android 12+ 会杀掉超过 32 个的 phantom 子进程，以及占用过量 CPU 的进程。node + tsc + ripgrep + bash 很容易踩到。规避需 `adb shell device_config put activity_manager max_phantom_processes 2147483647`（用户侧）或减少并发子进程（产品侧）。

### 8.3 其他

- 存储：`READ/WRITE_EXTERNAL_STORAGE` + `MANAGE_EXTERNAL_STORAGE` + `requestLegacyExternalStorage=true`（`AndroidManifest.xml:24-26,46`）；`~/storage/*` 是 `TermuxInstaller` 手工建的 symlink（`:299-329`）
- 包可见性：调用方 `targetSdk≥30` 时需 `<queries><package android:name="com.termux"/></queries>`，否则 RUN_COMMAND 被 BLOCKED（`TermuxUtils.java:147-160` 注释）
- 前台服务：manifest 未声明 `foregroundServiceType`——因为 targetSdk 28 才免于 Android 14 的强制要求
- `sharedUserId="com.termux"` 已随 API 29 废弃；插件必须同签名

---

## 九、交集分析：DSH 跑在 Android 上，究竟卡在哪

### 9.1 启动阶段就会失败的 P0

```
dsh → runCli → runProfile → boot → ctx.plugin(PluginPackages)
                                   └─ new PluginPackagesService()
                                       └─ installRuntimeInterception()   ← 无 try/catch
                                           └─ require('node-addon-require-builtin')
                                               └─ 选 linux-arm64-musl 的 .node → dlopen
```

- 若 dlopen 失败 → 异常冒泡 → **插件树一个都没挂上**，连 `--dump-config` 都可能挂
- 即使侥幸加载成功，下一步写 session 又需要 `flock` addon（同样无 bionic 产物）
- 这两点是「原生 Termux 直接 `npm i -g @deepseek-ai/dsh`」路径的真正拦路虎，**不是 UI 或前端问题**

### 9.2 跑起来之后的 P1

| 能力 | Android 上会发生什么 | 对策 |
|---|---|---|
| `bash` 工具（默认 workspace-write） | 沙箱链不可用 → `SANDBOX_UNAVAILABLE`，命令不执行 | `DSH_PERMISSION_MODE=danger-full-access`（base patch `:268` 同时把 approval 变 `never`） |
| `fs` 写工具 | `fs-sandbox` 只做路径围栏，不依赖 runner，**可用** | 保持默认即可 |
| terminal 工具 / 持久 bash | `node-pty` 加载失败 → `SUBPROCESS_PTY_UNAVAILABLE` | 源码重编 node-pty，或不挂 terminal 相关 entry |
| 图片附件 | `sharp` 加载失败 | 源码装 sharp / 不挂 attachment 图像路径 |
| `glob`/`grep` | `@vscode/ripgrep` 是静态二进制，大概率可用 | 无需处理 |
| 会话全文检索 | `node:sqlite` 需 Node 编译进 SQLite | 用 Termux 官方 nodejs（带 sqlite）或降级 |

### 9.3 结论

- **「在 Termux 里直接跑官方 npm 包」不是可维护路线**：要同时解决两个 bionic addon，每次 DSH 升级都要重来
- **「换 glibc 环境」是成本最低的正确解**：proot 里所有预编译产物（require-builtin gnu、flock glibc、node-pty、sharp、koffi）立刻可用
- **「改 Android App 形态」与「换 libc」正交**：可以先用 proot 跑通，再决定是包一层 WebView 壳，还是做真正的 Termux 定制版

---

## 十、三条落地路线

> **⚠️ 2026-11-26 更新（结论修正）**：本章路线 A（proot-distro）已被**真机验证过的方案**取代 —— 见配套文档 [DSH-Termux-已验证实现记录.md](DSH-Termux-已验证实现记录.md)。
> 实际可行做法是：`pkg install glibc-repo glibc glibc-runner` → 下载**官方 Node linux-arm64** → `patchelf --set-interpreter $PREFIX/glibc/lib/ld-linux-aarch64.so.1` → 直接 exec node。**不需要 proot，不需要重编任何原生模块**；glibc Node 会让 npm 自动解析全部 `*-linux-arm64-gnu` / `glibc` 预编译产物，本报告中的 P0-a、P0-b、P1-b、P2-a 因此全部消解。
> 本章保留，作为备选方案的对照与「若 interpreter 路线不可行」的退路。

### 路线 A：proot-distro + glibc Node（已被下面的已验证方案取代）

```
Termux
 └─ pkg install proot-distro
 └─ proot-distro install debian
 └─ proot-distro login debian
     └─ 装 Node 24.22.3+（nodesource / nvm）
     └─ npm i -g @deepseek-ai/dsh
     └─ dsh web --no-open --port 3080
```

- **解决**：P0-a、P0-b（gnu/glibc 产物直接可用）、P1-b（node-pty glibc 预编译）、P2-a（sharp）、P2-c 的兼容性
- **不解决**：bwrap（proot 里仍无 user namespace）；landlock 取决于**宿主内核**是否启用，且 proot rootfs 里有 `/tmp` → 有机会可用，不行就 `danger-full-access`
- **代价**：多一层 syscall 翻译（I/O 与启动变慢）、proot 内外的文件互操作要规划、phantom process 限制仍在
- **验收**：`dsh --help`、`dsh web` 能起来、WebView 能打开、`bash` 工具能执行一条命令

### 路线 B：原生 Termux + 自建 bionic 原生模块

需要自己产出的东西：

1. `node-addon-require-builtin` 的 bionic 版（源码在独立仓库 `dsh-node-addon-require-builtin`，用 NDK clang + Node headers 重编，并让加载器认 `android` 平台）
2. `flock` 的 bionic 版（`native/system/packages/entry/src/flock.c` 用 `-shared -fPIC -I$PREFIX/include/node` 编一个 `system.node` 即可；或直接把 `SessionWriteLease` 改成单进程内存锁）
3. `node-pty` 源码 `node-gyp rebuild`（Termux 有 clang/python；需验证 bionic 的 `forkpty`）
4. `landlock-run`：要么给 `landlockProfileArgs` 去掉 `/tmp`（打补丁），要么完全不进沙箱模式

- **优点**：无 proot 开销，`$PREFIX` 生态原生
- **缺点**：每次 DSH 升级都要跟着重编/打补丁；`require-builtin` 属于「改上游加载器」级别的工作
- **验收**：`node -e "require('node-addon-require-builtin')"` 成功、创建并写入一个 session 成功

### 路线 C：定制 Termux App（真正的产品化）

三种嵌入方式（按改动量排序）：

| 方式 | 做法 | 改动 | 风险 |
|---|---|---|---|
| **C1 复用 TermuxService**（推荐） | 新增 `AgentActivity`（WebView）+ `bindService(TermuxService)` → `createTermuxSession("$PREFIX/bin/node", {...})` 或 `createTermuxTask(...)`（无 PTY） | 小（~300 行 Java，0 个 native 改动） | node 需另装；session 上限 8；Service 空闲自杀；targetSdk 必须留 28 |
| **C2 外部 App 发 RUN_COMMAND** | 不改 Termux；新 App 声明 `com.termux.permission.RUN_COMMAND` + 用户开 `allow-external-apps`，发 `ACTION_RUN_COMMAND` + `EXTRA_PENDING_INTENT` | 最小（单 App ~200 行） | 依赖用户手动配置；结果 100 KB 截断；Android 11+ 需 `<queries>`；拿不到 node 生命周期 |
| **C3 node 打进 APK** | 仿 bootstrap：node 二进制作为 jniLib/asset，首启解压到 `files/` 并 `chmod 0700` 后 exec | 中 | targetSdk≥29 时 `/data/data` 不可 exec（必须留 28，或改成从 `nativeLibraryDir` 执行）；4 ABI 体积 |
| **D nodejs-mobile（进程内）** | `System.loadLibrary("node")` + JNI `startNodeWithArguments`，完全绕开 execve | 大（NDK/构建链/ABI） | 崩溃拖垮 App；node 版本锁死；失去 Termux 包生态 |

C1 的 UI 组合建议：

```
AgentActivity (WebView, 载入 http://127.0.0.1:3080/?token=...)
      │
      ├─ AgentService (前台 Service, 持有 wake lock)
      │     └─ 通过 TermuxService.createTermuxTask 起 `proot-distro login debian -- dsh web --no-open`
      └─ 状态栏通知（复刻 TermuxService.buildNotification 的样式）
```

> WebView 注意：`dsh web` 默认只绑 loopback 且拒绝通配；启动时打印的 URL 带 token，用它换 Cookie。不要在 App 内托管 dist。Cleartext 需 network security config 允许 `127.0.0.1`。

---

## 十一、推荐分阶段计划

### 阶段 0：可行性验证（半天，不改任何代码）

1. Termux 里 `pkg install nodejs`，`node -v` 确认是否 ≥ 24.22.3
2. `npm i -g @deepseek-ai/dsh`，跑 `dsh --dump-config` —— **预期在这里失败**，记录失败点（require-builtin 还是 flock）
3. 用 `proot-distro` 起 Debian，重复步骤 2 —— **预期通过**
4. 结论：确认走 A 还是 B

### 阶段 1：跑通 Web（1 天）

- proot 内 `dsh web --no-open --port 3080`
- 手机浏览器打开 `127.0.0.1:3080`，发一条消息，观察 `bash` 工具是否因沙箱失败
- 需要时 `DSH_PERMISSION_MODE=danger-full-access` 复测
- 验收：模型能读文件、能执行命令、会话能落盘

### 阶段 2：Android 壳（3–5 天）

- fork termux-app，新增 `AgentActivity`（WebView）+ `AgentService`
- `gradlew assembleDebug`（需要 JDK 17 / SDK 36 / NDK 29.0.14206865，且**构建机需联网下载 bootstrap zip**）
- 验收：安装 APK → 首次启动装 bootstrap → 点 Agent 图标 → 自动拉起 dsh → WebView 出现 GUI

### 阶段 3：产品化取舍（按需）

- 是否把 node/DSH 预置进 APK（C3）：APK 体积 +150 MB 起
- 是否放弃 targetSdk 28（只能走 C3/D，工作量大一个数量级）
- 是否处理 phantom process（`max_phantom_processes` 引导页）
- 是否裁剪 bundle 以减小 1.2 GB 安装体积

---

## 十二、待实测清单（当前结论的不确定项）

> 2026-11-26 更新：第 1–5 项已由已验证实现（glibc interpreter 路线）回答 —— 它们都是「在 bionic 上硬跑 glibc 产物」才会遇到的问题，换 interpreter 后不再出现。详见 [DSH-Termux-已验证实现记录.md](DSH-Termux-已验证实现记录.md) 第十一节。
> 仍然保留的未知项：第 6、7、8 项，以及 Android 12+ phantom process 与真机性能。

1. **musl 版 `node-addon-require-builtin-linux-arm64-musl` 能否在 bionic 上 dlopen** —— 决定「原生 Termux 直跑」是否彻底死路
2. **Termux 的 nodejs 包小版本**是否 ≥ 24.22.3，以及是否编译了 `node:sqlite` / zstd
3. **Android 内核是否启用 Landlock**（`/sys/kernel/security/lsm` 是否含 landlock），以及 proot rootfs 内 landlock-run 的 probe 结果
4. **bionic 上 `node-gyp rebuild node-pty`** 是否成功（`forkpty`/`openpty` 可用性）
5. **`@vscode/ripgrep` 静态二进制在 Termux 上能否执行**（大概率可以）
6. **phantom process 阈值**对 DSH 实际子进程数的影响（需真机跑一轮工具调用）
7. **1.2 GB 安装闭包在手机存储上的实际耗时**（npm 解包 600+ 包）
8. **WebView 内 `dsh web` 的 Cookie/token 流程**是否被 Android WebView 的第三方 Cookie 策略影响（同源 127.0.0.1，理论无碍）

---

## 附录 A：关键文件索引

### DSH

| 主题 | 路径 |
|---|---|
| 架构总览 | `docs/architecture.md` |
| 启动入口 | `apps/cli/src/bin.ts`、`apps/cli/src/profile-boot.ts`、`apps/cli/src/args.ts` |
| Cordis 装配 | `packages/boot/app-boot/src/index.ts`、`packages/boot/app-boot/src/profile.ts` |
| profile 模板 | `packages/util/official-bundles/src/bundles.ts` |
| base 组合（持久化/沙箱/审批） | `packages/bundle/base/cordis.patch.yml:142,252,255-268` |
| Web 服务 | `packages/bundle/web-app/cordis.patch.yml:194`、`packages/bundle/web-app/src/startup.ts` |
| agent 主循环 | `packages/core/agent-loop/src/index.ts`、`.../src/agent.ts` |
| session 持久化 | `packages/session/session-persistence-jsonl/src/lease.ts`、`.../README.md#on-disk-layout` |
| 工具管线 | `packages/core/tools/src/pipeline.ts`、`packages/core/tools/src/schema.ts` |
| 沙箱 | `packages/sandbox/sandbox-local/src/index.ts`、`.../profiles.ts`、`packages/fs/fs-sandbox/src/index.ts` |
| 原生绑定 | `native/system/packages/entry/src/flock.ts`、`.../src/index.ts`、`native/system/packages/linux-arm64/prebuilds.json` |
| PTY | `packages/subprocess/subprocess-local/src/index.ts:55` |
| SDK/ACP | `packages/bundle/sdk-app/README.md`、`packages/bundle/acp-app/README.md` |

### Termux

| 主题 | 路径 |
|---|---|
| 模块声明 | `settings.gradle` |
| 构建参数 | `gradle.properties:18-21`、`app/build.gradle:39-77,109-113,190-243` |
| 应用入口 | `app/src/main/java/com/termux/app/TermuxApplication.java:37-72` |
| bootstrap 安装 | `app/src/main/java/com/termux/app/TermuxInstaller.java:154-217`、`app/src/main/cpp/termux-bootstrap.c`、`.../termux-bootstrap-zip.S` |
| 会话/服务 | `app/src/main/java/com/termux/app/TermuxService.java:63-68,206,458,565,852-859` |
| PTY | `terminal-emulator/src/main/java/com/termux/terminal/JNI.java:9,26`、`terminal-emulator/src/main/jni/termux.c:36,65,78,108` |
| 环境变量 | `termux-shared/src/main/java/com/termux/shared/termux/shell/command/environment/TermuxShellEnvironment.java:78-92` |
| 外部命令 | `app/src/main/java/com/termux/app/RunCommandService.java:75,125-132`、`AndroidManifest.xml:16,200-207` |
| 常量 | `termux-shared/.../TermuxConstants.java:581-601,886-892,1100-1173` |
| phantom process | `termux-shared/.../PhantomProcessUtils.java:14-43` |

---

## 附录 B：术语

- **Cordis**：DSH 底层的插件/服务框架，插件贡献服务、类型化事件与可回滚副作用
- **profile**：命名组合，存在 `$DSH_HOME/profiles/<name>`
- **bundle**：可分发的 Cordis 配置行集合 + 其代码
- **landlock**：Linux 5.13+ 的 LSM，进程可用 syscall 自建文件访问白名单
- **bwrap**：bubblewrap，基于非特权 user namespace 的沙箱
- **W^X**：Android 10+ 对 `targetSdk≥29` 应用的「可写目录不可执行」限制
- **phantom process**：Android 12+ 对 App 派生但未与组件绑定的子进程的限制
