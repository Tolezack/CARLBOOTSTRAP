#!/usr/bin/env python3
"""Patch CARLBOOTSTRAP upstream to disable only unsupported .NET 10 LOH GC setter."""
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
    # restricted to .NET 10 installations: .NET 8 behavior remains unchanged.
    anchor = '        int carlExitCode = MainActivity.runDotnet(selectedRuntime.getAbsolutePath(),'
    if text.count(anchor) != 1:
        raise RuntimeError('Could not uniquely locate native game launch in DotnetStarter.java')
    update = '''        // Work around Vintage Story 1.22.x calls to an unsupported Android
        // .NET GC compact-once setter. Original game assembly is backed up.
        if (selectedRuntime.getName().contains("runtime10")) {
            try {
                CarlWorldCompat.patchGameAssemblies(trueVsDir);
            } catch (java.io.IOException e) {
                throw new IOException("Vintage Story Android GC workaround failed: " + e.getMessage(), e);
            }
        }
''' + anchor
    starter.write_text(text.replace(anchor, update, 1), encoding='utf8')
    print('CARLBOOTSTRAP: world loader .NET 10 GC setter compatibility patch applied')

if __name__ == '__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('upstream',type=Path)
    patch(parser.parse_args().upstream.resolve())
