"""Read the lavender boot partition only from an already authorized recovery."""
import hashlib
import os
from pathlib import Path
import subprocess
from datetime import datetime


def backup(adb, destination):
    def query(*args):
        return subprocess.check_output([adb, "-d", *args], timeout=20).decode().strip()

    if query("get-state") != "recovery":
        raise RuntimeError("Expected a single authorized USB recovery session")
    if query("shell", "getprop", "ro.product.device") != "lavender":
        raise RuntimeError("Unexpected device")
    block = "/dev/block/by-name/boot"
    if query("shell", "readlink", "-f", block) != "/dev/block/mmcblk0p60":
        raise RuntimeError("Unexpected boot partition mapping")
    if query("shell", "blockdev", "--getsize64", block) != "67108864":
        raise RuntimeError("Unexpected boot size")
    before = query("shell", "sha256sum", block).split()[0]
    raw = subprocess.check_output([adb, "-d", "exec-out", "cat", block], timeout=120)
    if len(raw) != 67108864 or hashlib.sha256(raw).hexdigest() != before:
        raise RuntimeError("Incomplete or inconsistent read")
    destination.mkdir(parents=True, exist_ok=True)
    path = destination / datetime.now().strftime("boot-%Y%m%d-%H%M%S.img")
    with path.open("xb") as output:
        output.write(raw)
    if hashlib.sha256(path.read_bytes()).hexdigest() != before:
        raise RuntimeError("Stored file failed readback")
    print("Verified local backup:", path)
    print("SHA-256:", before)


if __name__ == "__main__":
    local = Path(os.environ["LOCALAPPDATA"])
    backup(local / "Android/Sdk/platform-tools/adb.exe",
           local / "PocketHotspotManager/backup/Redmi-Note-7-lavender")
