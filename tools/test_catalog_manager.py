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
    assert 'String[] labels = {"Início", "Instalações", "Arquivos", "Versões", "Mods", "Ajustes"};' in menu
    assert 'openCatalog("versions")' in menu
    assert 'openCatalog("mods")' in menu
    assert 'intent.putExtra("mode", mode)' in menu
    assert "CarlCatalogActivity.class" in menu
    assert "loadBackgroundBitmap()" in menu
    assert "carlbootstrap-background.jpg" in menu

    assert "https://www.vsversions.com/" in catalog
    assert "https://mods.vintagestory.at/list/mod" in catalog
    assert "DownloadListener" in catalog
    assert "ProgressBar" in catalog
    assert "postTransferProgress" in catalog
    assert "Baixando mod:" in catalog
    assert "Baixando versão:" in catalog
    assert "finishTransfer" in catalog
    assert "CarlTransferState.update(message, current, total)" in catalog
    assert "CarlTransferState.finish()" in catalog
    assert "hideSystemBars()" in catalog
    assert "SYSTEM_UI_FLAG_FULLSCREEN" in catalog
    assert "downloads Linux são instalados diretamente na instância ativa" in catalog
    assert "downloadAndInstallVersion" in catalog
    assert "promptInstallVersion" in catalog
    assert "extractVersionArchive" in catalog
    assert "MAX_VERSION_UNPACKED_BYTES" in catalog
    assert "vs_client_linux-" in catalog
    assert "CarlInstances.gameDir(this)" in catalog
    assert "IOUtil.markComponentInstalled(root)" in catalog
    assert "DownloadManager" not in catalog
    assert "setDestinationInExternalPublicDir" not in catalog
    assert 'getStringExtra("tab")' in catalog
    assert 'new File(CarlInstances.dataHome(this), ".config/VintagestoryData/Mods")' in catalog
    assert "promptInstallMod" in catalog
    assert "downloadOfficialZip" in catalog
    assert "containsModInfo" in catalog
    assert "return !readModId(zipPath).isEmpty();" in catalog
    assert "MODINFO INVÁLIDO - REMOVER" in catalog
    assert "modinfo.json" in catalog
    assert "showInstalledMods" in catalog
    assert "addModConfigButton" in catalog
    assert "CarlModConfigEditor.findConfigs" in catalog
    assert "CarlModConfigEditor.show" in catalog
    assert "readModId(File source)" in catalog
    assert "file.isDirectory()" in catalog
    assert "confirmRemove" in catalog
    assert "addCarlShadowsLocalOption" in catalog
    assert "confirmInstallCarlShadows" in catalog
    assert "installCarlShadowsLocally" in catalog
    assert "copyShadowAssetsRecursively" in catalog
    assert 'new File(modsFolder(), "CarlShadows")' in catalog
    assert 'carlbootstrap-mods/CarlShadows' in catalog
    assert ".carlbootstrap-managed" in catalog
    assert "deleteModTree" in catalog
    assert "CarlInstances.dataHome(this)" in catalog
    assert "setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)" in catalog
    assert "MIXED_CONTENT_NEVER_ALLOW" in catalog
    assert "MAX_MOD_BYTES" in catalog
    assert "protected void onDestroy()" in catalog
    assert "browser.destroy()" in catalog
    assert 'getStringExtra("mode")' in catalog
    assert "isVersionsDownloadHost(host)" in catalog
    assert "cdn.vintagestory.at" in catalog
    assert "account.vintagestory.at" in catalog

    assert 'android:screenOrientation="landscape"' in folder_patch
    assert 'Reference" / "10.jpg' in folder_patch
    assert "CarlCatalogActivity.java" in folder_patch
    assert "CarlTransferState.java" in folder_patch
    assert "CarlPlayerProfile.java" in folder_patch
    assert 'templates.parent / "mods" / "CarlShadows"' in folder_patch
    assert 'assets / "carlbootstrap-mods" / "CarlShadows"' in folder_patch
    assert "shutil.copytree(shadow_mod_source, shadow_asset_destination)" in folder_patch
    assert "carlbootstrap-background.jpg" in folder_patch
    assert "android.permission.INTERNET" in folder_patch
    assert 'for activity_name in ("AssetsCheckActivity", "MainActivity")' in folder_patch

    for name in ("patch_folder_menu.py", "patch_settings.py",
                 "patch_performance.py", "patch_smart_performance.py"):
        ast.parse(read(name), filename=name)

    print("PASS: landscape launcher, Reference 10, VSVersions downloads and official Mod DB install/remove")


if __name__ == "__main__":
    main()
