#!/usr/bin/env python3
"""Regression checks for native shadow quality and the CARL Shadows config."""
from pathlib import Path
import ast
import json

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent


def read(path: str) -> str:
    return (REPO / path).read_text(encoding="utf-8")


def main() -> None:
    native = read("tools/CarlNativeShadows.java")
    menu = read("tools/CarlMenuActivity.java")
    patcher = read("tools/patch_folder_menu.py")
    workflow = read(".github/workflows/android-arm64.yml")
    mod = read("mods/CarlShadows/src/CarlShadowsModSystem.cs")
    info = json.loads(read("mods/CarlShadows/modinfo.json"))

    for token in ("shadowMapQuality", "intSettings", "CarlJson5.parseObject",
                  "ATOMIC_MOVE", ".carlbootstrap-shadow-backup",
                  "DESATIVADAS", "MUITO ALTA"):
        assert token in native, f"missing native shadow setting behavior: {token}"

    assert "SOMBRAS DINÂMICAS:" in menu
    assert "chooseNativeShadowQuality" in menu
    assert "SMAA é anti-serrilhamento separado" in menu
    assert "Desativadas (0)" in menu and "Muito alta (4)" in menu
    assert "SMAA" not in native and "ssaoQuality" not in native
    assert "CarlNativeShadows.java" in patcher
    assert "CarlNativeShadows" in patcher

    for token in ("LoadModConfig<CarlShadowsConfig>", "StoreModConfig",
                  "carlshadows.json", "ShadowOpacity", "Enabled", "_shadowOpacity"):
        assert token in mod, f"missing CARL Shadows config behavior: {token}"
    assert info["dependencies"]["game"] == "1.22.8"
    assert "terrain" in info["description"].lower()

    assert "test_native_shadows.py" in workflow
    ast.parse((ROOT / "patch_folder_menu.py").read_text(encoding="utf-8"))
    print("PASS: native shadowMapQuality is independent from SMAA/SSAO and CARL Shadows config is exposed")


if __name__ == "__main__":
    main()
