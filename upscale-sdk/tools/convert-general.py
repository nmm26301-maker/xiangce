#!/usr/bin/env python3
"""Convert the two official Real-ESRGAN SRVGGNetCompact checkpoints to NCNN.
Numerically compare both converted models with the source PyTorch computation.
"""
from pathlib import Path
import json, struct, tempfile
import numpy as np
import torch
import torch.nn.functional as F
import ncnn
from importlib.machinery import SourceFileLoader

deps=SourceFileLoader("deps",str(Path(__file__).with_name("fetch-dependencies.py"))).load_module()
ASSETS=deps.ASSETS
URL="https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/"
MODELS=("realesr-general-x4v3","realesr-general-wdn-x4v3")

def write_model(state,model):
    layers=["Input input 0 1 data","Split split 1 2 data feature_0 residual"]
    top="feature_0"; blobs=3
    base=ASSETS/"models"/model
    with base.with_suffix(".bin").open("wb") as output:
        for i in range(67):
            tensor=state[f"body.{i}.weight"]
            w=tensor.detach().cpu().float().numpy().astype("<f4",copy=False)
            nxt=f"feature_{i+1}"
            if i%2==0:
                expected_in=3 if i==0 else 64
                expected_out=48 if i==66 else 64
                bias=state[f"body.{i}.bias"].detach().cpu().float().numpy().astype("<f4",copy=False)
                assert w.shape==(expected_out,expected_in,3,3) and bias.shape==(expected_out,)
                layers.append(f"Convolution conv_{i} 1 1 {top} {nxt} 0={expected_out} 1=3 2=1 3=1 4=1 5=1 6={w.size}")
                output.write(struct.pack("<I",0))
                output.write(w.tobytes(order="C"));output.write(bias.tobytes(order="C"))
            else:
                assert w.shape==(64,)
                layers.append(f"PReLU prelu_{i} 1 1 {top} {nxt} 0=64")
                output.write(w.tobytes(order="C"))
            assert np.isfinite(w).all()
            top=nxt;blobs+=1
        layers.extend([f"PixelShuffle shuffle 1 1 {top} up 0=4 1=0",
                       "Interp nearest 1 1 residual base_up 0=1 1=4.0 2=4.0",
                       "BinaryOp residual_add 2 1 up base_up output 0=0"])
        blobs+=3
    base.with_suffix(".param").write_text(f"7767517\n{len(layers)} {blobs}\n"+"\n".join(layers)+"\n")

def compare(state,model):
    rng=np.random.default_rng(177)
    source=rng.random((3,13,17),dtype=np.float32)
    with torch.no_grad():
        inp=torch.from_numpy(source[None])
        x=inp
        for i in range(67):
            w=state[f"body.{i}.weight"].float()
            x=F.conv2d(x,w,state[f"body.{i}.bias"].float(),padding=1) if i%2==0 else F.prelu(x,w)
        expected=(F.pixel_shuffle(x,4)+F.interpolate(inp,scale_factor=4,mode="nearest")).numpy()[0]
    net=ncnn.Net()
    net.opt.use_vulkan_compute=False
    net.opt.num_threads=2
    net.opt.use_packing_layout=False
    net.opt.use_fp16_storage=False
    net.opt.use_fp16_arithmetic=False
    base=ASSETS/"models"/model
    assert net.load_param(str(base.with_suffix(".param")))==0
    assert net.load_model(str(base.with_suffix(".bin")))==0
    with net.create_extractor() as ex:
        assert ex.input("data",ncnn.Mat(source))==0
        ret,out=ex.extract("output")
        assert ret==0
        actual=np.array(out).copy()
    assert actual.shape==expected.shape,(actual.shape,expected.shape)
    error=float(np.max(np.abs(actual-expected)))
    assert np.isfinite(actual).all() and error<0.004,(model,error)
    assert np.max(np.abs(actual-source.repeat(4,axis=1).repeat(4,axis=2)))>0.01
    print(model,"PyTorch / NCNN max abs error:",error)
    return error

def main():
    torch.set_num_threads(2)
    manifest=json.loads((ASSETS/"provenance.json").read_text())
    manifest["converted_models"]={}
    with tempfile.TemporaryDirectory() as tmp:
        for model in MODELS:
            p=Path(tmp)/(model+".pth")
            deps.fetch(URL+p.name,p,4885111)
            checkpoint=torch.load(str(p),map_location="cpu",weights_only=True)
            state=checkpoint.get("params_ema",checkpoint.get("params"))
            assert state is not None and len(state)==101,(model,list(checkpoint))
            write_model(state,model)
            error=compare(state,model)
            manifest["converted_models"][model]={"source":URL+p.name,"sourceSha256":deps.sha(p),"maxAbsError":error}
            for ext in ("bin","param"):
                output=ASSETS/"models"/(model+"."+ext)
                manifest["models"]["files"][output.name]={"size":output.stat().st_size,"sha256":deps.sha(output)}
    (ASSETS/"provenance.json").write_text(json.dumps(manifest,indent=2)+"\n")

if __name__=="__main__":main()
