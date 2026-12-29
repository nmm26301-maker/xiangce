#!/usr/bin/env python3
"""Convert official KAIR FFDNet color-clipped checkpoint with numerical parity."""
from pathlib import Path
import json, struct, tempfile
import numpy as np
import torch
import torch.nn.functional as F
import ncnn
from importlib.machinery import SourceFileLoader

deps=SourceFileLoader("deps",str(Path(__file__).with_name("fetch-dependencies.py"))).load_module()
ASSETS=deps.ASSETS
URL="https://github.com/cszn/KAIR/releases/download/v1.0/ffdnet_color_clip.pth"
MODEL="ffdnet-color-clip"

def main():
    torch.set_num_threads(2)
    base=ASSETS/"models"/MODEL
    with tempfile.TemporaryDirectory() as tmp:
        p=Path(tmp)/"ffdnet_color_clip.pth"
        deps.fetch(URL,p,3411551)
        state=torch.load(str(p),map_location="cpu",weights_only=True)
        assert len(state)==24, list(state)
        weights=[]
        layers=["Input input 0 1 data"]; top="data"
        with base.with_suffix(".bin").open("wb") as out:
            for i in range(12):
                w=state[f"model.{i*2}.weight"].float().contiguous()
                b=state[f"model.{i*2}.bias"].float().contiguous()
                assert tuple(w.shape)==(12 if i==11 else 96,13 if i==0 else 96,3,3),w.shape
                assert tuple(b.shape)==(w.shape[0],) and torch.isfinite(w).all() and torch.isfinite(b).all()
                weights.append((w,b)); nxt=f"conv_{i}"
                layers.append(f"Convolution conv{i} 1 1 {top} {nxt} 0={w.shape[0]} 1=3 2=1 3=1 4=1 5=1 6={w.numel()}")
                out.write(struct.pack("<I",0));out.write(w.numpy().astype("<f4").tobytes());out.write(b.numpy().astype("<f4").tobytes())
                top=nxt
                if i<11:
                    nxt=f"relu_{i}";layers.append(f"ReLU relu{i} 1 1 {top} {nxt}");top=nxt
            layers.append(f"PixelShuffle shuffle 1 1 {top} output 0=2 1=0")
        base.with_suffix(".param").write_text(f"7767517\n{len(layers)} {len(layers)}\n"+"\n".join(layers)+"\n")
        net=ncnn.Net()
        net.opt.use_vulkan_compute=False;net.opt.num_threads=2
        net.opt.use_packing_layout=False;net.opt.use_fp16_storage=False;net.opt.use_fp16_arithmetic=False
        assert net.load_param(str(base.with_suffix(".param")))==0
        assert net.load_model(str(base.with_suffix(".bin")))==0
        rng=np.random.default_rng(19);errors=[]
        for h,w,sigma in [(13,17,25),(24,32,10),(31,19,50)]:
            clean=np.zeros((3,h,w),dtype=np.float32)
            for c in range(3): clean[c]=.2+c*.25+np.linspace(0,.1,w,dtype=np.float32)[None,:]
            source=np.clip(clean+rng.normal(0,sigma/255,clean.shape),0,1).astype(np.float32)
            inp=torch.from_numpy(source[None]);packed=F.pixel_unshuffle(F.pad(inp,(0,w%2,0,h%2),mode="replicate"),2)
            packed=torch.cat([packed,torch.full((1,1,packed.shape[2],packed.shape[3]),sigma/255)],1)
            with torch.no_grad():
                prediction=packed
                for i,(kernel,bias) in enumerate(weights):
                    prediction=F.conv2d(prediction,kernel,bias,padding=1)
                    if i<11:prediction=F.relu(prediction)
                expected=F.pixel_shuffle(prediction,2).numpy()[0]
            # ncnn.Mat(array) borrows the NumPy buffer; keep it alive for extraction.
            packed_array=np.ascontiguousarray(packed.numpy()[0]).copy()
            packed_mat=ncnn.Mat(packed_array).clone()
            assert np.array_equal(np.array(packed_mat),packed_array)
            with net.create_extractor() as ex:
                assert ex.input("data",packed_mat)==0
                ret,output=ex.extract("output");assert ret==0
                actual=np.array(output).copy()
            assert actual.shape==expected.shape
            error=float(np.max(np.abs(actual-expected)));errors.append(error)
            assert np.isfinite(actual).all() and error<0.004,error
            before=float(np.mean((source-clean)**2));after=float(np.mean((np.clip(actual[:,:h,:w],0,1)-clean)**2))
            print(f"FFDNet {w}x{h} sigma={sigma}: parity={error:.8f}, MSE {before:.6f} -> {after:.6f}")
            assert after<before,(before,after)
        manifest=json.loads((ASSETS/"provenance.json").read_text())
        manifest["converted_models"][MODEL]={"source":URL,"sourceSha256":deps.sha(p),"maxAbsError":max(errors)}
        for ext in ("bin","param"):
            output=base.with_suffix("."+ext)
            manifest["models"]["files"][output.name]={"size":output.stat().st_size,"sha256":deps.sha(output)}
        (ASSETS/"provenance.json").write_text(json.dumps(manifest,indent=2)+"\n")

if __name__=="__main__":main()
