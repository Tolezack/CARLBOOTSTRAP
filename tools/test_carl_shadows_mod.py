#!/usr/bin/env python3
"""Validate CARL Shadows 0.6.0 native silhouette and GL diagnostics path."""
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
    assert info["version"] == "0.6.0"
    assert info["dependencies"]["game"] == "1.22.8"
    assert "depth framebuffer" in info["description"].lower()
    assert "alpha-tested block" in info["description"].lower()

    for token in (
        "RegisterRenderer", "EnumRenderStage.Opaque", "RegisterMemoryShaderProgram",
        "UploadMesh", "UploadMultiTextureMesh", "GetRainMapHeightAt", "IsPointOccluded",
        "CameraMatrixOriginf", "GLDepthMask(false)", "IClientGameCalendar",
        "SunPositionNormalized", "DayLightStrength", "LoadModConfig<CarlShadowsConfig>",
        "StoreModConfig", "carlshadows.json", "ShadowOpacity", "Enabled",
        "ReloadShader += OnReloadShader", "NotifyShaderReload",
        "System.Threading.Interlocked.Increment", "GridSize = 36",
        "TerrainShadowStrength", "RayLength = 36f", "TerrainRowsPerFrame = 1",
        "StartTerrainShadowBuild", "ProcessTerrainShadowBuild", "FinishTerrainShadowBuild",
        "BuildSilhouetteReceiverMesh", "DrawNativeShadowReceiver",
        "CreateFrameBuffer", "DepthComponent32", "DepthComponent24",
        "DepthComponent16", "GL_OES_depth32", "DepthTextureId",
        "No supported depth texture format", "Shadowmapentityanimated", "Chunkshadowmap",
        "DoRender3DOpaque(Math.Min", "DoRender3DOpaqueBatched",
        'RenderMultiTextureMesh(mesh, "tex2d")',
        "GetDefaultBlockMesh(caster.Block)",
        'BindTexture2D("shadowMap", _silhouetteFramebuffer.DepthTextureId, 0)',
        "storedDepth", "shadowTexelSize", "depthBias",
        "EnumDrawType.Cross", "EnumDrawType.CrossAndSnowlayer",
        "EnumBlockMaterial.Leaves", "EnumBlockMaterial.Plant",
        "IsMeshSilhouetteBlock(block)", "CollectBlockShadowCasters",
        "GL runtime:", 'ReadGlStringSafely("Version")',
        'ReadGlStringSafely("ShadingLanguageVersion")',
        'ReadGlStringSafely("Renderer")', 'ReadGlStringSafely("Vendor")',
        "IsDesktopOpenGl43OrNewer", "GLDepthMask(true)",
        "player.CameraPos", "ShadowMapResolution = 512",
        "MaxBlockShadowCasters = 144",
    ):
        assert token in source, f"missing native silhouette/diagnostic behavior: {token}"

    assert "RebuildEntityShadowMesh(player, sunX, sunY, sunZ, now)" not in source
    assert "DrawNativeShadowReceiver(player, render)" in source
    assert "RebuildNativeShadowMap(player, sunX, sunY, sunZ, deltaTime, now)" in source
    assert "DoRender3DOpaqueBatched" in source
    assert "GetDefaultBlockMeshRef(caster.Block)" not in source
    assert "shadowMapQuality" not in source
    assert "GL_VERSION" not in source or 'ReadGlString("Version")' in source

    # Uploaded geometry is released, while the native engine shader programs remain owned by the game.
    assert "entry.Value?.Dispose()" in source
    assert "DestroyFrameBuffer(_silhouetteFramebuffer)" in source
    assert "render.CurrentFrameBuffer = previousFramebuffer" in source
    assert "render.PMatrix.Pop()" in source and "render.MvMatrix.Pop()" in source

    # The user's native shader references define true alpha-tested silhouette passes.
    entity_vertex = (REPO / "shaders" / "shadowmapentityanimated.vsh").read_text(encoding="utf-8")
    entity_fragment = (REPO / "shaders" / "shadowmapentityanimated.fsh").read_text(encoding="utf-8")
    block_vertex = (REPO / "shaders" / "chunkshadowmap.vsh").read_text(encoding="utf-8")
    block_fragment = (REPO / "shaders" / "chunkshadowmap.fsh").read_text(encoding="utf-8")
    assert "ElementTransforms.values[jointId]" in entity_vertex
    assert "uniform sampler2D entityTex" in entity_fragment
    assert "outColor.a < 0.01" in entity_fragment
    assert "uniform vec3 origin" in block_vertex
    assert "uniform sampler2D tex2d" in block_fragment
    assert "outColor.a < 0.02" in block_fragment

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
    print("PASS: CARL Shadows 0.6.0 animated entity mesh silhouettes, alpha-tested block geometry, private depth FBO and OpenGL runtime diagnostics")


if __name__ == "__main__":
    main()
