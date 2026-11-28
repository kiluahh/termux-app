# Kilux Agent 前端 UI 覆盖率（基于 DSH 用例）

## 两条验证路径

| 路径 | 覆盖 | 结果 |
|---|---|---|
| 浏览器画廊（真实 UI + 真样式） | 343 spec 文件 | 339 个可导入；5874 用例中 3880 挂了东西（66%） |
| vitest/jsdom（DSH 自己的测试环境） | 343 spec 文件 | **7715 / 7844 用例通过**；导出 6483 份 DOM，305 个文件各一张结构截图 |

浏览器路径的 66% 主要卡在 `SlotTestRuntime.renderRoot()`（root slot 在浏览器里挂不出树）；
jsdom 路径没有这个问题，所以两条路径互补：**样式看浏览器，结构看 jsdom**。

- 浏览器截图：`docs/reference/kilux-agent-ui/gallery/index.html`（82 张）
- jsdom 结构目录：`.build/legacy/agent-demo/web-ref/jsdom/index.html`（305 张）
- jsdom 原始 DOM：`.build/legacy/agent-demo/out/dom/`（6483 份）

## 浏览器路径明细

## 按包

| 包 | 文件 | 用例 | 渲染 | 渲染率 |
|---|---|---|---|---|
| ui-primitives | 66 | 1173 | 103 | 8% |
| ui-chat | 35 | 488 | 135 | 27% |
| ui-tool | 18 | 485 | 113 | 23% |
| ui-schedule | 14 | 345 | 146 | 42% |
| ui-conversation | 19 | 327 | 135 | 41% |
| ui-settings-models | 9 | 243 | 155 | 63% |
| ui-sidebar-documentpreview | 18 | 207 | 78 | 37% |
| ui-workspace | 9 | 195 | 70 | 35% |
| ui-trajectory | 5 | 170 | 79 | 46% |
| ui-sidebar-files | 8 | 145 | 15 | 10% |
| ui-renderer | 12 | 122 | 0 | 0% |
| ui-dockkit | 4 | 111 | 23 | 20% |
| ui-agent-team | 5 | 102 | 15 | 14% |
| ui-settings-account | 9 | 100 | 24 | 24% |
| ui-deliverables | 5 | 97 | 19 | 19% |
| ui-shortcuts | 2 | 92 | 29 | 31% |
| ui-sidebar | 5 | 84 | 61 | 72% |
| ui-sidebar-right | 6 | 76 | 3 | 3% |
| ui-user-questions | 3 | 76 | 0 | 0% |
| ui-settings-general | 4 | 74 | 17 | 22% |
| ui-plugin-manager | 3 | 69 | 56 | 81% |
| ui-model-selection | 2 | 67 | 27 | 40% |
| ui-agent-preset | 3 | 65 | 24 | 36% |
| ui-subagent | 3 | 64 | 28 | 43% |
| ui-directory-picker-browse | 2 | 61 | 58 | 95% |
| ui-layout | 2 | 58 | 0 | 0% |
| ui-open-in-app | 5 | 56 | 2 | 3% |
| remote-connection | 2 | 52 | 27 | 51% |
| ui-attachment | 5 | 50 | 8 | 16% |
| ui-jobs | 1 | 47 | 29 | 61% |
| ui-message-feedback | 3 | 46 | 6 | 13% |
| ui-session-panel | 1 | 40 | 6 | 15% |
| ui-sidebar-terminal | 4 | 39 | 18 | 46% |
| ui-settings-web-search | 1 | 37 | 34 | 91% |
| ui-workflow-run | 1 | 37 | 13 | 35% |
| ui-plan | 2 | 33 | 0 | 0% |
| ui-plugin-recommendations | 2 | 29 | 0 | 0% |
| ui-goal | 3 | 27 | 0 | 0% |
| ui-brand-official | 3 | 27 | 0 | 0% |
| ui-commands | 1 | 27 | 2 | 7% |
| ui-creation-recommendations | 2 | 25 | 10 | 40% |
| ui-input-trigger | 1 | 25 | 17 | 68% |
| ui-plugin-market | 2 | 24 | 19 | 79% |
| ui-entry-customization | 1 | 21 | 14 | 66% |
| ui-connector-account | 1 | 15 | 0 | 0% |
| ui-settings-subagent | 1 | 15 | 9 | 60% |
| ui-theme | 4 | 14 | 1 | 7% |
| ui-permission-presets | 2 | 13 | 0 | 0% |
| ui-sidebar-browser | 2 | 12 | 11 | 91% |
| ui-action-cards | 2 | 12 | 0 | 0% |
| ui-context-menu | 3 | 12 | 2 | 16% |
| ui-settings-shell | 1 | 9 | 0 | 0% |
| ui-skill | 1 | 7 | 1 | 14% |
| ui-file-drag | 1 | 6 | 0 | 0% |
| locale | 1 | 4 | 0 | 0% |
| ui-reference | 1 | 4 | 0 | 0% |
| ui-settings-agent-loop | 1 | 4 | 0 | 0% |
| ui-secret-mask | 1 | 3 | 0 | 0% |
| ui-account-notifications | 2 | 2 | 0 | 0% |
| ui-directory-picker-native | 1 | 1 | 0 | 0% |
| ui-settings-session-log | 1 | 1 | 0 | 0% |
| ui-approval | 1 | 1 | 0 | 0% |
| ui-slots | 1 | 1 | 0 | 0% |

## 渲染最多的文件

| 文件 | 用例 | 渲染 |
|---|---|---|
| ui-workspace · workspace-browser | 60 | 58 |
| ui-directory-picker-browse · directory-browser | 60 | 58 |
| ui-plugin-manager · components | 60 | 56 |
| ui-schedule · host-task-editor | 60 | 56 |
| ui-conversation · input-bar | 60 | 54 |
| ui-chat · chat-view | 60 | 54 |
| ui-trajectory · table | 60 | 50 |
| ui-schedule · task-manager-page | 51 | 50 |
| ui-settings-models · components | 60 | 48 |
| ui-sidebar-documentpreview · text-preview | 48 | 46 |
| ui-sidebar · sidebar-root | 46 | 37 |
| ui-settings-models · provider-form | 60 | 37 |
| ui-settings-web-search · card | 37 | 34 |
| ui-settings-models · retry-policy | 33 | 32 |
| ui-primitives · menu-submenu | 49 | 31 |
| ui-jobs · jobs-section | 47 | 29 |
| ui-chat · reasoning-row | 36 | 28 |
| ui-subagent · conversation-ui | 60 | 28 |
| ui-shortcuts · reference | 32 | 28 |
| ui-tool · ask-question-row | 60 | 27 |
| ui-model-selection · model-select | 60 | 26 |
| ui-settings-models · model-reasoning-efforts | 44 | 24 |
| ui-agent-preset · section | 30 | 24 |
| ui-conversation · input-scenarios | 24 | 24 |
| ui-sidebar · panel-list | 23 | 22 |
| ui-plugin-market · discover | 22 | 19 |
| ui-trajectory · views | 46 | 18 |
| remote-connection · section | 39 | 17 |
| ui-tool · terminal-card | 59 | 17 |
| ui-conversation · skeleton | 42 | 17 |
| ui-input-trigger · menu-view | 25 | 17 |
| ui-settings-account · desktop-onboarding | 49 | 17 |
| ui-conversation · queue-dock | 36 | 16 |
| ui-chat · transcript-view-row | 17 | 16 |
| ui-sidebar-files · file-tree | 22 | 15 |
| ui-settings-general · settings-root | 34 | 15 |
| ui-sidebar-terminal · terminal-body | 27 | 15 |
| ui-dockkit · tab-layout | 20 | 14 |
| ui-conversation · input-matrix | 16 | 14 |
| ui-entry-customization · menu | 21 | 14 |

## 没有渲染出界面的文件（187）

这些用例只断言数据结构/状态，不挂载 React 树；其中若有应当出画面的，按清单补。

- locale · language-row
- ui-account-notifications · view
- ui-action-cards · card
- ui-action-cards · settings-row
- ui-agent-preset · components
- ui-agent-preset · create-plugin-menu-item
- ui-agent-team · team-disable-confirmation
- ui-agent-team · team-disable-confirmation-callbacks
- ui-agent-team · team-mode
- ui-attachment · attachment-rail
- ui-attachment · drop-overlay
- ui-attachment · message-image
- ui-brand-official · browser-plugin
- ui-brand-official · home-whale
- ui-brand-official · pixel-whale
- ui-chat · apply-inject
- ui-chat · approval-command
- ui-chat · assistant-markdown-path-images
- ui-chat · chat-apply
- ui-chat · chat-scroll
- ui-chat · compaction-item
- ui-chat · context-menu
- ui-chat · flow-motion
- ui-chat · flow-motion-scope
- ui-chat · image-labels
- ui-chat · presentation-policy
- ui-chat · quota-notice
- ui-chat · running-status
- ui-chat · running-whale-tail
- ui-chat · system-prompt-row
- ui-chat · text-interaction
- ui-chat · text-selection
- ui-chat · tool-updates
- ui-chat · turn-trigger
- ui-chat · turn-usage-panel
- ui-chat · use-disclosure
- ui-chat · user-origin-slot
- ui-chat · views-type-chain
- ui-connector-account · components
- ui-context-menu · button
- ui-context-menu · trigger
- ui-conversation · apply-wiring
- ui-conversation · assembly-surfaces
- ui-conversation · enter-behavior-row
- ui-conversation · keymap-routing
- ui-conversation · lexical-editor-core
- ui-conversation · quote-composer
- ui-conversation · quote-user-text
- ui-conversation · reference-chip
- ui-conversation · selection-survival
- ui-conversation · views-type-chain
- ui-deliverables · present-row
- ui-deliverables · presented-file-card
- ui-dockkit · split-room
- ui-file-drag · plugin
- ui-goal · goal-command-input
- ui-goal · goalbar
- ui-layout · app-frame
- ui-layout · document-title
- ui-message-feedback · browser-plugin
- ui-message-feedback · message-feedback-actions
- ui-open-in-app · file-applications
- ui-open-in-app · file-route-action
- ui-open-in-app · open-in-app-action
- ui-open-in-app · open-toast
- ui-permission-presets · permission-presets-row
- ui-permission-presets · permission-select
- ui-plan · plan-mode-control
- ui-plan · plan-preview
- ui-plugin-manager · browser-plugin
- ui-plugin-manager · settings-link
- ui-plugin-market · plugin-detail
- ui-plugin-recommendations · browser-plugin
- ui-plugin-recommendations · card
- ui-primitives · SegmentedTabs
- ui-primitives · UserMessageBubble
- ui-primitives · checkbox
- ui-primitives · code-card-controls
- ui-primitives · code-highlighting
- ui-primitives · command-text
- ui-primitives · config-field
- ui-primitives · context-menu
- ui-primitives · detail-document
- ui-primitives · file-type-icon
- ui-primitives · hover-card
- ui-primitives · hover-card-group
- ui-primitives · icons
- ui-primitives · image-drag
- ui-primitives · image-lightbox
- ui-primitives · image-preview
- ui-primitives · inline-editor
- ui-primitives · markdown-file-links
- ui-primitives · markdown-image-entries
- ui-primitives · markdown-path-images
- ui-primitives · markdown-render-units
- ui-primitives · marquee
- ui-primitives · menu-anchor-visibility
- ui-primitives · menu-anchor-width
- ui-primitives · menu-submenu-position
- ui-primitives · menu-surface
- ui-primitives · path-label
- ui-primitives · quote-preview
- ui-primitives · row-drag-preview
- ui-primitives · segmented-control
- ui-primitives · settings-fields
- ui-primitives · settings-form
- ui-primitives · state-dot
- ui-primitives · streaming-code-block
- ui-primitives · switch
- ui-primitives · tag
- ui-primitives · text-shimmer
- ui-primitives · toast
- ui-primitives · tooltip
- ui-primitives · use-anchored-max-height
- ui-primitives · use-dismiss-on-outside-pointer
- ui-primitives · useClipboardCopy
- ui-reference · file-reference
- ui-renderer · app
- ui-renderer · bind
- ui-renderer · factory-slots
- ui-renderer · hoc-slots
- ui-renderer · inline-slots
- ui-renderer · keyed-hook-member
- ui-renderer · scoped-slots
- ui-renderer · scoped-slots-real-core
- ui-renderer · session-provider
- ui-renderer · stale-authorization
- ui-renderer · ui-renderer
- ui-renderer · use-projection
- ui-schedule · delete-toast
- ui-schedule · new-session-limit
- ui-schedule · schedule-create-card
- ui-schedule · session-schedule-mark
- ui-schedule · session-schedule-shared
- ui-secret-mask · secret-text
- ui-settings-account · desktop-onboarding-entry
- ui-settings-account · onboarding
- ui-settings-account · onboarding-surface
- ui-settings-account · quota-notice
- ui-settings-agent-loop · card
- ui-settings-general · desktop-update
- ui-settings-general · section-view
- ui-settings-models · model-input-types
- ui-settings-models · welcome-notice
- ui-settings-shell · card
- ui-sidebar · apply
- ui-sidebar · sidebar-snapshot
- ui-sidebar-browser · browser-title
- ui-sidebar-documentpreview · code-registration
- ui-sidebar-documentpreview · excel-body
- ui-sidebar-documentpreview · html-body
- ui-sidebar-documentpreview · loading-indicator
- ui-sidebar-documentpreview · markdown-frontmatter-fallback
- ui-sidebar-documentpreview · office-font-notice
- ui-sidebar-documentpreview · pdf-body
- ui-sidebar-documentpreview · summary-preview
- ui-sidebar-documentpreview · text-title
- ui-sidebar-files · file-tree-factory
- ui-sidebar-files · file-tree-interactions
- ui-sidebar-files · files-body
- ui-sidebar-files · files-navigator
- ui-sidebar-files · files-title
- ui-sidebar-files · navigation
- ui-sidebar-files · search
- ui-sidebar-right · expand-button
- ui-sidebar-right · seat
- ui-sidebar-right · tab-info
- ui-sidebar-terminal · cleanup
- ui-slots · type-chain
- ui-subagent · session-drop
- ui-theme · appearance-row
- ui-theme · font-family-row
- ui-theme · font-size-row
- ui-tool · assembly-surfaces
- ui-tool · coverage-tails
- ui-tool · toolview-type-chain
- ui-trajectory · cell
- ui-trajectory · layout
- ui-user-questions · QuestionReplyView
- ui-user-questions · plan-review-panel
- ui-user-questions · user-questions-composer
- ui-workspace · access-assembly
- ui-workspace · rename-assembly
- ui-workspace · rows
- ui-workspace · session-actions
- ui-workspace · session-context-menu
- ui-workspace · workspace-picker-factory

## 运行失败（31）

- `ui-directory-picker-native · client-flow` › <import> — `import failed`
- `ui-sidebar-right · flash` › marks the named docked or floating pane until its own animation ends — `eval: Cannot read properties of null (reading 'innerText')`
- `ui-primitives · code-block` › lazily loads every extension grammar: plain first, highlighted after load — `eval: watchdog`
- `ui-model-selection · model-select` › hides the inherited effort until a listed model is selected — `eval: Runtime.callFunctionOn timed out. Increase the 'protocolTimeout' setting i`
