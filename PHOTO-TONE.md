# FlipYear 2.20.0：AI 精修工作室

保持 2.19.0 所有 AI 功能。覆盖安装同一开发签名；原片及先前导入的 YuNet / GFPGAN / NAFNet、LaMa / ABPN 保留。

从照片详情进入 AI 高清化，再进入 AI 精修工作室。

## 新功能
- 自然光影自动选择：暗图选 Retinexformer，其他图片用低强度 IAT 曝光校正，仍需用户预览。
- Retinexformer（resenh-web-dl 的纯网络导出，非 hybrid）真实暗光预测，IAT LOL-v1（快速暗光）和 IAT 曝光权重直接内置 APK。试验中 IAT LOL-v2 出现灰雾，未纳入本版。
- 光影模型运行在 256/320 长边的全画面代理图，按 16 对齐；将预测色调场融合到当前编辑尺寸的原图像素，保留真实高频纹理。它不是全分辨率去噪或大模型图像重绘。可勾选原色倾向，减少色彩偏移（不是专门的人脸肤色分割模型）。
- DDColor paper tiny INT8 上色：可以导入单独的可选 ZIP 或 ONNX。使用 512² RGB 灰度输入，预测 Lab a/b 颜色，保留原片 Lab L 通道，用色域压缩避免明显截断。上色是 AI 推断、不代表历史真实颜色。
- 在上一次结果上继续下一步：比如 去模糊 → 暗光 → 人脸 → Real-ESRGAN 2×；原片可随时比较，任意时刻独立导出。用户不勾选时从原片开始，避免重复叠加。
- Real-ESRGAN 2× 直接使用原有 SDK 的 FAST_PHOTO 神经网络，输出限制 16MP 及内存防护；大型原片请使用原来的高清化分块输出。
- 无运行时网络请求，不用注册或订阅。免费模型包只有新增 DDColor；原有 2.19.0 ZIP 继续兼容。
- 用户不必下载内置 IAT / Retinexformer 模型，构建端通过 scripts/fetch-photo-tone-models.py 按固定版本及 SHA-256 获取和验证原文件；Android 运行只读取签名 APK 内的资产。
- 预览和另存沿用原有长边 1600/2048/3072 的内存限制，2× 和去模糊另有明确工作尺寸或限制。不会覆盖原片。

## 已验证
- 桌面 CPU ONNX Runtime 1.22.0（四线程）＋生产 Java PhotoToneMath 融合，对 NASA astronaut 人像的合成曝光变化进行复现：Retinexformer 85% 8.25→16.55 dB，IAT LOL-v1 85% 8.25→22.14 dB，IAT 曝光 85% 14.08→22.86 dB。只代表此一合成测试，实际上色/曝光效果随照片而变化。
- DDColor 75%：512×512 推理有效，生产 Java Lab 色彩融合后 mean |ΔL| = 0.058 Lab 单位（该测试样图）。
- PhotoToneMath 518 个精确检查通过，包括零强度恒等、颜色范围、原亮度保持、Alpha 保留、插值等。
- 新增 Android instrumentation smoke（动态载入打包模型、检查尺寸及源图片不变）。本地无设备或 KVM，Android 真机与完整工作室交互仍未验收。
- 版本 APK 构建、开发签名、原 AAR、各 ABI 和内置模型哈希、zipalignment 验证。
