"""Repack the six pinned ONNX files from the three earlier FlipYear downloads."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys, hashlib, os
PINS={
    'ddcolor-paper-tiny-int8.onnx': '29f3a5f5f794959faebaf034a142c34712833623f9ce672f6ef8f0a8ae8e5f5a',
    'deblurring_nafnet_2025may.onnx': '07263f416febecce10193dd648e950b22e397cf521eedab1a114ef77b2bc9587',
    'face_detection_yunet_2023mar.onnx': '8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4',
    'gfpgan-v1.4-int8.onnx': '9771b4b4eb9568d4458bbee4ebb59ef9380827a6f91a5814603b08bf356db91b',
    'lama_fp32.onnx': '1faef5301d78db7dda502fe59966957ec4b79dd64e16f03ed96913c7a4eb68d6',
    'retouch_generator.onnx': '9cd9d7fe96eb0f76175405e138c555dd14a45b8b590636aef87ddcc5cc84dc10',
}
def pack(path,archives):
    seen=set()
    tmp=path.with_suffix('.partial')
    try:
        with ZipFile(tmp,'w',compression=ZIP_DEFLATED,compresslevel=4) as output:
            for filename in archives:
                with ZipFile(filename) as archive:
                    for item in archive.infolist():
                        name=item.filename
                        if name not in PINS:continue
                        if name in seen or item.file_size>220_000_000:raise ValueError(name)
                        sha=hashlib.sha256()
                        with archive.open(item) as inp, output.open('assets/extra-ai/'+name,'w') as out:
                            for block in iter(lambda:inp.read(1024*1024),b''):
                                out.write(block)
                                sha.update(block)
                        if sha.hexdigest()!=PINS[name]:raise ValueError('SHA-256 mismatch: '+name)
                        seen.add(name)
        if seen!=set(PINS):raise ValueError('Missing: '+str(set(PINS)-seen))
        os.replace(tmp,path)
    finally:
        if tmp.is_file():tmp.unlink()
if __name__=='__main__':
    if len(sys.argv)!=5:raise SystemExit('Usage: pack-offline-models.py extra.zip local.zip hd.zip color.zip')
    pack(Path(sys.argv[1]),sys.argv[2:])
