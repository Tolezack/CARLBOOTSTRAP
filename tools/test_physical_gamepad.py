#!/usr/bin/env python3
"""Offline fixture for physical USB/Bluetooth gamepad integration."""
from pathlib import Path
from tempfile import TemporaryDirectory
import ast
from patch_physical_gamepad import patch

TOOLS = Path(__file__).resolve().parent


def main() -> None:
    source = (TOOLS / "patch_physical_gamepad.py").read_text(encoding="utf-8")
    ast.parse(source, filename="patch_physical_gamepad.py")

    with TemporaryDirectory() as temp:
        root = Path(temp)
        package = root / "app/src/main/java/git/artdeell/dnbootstrap"
        package.mkdir(parents=True)
        main_java = package / "MainActivity.java"
        main_java.write_text("""
public class MainActivity {
    private TouchCharInput touchCharInput;
    private ControlLayout controlLayout;
    void start() {
        controlLayout = findViewById(R.id.control_layout);
        carlInstallOverlayToggle();
        CarlTurbo.start(this);
    }
    public void kickstart() {}
    protected void onDestroy() {
        CarlOptimization.stopWatch();
        CarlTurbo.stop();
        CarlTelemetry.detach(this);
    }
}
""", encoding="utf-8")

        manifest = root / "app/src/main/AndroidManifest.xml"
        manifest.parent.mkdir(parents=True, exist_ok=True)
        manifest.write_text("""
<application>
        <activity android:name=".CarlSettingsActivity" android:exported="false" />
</application>
""", encoding="utf-8")

        patch(root)
        main = main_java.read_text(encoding="utf-8")
        xml = manifest.read_text(encoding="utf-8")

        assert (package / "CarlGamepad.java").is_file()
        assert (package / "CarlControllerSettingsActivity.java").is_file()
        assert (package / "CarlUsbHidGamepad.java").is_file()
        assert "private CarlGamepad carlGamepad;" in main
        assert "carlGamepad = new CarlGamepad(this);" in main
        assert "dispatchKeyEvent" in main and "carlGamepad.key(event)" in main
        assert "dispatchGenericMotionEvent" in main and "carlGamepad.motion(event)" in main
        assert "carlGamepad.resume()" in main and "carlGamepad.pause()" in main
        assert "android.hardware.usb.host" in xml
        gamepad = (package / "CarlGamepad.java").read_text(encoding="utf-8")
        controller_ui = (package / "CarlControllerSettingsActivity.java").read_text(encoding="utf-8")
        for token in ("looksLikeController", "twin usb", "dragonrise", "AXIS_GAS",
                      "AXIS_BRAKE", "right_stick_axes", "deadzone",
                      "defaultUsbFor", "USB_B11", "applyMicrontekReport",
                      "microntekActive", "device == null && !microntekActive",
                      "usbHid.resume()", "usbHid.pause()"):
            assert token in gamepad, f"Missing legacy HID support: {token}"
        for token in ("UsbManager", "getDeviceList()", "BARRAMENTO USB / OTG",
                      "DISPOSITIVOS DE ENTRADA ANDROID", "K203",
                      "MAPEAMENTO USB MICRONTEK", "0079:0006"):
            assert token in controller_ui, f"Missing controller diagnostics: {token}"
        assert controller_ui.index("private void addMicrontekMappings()") < controller_ui.index(
            "private void addCompatibilityOptions() {"), "Microntek helper methods must be class-level"
        assert 'case "USB_B2": return "K32"' in gamepad
        assert 'case "USB_B4": return "M0"' in gamepad
        assert 'case "USB_B5": return "M1"' in gamepad
        assert 'case "USB_B6": return "K340"' in gamepad
        assert 'case "USB_B7": return "K341"' in gamepad
        assert "carlInstallOverlayToggle();" in main
        usb_hid = (package / "CarlUsbHidGamepad.java").read_text(encoding="utf-8")
        for token in ("VENDOR_ID = 0x0079", "PRODUCT_ID = 0x0006",
                      "USB_CLASS_HID", "USB_ENDPOINT_XFER_INT", "requestPermission",
                      "claimInterface", "bulkTransfer"):
            assert token in usb_hid, f"Missing direct Microntek HID support: {token}"
        assert "CarlTurbo.start(this);" in main
        assert 'android:name=".CarlControllerSettingsActivity"' in xml
        assert 'android:screenOrientation="landscape"' in xml

        try:
            patch(root)
            raise AssertionError("Repeated physical gamepad patch unexpectedly succeeded")
        except RuntimeError:
            pass

    workflow = (TOOLS.parent / ".github/workflows/android-arm64.yml").read_text(encoding="utf-8")
    assert workflow.index("tools/patch_keyboard_mouse_overlay.py upstream") < workflow.index(
        "tools/patch_physical_gamepad.py upstream")
    assert workflow.index("tools/patch_overlay_options.py upstream") < workflow.index(
        "tools/patch_physical_gamepad.py upstream")
    print("CARLBOOTSTRAP physical gamepad integration: PASS")


if __name__ == "__main__":
    main()
