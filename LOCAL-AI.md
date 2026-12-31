# FlipYear 2.18.0 本地 AI 工具箱
从照片详情进入 AI 高清化，再点更多 AI 修图。仍保留已有 Real-ESRGAN 及 FFDNet。
- LaMa：导入已校验的 lama_fp32.onnx，涂抹需要消除的位置，运行真实 ONNX 512×512 网络。只合成涂抹区域，周围像素保持不变。
- Skin Retouching：导入随版本提供的 retouch_generator.onnx。它从 ModelScope 官方 ABPN checkpoint 转换而来，是主精修网络，不包括自动面部定位、自动祛痘或美白网；以手工涂抹保护未选区域。
- Local Dream 和 CalibRaw：分别通过 Android 分享启动已安装应用；若不支持分享，则另存原片副本给它们，处理后用系统选择器回导。不内嵌外部应用或调用收费 API。
- 新工具箱编辑输入长边最多 3072px（低内存时降至 1600/2048px），局部神经网络输入为 512×512。外部结果回导受同样上限限制。原片不改变；旧版高清化仍支持分块原尺寸导出。
- LaMa 208MB，ABPN 约54MB，首次可直接导入版本配套 ZIP（也可单独导入 ONNX），做 SHA-256 和 ONNX I/O 校验。模型保存在应用私有目录内，可以清理。一旦安装不需要联网或登录。
- 低内存/较老设备运行速度与安卓真机兼容性尚需验收；模型经桌面 CPU 推理验证，不能视作安卓真机测试。
- 许可证及模型来源保存在 assets/local-ai-licenses。
