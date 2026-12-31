"""Prepare only Google's pinned API 35 Google APIs x86_64 r09, from the verified file."""
import hashlib
import os
from pathlib import Path, PurePosixPath
import shutil
import stat
import tempfile
import urllib.request as net
import xml.etree.ElementTree as ET
from zipfile import ZipFile

BASE = "https://dl.google.com/android/repository/sys-img/google_apis/"
INDEX = "sys-img2-3.xml"
ZIP = "x86_64-35_r09.zip"
PKG = "system-images;android-35;google_apis;x86_64"
SIZE = 1_738_815_903
PUBLISHED = "0103e6dab21290c4b9d16550a3ce99476f884eef"
CHUNK = 4 * 1024 * 1024
COMMON = "http://schemas.android.com/repository/android/common/02"
SYS = "http://schemas.android.com/sdk/android/repo/sys-img2/03"
XSI = "http://www.w3.org/2001/XMLSchema-instance"


def require(ok, message):
    if not ok:
        raise ValueError(message)


class NoRedirect(net.HTTPRedirectHandler):
    def redirect_request(self, *args):
        raise ValueError("unexpected redirect of exact Google repository URL")


def get(name):
    require(name in (INDEX, ZIP), "unexpected Google source")
    url = BASE + name
    request = net.Request(url, headers={"Accept-Encoding": "identity"})
    r = net.build_opener(NoRedirect).open(request, timeout=120)
    require(r.geturl() == url and r.status == 200 and not r.headers.get("Content-Range")
            and r.headers.get("Content-Encoding", "identity").lower() == "identity", "not a complete official response")
    return r


def metadata(data):
    root = ET.fromstring(data)
    require(root.tag == "{%s}sdk-sys-img" % SYS, "unexpected official index")
    [p] = [x for x in root.findall("remotePackage") if x.get("path") == PKG]
    [a] = p.findall("./archives/archive/complete")
    checksum = a.find("checksum")
    require(p.findtext("revision/major") == "9" and p.findtext("type-details/api-level") == "35"
            and p.findtext("type-details/tag/id") == "google_apis" and p.findtext("type-details/abi") == "x86_64"
            and p.find("uses-license").get("ref") == "android-sdk-license" and a.findtext("url") == ZIP
            and a.findtext("size") == str(SIZE) and checksum.get("type") == "sha1"
            and checksum.text == PUBLISHED, "official manifest identity/extent/checksum changed")
    [license_node] = [x for x in root.findall("license") if x.get("id") == "android-sdk-license"]
    # Register the real remote's metadata alongside the extracted original, without a second image request.
    ET.register_namespace("common", COMMON)
    ET.register_namespace("xsi", XSI)
    local = ET.Element("{%s}repository" % COMMON, {"xmlns:sys-img": SYS})
    local.append(license_node)
    package = ET.SubElement(local, "localPackage", {"path": PKG, "obsolete": "false"})
    for child in p:
        if child.tag in ("type-details", "revision", "display-name", "uses-license", "dependencies"):
            package.append(child)
    print("Google manifest matched:", PKG, ZIP, SIZE, "sha1", PUBLISHED, flush=True)
    return ET.tostring(local, encoding="utf-8", xml_declaration=True), license_node.text


def verify(f, size, sha1):
    """Hash the entire received file, then decompress and CRC-check all members without installing."""
    f.seek(0)
    d1, d256 = hashlib.sha1(), hashlib.sha256()
    count = 0
    while block := f.read(CHUNK):
        d1.update(block)
        d256.update(block)
        count += len(block)
    print(f"Received file bytes={count} sha1={d1.hexdigest()} sha256={d256.hexdigest()}", flush=True)
    require(count == size, f"byte count {count} != {size}")
    require(d1.hexdigest() == sha1, "complete received SHA-1 differs from official manifest")
    with ZipFile(f) as z:
        failed = z.testzip()
        require(failed is None, f"ZIP CRC/header failure: {failed}")
        print("ZIP CRC passed for", len(z.infolist()), "members; inflated bytes", sum(i.file_size for i in z.infolist()), flush=True)
        return len(z.infolist())


def unpack_verified(f, parent, local_xml):
    dst = parent / "x86_64"
    require(not dst.exists() and not dst.is_symlink(), "refusing to replace an existing SDK image")
    with ZipFile(f) as z, tempfile.TemporaryDirectory(prefix=".studio-verified-", dir=parent) as tmp:
        stage = Path(tmp)
        members = z.infolist()
        require(len({i.filename for i in members}) == len(members) == 29, "unexpected system-image member count")
        require(shutil.disk_usage(stage).free > sum(i.file_size for i in members), "insufficient space for verified image")
        for i in members:
            p = PurePosixPath(i.filename)
            require(len(p.parts) >= 2 and p.parts[0] == "x86_64" and ".." not in p.parts
                    and "\\" not in i.filename and str(p) == i.filename and not i.flag_bits & 1
                    and stat.S_ISREG(i.external_attr >> 16), "unexpected SDK member type or path")
            target = stage / p
            target.parent.mkdir(parents=True, exist_ok=True)
            with target.open("xb") as out, z.open(i) as src:
                shutil.copyfileobj(src, out, CHUNK)
            require(target.stat().st_size == i.file_size, "incomplete extracted member")
        image = stage / "x86_64"
        props = dict(x.split("=", 1) for x in (image / "source.properties").read_text().splitlines() if x)
        require(all(props.get(k) == v for k, v in {"Pkg.Revision": "9", "AndroidVersion.ApiLevel": "35",
                "SystemImage.TagId": "google_apis", "SystemImage.Abi": "x86_64"}.items()), "wrong SDK properties")
        require((image / "system.img").stat().st_size == 3_576_692_736, "wrong system image extent")
        with (image / "package.xml").open("xb") as out:
            out.write(local_xml)
        image.rename(dst)
    print("Installed same CRC-checked archive; preserved official image properties and package metadata.", flush=True)


def main():
    from roundtrip_prepare import guard
    guard()
    sdk = Path(os.environ["ANDROID_HOME"]).resolve(strict=True)
    tmp = Path(os.environ["RUNNER_TEMP"]).resolve(strict=True)
    with get(INDEX) as r:
        data = r.read(4_000_001)
        require(len(data) <= 4_000_000, "oversized SDK manifest")
    local_xml, license_text = metadata(data)
    require(shutil.disk_usage(tmp).free > SIZE, "insufficient space for received image")
    # No retry or re-download. On a network failure state how much was retained and do not install.
    with tempfile.TemporaryFile(dir=tmp) as f:
        with get(ZIP) as r:
            length = r.headers.get("Content-Length")
            print(f"Google full GET status={r.status} Content-Length={length} ETag={r.headers.get('ETag')}", flush=True)
            while f.tell() <= SIZE:
                try:
                    block = r.read(min(CHUNK, SIZE + 1 - f.tell()))
                except Exception:
                    print(f"Network interrupted after {f.tell()} stored bytes; no install or retry.", flush=True)
                    raise
                if not block:
                    break
                f.write(block)
        require(verify(f, SIZE, PUBLISHED) == 29, "unexpected ZIP member count")
        require(length is None or length == str(SIZE), "mismatched HTTP length")
        # The already provisioned licensed SDK is a prerequisite. Never accept or modify its licenses.
        accepted = (sdk / "licenses/android-sdk-license").read_text().splitlines()
        platform = ET.parse(sdk / "platforms/android-35/package.xml")
        platform_license = next(x for x in platform.findall("license") if x.get("id") == "android-sdk-license")
        eq = lambda s: " ".join(s.split())
        accepted_text = lambda text: hashlib.sha1(text.encode()).hexdigest() in accepted
        require(accepted_text(license_text) or (eq(license_text) == eq(platform_license.text)
                and accepted_text(platform_license.text)),
                "no existing matching Android SDK license; not accepting a new one")
        parent = sdk / "system-images/android-35/google_apis"
        parent.mkdir(parents=True, exist_ok=True)
        unpack_verified(f, parent, local_xml)


if __name__ == "__main__":
    main()
