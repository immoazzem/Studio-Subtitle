"""Read-only host QA contract for the original Systran large-v2 CT2 bundle."""
import hashlib
import os
import stat
from pathlib import Path

MODEL_REVISION = "f0fe81560cb8b68660e564f55dd99207059c092e"
MODEL_FILE = ("model.bin", 3086912962, "bf2a9746382e1aa7ffff6b3a0d137ed9edbd9670c3b87e5d35f5e85e70d0333a")
SIDECARS = (
    ("config.json", 2796, "d86b7a7664a12559d644aa210a32ce9a7e03913e794b7ea4fb7182de69e273a7"),
    ("tokenizer.json", 2203239, "fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab"),
    ("vocabulary.txt", 459861, "34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913"),
)

def verify_files(root: Path, expected=(MODEL_FILE, *SIDECARS)) -> None:
    """Validate scoped local paths before loading a CT2 bundle from private scratch."""
    for name, length, pinned in expected:
        path = root / name
        try:
            fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        except OSError as exc:
            raise ValueError(f"{name}: not a regular file") from exc
        with os.fdopen(fd, "rb") as file:
            before = os.fstat(file.fileno())
            if not stat.S_ISREG(before.st_mode):
                raise ValueError(f"{name}: not a regular file")
            if before.st_size != length:
                raise ValueError(f"{name}: length mismatch")
            content_hash = hashlib.file_digest(file, "sha256").hexdigest()
            after = os.fstat(file.fileno())
            if (after.st_size, after.st_mtime_ns, after.st_ctime_ns) != \
                (before.st_size, before.st_mtime_ns, before.st_ctime_ns):
                raise ValueError(f"{name}: file changed during verification")
            if content_hash != pinned:
                raise ValueError(f"{name}: digest mismatch")
