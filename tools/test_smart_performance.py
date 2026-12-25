#!/usr/bin/env python3
"""Offline test of final smart-mode patch against prior optimization and telemetry."""
from pathlib import Path
from tempfile import TemporaryDirectory
import patch_resolution_custom
import patch_optimization_v1
import patch_smart_performance

with TemporaryDirectory() as temp:
    root = Path(temp)
    java = root / 'app/src/main/java/git/artdeell/dnbootstrap'
    java.mkdir(parents=True)
    here = Path(__file__).parent
    (java/'CarlSettingsActivity.java').write_bytes((here/'CarlSettingsActivity.java').read_bytes())
    (java/'CarlMenuActivity.java').write_text('''
        addButton(column, "CONFIGURAÇÕES: TELA / GRÁFICOS / .NET", () -> openSettings());
        addText(column, "Configure resolução, tela, motor gráfico e compatibilidade .NET "
                + "antes de iniciar o jogo.", 13, Color.LTGRAY);
    private void chooseRenderScale() { int x=1; }
    private void carlLaunchGame() {
        if (busy) return;
        // The .NET 10 launcher validation must survive the smart UI rewrite.
        CarlRuntimeSupport.requiredMajor(CarlRuntimeSupport.gameDir(this));
        startActivity(new Intent(this, AssetsCheckActivity.class));
    }
    private void chooseFolder() { }
''')
    (java/'MainActivity.java').write_text('''
        float carlRenderScale = getSharedPreferences("carl_perf", MODE_PRIVATE)
                .getFloat("render_scale", 1.0f);
        if (carlRenderScale < 0.99f) {
            final float scale = Math.max(0.5f, Math.min(1.0f, carlRenderScale));
                    int bufW = Math.max(320, Math.round(viewW * scale));
                    int bufH = Math.max(180, Math.round(viewH * scale));
        surfaceView.getHolder().addCallback(new NativeSurfaceListener());
        CarlTelemetry.attach(this, surfaceView);
        CarlTelemetry.detach(this);
''')
    (java/'DotnetStarter.java').write_text('''
        int carlExitCode = MainActivity.runDotnet(selectedRuntime.getAbsolutePath(),
                trueVsDir.getAbsolutePath());
''')
    (java/'CarlTelemetry.java').write_bytes((here/'CarlTelemetry.java').read_bytes())
    (java/'CarlGraphicsPackages.java').write_bytes((here/'CarlGraphicsPackages.java').read_bytes())
    # Telemetry patch runs before optimizer; insert its UI snippets into fixture.
    settings = java/'CarlSettingsActivity.java'
    settings.write_text(settings.read_text().replace(
        '        text(col, "MOTOR GRÁFICO", 18, 0xff63dfbf);',
        '        text(col, "MONITOR DE DESEMPENHO", 18, 0xff63dfbf);\n'
        '        text(col, "MOTOR GRÁFICO", 18, 0xff63dfbf);'))
    patch_resolution_custom.patch(root)
    patch_optimization_v1.patch(root)
    patch_smart_performance.patch(root)
    result = settings.read_text()
    main = (java/'MainActivity.java').read_text()
    menu = (java/'CarlMenuActivity.java').read_text()
    smart = (java/'CarlOptimization.java').read_text()
    telem = (java/'CarlTelemetry.java').read_text()
    starter = (java/'DotnetStarter.java').read_text()
    assert 'Desempenho inteligente: ATIVADO' in result
    assert 'Vulkan e Zink desativados' in result
    assert 'Perfil de memória' not in result
    assert 'Perfil: mínimo GPU' not in result
    assert 'Selecionar motor gráfico' not in result
    assert 'customResolution(' not in result
    assert result.count('Desempenho inteligente: ATIVADO') == 1
    assert 'chooseCarlMemory(' not in result
    assert 'CarlOptimization.currentScale(this)' in main
    # Safe default: no adaptive scale or .NET GC override unless explicitly enabled.
    assert 'getProperty("mode", "off")' in smart
    assert 'getProperty("scale", "1.0")' in smart
    assert 'DEFAULT_SCALE = 1.0f' in smart
    assert 'return SCALES.length - 1' in smart
    assert '.getFloat("render_scale", 1.0f)' in smart
    assert 'if (!enabled(base) || runtimeMajor < 10)' in smart
    assert 'final boolean useCustom = false;' in main
    assert 'CarlOptimization.startWatch(this);' in main
    assert 'CarlOptimization.stopWatch();' in main
    assert 'frameCountOrMinusOne()' in telem
    assert 'return "angle_gl"; // OpenGL only' in (java/'CarlGraphicsPackages.java').read_text()
    assert 'chooseRenderScale' not in menu
    assert 'private void carlLaunchGame() {' in menu
    assert 'CarlRuntimeSupport.requiredMajor(' in menu
    assert 'CarlOptimization.apply(appDirs.base, perfMajor)' in starter
    assert '.getCurrentThermalStatus()' in smart
    assert 'next launch' in smart.lower()
    assert 'setFixedSize' not in smart  # No unsafe mid-session EGL resize
    try:
        patch_smart_performance.patch(root)
        raise AssertionError('Patch should reject second application')
    except RuntimeError:
        pass
print('SMART PERF v1 integration fixture: PASS')
