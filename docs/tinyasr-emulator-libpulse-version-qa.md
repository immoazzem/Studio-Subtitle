# Signed libpulse runtime clears the emulator version gate

On `qa/tinyasr-emulator-libpulse-version`, the single [standard public Ubuntu 24.04 job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52973206846/job/164014003783) succeeded on `586b5e7945feba997ae32410e4bdebdd0d664afe`. It checked parent `256172df02608e9fb4bccceaa0f677276e686f1c`, only one changed workflow, and identical app tree `b7080decb47428da3ac9eac8d48ae784c11923ae` (product source baseline `ce806c105ec622ccf80dca42595801b6d30629a0`). Runner image 20261129.29.1, kernel 7.0.0-1020-azure, x86_64.

| Official tool invocation | Before Ubuntu runtime installation | After |
| --- | --- | --- |
| emulator 37.3.10, `-version` | Exit 127, 0 stdout bytes, 185 stderr bytes: loader could not open `libpulse.so.0`. | Exit 0, 655 stdout bytes, empty stderr. Reported 37.3.10.0, build 16970787. |
| platform-tools 37.0.3, `adb version` | Exit 0, 162 stdout bytes, empty stderr; ADB 1.0.41, build 37.0.3-16887417. | Same version, exit and byte counts. |

APT used only Ubuntu's noble/main, noble-updates/main and noble-security/main with the Ubuntu archive keyring. Request: `libpulse0:amd64`, no recommends or removals; eight packages newly installed including its dependencies, none upgraded or removed. Installed package: **1:16.1+dfsg1-2ubuntu10.1**. dpkg reported that it owned both `/usr/lib/x86_64-linux-gnu/libpulse.so.0` and resolved file `libpulse.so.0.24.2`; readelf confirmed SONAME `libpulse.so.0`. No other missing dependency appeared in these version checks. This is not evidence about every boot-time library.

The current user still had neither read nor write access to the KVM device (0:993, mode 0660). No route was executed or permissions changed. Zero system images transferred, AVDs created, boots, model/APK transfers or Actions artifacts; no product tests or builds ran. This result does not explain the historical Android transport timeout. Next independent, image-free check: establish effective acceleration access for the intended launch identity before any costly boot attempt.
