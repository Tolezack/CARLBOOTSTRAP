#!/usr/bin/env python3
"""Add a SAF folder/file importer as CARLBOOTSTRAP's main Android menu.

Source from Temder/dnbootstrap is downloaded by the GitHub workflow; this patch
contains only original code. Does not embed the commercial game or upstream code.
"""
from pathlib import Path
import argparse, re

AUTHORITY = 'org.carlbootstrap.arm64test.documents'


def patch(root: Path) -> None:
    java = root / 'app/src/main/java/git/artdeell/dnbootstrap/CarlMenuActivity.java'
    manifest = root / 'app/src/main/AndroidManifest.xml'
    strings = root / 'app/src/main/res/values/strings.xml'
    for p in (manifest, strings):
        if not p.is_file():
            raise RuntimeError(f'Missing upstream file: {p}')

    xml = manifest.read_text('utf-8')
    if 'android:name=".io.FolderProvider"' not in xml:
        raise RuntimeError('Upstream DocumentsProvider was removed; cannot patch safely')
    if '<activity android:name=".AssetsCheckActivity"' not in xml:
        raise RuntimeError('Upstream AssetsCheckActivity was removed; cannot patch safely')
    # Only remove the launcher intent-filter, KEEP any VIEW deep-link filter installed
    # by the earlier prepare_upstream.py patch.
    rx = re.compile(r'<intent-filter>\s*<action android:name="android.intent.action.MAIN"\s*/>\s*<category android:name="android.intent.category.LAUNCHER"\s*/>\s*</intent-filter>')
    xml, n = rx.subn('', xml, count=1)
    if n != 1:
        raise RuntimeError('Expected exactly one upstream main launcher intent-filter')
    anchor = '        <activity android:name=".ManageDataActivity" android:exported="true"/>'
    if xml.count(anchor) != 1:
        raise RuntimeError('Cannot find exact ManageDataActivity anchor in upstream manifest')
    entry = '''        <activity android:name=".CarlMenuActivity"
            android:label="CARLBOOTSTRAP" android:exported="true"
            android:screenOrientation="portrait">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>'''
    xml = xml.replace(anchor, entry + '\n' + anchor, 1)
    manifest.write_text(xml, 'utf-8')

    s = strings.read_text('utf-8')
    rx = re.compile(r'<string name="storageProviderAuthorities">[^<]*</string>')
    s, n = rx.subn('<string name="storageProviderAuthorities">' + AUTHORITY + '</string>', s, count=1)
    if n != 1:
        raise RuntimeError('Upstream SAF provider string missing')
    strings.write_text(s, 'utf-8')

    template = Path(__file__).with_name('CarlMenuActivity.java')
    if not template.is_file():
        raise RuntimeError(f'Patch source absent: {template}')
    java.parent.mkdir(parents=True, exist_ok=True)
    java.write_bytes(template.read_bytes())
    print('CARLBOOTSTRAP: launcher menu installed, SAF folder/file import into private vs ready')
    print('CARLBOOTSTRAP: SAF authority:', AUTHORITY)
    print('CARLBOOTSTRAP: existing assets and saves are NOT deleted by this patch')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('upstream', type=Path)
    args = parser.parse_args()
    patch(args.upstream.resolve())
