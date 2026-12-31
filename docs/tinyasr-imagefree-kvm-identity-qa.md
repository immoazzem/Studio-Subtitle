# Image-free KVM launch identity: blocked before Android startup

The [standard public ubuntu-24.04 job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52990844807/job/164072786765) ran once on `qa/tinyasr-imagefree-kvm-identity` at `ff14ebe8facce9dcbe457a929745e3c0bf249661`. Its only change from parent `9f64a47a5b8660667c5022bed163b6398b3bd0be` was the focused workflow. CI verified the unchanged app tree `b7080decb47428da3ac9eac8d48ae784c11923ae` (product baseline `ce806c105ec622ccf80dca42595801b6d30629a0`). Runner image ubuntu24/20261129.29.1, kernel 7.0.0-1020-azure.

| Check | Observed |
|---|---|
| Signed Ubuntu prerequisite | Noble main/updates/security; 8 new packages, 0 upgraded/removed; libpulse0:amd64 1:16.1+dfsg1-2ubuntu10.1; installed library resolved to the package and SONAME libpulse.so.0. |
| Direct process identity | Real/effective/saved UID and GID all 1001; supplementary groups 4, 100, 117, 999, 1001. Character device /dev/kvm 0:993, mode 0660. Read and write access false; actual O_RDWR failed with EACCES (13). |
| Same-user, primary kvm group | Device group checked as kvm. Noninteractive sudo to run the probe as the original user with kvm as primary group refused: **sudo: a password is required**. No target process started. No credentials requested. |
| Device state before/after | Same filesystem device 7, inode 449, UID 0, GID 993, mode 0660. No mode/ACL, group membership or security policy changes. |

**Verdict:** This route does not establish acceleration on this runner. The KVM API-version ioctl, emulator version/acceleration commands and adb version did not execute under a launch identity in this job. This is not evidence of unsupported hardware, a broken emulator, or the cause of the earlier transport timeout. The prerequisite and official emulator/platform-tools SDK preparation succeeded; no system image transferred, AVD, boot, APK/model transfer, product build/test, Actions artifact, or retry. The prior successful tool-version check is separate evidence.

Do not transfer an Android image on the strength of this result. A subsequent boot gate needs an independently authorized, verified non-root launch route first.
