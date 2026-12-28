#!/usr/bin/env python3
"""Install the runtime GLSL compatibility content mod and expose its toggle in the original UI."""
from pathlib import Path
import argparse
import re
import shutil


def once(path: Path, old: str, new: str) -> None:
    data = path.read_text("utf-8")
    if data.count(old) != 1:
        raise RuntimeError(f"{path}: required anchor not found uniquely: {old[:100]}")
    path.write_text(data.replace(old, new, 1), "utf-8")


def patch(root: Path) -> None:
    package = root / "app/src/main/java/git/artdeell/dnbootstrap"
    main = package / "MainActivity.java"
    menu = package / "CarlMenuActivity.java"
    tools_dir = Path(__file__).resolve().parent

    for name in ("CarlModSanitizer.java", "CarlShaderSafe.java", "CarlShaderPatcher.java"):
        shutil.copyfile(tools_dir / name, package / name)

    once(main, "            CarlTurbo.onGameThread();",
         "            CarlModSanitizer.prepare(this);\n            CarlShaderSafe.prepare(this);\n            CarlDiagnostics.prepareOpenGlDebugForRun(this);\n            CarlTurbo.onGameThread();")
    once(main,
         "        if (carlOverlayToggle != null) carlOverlayToggle.setVisibility(View.VISIBLE);",
         "        if (carlOverlayToggle != null) carlRefreshOverlayToggle();")

    source = menu.read_text("utf-8")
    pattern = re.compile(
        r'        boolean shaderSafe = getSharedPreferences\("carl_perf", MODE_PRIVATE\)\s*'
        r'\.getBoolean\("shader_safe_mode", false\);\s*'
        r'        addButton\(graphics, "COMPATIBILIDADE SOMBRAS / SSAO: ".*?'
        r'        addText\(graphics, "Este perfil só reduz sombras e SSAO\.[^\n]*\n',
        re.DOTALL,
    )
    replacement = '''        boolean shaderSafe = getSharedPreferences("carl_perf", MODE_PRIVATE)
                .getBoolean("shader_safe_mode", false);
        addButton(graphics, "CORREÇÃO GLSL: " + (shaderSafe ? "ATIVADA" : "DESATIVADA"), () -> {
            boolean next = !getSharedPreferences("carl_perf", MODE_PRIVATE)
                    .getBoolean("shader_safe_mode", false);
            getSharedPreferences("carl_perf", MODE_PRIVATE).edit()
                    .putBoolean("shader_safe_mode", next).apply();
            message(next
                    ? "Correção GLSL ativada. Reinicie o jogo para gerar o mod de compatibilidade."
                    : "Correção GLSL desativada. O mod gerado será removido na próxima preparação.");
            showPage(PAGE_SETTINGS);
        });
        addText(graphics, "Gera um mod local para corrigir incompatibilidades GLSL de céu, céu noturno, "
                + "objetos celestes, mapa de nuvens e interfaces de sombras. Não reduz a qualidade "
                + "de sombras nem SSAO e não substitui os arquivos originais do Vintage Story.", 11, TEXT_MUTED);
        addText(graphics, CarlShaderSafe.lastFailures(this), 10, TEXT_MUTED);
'''
    source, count = pattern.subn(replacement, source, count=1)
    if count != 1:
        raise RuntimeError("Não encontrei exatamente uma seção antiga de compatibilidade sombras/SSAO no menu.")
    menu.write_text(source, "utf-8")
    print("CARLBOOTSTRAP GLSL compatibility toggle integrated into original landscape settings page.")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("upstream", type=Path)
    patch(ap.parse_args().upstream)
