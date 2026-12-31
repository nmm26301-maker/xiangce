#!/usr/bin/env python3
"""Verify that the signed app contains the exact models and native libs from the AAR."""
import sys,zipfile,hashlib
apk,aar=sys.argv[1:3]
with zipfile.ZipFile(apk) as z,zipfile.ZipFile(aar) as s:
    for n in s.namelist():
        if n.startswith("jni/") and n.endswith(".so"):
            target=n.replace("jni/","lib/",1)
            assert z.getinfo(target).compress_type==zipfile.ZIP_STORED,target
        elif n.startswith("assets/flipyear-upscale/") and not n.endswith("/"):
            target=n
            if n.endswith((".bin",".param")):
                assert z.getinfo(target).compress_type==zipfile.ZIP_STORED,target
        else:continue
        assert hashlib.sha256(z.read(target)).digest()==hashlib.sha256(s.read(n)).digest(),target
    assert "assets/ai-upscale.js" in z.namelist()
    assert "classes.dex" in z.namelist()
    for abi in ("arm64-v8a","armeabi-v7a","x86_64"):
        for so in ("libonnxruntime.so","libonnxruntime4j_jni.so"):
            assert z.getinfo("lib/"+abi+"/"+so).compress_type==zipfile.ZIP_STORED
    assert "assets/local-ai-licenses/MODEL-SOURCES.txt" in z.namelist()
    assert "assets/hd-repair-licenses/MODEL-SOURCES.txt" in z.namelist()
    assert "assets/hd-repair-licenses/PHOTO-TONE-SOURCES.txt" in z.namelist()
    import runpy
    pins=runpy.run_path(str(__import__("pathlib").Path(__file__).resolve().parents[2]/"scripts/fetch-photo-tone-models.py"))["FILES"]
    for name,(_,size,digest) in pins.items():
        data=z.read("assets/photo-tone/"+name)
        assert len(data)==size and hashlib.sha256(data).hexdigest()==digest,name
print("APK contains exact AAR models, all native ABIs and Android AI entry.")
