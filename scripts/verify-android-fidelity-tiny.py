"""Artifact QA: Android debug-side comparison code + 16 KiB ORT libraries, with NO tiny assets."""
import struct,sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    names=z.namelist()
    assert not any(p.lower().endswith(('.onnx','.safetensors','.pt')) for p in names)
    dex=[z.read(p) for p in names if p.startswith('classes') and p.endswith('.dex')]
    for n in ['StudioFidelityTinyDecoder','StudioFidelityTinyPolicy','StudioFidelityTinyBeam2','StudioFidelityTinyAlignment','StudioFidelityTinyAligner','StudioFidelityWordPost','StudioFidelityMultiWindow','StudioFidelityGroupTimeline','StudioFidelityPreparedTimeline','StudioFidelitySelectedGroups']:
        assert any(('Lcom/studiosubtitle/'+n+';').encode() in d for d in dex),n
    for n in ['libonnxruntime.so','libonnxruntime4j_jni.so','libstudiosubtitle_fidelity_mel.so']:
        b=z.read('lib/arm64-v8a/'+n)
        assert b[:6]==b'\x7fELF\x02\x01' and struct.unpack_from('<H',b,18)[0]==183
        off=struct.unpack_from('<Q',b,32)[0];sz,num=struct.unpack_from('<HH',b,54)
        h=[struct.unpack_from('<IIQQQQQQ',b,off+sz*i) for i in range(num)]
        loads=[x for x in h if x[0]==1]
        assert loads and all(x[-1]>=16384 and (x[2]-x[3])%16384==0 for x in loads)
        print('ANDROID_TINY_RUNTIME',n,len(b),len(loads),'AArch64 LOAD headers with >=16KiB alignment')
    print('All ten debug-only verified entry classes present; no ASR weights/graphs bundled.')
