#!/usr/bin/env python3
"""Ensure legacy performance patches remain compatible with landscape launcher UI v3."""
from pathlib import Path
from tempfile import TemporaryDirectory
import ast

from patch_performance import patch as patch_performance
from patch_smart_performance import patch as patch_smart_performance
from patch_resolution_custom import patch as patch_resolution_custom

TOOLS = Path(__file__).resolve().parent


def make_java(root: Path, name: str, content: str) -> Path:
    path = root / "app/src/main/java/git/artdeell/dnbootstrap" / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    return path


def test_performance_patch_skips_legacy_menu() -> None:
    with TemporaryDirectory() as temp:
        root = Path(temp)
        main = make_java(root, "MainActivity.java", """
        surfaceView.getHolder().addCallback(new NativeSurfaceListener());
""")
        menu = make_java(root, "CarlMenuActivity.java", """
// CARLBOOTSTRAP landscape launcher UI v3
private void buildSettingsPage() {
    CarlRuntimeInstaller.ensureRuntime(getFilesDir(), gameDir);
    boolean smartEnabled = CarlOptimization.enabled(getFilesDir());
    CarlOptimization.setEnabled(getFilesDir(), smartEnabled);
}
private void chooseFolder() {}
""")
        cmake = root / "app/src/main/cpp/CMakeLists.txt"
        cmake.parent.mkdir(parents=True, exist_ok=True)
        cmake.write_text("cmake_minimum_required(VERSION 3.22)\n", encoding="utf-8")

        original_menu = menu.read_text(encoding="utf-8")
        patch_performance(root)

        patched_main = main.read_text(encoding="utf-8")
        patched_menu = menu.read_text(encoding="utf-8")
        assert "carlRenderScale" in patched_main
        assert "CARLBOOTSTRAP_NATIVE_O2" in cmake.read_text(encoding="utf-8")
        assert patched_menu == original_menu
        assert "chooseRenderScale()" not in patched_menu


def test_smart_performance_keeps_responsive_menu() -> None:
    with TemporaryDirectory() as temp:
        root = Path(temp)
        java = root / "app/src/main/java/git/artdeell/dnbootstrap"
        java.mkdir(parents=True, exist_ok=True)

        settings = make_java(root, "CarlSettingsActivity.java", """
        text(col, "RESOLUÇÃO E DESEMPENHO", 18, 0xff63dfbf);
        text(col, "MONITOR DE DESEMPENHO", 18, 0xff63dfbf);
        text(col, "Dados de monitoramento", 13, Color.LTGRAY);
        text(col, "MOTOR GRÁFICO", 18, 0xff63dfbf);
        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);
        private void applyScale(float scale) {}
        private void updateRuntime() {}
        "Configurações • as alterações gráficas valem na próxima inicialização"
""")
        main = make_java(root, "MainActivity.java", """
        float carlRenderScale = getSharedPreferences("carl_perf", MODE_PRIVATE)
                .getFloat("render_scale", 1.0f);
        final boolean useCustom = carlPrefsRes.getBoolean("use_custom", false);
        CarlTelemetry.attach(this, surfaceView);
        CarlTelemetry.detach(this);
""")
        menu = make_java(root, "CarlMenuActivity.java", """
// CARLBOOTSTRAP landscape launcher UI v3
private void buildSettingsPage() {
    CarlRuntimeInstaller.ensureRuntime(getFilesDir(), gameDir);
    boolean smartEnabled = CarlOptimization.enabled(getFilesDir());
    CarlOptimization.setEnabled(getFilesDir(), smartEnabled);
}
private void chooseFolder() {}
private void launchGame() {}
""")
        telemetry = make_java(root, "CarlTelemetry.java", """
    private static native long nativeFrames();
""")
        starter = make_java(root, "DotnetStarter.java", """
        if (perfMajor >= 10) CarlOptimization.startMemoryWatch();
""")
        graphics = make_java(root, "CarlGraphicsPackages.java", """
    public static String requested(Activity a) {
        String id=a.getSharedPreferences("carl_graphics",0).getString("backend","angle_gl");
        return bundled(a,id)?id:"angle_gl";
    }
""")
        (java / "CarlOptimization.java").write_text(
            (TOOLS / "CarlOptimization.java").read_text(encoding="utf-8"),
            encoding="utf-8")

        original_menu = menu.read_text(encoding="utf-8")
        patch_smart_performance(root)

        patched_settings = settings.read_text(encoding="utf-8")
        patched_main = main.read_text(encoding="utf-8")
        assert "Desempenho inteligente: ATIVADO" in patched_settings
        assert "CarlOptimization.currentScale(this)" in patched_main
        assert "CarlOptimization.startWatch(this)" in patched_main
        assert menu.read_text(encoding="utf-8") == original_menu
        assert "CarlRuntimeInstaller.ensureRuntime" in menu.read_text(encoding="utf-8")
        assert "CarlOptimization.setEnabled" in menu.read_text(encoding="utf-8")
        assert "CarlSettingsActivity.class" not in menu.read_text(encoding="utf-8")


def test_resolution_patch_matches_settings_template() -> None:
    with TemporaryDirectory() as temp:
        root = Path(temp)
        settings = root / "app/src/main/java/git/artdeell/dnbootstrap/CarlSettingsActivity.java"
        settings.parent.mkdir(parents=True, exist_ok=True)
        settings.write_text((TOOLS / "CarlSettingsActivity.java").read_text(encoding="utf-8"),
                            encoding="utf-8")
        main = root / "app/src/main/java/git/artdeell/dnbootstrap/MainActivity.java"
        main.write_text("""
        if (carlRenderScale < 0.99f) {
            final float scale = Math.max(0.5f, Math.min(1.0f, carlRenderScale));
        }
                    int bufW = Math.max(320, Math.round(viewW * scale));
                    int bufH = Math.max(180, Math.round(viewH * scale));
""", encoding="utf-8")
        patch_resolution_custom(root)
        result = settings.read_text(encoding="utf-8")
        assert "customResolution()" in result
        assert "private Point physicalLandscapeSize()" in result
        assert "putBoolean(\"use_custom\",true)" in result
        assert "private void customResolution()" in result


def main() -> None:
    for path in (TOOLS / "patch_performance.py", TOOLS / "patch_smart_performance.py"):
        ast.parse(path.read_text(encoding="utf-8"), filename=str(path))
    test_performance_patch_skips_legacy_menu()
    test_smart_performance_keeps_responsive_menu()
    test_resolution_patch_matches_settings_template()
    print("PASS: landscape GUI v3 works with performance and smart-performance patches")


if __name__ == "__main__":
    main()
