# 并行工作分工（写作用域）

两条线在同一个工作树里，为避免互相覆盖，约定如下。

## 聊天 / 侧栏这条线（lead）

写入这些文件：

- `app/src/main/java/com/termux/app/KiluxAgentActivity.java`
- `app/src/main/java/com/termux/app/KiluxChatAdapter.java`
- `app/src/main/java/com/termux/app/KiluxMarkdown.java`
- `app/src/main/java/com/termux/app/KiluxClient.java`
- `app/src/main/java/com/termux/app/KiluxRoundedBackgroundSpan.java`
- `app/src/main/java/com/termux/app/KiluxModelMenu.java`
- `app/src/main/java/com/termux/app/KiluxPermissionMenu.java`
- `app/src/main/java/com/termux/app/KiluxSessionMenu.java`
- `app/src/main/java/com/termux/app/KiluxCommandMenu.java`
- `app/src/main/java/com/termux/app/KiluxStatusDotView.java`
- `app/src/main/res/layout/{activity_kilux_agent,view_composer,view_approval,item_chat_*,item_session,item_workspace_group}.xml`
- `app/src/main/res/drawable/ic_*`、聊天用 `bg_*`

## 设置这条线（另一个 agent）

- `app/src/main/java/com/termux/app/SettingsActivity.java` 及 `settings/` 下的新类
- `app/src/main/res/layout/*settings*.xml`、`activity_settings*.xml`
- 侧栏底部的齿轮入口（已出现在 `view_drawer.xml` 里）

## 共享但低频的文件

`view_drawer.xml` 两边都会碰：

- 聊天线只在删除品牌图标、给折叠按钮加 id 时做「最小替换」，不重排结构。
- 设置线加齿轮与设置入口时同理。

改完各自跑一次 `./gradlew assembleDebug --offline` 即可，不需要 `clean`。
