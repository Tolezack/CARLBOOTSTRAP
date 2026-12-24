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
    instance_patch = read("patch_instance_install_fix.py")
    native_patch = read("patch_dotnet10_crash.py")
    settings_ui = read("CarlSettingsActivity.java")

    assert 'Vintagestory.runtimeconfig.json' in support
    assert 'Microsoft.NETCore.App' in support
    assert 'dotnet-runtime" : "dotnet-runtime" + major' in support
    assert 'libhostfxr.so' in support and 'libhostpolicy.so' in support
    assert 'libcoreclr.so' in support and 'isArm64' in support

    assert 'linux-bionic-arm64' in installer
    assert 'release-metadata/' in installer
    assert 'SHA-512' in installer
    assert 'downloadAndVerify(asset, archive)' in installer
    assert installer.index('downloadAndVerify(asset, archive)') < installer.index('extractRuntime(archive, staging)')
    assert 'dotnet-runtime-" + requirement.channel()' in installer
    assert 'backup.renameTo(target)' in installer
    assert 'MAX_EXTRACTED_BYTES' in installer and 'MAX_ENTRIES' in installer
    assert 'entry.isSymbolicLink' not in installer

    assert 'CarlRuntimeInstaller.java' in settings
    assert 'versionName "2.0.0"' in settings
    assert 'CarlRuntimeInstaller.ensureRuntime' in settings
    assert 'CarlRuntimeInstaller.ensureRuntime' in instance_patch
    assert 'carl_runtime_major(dotnetRoot) < 10' in native_patch
    assert 'CarlRuntimeSupport.requiredMajor(trueVsDir) >= 10' in settings_ui
    assert 'Importar runtime .NET 10' not in settings_ui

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
