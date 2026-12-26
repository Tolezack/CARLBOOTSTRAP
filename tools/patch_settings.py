#!/usr/bin/env python3
"""Keep the original landscape CARLBOOTSTRAP UI and install the current runtime guards."""
from pathlib import Path
import argparse


def once(path: Path, old: str, new: str) -> None:
    data = path.read_text(encoding="utf-8")
    count = data.count(old)
    if count != 1:
        raise RuntimeError(f"{path}: expected exactly one anchor; found {count}: {old[:100]!r}")
    path.write_text(data.replace(old, new, 1), encoding="utf-8")


def patch(root: Path) -> None:
    java = root / "app/src/main/java/git/artdeell/dnbootstrap"
    menu = java / "CarlMenuActivity.java"
    main = java / "MainActivity.java"
    starter = java / "DotnetStarter.java"
    manifest = root / "app/src/main/AndroidManifest.xml"
    for path in (menu, main, starter, manifest):
        if not path.is_file():
            raise RuntimeError(f"Required upstream file missing: {path}")

    # These support classes are separate from the landscape main menu. The
    # menu itself keeps its integrated pages, Reference background and catalog.
    for name in ("CarlSettingsActivity.java", "CarlRuntimeSupport.java",
                 "CarlRuntimeInstaller.java"):
        source = Path(__file__).with_name(name)
        if not source.is_file():
            raise RuntimeError(f"Missing CARLBOOTSTRAP source: {source}")
        (java / name).write_bytes(source.read_bytes())

    menu_source = menu.read_text(encoding="utf-8")
    if "CARLBOOTSTRAP landscape launcher UI v3" not in menu_source:
        raise RuntimeError("Original landscape launcher UI v3 was not installed.")
    if ("buildSettingsPage()" not in menu_source
            or "CarlRuntimeInstaller.ensureRuntime(getFilesDir(), gameDir)" not in menu_source
            or "private void launchGame()" not in menu_source
            or "PAGE_DOWNLOADS" not in menu_source or "PAGE_MODS" not in menu_source):
        raise RuntimeError("Landscape launcher pages or runtime controls are incomplete.")

    # Keep the previous UI's launch action and add the .NET 10 Bionic gate.
    once(menu,
         """    private void launchGame() {
        if (busy) return;
        startActivity(new Intent(this, AssetsCheckActivity.class));
    }""",
         """    private void launchGame() {
        if (busy) return;
        int major = CarlRuntimeSupport.requiredMajor(CarlRuntimeSupport.gameDir(this));
        if (major >= 10 && !CarlRuntimeSupport.hasRequiredLibraries(
                CarlRuntimeSupport.runtime(this, 10), 10)) {
            new AlertDialog.Builder(this).setTitle("Vintage Story 1.22.x / .NET 10")
                    .setMessage("Esta versão exige um runtime .NET 10 compilado para Android "
                            + "ARM64/Bionic. O pacote Linux ARM64 comum não é compatível. "
                            + "Importe um runtime Android compatível em Configurações ou use "
                            + "uma versão do jogo que tenha runtime suportado.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("OK", null).show();
            return;
        }
        startActivity(new Intent(this, AssetsCheckActivity.class));
    }""")

    once(main, """        InsetUtils.setInsetsMode(this, true, false);""",
         """        // CARLBOOTSTRAP: honor display choices without changing the game renderer.
        android.content.SharedPreferences carlPrefs =
                getSharedPreferences("carl_perf", MODE_PRIVATE);
        InsetUtils.setInsetsMode(this, carlPrefs.getBoolean("fullscreen", true),
                carlPrefs.getBoolean("use_cutout", true));""")

    once(starter,
         """        MainActivity.runDotnet(appDirs.runtime.getAbsolutePath(), trueVsDir.getAbsolutePath());""",
         """        // 1.21.x keeps the installed Android .NET 8 runtime. 1.22.x needs
        // a separately supplied Android/Bionic ARM64 .NET 10 runtime.
        int major = CarlRuntimeSupport.requiredMajor(trueVsDir);
        File selectedRuntime = major >= 10
                ? new File(appDirs.base, "dotnet-runtime10") : appDirs.runtime;
        if (major >= 10 && !CarlRuntimeSupport.hasRequiredLibraries(selectedRuntime, 10)) {
            throw new IOException(".NET 10 Android ARM64 runtime missing or invalid. "
                    + "The standard Microsoft Linux ARM64 runtime is not Android/Bionic.");
        }
        MainActivity.runDotnet(selectedRuntime.getAbsolutePath(), trueVsDir.getAbsolutePath());""")

    anchor = '        <activity android:name=".ManageDataActivity" android:exported="true"/>'
    entry = '''        <activity android:name=".CarlSettingsActivity"
            android:label="CARLBOOTSTRAP Configurações"
            android:exported="false" android:screenOrientation="landscape" />
        <activity android:name=".ManageDataActivity" android:exported="true"/>'''
    once(manifest, anchor, entry)

    print("CARLBOOTSTRAP: original landscape UI v3 preserved.")
    print("CARLBOOTSTRAP: .NET 10 runtime gate and display preferences installed.")
    print("CARLBOOTSTRAP: Android/Bionic ARM64 runtime remains separately required.")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("upstream", type=Path)
    patch(ap.parse_args().upstream.resolve())
