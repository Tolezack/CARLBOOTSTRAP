#!/usr/bin/env python3
"""Stage 1: prepare existing resolution and memory hooks for intelligent mode.
Apply only after patch_android_gc_world.py. No Mesa binaries or unsupported driver claims.
"""
from pathlib import Path
import argparse
import shutil


def once(path: Path, old: str, new: str):
    data=path.read_text('utf-8')
    if data.count(old) != 1:
        raise RuntimeError(f'{path}: expected one anchor, got {data.count(old)}: {old[:100]}')
    path.write_text(data.replace(old,new,1), 'utf-8')


def patch(root: Path):
    java=root/'app/src/main/java/git/artdeell/dnbootstrap'
    settings=java/'CarlSettingsActivity.java'
    starter=java/'DotnetStarter.java'
    if not (settings.is_file() and starter.is_file()):
        raise RuntimeError('Missing upstream Java sources. Apply previous patches before this one.')
    shutil.copy2(Path(__file__).with_name('CarlOptimization.java'),java/'CarlOptimization.java')
    once(settings,
         '''        button(col, "Resolução interna (100% / 85% / 75%)", this::renderScale);''',
         '''        button(col, "Resolução interna (100 / 85 / 75 / 60 / 50%)", this::renderScale);''')
    once(settings,
         '''        button(col, "Resolução personalizada (largura x altura)", this::customResolution);''',
         '''        button(col, "Resolução personalizada (largura x altura)", this::customResolution);
        button(col, "Perfil: baixo GPU 60% (experimental)", () -> applyScale(.60f));
        button(col, "Perfil: mínimo GPU 50% (experimental)", () -> applyScale(.50f));
        text(col, "60/50% reduzem os pixels do SurfaceView, não a quantidade de chunks. "
                + "Se a interface ou os toques falharem, volte para 100%.", 13, Color.LTGRAY);
        text(col, "MEMÓRIA DO .NET 10", 18, 0xff63dfbf);
        button(col, "Perfil de memória: " + carlProfileName(), this::chooseCarlMemory);
        text(col, "Padrão = sem alteração. Equilibrado / economia pedem ao GC .NET "
                + "para reter menos RAM; podem aumentar pausas de coleta. "
                + "Não há limite artificial de memória. Só afeta .NET 10.", 13, Color.LTGRAY);
        button(col, "Dicas para mundo normal", this::carlWorldTips);''')
    # Existing custom-resolution patch already replaced renderScale(). Extend it
    # while preserving the manual WxH selector at index 5.
    once(settings, 'final float[] values={1f,.85f,.75f};',
         'final float[] values={1f,.85f,.75f,.60f,.50f};')
    once(settings, 'String[] names=new String[4];', 'String[] names=new String[6];')
    once(settings, 'for(int i=0;i<3;i++) names[i]=', 'for(int i=0;i<5;i++) names[i]=')
    once(settings, 'names[3]="Personalizado (digitar tamanho)";',
         'names[5]="Personalizado (digitar tamanho)";')
    once(settings, 'int selected = pref().getBoolean("use_custom",false)?3 : v<.80f?2:v<.92f?1:0;',
         'int selected = pref().getBoolean("use_custom",false)?5 : '
         'v<.55f?4:v<.68f?3:v<.80f?2:v<.92f?1:0;')
    once(settings, 'if(which==3) customResolution();', 'if(which==5) customResolution();')
    once(settings,
         '''    private void graphicsDialog() {''',
         '''    private String carlProfileName() {
        String p = CarlOptimization.get(getFilesDir());
        return "lowmem".equals(p) ? "economia" : "balanced".equals(p)
                ? "equilibrado" : "padrão";
    }
    private void chooseCarlMemory() {
        final String[] labels = {"Padrão — sem alterações de GC",
                "Equilibrado — menos retenção de RAM",
                "Economia — mais coleta e possíveis pausas"};
        final String[] keys = {"original", "balanced", "lowmem"};
        new AlertDialog.Builder(this).setTitle("Memória do .NET 10")
                .setItems(labels, (d, which) -> {
                    try {
                        CarlOptimization.set(getFilesDir(), keys[which]);
                        toast("Memória: " + labels[which] + ". Reinicie o jogo.");
                        recreate();
                    } catch (IOException e) {
                        new AlertDialog.Builder(this).setTitle("Erro ao salvar")
                                .setMessage(e.toString()).setPositiveButton("OK", null).show();
                    }
                }).setNegativeButton("Cancelar", null).show();
    }
    private void carlWorldTips() {
        new AlertDialog.Builder(this).setTitle("Mundo normal: ajustes do Vintage Story")
                .setMessage("No menu do jogo, em Graphics, use o preset mínimo, "
                        + "distância de visão de 64 a 96 blocos, sombras e SSAO desligados, "
                        + "god rays e bloom desligados, poucas partículas e Optimize RAM "
                        + "no modo agressivo. Limite FPS a 30. Esses ajustes reduzem "
                        + "terreno, textura e iluminação: a resolução sozinha não faz isso. "
                        + "Faça backup dos mundos e desative mods pesados. "
                        + "Se continuar fechando, capture o novo logcat para identificar a causa.")
                .setPositiveButton("OK", null).show();
    }

    private void graphicsDialog() {''')
    once(settings,
         '''        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);''',
         '''        text(col, CarlOptimization.graphicsCapabilities(this), 13, Color.LTGRAY);
        text(col, "Vulkan/Zink estão em investigação; o APK atual preserva o "
                + "renderizador EGL/OpenGL que já funciona. Detectar Vulkan não "
                + "significa que Zink esteja instalado ou acelere o jogo.", 13, Color.LTGRAY);
        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);''')
    anchor='''        int carlExitCode = MainActivity.runDotnet(selectedRuntime.getAbsolutePath(),'''
    once(starter, anchor,
         '''        // CARLBOOTSTRAP PERF v1: apply before CoreCLR starts, only for .NET10.
        int perfMajor = CarlRuntimeSupport.requiredMajor(trueVsDir);
        CarlOptimization.apply(appDirs.base, perfMajor);
        if (perfMajor >= 10) CarlOptimization.startMemoryWatch();
''' + anchor)
    print('CARLBOOTSTRAP PERF stage 1: resolution and .NET10 hooks ready for SMART PERF stage 2')


if __name__ == '__main__':
    ap=argparse.ArgumentParser();ap.add_argument('upstream',type=Path)
    patch(ap.parse_args().upstream.resolve())
