# 原生 GL 合成器 spike（#76 / 计划 B）

> 结论先行：**defer（暂缓），不采用也不放弃。** 模拟器上 4 层帧 Native 比 Kotlin 快
> **-32.8 %**（p50 6490 → 4362 µs），看起来越过 30 % 门槛；但把固定开销剔掉后，
> 每层合成本身 Native 反而**慢 8.9 %**。收益几乎全部来自「少一次跨线程提交 + 一次
> FBO/交换」，这部分在 Kotlin 里就能拿走。真机数据缺失，不能据此上 C++。

## 1. 原型是什么

一次性 spike，放在 `app/src/main/cpp/`，**未接入生产预览/导出路径**，只由一个隐藏调试页
`ui/DebugNativeCompareScreen.kt` 调用（设置 → 版本连点 7 次 → 原生合成对比）。

- `native_compositor.cpp`：JNI `nativeRenderFrame(width, height, ops, textures)`。
  `ops` 每层 16 个 float：目标矩形、alpha、旋转、线性蒙版（角度/偏移/羽化/开关）、
  源裁剪；绘制到 FBO，预乘 alpha 混合，结束时 `glFinish`。
- `NativeCompositor.kt`：JNI 绑定；`nativeUploadBitmap` / `nativeRenderFrame` /
  `nativeReadPixels` / `nativeEmpty` / `nativeRelease`。
- `DebugNativeCompareScreen.kt`：同一份 `RenderPlan` 渲染两遍。Kotlin 侧用
  `GlCompositor.drawOpsSync` 输出到 `ImageReader` 背的 `Surface`；Native 侧读 FBO
  回 `Bitmap`。两侧结果并排显示，并按 100 帧、预热 15 帧统计 p50 / p95。
- 构建：`app/build.gradle.kts` 增加 `ndkVersion 26.1.10909125` + `externalNativeBuild`
  （arm64-v8a、x86_64 都产出 `libnativecompositor.so`，APK 已验证）。

一处**仅调试用**的生产代码改动：`GlCompositor.setDebugGpuFinishSync(true)`，让
`drawFrameSync` 在 swap 后补一个 `glFinish`，否则两侧计时口径不一致（Kotlin 测到
submit 就返回，Native 测到 GPU 完成）。默认关闭，预览与导出路径行为不变。

## 2. 计时口径

- 单帧 = **CPU 提交 + GPU 完成**。两侧都含 `glFinish`。
- Kotlin 的 `ImageReader` 出队不在计时区内（否则测的是队列等待，不是合成）。
- 空调用：Kotlin 空函数批 100 万次取均值；JNI 逐次计时（批量化会把边界成本藏进循环里）。
- 环境：`emulator-5556`，x86_64 API 34，**Google SwiftShader 软件 GLES 3.0**。
  28 核宿主机，`-gpu swiftshader_indirect`。
- **这些数字只代表软件光栅化的方向性，不代表手机 GPU。真机（至少一台中端 + 一台旗舰）
  必须复测后才可做取舍。**

原始日志：18 次完整运行的 `NativeSpike` logcat 已汇总进下表；行内是 18 次的中位数，
括号里是 min–max。

## 3. 结果（µs/帧，1920×1080，100 帧）

| 场景 | Kotlin `GlCompositor` p50 | Native JNI p50 | Native 相对 Kotlin |
| --- | --- | --- | --- |
| 空调用（JNI 边界） | 0.00025（批 1M） | 0.25（逐次，195–374 ns） | — |
| 0 层（clear + 交换 + glFinish） | 3158（2780–3582） | 734（260–793） | **−76.8 %** |
| 2 层 | 5846（5523–6517） | 3952（3312–4246） | **−32.4 %** |
| 4 层 | 6490（6233–6814） | 4362（3678–4792） | **−32.8 %** |
| 4 层 + 线性蒙版 + 羽化 | —（Kotlin 未实现蒙版，#71） | 4284（3707–4654） | — |

p95（18 次中位数）：

| 场景 | Kotlin p95 | Native p95 |
| --- | --- | --- |
| 0 层 | 6172 µs | 1234 µs |
| 2 层 | 9055 µs | 5594 µs |
| 4 层 | 9084 µs | 6018 µs |
| 4 层 + 蒙版 | — | 6086 µs |

分解（用 0 层扣掉固定成本后的**边际每层**成本）：

| | 固定/帧 | 边际/层 | 4 层合计 |
| --- | --- | --- | --- |
| Kotlin | 3158 µs | ~833 µs | 6490 µs |
| Native | 734 µs | ~907 µs | 4362 µs |

- **JNI 边界成本 ≈ 0.25 µs/次**（逐次调用 p50 约 0.2–0.37 µs）。每帧一次调用的
  JNI 开销完全可以忽略：它是帧耗时（数千 µs）的万分之一。
- 固定开销差 **−2424 µs**，是总差距 **−2128 µs** 的全部来源还有富余。
- 纯合成工作：`(4362−734)−(6490−3158) = +292 µs`，即 **Native 每层反而慢 ≈ 8.9 %**
  （软件光栅化下 SwiftShader 对 C++ 路径与 GLES 驱动调用量都更敏感，且 Native 路径
  多了 `GetFloatArrayElements` 的数组拷贝与每层 `uniform` 上传）。
- 蒙版在 4 层基础上几乎免费（4284 vs 4362 µs，落在噪声内）。

## 4. 代码路径差（10 行）

```text
- encoder thread ──post──> GlCompositor.HandlerThread ──drawFrameSync──> EGL Surface (ImageReader / encoder)
-   每帧: snapshot+sort ──> 每层: 2×glUniformMatrix4fv + drawArrays ──> eglSwapBuffers ──> [debug] glFinish
+ caller thread ──JNI──> nativeRenderFrame (同一线程, 不跨线程) ──> glDrawArrays×N ──> glFinish ──> FBO
+   op 以 FloatArray 平铺传入 (16 float/层), 纹理 id 以 IntArray 传入, 无对象/矩阵分配
+   蒙版是片元着色器里的 smoothstep, 不额外增加 draw call
```

实际固定开销差来自三件事，全部可以在 Kotlin 内复刻：① 不再 `handler.post` 跨线程 +
`CountDownLatch` 等回主线程（0 层帧 Native 快 2.4 ms 主要就是这个）；② 渲染到 FBO 而不是
window surface（无 BufferQueue 生产者/消费者的排队）；③ 没有每层 `GlMatrix.multiply`
产生的 `FloatArray` 分配与 `GlLayer` 快照拷贝。

## 5. 建议：defer

门槛（事前定下）：**4 层帧 p50 至少快 30 % 才考虑 adopt**。

- 表面上 4 层 **−32.8 %** 达标，但拆开后纯合成是 **+8.9 %（更慢）**，达标靠的是固定开销，
  而固定开销不是 C++ 的专利。换成真机 GPU，固定开销占比会大幅下降（GPU 合成一帧远快于
  SwiftShader），届时 −32.8 % 很可能缩水到个位数。
- JNI 边界 0.25 µs 说明「JNI 本身贵」这个 adopting 理由不成立。
- 结论：**defer**。先在 Kotlin 侧做低风险优化（导出/预览路径去掉每帧跨线程 round-trip、
  直接用 FBO 或 `Surface` 直写、复用矩阵缓冲、按需 `glFinish`），再在真机上复测；
  若那时 4 层仍 ≥30 % 且纯合成不为负，才考虑把 `GlCompositor` 的绘制循环下沉到 C++。
- **drop 的条件**：真机上 Kotlin 侧优化后 4 层差距 <10 %，则永久关闭计划 B。

### 已知限制

- 软件 GPU（SwiftShader）：所有绝对数字偏大 1–2 个数量级，比值也可能与真机不同。
- Kotlin 侧走 `ImageReader` 出图（为了能读回对比图），比生产路径的 encoder/显示 surface 多一
  点排队；Native 侧是 FBO。两者都避免了显示刷新节流，但机制不同。
- 蒙版只有线性 + 羽化；Kotlin 侧未实现蒙版，无法做同功能对比。
- `RenderPlan` 现有 6 种 op，spike 只覆盖 IMAGE/PIP 类纹理层；文字/贴纸/调节/混合模式未覆盖。
- 未测功耗、未测连续 60 s 播放的热稳定性；只用 100 帧短跑。

## 6. 如何复现

```bash
export JAVA_HOME=$HOME/.local/jdk
export ANDROID_HOME=$HOME/.local/android-sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH
./gradlew assembleDebug
adb -s emulator-5556 install -r app/build/outputs/apk/debug/app-debug.apk
# 设置 → 版本连点 7 次 → 原生合成对比 → 开始
adb -s emulator-5556 logcat -s NativeSpike
```

删除方式：删掉 `app/src/main/cpp/`、`ui/DebugNativeCompareScreen.kt`、
`render/NativeCompositor.kt`、`AppNav`/`MainActivity`/`SettingsScreen` 里的三处入口、
`build.gradle.kts` 的 `externalNativeBuild`/`ndkVersion` 块，以及 `GlCompositor` 里的
`setDebugGpuFinishSync`。