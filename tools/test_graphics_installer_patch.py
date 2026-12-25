#!/usr/bin/env python3
"""Regression test for graphics installer integration with the current settings UI."""
from pathlib import Path
from tempfile import TemporaryDirectory

from patch_graphics_installer import patch

TOOLS = Path(__file__).resolve().parent


def main() -> None:
    with TemporaryDirectory() as temp:
        root = Path(temp)
        package = root / "app/src/main/java/git/artdeell/dnbootstrap"
        package.mkdir(parents=True, exist_ok=True)
        settings = package / "CarlSettingsActivity.java"
        settings.write_text((TOOLS / "CarlSettingsActivity.java").read_text(encoding="utf-8"),
                            encoding="utf-8")

        manifest = root / "app/src/main/AndroidManifest.xml"
        manifest.parent.mkdir(parents=True, exist_ok=True)
        manifest.write_text("""<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <application>
        <activity android:name=".ManageDataActivity" android:exported="true"/>
    </application>
</manifest>
""", encoding="utf-8")

        patch(root)
        updated = settings.read_text(encoding="utf-8")
        assert 'CarlGraphicsPackages.display(CarlGraphicsPackages.requested(this))' in updated
        assert 'CarlGraphicsPackages.choose(this,ids[which])' in updated
        assert (package / "CarlGraphicsPackages.java").is_file()
        assert (root / "app/src/main/assets/carl_graphics_catalog.json").is_file()
        assert 'android.permission.REQUEST_INSTALL_PACKAGES' in manifest.read_text(encoding="utf-8")
        assert (root / "app/src/main/res/xml/carl_update_paths.xml").is_file()

    print("PASS: graphics installer integrates with current CARLBOOTSTRAP settings screen")


if __name__ == "__main__":
    main()
