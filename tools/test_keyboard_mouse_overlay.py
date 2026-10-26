#!/usr/bin/env python3
"""Offline fixture: correct patch order, hide/show UX, absence of physical gamepad integration."""
from pathlib import Path
from tempfile import TemporaryDirectory
from patch_keyboard_mouse_overlay import patch

with TemporaryDirectory() as temp:
    root = Path(temp)
    java = root / 'app/src/main/java/git/artdeell/dnbootstrap'
    controls = java / 'input/ControlLayout.java'
    controls.parent.mkdir(parents=True)
    controls.write_text('''
public class ControlLayout {
    public boolean cursorToTouch = false;
    private void releaseAllPointers() {}
    private void updateVisibility() {}
    private void updateVisibility(LayoutTouchConsumer layoutTouchConsumer) {
        boolean visible = true;
        layoutTouchConsumer.setVisibility(visible ? View.VISIBLE : View.GONE);
    }
}
''', encoding='utf-8')
    (java / 'CarlSettingsActivity.java').write_text('''
        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);
''', encoding='utf-8')
    (java / 'CarlMenuActivity.java').write_text('class CarlMenuActivity { }', encoding='utf-8')
    (java / 'MainActivity.java').write_text('''
    private TouchCharInput touchCharInput;
    private ControlLayout controlLayout;
    void start() {
        controlLayout = findViewById(R.id.control_layout);
    }
    public void openLayoutEditor() {
        controlLayoutParent.removeView(controlLayout);
    }
    public void exitLayoutEditor() {
        editorParent.addView(controlLayout);
    }
    public void kickstart() {
        try {
            DotnetStarter.kickstart(new AppDirs(getFilesDir()), new File(getApplicationInfo().nativeLibraryDir));
        } catch(Throwable error) {}
    }
    protected void onDestroy() {
        CarlOptimization.stopWatch();
        CarlTelemetry.detach(this);
    }
''', encoding='utf-8')
    # Prove old gamepad source is removed, not repackaged.
    (java / 'CarlGamepad.java').write_text('old gamepad')
    (java / 'CarlControllerSettingsActivity.java').write_text('old gamepad settings')
    patch(root)
    assert not (java / 'CarlGamepad.java').exists()
    assert not (java / 'CarlControllerSettingsActivity.java').exists()
    main = (java / 'MainActivity.java').read_text()
    assert main.count('carlInstallOverlayToggle();') == 1
    assert 'carlOverlayToggle.setOnClickListener' in main
    assert 'carlOverlayToggle.setVisibility(View.GONE)' in main
    assert 'carlOverlayToggle.setVisibility(View.VISIBLE)' in main
    assert 'MODE_PRIVATE' in main and 'buttons_hidden' in main
    assert 'CarlTurbo.start(this)' in main
    assert 'CarlTurbo.onGameThread()' in main
    assert 'CarlTurbo.stop()' in main
    assert 'dispatchKeyEvent' not in main and 'dispatchGenericMotionEvent' not in main
    control = controls.read_text()
    assert 'releaseAllPointers();' in control
    assert 'visible = visible && !carlButtonsHidden;' in control
    assert 'public boolean areCarlButtonsHidden()' in control
    assert 'setVisibility(View.GONE)' not in main.replace('carlOverlayToggle.setVisibility(View.GONE)', '')
    settings = (java / 'CarlSettingsActivity.java').read_text()
    assert 'Turbo agressivo: ATIVADO' in settings
    assert 'Teclado e mouse USB/Bluetooth' in settings
    assert 'CarlControllerSettingsActivity' not in settings
    assert 'CarlGamepad' not in settings
    try:
        patch(root)
        raise AssertionError('Second run must reject unmatched anchors')
    except RuntimeError:
        pass

repo = Path(__file__).resolve().parent.parent
workflow = (repo / '.github/workflows/android-arm64.yml').read_text()
assert 'tools/patch_controller_turbo.py' not in workflow
assert 'tools/test_controller_turbo.py' not in workflow
assert workflow.index('tools/patch_keyboard_mouse_overlay.py upstream') > workflow.index('tools/patch_smart_performance.py upstream')
assert 'tools/test_keyboard_mouse_overlay.py' in workflow
# Old files may remain in a previously patched GitHub repository. They are
# inert because the new workflow does not run the legacy patch.
assert 'getCurrentThermalStatus' in (repo / 'tools/CarlTurbo.java').read_text()
print('CARLBOOTSTRAP keyboard+mouse, hide/show and turbo integration: PASS')
