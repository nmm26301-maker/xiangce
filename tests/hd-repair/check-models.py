#!/usr/bin/env python3
"""CPU smoke test. Usage: python check-models.py MODEL_DIR PUBLIC_FACE_IMAGE PUBLIC_BLURRED_IMAGE
Requires onnxruntime==1.22.0, numpy, pillow; not a mobile device test.
"""
import hashlib,sys,time
from pathlib import Path
import numpy as np
from PIL import Image
import onnxruntime as ort
directory=Path(sys.argv[1])
files={
 'face_detection_yunet_2023mar.onnx':'8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4',
 'gfpgan-v1.4-int8.onnx':'9771b4b4eb9568d4458bbee4ebb59ef9380827a6f91a5814603b08bf356db91b',
 'deblurring_nafnet_2025may.onnx':'07263f416febecce10193dd648e950b22e397cf521eedab1a114ef77b2bc9587',
}
def session(n):
 path=directory/n
 with path.open('rb') as f:
  assert hashlib.file_digest(f,'sha256').hexdigest()==files[n],n
 opts=ort.SessionOptions();opts.intra_op_num_threads=4;opts.inter_op_num_threads=1;opts.log_severity_level=3
 return ort.InferenceSession(str(path),opts,providers=['CPUExecutionProvider'])
def rgb(im):
 return np.asarray(im.convert('RGB'),dtype=np.float32).transpose(2,0,1)[None]/255.
face=Image.open(sys.argv[2]).convert('RGB');face.thumbnail((640,640))
p=Image.new('RGB',(640,640));p.paste(face)
s=session('face_detection_yunet_2023mar.onnx')
r=dict(zip([x.name for x in s.get_outputs()],s.run(None,{'input':rgb(p)[:,::-1].copy()*255})))
candidates=[]
for stride in (8,16,32):
 score=np.sqrt(np.clip(r[f'cls_{stride}'][0,:,0],0,1)*np.clip(r[f'obj_{stride}'][0,:,0],0,1))
 for idx in np.where(score>.75)[0]:
  row,col=divmod(idx,640//stride);box=r[f'bbox_{stride}'][0,idx]
  center=(box[:2]+[col,row])*stride
  if np.any(center<0) or center[0]>=face.width or center[1]>=face.height:continue
  w,h=np.exp(box[2:])*stride
  if min(w,h)<12:continue
  candidates.append((w*h,(r[f'kps_{stride}'][0,idx].reshape(5,2)+[col,row])*stride))
assert candidates,'No face detected'
_,pts=max(candidates,key=lambda x:x[0]);dst=np.array([[192.98138,239.94708],[318.90277,240.1936],[256.63416,314.01935],[201.26117,371.41043],[313.08905,371.15118]])
X=pts-pts.mean(0);Y=dst-dst.mean(0);a=(X*Y).sum()/(X*X).sum();b=(X[:,0]*Y[:,1]-X[:,1]*Y[:,0]).sum()/(X*X).sum()
M=np.array([[a,-b],[b,a]]);inv=np.linalg.inv(M);offset=-inv@(dst.mean(0)-M@pts.mean(0))
aligned=p.transform((512,512),Image.Transform.AFFINE,tuple(np.column_stack([inv,offset]).flatten()),Image.Resampling.BICUBIC)
degraded=aligned.resize((96,96),Image.Resampling.LANCZOS).resize((512,512),Image.Resampling.BICUBIC)
data=rgb(degraded);del s
s=session('gfpgan-v1.4-int8.onnx');t=time.monotonic();out=s.run(None,{'input':data*2-1})[0]*.5+.5
assert out.shape==data.shape and np.isfinite(out).all() and np.mean(abs(out-data))>.001
print('GFPGAN',round(time.monotonic()-t,2),'s; output varies from input',float(np.mean(abs(out-data))))
del s
im=Image.open(sys.argv[3]).convert('RGB');im.thumbnail((384,384));a=np.asarray(im,dtype=np.float32)/255
a=np.pad(a,((0,384-a.shape[0]),(0,384-a.shape[1]),(0,0)),mode='reflect')
l=a@np.array([.2126,.7152,.0722],dtype=np.float32);data=np.repeat(l[None,None],3,axis=1).copy()
s=session('deblurring_nafnet_2025may.onnx');t=time.monotonic();out=s.run(None,{'lq':data})[0]
assert out.shape==data.shape and np.isfinite(out).all()
pred=out[0].transpose(1,2,0)@np.array([.2126,.7152,.0722],dtype=np.float32)
reject=np.mean((pred<-.25)|(pred>1.25))
assert reject<.25 and np.mean(abs(np.clip(pred,0,1)-l))>.001
print('NAFNet',round(time.monotonic()-t,2),'s; rejected luminance fraction',float(reject))
