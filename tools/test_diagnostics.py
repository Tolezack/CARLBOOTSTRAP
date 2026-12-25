#!/usr/bin/env python3
"""Static regression checks for opt-in crash and shader diagnostics."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def read(name):
    return (ROOT / name).read_text(encoding="utf-8")


def main():
    diagnostics = read("CarlDiagnostics.java")
    menu = read("CarlMenuActivity.java")
    folder = read("patch_folder_menu.py")

    for token in (
        '"carl_debug"', '"enabled"', "collectPrevious", "latest-debug-report.txt",
        "client-main.log", "client-main.txt", "client-crash.log", "log.txt",
        "logcat", "shader", "glsl", "water", "compile", "link error",
        "FileOutputStream", ".last-collected", "latestFile",
        "context.getApplicationInfo().dataDir",
    ):
        assert token in diagnostics, f"Missing diagnostic feature: {token}"

    assert "CarlDiagnostics.collectPrevious(this)" in menu
    assert "showDebugReportDialog()" in menu
    assert "CarlDiagnostics.enabled(this)" in menu
    assert "CarlDiagnostics.setEnabled(this, next)" in menu
    assert "ClipboardManager" in menu
    assert "Intent.ACTION_SEND" in menu
    assert "EXTRA_TEXT" in menu
    assert "CarlDiagnostics.java" in folder

    # Reports stay local and are shared only after the user presses Share.
    assert "https://" not in diagnostics
    assert "upload" not in diagnostics.lower()
    print("PASS: opt-in crash/shader TXT capture, copy/share, and no automatic upload")


if __name__ == "__main__":
    main()
