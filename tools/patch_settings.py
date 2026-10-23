#!/usr/bin/env python3
"""Original CARLBOOTSTRAP settings and optional .NET10 Android ARM64 runtime path.
Apply after prepare_upstream, patch_folder_menu, patch_performance.
"""
from pathlib import Path
import argparse


def once(path, old, new):
    data = path.read_text(encoding="utf-8")
    count = data.count(old)
    if count != 1:
        raise RuntimeError(f"{path}: expected exactly one anchor; found {count}: {old[:100]!r}")
    path.write_text(data.replace(old, new, 1), encoding="utf-8")


def patch(root):
    java = root / 'app/src/main/java/git/artdeell/dnbootstrap'
    menu = java/'CarlMenuActivity.java'
    main = java/'MainActivity.java'
    starter = java/'DotnetStarter.java'
    manifest = root/'app/src/main/AndroidManifest.xml'
    for path in (menu, main, starter, manifest):
        if not path.is_file():
            raise RuntimeError('Required upstream file missing: '+str(path))
    for name in ['CarlSettingsActivity.java', 'CarlRuntimeSupport.java']:
        src = Path(__file__).with_name(name)
        if not src.is_file():
            raise RuntimeError('Missing patch Java class: '+str(src))
        (java/name).write_bytes(src.read_bytes())

    once(menu,
         '''        addButton(column, "JOGAR / INSTALAR .tar.gz", () -> {
            if (!busy) startActivity(new Intent(this, AssetsCheckActivity.class));
        });''',
         '''        addButton(column, "JOGAR / INSTALAR .tar.gz", this::carlLaunchGame);''')
    once(menu,
         '''        addButton(column, "RESOLUÇÃO INTERNA (FPS / GPU)", this::chooseRenderScale);''',
         '''        addButton(column, "CONFIGURAÇÕES: TELA / GRÁFICOS / .NET", () ->
                startActivity(new Intent(this, CarlSettingsActivity.class)));''')
    # Old explanatory text mentions same scale control. Replace so no duplicated UI.
    once(menu,
         '''        addText(column, "100% = imagem original. 85% / 75% = menos pixels na GPU, "
                + "mas pode reduzir a nitidez e alterar o tamanho de alguns elementos. "
                + "Feche o jogo e abra novamente para aplicar. Se algo falhar, volte para 100%.",
                13, Color.LTGRAY);''',
         '''        addText(column, "Configure resolução, tela, motor gráfico e compatibilidade .NET "
                + "antes de iniciar o jogo.", 13, Color.LTGRAY);''')
    once(menu, '''    private void chooseFolder() {''',
         '''    private void carlLaunchGame() {
        if (busy) return;
        int major = CarlRuntimeSupport.requiredMajor(CarlRuntimeSupport.gameDir(this));
        if (major >= 10 && !CarlRuntimeSupport.hasRequiredLibraries(
                CarlRuntimeSupport.runtime(this,10),10)) {
            new AlertDialog.Builder(this).setTitle("Vintage Story 1.22.x / .NET 10")
                    .setMessage("O jogo exige .NET 10. O CARLBOOTSTRAP ainda não possui um "
                            + "runtime Android ARM64/Bionic validado. O pacote Linux ARM64 "
                            + "normal não serve. Abra Configurações para verificar ou "
                            + "importar um runtime Android compatível experimental.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Configurações", (dialog, which) ->
                            startActivity(new Intent(this, CarlSettingsActivity.class)))
                    .show();
            return;
        }
        startActivity(new Intent(this, AssetsCheckActivity.class));
    }

    private void chooseFolder() {''')

    once(main, '''        InsetUtils.setInsetsMode(this, true, false);''',
         '''        // CARLBOOTSTRAP: honor display choices without changing the game renderer.
        android.content.SharedPreferences carlPrefs = getSharedPreferences("carl_perf", MODE_PRIVATE);
        InsetUtils.setInsetsMode(this, carlPrefs.getBoolean("fullscreen", true),
                carlPrefs.getBoolean("use_cutout", false));''')
    once(starter, '''        MainActivity.runDotnet(appDirs.runtime.getAbsolutePath(), trueVsDir.getAbsolutePath());''',
         '''        // 1.21.x retains the existing patched Android .NET 8 runtime.
        // 1.22.x requires an independently supplied Android/Bionic ARM64 .NET 10 port.
        int major = CarlRuntimeSupport.requiredMajor(trueVsDir);
        File selectedRuntime = major >= 10 ? new File(appDirs.base, "dotnet-runtime10") : appDirs.runtime;
        if (major >= 10 && !CarlRuntimeSupport.hasRequiredLibraries(selectedRuntime, 10)) {
            throw new IOException(".NET 10 Android ARM64 runtime missing or invalid. "
                    + "The standard Microsoft Linux ARM64 runtime is not Android/Bionic.");
        }
        MainActivity.runDotnet(selectedRuntime.getAbsolutePath(), trueVsDir.getAbsolutePath());''')
    once(manifest, '''        <activity android:name=".ManageDataActivity" android:exported="true"/>''',
         '''        <activity android:name=".CarlSettingsActivity"
            android:label="CARLBOOTSTRAP Configurações"
            android:exported="false" />
        <activity android:name=".ManageDataActivity" android:exported="true"/>''')
    print('CARLBOOTSTRAP settings installed, .NET 10 detection and conditional runtime selector enabled')
    print('ANGLE/OpenGL = existing renderer. Vulkan and Zink remain explicitly unavailable.')
    print('Important: this is NOT a verified .NET 10 port. Android ARM64/Bionic runtime required.')


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('upstream', type=Path)
    patch(ap.parse_args().upstream.resolve())
