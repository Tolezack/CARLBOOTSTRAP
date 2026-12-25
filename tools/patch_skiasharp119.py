#!/usr/bin/env python3
"""Package an Android/Bionic ARM64 SkiaSharp 119 native asset for Vintage Story builds that use SkiaSharp 119.

Vintage Story 1.22.7's managed SkiaSharp wants native 119.x, while the
unmodified dnbootstrap APK supplies native 116.x. Download only the exact
Microsoft-published Android NuGet package (never the Linux native build).

This deliberately does not include commercial game files. 1.21.x uses a
separate older managed SkiaSharp and might require a version-specific loader.
"""
import argparse
import hashlib
import os
import xml.etree.ElementTree as ET
import io
import pathlib
import shutil
import struct
import urllib.request
import zipfile

VERSION = '3.119.1'
BASENAME = f'skiasharp.nativeassets.android.{VERSION}'
ROOT_URL = f'https://api.nuget.org/v3-flatcontainer/skiasharp.nativeassets.android/{VERSION}/{BASENAME}'


def get(url: str) -> bytes:
    req = urllib.request.Request(url, headers={'User-Agent': 'CARLBOOTSTRAP-GitHubActions/1.0'})
    with urllib.request.urlopen(req, timeout=80) as r:
        return r.read()


def package_bytes(local_file: pathlib.Path | None):
    # Official NuGet V3 PackageBaseAddress documents .nupkg and .nuspec,
    # NOT a .nupkg.sha512 URL. Requesting that nonexistent sidecar caused
    # an HTTP 404 in GitHub Actions before the Gradle build even started.
    contents = local_file.read_bytes() if local_file else get(ROOT_URL + '.nupkg')
    digest = hashlib.sha512(contents).hexdigest()
    # Optional external SHA512 pin (hex), useful for audited/reproducible builds.
    # A checksum computed from the same download is NOT an authenticity proof.
    expected = os.environ.get('CARL_SKIA119_SHA512', '').strip().lower()
    if expected and digest != expected:
        raise RuntimeError('NuGet package SHA512 mismatch against CARL_SKIA119_SHA512')
    print(f'NuGet package SHA512 (audit): {digest}')
    return contents


def check_package_identity(z: zipfile.ZipFile):
    names = [n for n in z.namelist() if n.lower().endswith('.nuspec')]
    if len(names) != 1:
        raise RuntimeError(f'Expected exactly one .nuspec manifest; found {names}')
    try:
        root = ET.fromstring(z.read(names[0]))
        metadata = next(e for e in root.iter() if e.tag.rsplit('}', 1)[-1] == 'metadata')
        values = {e.tag.rsplit('}', 1)[-1].lower(): (e.text or '').strip() for e in metadata}
    except (ET.ParseError, StopIteration) as ex:
        raise RuntimeError('Invalid NuGet package manifest') from ex
    package_id = values.get('id', '').lower()
    version = values.get('version', '')
    if package_id != 'skiasharp.nativeassets.android' or version != VERSION:
        raise RuntimeError(f'Wrong NuGet package: {package_id} {version}; expected SkiaSharp.NativeAssets.Android {VERSION}')


def elf_is_android_arm64(data: bytes) -> bool:
    # ELF64 little-endian AArch64 (e_machine = 183).
    if len(data) < 64 or data[:6] != b'\x7fELF\x02\x01':
        return False
    # ELF e_type == ET_DYN (shared library), e_machine == EM_AARCH64.
    return (struct.unpack_from('<H', data, 16)[0] == 3 and
            struct.unpack_from('<H', data, 18)[0] == 183)


def lib_from_package(pkg: bytes) -> bytes:
    candidates = []
    with zipfile.ZipFile(io.BytesIO(pkg)) as z:
        if z.testzip():
            raise RuntimeError('Corrupted SkiaSharp NuGet package')
        check_package_identity(z)
        for name in z.namelist():
            low = name.lower().replace('\\', '/')
            if low.endswith('/libskiasharp.so') and ("android-arm64" in low or "arm64-v8a" in low):
                candidates.append((name, z.read(name)))
            elif low.endswith('.aar'):
                # Some NuGet versions embed native Android libs inside an AAR.
                with zipfile.ZipFile(io.BytesIO(z.read(name))) as aar:
                    for entry in aar.namelist():
                        path = entry.lower().replace('\\', '/')
                        if path.endswith('/arm64-v8a/libskiasharp.so'):
                            candidates.append((name + '!' + entry, aar.read(entry)))
    if len(candidates) != 1:
        raise RuntimeError(f'Expected one Android ARM64 libSkiaSharp.so in NuGet {VERSION}; found {[name for name, _ in candidates]}')
    name, library = candidates[0]
    if len(library) < 100_000 or not elf_is_android_arm64(library):
        raise RuntimeError(f'{name}: not a valid Android ARM64 SkiaSharp ELF shared library')
    print(f'Using official SkiaSharp {VERSION} Android ARM64 binary: {name}, bytes={len(library)}')
    return library


def patch(upstream: pathlib.Path, nupkg: pathlib.Path | None):
    libpath = upstream / 'app/src/main/jniLibs/arm64-v8a/libSkiaSharp.so'
    starter = upstream / 'app/src/main/java/git/artdeell/dnbootstrap/DotnetStarter.java'
    if not starter.is_file():
        raise FileNotFoundError(f'Missing {starter}; .NET 10 hosting patch must run first')
    content = starter.read_text(encoding='utf8')
    anchor = '        int carlExitCode = MainActivity.runDotnet(selectedRuntime.getAbsolutePath(),'
    if content.count(anchor) != 1:
        raise RuntimeError('DotnetStarter host call not found exactly once; refusing risky patch')
    library = lib_from_package(package_bytes(nupkg))
    libpath.parent.mkdir(parents=True, exist_ok=True)
    libpath.write_bytes(library)
    print(f'Installed libSkiaSharp 119 to {libpath}')

    # Load the packaged library explicitly for .NET 10+, before CoreCLR enters
    # managed game code. If the .so cannot be loaded, show a clear diagnostic.
    replacement = '''        // Vintage Story 1.22.7 uses managed SkiaSharp 119.x.
        // Preload its matching Android ARM64 library before managed startup.
        if (CarlRuntimeSupport.requiredMajor(trueVsDir) >= 10) {
            try {
                System.loadLibrary("SkiaSharp");
                android.util.Log.i("CARLBOOTSTRAP",
                        "SkiaSharp 119 Android ARM64 loaded before modern .NET startup");
            } catch (UnsatisfiedLinkError err) {
                throw new IOException("SkiaSharp 119 Android ARM64 could not load: "
                        + err.getMessage(), err);
            }
        }
''' + anchor
    starter.write_text(content.replace(anchor, replacement, 1), encoding='utf8')
    print('Patched DotnetStarter to explicitly preload the SkiaSharp 119 APK library.')
    print('NOTE: Native 119 is only preloaded for game builds requiring .NET 10+; .NET 8/9 keep the bundled native library.')


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('upstream', type=pathlib.Path)
    ap.add_argument('--nupkg', type=pathlib.Path, help='Offline test: exact official .nupkg file')
    args = ap.parse_args()
    patch(args.upstream.resolve(), args.nupkg)
