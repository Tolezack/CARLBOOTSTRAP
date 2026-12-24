#!/usr/bin/env python3
"""Install the version-aware CARLBOOTSTRAP settings and .NET runtime manager."""
from pathlib import Path
import argparse
import re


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
    gradle = root/'app/build.gradle'
    if not gradle.is_file():
        raise RuntimeError('Required Gradle file missing: '+str(gradle))
    gradle_text = gradle.read_text(encoding='utf-8')
    gradle_text, code_count = re.subn(r'versionCode\s+\d+', 'versionCode 2', gradle_text, count=1)
    gradle_text, name_count = re.subn(r'versionName\s+"[^"]+"', 'versionName "2.0.0"', gradle_text, count=1)
    if code_count != 1 or name_count != 1:
        raise RuntimeError('Could not update Android versionCode/versionName safely')
    gradle.write_text(gradle_text, encoding='utf-8')

    for name in ['CarlSettingsActivity.java', 'CarlRuntimeSupport.java',
                 'CarlRuntimeInstaller.java']:
        src = Path(__file__).with_name(name)
        if not src.is_file():
            raise RuntimeError('Missing patch Java class: '+str(src))
        (java/name).write_bytes(src.read_bytes())

    menu_source = menu.read_text(encoding="utf-8")
    if "CARLBOOTSTRAP mobile launcher UI v2" in menu_source:
        # The responsive launcher template already exposes Settings and Play.
        # Keep its navigation intact; only register/install the underlying features.
        if "CarlSettingsActivity.class" not in menu_source or "launchGame()" not in menu_source:
            raise RuntimeError("CARLBOOTSTRAP UI v2 is missing its settings or launch entry point")
    else:
        once(menu,
             '''        addButton(column, "JOGAR / INSTALAR .tar.gz", () -> {
                if (!busy) startActivity(new Intent(this, AssetsCheckActivity.class));
            });''',
             '''        addButton(column, "JOGAR / INSTALAR .tar.gz", this::carlLaunchGame);''')
        once(menu,
             '''        addButton(column, "RESOLUÇÃO INTERNA (FPS / GPU)", this::chooseRenderScale);''',
             '''        addButton(column, "CONFIGURAÇÕES: TELA / GRÁFICOS / .NET", () ->
                    startActivity(new Intent(this, CarlSettingsActivity.class)));''')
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
            // AssetsCheckActivity extracts the selected game and prepares its matching .NET.
            startActivity(new Intent(this, AssetsCheckActivity.class));
        }
    
        private void chooseFolder() {''')
    

    once(main, '''        InsetUtils.setInsetsMode(this, true, false);''',
         '''        // CARLBOOTSTRAP: honor display choices without changing the game renderer.
        android.content.SharedPreferences carlPrefs = getSharedPreferences("carl_perf", MODE_PRIVATE);
        InsetUtils.setInsetsMode(this, carlPrefs.getBoolean("fullscreen", true),
                carlPrefs.getBoolean("use_cutout", false));''')

    once(starter, '''        MainActivity.runDotnet(appDirs.runtime.getAbsolutePath(), trueVsDir.getAbsolutePath());''',
         '''        // Select the runtime from the framework in the selected game's runtimeconfig.
        CarlRuntimeSupport.Requirement requirement =
                CarlRuntimeSupport.readRequirement(trueVsDir);
        CarlRuntimeInstaller.ensureRuntime(appDirs.base, trueVsDir);
        File selectedRuntime = CarlRuntimeSupport.runtime(appDirs.base, requirement.major);
        String installedVersion = CarlRuntimeSupport.installedVersion(selectedRuntime, requirement);
        if (installedVersion == null) {
            throw new IOException("O runtime .NET " + requirement.channel()
                    + " não passou na validação ARM64/Bionic.");
        }
        android.util.Log.i("CARLBOOTSTRAP", "Selected .NET " + installedVersion
                + " for game requirement " + requirement.version); 
        MainActivity.runDotnet(selectedRuntime.getAbsolutePath(), trueVsDir.getAbsolutePath());''')

    once(manifest, '''        <activity android:name=".ManageDataActivity" android:exported="true"/>''',
         '''        <activity android:name=".CarlSettingsActivity"
            android:label="CARLBOOTSTRAP Configurações"
            android:exported="false" />
        <activity android:name=".ManageDataActivity" android:exported="true"/>''')
    print('CARLBOOTSTRAP: runtimeconfig-based .NET selection installed.')
    print('Missing runtimes are downloaded from official Microsoft linux-bionic-arm64 releases.')
    print('The existing .NET 8 package remains the offline fallback for the known 1.21.x path.')
    print('ANGLE/OpenGL remains the available renderer; Vulkan and Zink are not enabled.')


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('upstream', type=Path)
    patch(ap.parse_args().upstream.resolve())
