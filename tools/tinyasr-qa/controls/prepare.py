"""Neutral multi-block byte strings, not weights. Only edit pins in the disposable source."""
from pathlib import Path
import hashlib, gzip, struct
root = Path.cwd()
assert not (root / '.git').exists()
path = root / 'app/src/main/java/com/studiosubtitle/StudioTinyAsrModels.kt'
text = path.read_text()
dest = root / 'app/src/test/resources/tiny-unpack-controls'
dest.mkdir(parents=True, exist_ok=False)
def sub(orig, new):
    global text
    assert text.count(orig) == 1, orig
    text = text.replace(orig, new)
for name, n, salt, packed_len, packed_sha, raw_len, raw_sha in [
    ('ja.tzf', 786557, 71, '38_764_152L','a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7','43_302_166L','a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8'),
    ('silero_vad.onnx', 656003, 103, '1_936_861L','4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13','2_204_103L','f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31')]:
    raw = bytes((i*17+(i>>8)+salt)&255 for i in range(n))
    packed = gzip.compress(raw, compresslevel=5, mtime=0)
    (dest/name).write_bytes(raw)
    (dest/(name+'.gz')).write_bytes(packed)
    sub(packed_len,str(len(packed))+'L')
    sub(packed_sha, hashlib.sha256(packed).hexdigest())
    sub(raw_len, str(n)+'L')
    sub(raw_sha, hashlib.sha256(raw).hexdigest())
path.write_text(text)
data = bytes(32000)
(dest/'recovery.wav').write_bytes(struct.pack('<4sI4s4sIHHIIHH4sI',b'RIFF',36+len(data),b'WAVE',b'fmt ',16,1,1,16000,32000,2,16,b'data',len(data))+data)
