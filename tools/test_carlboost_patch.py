#!/usr/bin/env python3
"""Offline integration test of incremental patches; no Android game build claimed."""
from tempfile import TemporaryDirectory
from pathlib import Path
from patch_overlay_options import patch as move
from patch_shader_guard import patch as shaders

with TemporaryDirectory() as td:
    root=Path(td)
    d=root/'app/src/main/java/git/artdeell/dnbootstrap'
    d.mkdir(parents=True)
    (d/'MainActivity.java').write_text('''
class MainActivity {
    private int carlDp(float value) { return (int)value; }
    private void carlRefreshOverlayToggle() { }
    private void carlInstallOverlayToggle() { }
    private TouchCharInput touchCharInput;
    void game() {
            CarlTurbo.onGameThread();
    }
    void editor() {
        if (carlOverlayToggle != null) carlOverlayToggle.setVisibility(View.VISIBLE);
    }
}
''')
    (d/'CarlSettingsActivity.java').write_text('''
class CarlSettingsActivity {
    private SharedPreferences pref() { return null; }
    void render() {
        text(col, "TURBO AGRESSIVO", 18, 0xff63dfbf);
    }
}
''')
    move(root)
    shaders(root)
    main=(d/'MainActivity.java').read_text()
    settings=(d/'CarlSettingsActivity.java').read_text()
    assert 'carlOverlayToggle.setOnTouchListener' in main
    assert 'putFloat("toggle_x_frac"' in main and 'putFloat("toggle_y_frac"' in main
    assert 'carlOverlayToggleEnabled()' in main
    assert 'carlOverlayToggle.setVisibility(enabled ?' in main
    assert 'CarlShaderSafe.prepare(this);' in main
    assert 'carlRefreshOverlayToggle();' in main
    assert 'overlayPrefs().getBoolean("toggle_enabled"' in settings
    assert 'shader_safe_mode' in settings
    assert (d/'CarlShaderSafe.java').is_file()
    assert (d/'CarlShaderPatcher.java').is_file()
    safe_source=(d/'CarlShaderSafe.java').read_text()
    assert 'CarlShaderPatcher.install(gameDir)' in safe_source
    assert 'restoreLegacyShaderSettings' in safe_source
    assert 'shadowMapQuality' in safe_source  # legacy settings are restored, never lowered
    assert 'Correção GLSL: ATIVADA' in settings
    assert 'Não reduz shadowMapQuality' in settings
    try:
        move(root)
    except RuntimeError:
        pass
    else: raise AssertionError('Double application not rejected')
repo=Path(__file__).resolve().parent.parent
flow=(repo/'.github/workflows/android-arm64.yml').read_text()
assert flow.index('patch_overlay_options.py upstream') > flow.index('patch_keyboard_mouse_overlay.py upstream')
assert flow.index('patch_shader_guard.py upstream') > flow.index('patch_overlay_options.py upstream')
assert 'CarlBoost.zip' in [p.name for p in (repo/'mods').iterdir()]
assert 'cp mods/CarlBoost.zip result/CarlBoost.zip' in flow
print('CarlBoost launcher overlay + shader guard patch integration: PASS')
