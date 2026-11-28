# App 图标轮换

Kilux 的桌面图标是 20 张手绘黑白表情，按天轮换。源图在
`assets/branding/kilux-faces/`，顺序和 alias 一一对应。

## 顺序

| # | 名称 | alias |
|---|---|---|
| 01 | 乖巧 | `Icon01` |
| 02 | 无语 | `Icon02` |
| 03 | 微笑 | `Icon03` |
| 04 | 平淡 | `Icon04` |
| 05 | 伤心 | `Icon05` |
| 06 | 嘿嘿笑 | `Icon06` |
| 07 | 平淡2 | `Icon07` |
| 08 | 吃惊 | `Icon08` |
| 09 | 不情愿 | `Icon09` |
| 10 | 十字眼 | `Icon10` |
| 11 | 愤怒 | `Icon11` |
| 12 | 嘴巴卡住 | `Icon12` |
| 13 | 流口水 | `Icon13` |
| 14 | 目瞪口呆 | `Icon14` |
| 15 | 憋笑/害羞 | `Icon15` |
| 16 | 晕 | `Icon16` |
| 17 | 流泪 | `Icon17` |
| 18 | 委屈 | `Icon18` |
| 19 | 发呆 | `Icon19` |
| 20 | 香肠嘴 | `Icon20` |

`icons.json` 还记录了每张图的源文件名、生成资源和矢量矩形数量。

## 时间

- 首次打开：01 乖巧。
- 每天本地时间 **00:01** 切下一张，20 天一轮。
- 打开 App 时按本地日期同步，闹钟晚到也能纠正。
- 开机、修改系统时间、切换时区、App 更新后会重排下一次闹钟。
- 闹钟用 `AlarmManager.setAndAllowWhileIdle`，不申请 `SCHEDULE_EXACT_ALARM`；
  Doze 下可能晚几分钟到几小时，但不依赖精确闹钟权限。
- 强行停止 App 会清掉 alarm，直到下次手动打开；这是 Android 的限制。

## 资源结构

每个表情生成：

- `mipmap-anydpi-v26/ic_launcher_face_XX.xml`：黑色背景 + 矢量前景。
- `drawable/ic_launcher_face_XX_foreground.xml`：128 原图的矩形矢量。
- `mipmap-{m,h,x,xx,xxx}dpi/ic_launcher_face_XX.png`：API 26 以下的位图回退。
- `AndroidManifest.xml` 里的 `app.launcher.IconXX` alias。

`ic_launcher` 固定指向 01，供权限页、DocumentsProvider
等不经过 launcher alias 的地方使用。只提供矩形图标：清单里不声明
`android:roundIcon`，也不再有 `ic_launcher_round*` 资源，桌面按系统
方形形状裁切。原 Termux 的 `>_` 图标仍保留为 `ic_launcher_termux`（方形），
终端启动过场继续使用它。

## 自适应图标比例

自适应图标的前景层是 108×108dp，但只有中央 **72×72dp** 会显示。直接把
128×128 原图铺满 108dp 会放大 1.5 倍并裁掉原图留白。

因此矢量使用：

- `android:width/height="108dp"`
- `android:viewportWidth/Height="192"`
- 原图 128×128 放在 `+32` 偏移的中央

这样中央 72dp 可见区正好显示完整的 128×128 原图，留白和五官比例不变。
`docs/reference/kilux-agent-ui/kilux-icon-proportion-fixed.png` 是原图与桌面
实际图标的对照。

## 维护

新增/替换表情时同步修改：

1. `assets/branding/kilux-faces/` 源图（128×128、纯黑/白）。
2. 对应 `drawable/ic_launcher_face_XX_foreground.xml` 和 mipmap 资源。
3. `AndroidManifest.xml` 的 alias。
4. `KiluxIconRotation.LABELS` 与 alias 命名。
5. `KiluxIconRotationTest` 的数量断言。

不要改回“整张 128 图铺满 108 前景层”的比例；那会把用户画的留白裁掉。
