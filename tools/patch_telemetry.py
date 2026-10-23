#!/usr/bin/env python3
"""Real GLFW eglSwapBuffers counter + opt-in CARLBOOTSTRAP in-game telemetry HUD."""
from pathlib import Path
import argparse
import shutil

def once(p, old, new):
    data = p.read_text(encoding='utf-8')
    if data.count(old) != 1:
        raise RuntimeError(f'{p}: expected 1 anchor, found {data.count(old)}: {old[:120]}')
    p.write_text(data.replace(old,new,1),encoding='utf-8')

def patch(root):
    java = root/'app/src/main/java/git/artdeell/dnbootstrap'
    main = java/'MainActivity.java'
    settings = java/'CarlSettingsActivity.java'
    egl = root/'app/src/main/cpp/glfw34/src/egl_context.c'
    if not egl.exists():
        raise RuntimeError('GLFW submodule missing egl_context.c; run git clone --recurse-submodules')
    shutil.copy2(Path(__file__).with_name('CarlTelemetry.java'), java/'CarlTelemetry.java')
    once(main,
         '        surfaceView.getHolder().addCallback(new NativeSurfaceListener());',
         '''        surfaceView.getHolder().addCallback(new NativeSurfaceListener());
        // This HUD stays inside the game Activity. No global overlay permission.
        CarlTelemetry.attach(this, surfaceView);''')
    once(main,
         '    private void handleZipIntent(Intent intent) {',
         '''    @Override protected void onDestroy() {
        CarlTelemetry.detach(this);
        super.onDestroy();
    }

    private void handleZipIntent(Intent intent) {''')
    once(settings,
         '        button(col, "Selecionar motor gráfico", this::graphicsDialog);',
         """        button(col, "Selecionar motor gráfico", this::graphicsDialog);
        button(col, "Abrir repositórios gráficos existentes", () ->
                CarlGraphicsPackages.openSources(this));""")
    once(settings,
         '        text(col, "MOTOR GRÁFICO", 18, 0xff63dfbf);',
         '''        text(col, "MONITOR DE DESEMPENHO", 18, 0xff63dfbf);
        button(col, pref().getBoolean("show_telemetry", false)
                ? "Desativar painel de FPS / CPU / GPU" : "Ativar painel de FPS / CPU / GPU", () -> {
            boolean enabled = !pref().getBoolean("show_telemetry", false);
            pref().edit().putBoolean("show_telemetry", enabled).apply();
            toast(enabled ? "Monitor ativado. Abra o jogo novamente." :
                    "Monitor desativado. Abra o jogo novamente.");
            recreate();
        });
        button(col, pref().getBoolean("telemetry_detailed", true)
                ? "HUD: completo (FPS, GPU, motor, CPU, RAM, buffer)" :
                  "HUD: compacto (FPS, RAM, motor)", () -> {
            boolean detailed = !pref().getBoolean("telemetry_detailed", true);
            pref().edit().putBoolean("telemetry_detailed", detailed).apply();
            recreate();
        });
        text(col, "FPS medido pelos buffers apresentados pelo GLFW/EGL, não pela "
                + "frequência da tela. CPU e RAM são do processo CARLBOOTSTRAP. "
                + "Motor solicitado não comprova backend ativo; GPU/GL mostra o "
                + "GL_RENDERER do contexto, quando disponível.", 13, Color.LTGRAY);
        text(col, "MOTOR GRÁFICO", 18, 0xff63dfbf);''')
    # Native GLFW instrumentation. The counter only increments on successful eglSwapBuffers.
    once(egl,
         '#include <assert.h>',
         '''#include <assert.h>
#if defined(__ANDROID__)
#include <jni.h>
#include <stdatomic.h>
// CARLBOOTSTRAP instrumentation: no sampling on Android UI thread.
static _Atomic unsigned long long carl_presented_frames = 0;
static _Atomic int carl_gl_name_ready = 0;
static char carl_gl_name[192] = "";

JNIEXPORT jlong JNICALL
Java_git_artdeell_dnbootstrap_CarlTelemetry_nativeFrames(JNIEnv* env, jclass cls)
{
    (void) env; (void) cls;
    return (jlong) atomic_load_explicit(&carl_presented_frames, memory_order_relaxed);
}
JNIEXPORT jstring JNICALL
Java_git_artdeell_dnbootstrap_CarlTelemetry_nativeRenderer(JNIEnv* env, jclass cls)
{
    (void) cls;
    if (atomic_load_explicit(&carl_gl_name_ready, memory_order_acquire) != 2)
        return (*env)->NewStringUTF(env, "");
    return (*env)->NewStringUTF(env, carl_gl_name);
}
#endif''')
    once(egl,
         '    eglSwapBuffers(_glfw.egl.display, window->context.egl.surface);',
         '''    if (eglSwapBuffers(_glfw.egl.display, window->context.egl.surface))
    {
#if defined(__ANDROID__)
        atomic_fetch_add_explicit(&carl_presented_frames, 1, memory_order_relaxed);
        // Query the actual game context once; never claim GPU info from Build.HARDWARE.
        int expected = 0;
        if (atomic_compare_exchange_strong(&carl_gl_name_ready, &expected, 1))
        {
            const unsigned char* (*carl_get_string)(unsigned int) =
                (const unsigned char* (*)(unsigned int)) eglGetProcAddress("glGetString");
            const char* renderer = carl_get_string ? (const char*)carl_get_string(0x1F01) : NULL;
            const char* vendor = carl_get_string ? (const char*)carl_get_string(0x1F00) : NULL;
            if (renderer && renderer[0])
                snprintf(carl_gl_name, sizeof(carl_gl_name), "%s%s%s",
                    vendor ? vendor : "", vendor ? " / " : "", renderer);
            else
                snprintf(carl_gl_name, sizeof(carl_gl_name), "indisponível no contexto EGL");
            atomic_store_explicit(&carl_gl_name_ready, 2, memory_order_release);
        }
#endif
    }''')
    print('CARLBOOTSTRAP telemetry: in-app HUD and real GLFW EGL swap counter added')

if __name__ == '__main__':
    parser=argparse.ArgumentParser(); parser.add_argument('upstream',type=Path)
    patch(parser.parse_args().upstream.resolve())
