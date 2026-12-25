#!/usr/bin/env python3
"""Regression test for CARLBOOTSTRAP Android package/version update identity."""
import os
import sys
import tempfile
from pathlib import Path
from unittest.mock import patch

import prepare_upstream


def make_upstream(root: Path) -> None:
    (root / "app/src/main/res/values").mkdir(parents=True)
    (root / "app/src/main").mkdir(parents=True, exist_ok=True)
    (root / "app/src/main/cpp").mkdir(parents=True, exist_ok=True)
    (root / "app/src/main/cpp/nethost").mkdir(parents=True, exist_ok=True)
    (root / "app/src/main/cpp/glfw34").mkdir(parents=True, exist_ok=True)
    (root / "app/src/main/assets").mkdir(parents=True, exist_ok=True)

    (root / "app/build.gradle").write_text(
        'applicationId "git.artdeell.dnbootstrap"\\n'
        '        versionCode 1\\n'
        '        versionName "1.0"\\n',
        encoding="utf-8",
    )
    (root / "app/src/main/res/values/strings.xml").write_text(
        '<string name="app_name">dnbootstrap</string>', encoding="utf-8"
    )
    (root / "app/src/main/AndroidManifest.xml").write_text(
        '        <activity android:name=".AssetsCheckActivity" android:exported="true">',
        encoding="utf-8",
    )
    (root / "app/src/main/cpp/dnbootstrap.c").write_text(
        '/data/data/git.artdeell.dnbootstrap/log.txt\\n'
        '    void* hostfxr_ptr = dlopen(path_buf, RTLD_NOW);\\n'
        '    const char* argv[] = { hostPath, "Vintagestory.dll" };',
        encoding="utf-8",
    )
    for name in ("dotnet-runtime.tgz", "fontconfig.tgz"):
        (root / "app/src/main/assets" / name).write_bytes(b"x" * 2048)
    (root / "app/src/main/cpp/nethost/libnethost.so").write_bytes(b"native")
    (root / "app/src/main/cpp/glfw34/CMakeLists.txt").write_text("cmake_minimum_required(VERSION 3.10)", encoding="utf-8")


def check_build_number(build_number: int) -> None:
    with tempfile.TemporaryDirectory(prefix="carlbootstrap-version-") as temp:
        root = Path(temp)
        make_upstream(root)
        with patch.dict(os.environ, {"GITHUB_RUN_NUMBER": str(build_number)}):
            prepare_upstream.main(root)

        gradle = (root / "app/build.gradle").read_text(encoding="utf-8")
        expected_application_id = 'applicationId "org.carlbootstrap.arm64test"'
        assert expected_application_id in gradle, "applicationId must remain stable for updates"
        assert f"versionCode {1000 + build_number}" in gradle, "versionCode must increase with build number"
        assert f'versionName "2.0.{build_number}"' in gradle, "versionName must identify this build"
        assert 'applicationId "git.artdeell.dnbootstrap"' not in gradle, "old upstream ID must not return"


def main() -> None:
    check_build_number(151)
    check_build_number(152)
    print("CARLBOOTSTRAP Android version/update identity test: PASS")


if __name__ == "__main__":
    main()
