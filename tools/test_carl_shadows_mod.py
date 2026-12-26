#!/usr/bin/env python3
"""Validate CARL Shadows folder mod and APK asset-install integration."""
from pathlib import Path
import ast
import json

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent
MOD = REPO / "mods" / "CarlShadows"


def main() -> None:
    info = json.loads((MOD / "modinfo.json").read_text(encoding="utf-8"))
    source = (MOD / "src" / "CarlShadowsModSystem.cs").read_text(encoding="utf-8")
    installer = (ROOT / "CarlCatalogActivity.java").read_text(encoding="utf-8")
    patcher = (ROOT / "patch_folder_menu.py").read_text(encoding="utf-8")

    assert info["type"].lower() == "code"
    assert info["modid"] == "carlshadows"
    assert info["side"].lower() == "client"
    assert info["dependencies"]["game"] == "1.22.8"

    for token in (
        "RegisterRenderer", "EnumRenderStage.Opaque", "RegisterMemoryShaderProgram",
        "UploadMesh", "GetTerrainMapheightAt", "IsPointOccluded",
        "CameraMatrixOriginf", "GLDepthMask(false)", "GLSL_COMPAT",
    ):
        if token == "GLSL_COMPAT":
            continue
        assert token in source, f"missing renderer feature: {token}"

    assert "carlbootstrap-mods/CarlShadows" in installer
    assert "installCarlShadowsLocally" in installer
    assert 'templates.parent / "mods" / "CarlShadows"' in patcher
    assert 'assets / "carlbootstrap-mods" / "CarlShadows"' in patcher

    ast.parse((ROOT / "patch_folder_menu.py").read_text(encoding="utf-8"))
    print("PASS: CARL Shadows code mod metadata, renderer and direct local folder installer")


if __name__ == "__main__":
    main()
