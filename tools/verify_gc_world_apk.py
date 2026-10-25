#!/usr/bin/env python3
"""Fail the GitHub Actions job if the .NET10 world workaround was omitted."""
from pathlib import Path
import sys
import zipfile

apk = Path(sys.argv[1])
with zipfile.ZipFile(apk) as f:
    names = [name for name in f.namelist() if name.startswith('classes') and name.endswith('.dex')]
    blobs = [f.read(name) for name in names]
if not names:
    raise SystemExit('CARLBOOTSTRAP: APK has no classes.dex')
for marker in (b'CarlWorldCompat', b'WORLD-COMPAT v2'):
    if not any(marker in data for data in blobs):
        raise SystemExit('CARLBOOTSTRAP: world GC workaround missing from APK: ' + marker.decode())
print('CARLBOOTSTRAP: WORLD-COMPAT v2 verified in APK DEX')
