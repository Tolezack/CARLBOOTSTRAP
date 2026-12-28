#!/usr/bin/env python3
"""Install the landscape CARLBOOTSTRAP launcher, catalog screens, and Reference 10 background."""
from pathlib import Path
import argparse
import re
import shutil

AUTHORITY = "org.carlbootstrap.arm64test.documents"


def patch(root: Path) -> None:
    java = root / "app/src/main/java/git/artdeell/dnbootstrap/CarlMenuActivity.java"
    manifest = root / "app/src/main/AndroidManifest.xml"
    strings = root / "app/src/main/res/values/strings.xml"
    assets = root / "app/src/main/assets"
    for path in (manifest, strings):
        if not path.is_file():
            raise RuntimeError(f"Missing upstream file: {path}")

    xml = manifest.read_text("utf-8")
    if 'android:name=".io.FolderProvider"' not in xml:
        raise RuntimeError("Upstream DocumentsProvider was removed; cannot patch safely")
    if '<activity android:name=".AssetsCheckActivity"' not in xml:
        raise RuntimeError("Upstream AssetsCheckActivity was removed; cannot patch safely")

    # Only remove the original MAIN/LAUNCHER filter, preserving the game deep-link filter.
    launcher = re.compile(
        r"<intent-filter>\s*<action android:name=\"android.intent.action.MAIN\"\s*/>"
        r"\s*<category android:name=\"android.intent.category.LAUNCHER\"\s*/>"
        r"\s*</intent-filter>"
    )
    xml, removed = launcher.subn("", xml, count=1)
    if removed != 1:
        raise RuntimeError("Expected exactly one upstream main launcher intent-filter")

    anchor = '        <activity android:name=".ManageDataActivity" android:exported="true"/>'
    if xml.count(anchor) != 1:
        raise RuntimeError("Cannot find exact ManageDataActivity anchor in upstream manifest")

    activities = """        <activity android:name=".CarlMenuActivity"
            android:label="CARLBOOTSTRAP" android:exported="true"
            android:screenOrientation="landscape">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
        <activity android:name=".CarlCatalogActivity"
            android:label="Vintage Story Catalog" android:exported="false"
            android:screenOrientation="landscape" />
        <receiver android:name=".CarlUpdateInstallReceiver"
            android:enabled="true" android:exported="false" />"""
    xml = xml.replace(anchor, activities + "\n" + anchor, 1)

    # Keep the complete launcher flow and actual game surface in landscape.
    for activity_name in ("AssetsCheckActivity", "MainActivity"):
        activity_tag = re.compile(
            r'<activity\b(?=[^>]*android:name="[^"]*' + activity_name + r'")[^>]*>',
            re.DOTALL,
        )
        match = activity_tag.search(xml)
        if match is None and activity_name == "AssetsCheckActivity":
            raise RuntimeError("AssetsCheckActivity declaration disappeared")
        if match is not None and "android:screenOrientation=" not in match.group(0):
            tag = match.group(0)[:-1] + ' android:screenOrientation="landscape">'
            xml = xml[:match.start()] + tag + xml[match.end():]

    # The .NET installer already needs Internet; fail early if the upstream permission changed.
    if "android.permission.INTERNET" not in xml:
        manifest_open = re.search(r"<manifest\b[^>]*>", xml)
        if not manifest_open:
            raise RuntimeError("Cannot find manifest root to add INTERNET permission")
        xml = (xml[:manifest_open.end()] + '\n    <uses-permission android:name="android.permission.INTERNET" />'
               + xml[manifest_open.end():])
    # PackageInstaller is used for in-place APK updates; Android still requires user approval.
    if "android.permission.REQUEST_INSTALL_PACKAGES" not in xml:
        manifest_open = re.search(r"<manifest\b[^>]*>", xml)
        if not manifest_open:
            raise RuntimeError("Cannot find manifest root to add REQUEST_INSTALL_PACKAGES")
        xml = (xml[:manifest_open.end()] +
               '\n    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />'
               + xml[manifest_open.end():])
    manifest.write_text(xml, "utf-8")

    text = strings.read_text("utf-8")
    provider = re.compile(r'<string name="storageProviderAuthorities">[^<]*</string>')
    text, replaced = provider.subn(
        f'<string name="storageProviderAuthorities">{AUTHORITY}</string>', text, count=1)
    if replaced != 1:
        raise RuntimeError("Upstream SAF provider string missing")
    strings.write_text(text, "utf-8")

    templates = Path(__file__).resolve().parent
    menu_template = templates / "CarlMenuActivity.java"
    catalog_template = templates / "CarlCatalogActivity.java"
    transfer_template = templates / "CarlTransferState.java"
    profile_template = templates / "CarlPlayerProfile.java"
    model_template = templates / "CarlPlayerModelView.java"
    diagnostics_template = templates / "CarlDiagnostics.java"
    github_uploader_template = templates / "CarlGitHubLogUploader.java"
    update_manager_template = templates / "CarlUpdateManager.java"
    update_receiver_template = templates / "CarlUpdateInstallReceiver.java"
    json5_template = templates / "CarlJson5.java"
    native_shadows_template = templates / "CarlNativeShadows.java"
    mod_config_editor_template = templates / "CarlModConfigEditor.java"
    rust_analyzer_template = templates / "CarlRustAnalyzer.java"
    background_template = templates.parent / "Reference" / "10.jpg"
    shadow_mod_source = templates.parent / "mods" / "CarlShadows"
    for item in (menu_template, catalog_template, transfer_template, profile_template,
                 model_template, diagnostics_template, github_uploader_template,
                 update_manager_template, update_receiver_template, json5_template,
                 native_shadows_template, mod_config_editor_template, rust_analyzer_template,
                 background_template, shadow_mod_source / "modinfo.json",
                 shadow_mod_source / "src" / "CarlShadowsModSystem.cs"):
        if not item.is_file():
            raise RuntimeError(f"Required CARLBOOTSTRAP asset/source missing: {item}")

    java.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(menu_template, java)
    shutil.copy2(catalog_template, java.parent / "CarlCatalogActivity.java")
    shutil.copy2(transfer_template, java.parent / "CarlTransferState.java")
    shutil.copy2(profile_template, java.parent / "CarlPlayerProfile.java")
    shutil.copy2(model_template, java.parent / "CarlPlayerModelView.java")
    shutil.copy2(diagnostics_template, java.parent / "CarlDiagnostics.java")
    shutil.copy2(github_uploader_template, java.parent / "CarlGitHubLogUploader.java")
    shutil.copy2(update_manager_template, java.parent / "CarlUpdateManager.java")
    shutil.copy2(update_receiver_template, java.parent / "CarlUpdateInstallReceiver.java")
    shutil.copy2(json5_template, java.parent / "CarlJson5.java")
    shutil.copy2(native_shadows_template, java.parent / "CarlNativeShadows.java")
    shutil.copy2(mod_config_editor_template, java.parent / "CarlModConfigEditor.java")
    shutil.copy2(rust_analyzer_template, java.parent / "CarlRustAnalyzer.java")
    assets.mkdir(parents=True, exist_ok=True)
    shutil.copy2(background_template, assets / "carlbootstrap-background.jpg")

    # Bundle the source folder as ordinary APK assets. The in-app Mods screen
    # copies these files into the active instance; no ZIP download/import is used.
    shadow_asset_destination = assets / "carlbootstrap-mods" / "CarlShadows"
    if shadow_asset_destination.exists():
        shutil.rmtree(shadow_asset_destination)
    shutil.copytree(shadow_mod_source, shadow_asset_destination)

    print("CARLBOOTSTRAP: landscape launcher + external versions and official Mod DB screens installed")
    print("CARLBOOTSTRAP: CARL Shadows source packaged for one-tap local folder installation")
    print("CARLBOOTSTRAP: Rust asset analyzer bridge installed for Rust-profile instances")
    print("CARLBOOTSTRAP: Reference/10.jpg copied as app asset carlbootstrap-background.jpg")
    print("CARLBOOTSTRAP: Mods ZIPs install into the active instance's user Mods folder")
    print("CARLBOOTSTRAP: existing game files and saves are NOT deleted by this patch")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("upstream", type=Path)
    args = parser.parse_args()
    patch(args.upstream.resolve())
