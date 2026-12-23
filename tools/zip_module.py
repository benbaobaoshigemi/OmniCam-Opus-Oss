"""Package exactly the signed APK selected by the release wrapper."""
import hashlib
import re
import subprocess
import sys
import zipfile
from pathlib import Path

src, out, apk = (Path(arg) for arg in sys.argv[1:4])
apk_name, package, version_code, helper_path = sys.argv[4:]
if not re.fullmatch(r"omnicam-muse-[A-Za-z0-9._-]+\.apk", apk_name):
    raise ValueError("Invalid module APK name")
if package != "local.jiege.camera" or not re.fullmatch(r"[0-9]+", version_code):
    raise ValueError("Invalid module APK identity")
prop = src / "module.prop"
prop_bytes = prop.read_bytes()
versions = re.findall(r"^versionCode=(\d+)$", prop_bytes.decode("utf-8-sig").replace("\r\n", "\n"), re.M)
if versions != [version_code]:
    raise ValueError("module.prop version changed before packaging")

# Read once: the bytes whose hash we record are precisely what enters the ZIP.
apk_bytes = apk.read_bytes()
digest = hashlib.sha256(apk_bytes).hexdigest()
metadata = (
    f"file={apk_name}\npackage={package}\nversionCode={version_code}\nsha256={digest}\n"
)
# The index supplies path membership only, not contents: declared files use their worktree bytes.
# Module helper + APK must come from the unique build directory, never the working module tree.
src = src.resolve()
membership = subprocess.check_output(["git", "-C", str(src.parent), "ls-files", "-z", "--", src.name])
included = sorted(set(filter(None, membership.decode("utf-8").split("\0"))))
module_helper = "payload/monopan/monopan_helper"
helper = Path(helper_path)
if not included or not helper.is_file() or helper.stat().st_size == 0:
    raise ValueError("Module payload membership or current helper missing")
staged_members = []
for tracked in included:
    name = Path(tracked).relative_to(src.name).as_posix()
    if name in ("module.prop", "omnicam-apk.properties", module_helper) or name.lower().endswith(".apk"):
        continue
    member = src / name
    if not member.is_file() or member.is_symlink() or not member.resolve().is_relative_to(src):
        raise ValueError(f"Declared payload unavailable: {name}")
    staged_members.append((name, member))
if not any(name == "customize.sh" for name, _ in staged_members):
    raise ValueError("Declared module lifecycle scripts missing")

with zipfile.ZipFile(out, "x", zipfile.ZIP_DEFLATED) as archive:
    archive.writestr("module.prop", prop_bytes)
    for name, member in staged_members:
        archive.write(member, name)
    archive.write(helper, module_helper)
    archive.writestr(apk_name, apk_bytes)
    archive.writestr("omnicam-apk.properties", metadata)

with zipfile.ZipFile(out) as archive:
    names = archive.namelist()
    if (
        archive.testzip() is not None
        or any("\\" in name for name in names)
        or [name for name in names if "/" not in name and name.lower().endswith(".apk")] != [apk_name]
    ):
        raise ValueError("Invalid module archive")
print(out, out.stat().st_size)
