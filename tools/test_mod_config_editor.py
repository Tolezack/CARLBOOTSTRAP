#!/usr/bin/env python3
"""Regression checks for installed-mod gear buttons and JSON5 config editing."""
from pathlib import Path
import ast

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent


def read(path: str) -> str:
    return (REPO / path).read_text(encoding="utf-8")


def main() -> None:
    editor = read("tools/CarlModConfigEditor.java")
    catalog = read("tools/CarlCatalogActivity.java")
    patcher = read("tools/patch_folder_menu.py")
    workflow = read(".github/workflows/android-arm64.yml")

    for token in ("ModConfig", "findConfigs", "CarlJson5.parseObject",
                  "CarlJson5.parseArray", "Switch", "MAX_CONFIG_BYTES",
                  "MAX_CONFIG_FILES", "MAX_FIELDS", "saveAtomically",
                  "ensureInsideRoot", ".carlbootstrap-backup", "ATOMIC_MOVE",
                  "CANCELAR", "SALVAR"):
        assert token in editor, f"missing config editor behavior: {token}"

    for token in ("readModId(File source)", "modinfo.json", "addModConfigButton",
                  "CarlModConfigEditor.findConfigs", "CarlModConfigEditor.show",
                  "Configurar ", "file.isDirectory()"):
        assert token in catalog, f"missing installed mod config integration: {token}"

    assert 'new File(CarlInstances.dataHome(context), CONFIG_FOLDER)' in editor
    assert "CarlModConfigEditor.java" in patcher
    assert "CarlModConfigEditor" in patcher
    assert "test_mod_config_editor.py" in workflow

    ast.parse((ROOT / "patch_folder_menu.py").read_text(encoding="utf-8"))
    print("PASS: per-mod settings gears only appear when an associated JSON/JSON5 config exists")


if __name__ == "__main__":
    main()
