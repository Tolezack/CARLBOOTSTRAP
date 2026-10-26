#!/usr/bin/env python3
"""Offline structural and repeat-safety fixture against post-smart code anchors."""
from pathlib import Path
from tempfile import TemporaryDirectory
from patch_controller_turbo import patch

with TemporaryDirectory() as temp:
    root=Path(temp)
    java=root/'app/src/main/java/git/artdeell/dnbootstrap'
    java.mkdir(parents=True)
    (java/'CarlSettingsActivity.java').write_text('''
        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);
''')
    (java/'CarlMenuActivity.java').write_text('''
        addButton(column, "ESCOLHER INSTÂNCIA", this::chooseInstance);
    @Override protected void onResume() {
        super.onResume();
        if (instanceLabel != null) refreshInstanceLabel();
    }
    private void refreshInstanceLabel() {
    }
''')
    (java/'MainActivity.java').write_text('''
    private TouchCharInput touchCharInput;
    void start() {
        controlLayout = findViewById(R.id.control_layout);
    }
    public void kickstart() {
        try {
            DotnetStarter.kickstart(new AppDirs(getFilesDir()), new File(getApplicationInfo().nativeLibraryDir));
        } catch(Throwable t) { }
    }
    @Override protected void onDestroy() {
        CarlOptimization.stopWatch();
        CarlTelemetry.detach(this);
        super.onDestroy();
    }
''')
    manifest=root/'app/src/main/AndroidManifest.xml'
    manifest.parent.mkdir(parents=True, exist_ok=True)
    manifest.write_text('<application>\n        <activity android:name=".CarlSettingsActivity"\n            android:exported="false"/>\n</application>')
    patch(root)
    main=(java/'MainActivity.java').read_text()
    menu=(java/'CarlMenuActivity.java').read_text()
    settings=(java/'CarlSettingsActivity.java').read_text()
    assert 'dispatchKeyEvent' in main and 'dispatchGenericMotionEvent' in main
    assert 'CarlTurbo.onGameThread()' in main
    assert 'CarlTurbo.stop()' in main
    assert 'carlDetectConnectedPads()' in menu
    assert 'CarlTurbo.setEnabled(this,next)' in settings
    assert 'CarlControllerSettingsActivity' in manifest.read_text()
    gamepad=(java/'CarlGamepad.java').read_text()
    assert 'GLFW.sendKeyEvent' in gamepad and 'GLFW.sendMouseEvent' in gamepad
    assert 'onInputDeviceRemoved' in gamepad
    assert 'CarlTurbo' in (java/'CarlTurbo.java').read_text()
    assert 'ControlLayout' not in gamepad, 'Virtual controls must not be changed'
    try:
        patch(root)
        raise AssertionError('Patch repeated without detecting anchors')
    except RuntimeError:
        pass

workflow=(Path(__file__).resolve().parent.parent/'.github/workflows/android-arm64.yml').read_text()
assert workflow.index('tools/patch_controller_turbo.py upstream') > workflow.index('tools/patch_smart_performance.py upstream')
print('CARLBOOTSTRAP gamepad+turbo integration fixtures: PASS')
