#!/usr/bin/env python3
"""Static regression checks for the authenticated CARLBOOTSTRAP self-updater."""
from pathlib import Path
import ast
import json

ROOT = Path(__file__).resolve().parent


def read(name: str) -> str:
    return (ROOT / name).read_text(encoding="utf-8")


def main() -> None:
    updater = read("CarlUpdateManager.java")
    receiver = read("CarlUpdateInstallReceiver.java")
    menu = read("CarlMenuActivity.java")
    uploader = read("CarlGitHubLogUploader.java")
    patcher = read("patch_folder_menu.py")
    workflow = (ROOT.parent / ".github" / "workflows" / "android-arm64.yml").read_text(encoding="utf-8")
    notes = (ROOT.parent / "UPDATE_NOTES.md").read_text(encoding="utf-8")

    for token in (
        "/actions/artifacts?per_page=100", "CARLBOOTSTRAP-UPDATE-", "size_in_bytes",
        "workflow_run", "/actions/runs/", "conclusion", "/contents/UPDATE_NOTES.md?ref=",
        "tokenForUpdateChecks", "/actions/artifacts/", "ZipInputStream",
        "readZipEntryLimited", "sha256File", "MessageDigest",
        "SHA-256 do APK não confere", "getPackageArchiveInfo", "sameSigningCertificates",
        "getLongVersionCode", "PackageInstaller", "USER_ACTION_REQUIRED",
        "canRequestPackageInstalls", "ACTION_MANAGE_UNKNOWN_APP_SOURCES",
        "CarlUpdateInstallReceiver",
    ):
        assert token in updater, f"missing updater feature: {token}"

    assert "CarlUpdateManager.checkForUpdates(CarlMenuActivity.this)" in menu
    assert "CarlUpdateManager.resumePendingInstall(this)" in menu
    assert "CarlUpdateManager.onInstallStatus(context, intent)" in receiver
    assert "tokenForUpdateChecks" in uploader
    assert "return readToken(context.getApplicationContext())" in uploader
    assert "TOKEN_CIPHER" in uploader
    assert "Actions: Read" in read("CarlMenuActivity.java")
    assert "github_pat_" not in updater, "never embed a personal access token in the APK"

    assert "CarlUpdateManager.java" in patcher
    assert "CarlUpdateInstallReceiver.java" in patcher
    assert "android.permission.REQUEST_INSTALL_PACKAGES" in patcher
    assert 'android:name=".CarlUpdateInstallReceiver"' in patcher
    assert "android:exported=\"false\"" in patcher

    assert "UPDATE_NOTES.md" in workflow
    assert "actions/upload-artifact@v4" in workflow
    assert "CARLBOOTSTRAP-UPDATE-" in workflow
    assert "sha256sum result/CARLBOOTSTRAP-ARM64-piloto.apk" in workflow
    assert "retention-days: 90" in workflow
    assert "actions/upload-artifact@v4" in workflow
    assert "APK-SHA256:" in updater
    assert "Contents: Read e Actions: Read" in updater
    assert "PackageInstaller" in updater
    assert "CARLBOOTSTRAP-ARM64-piloto.apk" in workflow
    assert "PackageInstaller" in notes
    assert "preserva os dados" in notes

    ast.parse(patcher, filename="patch_folder_menu.py")
    json.loads('{"name":"CARLBOOTSTRAP self-update test","ok":true}')
    print("PASS: private Actions artifact lookup, update notes, APK integrity/signature checks, Android installer and manifest integration")


if __name__ == "__main__":
    main()
