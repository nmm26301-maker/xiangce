#!/usr/bin/env python3
"""Fetch pinned, public upstream release artifacts for the SDK build only."""
from pathlib import Path
import shutil, tempfile, zipfile, urllib.request, hashlib, json

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "library/src/main/assets/flipyear-upscale"
NCNN = ROOT / "third_party/ncnn"
NCNN_URL="https://github.com/Tencent/ncnn/releases/download/20240410/ncnn-20240410-android-vulkan.zip"
MODEL_URL="https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/realesrgan-ncnn-vulkan-20220424-ubuntu.zip"
MODELS=("realesrgan-x4plus", "realesrgan-x4plus-anime")
ABIS=("arm64-v8a","armeabi-v7a","x86_64")
LICENSES={
    "KAIR-LICENSE.txt":"https://raw.githubusercontent.com/cszn/KAIR/master/LICENSE",
    "NCNN-LICENSE.txt":"https://raw.githubusercontent.com/Tencent/ncnn/20240410/LICENSE.txt",
    "Real-ESRGAN-LICENSE.txt":"https://raw.githubusercontent.com/xinntao/Real-ESRGAN/v0.2.5.0/LICENSE",
    "Real-ESRGAN-ncnn-LICENSE.txt":"https://raw.githubusercontent.com/xinntao/Real-ESRGAN-ncnn-vulkan/master/LICENSE",
    "glslang-LICENSE.txt":"https://raw.githubusercontent.com/KhronosGroup/glslang/14.0.0/LICENSE.txt",
}
def fetch(url, destination, size=None):
    req=urllib.request.Request(url, headers={"User-Agent":"FlipYearUpscaleSDK/1.0"})
    with urllib.request.urlopen(req, timeout=120) as response, open(destination, "wb") as out:
        shutil.copyfileobj(response, out)
    if size and destination.stat().st_size != size:
        raise RuntimeError(f"Unexpected archive size for {url}")
    if destination.stat().st_size == 0:
        raise RuntimeError(f"Empty dependency: {url}")
def sha(p):
    digest=hashlib.sha256()
    with p.open("rb") as f:
        for chunk in iter(lambda:f.read(1048576),b""):digest.update(chunk)
    return digest.hexdigest()
def main():
    ASSETS.mkdir(parents=True, exist_ok=True)
    (ASSETS/"models").mkdir(exist_ok=True)
    (ASSETS/"licenses").mkdir(exist_ok=True)
    NCNN.mkdir(parents=True,exist_ok=True)
    manifest={"ncnn":{"version":"20240410","url":NCNN_URL},"models":{"version":"v0.2.5.0","url":MODEL_URL,"files":{}}}
    with tempfile.TemporaryDirectory() as tmp:
        tmp=Path(tmp)
        ncnn=tmp/"ncnn.zip"; models=tmp/"models.zip"
        fetch(NCNN_URL,ncnn,21294879); fetch(MODEL_URL,models,46931474)
        assert sha(ncnn)=="352f7f6b11e862c72b72de4b8133e0b237b43d030c079aa8ed653f3c8e944580", "NCNN archive checksum changed"
        assert sha(models)=="e5aa6eb131234b87c0c51f82b89390f5e3e642b7b70f2b9bbe95b6a285a40c96", "Model archive checksum changed"
        manifest["ncnn"]["archiveSha256"]=sha(ncnn)
        manifest["models"]["archiveSha256"]=sha(models)
        with zipfile.ZipFile(ncnn) as z:
            for abi in ABIS:
                matches=[n for n in z.namelist() if n.endswith(f"{abi}/lib/cmake/ncnn/ncnnConfig.cmake")]
                if len(matches)!=1:raise RuntimeError(f"Cannot locate {abi} NCNN CMake config")
                pre=matches[0].split(f"{abi}/")[0]+abi+"/"
                for name in z.namelist():
                    if not name.startswith(pre) or name.endswith("/"): continue
                    rel=Path(name[len(pre):])
                    if rel.is_absolute() or ".." in rel.parts: raise RuntimeError("Bad archive path")
                    dest=NCNN/abi/rel;dest.parent.mkdir(parents=True,exist_ok=True)
                    with z.open(name) as f,dest.open("wb") as out:shutil.copyfileobj(f,out)
        with zipfile.ZipFile(models) as z:
            for model in MODELS:
                for ext in ("param","bin"):
                    base=f"{model}.{ext}"
                    matches=[n for n in z.namelist() if Path(n).name.lower()==base]
                    if len(matches)!=1:raise RuntimeError(f"Model unavailable: {base}")
                    dest=ASSETS/"models"/base
                    with z.open(matches[0]) as f,dest.open("wb") as out:shutil.copyfileobj(f,out)
                    if ext=="param":
                        txt=dest.read_text()
                        if not txt.startswith("7767517") or " data" not in txt or " output" not in txt:
                            raise RuntimeError(f"Unexpected NCNN model structure {base}")
                    elif dest.stat().st_size<100000:raise RuntimeError(f"Invalid weights {base}")
                    manifest["models"]["files"][base]={"size":dest.stat().st_size,"sha256":sha(dest)}
        for name,url in LICENSES.items():fetch(url,ASSETS/"licenses"/name)
    (ASSETS/"provenance.json").write_text(json.dumps(manifest,indent=2)+"\n")
    print(json.dumps(manifest,indent=2))
if __name__=="__main__":main()
