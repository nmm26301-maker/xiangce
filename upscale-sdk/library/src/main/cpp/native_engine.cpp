#include <jni.h>
#include <android/asset_manager_jni.h>
#include <net.h>
#include <gpu.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace {
struct Engine { ncnn::Net net; bool denoise=false; };
std::once_flag gpu_init;
bool gpu_available = false;
int gpu_index = -1;

struct UtfChars {
    JNIEnv* env; jstring value; const char* ptr;
    UtfChars(JNIEnv* e, jstring s) : env(e), value(s), ptr(s ? e->GetStringUTFChars(s, nullptr) : nullptr) {}
    ~UtfChars() { if (ptr) env->ReleaseStringUTFChars(value, ptr); }
};
int u8(float x) {
    if (!std::isfinite(x)) return 0;
    return std::clamp(static_cast<int>(std::lround(std::clamp(x, 0.f, 1.f) * 255.f)), 0, 255);
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_flipyear_upscale_NativeBridge_open(JNIEnv* env, jclass, jobject manager, jstring model,
                                            jboolean gpu, jint threads) {
    try {
        AAssetManager* assets = AAssetManager_fromJava(env, manager);
        UtfChars name(env, model);
        if (!assets || !name.ptr) return 0;
        std::string base(name.ptr);
        if (base != "realesrgan-x4plus" && base != "realesrgan-x4plus-anime" &&
            base != "realesr-general-x4v3" && base != "realesr-general-wdn-x4v3" && base != "ffdnet-color-clip") return 0;
        auto engine = std::make_unique<Engine>();
        engine->denoise = base == "ffdnet-color-clip";
        auto& net = engine->net;
        net.opt.num_threads = std::clamp((int)threads, 1, 8);
        net.opt.use_vulkan_compute = gpu;
        net.opt.use_fp16_packed = gpu;
        net.opt.use_fp16_storage = gpu;
        net.opt.use_fp16_arithmetic = false;
        if (gpu) {
            std::call_once(gpu_init, [] {
                ncnn::create_gpu_instance();
                gpu_available = ncnn::get_gpu_count() > 0;
                if (gpu_available) gpu_index = ncnn::get_default_gpu_index();
            });
            if (!gpu_available || gpu_index < 0) return 0;
            net.set_vulkan_device(gpu_index);
        }
        std::string root = "flipyear-upscale/models/" + base;
        if (net.load_param(assets, (root+".param").c_str()) != 0 ||
            net.load_model(assets, (root+".bin").c_str()) != 0) return 0;
        return reinterpret_cast<jlong>(engine.release());
    } catch (...) { return 0; }
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_flipyear_upscale_NativeBridge_infer(JNIEnv* env, jclass, jlong handle, jintArray pixels,
                                            jint w, jint h, jint x, jint y, jint coreW, jint coreH, jint scale, jint noiseSigma) {
    try {
        auto* engine = reinterpret_cast<Engine*>(handle);
        if (!engine || !pixels || w<=0 || h<=0 || w>256 || h>256 || x<0 || y<0 ||
            coreW<=0 || coreH<=0 || x+coreW>w || y+coreH>h ||
            (scale!=1 && scale!=2 && scale!=4) || env->GetArrayLength(pixels)!=w*h) return nullptr;
        std::vector<jint> argb(w*h);
        env->GetIntArrayRegion(pixels, 0, w*h, argb.data());
        if (env->ExceptionCheck()) return nullptr;
        if (engine->denoise && (scale!=1 || noiseSigma<0 || noiseSigma>75)) return nullptr;
        const int dw=(w+1)/2, dh=(h+1)/2;
        ncnn::Mat input(engine->denoise?dw:w, engine->denoise?dh:h, engine->denoise?13:3);
        if (input.empty()) return nullptr;
        if (engine->denoise) {
            for(int c=0;c<3;c++) for(int dy=0;dy<2;dy++) for(int dx=0;dx<2;dx++) {
                float* channel=input.channel(c*4+dy*2+dx);
                for(int yy=0;yy<dh;yy++) for(int xx=0;xx<dw;xx++) {
                    uint32_t p=static_cast<uint32_t>(argb[std::min(h-1,yy*2+dy)*w+std::min(w-1,xx*2+dx)]);
                    channel[yy*dw+xx]=((p>>(16-c*8))&255u)/255.f;
                }
            }
            float* noise=input.channel(12); std::fill(noise,noise+dw*dh,noiseSigma/255.f);
        } else {
            float* r = input.channel(0); float* g = input.channel(1); float* b = input.channel(2);
            for (int i=0;i<w*h;i++) {
                uint32_t p = static_cast<uint32_t>(argb[i]);
                r[i] = ((p>>16)&255u)/255.f; g[i] = ((p>>8)&255u)/255.f; b[i] = (p&255u)/255.f;
            }
        }
        ncnn::Extractor ex = engine->net.create_extractor();
        ex.set_light_mode(true);
        ncnn::Mat out;
        if (ex.input("data", input) != 0 || ex.extract("output", out) != 0 ||
            out.empty() || out.w != (engine->denoise?dw*2:w*4) || out.h != (engine->denoise?dh*2:h*4) || out.c != 3 ||
            out.elempack != 1 || out.elemsize != 4u) return nullptr;
        const float* rr = out.channel(0);
        const float* gg = out.channel(1);
        const float* bb = out.channel(2);
        const int ow=coreW*scale, oh=coreH*scale, stride=engine->denoise?1:4/scale;
        std::vector<jint> result(ow*oh);
        for (int oy=0;oy<oh;oy++) {
            for (int ox=0;ox<ow;ox++) {
                const int sx=x*(engine->denoise?1:4)+ox*stride, sy=y*(engine->denoise?1:4)+oy*stride;
                float sr=0, sg=0, sb=0;
                for (int j=0;j<stride;j++) for (int i=0;i<stride;i++) {
                    const int k=(sy+j)*out.w+sx+i;
                    sr+=rr[k]; sg+=gg[k]; sb+=bb[k];
                }
                float n=1.f/(stride*stride);
                uint32_t a=static_cast<uint32_t>(argb[(y+oy/scale)*w+x+ox/scale])>>24;
                result[oy*ow+ox]=static_cast<jint>((a<<24)|(u8(sr*n)<<16)|(u8(sg*n)<<8)|u8(sb*n));
            }
        }
        jintArray array=env->NewIntArray(result.size());
        if (array) env->SetIntArrayRegion(array, 0, result.size(), result.data());
        return array;
    } catch (...) { return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_flipyear_upscale_NativeBridge_close(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<Engine*>(handle);
}
