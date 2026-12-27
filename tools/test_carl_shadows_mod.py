#!/usr/bin/env python3
"""Validate CARL Shadows 0.5.1 renderer, private updater and safe installation."""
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
    assert info["version"] == "0.5.1"
    assert info["dependencies"]["game"] == "1.22.8"
    assert "voxel" in info["description"].lower()
    assert "animation poses" in info["description"].lower()

    for token in (
        "RegisterRenderer", "EnumRenderStage.Opaque", "RegisterMemoryShaderProgram",
        "UploadMesh", "GetRainMapHeightAt", "IsPointOccluded",
        "CameraMatrixOriginf", "GLDepthMask(false)", "IClientGameCalendar",
        "SunPositionNormalized", "DayLightStrength", "LoadModConfig<CarlShadowsConfig>",
        "StoreModConfig", "carlshadows.json", "ShadowOpacity", "Enabled",
        "ReloadShader += OnReloadShader", "NotifyShaderReload",
        "System.Threading.Interlocked.Increment",
        "GridSize = 64", "TerrainShadowStrength", "RayLength = 36f",
        "Traverse the exact voxel cells", "cellX += stepX", "cellY += stepY",
        "SnapToShadowGrid", "MaxPlayerDrift = 7.5f",
        "maxY - minY > 1.15f",
        "RebuildEntityShadowMesh", "EntityRefreshIntervalMs = 33f",
        "LoadedShapeForEntity", "GetPosebyName(element.Name)",
        "pose.AnimModelMatrix", "BuildConvexShadowPolygon",
        "CollectShapeElements", "element.ScaleX",
        "(float)(worldX - originX)", "(float)(worldY - originY)",
        "(float)(worldZ - originZ)", "data.AddIndex(centerIndex)",
        "data.AddIndex(innerA)", "data.AddIndex(innerB)",
    ):
        assert token in source, f"missing renderer behavior: {token}"

    assert "LoadedEntities.Values" not in source, "avoid exposing Dictionary<> to Android mod compiler"
    assert "EvaluateEntityShadow" not in source, "generic elliptical mob shadows must stay removed"
    assert "|| _entityShadowMesh == null" not in source, "an empty entity list must not rebuild every frame"
    assert "if (now - _lastEntityRefreshMs >= (long)EntityRefreshIntervalMs)" in source
    assert "data.AddIndices(centerIndex, innerA, innerB)" not in source
    assert "data.AddIndex(centerIndex)" in source and "data.AddIndex(innerA)" in source and "data.AddIndex(innerB)" in source

    register_pos = source.index("RegisterMemoryShaderProgram(shaderName, program)")
    compile_pos = source.index("program.Compile()")
    assert register_pos < compile_pos, "register the in-memory shader before compiling it"
    assert "_hasGeneratedAtLeastOnce" in source
    assert "player.Pos.Dimension != 0" in source
    assert "shadowMapQuality" not in source
    assert "Math.Sin(phase)" not in source
    assert "verticalSlope" not in source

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
    print("PASS: CARL Shadows 0.5.1 voxel DDA, stable terrain grid, animated shape projections and 30 Hz entity updates")


if __name__ == "__main__":
    main()
