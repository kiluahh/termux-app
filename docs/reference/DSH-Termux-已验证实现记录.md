# DSH 在 Termux 的已验证实现记录

> **状态**：用户确认已在真机（arm64 Termux）验证成功，本记录只做机制归档，**不重复验证**。
> **记录日期**：2026-11-26
> **代码位置**
> - `/home/kilua/Programming/super-termux/third_party/dsh-termux/` — DSH 在 Termux 的安装/更新/补丁实现（`VERSION 1.3.0`，`NODE_VERSION 24.19.0`）
> - `/home/kilua/Programming/super-termux/apps/android/` — Termux 定制 App（kilux 分支），提供**App 内一键安装入口**（当前内置的是 Claude Code 安装脚本，是同一族做法的范本）
>
> 相关分析见 [DSH-Termux-代码分析报告.md](DSH-Termux-代码分析报告.md)。

---

## 一、一句话结论

**不重编、不 proot。** 把官方 Node.js `linux-arm64`（glibc 版）的 **ELF interpreter** 指向 Termux 的 glibc loader，让它能被直接 `exec`，上游 `dsh` 与其全部 glibc 预编译原生模块就原样可用；剩下的只有 8 处 Android 特有差异，用编译产物 `lib/*.js` 级补丁 + 启动器环境修复兜住。

这直接推翻了我上一份报告里「P0：`node-addon-require-builtin` / `flock` 无 bionic 产物 → 必须换 libc 或重编」的结论方向：**换 libc 不需要 chroot，只需要换 Node 的 interpreter**。

---

## 二、两条代码路径的关系

| 仓库 | 角色 | 关键内容 |
|---|---|---|
| `third_party/dsh-termux/` | **DSH 落地方案本体**（安装器 + 补丁集 + 更新器 + CI） | `scripts/00→04`、`scripts/update-dsh.sh`、`patches/*.patch`、`build/install.sh`、`PATCHES.md` |
| `apps/android/` | **Termux App 定制分支**，提供「设置里点一下装 AI CLI」的投递方式 | `SettingsActivity.java`、`res/raw/setup_claude_code.sh`、`root_preferences.xml` |

两者是「运行方案」与「App 内投递入口」的关系；`apps/android/` 内置脚本目前装的是 Claude Code，但它演示的正是把 `dsh-termux` 这类安装器塞进 APK 的接线方式（见第六节）。

---

## 三、为什么能跑：三个机制

### 3.1 换 ELF interpreter，而不是换 libc 环境

- 官方 `node-v24.19.0-linux-arm64` 的 interpreter 是 `/lib/ld-linux-aarch64.so.1` —— Android 上不存在，直接 `exec` 会报 `No such file or directory`
- 安装时执行 `patchelf --set-interpreter $PREFIX/glibc/lib/ld-linux-aarch64.so.1 node`
- 于是 node 进程跑在 **Termux 的 glibc 用户态**里，`process.report.header.glibcVersionRuntime` 有值 → npm 的原生预编译解析、`flock` 的 glibc/musl 选择、`node-pty`/`sharp` 的 `libc.so.6` 依赖全部对齐

两个**必须记住的坑**（源码注释里写死了原因）：

| 坑 | 现象 | 正确做法 |
|---|---|---|
| 只改 interpreter，不要同时 `--set-rpath` | 两个选项一起用编出的 node **段错误**（node 22.20.0 + patchelf 0.19.1/aarch64 实测）；且 rpath 本来就不需要——Termux 的 glibc loader 自己会搜自己的 lib 目录 | `patchelf --set-interpreter` 单独一次调用；CI 拒绝重新引入 `--set-rpath` |
| 不要原地改写正在运行的 node | 运行中的 dsh 已把该文件 `mmap`，就地改页会 SIGBUS/SIGSEGV 杀掉活进程（开发期一次 `grun -c` 就地改就杀掉了运行中的 `dsh web`） | `cp → patchelf → 用副本跑 --version 验证 → 原子 mv`；`mv` 只换目录项，旧进程保住旧 inode |

- 证据：`third_party/dsh-termux/scripts/common.sh:120-190`（`configure_glibc_node`）、`scripts/01-setup-glibc-node.sh`（下载 + 调用 + 用 `process.execPath` 自检）

### 3.2 直接 `exec node`，不要经 `grun`

`glibc-runner` 的 `grun` 最后一行是 `exec … ld.so $@`，带来两个致命副作用：

1. `process.execPath` 变成 **glibc loader** 而不是 node；dsh 会用 `process.execPath` 重新 spawn 自己的 helper，于是 `dsh web` 的浏览器 handoff 报 `ld-linux-aarch64.so.1: unrecognized option '--input-type=module'`
2. `source … $@` 与 `exec ld.so $@` 都没加引号 → `dsh "two words"` 被拆成两个 argv

所以 wrapper 的做法是：

```sh
unset LD_PRELOAD                                   # bionic 的 preload 不能漏进 glibc 进程
export PATH="$PREFIX/glibc/bin:$PATH"              # grun 唯一真正提供的环境
exec "$NODE_BIN" --expose-internals "$DSH_BIN" "$@"  # 直接 exec，参数全引用
```

- 证据：`third_party/dsh-termux/scripts/common.sh:190-330`（`write_dsh_wrapper` 的注释与实现）、`scripts/04-run-web.sh`

### 3.3 `$BROWSER` 换成 Android intent opener

- glibc 下 `process.platform === "linux"`，dsh 交给 `open` 包 → 跑自带的 freedesktop `xdg-open` → Android 上找不到任何浏览器 → 退出码 3（`no method available`），而 dsh 只 await spawn 不检查结果，于是「什么都没发生」
- 生成的 `dsh-termux-open` 按参数类型分派：
  - `http(s)://…` → `termux-open-url`（等价 `am start -a VIEW -d <url>`）
  - 文件路径 → `termux-open`（`am start -d <裸路径>` 解析不了 Intent，只有 `TermuxOpenReceiver` 能构造 `content://`）
- 两个工具都在 `termux-tools`（Essential 包）里，**不需要 Termux:API**
- 启动时 Termux 必须在前台：Android 10+ 静默丢弃后台 App 的 activity 启动，且 `am` 仍返回 0

---

## 四、安装布局

```
~/.local/opt/dsh-termux-runtime/
├─ node/                 # 官方 node-v24.19.0-linux-arm64，interpreter 已改写
├─ work/                 # npm 项目根：node_modules/@deepseek-ai/dsh + 补丁后的 lib
│  ├─ dsh                # 生成的 wrapper（直接 exec node）
│  └─ dsh-termux-open    # $BROWSER 指向的 Android opener
└─ downloads/            # 安装期缓存
~/.local/bin/dsh         # symlink -> work/dsh
~/.bashrc                # 追加一行 `# dsh-termux` 标记的 PATH
~/.dsh/                  # dsh 自己的数据（config / sessions），与上游一致
```

- 安装只动这三个位置；卸载 = 删 symlink + 删 runtime 目录 + 删 `~/.bashrc` 里那一行（`~/.dsh` 视需要保留）
- 证据：`third_party/dsh-termux/README.md`「What installation changes」、`scripts/04-run-web.sh:1-20,60-90`

---

## 五、安装流水线与关键参数

入口：`bash scripts/00-setup.sh [-y] [--interaction]`（默认值可用，`-y` 全自动）。

| 步骤 | 做什么 | 关键点 |
|---|---|---|
| `00-setup.sh` | 收集/确认环境变量（`DSH_RUNTIME_DIR`、`DSH_NODE_VERSION`、`DSH_WEB_PORT=3080`、`DSH_BIN_DIR`），依次驱动 01→04 | 变量可交互设置，也可全默认 |
| `01-setup-glibc-node.sh` | 检查 `$PREFIX`；缺 `glibc-repo`/`glibc`/`glibc-runner` 就 `pkg install`；下载 `node-v${VERSION}-linux-arm64.tar.xz`；`configure_glibc_node`；用 `process.execPath` 自检 | 架构映射 `aarch64→arm64`、`x86_64→x64`、`i686→x86`、`armv7l→armv7l`；主线只支持 arm64 |
| `02-install-dsh.sh` | `npm install @deepseek-ai/dsh@latest --ignore-scripts`；再 `ensure_native_prebuilds` | **`NODE_OPTIONS=--max-old-space-size=4096`**：dsh 60+ 依赖，npm arborist 在默认 ~2 GB 堆上 arm64 会 `JavaScript heap out of memory`；`--ignore-scripts` 是为了不让 koffi 的构建脚本在设备上跑 |
| `03-apply-patches.sh` | 按 `DSH_PATCH_SET` 注册表逐条应用补丁并校验 marker | 单注册表驱动安装/更新/CI 三处，见 `scripts/patch-lib.sh` |
| `04-run-web.sh` | 生成 wrapper + opener；symlink 到 `~/.local/bin`；往 `~/.bashrc` 追加带 `# dsh-termux` 的 PATH 行；起 `dsh web --host 127.0.0.1 --port 3080` | 用 wrapper 启动，保证 `execPath` 与 `$BROWSER` 都对 |

发布形态另有一条：`build/build-runtime.sh` 在 arm64 Linux 上把 node + 已打补丁的 dsh + 更新器打成一个自包含 tarball，`install.sh` 解包即用（Option A，Release 安装）；Option B 是 clone 仓库就地跑 00→04。

---

## 六、补丁集（8 条）：Android 真正的不兼容点在哪

补丁对象是 **npm 包里编译后的 `lib/*.js`**，不是 TypeScript 源码（npm 发行物只有构建产物）。

| # | 现象 | 根因 | 修法 | 目标文件 |
|---|---|---|---|---|
| 1 | 会话保存、写工具报 `EACCES: link` | Android 的 SELinux 禁止在 app 私有目录做**硬链接**；上游用 `link()` + `unlink()` 发布文件 | 遇到 `EACCES/EPERM/ENOTSUP/EOPNOTSUPP` 回退 `rename()` | `dsh-session-persistence-jsonl/lib/index.js`、`dsh-fs-local/lib/index.js` |
| 5 | `workspace-write` 下沙箱内 `mktemp` 全失败 | Termux 的 `TMPDIR=$PREFIX/tmp`，不是 OS 的 `/tmp`；Landlock 授权只写了 `/tmp` | 授权列表追加 `tmpdir()`（`os.tmpdir()`） | `dsh-sandbox-local/lib/index.js` |
| 6 | 自动打开的 `dsh web` 页面显示「需要认证」 | Android 用 intent 把 URL 交给浏览器，Chromium 判定为 **cross-site**（`Sec-Fetch-Site: cross-site`），`SameSite=Strict` 的会话 Cookie 不在 303 回程里发送 | 改成 `SameSite=Lax`（仍不发往跨站 fetch/XHR/表单 POST；Host/Origin/Fetch-Metadata 围栏不变） | `dsh-client-connection/lib/index.js` |
| 7 | 图片附件在设备上永远存不下（粘贴/回形针/`read_image` 全废） | `attachment-local` 会把祖先目录一路 `fsync` 到 `/`，并用 `link()` 发布对象；Android 两者都拒 | 跳过不可读祖先，回退 `rename()`/拷贝（按上游代码代次有不同补丁） | `dsh-attachment-local/lib/index.js` |
| 8 | 0.1.3 之后旧会话只能只读打开，发消息失败、`/` `+` `@` 补全不出来 | 格式迁移发布 `session.v3.jsonl.zstd` 时又用了一次 `link()`（与 #1 同库的第二处调用点） | 同上回退 `rename()` | `dsh-session-persistence-jsonl/lib/index.js` |

环境修复（不改 dsh 代码）：

| # | 现象 | 修法 |
|---|---|---|
| 2 | `dsh web` handoff 挂掉、参数被空格拆分 | wrapper 直接 exec node（见 3.2） |
| 3 | Android 上找不到浏览器 | `$BROWSER` 指向 `dsh-termux-open`（见 3.3） |
| 4 | 更新要 clone 仓库或敲长路径 | wrapper 拦截首个参数 `update`，转给内置 `update-dsh.sh`（上游 CLI 没有 `update` 子命令，`args.ts` 只有 `web`/`plugin`/`--profile`/`--patch`/`--dump-*`，因此不占用任何现有语义） |

> 注意这几条里有 **3 条是 SELinux 硬链接**、**1 条是 TMPDIR 位置**、**1 条是 intent 导航 Cookie** —— 都不是 libc/ABI 问题。这说明「glibc 换 interpreter」之后，Android 的剩余摩擦主要在**内核安全策略**与**Intent 生命周期**，而不是二进制兼容。

---

## 七、原生模块：为什么设备上不需要编译

`--ignore-scripts` 装完后，真正需要的原生件全部来自 npm 预编译：

| 依赖 | 来源 | glibc 下为何可用 |
|---|---|---|
| `node-addon-require-builtin` | `node-addon-require-builtin-linux-arm64-gnu` | 官方 gnu 产物；npm 在 glibc Node 下自然解析到它 |
| `@deepseek-ai/node-addon-system`（flock） | `node-addon-system-linux-arm64` 的 `bin/glibc/system.node` | `process.report.header.glibcVersionRuntime` 有值 → 选 `glibc/` 而不是 `musl/` |
| `node-pty` | `node-pty/prebuilds/linux-arm64/pty.node` | 预编译就是 `libc.so.6` 动态链接；glibc 环境直接 `dlopen` |
| `sharp` | `@img/sharp-linux-arm64` | 同上 |

唯一需要「设备上没有工具链」的例外是历史遗留的 `fs-ext`（dsh 0.1.3 时代 `flock` 来源，走 node-gyp、不发 prebuild）：

- CI 在 arm64 Linux 上编好产物，打成 `dsh-termux-natives.tar.gz` + `native-manifest.json`（记录 node 版本与各包版本）
- 设备侧 `ensure_native_prebuilds` 按「tag 里含 `dsh-<该版本>-`」找对应 Release 下载、铺进 `node_modules`、核对 manifest 版本、再用**将要运行它的同一个 node** `require()` 一遍验证 ABI
- 当前 0.2.x 已改用 `node-addon-system`，注册表里 `fs-ext` 条目会被「该 dsh 未使用此包」跳过
- 证据：`scripts/common.sh:333-520`（`native_prebuild_entries` / `build_native_addons` / `verify_native_prebuilds` / `ensure_native_prebuilds`）、`scripts/02-install-dsh.sh` 尾段

---

## 八、App 侧怎么投递（kilux 的做法）

`apps/android/` 把安装器塞进 APK，路径是「设置项 → 拷贝 raw 脚本 → RUN_COMMAND 进终端会话」：

1. `res/raw/setup_claude_code.sh` 随 APK 打包
2. `SettingsActivity.configureInstallClaudeCodePreference()` 在点击时把脚本写到 `~/setup-claude-code.sh` 并 `setExecutable(true)`
3. 通过 `TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE.ACTION_RUN_COMMAND` 发 Intent：`EXTRA_COMMAND_PATH=$PREFIX/bin/bash`、`EXTRA_ARGUMENTS=[脚本路径]`、`EXTRA_WORKDIR=$HOME`、`EXTRA_RUNNER=TERMINAL_SESSION`
4. `startService` 失败则 Toast 提示手动 `bash ~/setup-claude-code.sh`

- 证据：`app/src/main/java/com/termux/app/activities/SettingsActivity.java:91,102-190`、`app/src/main/res/xml/root_preferences.xml:38-41`、`app/src/main/res/values/strings.xml:235-237`

> 这意味着把 `dsh-termux` 的 `00→04` 换成「App 内一键」只需要：把脚本（或 release tarball + `install.sh`）放进 `res/raw` 或 assets，照抄这段 preference + RUN_COMMAND 接线。无需改 Termux 的进程模型。

同族的 Claude Code 安装脚本走的是稍重的路子（`app/src/main/res/raw/setup_claude_code.sh`）：

- 先 `apt update`，再 `pkg upgrade` 升级已有包，避免旧包导致后面的安装失败
- 装 `glibc`（apt + 必要时直接下 `.deb`）、`proot`；32 位用户态（armv8l）把 64 位 glibc 装进独立的 `$PREFIX/glibc-<arch>`，不覆盖 32 位 glibc
- Android 12+ 的 seccomp 会拦 glibc，wrapper 自动改走 proot
- wrapper 经 `ld-linux` 启动，老内核（< Android 10）再用 `proot -0` 绕过 seccomp
- 不经过 npm/nodejs：直接从 npm registry 下载官方原生二进制 tarball（`@anthropic-ai/claude-code-linux-<arch>`），解出单个 `claude` 二进制放到 `$PREFIX/lib/claude-code/`，启动器写到 `$PREFIX/bin/claude`；覆盖安装时清理旧版 npm 安装的 `node_modules`/`~/.npm` 缓存
- 任何一步失败就停下，在脚本结尾一次性打印详细失败报告（步骤、命令、退出码、环境、日志尾部、建议），日志同时写到 `$PREFIX/tmp/claude-code-install.log`

对比可见 `dsh-termux` 的改进：**不需要 proot**（直接改写 node interpreter）、**不需要改上游源码**（只 patch 编译产物）、**补丁可注册化 + 更新时重放**。

---

## 九、更新与维护

```sh
dsh update              # 交互式版本菜单，回车 = latest
dsh update -t next -y   # 直取 npm next dist-tag
dsh update -v 0.1.1-rc.2
dsh update --self       # 只刷新补丁集并重放，不下载新 dsh
dsh update --patch-set ./local-set   # 离线补丁集（目录或 tar.gz，含 scripts/ + patches/ + VERSION）
dsh update --force      # 与 --self/--patch-set 搭配，强制重放
```

- 更新 = 切 dsh 版本 → 重新应用补丁集 → 重写 wrapper；**不会**重启正在运行的 `dsh web`
- 补丁集随项目 Release 发布（不随 npm），每次更新会自动刷新
- **版本漂移是 fail-stop**：新 dsh 改了被补丁的文件 → patch 不适用 → 更新中止，旧安装保持可用（但未打补丁时写工具/会话保存可能 `EACCES`），按 `PATCHES.md` 重新生成补丁
- 补丁注册表 `DSH_PATCH_SET`（`scripts/patch-lib.sh`）是唯一事实源：安装、更新、发布构建、CI 静态校验、CI patch-check 全从它派生

---

## 十、已知边界

1. **只支持 arm64**（README 明确；脚本虽映射了 x64/i686/armv7l，主线未验证）
2. **`dsh web` 必须在 Termux 前台启动**，否则 Android 丢弃浏览器 Intent（`am` 仍返回 0）
3. 安装期需要网络（nodejs.org + npm + 可选 GitHub Release）与 ~1.2 GB 磁盘；npm 解析需要 4 GB 堆
4. 补丁绑死编译产物 → 上游一发版就可能失效，属于有意设计的「宁可停下」
5. `dsh` 数据仍在 `~/.dsh`，卸载时不会自动清
6. Android 12+ phantom process（>32 或被判定高 CPU）仍可能杀 node 子进程 —— 这是 App 层/系统层问题，本方案未处理

---

## 十一、与《DSH-Termux-代码分析报告》的对照修正

| 报告中的判断 | 实际实现给出的答案 |
|---|---|
| **P0-a** `node-addon-require-builtin` 无 bionic 产物 → 启动即死 | ✅ 已消解：glibc Node 下直接用 `linux-arm64-gnu` 预编译 |
| **P0-b** `flock` 无 bionic 产物 → 无法写会话 | ✅ 已消解：glibc Node → 选 `glibc/system.node` |
| **P1-a** 沙箱 `bwrap→landlock` 在 Android 不可用且 fail-closed | ✅ 部分消解：Landlock 路径可用；`/tmp` 缺失导致的 `mktemp` 失败由 **Patch 5** 修（授权加 `os.tmpdir()`） |
| **P1-b** `node-pty` 是 glibc 动态库，bionic 加载不了 | ✅ 已消解：glibc 环境直接加载 `prebuilds/linux-arm64` |
| **P2-a** `sharp` glibc | ✅ 已消解 |
| **P2-b** Node 版本门槛 `^24.22.3 \|\| >=26.13.1` | ⚠️ 实际固定 **24.19.0**（`NODE_VERSION`）。dsh 的 engines 声明与实际可运行版本存在偏差；按本项目当前 pin 版本为准 |
| **P2-c** 运行时 ~1.2 GB | ✅ 与实现一致，安装脚本已按此前提设计（4 GB 堆、磁盘检查） |
| **路线 A（proot-distro）** | ❌ 不必需。真正采用的是「glibc 用户态 + 官方 Node + interpreter 重定向」，比 proot 轻一层 |
| 未识别的 Android 特有失败 | ➕ 新增 4 类：**SELinux 禁止硬链接**（Patch 1/7/8）、**TMPDIR 非 `/tmp`**（Patch 5）、**Intent 导航导致 SameSite Cookie 丢失**（Patch 6）、**后台 activity 启动被丢弃**（Fix 3） |

> 报告第十二节列的「待实测清单」中，第 1、2、3、4、5 项由本实现间接回答（不再需要验证 musl dlopen、node-pty 重编等）；保留的未知项只有 phantom process 与真机性能。

---

## 十二、复现命令（照抄）

```sh
# 方式 A：Release 安装（自带 dsh 快照）
pkg install glibc-repo
pkg install glibc glibc-runner
curl -fsSL https://github.com/ErEbusE/third_party/dsh-termux/releases/latest/download/install.sh | bash -s -- -y

# 方式 B：clone 后本地安装（现取 npm latest）
pkg install glibc-repo glibc glibc-runner git
git clone https://github.com/ErEbusE/dsh-termux.git
cd dsh-termux
bash scripts/00-setup.sh -y

# 验证
dsh --version
dsh web --port 3080      # Termux 保持前台
```

App 内投递（kilux 模式）：把上述脚本放进 `app/src/main/res/raw/`，照 `SettingsActivity.java:102-190` 的 preference + `ACTION_RUN_COMMAND` 接线即可。

---

## 十三、证据索引

| 主题 | 位置 |
|---|---|
| 方案总述 / 为何不重编 | `third_party/dsh-termux/README.md`（Why this approach） |
| 全部修复索引 | `third_party/dsh-termux/PATCHES.md`（Fix index，8 行） |
| interpreter 重写与两个坑 | `third_party/dsh-termux/scripts/common.sh:120-190` |
| wrapper（直接 exec / $BROWSER / update 快捷方式） | `third_party/dsh-termux/scripts/common.sh:190-330` |
| 原生件注册表与设备侧 overlay | `third_party/dsh-termux/scripts/common.sh:333-520` |
| glibc + Node 安装 | `third_party/dsh-termux/scripts/01-setup-glibc-node.sh` |
| npm 安装（4 GB 堆、`--ignore-scripts`） | `third_party/dsh-termux/scripts/02-install-dsh.sh` |
| 补丁注册表与应用 | `third_party/dsh-termux/scripts/03-apply-patches.sh`、`scripts/patch-lib.sh` |
| 启动 web + 生成 wrapper | `third_party/dsh-termux/scripts/04-run-web.sh` |
| 更新器 | `third_party/dsh-termux/scripts/update-dsh.sh` |
| Landlock tmpdir 补丁 | `third_party/dsh-termux/patches/npm-dsh-sandbox-local-landlock-tmpdir*.patch` |
| SameSite 补丁 | `third_party/dsh-termux/patches/npm-dsh-client-connection-samesite-lax*.patch` |
| 硬链接 → rename 补丁 | `third_party/dsh-termux/patches/npm-dsh-*-link-rename*.patch` |
| App 内一键安装接线 | `apps/android/app/src/main/java/com/termux/app/activities/SettingsActivity.java:91,102-190` |
| App 内安装脚本（Claude Code 范本） | `apps/android/app/src/main/res/raw/setup_claude_code.sh` |
| 偏好项声明 | `apps/android/app/src/main/res/xml/root_preferences.xml:38-41` |
