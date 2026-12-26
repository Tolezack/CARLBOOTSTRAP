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
        "UploadMesh", "GetRainMapHeightAt", "IsPointOccluded",
        "CameraMatrixOriginf", "GLDepthMask(false)", "IClientGameCalendar",
        "SunPositionNormalized", "DayLightStrength", "LoadModConfig<CarlShadowsConfig>",
        "StoreModConfig", "carlshadows.json", "ShadowOpacity", "Enabled",
    ):
        assert token in source, f"missing renderer feature: {token}"

    register_pos = source.index('RegisterMemoryShaderProgram("carlshadows", _program)')
    compile_pos = source.index("_program.Compile()")
    assert register_pos < compile_pos, "register the in-memory shader before compiling it"
    assert "_hasGeneratedAtLeastOnce" in source, "night-time empty mesh must not rebuild every frame"
    assert "player.Pos.Dimension != 0" in source, "height-map projection must skip non-main dimensions"
    assert "sunY * distance" in source, "occlusion rays must follow the real sun vector"
    assert "Math.Sin(phase)" not in source, "do not synthesize sun direction from clock time"
    assert "verticalSlope" not in source, "do not use the old artificial solar elevation"

    assert "carlbootstrap-mods/CarlShadows" in installer
    assert "installCarlShadowsLocally" in installer
    assert 'templates.parent / "mods" / "CarlShadows"' in patcher
    assert 'assets / "carlbootstrap-mods" / "CarlShadows"' in patcher

    ast.parse((ROOT / "patch_folder_menu.py").read_text(encoding="utf-8"))
    print("PASS: CARL Shadows code mod metadata, renderer and direct local folder installer")


if __name__ == "__main__":
    main()
