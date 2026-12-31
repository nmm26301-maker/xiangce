from pathlib import Path
import sys
# Run from the repository root; args: public reference PNG, optional DDColor model, output directory
import numpy as np, onnxruntime as ort, time, subprocess, struct
from PIL import Image
d=Path(sys.argv[3]);d.mkdir(parents=True,exist_ok=True)
models=Path('app/src/main/assets/photo-tone')
face=Path(sys.argv[1]);ddcolor=Path(sys.argv[2])
opt=ort.SessionOptions();opt.intra_op_num_threads=4;opt.inter_op_num_threads=1;opt.log_severity_level=3
def save(a,f): Image.fromarray(np.uint8(np.clip(a,0,1)*255+.5)).save(f)
def load(f):return np.asarray(Image.open(f).convert('RGB'),dtype=np.float32)/255
def tensor(a):return a.astype(np.float32).transpose(2,0,1)[None]
def psnr(a,b):return 10*np.log10(1/max(1e-12,np.mean((a-b)**2)))
def fixture(src,base,pred,out,kind,amount,h,w):
 field=d/'field.bin'
 with field.open('wb') as f:
  f.write(struct.pack('>iiii',w,h,base.size,pred.size)); f.write(base.astype('>f4').tobytes());f.write(pred.astype('>f4').tobytes())
 subprocess.run(['java','-cp','build/tone-fixture','com.flipyear.album.ToneFixture',str(src),str(field),str(out),kind,str(amount),'true'],check=True)
a=np.asarray(Image.open(face).convert('RGB').resize((512,512)),dtype=np.float32)/255
for f,n,inp,output,degrade,amount in [
 ('resenh-web-dl.onnx','retinex','x','y',a**1.5*.35,.85),
 ('iat_lol_v1.onnx','iat-low','input','enhanced',a**1.5*.35,.85),
 ('iat_exposure.onnx','iat-exp','input','enhanced',np.clip(a*1.45+.04,0,1),.85)]:
 src=d/(n+'-input.png');dst=d/(n+'-fusion.png');save(degrade,src)
 proxy=np.asarray(Image.open(src).resize((320,320),Image.Resampling.BILINEAR),dtype=np.float32)/255
 base=tensor(proxy);s=ort.InferenceSession(str(models/f),opt,providers=['CPUExecutionProvider'])
 t=time.monotonic();pred=s.run([output],{inp:base})[0];elapsed=time.monotonic()-t
 assert np.isfinite(pred).all() and pred.shape==base.shape
 fixture(src,base,pred,dst,'tone',amount,320,320)
 b=load(dst);print(n,'model secs',round(elapsed,2),'PSNR',round(psnr(load(src),a),2),'->',round(psnr(b,a),2),'MAE delta',round(float(np.abs(b-load(src)).mean()),4),flush=True)
 del s
# Lab grayscale preprocessing matches the production D65 conversion.
def linear(x):return np.where(x<=.04045,x/12.92,((x+.055)/1.055)**2.4)
def gamma(x):x=np.maximum(x,0);return np.where(x<=.0031308,12.92*x,1.055*x**(1/2.4)-.055)
def lab_l(rgb):
 y=linear(rgb)@np.array([.2126729,.7151522,.0721750],dtype=np.float32)
 return 116*np.where(y>(6/29)**3,np.cbrt(y),y/(3*(6/29)**2)+4/29)-16
l=lab_l(a);fy=(l+16)/116;gy=np.where(fy>6/29,fy**3,3*(6/29)**2*(fy-4/29));gray=np.repeat(gamma(gy)[...,None],3,axis=2)
src=d/'ddcolor-input.png';dst=d/'ddcolor-fusion.png';save(gray,src)
base=tensor(load(src));s=ort.InferenceSession(str(ddcolor),opt,providers=['CPUExecutionProvider'])
t=time.monotonic();pred=s.run(['output'],{'input':base})[0];elapsed=time.monotonic()-t
assert pred.shape==(1,2,512,512) and np.isfinite(pred).all()
fixture(src,np.array([],dtype=np.float32),pred,dst,'color',.75,512,512)
b=load(dst)
print('DDColor',round(elapsed,2),'s mean luminance difference',round(float(np.abs(lab_l(b)-lab_l(load(src))).mean()),3),'Lab L units',flush=True)
