#!/usr/bin/env python3
from pathlib import Path
import zipfile, io, hashlib, json, sys, struct
p=Path(sys.argv[1])
with zipfile.ZipFile(p) as z:
    names=set(z.namelist())
    required={"AndroidManifest.xml","classes.jar","proguard.txt","assets/flipyear-upscale/provenance.json"}
    native=set()
    models=set()
    for abi in ("arm64-v8a","armeabi-v7a","x86_64"):
        n=f"jni/{abi}/libflipyear_upscale.so";required.add(n);native.add(n)
    for model in ("realesrgan-x4plus","realesrgan-x4plus-anime","realesr-general-x4v3","realesr-general-wdn-x4v3","ffdnet-color-clip"):
        for ext in ("param","bin"):
            n=f"assets/flipyear-upscale/models/{model}.{ext}";required.add(n);models.add(n)
    missing=required-names
    if missing:raise SystemExit(f"Missing AAR entries: {sorted(missing)}")
    manifest=json.loads(z.read("assets/flipyear-upscale/provenance.json"))
    assert len(manifest.get("converted_models",{}))==3
    assert all(m["maxAbsError"]<0.004 for m in manifest["converted_models"].values())
    for n in models:
        data=z.read(n)
        expected=manifest["models"]["files"][Path(n).name]
        assert len(data)==expected["size"] and hashlib.sha256(data).hexdigest()==expected["sha256"],n
    for n in native:
        data=z.read(n);assert data[:4]==b"\x7fELF",n
        # Every PT_LOAD must support at least 16K alignment.
        is64=data[4]==2
        if is64: phoff=struct.unpack_from("<Q",data,32)[0]; ents,num=struct.unpack_from("<HH",data,54)
        else: phoff=struct.unpack_from("<I",data,28)[0]; ents,num=struct.unpack_from("<HH",data,42)
        for i in range(num):
            pos=phoff+i*ents
            kind=struct.unpack_from("<I",data,pos)[0]
            if kind==1:
                align=struct.unpack_from("<Q" if is64 else "<I",data,pos+(48 if is64 else 28))[0]
                assert align>=16384, f"{n} PT_LOAD alignment {align}"
    with zipfile.ZipFile(io.BytesIO(z.read("classes.jar"))) as c:
        assert "com/flipyear/upscale/AutoRetouch.class" in c.namelist()
        assert "com/flipyear/upscale/Upscaler.class" in c.namelist()
        assert "com/flipyear/upscale/SelectionPreset.class" in c.namelist()
        assert "com/flipyear/upscale/RegionMatcher.class" in c.namelist()
        assert "com/flipyear/upscale/NativeBridge.class" in c.namelist()
    licenses=[n for n in names if n.startswith("assets/flipyear-upscale/licenses/") and n.endswith(".txt")]
    assert len(licenses)>=5
print(f"Verified AAR entries, model checksums, native ELF alignment and API: {p.name} ({p.stat().st_size} bytes)")
