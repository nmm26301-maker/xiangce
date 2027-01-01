#!/usr/bin/env python3
"""Fetch pinned neural photo-tone models at build time. No network at app runtime."""
from pathlib import Path
from urllib.request import urlopen, Request
import hashlib, os, shutil
ROOT=Path(__file__).resolve().parents[1]/'app/src/main/assets/photo-tone'
IAT='https://huggingface.co/eleasm/IAT-ONNX/resolve/6a2bfefd823bbe167fbbfcba13296899ea398afc/onnx/'
RES='https://huggingface.co/SharadhNaiduTrains/resenh/resolve/8bbc1cc998d988f9e210680f9db81e9ff60569bd/web/'
FILES={
 'realesr-general-x4v3.onnx':('https://huggingface.co/momoapps/optimix-models/resolve/1004324403ed73e38d47a116ab7970dc30612a9a/',4866420,'7b10e80021ec3e0ff35017ae5022791879d93a799b2e201e1010a37510202266'),
 'iat_lol_v1.onnx':(IAT,66698,'cfc50128b40b65edd0dbeeb724d283639d129f70fd838c159f9106c463277fca'),
 'iat_lol_v1.onnx.data':(IAT,355264,'fc59e6ecbcff44683654c318b50e649321d83050528a14165f059b70d24d1901'),
 'iat_exposure.onnx':(IAT,66820,'bd16c959a336b99ff15bef071ad6e9b081017241e5575d9e391653b676f2a5c6'),
 'iat_exposure.onnx.data':(IAT,355264,'f92c0ab92266a096d117d3747fbbce244ca91e8a3f28f70db5b2048f478418a8'),
 'resenh-web-dl.onnx':(RES,6793096,'d1626409382459efeb2f6937d38f6d3348de6c6956bb1c6796f31ef22784d7a7'),
}
def verified(path,size,sha):
 if not path.is_file() or path.stat().st_size!=size:return False
 with path.open('rb') as f:
  h=hashlib.sha256()
  for b in iter(lambda:f.read(65536),b''):h.update(b)
 return h.hexdigest()==sha
if __name__=='__main__':
 ROOT.mkdir(parents=True,exist_ok=True)
 for name,(base,size,sha) in FILES.items():
  target=ROOT/name
  if not verified(target,size,sha):
   temp=ROOT/(name+'.part')
   try:
    with urlopen(Request(base+name,headers={'User-Agent':'FlipYear-build/2.20'}),timeout=90) as inp,temp.open('wb') as out:
     total=0
     while True:
      b=inp.read(65536)
      if not b:break
      total+=len(b)
      if total>size:raise ValueError('unexpected model size: '+name)
      out.write(b)
    if not verified(temp,size,sha):raise ValueError('model SHA-256 mismatch: '+name)
    os.replace(temp,target)
   finally:
    if temp.exists():temp.unlink()
  print('verified',name)
