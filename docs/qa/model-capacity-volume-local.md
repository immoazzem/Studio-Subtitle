# Independent Linux control for the capped Android storage gate

This is **Linux/OpenJDK evidence**, not an Android or shipping-product result. The exact hosted inputs are [6eb0df385ddb1acec36bae71e0d99752200865b0](https://github.com/immoazzem/Studio-Subtitle/commit/6eb0df385ddb1acec36bae71e0d99752200865b0); [one hosted run](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52474498496/job/162333830194) separately tracks the Android attempt. The work computer has no Android emulator, SDK or KVM. No public app artifact was produced here.

A new user/mount namespace contained one 8,388,608-byte, 256-inode tmpfs (device 46; parent device 65040). The original mount was absent in the parent after exit. No shared filesystem was filled: a plain directory and a subdirectory on the correct volume were refused; independent controls also refused a wrong source label, a 4 MiB mount, and a 128-inode mount without creating any file.

The unchanged transfer slot and job classes created and retained the real fixture owner, writer lock, 262,144-byte prefix and paused receipt. With the writer lease held, an ordinary native `write` failed on the disposable filesystem:

```text
KERNEL_WRITE errno=28 ENOSPC bytes=524288 capacity=8388608 headroom_before=524288 available_after=0 pressure=5468160 device=46
EXTERNAL_FIXTURE_PRESSURE_RELEASED bytes=5468160 available=5468160
CAPACITY_JOURNEY_COMPLETE phases=10; retained owner; no installation or release
```

Two fresh observer JVMs found the retained state at zero space. A retry without headroom was refused. Removing just the synthetic pressure file did not trigger a retry; a wrong owner remained blocked. Explicit matching-owner recovery copied the local source into a new separate private fixture. `sha256sum` and the program read the complete files: the original 524,288-byte partial stayed at `89fc6903dd7242020e3e4f99ae3bf6ade1919e3c27d5cbb21d90cda265e6e8a5`, the new 2,097,189-byte file matched the independent fixture pin `693adf6af19630b43687b7742cfe83dc8f57ac04612145ea7a3d4d3c770c4ddd`. The marker, receipt, original prefix, two synthetic installed-path sentinels and unrelated-generation sentinel/lock were unchanged. Ten positive phase invocations, plus one deliberate negative showing ordinary release does not perform this QA recovery. No network, installed model, SQLite retry, flash power loss or final publication was tested.

**Additional local Java control (not part of the hosted test).** A fresh JVM opened the same matching lease and attempted a one-byte `FileChannel.write` at offset 524,288. OpenJDK returned **`java.io.IOException: No space left on device`**; the file stayed exactly 524,288 bytes with the same hash. All ten ordinary phases still completed afterward. This demonstrates the Linux Java/NIO exception, **not** the app worker's exception handling. [Exact supplemental Java source](evidence/model-capacity-host-channel.java.txt), source SHA-256 `b1dca90b5526a740edabf80ba0253f751994ca8f7d8e88a38433b096032da775`; compile against the QA classes and invoke after `phase pressure` inside the same already-qualified private namespace.
