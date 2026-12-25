#!/usr/bin/env python3
# Reversible ARM64 runtime render scale and native optimization.
# Run after patch_folder_menu.py; no upstream code distributed.
from pathlib import Path
import argparse


def patch_once(path, old, new):
    text = path.read_text(encoding='utf-8')
    count = text.count(old)
    if count != 1:
        raise RuntimeError(f'{path}: expected 1 occurrence of patch anchor, found {count}; inspect upstream before proceeding')
    path.write_text(text.replace(old, new, 1), encoding='utf-8')


def patch(root):
    java = root / 'app/src/main/java/git/artdeell/dnbootstrap'
    main = java / 'MainActivity.java'
    menu = java / 'CarlMenuActivity.java'
    cmake = root / 'app/src/main/cpp/CMakeLists.txt'
    for path in (main, menu, cmake):
        if not path.is_file():
            raise RuntimeError(f'Missing source: {path}')

    # SurfaceView has a dedicated pixel buffer. Its physical width/height in the
    # layout remain unchanged; the underlying buffer is scaled up by Android.
    # 100% is untouched. 85% and 75% are *experimental*: test touch and shaders.
    patch_once(main,
        '        surfaceView.getHolder().addCallback(new NativeSurfaceListener());',
        '''        // CARLBOOTSTRAP: user-selected internal resolution (independent of touch overlay).
        float carlRenderScale = getSharedPreferences("carl_perf", MODE_PRIVATE)
                .getFloat("render_scale", 1.0f);
        if (carlRenderScale < 0.99f) {
            final float scale = Math.max(0.5f, Math.min(1.0f, carlRenderScale));
            surfaceView.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                private int lastBufferW = -1;
                private int lastBufferH = -1;
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                        int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    int viewW = right - left;
                    int viewH = bottom - top;
                    if (viewW <= 0 || viewH <= 0) return;
                    int bufW = Math.max(320, Math.round(viewW * scale));
                    int bufH = Math.max(180, Math.round(viewH * scale));
                    if (bufW != lastBufferW || bufH != lastBufferH) {
                        lastBufferW = bufW;
                        lastBufferH = bufH;
                        surfaceView.getHolder().setFixedSize(bufW, bufH);
                        android.util.Log.i("CARLBOOTSTRAP", "Surface buffer "
                                + bufW + "x" + bufH + " (scale " + scale + ")");
                    }
                }
            });
        }
        surfaceView.getHolder().addCallback(new NativeSurfaceListener());''')

    # UI v3 keeps display/runtime/performance controls in the launcher's Settings tab.
    menu_source = menu.read_text(encoding='utf-8')
    if "CARLBOOTSTRAP landscape launcher UI v3" in menu_source:
        if ("buildSettingsPage()" not in menu_source
                or "CarlRuntimeInstaller.ensureRuntime" not in menu_source
                or "CarlOptimization.setEnabled" not in menu_source):
            raise RuntimeError("Responsive launcher lost its in-tab settings controls")
        print("CARLBOOTSTRAP v3 menu: performance controls are embedded in the Settings tab")
    else:
        # Compatibility for the older single-column launcher template.
        patch_once(menu,
            '''        addButton(column, "IMPORTAR PASTA MODIFICADA PARA vs/", this::chooseFolder);''',
            '''        addButton(column, "RESOLUÇÃO INTERNA (FPS / GPU)", this::chooseRenderScale);
        addText(column, "100% = imagem original. 85% / 75% = menos pixels na GPU, "
                + "mas pode reduzir a nitidez e alterar o tamanho de alguns elementos. "
                + "Feche o jogo e abra novamente para aplicar. Se algo falhar, volte para 100%.",
                13, Color.LTGRAY);
        addButton(column, "IMPORTAR PASTA MODIFICADA PARA vs/", this::chooseFolder);''')

        patch_once(menu,
            '''    private void chooseFolder() {''',
            '''    private void chooseRenderScale() {
        if (busy) return;
        final String[] choices = {"100% (original / seguro)", "85% (equilibrado)", "75% (FPS / experimental)"};
        final float[] scales = {1.0f, 0.85f, 0.75f};
        float saved = getSharedPreferences("carl_perf", MODE_PRIVATE)
                .getFloat("render_scale", 1.0f);
        int selected = saved < 0.80f ? 2 : (saved < 0.92f ? 1 : 0);
        new AlertDialog.Builder(this)
                .setTitle("CARLBOOTSTRAP — resolução interna")
                .setSingleChoiceItems(choices, selected, (dialog, which) -> {
                    getSharedPreferences("carl_perf", MODE_PRIVATE).edit()
                            .putFloat("render_scale", scales[which]).apply();
                    dialog.dismiss();
                    status.setText("Resolução: " + choices[which]
                            + "\\nReinicie o jogo para aplicar. Para voltar, escolha 100%.");
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void chooseFolder() {''')

    cmake_content=cmake.read_text(encoding='utf-8')
    if 'CARLBOOTSTRAP_NATIVE_O2' in cmake_content:
        raise RuntimeError('Optimization already present in CMake file')
    cmake.write_text(cmake_content + '''
# CARLBOOTSTRAP_NATIVE_O2: optimize native GLFW and the Android .NET host
# in the testable, debug-signed APK. This does not rebuild Vintage Story C#.
# Target-specific -O2 overrides the NDK Debug -O0; keep debug symbols/logs.
if(CMAKE_BUILD_TYPE STREQUAL "Debug")
    target_compile_options(${CMAKE_PROJECT_NAME} PRIVATE -O2)
    if(TARGET glfw)
        target_compile_options(glfw PRIVATE -O2)
    endif()
endif()
''', encoding='utf-8')
    print('CARLBOOTSTRAP optimizations patched: 100%/85%/75% renderer option; native Debug -O2')
    print('WARNING: Android SurfaceView scaling was not device-tested. Default remains 100%.')


if __name__ == '__main__':
    ap=argparse.ArgumentParser()
    ap.add_argument('upstream', type=Path)
    a=ap.parse_args()
    patch(a.upstream.resolve())
