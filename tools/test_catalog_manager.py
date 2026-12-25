#!/usr/bin/env python3
"""Static regression checks for the landscape catalogs and in-app mod manager."""
from pathlib import Path
import ast

ROOT = Path(__file__).resolve().parent


def read(name: str) -> str:
    return (ROOT / name).read_text(encoding="utf-8")


def main() -> None:
    menu = read("CarlMenuActivity.java")
    catalog = read("CarlCatalogActivity.java")
    folder_patch = read("patch_folder_menu.py")

    assert 'setRequestedOrientation' not in menu or "landscape launcher UI v3" in menu
    assert "PAGE_DOWNLOADS" in menu and "PAGE_MODS" in menu
    assert 'intent.putExtra("mode", "versions")' in menu
    assert 'intent.putExtra("mode", "mods")' in menu
    assert "CarlCatalogActivity.class" in menu
    assert "loadBackgroundBitmap()" in menu
    assert "carlbootstrap-background.jpg" in menu

    assert "https://www.vsversions.com/" in catalog
    assert "https://mods.vintagestory.at/list/mod" in catalog
    assert "DownloadListener" in catalog
    assert "DownloadManager" in catalog
    assert "promptInstallMod" in catalog
    assert "downloadOfficialZip" in catalog
    assert "containsModInfo" in catalog
    assert "modinfo.json" in catalog
    assert "MODE_INSTALLED" not in catalog
    assert "showInstalledMods" in catalog
    assert "confirmRemove" in catalog
    assert "CarlInstances.dataHome(this)" in catalog
    assert "setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)" in catalog
    assert "MIXED_CONTENT_NEVER_ALLOW" in catalog
    assert "MAX_MOD_BYTES" in catalog

    assert 'android:screenOrientation="landscape"' in folder_patch
    assert 'Reference" / "10.jpg' in folder_patch
    assert "CarlCatalogActivity.java" in folder_patch
    assert "carlbootstrap-background.jpg" in folder_patch
    assert "android.permission.INTERNET" in folder_patch

    for name in ("patch_folder_menu.py", "patch_settings.py",
                 "patch_performance.py", "patch_smart_performance.py"):
        ast.parse(read(name), filename=name)

    print("PASS: landscape launcher, Reference 10, VSVersions downloads and official Mod DB install/remove")


if __name__ == "__main__":
    main()
