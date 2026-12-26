#!/usr/bin/env python3
"""Static regression checks for opt-in crash and shader diagnostics."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def read(name):
    return (ROOT / name).read_text(encoding="utf-8")


def main():
    diagnostics = read("CarlDiagnostics.java")
    menu = read("CarlMenuActivity.java")
    safe_shader = read("CarlShaderSafe.java")
    folder = read("patch_folder_menu.py")

    for token in (
        '"carl_debug"', '"enabled"', "collectPrevious", "latest-debug-report.txt",
        "client-main.log", "client-main.txt", "client-crash.log", "log.txt",
        "logcat", "shader", "glsl", "water", "compile", "link error",
        "carl_host_trace.txt",
        "FileOutputStream", ".last-collected", "latestFile",
        "context.getApplicationInfo().dataDir",
        "importLog", "exportShareFile", "prepareOpenGlDebugForRun",
        "restoreOpenGlDebug", "setOpenGlDebugArmed", "client-debug.txt",
        "glDebugMode", "JSONObject", "5L * 1024 * 1024", "adreno", "mali", "gllinkprogram", "cloud",
        "Android GLES/ANGLE", "Skipped Vintage Story glDebugMode",
    ):
        assert token in diagnostics, f"Missing diagnostic feature: {token}"

    assert "CarlDiagnostics.collectPrevious(this)" in menu
    assert "showDebugReportDialog()" in menu
    assert "CarlDiagnostics.enabled(this)" in menu
    assert "CarlDiagnostics.setEnabled(this, next)" in menu
    assert "ClipboardManager" in menu
    assert "Intent.ACTION_SEND" in menu
    assert "EXTRA_TEXT" in menu
    assert "EXTRA_STREAM" in menu
    assert "DocumentsContract.buildDocumentUri" in menu
    assert "ClipData.newUri" in menu
    assert "COPIAR LOG COMPLETO" in menu
    assert "COMPARTILHAR LOG COMPLETO" in menu
    assert "IMPORTAR client-main.log / .txt" in menu
    assert "DEBUG OPENGL INTERNO: BLOQUEADO NO ANDROID" in menu
    assert "client-debug.log, client-main.log e logcat" in menu
    assert "doc.put(\"glDebugMode\", true)" not in diagnostics
    assert "CarlDiagnostics.restoreOpenGlDebug(this)" in menu
    assert "CarlDiagnostics.prepareOpenGlDebugForRun(this)" in read("patch_shader_guard.py")
    assert "CarlDiagnostics.java" in folder
    assert 'getBoolean("shader_safe_mode", false)' in safe_shader
    assert "CarlShaderPatcher.install(gameDir)" in safe_shader
    assert "CarlShaderPatcher.remove(gameDir)" in safe_shader
    assert "shadowMapQuality and ssaoQuality were not changed" in safe_shader
    assert "CarlDiagnostics.prepareOpenGlDebugForRun(this)" in read("patch_shader_guard.py")

    # Reports stay local and are shared only after the user presses Share.
    assert "https://" not in diagnostics
    assert "upload" not in diagnostics.lower()
    print("PASS: opt-in crash/shader TXT capture, copy/share, and no automatic upload")


if __name__ == "__main__":
    main()
