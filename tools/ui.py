#!/usr/bin/env python3
"""Drive the app over adb by test tag (exposed as resource ids), independent of language/layout.

  ui.py tags                  list tags currently on screen
  ui.py tap <tag>             tap the element with that tag
  ui.py has <tag>             exit 0 if present
  ui.py xy <x> <y>            tap a screen position (still guarded)
  ui.py key <KEYCODE>         send a key (guarded)
  ui.py fg                    exit 0 if Venus Local is in the foreground
Set ADB_SERIAL to pick the device.
"""
import os, re, subprocess, sys

ADB = ["adb"] + (["-s", os.environ["ADB_SERIAL"]] if os.environ.get("ADB_SERIAL") else [])
PKG = "dev.magnusv.venuslocal"

def dump():
    subprocess.run(ADB + ["shell", "uiautomator", "dump", "/sdcard/ui.xml"], capture_output=True)
    xml = subprocess.run(ADB + ["shell", "cat", "/sdcard/ui.xml"], capture_output=True, text=True).stdout
    nodes = {}
    for m in re.finditer(r'resource-id="(?:' + re.escape(PKG) + r':id/)?([^"]+)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
        tag, x1, y1, x2, y2 = m.group(1), *map(int, m.groups()[1:])
        nodes.setdefault(tag, ((x1 + x2) // 2, (y1 + y2) // 2))
    return nodes

def foreground_ok():
    """Taps must never land in another app the phone's owner is using."""
    out = subprocess.run(ADB + ["shell", "dumpsys", "activity", "activities"], capture_output=True, text=True).stdout
    focus = next((l for l in out.splitlines() if "mResumedActivity" in l or "topResumedActivity" in l), "")
    return PKG in focus

def main():
    cmd, *args = sys.argv[1:] or ["tags"]
    if cmd in ("tap", "xy", "key") and not foreground_ok():
        sys.exit("refusing to tap: Venus Local isn't in the foreground")
    nodes = dump() if cmd in ("tags", "tap", "has") else {}
    if cmd == "tags":
        for tag, (x, y) in nodes.items(): print(f"{tag}\t{x},{y}")
    elif cmd == "tap":
        if args[0] not in nodes: sys.exit(f"not on screen: {args[0]}")
        x, y = nodes[args[0]]
        subprocess.run(ADB + ["shell", "input", "tap", str(x), str(y)])
    elif cmd == "xy":
        subprocess.run(ADB + ["shell", "input", "tap", args[0], args[1]])
    elif cmd == "key":
        subprocess.run(ADB + ["shell", "input", "keyevent", args[0]])
    elif cmd == "fg":
        sys.exit(0 if foreground_ok() else 1)
    elif cmd == "has":
        sys.exit(0 if args[0] in nodes else 1)

if __name__ == "__main__":
    main()
