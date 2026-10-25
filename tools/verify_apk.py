#!/usr/bin/env python3
"""Fail closed if build is missing native launch libraries or extracted-runtime archive."""
import sys, zipfile, pathlib
p=pathlib.Path(sys.argv[1])
with zipfile.ZipFile(p) as z:
    bad=z.testzip()
    if bad: raise RuntimeError(f'Corrupt APK member: {bad}')
    names=set(z.namelist())
    prefix='lib/arm64-v8a/'
    libs=sorted(n for n in names if n.startswith(prefix) and n.endswith('.so'))
    assets=sorted(n for n in names if n.startswith('assets/'))
    if prefix + 'libSkiaSharp.so' not in names:
        raise RuntimeError('Missing SkiaSharp Android ARM64 library in APK; 1.22.7 will crash')
    for expected in ('libdnbootstrap.so','libglfw.so'):
        if prefix+expected not in names:
            raise RuntimeError(f'Missing {expected}; no .NET ARM64 game engine in APK')
    for expected in ('assets/dotnet-runtime.tgz','assets/fontconfig.tgz'):
        if expected not in names: raise RuntimeError(f'Missing {expected} in APK')
    if not any('libnethost.so' in n for n in libs):
        print('Warning: nethost.so not found as packaged library; verify runtime dynamic linking')
    print('APK verified as ZIP; native libs:',libs)
    print('Runtime assets:',[x for x in assets if x.endswith('.tgz')])
    print('This DOES NOT prove the game can run on the Galaxy A16.')
