#!/usr/bin/env python3
"""Validate the local CachyOS build helper without running an Android build."""
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "build-local.sh"

def main() -> None:
    if not SCRIPT.is_file():
        raise SystemExit("build-local.sh is missing")
    checked = subprocess.run(
        ["bash", "-n", str(SCRIPT)],
        text=True,
        capture_output=True,
        check=False,
    )
    if checked.returncode != 0:
        raise SystemExit(checked.stderr or "bash -n failed")

    source = SCRIPT.read_text(encoding="utf-8")
    required = (
        "CARLBOOTSTRAP-local-build",
        "ndk;27.2.12479018",
        "ndk;28.2.13676358",
        "patch_ltw_shader_capture.py",
        ":ltw:assembleRelease",
        ":app:assembleDebug",
        "verify_gc_world_apk.py",
        "CARLBOOTSTRAP-ARM64-piloto.apk",
        "SHA256SUMS.txt",
    )
    missing = [item for item in required if item not in source]
    if missing:
        raise SystemExit("Missing local build stage(s): " + ", ".join(missing))
    print("PASS: local CachyOS build script syntax and required stages")

if __name__ == "__main__":
    main()
