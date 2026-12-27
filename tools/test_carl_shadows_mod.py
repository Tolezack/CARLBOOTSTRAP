#!/usr/bin/env python3
"""Validate CARL Shadows 0.4.0 renderer, private updater and safe installation."""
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
    menu = (ROOT / "CarlMenuActivity.java").read_text(encoding="utf-8")
    patcher = (ROOT / "patch_folder_menu.py").read_text(encoding="utf-8")

    assert info["type"].lower() == "code"
    assert info["modid"] == "carlshadows"
    assert info["side"].lower() == "client"
    assert info["version"] == "0.4.1"
    assert info["dependencies"]["game"] == "1.22.8"
    assert "terrain" in info["description"].lower()
    assert "native shadow-map pipeline" in info["description"].lower()

    for token in (
        "RegisterRenderer", "EnumRenderStage.Opaque", "RegisterMemoryShaderProgram",
        "UploadMesh", "GetRainMapHeightAt", "IsPointOccluded",
        "CameraMatrixOriginf", "GLDepthMask(false)", "IClientGameCalendar",
        "SunPositionNormalized", "DayLightStrength", "LoadModConfig<CarlShadowsConfig>",
        "StoreModConfig", "carlshadows.json", "ShadowOpacity", "Enabled",
        "ReloadShader += OnReloadShader", "NotifyShaderReload",
        "System.Threading.Interlocked.Increment", "CollectEntityShadows",
        "clientWorld.GetEntitiesAround", "new Vec3d(originX, originY, originZ)",
        "Entity[] nearbyEntities", "IsRendered",
        "SoftenShadowMask", "EvaluateEntityShadow", "SmoothStep",
    ):
        assert token in source, f"missing simulated-shadow feature: {token}"

    assert "LoadedEntities.Values" not in source, "avoid exposing Dictionary<> to Android mod compiler"
    register_pos = source.index("RegisterMemoryShaderProgram(shaderName, program)")
    compile_pos = source.index("program.Compile()")
    assert register_pos < compile_pos, "register the in-memory shader before compiling it"
    assert "_hasGeneratedAtLeastOnce" in source, "night-time empty mesh must not rebuild every frame"
    assert "player.Pos.Dimension != 0" in source, "height-map projection must skip non-main dimensions"
    assert "sunY * distance" in source, "occlusion rays must follow the real sun vector"
    assert "shadowMapQuality" not in source, "the standalone mod must not change native game settings"
    assert "Math.Sin(phase)" not in source, "do not synthesize sun direction from clock time"
    assert "verticalSlope" not in source, "do not use the old artificial solar elevation"

    assert "carlbootstrap-mods/CarlShadows" in installer
    assert "installCarlShadowsLocally" in installer
    for token in (
        "updateCarlShadowsFromGitHub", "CarlGitHubLogUploader.tokenForUpdateChecks",
        'CARL_SHADOWS_BRANCH = "carlshadows-updates"',
        "application/vnd.github.raw+json", "MessageDigest.getInstance",
        "fetchPrivateCarlShadowsFile", "installCarlShadowsArchive",
        "MAX_CARL_SHADOWS_UNPACKED_BYTES", "compareVersions",
        "expectedEntries", "expectedDigest.equals(actualDigest)",
        "Contents: Read and write",
    ):
        assert token in installer, f"missing remote update/security behavior: {token}"
    assert "setInstanceFollowRedirects(false)" in installer
    assert "if (managed) updateCarlShadowsFromGitHub();" in installer
    assert "ACTION_OPEN_DOCUMENT_TREE" in menu
    assert 'name.equalsIgnoreCase("Mods")' in menu
    assert 'templates.parent / "mods" / "CarlShadows"' in patcher
    assert 'assets / "carlbootstrap-mods" / "CarlShadows"' in patcher

    ast.parse((ROOT / "patch_folder_menu.py").read_text(encoding="utf-8"))
    print("PASS: CARL Shadows 0.4.1 renderer, public entity query, private updater and safe folder replacement")


if __name__ == "__main__":
    main()
