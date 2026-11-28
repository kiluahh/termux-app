# Kilux Agent 前端 UI 参考（DSH 用例拷贝进度）

把 DeepSeek Harness 的客户端 UI（`packages/client/**`）整份搬进
`refs/deepseek-harness-master/apps/web`，跑在一个浏览器页里，用于 Kilux 复用其界面。

## 做法

1. `scripts/copy-dsh-ui.py` 遍历 `packages/client/*/tests`：
   - 整目录拷到 `apps/web/src/copies/<pkg>/tests/`（含 fixture）；
   - 重写所有相对导入：同包 → `@deepseek-ai/dsh-client-<pkg>/src/...`，
     跨包 → 对方的包名，跨包 fixture → `/src/copies/<pkg>/tests/...`；
   - 把 `bench()` 提升为 export（供画廊直接调用）。
2. `apps/web/src/kilux-vitest-shim.ts` 顶替 `vitest`：
   - `describe`/`it` 不再执行，而是**登记**；画廊可逐个运行、捕获它渲染的 DOM；
   - `expect`/`expectTypeOf` 是空操作（我们要的是界面，不是断言）；
   - `vi` 是 Proxy，未知成员也返回可调用函数。
3. `vite.kilux.config.ts` 让浏览器能编译这些源码：
   - `tscDecorators`：DSH 用**标准装饰器**，esbuild 只降级 legacy，所以先过 tsc；
   - `resolveFromImporter`：pnpm 每包独立 node_modules，裸导入按导入者解析；
   - Node 内建全量兜底到 `kilux-node-shim.ts` / `kilux-node-events.ts` / `node-module-stub.ts`。
4. `apps/web/kilux-gallery.html` 是页面：左选 spec 文件 → 中选用例 → 右显示该用例挂载的 DOM。

## 覆盖

| 指标 | 数值 |
|---|---|
| 拷贝的 spec 文件 | 343 |
| 可导入（用例已注册） | 338 |
| 注册用例总数 | 8227 |
| 导入失败 | 5 |

| 失败文件 | 原因 |
|---|---|
| `./copies/ui-directory-picker-native/tests/desktop-picker.client.spec.tsx` | client-test-runtime: cannot resolve bundle @deepseek-ai/dsh-base from  |
| `./copies/ui-renderer/tests/reconnect.client.spec.tsx` | client-test-runtime: cannot resolve bundle @deepseek-ai/dsh-base from  |
| `./copies/ui-session-status/tests/consumer-lifecycle.client.spec.tsx` | client-test-runtime: cannot resolve bundle @deepseek-ai/dsh-base from  |
| `./copies/ui-settings-general/tests/section-icon.client.spec.tsx` | client-test-runtime: cannot resolve bundle @deepseek-ai/dsh-base from  |
| `./copies/ui-sidebar-terminal/tests/terminal-body.client.spec.tsx` | t3.addEventListener is not a function |

| 包 | spec 文件数 |
|---|---|
| ui-primitives | 66 |
| ui-chat | 35 |
| ui-conversation | 19 |
| ui-sidebar-documentpreview | 18 |
| ui-tool | 18 |
| ui-schedule | 14 |
| ui-renderer | 13 |
| ui-settings-account | 9 |
| ui-settings-models | 9 |
| ui-workspace | 9 |
| ui-sidebar-files | 8 |
| ui-sidebar-right | 6 |
| ui-agent-team | 5 |
| ui-attachment | 5 |
| ui-deliverables | 5 |
| ui-open-in-app | 5 |
| ui-settings-general | 5 |
| ui-sidebar | 5 |
| ui-trajectory | 5 |
| ui-dockkit | 4 |
| ui-sidebar-terminal | 4 |
| ui-theme | 4 |
| ui-agent-preset | 3 |
| ui-brand-official | 3 |
| ui-context-menu | 3 |
| ui-goal | 3 |
| ui-message-feedback | 3 |
| ui-plugin-manager | 3 |
| ui-subagent | 3 |
| ui-user-questions | 3 |
| remote-connection | 2 |
| ui-account-notifications | 2 |
| ui-action-cards | 2 |
| ui-creation-recommendations | 2 |
| ui-directory-picker-browse | 2 |
| ui-directory-picker-native | 2 |
| ui-layout | 2 |
| ui-model-selection | 2 |
| ui-permission-presets | 2 |
| ui-plan | 2 |
| ui-plugin-market | 2 |
| ui-plugin-recommendations | 2 |
| ui-shortcuts | 2 |
| ui-sidebar-browser | 2 |
| locale | 1 |
| ui-approval | 1 |
| ui-commands | 1 |
| ui-connector-account | 1 |
| ui-entry-customization | 1 |
| ui-file-drag | 1 |
| ui-input-trigger | 1 |
| ui-jobs | 1 |
| ui-reference | 1 |
| ui-secret-mask | 1 |
| ui-session-panel | 1 |
| ui-session-status | 1 |
| ui-settings-agent-loop | 1 |
| ui-settings-session-log | 1 |
| ui-settings-shell | 1 |
| ui-settings-subagent | 1 |
| ui-settings-web-search | 1 |
| ui-skill | 1 |
| ui-slots | 1 |
| ui-workflow-run | 1 |

## 剩下 5 个

| 类别 | 说明 |
|---|---|
| 整客户端装配（4 个） | `bundle-roster` 从仓库读取 `@deepseek-ai/dsh-base` 的 bundle patch，需要 DSH 的编译产物（`pnpm run build:artifacts`），浏览器里拿不到 `lib/client.js` |
| 终端（1 个） | `ui-sidebar-terminal/terminal-body` 需要 `@xterm/xterm` 的真实 DOM/尺寸 |

## 复现

```sh
cd refs/deepseek-harness-master/apps/web
npx vite build --config vite.kilux.config.ts
npx vite preview --config vite.kilux.config.ts --port 8092 --host 127.0.0.1
# 画廊： http://127.0.0.1:8092/kilux-gallery.html
```

## 两个坑（已修）

1. **bundle roster 读仓库**：`client-test-runtime` 的 `bundle-roster` 用 `node:fs` 读 bundle patch，
   浏览器里必然失败。做法是用 `tsx` 预先算出 `webApp`（79 行 roster）落到
   `apps/web/src/kilux-bundle-roster.json`，再把任何 `.../assembly/bundle-roster.ts`
   的导入重定向到 `apps/web/src/kilux-bundle-roster-browser.ts`。
2. **文件标签串号**：画廊启动会自动加载一个默认 spec，与之后的加载**并发**；
   而用例登记用的是全局 `fileLabel`，两边交叉后，一个文件会登记上另一个文件的名字，
   审计就变成「每个文件都跑全部用例」。`loadFile` 现在走串行队列，标签不再互相覆盖。
3. **长页面堆爆**：审计页连续加载几百个 spec 后，堆耗尽，后面的 chunk 会卡死或崩溃，
   看起来像「导入失败」。单文件加载同一 spec（`#<file>`）可以正常导入 35 个用例。
   审计 worker 现在每 10 个文件重开一次页面，并在导入失败时重开重试一次。
4. **`renderRoot()` 走的 root slot 在浏览器里挂不出树**：`SlotTestRuntime.renderRoot()` 的
   15 个文件（`ui-conversation/assembly-surfaces`、`ui-user-questions/plan-review-panel`、
   `ui-trajectory/layout` 等）在画廊里 body 节点数前后不变，`[data-composer-input]` 一个都查不到；
   而同一 runtime 用 `renderSlot('sidebar')` / `renderSlot('main')` 的 bench（如 ui-sidebar）
   能正常挂载。用例本身不抛错，说明是 root slot 的渲染入口在浏览器环境里没生效。

## jsdom 全量渲染（第三条路）

浏览器里挂不出的 spec，用 DSH 自己的测试环境渲染，再把 DOM 导出来：

```sh
cd refs/deepseek-harness-master
npx vitest run --config apps/web/vitest.dom-dump.config.ts
node ../tools/ui-capture/scripts/dom-to-png.mjs \
  ../.build/legacy/out/dom-best apps/web/kilux-dist/assets ../docs/reference/kilux-agent-ui/jsdom
```

- `apps/web/vitest.dom-dump.setup.ts`：补 `ResizeObserver` / `IntersectionObserver` / `matchMedia`
  和元素几何（jsdom 默认全 0，组件量不出尺寸就不渲染），再用 `MutationObserver` 记住
  每个用例挂载过的最大 DOM（spec 自己的 `afterEach(cleanup)` 会把树清掉，不能事后读）。
- 结果：**343 个文件 / 7844 个用例，7715 通过**，导出 6483 份 DOM，每个文件挑最丰富的一张截图 → 305 张。
- jsdom 的 CSS module 哈希与构建产物不同，所以这批截图只有结构没有样式；样式看浏览器画廊。
