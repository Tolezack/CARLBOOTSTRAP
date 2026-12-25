#!/usr/bin/env python3
# Personal test: configure upstream dnbootstrap (no upstream source is redistributed).
import argparse
import os
import pathlib
import re
import shutil
import sys

PRODUCT = "CARLBOOTSTRAP"
PACKAGE = "org.carlbootstrap.arm64test"  # separate install; protects Godot user data


def replace_once(path: pathlib.Path, old: str, new: str) -> None:
    content = path.read_text(encoding="utf-8")
    count = content.count(old)
    if count != 1:
        raise RuntimeError(f"{path}: expected ONE occurrence of {old!r}, found {count}. Upstream changed; inspect before patching.")
    path.write_text(content.replace(old, new, 1), encoding="utf-8")


def main(root: pathlib.Path) -> None:
    gradle = root / "app/build.gradle"
    strings = root / "app/src/main/res/values/strings.xml"
    manifest = root / "app/src/main/AndroidManifest.xml"
    native = root / "app/src/main/cpp/dnbootstrap.c"
    for f in (gradle, strings, manifest, native):
        if not f.is_file():
            raise RuntimeError(f"Upstream structure changed: missing {f}")

    replace_once(gradle, 'applicationId "git.artdeell.dnbootstrap"', f'applicationId "{PACKAGE}"')
    # Android only accepts an in-place update when applicationId and signing
    # certificate stay the same AND versionCode increases. Use the workflow's
    # monotonic run number so every Actions build can update the installed pilot.
    try:
        build_number = int(os.environ.get("GITHUB_RUN_NUMBER", "1"))
    except ValueError as exc:
        raise RuntimeError("GITHUB_RUN_NUMBER must be a positive integer") from exc
    if build_number < 1 or build_number > 2_000_000_000:
        raise RuntimeError(f"Invalid Android build number: {build_number}")
    version_code = 1000 + build_number
    version_name = f"2.0.{build_number}"
    replace_once(
        gradle,
        """        versionCode 1
        versionName "1.0"
""",
        f"""        versionCode {version_code}
        versionName "{version_name}"
""",
    )
    replace_once(strings, '<string name="app_name">dnbootstrap</string>',
                 f'<string name="app_name">{PRODUCT}</string>')

    # Preserve the real Java package (and JNI symbol names) as-is. Only Android applicationId changes.
    # An optional deep link allows the existing Godot launcher to open this pilot app.
    marker = '        <activity android:name=".AssetsCheckActivity" android:exported="true">'
    insert = '''        <activity android:name=".AssetsCheckActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.VIEW" />
                <category android:name="android.intent.category.DEFAULT" />
                <category android:name="android.intent.category.BROWSABLE" />
                <data android:scheme="carlbootstrap-arm64" android:host="launch" />
            </intent-filter>'''
    replace_once(manifest, marker, insert)

    # Upstream's logger otherwise writes to a fixed path under another app's package.
    replace_once(native, '/data/data/git.artdeell.dnbootstrap/log.txt',
                 f'/data/data/{PACKAGE}/log.txt')

    # Prevent a known null dereference if an incompatible/missing hostfxr is found.
    replace_once(native,
                 '    void* hostfxr_ptr = dlopen(path_buf, RTLD_NOW);',
                 '''    if (result != 0) {
        LOGE("hostfxr missing; abort startup rc=%u", result);
        return;
    }
    void* hostfxr_ptr = dlopen(path_buf, RTLD_NOW);
    if (hostfxr_ptr == NULL) {
        LOGE("hostfxr dlopen failed: %s", dlerror());
        return;
    }''')
    replace_once(native,
                 '    const char* argv[] = { hostPath, "Vintagestory.dll" };',
                 '''    if (main_startupinfo_fn == NULL) {
        LOGE("hostfxr_main_startupinfo unavailable");
        return;
    }
    const char* argv[] = { hostPath, "Vintagestory.dll" };''')

    # Crucial! This is a .NET-for-Android launcher, NOT Box64 or a Linux x64 runtime.
    assets = root / 'app/src/main/assets'
    for name in ('dotnet-runtime.tgz', 'fontconfig.tgz'):
        f = assets / name
        if not f.is_file() or f.stat().st_size < 1024:
            raise RuntimeError(f"Missing {f}; no functional ARM64 runtime can be built. Do NOT substitute Linux x64 packages.")

    host = root / 'app/src/main/cpp/nethost/libnethost.so'
    if not host.is_file():
        raise RuntimeError("No libnethost.so from upstream; cannot build native .NET host")
    gl = root / 'app/src/main/cpp/glfw34/CMakeLists.txt'
    if not gl.is_file():
        raise RuntimeError("GLFW submodule absent: clone with --recurse-submodules")
    print('CARLBOOTSTRAP ARM64 pilot patched; original Godot app unchanged.')
    print('Note: the upstream repo did not expose an explicit LICENSE at review time. Private testing only until rights clarified.')

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('upstream_dir', type=pathlib.Path)
    args = parser.parse_args()
    main(args.upstream_dir.resolve())
