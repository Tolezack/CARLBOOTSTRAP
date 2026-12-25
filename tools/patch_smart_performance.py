#!/usr/bin/env python3
"""One automatic performance mode on top of tested PERF v1 scaffolding.

No Mesa/Vulkan/Zink changes, no SystemUI kills or dangerous RAM cleaners.
Applied after patch_optimization_v1.py.
"""
from pathlib import Path
import argparse
import shutil


def once(path: Path, old: str, new: str):
    s = path.read_text('utf-8')
    n = s.count(old)
    if n != 1:
        raise RuntimeError(f'{path}: expected one anchor, got {n}: {old[:120]!r}')
    path.write_text(s.replace(old, new, 1), 'utf-8')


def replace_range(path: Path, start: str, end: str, replacement: str):
    s = path.read_text('utf-8')
    if s.count(start) != 1 or s.count(end) != 1:
        raise RuntimeError(f'{path}: missing/duplicate range boundary: {start[:75]}')
    a = s.index(start)
    b = s.index(end, a)
    path.write_text(s[:a] + replacement + s[b:], 'utf-8')


def patch(root: Path):
    java = root / 'app/src/main/java/git/artdeell/dnbootstrap'
    settings = java / 'CarlSettingsActivity.java'
    main = java / 'MainActivity.java'
    menu = java / 'CarlMenuActivity.java'
    telemetry = java / 'CarlTelemetry.java'
    starter = java / 'DotnetStarter.java'
    for path in (settings, main, menu, telemetry, starter):
        if not path.is_file():
            raise RuntimeError(f'Expected upstream class not found: {path}')

    shutil.copy2(Path(__file__).with_name('CarlOptimization.java'), java / 'CarlOptimization.java')

    # Keep diagnostics while removing manual performance / renderer selections.
    current = settings.read_text('utf-8')
    diag_a = '        text(col, "MONITOR DE DESEMPENHO", 18, 0xff63dfbf);'
    diag_b = '        text(col, "MOTOR GRÁFICO", 18, 0xff63dfbf);'
    if current.count(diag_a) != 1 or current.count(diag_b) != 1:
        raise RuntimeError('Telemetry section missing')
    diagnostics = current[current.index(diag_a):current.index(diag_b)]
    diagnostics = diagnostics.replace('"MONITOR DE DESEMPENHO"', '"DIAGNÓSTICO (OPCIONAL)"')
    replace_range(settings,
        '        text(col, "RESOLUÇÃO E DESEMPENHO", 18, 0xff63dfbf);',
        '        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);',
        '''        text(col, "DESEMPENHO", 18, 0xff63dfbf);
        button(col, CarlOptimization.enabled(getFilesDir())
                ? "Desempenho inteligente: ATIVADO" : "Desempenho inteligente: DESATIVADO", () -> {
            boolean next = !CarlOptimization.enabled(getFilesDir());
            try {
                CarlOptimization.setEnabled(getFilesDir(), next);
                toast(next ? "Modo inteligente ligado; reinicie o jogo" :
                        "Modo inteligente desligado; reinicie o jogo");
                recreate();
            } catch (IOException e) {
                new AlertDialog.Builder(this).setTitle("Erro nas configurações")
                        .setMessage(e.toString()).setPositiveButton("OK", null).show();
            }
        });
        text(col, CarlOptimization.status(getFilesDir()), 13, Color.LTGRAY);
        text(col, "O único modo ajusta automaticamente a resolução entre partidas "
                + "usando FPS real, RAM livre e temperatura, sem recriar o OpenGL "
                + "durante o jogo. Em .NET 10, reduz a retenção de RAM do GC. "
                + "Não fecha aplicativos, não mata a interface Android e não altera saves.",
                13, Color.LTGRAY);
        text(col, "RENDERIZADOR", 18, 0xff63dfbf);
        text(col, "OpenGL atual (único renderizador). Vulkan e Zink desativados.",
                13, Color.LTGRAY);
''' + diagnostics)
    replace_range(settings, '    private void applyScale(float scale) {',
                  '    private void updateRuntime() {', '')
    once(settings, '"Configurações • as alterações gráficas valem na próxima inicialização"',
         '"Configurações • o modo inteligente aprende entre inicializações"')

    # The responsive v3 launcher owns its Settings tab. Do not restore the
    # separate-Activity button or inject legacy navigation controls.
    menu_source = menu.read_text('utf-8')
    if "CARLBOOTSTRAP landscape launcher UI v3" in menu_source:
        if ("buildSettingsPage()" not in menu_source
                or "CarlOptimization.enabled(getFilesDir())" not in menu_source
                or "CarlOptimization.setEnabled(getFilesDir(), next)" not in menu_source):
            raise RuntimeError("Responsive launcher lost its embedded performance settings")
        print("SMART PERF: keeping v3 launcher navigation; settings remain inside the Settings tab")
    else:
        # Preserve compatibility with the old single-column launcher.
        once(menu, '"CONFIGURAÇÕES: TELA / GRÁFICOS / .NET"', '"CONFIGURAÇÕES"')
        once(menu, '"Configure resolução, tela, motor gráfico e compatibilidade .NET "',
             '"Configure desempenho inteligente, tela e compatibilidade .NET "')
        resolution_start = '    private void chooseRenderScale() {'
        folder_start = '    private void chooseFolder() {'
        launcher_start = '    private void carlLaunchGame() {'
        if (menu_source.count(resolution_start) != 1
                or menu_source.count(folder_start) != 1
                or menu_source.count(launcher_start) != 1):
            raise RuntimeError('Cannot locate the legacy resolution selector and launcher exactly once')
        region = menu_source[menu_source.index(resolution_start):menu_source.index(folder_start)]
        if region.count(launcher_start) != 1:
            raise RuntimeError('carlLaunchGame was moved out of the resolution block; refuse unsafe deletion')
        # Preserve the entire method, including the .NET 10 runtime check.
        launcher_method = region[region.index(launcher_start):]
        replace_range(menu, resolution_start, folder_start, launcher_method)

    # Ignore old custom/manual scale and keep original SurfaceView path.
    once(main,
         '''        float carlRenderScale = getSharedPreferences("carl_perf", MODE_PRIVATE)
                .getFloat("render_scale", 1.0f);''',
         '''        float carlRenderScale = CarlOptimization.currentScale(this);''')
    once(main, '''        final boolean useCustom = carlPrefsRes.getBoolean("use_custom", false);''',
         '''        final boolean useCustom = false; // SMART: only one automatic mode''')
    once(main,
         '        CarlTelemetry.attach(this, surfaceView);',
         '''        CarlTelemetry.attach(this, surfaceView);
        CarlOptimization.startWatch(this);''')
    once(main,
         '        CarlTelemetry.detach(this);',
         '''        CarlOptimization.stopWatch();
        CarlTelemetry.detach(this);''')

    once(telemetry,
         '    private static native long nativeFrames();',
         '''    private static native long nativeFrames();
    /** FPS sampler for smart mode, even when the optional HUD is disabled. */
    public static long frameCountOrMinusOne() {
        try { return nativeFrames(); }
        catch (UnsatisfiedLinkError | SecurityException e) { return -1; }
    }''')
    graphics = java / 'CarlGraphicsPackages.java'
    once(graphics,
         """    public static String requested(Activity a) {
        String id=a.getSharedPreferences("carl_graphics",0).getString("backend","angle_gl");
        return bundled(a,id)?id:"angle_gl";
    }""",
         """    public static String requested(Activity a) {
        return "angle_gl"; // OpenGL only, ignore previous experimental preference
    }""")
    # The old v1 background memory watcher is obsolete; adaptive monitor is in :game.
    once(starter,
         '''        if (perfMajor >= 10) CarlOptimization.startMemoryWatch();''',
         '''        // SMART PERF watches the real :game process after the SurfaceView is ready.''')
    print('SMART PERF v1: single auto mode, OpenGL only, delayed adaptive resolution, .NET10 GC')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('upstream', type=Path)
    patch(parser.parse_args().upstream.resolve())
