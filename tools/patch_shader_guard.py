#!/usr/bin/env python3
"""Install the runtime GLSL compatibility content mod before game startup."""
from pathlib import Path
import argparse, shutil

def patch(root):
    package = root / 'app/src/main/java/git/artdeell/dnbootstrap'
    main = package / 'MainActivity.java'
    settings = package / 'CarlSettingsActivity.java'
    tools_dir = Path(__file__).resolve().parent

    shutil.copyfile(tools_dir / 'CarlShaderSafe.java', package / 'CarlShaderSafe.java')
    shutil.copyfile(tools_dir / 'CarlShaderPatcher.java', package / 'CarlShaderPatcher.java')

    def once(path, old, new):
        data = path.read_text('utf8')
        if data.count(old) != 1:
            raise RuntimeError(f'{path}: required anchor not found uniquely: {old[:100]}')
        path.write_text(data.replace(old, new, 1), 'utf8')

    once(main, '            CarlTurbo.onGameThread();',
        '            CarlShaderSafe.prepare(this);\n            CarlTurbo.onGameThread();')
    once(main,
         '        if (carlOverlayToggle != null) carlOverlayToggle.setVisibility(View.VISIBLE);',
         '        if (carlOverlayToggle != null) carlRefreshOverlayToggle();')
    once(settings, '        text(col, "TURBO AGRESSIVO", 18, 0xff63dfbf);',
         '''        text(col, "SHADERS: COMPATIBILIDADE GLSL", 18, 0xff63dfbf);
        button(col, pref().getBoolean("shader_safe_mode", true)
                ? "Correção GLSL: ATIVADA" : "Correção GLSL: DESATIVADA", () -> {
            boolean next = !pref().getBoolean("shader_safe_mode", true);
            pref().edit().putBoolean("shader_safe_mode", next).apply();
            toast(next ? "Correção GLSL ativada; reinicie o jogo"
                    : "Correção GLSL desativada; reinicie o jogo");
            recreate();
        });
        text(col, "Gera um mod de conteúdo local para corrigir as interfaces GLSL de céu, "
                + "céu noturno, mapa de nuvens, objetos celestes e shaders de iluminação. "
                + "Não reduz shadowMapQuality nem ssaoQuality e não altera os arquivos originais. "
                + "O shader do céu usa valores neutros de sombra; terreno e entidades mantêm "
                + "seus cálculos normais de sombras.", 13, Color.LTGRAY);
        text(col, CarlShaderSafe.lastFailures(this), 12, Color.LTGRAY);
        text(col, "TURBO AGRESSIVO", 18, 0xff63dfbf);''')
    print('CARLBOOTSTRAP GLSL compatibility mod patch: PASS')

if __name__ == '__main__':
    p = argparse.ArgumentParser()
    p.add_argument('upstream', type=Path)
    patch(p.parse_args().upstream)
