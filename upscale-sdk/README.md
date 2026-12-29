# FlipYear Upscale Android SDK 1.2.0

独立的 Android AAR 图片超分辨率开发库。真实使用 Real-ESRGAN 模型，不调用任何付费接口，运行时不需要网络权限。可接入 FlipYear 或其他 Android 原生应用。

## 版本范围

- 内置 Real-ESRGAN x4plus（普通照片）和 x4plus-anime（动漫与插画）。
- 新增官方 Real-ESRGAN general-x4v3 快速通用模型和 general-wdn-x4v3 弱降噪模型。构建时将官方 SRVGG 权重转成 NCNN，并逐模型与 PyTorch 输出进行数值一致性检验。
- 4 倍原生神经网络超分；Real-ESRGAN 模式的 1 倍和 2 倍输出由 4 倍网络结果缩小。FFDNet 独立降噪模式仅输出原尺寸。
- NCNN 推理，自动优先 Vulkan GPU，初始化或推理失败后完整重跑 CPU；可显式选 CPU。
- 分块（根据模型选择 24、28 或 36 像素边缘上下文）、后台队列、进度回调、取消、像素与内存限制。
- 输出新 Bitmap，可导出无损 PNG；从不覆盖、写入或回收原图。
- 最低 Android 8.0 / API 26；arm64-v8a、armeabi-v7a、x86_64。
- 不含 GFPGAN、SwinIR、SCUNet、Waifu2x 或 SUPIR 的运行时；后续需分别移植、评估权重许可和设备性能。不能保证复原原图真实细节。

## 接入

把 `FlipYear-Upscale-SDK-1.2.0.aar` 放入应用的 `app/libs/`，在 app/build.gradle 的 dependencies 中加入：

```groovy
implementation files('libs/FlipYear-Upscale-SDK-1.2.0.aar')
```

独立 AAR 不要求宿主额外依赖、联网权限或云端 API。宿主 minSdk 必须至少 26。若宿主设置了 abiFilters，请包含实际目标 ABI。不要将同一个 SDK 重复引用。

```java
import com.flipyear.upscale.Upscaler;
import java.util.concurrent.Future;

Upscaler upscaler = new Upscaler(context);
Future<Upscaler.Result> request = upscaler.submit(
    originalBitmap,
    Upscaler.Options.photo2x(),
    (done, total, backend) -> {
        // worker callback: post progress to UI thread
        // backend may change and progress reset if Vulkan falls back to CPU
    }
);
// 在另一个后台线程等待，绝不能在主线程调用 get()。
// Upscaler.Result result = request.get();
// result.writePng(outputStream); // caller owns/closes the stream
// result.bitmap.recycle();       // when preview/export is finished
// request.cancel(true);          // cooperative: current native tile may take time
// upscaler.close();              // cancels queued work; release with host lifecycle
```

完整选项：
```java
new Upscaler.Options(
    Upscaler.Model.PHOTO, Upscaler.Backend.AUTO,
    4, 64, 4, 32_000_000L
);
```
缩放倍率 1、2、4；tile 32~160；CPU 线程 1~8；最大结果像素 1~64,000,000。实际内存保护可能进一步限制输出。CPU 推理较慢，大照片应优先 1 倍修复/2 倍或降低待处理尺寸。透明通道按原图最近邻保留；RGB 神经网络输出按 sRGB 解释。批量处理按顺序提交，单次最多 8 个等待任务，宿主应逐张释放输出 Bitmap。

## FlipYear 2.16.1 实际接入

相册照片详情页已新增 AI 高清化按钮，读取原片解码后的 Bitmap 而不是相册缩略图；可选择模型、倍率、原始或省内存输入，处理方式，显示进度和取消按钮。用户确认后可另存至同一本相册（独立记录）或手机相册；原片及现有记录保留。不要覆盖原片 URI、修改原片文件或自动删除原片。动态照片输出仅为静态高清副本，不替代动态原文件。PNG 不自动复制 EXIF/GPS；保存时间、相册信息及元数据由宿主决定。高分辨率资源的区域预览和导出由宿主继续负责。

### FlipYear 现有自定义 APK 构建链

当前 FlipYear 也使用 build-android.sh 的 aapt2 / javac / d8 手工构建路径，该路径不会自动识别 AAR。若继续使用该脚本：

1. 将 AAR 解压到 build/upscale-sdk，保留原始 classes.jar、assets 和 jni 目录。
2. javac 的 classpath 加入 AAR 解压出的 classes.jar；d8 的输入也加入该 classes.jar，不要只加入 javac 路径。
3. 将 AAR 的 assets/flipyear-upscale 合并到临时的 APK assets 目录，再交给 aapt2 link；模型 .bin/.param 不压缩，避免模型加载的额外拷贝。
4. 将各 ABI 的 jni/<abi>/libflipyear_upscale.so 放入 APK 的 lib/<abi>/ 下，使用不压缩方式、16KB 对齐后签名。
5. 继续使用原 FlipYear 签名、包名及版本管理方式；不要改动原片文件或原有数据库记录。

上述是集成步骤，独立 AAR 自身不包含相册页面；FlipYear 2.16.1 的宿主代码单独提供 UI。请勿在主线程等待 Future.get()，也勿在处理结束前回收/修改输入 Bitmap。

## 可复现构建

环境：JDK 17、Gradle 8.9、Android SDK 35、NDK 27.2.12479018、CMake 3.22.1。

```sh
python3 -m pip install numpy==1.26.4 ncnn==1.0.20240410
python3 -m pip install torch==2.5.1+cpu --index-url https://download.pytorch.org/whl/cpu
python3 tools/fetch-dependencies.py
python3 tools/convert-general.py
python3 tools/convert-ffdnet.py
gradle :library:assembleRelease
python3 tools/verify-aar.py library/build/outputs/aar/library-release.aar
```

构建阶段下载固定版本的上游 NCNN Android Vulkan 静态库与 Real-ESRGAN 官方 release 中的 NCNN 参数及权重。最终 AAR 含运行时和模型，不再下载任何资源。构建会记录模型和上游归档的 SHA-256；模型文件不在源码 ZIP 内，必须运行下载脚本后构建。应用发布前还应在真机检查 GPU 驱动兼容、耗时、热量、内存与画质。

## 上游

- NCNN 20240410: https://github.com/Tencent/ncnn
- Real-ESRGAN v0.2.5.0: https://github.com/xinntao/Real-ESRGAN
- Real-ESRGAN NCNN: https://github.com/xinntao/Real-ESRGAN-ncnn-vulkan

AAR 内的 assets/flipyear-upscale/licenses 与 provenance.json 记录上游授权及来源。发布/分发前请核对模型权重与所有第三方依赖许可证。

## 1.2.0 新增功能

- `Options.denoise(25)`：官方 FFDNet 彩色降噪模型，原尺寸输出，噪声强度 0 到 75（界面 10/25/50/75）。
- `Options.portrait2x()`：柔和 Real-ESRGAN 加 Android 本地人脸检测和局部羽化细节增强；`Result.facesEnhanced` 返回实际处理的人脸数。不等于 GFPGAN，也不保证识别侧脸、遮挡脸或极小人脸。
- FFDNet 原始模型来自 KAIR v1.0 官方发布；转换后执行 PyTorch/NCNN 数值一致性和合成噪声降噪验证。
- 所有处理无需联网，保存新 PNG 副本，不改变原始文件。原图 EXIF 不会自动写入 AI 副本。
