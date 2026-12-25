"""Build the two tiny metadata assets for the instrumented scalar test; no model/data bundled."""
import hashlib
from pathlib import Path
import struct
import sys
import tempfile
from test_bundle import sparse_model

def main(out):
    offset=(1<<31)+4096
    out.mkdir(parents=True,exist_ok=True)
    path=out/"probe.onnx";sparse_model(path,offset)
    small=path.read_bytes()
    with tempfile.TemporaryFile() as sparse:
        sparse.seek(offset);sparse.write(struct.pack("<f",5.));sparse.flush();sparse.seek(0)
        sha=hashlib.file_digest(sparse,"sha256").hexdigest()
    # Test APK only. Digest originates from independent sparse bytes produced by Python.
    (out/"probe.expected").write_text(f"{len(small)} {hashlib.sha256(small).hexdigest()}\n{offset+4} {sha}\n")
if __name__=="__main__":main(Path(sys.argv[1]))
