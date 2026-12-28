#!/usr/bin/env python3
"""Offline integration test of incremental patches against the real landscape UI v3 template."""
from tempfile import TemporaryDirectory
from pathlib import Path
import shutil

from patch_overlay_options import patch as move
from patch_shader_guard import patch as shaders

TOOLS = Path(__file__).resolve().parent


with TemporaryDirectory() as td:
    root = Path(td)
    d = root / "app/src/main/java/git/artdeell/dnbootstrap"
    d.mkdir(parents=True)

    # Use the exact menu template shipped by CARLBOOTSTRAP, not a reduced
    # placeholder that lacks the existing overlay settings and GLSL section.
    shutil.copy2(TOOLS / "CarlMenuActivity.java", d / "CarlMenuActivity.java")

    (d / "MainActivity.java").write_text("""
class MainActivity {
    private android.widget.TextView carlOverlayToggle;
    private ControlLayout controlLayout;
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
""", encoding="utf-8")

    move(root)
    shaders(root)

    main = (d / "MainActivity.java").read_text(encoding="utf-8")
    menu = (d / "CarlMenuActivity.java").read_text(encoding="utf-8")
    assert "CARLBOOTSTRAP landscape launcher UI v3" in menu
    assert 'String[] labels = {"Início", "Instalações", "Arquivos", "Versões", "Mods", "Ajustes"};' in menu
    assert "CONTROLES VIRTUAIS NA TELA" in menu
    assert "TAMANHO DO BOTÃO:" in menu and "TRANSPARÊNCIA DO BOTÃO:" in menu
    assert "RESTAURAR POSIÇÃO DO BOTÃO" in menu

    assert "carlOverlayToggle.setOnTouchListener" in main
    assert 'putFloat("toggle_x_frac"' in main and 'putFloat("toggle_y_frac"' in main
    assert "carlOverlayToggleEnabled()" in main
    assert "carlOverlayToggle.setVisibility(enabled ?" in main
    assert "CarlModSanitizer.prepare(this);" in main
    assert "CarlShaderSafe.prepare(this);" in main
    assert "CarlDiagnostics.prepareOpenGlDebugForRun(this);" in main
    assert "carlRefreshOverlayToggle();" in main

    assert "CORREÇÃO GLSL: " in menu
    assert "shader_safe_mode" in menu
    assert "CarlShaderSafe.lastFailures(this)" in menu
    assert "Não reduz a qualidade " in menu
    assert "de sombras nem SSAO" in menu
    assert "CarlShaderSafe.prepare(this)" not in menu

    assert (d / "CarlModSanitizer.java").is_file()
    sanitizer = (d / "CarlModSanitizer.java").read_text(encoding="utf-8")
    assert "CARLBOOTSTRAP_Shader_Profiler_Update.zip" in sanitizer
    assert "QuarantinedMods" in sanitizer

    assert (d / "CarlShaderSafe.java").is_file()
    assert (d / "CarlShaderPatcher.java").is_file()
    safe_source = (d / "CarlShaderSafe.java").read_text(encoding="utf-8")
    assert "CarlShaderPatcher.install(gameDir)" in safe_source
    assert "CarlShaderPatcher.remove(gameDir)" in safe_source
    assert "CarlShaderPatcher.installParticlesOnlyFix(gameDir)" in safe_source
    assert "VANILLA_PARTICLES_FIX ready" in safe_source
    assert "restoreLegacyShaderSettings" in safe_source
    assert "shadowMapQuality" in safe_source  # old forced-zero values are restored; quality isn't lowered

    try:
        move(root)
    except RuntimeError:
        pass
    else:
        raise AssertionError("Double application unexpectedly succeeded")

repo = Path(__file__).resolve().parent.parent
flow = (repo / ".github/workflows/android-arm64.yml").read_text(encoding="utf-8")
assert flow.index("patch_overlay_options.py upstream") > flow.index("patch_keyboard_mouse_overlay.py upstream")
assert flow.index("patch_shader_guard.py upstream") > flow.index("patch_overlay_options.py upstream")
assert flow.index("patch_physical_gamepad.py upstream") > flow.index("patch_overlay_options.py upstream")
assert "CarlBoost.zip" in [p.name for p in (repo / "mods").iterdir()]
assert "cp mods/CarlBoost.zip result/CarlBoost.zip" in flow
print("CarlBoost landscape UI v3 + movable overlay + GLSL guard integration: PASS")
