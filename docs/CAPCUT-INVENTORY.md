# 剪映（CapCut 国内版）静态分析清单

## 0. 取证信息

| 项 | 值 |
| --- | --- |
| 包名 | `com.lemon.lv` |
| 版本 | `versionName 22.4.0` / `versionCode 224001600`（`apktool.yml`） |
| SDK | minSdk 21 / targetSdk 34 |
| APK | 381,073,903 字节，`application/vnd.android.package-archive` |
| Dex | 51 个 `classes*.dex` |
| 资源字符串 | `res/values/strings.xml` 共 **44,748** 条，其中中文 **43,536** 条 |
| Activity | Manifest 中 **644** 个 `<activity>` |
| 权限 | 87 个（含 READ_MEDIA_VIDEO/IMAGES/AUDIO、RECORD_AUDIO、FOREGROUND_SERVICE_MICROPHONE、POST_NOTIFICATIONS、DETECT_SCREEN_CAPTURE） |

方法：`apktool d -s --no-assets` 解包，静态读取 Manifest/strings，并用 dex 字符串表做类名统计。**没有**运行 App、没有联网抓包、没有提取云素材。特效/滤镜/贴纸目录由服务端下发，因此本清单给的是**分类与结构 + 可静态确认的条目**，不是云端目录全量。

## 1. 架构：原生 NLE 引擎 + Java UI

dex 中 `com/vega/middlebridge/swig` 出现 **13,981** 个类/符号，是所有包中最大的一块。`middlebridge` + `swig` 说明剪辑内核是 **C++ 引擎（时间轴数据模型 + 渲染/导出）通过 SWIG 绑定到 Java**，UI（Kotlin）只负责面板与交互，编辑操作归一化为引擎指令。

对照我们：MyMD 的时间轴模型在 Kotlin（`model/Timeline.kt`），渲染分 ExoPlayer/GL 两条路径，导出走 ffmpeg 命令行。**结构差异是根本差异**：他们一份模型驱动预览+导出，我们有三处近似实现（预览合成、GL 合成、ffmpeg filtergraph），这也是"预览≠导出"类 bug 的根源。

主要模块（dex 类名前缀计数，Top）：
`edit/base` 7,771、`cutsameedit/biz` 4,821、`feedx/main` 3,620、`multiagent/agent` 3,593、`edit/editpage` 2,998、`audio/tone` 2,085、`audio/aimusic` 1,983、`libsticker/view` 1,912、`edit/video` 1,340、`edit/videoeffect` 976、`edit/palette` 805、`export/edit` 819、`edit/figure`（美颜/人体）1,177。

## 2. 信息架构（可确认的页面）

| 阶段 | Activity |
| --- | --- |
| 首页/相册 | `com.vega.main.MainActivity`、`home.SelectPhotoActivity`、`com.vega.gallery.main.MainMediaActivity` |
| 草稿选择 | `com.vega.localdraft.SelectDraftActivity`、`SelectDraftToLoadActivity`、`MyAllDraftActivity` |
| 编辑 | `com.xt.edit.EditActivity`、`com.vega.edit.editpage.activity.EditActivity`、`CommonEditorMainActivity`、`LiteEditorActivity`、`CutSameEditV2Activity` |
| 素材中心 | `com.xt.edit.design.stickercenter.MaterialCenterActivity`、`AlbumDetailActivity` |
| 抠图/抠像 | `com.xt.edit.design.cutout.CutoutActivity`、`PicCutoutActivity`、`CommonCutoutActivity` |
| 画幅外扩/构图 | `VideoFrameAdjustActivity`、`AIExpandActivity` |
| 导出 | `com.vega.export.edit.view.ExportActivity`、`ExportPublishActivity` |
| 录制 | `com.vega.recorder.MainCameraSelectActivity` |
| 脚本/口播 | `com.vega.script.ui.ScriptEditActivity` |

## 3. 时间轴与轨道（Manifest + 字符串证据）

- 轨道类型（字符串精确命中）：`主轨`、`画中画`、`音频`、`文本`、`贴纸`、`特效`、`调节`、`滤镜`。
- 轨道操作：`层级`、`分割`、`复制`、`删除`、`替换`、`裁剪`、`调整轨道长度`。
- 特效/文字/贴纸是**独立轨道**（不是片段属性），所以能叠加多条、能对齐时长；字符串里明确出现"调整特效轨道长度，使其只对…生效"。
- 时长约束提示："音频/字幕/贴纸不能超出视频时长"。
- 关键帧：`激活关键帧提示`、`修改调节项会丢失已修改的关键帧，是否继续`（说明调节与关键帧同一图层属性系统，改参数会丢关键帧 → 我们也要有同样的确认逻辑）。

## 4. 面板与工具（字符串精确命中）

- 一级工具：剪辑、音频、文本、贴纸、画中画、特效、滤镜、调节、比例、蒙版、混合模式。
- 蒙版形状：`线性`、`镜面`、`圆形`、`矩形`、`爱心`、`星形`、`三角形`（+ 羽化、反转）。
- 混合模式（可确认字符串）：`正常`、`正片叠底`、`滤色`、`叠加`、`柔光`、`颜色加深`、`线性减淡`、`差值`、`色相`、`饱和度`、`颜色`、`明度`、`禁止`。
- 调节项：`亮度`、`对比度`、`饱和度`、`光感`、`锐化`、`高光`、`阴影`、`色温`、`色调`、`褪色`、`暗角`、`颗粒`、`清晰`、`HSL`。
- 变速：`常规变速`、`曲线变速`（字符串"支持曲线变速、顺滑慢动作"）。
- 关键帧曲线：`线性`、`缓入`、`缓出`、`自定义`。
- 动画分类：`入场动画`、`出场动画`、`组合动画`、`循环动画`、`文字动画`、`字幕动画`。
- 比例：`9:16`、`16:9`、`1:1`、`4:3`、`3:4`、`2:1`、`1:2`、`2:3`。
- 导出：`分辨率`、`帧率`、`码率`、`格式`；档位字符串含 `4K`、`2K`、`1080P`、`720P`；`默认使用草稿帧率，修改后导出画面流畅度降低`（说明帧率可脱离工程设置）。
- 音频：`音量`、`淡入`、`淡出`、`变声`、`AI变声`、`降噪`、`添加踩点`、`录音`、`配音`。
- 美颜/人体：`美颜`（关/低/中/高）、`瘦脸`、`大眼`、`匀肤`。

## 5. 性能与存储（字符串证据）

| 现象 | 证据 | 对应我们的做法 |
| --- | --- | --- |
| 内存压力主动清理 | "手机剩余内存不足，可以清除%dMB缓存…该操作不会影响到你的草稿文件" | 我们有 `trimMemory`，但没有"提示+可清理量" |
| 缓存与草稿解耦 | "清理缓存…不会影响到你的草稿" | 我们草稿与缓存都在 app 私有目录，需明确可清理边界 |
| 高参数卡顿提示 | "高参数视频性能消耗较大，可能会引起卡顿" | 我们缺显式提示 |
| 草稿帧率可独立 | "默认使用草稿帧率，修改后导出画面流畅度降低" | 我们导出帧率已可独立，但缺该提示 |
| 设备能力门控 | "因设备性能问题，暂不支持使用本功能" | 我们的 `RenderArbiter` 只做 2 路，缺 UI 提示 |

## 6. 与 MyMD 的差距（按证据重排）

P0（结构性，必须做）：
1. **统一编辑模型**：剪映是"引擎模型 → 预览/导出同源"。我们是三套近似实现。要把 `Timeline`+`EditPlan`+`GlCompositor` 收敛成**单一渲染描述**，预览与导出都消费它。
2. **上下文工具条 + 二级面板**（`#68`）。
3. **独立的效果轨道**：特效/滤镜/调节应可作为轨道存在并可调长度，而不是片段属性。
4. **比例切换**（9:16/16:9/1:1/4:3）。
5. **八手柄 + 数值浮层 + 吸附提示**（`#69`）。

P1：
6. 速度曲线、音频包络拖拽、分离音频（`#70`）。
7. 调节（14 项，至少先做亮度/对比/饱和/色温/锐化）+ 混合模式（12 种）+ 蒙版（7 形状 + 羽化 + 关键帧）（`#71`）。
8. 导出 2K/4K、封面、帧率独立于草稿的提示（`#72`）。
9. 内存不足提示 + 可清理缓存量（新增小项）。

P2：特效轨道/滤镜 LUT、花字模板、贴纸分类、录音、变声、美颜。

## 7. 对 `#67`–`#72` 的修正

- `#68` 追加：一级工具改为 **剪辑/音频/文本/贴纸/画中画/特效/滤镜/调节/比例/蒙版/混合**，其中特效/滤镜/调节面板先给占位（渲染在 `#71`）。
- 新增 `#73`：**统一渲染描述**（Timeline → RenderPlan，预览与导出同源）——这是把"预览=导出"从口号变成结构约束的前提，优先级提到 `#68` 之后。
- `#71` 范围写入具体清单：调节 5 项先行、混合 12 种、蒙版 4 形状（线性/矩形/圆形/爱心）+羽化+关键帧。
- 新增 `#74`：内存/缓存提示与可清理量（P1，小改动）。
