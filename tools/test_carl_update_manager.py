#!/usr/bin/env python3
"""Regression checks for the private-branch CARLBOOTSTRAP self-updater."""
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
        'UPDATE_BRANCH = "updates"', "/contents/update.json?ref=",
        "CARLBOOTSTRAP-ARM64-piloto.apk", "apkSize", "versionCode",
        "application/vnd.github.raw+json", "MessageDigest", "release.sha256",
        "getPackageArchiveInfo", "sameSigningCertificates", "getLongVersionCode",
        "PackageInstaller", "USER_ACTION_REQUIRED", "canRequestPackageInstalls",
        "ACTION_MANAGE_UNKNOWN_APP_SOURCES", "CarlUpdateInstallReceiver",
    ):
        assert token in updater, f"missing updater feature: {token}"

    assert "/actions/artifacts" not in updater
    assert "ZipInputStream" not in updater

    # PackageInstaller must have no openWrite stream when commit() is called.
    install_start = updater.index("private static void beginInstall")
    helper_start = updater.index("private static void copyApkIntoSession")
    install_body = updater[install_start:helper_start]
    helper_body = updater[helper_start:updater.index("static void onInstallStatus", helper_start)]
    assert "copyApkIntoSession(session, apk);" in install_body
    assert install_body.index("copyApkIntoSession(session, apk);") < install_body.index("session.commit(")
    assert "session.openWrite(" in helper_body and "session.fsync(output);" in helper_body
    assert "try (FileInputStream input" in helper_body and "OutputStream output" in helper_body
    assert "installer.abandonSession(sessionId)" in install_body
    assert "CarlUpdateManager.checkForUpdates(CarlMenuActivity.this)" in menu
    assert "CarlUpdateManager.resumePendingInstall(this)" in menu
    assert "CarlUpdateManager.onInstallStatus(context, intent)" in receiver
    assert "tokenForUpdateChecks" in uploader
    assert "return readToken(context.getApplicationContext())" in uploader
    assert "TOKEN_CIPHER" in uploader
    assert "Contents: Read and write" in menu
    assert "github_pat_" not in updater, "never embed a personal access token in the APK"

    assert "CarlUpdateManager.java" in patcher
    assert "CarlUpdateInstallReceiver.java" in patcher
    assert "android.permission.REQUEST_INSTALL_PACKAGES" in patcher
    assert 'android:name=".CarlUpdateInstallReceiver"' in patcher
    assert 'android:exported="false"' in patcher

    assert "Publish private launcher update branch" in workflow
    assert "result/update.json" in workflow
    assert "hashlib.sha256(apk_bytes).hexdigest()" in workflow
    assert 'git checkout --orphan updates' in workflow
    assert "git push --force origin HEAD:refs/heads/updates" in workflow
    assert "GH_TOKEN: ${{ github.token }}" in workflow
    assert "actions/upload-artifact" not in workflow
    assert "createRelease" not in workflow
    assert "preserva os dados" in notes
    assert "UPDATE_NOTES.md" in workflow

    ast.parse(patcher, filename="patch_folder_menu.py")
    json.loads('{"name":"CARLBOOTSTRAP self-update test","ok":true}')
    print("PASS: private updates branch, version manifest, raw APK integrity/signature checks, Android installer and manifest integration")


if __name__ == "__main__":
    main()
