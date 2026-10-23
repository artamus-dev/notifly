"""Share a synthetic [TEST] receipt into Notifly through the Files app, and capture screenshot bursts.

`am start -a SEND` cannot grant a readable URI to an app, so the share goes through the real share
sheet. Taps assume the 720x1600 layout of the project emulators and scale with `wm size`.
Needs Pillow and a device claim (NOTIFLY_DEVICE_SESSION). Output stays under temp/.

  python tools/share_test_image.py share   --serial emulator-5554 --target 2
  python tools/share_test_image.py burst   --serial emulator-5554 --count 12
  python tools/share_test_image.py cleanup --serial emulator-5554

`--target` picks the Nth (0-based) share-sheet entry labelled "Notifly", found on screen with
uiautomator. Debug and release builds both show as "Notifly" and the sheet reorders itself, so
run `burst` right after `share` to see which one opened and what the snackbar said.
"""
import argparse
import hashlib
import os
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path

from android_device_claim import require_claim

ROOT = Path(__file__).resolve().parents[1]
IMAGE = "BPI_Saved_17102026.png"
REMOTE = f"/sdcard/Pictures/{IMAGE}"
STAMP = ROOT / "temp" / "share_test_image.sha256"
LINES = ("[TEST] Transfer successful", "Amount PHP 150.00", "From account ending 1234", "Ref No. TEST000901")


def adb(serial, *args, binary=False):
    claim = require_claim(serial)
    result = subprocess.run(["adb", "-t", claim["transport"], *args], capture_output=True, check=True,
                            env={**os.environ, "MSYS_NO_PATHCONV": "1"})
    return result.stdout if binary else result.stdout.decode(errors="replace")


def remote_exists(serial, path):
    claim = require_claim(serial)
    result = subprocess.run(["adb", "-t", claim["transport"], "shell", "test", "-e", path], capture_output=True,
                            check=False, env={**os.environ, "MSYS_NO_PATHCONV": "1"})
    if result.stdout or result.stderr:
        raise subprocess.CalledProcessError(result.returncode, result.args, result.stdout, result.stderr)
    return result.returncode == 0


def parse_wm_size(output):
    match = re.search(r"Override size:\s*(\d+)x(\d+)", output)
    if not match:
        match = re.search(r"Physical size:\s*(\d+)x(\d+)", output) or re.search(r"(\d+)x(\d+)", output)
    if not match:
        raise ValueError(f"Could not read display size from wm output: {output!r}")
    return tuple(map(int, match.groups()))


def scale(serial):
    width, height = parse_wm_size(adb(serial, "shell", "wm", "size"))
    return lambda x, y: (round(x * width / 720), round(y * height / 1600))


def tap(serial, to_px, x, y, hold=0):
    px, py = to_px(x, y)
    if hold:
        adb(serial, "shell", "input", "swipe", str(px), str(py), str(px), str(py), str(hold))
    else:
        adb(serial, "shell", "input", "tap", str(px), str(py))


def tap_label(serial, label, index):
    adb(serial, "shell", "uiautomator", "dump", "/sdcard/window.xml")
    xml = adb(serial, "exec-out", "cat", "/sdcard/window.xml")
    found = re.findall(r'text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(label), xml)
    if index >= len(found):
        sys.exit(f"share sheet has {len(found)} '{label}' entries, wanted index {index}")
    x1, y1, x2, y2 = map(int, found[index])
    adb(serial, "shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def draw(path):
    from PIL import Image, ImageDraw, ImageFont
    font = ImageFont.truetype("arial.ttf", 56)
    image = Image.new("RGB", (1080, 2400), "white")
    draw = ImageDraw.Draw(image)
    for i, line in enumerate(LINES):
        draw.text((60, 220 + 123 * i), line, fill="black", font=font)
    image.save(path)


def share(serial, target):
    if remote_exists(serial, REMOTE):
        sys.exit(f"{REMOTE} already exists; refusing to overwrite it")
    to_px = scale(serial)
    with tempfile.TemporaryDirectory() as tmp:
        local = Path(tmp) / IMAGE
        draw(local)
        STAMP.parent.mkdir(parents=True, exist_ok=True)
        STAMP.write_text(hashlib.sha256(local.read_bytes()).hexdigest())
        adb(serial, "shell", "mkdir", "-p", "/sdcard/Pictures")
        adb(serial, "push", str(local), "/sdcard/Pictures/")
    adb(serial, "shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
        "-d", f"file:///sdcard/Pictures/{IMAGE}")
    adb(serial, "shell", "am", "start", "-a", "android.intent.action.VIEW", "-t", "vnd.android.document/root",
        "-d", "content://com.android.providers.media.documents/root/images_root")
    time.sleep(4)
    tap(serial, to_px, 200, 512)          # Pictures folder
    time.sleep(3)
    tap(serial, to_px, 200, 600, hold=900)  # long-press the only image
    time.sleep(2)
    tap(serial, to_px, 480, 97)           # share
    time.sleep(3)
    tap_label(serial, "Notifly", target)


def burst(serial, count, interval, out):
    from PIL import Image
    import io
    frames = []
    for _ in range(count):
        frames.append(Image.open(io.BytesIO(adb(serial, "exec-out", "screencap", "-p", binary=True))).resize((180, 400)))
        time.sleep(interval)
    columns = min(count, 8)
    rows = -(-count // columns)
    sheet = Image.new("RGB", (180 * columns, 400 * rows))
    for i, frame in enumerate(frames):
        sheet.paste(frame, ((i % columns) * 180, (i // columns) * 400))
    out.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out)
    print(out)


def cleanup(serial):
    """Delete the device copy only when it is byte-identical to the image `share` pushed; the filename alone is not ownership."""
    if not STAMP.exists():
        sys.exit(f"{STAMP} missing; no pushed image to match, leaving {REMOTE} alone")
    remote = hashlib.sha256(adb(serial, "exec-out", "cat", REMOTE, binary=True)).hexdigest()
    if remote != STAMP.read_text().strip():
        sys.exit(f"{REMOTE} is not the image this tool pushed; leaving it alone")
    # MediaStore records the canonical volume path, not the /sdcard symlink.
    canonical = adb(serial, "shell", "readlink", "-f", REMOTE).strip()
    if not canonical.startswith("/storage/") or "'" in canonical or "\n" in canonical:
        sys.exit(f"Unexpected canonical image path: {canonical!r}; leaving {REMOTE} alone")
    adb(serial, "shell", "rm", "-f", REMOTE)
    adb(serial, "shell", "content", "delete", "--uri", "content://media/external/images/media",
        "--where", f"_data='{canonical}'")
    STAMP.unlink()


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("command", choices=("share", "burst", "cleanup"))
    parser.add_argument("--serial", required=True)
    parser.add_argument("--target", type=int, default=0)
    parser.add_argument("--count", type=int, default=12)
    parser.add_argument("--interval", type=float, default=0.5)
    parser.add_argument("--out", type=Path, default=ROOT / "temp" / "burst.png")
    args = parser.parse_args(argv)
    if args.command == "share":
        share(args.serial, args.target)
    elif args.command == "burst":
        burst(args.serial, args.count, args.interval, args.out)
    else:
        cleanup(args.serial)


if __name__ == "__main__":
    main(sys.argv[1:])
