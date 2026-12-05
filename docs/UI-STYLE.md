# MyMD 控件与视觉 Token（v3 · 紧凑圆角矩形）

Issue #55 / #56 的落地说明。用户反馈：**按钮太大、太圆，应该是紧凑的圆角矩形**。
所有尺寸由 `app/src/main/kotlin/com/mymd/app/ui/theme/Tokens.kt` 统一提供，
新控件必须引用 token，不要写死数值。

## 1. 圆角

| Token | 值 | 用途 |
|---|---|---|
| `Radii.control` | 12 dp | 所有按钮、chip、输入框、分段控件 |
| `Radii.card` | 16 dp | 卡片、对话框、缩略图 |
| `Radii.sheet` | 22 dp | 底部弹层（`ModalBottomSheet` 的顶部圆角） |
| `Radii.pill` | 999 dp | 仅限单字徽标 / 头像；**不得用于按钮** |

`CircleShape` / `RoundedCornerShape(50)` 只允许出现在颜色圆点、勾选圈和头像上。
播放页主播放键原来是 72 dp 圆形，现在为 44 dp × 12 dp 圆角矩形；
`TrimScreen` 的预览播放键同理。

## 2. 控件高度

| Token | 值 | 用途 |
|---|---|---|
| `ControlHeight.sm` | 32 dp | 工具条 chip、时间轴缩放 / 磁吸 / 节拍、检查器 chip |
| `ControlHeight.md` | 36 dp | 底部图标工具条、分段控件、弹层主按钮 |
| `ControlHeight.lg` | 44 dp | 播放控制、主播放键 |
| `ControlHeight.export` | 48 dp | 仅导出流程的主 CTA（开始导出） |
| `ControlHeight.fab` | 52 dp | 仅 FAB（导入 / 添加） |

除导出 CTA 与 FAB 外，任何控件不得超过 44 dp。
每个控件仍保留 48 dp 的触控热区（`heightIn(min = 48.dp)` 外层包裹），视觉尺寸与热区分开。

## 3. 间距、图标、字号

- 4 dp 网格；`Spacing.xs/sm/md/lg/xl = 4/8/12/16/20`。
- 编辑页卡片左右留白 12 dp（`Spacing.editorGutter`）；工作台 16 dp（`Spacing.workbenchGutter`）。
- 图标 `IconSize.sm/md/lg = 18/20/24`：普通控件 18，强调 20，媒体控制 24。
- 字号 `FontSize.xs/sm/md/lg = 11/12/14/16`；`labelSmall` 由 10.5 sp 提到 11 sp。
- 工具条项：36 dp 高、12 dp 圆角、18 dp 图标 + 8 dp 间隔 + 11 sp 标签，不再是胶囊。

## 4. 玻璃样式（唯一一种）

`GlassCard` 只保留一种写法（`GlassTokens`）：

| | 暗色 | 亮色 |
|---|---|---|
| 表面 | 12 % 白 | 92 % 白 |
| 描边 | 1 px 18 % 白 | `Palette.Line` |
| 圆角 | 16 dp | 16 dp |

移除了卡片阴影、内部高光和竖向渐变的混合叠层；层次由 1 px 描边表达。

## 5. 文字与对比度

- 所有颜色来自 `Palette`，不得在界面里写字面色值。
- 次要文字 `Palette.Muted` 的对比度：暗色画布 7.8:1、暗色表面 6.2:1；
  亮色画布 4.6:1、亮色白底 5.0:1 — 均 ≥ 4.5:1。
- 时间轴画布上的刻度、片段名改用 `Palette.Muted` / `Palette.Ink`，
  不再硬编码只在暗色下可读的十六进制色。
- 图标：空闲用 outlined 20 dp，激活用 filled 20 dp，只用一种字重。

## 6. 动效

| Token | 值 | 用途 |
|---|---|---|
| `Motion.pressMs` | 160 ms | 按压反馈（`PressableScale` 0.97，`Motion.easeOut`） |
| `Motion.sheetMs` | 220 ms | 弹层 / 对话框 |
| `Motion.chipMs` | 120 ms | chip 选中 |

按钮不再使用 spring 回弹。

## 7. Do / Don't

**Do**

- 新按钮引用 `Radii.controlShape` + `ControlHeight.sm/md/lg`。
- chip 状态用 2 dp 强调色描边 + 文字色表达，不只靠颜色。
- 徽标（`导出`、`动图·首帧`）可用 `Radii.pillShape`，因为它只有一个词。

**Don't**

- 不要给按钮写 `RoundedCornerShape(50)` / `CircleShape`。
- 不要新增 48 dp 以上的控件，导出 CTA 与 FAB 除外。
- 不要在 `GlassCard` 上叠阴影或渐变；需要层次就加深色描边。
- 不要硬编码颜色（`0xFF...`）；Canvas 上的文字也必须取自 `Palette`。

## 8. 证据

截图目录：`docs/screenshots/ui-style/`（均为 1080×2340 或 2340×1080，深色 / 亮色各一套）。

| 页面 | 亮色 | 深色 |
|---|---|---|
| 工作台 | `light-workbench.png` | `dark-workbench.png` |
| 编辑器 · 竖屏 | `light-editor-portrait.png` | `dark-editor-portrait.png` |
| 编辑器 · 横屏 | `light-editor-landscape.png` | `dark-editor-landscape.png` |
| 导出弹层 | `light-export-sheet.png` | `dark-export-sheet.png` |

前后对比（上 = 旧版，下 = 新版）：

- 工具条：`before-after-toolbar.png`
- 导出弹层：`before-after-export.png`（左 = 旧版，右 = 新版）

复现命令：安装 debug APK 后运行 `scripts/capture_ui.sh light` 与 `scripts/capture_ui.sh dark`。