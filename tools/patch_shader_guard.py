#!/usr/bin/env python3
"""Use after patch_overlay_options.py. Conservative shader startup workaround."""
from pathlib import Path
import argparse, shutil

def patch(root):
    package = root / 'app/src/main/java/git/artdeell/dnbootstrap'
    main = package / 'MainActivity.java'
    settings = package / 'CarlSettingsActivity.java'
    shutil.copyfile(Path(__file__).with_name('CarlShaderSafe.java'),package/'CarlShaderSafe.java')
    def once(path,old,new):
        d=path.read_text('utf8')
        if d.count(old)!=1: raise RuntimeError(f'{path}: required anchor not found uniquely: {old[:100]}')
        path.write_text(d.replace(old,new,1),'utf8')
    once(main,'            CarlTurbo.onGameThread();',
        '            CarlShaderSafe.prepare(this);\n            CarlDiagnostics.prepareOpenGlDebugForRun(this);\n            CarlTurbo.onGameThread();')
    once(main,
         '        if (carlOverlayToggle != null) carlOverlayToggle.setVisibility(View.VISIBLE);',
         '        if (carlOverlayToggle != null) carlRefreshOverlayToggle();')
    once(settings,'        text(col, "TURBO AGRESSIVO", 18, 0xff63dfbf);',
         '''        text(col, "SHADERS: COMPATIBILIDADE ANDROID", 18, 0xff63dfbf);
        button(col, pref().getBoolean("shader_safe_mode", false)
                ? "Shader seguro: ATIVADO" : "Shader seguro: DESATIVADO", () -> {
            boolean next = !pref().getBoolean("shader_safe_mode", false);
            pref().edit().putBoolean("shader_safe_mode", next).apply();
            toast(next ? "Perfil seguro ligado; reinicie o jogo" : "Restaurar sombras/SSAO na próxima inicialização");
            recreate();
        });
        text(col, "Compatibilidade experimental para céu preto e falhas de sombras: quando possível, "
                + "desliga sombra dinâmica e SSAO ANTES de abrir o jogo. Faz backup dos valores para "
                + "restauração. NÃO repara shader GLSL de nuvens, que pode continuar com artefatos.",
                13, Color.LTGRAY);
        text(col, CarlShaderSafe.lastFailures(this), 12, Color.LTGRAY);
        text(col, "TURBO AGRESSIVO", 18, 0xff63dfbf);''')
    print('CARLBOOTSTRAP shader startup guard: PASS')

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('upstream',type=Path)
    patch(p.parse_args().upstream)
