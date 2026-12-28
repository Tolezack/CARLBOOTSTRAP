#!/usr/bin/env python3
"""Restore physical USB/Bluetooth gamepad support after keyboard/mouse overlay patch.

Keeps dnbootstrap's original touchscreen controls and the CARL hide/show overlay.
"""
from pathlib import Path
import argparse
import shutil


def once(path: Path, before: str, after: str) -> None:
    source = path.read_text(encoding="utf-8")
    count = source.count(before)
    if count != 1:
        raise RuntimeError(
            f"{path}: expected exactly one gamepad anchor, found {count}: {before[:100]!r}"
        )
    path.write_text(source.replace(before, after, 1), encoding="utf-8")


def patch(root: Path) -> None:
    root = root.resolve()
    package = root / "app/src/main/java/git/artdeell/dnbootstrap"
    main = package / "MainActivity.java"
    manifest = root / "app/src/main/AndroidManifest.xml"
    for path in (main, manifest):
        if not path.is_file():
            raise RuntimeError(f"Missing source for physical gamepad integration: {path}")

    for name in ("CarlGamepad.java", "CarlControllerSettingsActivity.java", "CarlUsbHidGamepad.java"):
        source = Path(__file__).with_name(name)
        if not source.is_file():
            raise RuntimeError(f"Missing controller source: {source}")
        shutil.copy2(source, package / name)

    once(main, "    private TouchCharInput touchCharInput;",
         "    private CarlGamepad carlGamepad;\n    private TouchCharInput touchCharInput;")

    once(main, "        CarlTurbo.start(this);",
         "        carlGamepad = new CarlGamepad(this);\n        CarlTurbo.start(this);")

    once(main, "    public void kickstart() {",
         """    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (carlGamepad != null && carlGamepad.key(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        if (carlGamepad != null && carlGamepad.motion(event)) return true;
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (carlGamepad != null) carlGamepad.resume();
    }

    @Override
    protected void onPause() {
        if (carlGamepad != null) carlGamepad.pause();
        super.onPause();
    }

    public void kickstart() {""")

    once(main,
         "        CarlOptimization.stopWatch();\n"
         "        CarlTurbo.stop();\n"
         "        CarlTelemetry.detach(this);",
         "        CarlOptimization.stopWatch();\n"
         "        CarlTurbo.stop();\n"
         "        if (carlGamepad != null) carlGamepad.pause();\n"
         "        CarlTelemetry.detach(this);")

    # USB host capability is optional for devices without OTG. Standard Android HID
    # input continues to arrive through InputManager without requesting USB permission.
    manifest_text = manifest.read_text(encoding="utf-8")
    app_anchor = '<application'
    if manifest_text.count(app_anchor) != 1:
        raise RuntimeError("Cannot find application manifest anchor")
    once(manifest, app_anchor,
         '    <uses-feature android:name="android.hardware.usb.host" android:required="false" />\n\n    <application')
    manifest_text = manifest.read_text(encoding="utf-8")

    anchor = '        <activity android:name=".CarlSettingsActivity"'
    manifest_text = manifest.read_text(encoding="utf-8")
    if manifest_text.count(anchor) != 1:
        raise RuntimeError("Cannot find CarlSettingsActivity declaration in manifest")
    once(manifest, anchor,
         '''        <activity android:name=".CarlControllerSettingsActivity"
            android:label="CARLBOOTSTRAP Controles"
            android:exported="false" android:screenOrientation="landscape" />
''' + anchor)

    print("CARLBOOTSTRAP: physical USB/Bluetooth controller -> GLFW mapping restored.")
    print("CARLBOOTSTRAP: original touchscreen controls and hide/show overlay preserved.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("upstream", type=Path)
    patch(parser.parse_args().upstream)
