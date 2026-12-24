#!/usr/bin/env python3
"""Inspect packaged ARM64 ELF directly (no extraction of unrelated APK data)."""
import struct,sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    paths=[p for p in z.namelist() if p.endswith('/libstudiosubtitle_fidelity_mel.so')]
    assert paths==['lib/arm64-v8a/libstudiosubtitle_fidelity_mel.so'],paths
    b=z.read(paths[0]); assert b[:6]==b'\x7fELF\x02\x01'
    assert struct.unpack_from('<H',b,18)[0]==183,'not AArch64'
    off=struct.unpack_from('<Q',b,32)[0];entsize,num=struct.unpack_from('<HH',b,54)
    assert entsize==56 and num>0 and off+num*entsize<=len(b)
    headers=[struct.unpack_from('<IIQQQQQQ',b,off+i*entsize) for i in range(num)]
    loads=[h for h in headers if h[0]==1]
    assert loads and all(h[-1]==0x4000 and (h[2]-h[3])%0x4000==0 for h in loads)
    assert b'Java_com_studiosubtitle_StudioFidelityOpenAiMel_nativePaddedMel\x00' in b
    assert not any(p.endswith('firered-cmvn-official.ark') or 'firered-offline.onnx' in p or p.endswith(('/model.pth.tar', '/large-v2.pt')) for p in z.namelist())
    for p in ('POCKETFFT-NOTICE.txt','OPENAI-WHISPER-LICENSE.txt'):
        assert f'assets/notices/{p}' in z.namelist()
    print('FIDELITY_OPENAI_LOGMEL_APK_VERIFIED',len(b),'bytes',len(loads),'16KiB LOAD headers, one ARM64 library, no large-v2, FireRed or CMVN fixture bundled')
