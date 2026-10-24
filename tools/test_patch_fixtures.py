#!/usr/bin/env python3
from pathlib import Path
from tempfile import TemporaryDirectory
import sys
sys.path.insert(0,str(Path(__file__).parent))
import patch_instances, patch_resolution_custom, patch_graphics_installer, patch_telemetry

with TemporaryDirectory() as t:
 root=Path(t)
 src=root/'app/src/main/java/git/artdeell/dnbootstrap'
 for d in [src/'assets',src/'io',root/'app/src/main/res/values',root/'app/src/main/assets',root/'app/src/main/cpp/glfw34/src']:
  d.mkdir(parents=True,exist_ok=True)
 (src/'assets/AppDirs.java').write_text('''import git.artdeell.dnbootstrap.io.IOUtil;\nvs = new File(baseDir, "vs");''')
 (src/'AssetsCheckActivity.java').write_text('''import android.content.Intent;\n        AppDirs appDirs = new AppDirs(getFilesDir());''')
 (src/'assets/AssetsExtractor.java').write_text('''        FileUtils.deleteDirectory(appDirs.runtime);
        FileUtils.deleteDirectory(appDirs.fontconfig);
        extractAppComponent(assetManager, "dotnet-runtime.tgz", appDirs.runtime);
        extractAppComponent(assetManager, "fontconfig.tgz", appDirs.fontconfig);''')
 (src/'DotnetStarter.java').write_text('''File homeDir = new File(appDirs.base, "home");''')
 (src/'io/IOUtil.java').write_text('''                File destination = new File(targetDir, entry.getName());''')
 (src/'MainActivity.java').write_text('''        surfaceView.getHolder().addCallback(new NativeSurfaceListener());
    private void handleZipIntent(Intent intent) {
new File(getFilesDir(), "home/.config/VintagestoryData/Mods")
        if (carlRenderScale < 0.99f) {
            final float scale = Math.max(0.5f, Math.min(1.0f, carlRenderScale));
                    int bufW = Math.max(320, Math.round(viewW * scale));
                    int bufH = Math.max(180, Math.round(viewH * scale));''')
 (src/'CarlSettingsActivity.java').write_bytes(Path(__file__).with_name('CarlSettingsActivity.java').read_bytes())
 (root/'app/src/main/AndroidManifest.xml').write_text('''    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
        <activity android:name=".ManageDataActivity" android:exported="true"/>''')
 patch_instances.patch(root)
 patch_resolution_custom.patch(root)
 patch_graphics_installer.patch(root)
 (root/'app/src/main/cpp/glfw34/src/egl_context.c').write_text('''#include <assert.h>
    eglSwapBuffers(_glfw.egl.display, window->context.egl.surface);''')
 patch_telemetry.patch(root)
 result=(src/'MainActivity.java').read_text()
 assert 'useCustom' in result and 'CarlInstances.dataHome' in result
 assert 'File root = targetDir.getCanonicalFile();' in (src/'io/IOUtil.java').read_text()
 assert 'if (atRoot)' in (src/'io/IOUtil.java').read_text()
 assert 'Unsupported tar link/device:' in (src/'io/IOUtil.java').read_text()
 assert 'RealSize' in (src/'CarlSettingsActivity.java').read_text()
 assert 'FileProvider' in (root/'app/src/main/AndroidManifest.xml').read_text()
 assert (src/'CarlGraphicsPackages.java').is_file()
 assert 'CARLBOOTSTRAP instrumentation' in (root/'app/src/main/cpp/glfw34/src/egl_context.c').read_text()
 assert 'CarlTelemetry.attach' in result
 assert 'MONITOR DE DESEMPENHO' in (src/'CarlSettingsActivity.java').read_text()
 assert 'Abrir repositórios gráficos existentes' in (src/'CarlSettingsActivity.java').read_text()
 assert 'GoyDevv/IronizedZink' in (src/'CarlGraphicsPackages.java').read_text()
 assert 'chooseCatalog' not in (src/'CarlGraphicsPackages.java').read_text()
 print('fixtures OK: instances, custom resolution, graphics installation')
