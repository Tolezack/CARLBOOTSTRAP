#!/usr/bin/env python3
"""Patch CARLBOOTSTRAP upstream to disable unsupported LOH GC setter on .NET 10+ game builds."""
from pathlib import Path
import argparse
import shutil


def patch(root: Path):
    src = root / 'app/src/main/java/git/artdeell/dnbootstrap'
    starter = src / 'DotnetStarter.java'
    if not starter.is_file():
        raise FileNotFoundError(starter)
    target = src / 'CarlWorldCompat.java'
    shutil.copy2(Path(__file__).with_name('CarlWorldCompat.java'), target)
    text = starter.read_text(encoding='utf8')
    if 'CarlWorldCompat.patchGameAssemblies(' in text:
        raise RuntimeError('CarlWorldCompat already patched into DotnetStarter; refusing duplicate injection')
    # Insert before native run, after the previous SkiaSharp patch. This is
    # restricted to .NET 10+ installations: .NET 8 behavior remains unchanged.
    anchor = '        int carlExitCode = MainActivity.runDotnet(selectedRuntime.getAbsolutePath(),'
    if text.count(anchor) != 1:
        raise RuntimeError('Could not uniquely locate native game launch in DotnetStarter.java')
    # Clear, unconditional marker proves this exact APK was built with the patch.
    update = '''        android.util.Log.i("CARLBOOTSTRAP",
                "WORLD-COMPAT v2 IN LAUNCHER: runtime=" + selectedRuntime.getName()
                + " game=" + trueVsDir.getAbsolutePath());
        if (selectedRuntime.getName().contains("runtime10")
                || CarlRuntimeSupport.requiredMajor(trueVsDir) >= 10) {
            try {
                int fixed = CarlWorldCompat.patchGameAssemblies(trueVsDir);
                android.util.Log.i("CARLBOOTSTRAP", "WORLD-COMPAT v2 PATCHED " + fixed);
            } catch (java.io.IOException e) {
                android.util.Log.e("CARLBOOTSTRAP", "WORLD-COMPAT v2 ERROR", e);
                throw new IOException("WORLD-COMPAT v2: " + e.getMessage(), e);
            }
        }
''' + anchor
    starter.write_text(text.replace(anchor, update, 1), encoding='utf8')
    print('CARLBOOTSTRAP: world loader modern .NET GC setter compatibility patch applied')

if __name__ == '__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('upstream',type=Path)
    patch(parser.parse_args().upstream.resolve())
