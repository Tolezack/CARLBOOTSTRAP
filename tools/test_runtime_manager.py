#!/usr/bin/env python3
"""Regression checks for automatic, version-aware .NET runtime installation."""
from pathlib import Path
import ast

ROOT = Path(__file__).resolve().parent

def read(name):
    return (ROOT / name).read_text(encoding="utf-8")

def main():
    support = read("CarlRuntimeSupport.java")
    installer = read("CarlRuntimeInstaller.java")
    settings = read("patch_settings.py")
    menu = read("CarlMenuActivity.java")
    versioning = read("prepare_upstream.py")
    instance_patch = read("patch_instance_install_fix.py")
    native_patch = read("patch_dotnet10_crash.py")
    settings_ui = read("CarlSettingsActivity.java")
    skia_patch = read("patch_skiasharp119.py")

    assert 'Vintagestory.runtimeconfig.json' in support
    assert 'Microsoft.NETCore.App' in support
    assert 'options.optString("rollForward", "Minor")' in support
    assert 'framework.optString("rollForward"' in support
    assert 'major == 8 ? "dotnet-runtime" : "dotnet-runtime" + major' in support
    assert 'libhostfxr.so' in support and 'libhostpolicy.so' in support
    assert 'libcoreclr.so' in support and 'isArm64' in support

    assert 'linux-bionic-arm64' in installer
    assert 'release-metadata/' in installer
    assert 'SHA-512' in installer
    assert 'downloadAndVerify(asset, archive)' in installer
    assert installer.index('downloadAndVerify(asset, archive)') < installer.index('extractRuntime(archive, staging)')
    assert '".carl-dotnet-" + requirement.channel()' in installer
    assert 'backup.renameTo(target)' in installer
    assert 'MAX_EXTRACTED_BYTES' in installer and 'MAX_ENTRIES' in installer
    assert 'entry.isSymbolicLink' not in installer
    assert 'getContentLengthLong' not in installer

    assert 'CarlRuntimeInstaller.java' in settings
    assert 'version_code = 1000 + build_number' in versioning
    assert 'version_name = f"2.0.{build_number}"' in versioning
    assert 'versionName "{version_name}"' in versioning
    compatibility = read("../NOTAS_DE_COMPATIBILIDADE.txt")
    readme = read("../README.md")
    assert "Android usa libc Bionic" in readme
    assert "consulta a Microsoft para o pacote Bionic" not in compatibility
    assert 'CarlRuntimeInstaller.ensureRuntime' in menu
    assert 'CarlRuntimeSupport.requiredMajor' in instance_patch
    assert 'CarlRuntimeSupport.hasRequiredLibraries' in instance_patch
    assert 'importLocalRuntime' in installer
    assert 'Importar runtime .NET 10 ARM64 Android (.tgz) — experimental' in settings_ui
    assert 'MAX_EXTRACTED = 1500L * 1024L * 1024L' in settings_ui
    assert 'private void extractRuntime10(Uri uri)' in settings_ui
    assert 'CarlInstances.gameDir(this)' in instance_patch
    assert 'carl_runtime_major(dotnetRoot) < 10' in native_patch
    assert native_patch.count('static int carl_runtime_major(') == 1
    assert 'hostfxr_initialize_for_dotnet_command_line' in native_patch
    assert 'hostfxr_run_app' in native_patch and 'hostfxr_close' in native_patch
    assert 'selectedRuntime.getName().contains("runtime10")' in skia_patch
    assert 'releases.json' in installer and 'linux-bionic-arm64' in installer
    assert 'version.contains("-") || version.contains("+")' in installer

    for name in (
        "patch_settings.py",
        "patch_instance_install_fix.py",
        "patch_dotnet10_crash.py",
        "patch_skiasharp119.py",
        "patch_android_gc_world.py",
    ):
        ast.parse(read(name), filename=name)

    print("PASS: runtime detection, Bionic source, hash verification, safe staging, "
          "native dispatch and patch scripts")

if __name__ == "__main__":
    main()
