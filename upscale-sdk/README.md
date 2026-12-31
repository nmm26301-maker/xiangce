# FlipYear Upscale Android SDK 1.21.0

独立的 Android AAR 图片超分辨率开发库。真实使用 Real-ESRGAN 模型，不调用任何付费接口，运行时不需要网络权限。可接入 FlipYear 或其他 Android 原生应用。

## 1.21.0 全图 AI 精修

FlipYear 2.17.7 单张和批量快捷修图默认使用 AI 精修。单张原图不超过 400 万像素时默认 2 倍，更大时默认原尺寸。批量快捷入口默认原尺寸。保留原来的自然档和重建档，旧任务仍可用原档位继续。以下历史章节中的默认值仅适用于相应版本。

在后台线程中创建 SDK 和新的输出文件路径。参数支持 1、2、4 倍。每次从原片读取，保持默认强度 100 可获得完整处理结果。设为 0 可对照基础插值结果。

```java
try (Upscaler sdk = new Upscaler(context)) {
    Upscaler.Options options = Upscaler.Options.aiRetouch(2).withStrength(100);
    Upscaler.StreamResult result = sdk.enhanceToPngResumable(
        context.getContentResolver(), source, output, cacheDir, options, null);
}
```

新模式 RETOUCH_AI 使用本地 Real-ESRGAN general x4v3。原片直接送入模型，合成时按原始色调融合网络预测的纹理，并从原片补回方向一致的暗部细节。边缘使用重叠区域，分块边长 160，单边预留 42 个输入像素。默认优先尝试 Vulkan，初始化或推理失败时尝试 CPU。实际后端见 result.backend。若模型不可用会报告错误，不会自动改用插值冒充推理。

它是通用照片模型，未接入专门的人脸生成器。模型可能推测错误的纹理，尤其是小字、睫毛和严重失焦区域。请保留原片，按 1:1 查看成片。希望降低处理时间时可选自然档 naturalHd，它不运行神经网络。旧版强调整体提亮的 hdRetouch 对应重建档。

## 1.20.0 自然精修

在 FlipYear 2.17.6 中，单张自动修图和批量快捷修图默认使用自然精修。程序限制整体提亮，保护黑位和高光。照片有明显暖色偏差且含有较多暖色中间调时，对局部轻微减黄。沿着原有纹理方向细化发丝，减弱高反差边缘的锐化。放大时使用单调插值，不重画五官或发丝。平滑区域不会凭空增加真实纹理。

单张快捷入口默认对 400 万像素以内的原片放大到长宽各 2 倍，其余按原尺寸处理。批量快捷入口默认原尺寸。均可改选原尺寸、2 倍或 4 倍，受总像素上限及内存约束。超过 1:1 查看只是放大显示。请从原片开始处理，已有的涂抹或严重失焦无法逆转。

以下代码在后台线程执行。为输出使用新文件路径。

```java
try (Upscaler sdk = new Upscaler(context)) {
    Upscaler.Options options = Upscaler.Options.naturalHd(2).withStrength(100);
    Upscaler.StreamResult result = sdk.enhanceToPngResumable(
        context.getContentResolver(), source, output, cacheDir, options, null);
}
```

自然精修对应 RETOUCH_FINE，使用 CPU，无须加载神经网络。支持 0 至 100 的强度调节、区域保护、局部预览与断点续算。与相同倍率的双线性插值相比，亮度调整的绝对值在原尺寸下最多为 12 级，放大时最多为 17 级。光色校正另计，各通道最多再微调 11 级。旧版 hdRetouch 接口保持不变，在界面中称为重建。请通过结果的 model 字段区分档位。

## 1.19.0 高清查看与分块提速

FlipYear 2.17.6 中，照片查看页点高清放大可查看原文件。精修后点高清放大直接查看输出副本，或双击预览中的目标。全图适应屏幕，1:1 使一个图像像素对应一个屏幕像素。2 倍和 4 倍只放大显示，查看器不会再次调用模型。原文件缺失时无法从缩略图恢复原片。全屏查看器是相册应用的功能，AAR 提供图像处理接口。

SDK 默认 hdRetouch 的图块边长从 96 调为 160。模型、46 像素重叠边界、倍率和强度范围均保留。自定义 Options 仍可使用更小区块。分块导出在内存预算内按带解码输入，复用输出缓冲。不同分块参数各自保存续算进度。内存紧张时可以用以下参数减小单块开销。

```java
Upscaler.Options compact = new Upscaler.Options(
    Upscaler.Model.RETOUCH_HD, Upscaler.Backend.AUTO, 2, 96, 4, 64_000_000L);
```

## 1.18.0 高清精修

旧版重建档可从处理模型中手动选择。400 万像素及以下默认长宽各放大 2 倍，更大的原片默认保留原尺寸。可在下方选 1、2 或 4 倍后点开始修图。批量快捷精修为原尺寸，想放大请先在处理类型选自然精修或重建，再选倍率。批量不会自动处理未选中的照片。已设置的选区和保护区继续生效。

精修使用全图统计和局部纹理估计，校正曝光、色彩和明暗层次，按噪声估计抑噪。带重叠边界的图块经 Real-ESRGAN general x4v3 处理，限制亮度差，对偏暖区域降低细节混合量。输出 PNG。神经网络会推测纹理，无法保证失焦文字和五官真实还原。没有人脸重塑或逐人磨皮。大图建议接电处理，必要时选原尺寸或切换到强效。

在工作线程调用，source 为输入 Uri，output 为尚不存在的可写文件，cacheDir 为专用续算目录。

```java
try (Upscaler sdk = new Upscaler(context)) {
    Upscaler.Options opts = Upscaler.Options.hdRetouch(2).withStrength(100);
    Upscaler.StreamResult result = sdk.enhanceToPngResumable(
        context.getContentResolver(), source, output, cacheDir, opts, null);
}
```

RETOUCH_HD 支持 1、2、4 倍，自动优先 GPU，失败时尝试 CPU。总输出上限为 6400 万像素，4 倍时原片最多 400 万像素，2 倍时最多 1600 万像素。建议大图使用分块接口。强度 0 至 100，放大时 0 表示仅插值。用结果的 model 字段区别精修与强效，两者都复用 strongStyle 的分析参数。以下四种旧档均保留原尺寸。

## 1.17.0 强效修图

新加强效档。原有三个接口不改默认行为。强效档在原始亮度分布上重新分配明暗，用两种邻域尺度增强局部反差，对噪点多、强边缘和偏暖的区域收敛调整。轻微模糊时可增加逆滤波迭代次数。应用更强的细节和色彩调整可能加重噪点或让人像显得生硬，可改智能档或下调强度。原始文件始终作为输入，输出 PNG 副本。

SDK 调用 Upscaler.Options.strongRetouch()，对应枚举 RETOUCH_STRONG，结果中的 adjustments.strongStyle 为 true。分析缩略图可用 AutoRetouch.analyzeStrong(argb, width, height)。withStrength(100) 应用完整强效处理，withStrength(70) 保留 30% 原片颜色。强度为 0 时保留解码像素。预览、选区、保护区和分块续算与其他档位共用接口，各档续算文件分开。

## 六档使用方式

FlipYear 2.17.6 中，从照片查看页点自动修图默认使用自然精修档。拖动分界线，查看原图与修图效果。预览下方可直接切换自然、柔和、智能、通透、强效、重建。每次都从原片重新计算，避免叠加。改强度或选区后重新处理再保存。单张需确认保存，批量在选定保存位置后直接另存。旧版未完成的任务仍按原档位恢复。

| 选项 | 用途 | SDK 入口 |
| --- | --- | --- |
| 自然 | 柔和校色与纹理增强，默认适合人像 | Upscaler.Options.naturalHd(2) |
| 重建 | 整张照片自动校正与神经网络细节增强 | Upscaler.Options.hdRetouch(2) |
| 强效 | 提升层次、暗部、边缘与色彩，适合风景及灰蒙的照片 | Upscaler.Options.strongRetouch() |
| 智能 | 自动判断暗光、逆光、噪点与边缘过渡，兼顾降噪、补光、细节 | Upscaler.Options.smartRetouch() |
| 柔和 | 保留 2.17.0 的柔和效果 | Upscaler.Options.autoRetouch() |
| 通透 | 保留 2.17.1 的局部反差和色彩增强 | Upscaler.Options.vividRetouch() |

智能档使用整图缩略图估计影调和色彩。长边超过 768 像素时，另取三处最多 144 × 144 的原尺寸区域估计噪点与边缘过渡宽度。无法读取局部时尽量使用缩略图。程序用边缘保留滤波减轻噪点，对较干净且边缘柔软的照片尝试有限次逆滤波，以邻域亮度限制过冲。它只修正部分轻微模糊，不能补回严重失焦、运动拖影或纯白区域里已经丢失的真实细节。识别是启发式估计，点状噪声、离焦背景或大面积黑白区域可能误判。建议根据原片切换档位或降低强度。

智能档的模型枚举为 RETOUCH_SMART。result.adjustments 中 smartStyle 表示智能档，vividStyle 表示通透档，strongStyle 表示强效档，新档位请用 model 字段识别。backlit 和 lowLight 是估计，recovery 是 0 至 100 的细节恢复系数，不代表照片质量。AutoRetouch.analyzeSmart(argb, width, height) 可单独分析不超过 1024 × 1024 的缩略图，不会自动读取原片。原来的四个档位分开缓存，均为本地 CPU 算法，输出 1 倍，不使用生成式模型。

## 原尺寸自动修图接口

在 FlipYear 2.17.6 打开保有原片的照片，点自动修图即开始分析。左右拖动分界线，或点查看效果、查看原图来回切换。满意后点保存副本写入手机，也可用下方按钮存入年历。已有保护区继续生效。调整强度或选区后需重新修图，避免误存旧结果。

多张照片请从批量高清化进入，先勾选并确认保存位置，再点对应档位的修图并另存按钮。每张独立测量，按选区和强度输出独立 PNG。无需联网或选择模型。自动修图不会扫描并改写整部手机的照片。

在工作线程运行，提供单独的可写输出路径，绝不可与输入指向同一文件。

```java
try (Upscaler sdk = new Upscaler(context)) {
    Upscaler.Options options = Upscaler.Options.strongRetouch();
    Upscaler.StreamResult result = sdk.enhanceToPng(
        context.getContentResolver(), sourceUri, newPngFile, options, null);
    AutoRetouch plan = result.adjustments;
    int exposure = plan.exposure;
    boolean colorCorrected = plan.adjustsColor();
}
```

引入 com.flipyear.upscale 包下的 Upscaler 和 AutoRetouch。宿主负责权限、异常处理、发布副本及回收位图。也可使用 enhance、preview 或 enhanceToPngResumable。原尺寸 1 倍，CPU 分块执行，默认上限 6400 万像素，仍受格式、边长、内存和可用空间限制。保留原始文件，导出的 PNG 不承诺复制原片元数据。withStrength(0) 保留解码像素，withStrength(100) 应用完整方案，withSelections 可限定增强区与保护区。

AUTO_RETOUCH 按亮度分布、近中性色与局部噪声估计选择曝光、阴影、高光、对比度、白平衡、鲜艳度、降噪和清晰度。只在有足够参考样本时校正色偏。返回的 adjustments 为本图的测量方案，数值是算法内部系数，不是相机曝光档位。非自动修图模式此字段为空。此功能不生成缺失细节，不做瘦脸、换脸和上妆。AUTO_SELECT 仍用于原有高清模型选择。

## 1.13.0 连拍方向匹配

新版在本机校正照片的 EXIF 方向后，比较参考画面相对目标画面的转角。它只变换预览中的选区坐标，不改变原片或导出照片的方向。界面中的顺时针或逆时针表示从参考图到目标图的估计转角。

- 按 0°、90°、180°、270° 比较画幅，必要时在这些方向附近再试左右各 3°、6°、9°。所有框共用同一个画面转角，每个框仍可独立平移和缩放。若多个方向同样可信，或任一框核对失败，将不自动套用。
- 旋转后的选区仍是与画面边缘平行的矩形。轻微倾斜时用包住原选区四角的最小水平矩形，可能覆盖邻近像素，请特别核对保护框边缘。跨方向的照片如果同时经过大幅裁切、构图变化、透视变形或镜像处理，建议手动框选。
- 角度匹配成功的行显示转角。点目标图可校正选区，点底部套用后再开始批量处理。原批次可撤销。选区一旦确认即以目标图坐标保存，恢复时不重复旋转。旧版任务格式不变。

### 操作和限制

在 FlipYear 2.17.6 打开批量高清化，勾选同组照片。点参考图所在行的全图设置增强框或保护框，应用后点套用，再点连拍匹配。参考图可不勾选。按比例套用仍沿用固定的相对坐标。

- 适合取景、焦距相近的连续照片。每个框分别在目标图的水平和垂直方向约 12% 范围内搜索，并反向核对。对足够大的框，程序会尝试原框宽高的 90%、95%、100%、105% 和 110%，保持长宽比、增强或保护类型及过渡比例。大小变化不明显时优先保留原尺寸。只匹配局部画面，不识别人脸或身份。
- 预览使用校正方向后的缩略图。绿框为增强，橙框为保护。匹配结束后，点目标图或校正选区，可在较大预览上移动或增删框。应用选区会更新该行草稿并勾选，恢复全图会把该行改为全图处理并勾选。取消单张编辑可退回上一次预览。勾选项确认后会替换该图已有选区，可返回批量页逐张微调。点击取消或返回不改变本批次。
- 对于纹理太少、重复图案、调整横竖方向后宽高比差异仍超过约 3%、框太小或反向核对失败的照片，任一框不可靠就默认跳过这张。对可正常读取的跳过项，点手动框选会以参考图选区为起点，请按目标图构图调整。至少选中一张有效结果才可确认。确认后，跳过和手动排除的目标保留原选区并移出本次勾选，参考图不变。撤销套用可还原选区及被移除的勾选。匹配是近似估计，建议导出前检查。
- 匹配阶段只处理本地预览，不导出照片。开始批量处理后沿用已有的逐张记录与断点恢复。

### SDK 调用

在工作线程将已校正方向的预览转为逐行 ARGB 数组，宽高分别为 1 至 1024，建议长边 256。可复用参考帧。内部匹配长边最多 192，框宽高在匹配图上至少各为 12 像素，短边不足 20 像素时只尝试平移。原有 match 方法只处理平移，matchWithScale 增加缩放，二者的行为不变。新增 matchWithRotation 还比较方向，成功时 rotationDegrees 为从参考图到目标图的有符号角度，顺时针为正，范围大于 −180° 且不超过 180°。请以 status 为准，失败时角度返回 0。新的选区可直接存入 SelectionPreset，兼容旧版任务。请传入非空选区。取消时可中断工作线程。

```java
import com.flipyear.upscale.RegionMatcher;
import com.flipyear.upscale.SelectionPreset;

// sourcePixels 和 nextPixels 分别来自两张直立预览，preset 为参考图的选区。
RegionMatcher.Frame ref = new RegionMatcher.Frame(w, h, sourcePixels);
RegionMatcher.Frame next = new RegionMatcher.Frame(w2, h2, nextPixels);
RegionMatcher.Result result = RegionMatcher.matchWithRotation(ref, next, preset);
if (result.status == RegionMatcher.Status.MATCHED) {
    int degrees = result.rotationDegrees;
    SelectionPreset proposal = result.preset;
    // 展示 proposal，用户确认后调用 proposal.applyTo(base)。
}
// 失败时 preset 字段为 null。保留原设置，提示逐张检查。
```

## 批量复用选区

FlipYear 2.17.6 打开一张有原片的照片，点批量高清化。勾选同组照片，在其中一行点全图，拖动或添加选框，点应用选区。点该行的套用，确认目标数量与已有选区的覆盖数量。未勾选的其他照片保持不变。按比例套用时选区相同的照片不会被重复修改。编辑一张照片不会自动勾选它。

- 每批最多 50 张，每张最多 8 个框。可混用全图、仅保护和局部增强。增强强度、模型选项和倍率仍由整批共用。
- 按比例套用时，横竖照片按校正方向后的相对宽高定位，不会识别或追踪人物。构图变化时点对应行的增强或保护按钮，逐张微调或恢复全图。可撤销最后一次套用，下一次确认编辑、恢复任务或开始处理时清除撤销记录。
- 开始处理后记录逐张选区。恢复上次选择会读回未完成任务的选区。旧版记录按全图恢复。损坏的选区会取消勾选，点需重设重新设置后再勾选。未开始的编辑不跨页面保存。输出 PNG 副本，原片不变。

独立 AAR 的 SelectionPreset 是不可变的选区模板，保存相对坐标、保护标记和过渡百分比。编码不含文件路径或图像，带格式版本和校验值。将编码与对应的任务条目一同存储。读取失败时捕获 IllegalArgumentException，请用户重设该张选区。校验值用于发现意外损坏，不用于鉴权。

```java
import com.flipyear.upscale.Selection;
import com.flipyear.upscale.SelectionPreset;
import com.flipyear.upscale.Upscaler;

SelectionPreset preset = new SelectionPreset(
    new Selection(.10f,.10f,.90f,.85f,false,12),
    new Selection(.46f,.22f,.60f,.50f,true,8));
String stored = preset.encode();
Upscaler.Options base = Upscaler.Options.automatic(1).withStrength(70);
Upscaler.Options current = SelectionPreset.decode(stored).applyTo(base);
// 不改变 base。下一张可单独用 base 处理全图。
```

## 多选区编辑

单张高清化页点增强范围。拖动选框移动，拖四角缩放，在框外拖动重画当前框。点添加框增加一个区域，再点编号切换。绿色框增强、橙色框保护，暗色表示保留。每张最多 8 个矩形，可分别调节过渡宽度。编辑期间可撤销最近 30 步。只剩一个框时用恢复全图清空，取消则放弃本次编辑。

- 多个增强框取并集，交叠部分采用其中最强的效果，避免重复增强。保护框优先。只放保护框时，框外都增强。保护框内不增加锐化，边缘过渡放在可增强的一侧。
- 点应用选区后可先试一小块，白框表示试算位置。原始像素分块导出支持恢复上次设置，兼容旧版单框记录。改变任一框或调整顺序时会重新计算。批量页可分别指定每张照片的选区。
- withSelections 接受最多八个不可变 Selection，传入空参数恢复全图。Options.selections 是只读列表，旧字段 selection 返回第一个框，未选择时为空。withSelection 仍可用，会替换所有旧框。

```java
import com.flipyear.upscale.Selection;
import com.flipyear.upscale.Upscaler;

// 增强两处区域，保护中间细节。请在工作线程执行。
Selection a = new Selection(.10f,.10f,.55f,.80f,false,12);
Selection b = new Selection(.45f,.20f,.95f,.90f,false,8);
Selection keep = new Selection(.40f,.35f,.60f,.55f,true,10);
Upscaler.Options settings = Upscaler.Options.automatic(1)
        .withSelections(a, b, keep).withStrength(70);
try (Upscaler sdk = new Upscaler(context)) {
    Upscaler.StreamResult out = sdk.enhanceToPngResumable(
            context.getContentResolver(), uri, output, cache, settings, null);
}
```

## 单框接口与原片保护

在单张高清化页点增强范围。拖动四角改变大小，拖动框内移动，框外拖动重新画框。选择增强框内或保护框内，暗色覆盖表示不做 AI 增强。过渡默认 12%，可调 0% 至 50%。点应用选区，再点先试一小块。绿色和橙色表示选区，白框表示试算位置。移动试算框不会移动选区。确认后点按选区处理，查看整张结果，再另存副本。恢复全图可以取消选择。

- 默认全图。单张支持最多 8 个矩形。批量处理逐张应用选区。人像和省内存模式仍不支持局部试算，可直接按选区处理。
- 1 倍时未增强区域保留解码后的输入像素。2 倍或 4 倍时该区域只用插值放大。省内存模式以缩小后的输入为准。若要保留原始分辨率，请选原始像素或原始像素分块导出。
- 保护指输出像素不应用增强。模型处理边缘时仍会读取周边像素。此功能不提供打码或隐私遮挡。
- 选区以方向校正后原图的宽高比例表示。坐标范围为 0 至 1，顺序为左、上、右、下。第五个参数为 true 时保护框内，为 false 时只增强框内。第六个参数是过渡宽度占选框短边的百分比。过渡始终在增强侧。选区、模式、过渡或强度不同的任务不会混用续算缓存。

```java
import com.flipyear.upscale.Selection;
import com.flipyear.upscale.Upscaler;

// 在工作线程执行。保留照片中央矩形，增强其余部分。
Selection region = new Selection(0.25f, 0.20f, 0.75f, 0.80f, true, 12);
Upscaler.Options options = Upscaler.Options.automatic(1)
        .withSelection(region).withStrength(65);
try (Upscaler sdk = new Upscaler(context)) {
    Upscaler.StreamResult result = sdk.enhanceToPngResumable(
        context.getContentResolver(), uri, output, cache, options, null);
}
```

output 必须是尚不存在的文件，cache 使用应用私有目录。调用 options.withSelection(null) 返回全图参数。Bitmap、PNG 和局部试算共用选区规则。完全不需要增强的区块跳过神经网络推理，仍会读取和输出该区块。

## 1.7.0 调整增强强度

FlipYear 2.17.6 的单张、局部试算和批量页增加 AI 强度滑块。默认 100% 保持原有输出。0% 保留原图像素颜色，2 倍或 4 倍时用双线性插值放大。中间值按比例混合原片和模型结果。强度不会改变输出尺寸，也不会减少整张照片的模型推理量。人像模式的局部锐化增益也随强度降低。

在单张页点先试一小块，选取发丝、文字或衣物纹理。拖动强度滑块可即时更新右侧画面，左侧仍为原片。点处理整张沿用当前值。已完成整图后再改强度，需重新处理才能保存新效果。批量页全批使用同一个强度。恢复任务时沿用已记录的强度，旧记录默认 100%。

```java
Upscaler.Options options = Upscaler.Options.automatic(2).withStrength(65);
try (Upscaler sdk = new Upscaler(context)) {
    try (Upscaler.Preview preview = sdk.preview(
            context.getContentResolver(), uri, 0.5f, 0.5f, options)) {
        preview.setStrength(45);
        // preview.after 原位更新，不重复推理。界面使用期间请保持 preview 有效。
    }
    Upscaler.StreamResult result = sdk.enhanceToPngResumable(
        context.getContentResolver(), uri, output, cache, options.withStrength(45), null);
}
```

- withStrength 接受 0 到 100 的整数，返回新的参数对象。原有构造方法、工厂和接口继续可用。
- 在工作线程调用整图处理和首次试算。显示期间由同一线程串行调用 setStrength 和 close。滑块变化后让显示 preview.after 的控件重绘。关闭预览会释放位图，不要继续使用。
- 预览单独调整不会改写 Options。整图处理需显式传入相同强度。续算缓存按强度区分，100% 沿用 1.6.0 的缓存格式。独立降噪的噪声参数与最终输出混合比例可分别设置。

## 1.6.0 大图中断续算

单张页选择原始像素分块导出。停止后重新打开同一张照片，可点恢复这张照片的上次参数，再点开始高清化。只记住最近一次未完成的单张分块设置。批量页点恢复上次选择，确认设置后开始。成功复用时显示区块数。单张和批量使用独立缓存，均可手动清除。普通整图和人像检测模式没有分块续算功能。

在工作线程调用。给续算专用的应用私有缓存目录，另给一个尚不存在的新文件作为输出。源文件在一次调用期间需要保持稳定并允许多次读取。

```java
File cache = new File(context.getCacheDir(), "my-resume");
try (Upscaler sdk = new Upscaler(context)) {
    Upscaler.StreamResult result = sdk.enhanceToPngResumable(
        context.getContentResolver(), uri, output, cache,
        Upscaler.Options.automatic(2), null);
    int reused = result.reusedTiles;
}
```

- 第一次额外读取原图计算内容摘要。后续核对原图、方向、尺寸、模型、倍率、降噪强度、线程、实际后端和分块几何。每个完整区块行有独立校验，损坏或未写完的行及其后续部分重新计算。恢复后重新编码整个 PNG。旧接口 enhanceToPng 仍不写入续算缓存。
- 缓存含可还原的处理后像素，放在私有空间。每目录预算 320 MiB，下一次打开续算任务时清理超过 72 小时的旧记录，空间紧张时可能更早失效。成功后移除当前记录。可在工作线程调用 Upscaler.clearResumeCache(cache) 清理该目录的续算文件。请勿跨进程共享同一目录。
- 缓存写入前预留约一个未压缩输出和 64 MiB。空间不足、系统清理、模型或实际后端变化时可能从头算。单行图不建立记录。应用异常退出不会自动在后台继续，需重新开始任务。已处理完、尚未由相册接收的临时 PNG 仍按原有导入流程处理。

## 1.5.0 局部试算

在工作线程调用。坐标按校正方向后的原图归一化，左上角为 0,0，右下角为 1,1。示例试算照片中心，使用完毕后同时释放两张位图。

```java
try (Upscaler sdk = new Upscaler(context);
     Upscaler.Preview sample = sdk.preview(context.getContentResolver(), uri,
         0.5f, 0.5f, Upscaler.Options.automatic(2))) {
    int width = sample.after.getWidth();
    int height = sample.after.getHeight();
    // 在这里使用 sample.before 和 sample.after。跨线程显示时需在界面释放后再关闭 sample。
}
```

- 只计算一个带周边像素的区块，不写文件。left、top 为原图区块左上角像素坐标，sourceWidth、sourceHeight 为方向校正后全图尺寸。model、backend 和 scale 表示实际模型、后端及倍数。
- 使用支持区域解码且可重复打开的原图。自动模式另取中心样本判断模型。局部边界和硬件可能使结果与整图略有差异。人像模式依赖全图检测，不能试算。宿主的缩小输入选项也不启用试算。
- 在 FlipYear 单张页选择先试一小块，点选上图位置，拖动下图分界线对比。确认后再处理整张。

### FlipYear 2.17.6 批量任务

批量页可暂停和继续，暂停在区块之间生效，保持页面打开。重新进入可点恢复上次选择，仅记录最近一批，最多 50 张。记录保存在应用私有空间，含原图标识、文件名、来源和参数，可自行清除。手机文件授权失效后需要重新选择。跨次恢复时，参数和原图一致且缓存仍有效，可复用已算完的整行区块。

手机相册保存成功后移出清单。写入时意外中断的照片默认不勾选，先检查是否已有副本。保存到 FlipYear 的照片在相册确认接收后移出清单，回滚或缺失的项目保留。批量页面和记录管理由宿主实现，独立 AAR 提供图像处理接口。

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

把 `FlipYear-Upscale-SDK-1.20.0.aar` 放入应用的 `app/libs/`，在 app/build.gradle 的 dependencies 中加入：

```groovy
implementation files('libs/FlipYear-Upscale-SDK-1.20.0.aar')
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

## FlipYear 2.17.6 实际接入

相册照片详情页已新增 AI 高清化按钮，读取原片解码后的 Bitmap 而不是相册缩略图；可选择模型、倍率、原始或省内存输入，处理方式，显示进度和取消按钮。用户确认后可另存至同一本相册（独立记录）或手机相册；原片及现有记录保留。不要覆盖原片 URI、修改原片文件或自动删除原片。动态照片输出仅为静态高清副本，不替代动态原文件。PNG 不自动复制 EXIF/GPS；保存时间、相册信息及元数据由宿主决定。高分辨率资源的区域预览和导出由宿主继续负责。

### FlipYear 现有自定义 APK 构建链

当前 FlipYear 也使用 build-android.sh 的 aapt2 / javac / d8 手工构建路径，该路径不会自动识别 AAR。若继续使用该脚本：

1. 将 AAR 解压到 build/upscale-sdk，保留原始 classes.jar、assets 和 jni 目录。
2. javac 的 classpath 加入 AAR 解压出的 classes.jar；d8 的输入也加入该 classes.jar，不要只加入 javac 路径。
3. 将 AAR 的 assets/flipyear-upscale 合并到临时的 APK assets 目录，再交给 aapt2 link；模型 .bin/.param 不压缩，避免模型加载的额外拷贝。
4. 将各 ABI 的 jni/<abi>/libflipyear_upscale.so 放入 APK 的 lib/<abi>/ 下，使用不压缩方式、16KB 对齐后签名。
5. 继续使用原 FlipYear 签名、包名及版本管理方式；不要改动原片文件或原有数据库记录。

上述是集成步骤，独立 AAR 自身不包含相册页面；FlipYear 2.17.6 的宿主代码单独提供 UI。请勿在主线程等待 Future.get()，也勿在处理结束前回收/修改输入 Bitmap。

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

## 1.3.0 原像素低内存 PNG 导出与批处理

新 API（必须在后台线程使用）：

```java
try (Upscaler sdk = new Upscaler(context)) {
    File destination = new File(context.getCacheDir(), "enhanced.png"); // 必须不存在
    Upscaler.StreamResult result = sdk.enhanceToPng(
        context.getContentResolver(), originalUri, destination,
        new Upscaler.Options(Upscaler.Model.FAST_PHOTO, Upscaler.Backend.AUTO,
            2, 96, 4, 64_000_000L), progressCallback);
    // 处理完成后再将 destination 导入相册；请自行清理临时文件。
}
```

- 通过 Android 区域解码器按原始像素读取图块，处理条带并增量写入 PNG，避免分配完整输入及输出位图。条带缓冲区目标约 8 MiB，仍需模型、解码器、原始压缩数据及磁盘空间；不是总内存上限。输出最多 6400 万像素且单边不超过 32768。
- 支持区域解码器兼容的静态图片格式及 EXIF 方向处理。遇到不支持区域解码的图片，明确报错，可在单张页面选择整图处理。人像模式需要整图检测，不能通过该 API 调用。
- 目标文件必须不存在，取消或失败时清理该次不完整文件。批量调用同一个 Upscaler 实例可以复用同一模型/线程/后端的原生网络；关闭实例释放模型。自动 GPU 失败后该实例后续使用 CPU。
- FlipYear 相册预览页面新增批量高清化，前 200 张可选（每批最多 50 张），也能选择手机照片。逐张处理和保存并记录成功或失败；输出为手机 Pictures/FlipYear/AI 的独立副本，Android 8/9 通过系统文件夹选择。可另选已有的 FlipYear 普通相册书，将处理成功的 PNG 作为新照片导入。
- 单张页面可选原始像素分块导出，并可预览后保存为相册新照片或手机 PNG。动态照片仍只处理静态图片。
- 没有集成 GFPGAN 或 SwinIR；不存在真实人脸重建或已量化的性能提升承诺。

## 1.4.0 自动选模与局部读图

```java
Upscaler.Options options = Upscaler.Options.automatic(2);
try (Upscaler sdk = new Upscaler(context)) {
    Upscaler.Result r = sdk.enhance(sourceBitmap, options, null);
    try {
        android.util.Log.i("Photo", r.model.name());
        r.writePng(outputStream);
    } finally {
        r.bitmap.recycle();
    }
}
```

在工作线程调用。普通位图和原像素分块接口都支持 Model.AUTO_SELECT。默认仍为手动选模。自动模式从中心最多 256 × 256 像素的样本估算噪点、颜色数量、平坦区域和强边缘。倾向于在大色块与清晰轮廓组合时选动漫模型，低噪点时选柔和修复，其余选择快速照片。明显噪点在 1 倍时可以触发 FFDNet，默认强度 25。2 倍和 4 倍都保留选定倍率。不会自动选择人像或精细照片模型。结果中的 model 是实际模型。属于经验规则，中心区域无法代表整张图时可手动切换。

PhotoAdvisor.suggest(bitmap, scale) 或 PhotoAdvisor.suggest(resolver, uri, scale) 可提前获取建议。PhotoAdvisor.readPatch(resolver, uri, 0.5f, 0.5f, 384, 384) 从原文件读取方向校正后的局部图片，坐标按 0 至 1 的比例指定。宽高各不超过 2048，靠边时取完整可用区域。使用结束后释放所得 Bitmap。需要系统支持该格式的区域解码。

FlipYear 单张模式支持点选区域、切换观察范围和滑动分界线。批量模式默认保存手机，也可选择已有普通相册书。每批不超过 50 张，且不超过相册剩余页数。选相册书时会先暂存 PNG，处理结束或主动停止后将已完成的副本交由原有相册导入流程提交，最终以相册保存提示为准。请在此之前保持应用运行并留足暂存空间。批量不写入日记。手机模式中处理成功的条目自动取消勾选，便于重试失败项。
