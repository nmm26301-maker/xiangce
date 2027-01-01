# FlipYear 2.21.0 织物细节精修

照片详情 → AI 高清化 → AI 精修工作室 → 织物细节精修。默认为单图，2 倍，强度 85%。双击预览指定对比位置，拖动分隔线，双指缩放或选 100%、200%、400%。百分比按输出像素计算。可另存 PNG，原图保留。

## 处理方法与边界

* 安装包自带 Real-ESRGAN general x4v3 的 ONNX 导出。构建时固定模型版本并校验 SHA-256。执行时不联网，无订阅和调用费用。原有快速超分模式仍可选。
* 根据浅色纹理调整输入亮度与局部对比度。模型使用 34 像素边界分块，4 倍预测可以按 2 × 2 子像素平均得到 2 倍输出。最后对深色与偏差较大的预测降低融合权重。对人脸没有做身份识别。
* 仅用户主动选择同尺寸参考图时，检查构图及大范围明暗差，向浅色区域转入两张工作图之间的亮度高频差，再运行超分。不能自动配准，局部移位可能出现重影。清除参考可回到单图推理。融合强度控制超分步骤，参考图纹理的加入单独由参考选择控制。
* 接受编辑预览工作图，沿用内存分级。4 倍输出需要更多内存，最高 25165824 像素，单边上限 8192。输入已缺失的织线可能被简化或推断出错误的形状。保存大图建议查看原尺寸。
* 桌面验证使用 ONNX Runtime Java 1.22.0 和相同内核。tests/fabric/FabricCheck.java 可与 FabricDetail.java 和 PairedTexture.java 一同编译，传入模型路径检查分块边缘、取消、输入保护及参考图拒绝。Android 仪器测试在 tests/android-ai/AiSmoke.java，需设备或模拟器。

## 2.22.0 离线整合

ARM64 的 Full 包附带 LaMa、ABPN、YuNet、GFPGAN、NAFNet 与 DDColor。工具箱及工作室在首次使用时按需解压所选模型。使用旧导入目录，读取前会校验摘要，清除后可从 Full 包重新解压。Lite 包和通用调试构建保留原来的导入逻辑。两个外部应用仍为独立的可选联动入口。

单图和参考辅助均增加亮度与色差约束下的方向细节处理，沿四个方向检查邻域，压低过亮的预测。处理以实际纹理为依据，可能留下或加重原有伪影，缺少的信息无法保证恢复。

运行 build-android.sh 后，用下面的命令生成两种同签名 ARM64 构建。模型输入按照 2.18、2.19、2.20 三个离线模型包的顺序列出。ANDROID_BUILD_TOOLS 应指向包含 apksigner、zipalign、aapt2 的目录。

```sh
python3 scripts/pack-offline-models.py build/extra.zip local.zip hd.zip color.zip
mkdir -p build/packages
bash scripts/arm64-offline.sh build/extra.zip build/packages
```
