#!/usr/bin/env python3
"""Validate CARL Shadows 0.6.55 three-mode cloud selection and renderer safety."""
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
    assert info["version"] == "0.6.55"
    assert info["dependencies"]["game"] == "1.22.8"
    assert "camera-stable" in info["description"].lower()
    assert "retains the saved capture-camera-origin compensation" in info["description"].lower()
    assert "same camera-relative frame" in info["description"].lower()
    assert "chunkshadowmap uniform" in info["description"].lower()
    assert "16-500 ms (100 ms default)" in info["description"].lower()
    assert "62.5 times per second" in info["description"].lower()
    assert "procedural cloud renderer" in info["description"].lower()
    assert "three-choice cloud selector" in info["description"].lower()
    assert "custom carl classic procedural cloud renderer" in info["description"].lower()
    assert "custom carl volumetric cloud renderer" in info["description"].lower()
    assert "original vintage story native clouds" in info["description"].lower()
    assert "classic 2d procedural cloud sheet" in info["description"].lower()
    assert "volumetric ray march" in info["description"].lower()
    assert "cloudmap/clouds/cloudvolumetric" in info["description"].lower()

    for token in (
        "RegisterRenderer", "EnumRenderStage.Opaque", "RegisterMemoryShaderProgram",
        "UploadMesh", "UploadMultiTextureMesh", "GetRainMapHeightAt", "GetMostSolidBlock",
        "GetCollisionBoxes", "GetTerrainMapheightAt", "GetShadowReceiverSurfaceHeight",
        "MaxShadowSurfaceScanDepth = 96", "CorrectedSurfaceColumns",
        "float centerHeight = surfaceHeights[cellIndex];",
        "Solid receiver surface probe", "IsPointOccluded",
        "CameraMatrixOriginf", "GLDepthMask(false)", "IClientGameCalendar",
        "SunPositionNormalized", "DayLightStrength", "SmoothSunDirection(",
        "SunDirectionSmoothingRate = 5f",
        "TerrainSunDirectionThresholdSquared = 0.00002f",
        "RefreshIntervalMs = 500f", "LoadModConfig<CarlShadowsConfig>",
        "StoreModConfig", "carlshadows.json", "ShadowOpacity", "Enabled",
        "ReloadShader += OnReloadShader", "NotifyShaderReload",
        "UseNativeSilhouetteShadows", "UseVoxelTerrainShadows",
        "IncludeLocalPlayerShadow", "_includeLocalPlayerShadow",
        "_useNativeSilhouetteShadows", "_useVoxelTerrainShadows",
        "Layer isolation: native silhouettes={0}, voxel terrain fallback={1}.",
        "if (_useNativeSilhouetteShadows)",
        "if (_useVoxelTerrainShadows && (_program == null || _shaderRebuildPending))",
        "_shadowMapSunY = sunY;",
        "float mapSunY = float.IsNaN(_shadowMapSunY) ? 0.5f : _shadowMapSunY;",
        "ConfigureChunkShadowProgram(blockProgram, lightViewProjection, camera, render);",
        "System.Threading.Interlocked.Increment", "GridSize = 36",
        "TerrainShadowStrength", "RayLength = 36f", "TerrainRowsPerFrame = 1",
        "StartTerrainShadowBuild", "ProcessTerrainShadowBuild", "FinishTerrainShadowBuild",
        "BuildSilhouetteReceiverMesh", "DrawNativeShadowReceiver",
        "CreateFrameBuffer", "DepthComponent32", "DepthComponent24",
        "DepthComponent16", "DepthTextureId", "mandatory formats",
        "No supported depth texture format", "Shadowmapentityanimated", "Chunkshadowmap",
        "DoRender3DOpaqueBatched", "ConfigureChunkShadowProgram",
        "preparationProgram.Use()", "renderer.DoRender3DOpaque(renderDelta, true)",
        "renderer.DoRender3DOpaqueBatched(renderDelta, true)",
        "int renderedEntities = RenderEntitySilhouettes(",
        "player, entityProgram, blockProgram, renderDeltaTime);",
        "float renderDeltaTime = Math.Min(0.05f, Math.Max(0f, deltaTime));",
        "_silhouetteFramebufferBuild",
        "CreateSilhouetteFramebufferInstance(\"active\", out activeFormat)",
        "CreateSilhouetteFramebufferInstance(\"build\", out buildFormat)",
        "FrameBufferRef previousActiveMap = _silhouetteFramebuffer;",
        "_silhouetteFramebuffer = buildFramebuffer;",
        "_silhouetteFramebufferBuild = previousActiveMap;",
        "preserving previous valid map",
        "if (isLocalPlayer) _api.Render.GLDepthMask(false);",
        'RenderMultiTextureMesh(mesh, "tex2d")',
        "GetDefaultBlockMesh(caster.Block)",
        'BindTexture2D("shadowMap", _silhouetteFramebuffer.DepthTextureId, 0)',
        "storedDepth", "shadowTexelSize", "depthBias",
        "depthBias = 0.00008f", "EntityRefreshIntervalMs = 100f",
        "NativeCaptureMinimumIntervalMs = 16",
        "NativeShadowGridAnchorRebaseDistance = 24.0",
        "private readonly List<Entity> _nativeEntityCandidates",
        ".AddDialogBG(backgroundBounds, true, 0.94f)",
        "EnumDrawType.Cross", "EnumDrawType.CrossAndSnowlayer",
        "EnumBlockMaterial.Leaves", "EnumBlockMaterial.Plant",
        "IsMeshSilhouetteBlock(block)", "CollectBlockShadowCasters",
        "GL runtime:", 'ReadGlStringSafely("Version")',
        "LogNativeShadowCascadeDiagnostics(_api.Render)",
        "private void LogNativeShadowCascadeDiagnostics(IRenderAPI render)",
        "EnumFrameBuffer.ShadowmapFar", "EnumFrameBuffer.ShadowmapNear",
        '"FrameBuffers", BindingFlags.Instance | BindingFlags.Public', "GetNativeShadowFramebufferCollection",
        "ReadNativeShadowCollectionMember", "GetNativeShadowCollectionCount",
        "GetNativeShadowCollectionItem", "ReadNativeShadowFramebufferInt",
        "ReadNativeShadowFramebufferBool", "DepthTextureId",
        "ToShadowMapSpaceMatrixFar", "ToShadowMapSpaceMatrixNear",
        "private static string DescribeNativeShadowFramebuffer(",
        "object frameBuffers", "DescribeNativeShadowMatrix", "GetNativeShadowMatrixState",
        "[CARL Shadows][NATIVE CASCADES]",
        'ReadGlStringSafely("ShadingLanguageVersion")',
        'ReadGlStringSafely("Renderer")', 'ReadGlStringSafely("Vendor")',
        "IsDesktopOpenGl43OrNewer", "GLDepthMask(true)",
        "player.CameraPos", "ShadowMapResolution = 1024",
        "MaxBlockShadowCasters = 144",
    ):
        assert token in source, f"missing native silhouette/fix behavior: {token}"

    # The settings GUI is added around the tested Native renderer, not by
    # replacing its capture or receiver implementation.
    for token in (
        "EnableInGameGui", "SettingsHotkeyCode", "GlKeys.F7",
        '"SOMBRAS"', "CarlShadowsTouchLauncher", "CarlShadowsSettingsDialog",
        "AddSlider", "AddSwitch", "OnNativeChanged", "OnVoxelChanged",
        "OnLocalPlayerShadowChanged", "localPlayerShadow",
        "OnOpacityChanged", "OnNativeRefreshChanged", "OnTerrainRefreshChanged",
        "OnSyncNativeChanged", "OnSkyRecoveryChanged", "OnSaveSettings", "OnResetDefaults",
        "RestoreSkyForEngineShadows", "restoreSky", "ApplySkyRecoverySetting",
        "CarlShadowsNativeSkyRecoveryRenderer", "ApplyRuntimeSettings(CarlShadowsConfig config)",
        "_nativeShadowRefreshMs", "_terrainRefreshMs", "_syncNativeShadowToCamera",
        "NativeCameraSyncDistance = 4.0",
        "SilhouetteReceiverHeightOffset = 0.025f",
        "SnapLightViewTranslationToTexelGrid(",
        "worldUnitsPerTexel",
        "stableAnchorLightX",
        "stableAnchorLightY",
        "lightView[12] += (float)(cameraLightX - snappedAnchorLightX);",
        "lightView[13] += (float)(cameraLightY - snappedAnchorLightY);",
        "uniform float normalBias;",
        "vec3(0.0, normalBias, 0.0)",
        "float depthBias = 0.00008f + (1f - clampedSunY) * 0.00006f;",
        "float normalBias = 0.004f + (1f - clampedSunY) * 0.012f;", "cameraMovedBeyondSyncThreshold",
        "cameraMovedBeyondSyncThreshold && nativeCaptureCooldownElapsed",
        "Native world texel anchor rebased after",
        "candidates.Clear();",
        "if (_includeLocalPlayerShadow) candidates.Add(localPlayer);",
        "Local player silhouette caster {0}; the next Native capture will apply this setting.",
        "bool previousLocalPlayerShadow = _includeLocalPlayerShadow;",
        "if (previousLocalPlayerShadow != _includeLocalPlayerShadow)",
        'SingleComposer.GetSwitch("localPlayerShadow").SetValue(_config.IncludeLocalPlayerShadow);',
        'SingleComposer.GetSlider("nativeRefresh").Enabled = true;',
        "GetNativeRefreshInfoText",
        "intervalo mínimo configurado:",
        "now - _lastRefreshMs >= _terrainRefreshMs",
        "nativeRefreshElapsed >= _nativeShadowRefreshMs",
        "ClearComposers()", "carlshadows.json",
    ):
        assert token in source, f"missing in-game settings feature: {token}"
    assert "List<FrameBufferRef> frameBuffers" not in source
    assert "render.FrameBuffers" not in source
    assert ".AddDialogTitleBar(" not in source
    assert ".AddShadedDialogBG(" not in source
    assert ".AddDialogBG(backgroundBounds, true, 0.94f)" in source
    assert "(_syncNativeShadowToCamera\n                        || now - _lastNativeShadowRefreshMs" not in source
    assert "_nativeShadowMapValid = false;" in source

    # Camera-relative model geometry and receiver geometry must use the same
    # light-space origin even while the player moves between map updates.
    for token in (
        "_shadowMapCameraX = camera.X",
        "_shadowMapCameraY = camera.Y",
        "_shadowMapCameraZ = camera.Z",
        "private Vec3d _nativeShadowGridAnchor;",
        "SnapLightViewTranslationToTexelGrid(\n                    lightView, camera, _nativeShadowGridAnchor)",
        "uniform vec3 receiverShadowOrigin;",
        "vec3 captureRelativePosition = receiverShadowOrigin + vertexPosition;",
        "captureRelativePosition + vec3(0.0, normalBias, 0.0)",
        "_meshOriginX - _shadowMapCameraX",
        "_meshOriginY - _shadowMapCameraY",
        "_meshOriginZ - _shadowMapCameraZ",
        "CameraTestHotkeyCode",
        "GlKeys.F6",
        "ToggleCameraDiagnosticFreeze",
        "AdvanceCameraDiagnosticMode",
        "_cameraDiagnosticFreeze",
        "_nativeCaptureDiagnosticFreeze",
        "_terrainReceiverDiagnosticFreeze",
        "_cameraDiagnosticMode",
        "mode={0}, nativeCaptureFrozen={1}, terrainReceiverFrozen={2}, previousMode={3}.",
        "if (!_terrainReceiverDiagnosticFreeze && _terrainBuild == null",
        "if (!_terrainReceiverDiagnosticFreeze && _terrainBuild != null)",
        "if (!_nativeCaptureDiagnosticFreeze && _useNativeSilhouetteShadows",
        "now - _lastCameraDiagnosticModeChangeMs < 450",
        "_nativeShadowCaptureSequence",
        "_nativeShadowMapCaptureMs",
        "LogNativeCameraDiagnostic",
        "[CARL Shadows][CAMERA TEST]",
        "cameraBasis",

    ):
        assert token in source, f"missing capture-origin-aligned receiver behavior: {token}"
    assert 'program.Uniform("receiverShadowOrigin"' in source
    assert "Deliberately bypass the saved capture-camera correction" not in source

    # The renderer's preparation pass uses the chunk shader for attachments;
    # the skinned body pass uses the animated entity shader.
    assert "preparationProgram.Use()" in source
    assert "shadowProgram.Use()" in source
    # Chunkshadowmap must be stopped before the engine permits the animated shader.
    shader_setup = source.index("ConfigureChunkShadowProgram(blockProgram, lightViewProjection, camera, render);")
    entity_shader_use = source.index("entityProgram.Use();", shader_setup)
    assert "blockProgram.Stop();" in source[shader_setup:entity_shader_use]
    entity_uniform_setup = source.index('entityProgram.Uniform("addRenderFlags", 0);', entity_shader_use)
    entity_render_call = source.index("RenderEntitySilhouettes(", entity_uniform_setup)
    assert "entityProgram.Stop();" in source[entity_uniform_setup:entity_render_call]
    assert "renderer.DoRender3DOpaque(renderDelta, true)" in source
    assert "renderer.DoRender3DOpaqueBatched(renderDelta, true)" in source
    assert "candidates.Sort" in source
    assert "left.EntityId.CompareTo(right.EntityId)" in source
    assert "if (!isLocalPlayer && !entity.IsRendered) continue;" not in source

    assert "RebuildEntityShadowMesh(player, sunX, sunY, sunZ, now)" not in source
    assert "DrawNativeShadowReceiver(player, render)" in source
    assert "if (_useNativeSilhouetteShadows)" in source
    assert "_useNativeSilhouetteShadows\n                    && (_silhouetteFramebuffer == null || _silhouetteFramebufferBuild == null)" in source
    assert "build.RawShadowMask[index] = _useVoxelTerrainShadows" in source
    assert "_useVoxelTerrainShadows\n                        && IsPointOccluded(" in source
    assert "MeshData meshData = _useVoxelTerrainShadows" in source
    assert "MeshData receiverData = _useNativeSilhouetteShadows" in source
    assert "RebuildNativeShadowMap(player, sunX, sunY, sunZ, deltaTime, now)" in source
    assert "GetDefaultBlockMeshRef(caster.Block)" not in source
    sky_recovery_start = source.index("internal sealed class CarlShadowsNativeSkyRecoveryRenderer : IRenderer")
    sky_recovery_end = source.index("internal sealed class CarlShadowsRenderer : IRenderer", sky_recovery_start)
    sky_recovery = source[sky_recovery_start:sky_recovery_end]
    carl_renderer = source[sky_recovery_end:]
    assert 'Get("shadowMapQuality", 0)' in sky_recovery
    assert "shadowQuality <= 0" in sky_recovery
    assert "RenderOrder => 0.05" in sky_recovery
    assert "EnumFrameBuffer.Primary" in sky_recovery
    assert '"FrameBuffers", BindingFlags.Instance | BindingFlags.Public' in sky_recovery
    assert "render.CurrentFrameBuffer = primary" in sky_recovery
    assert "render.GlViewport(0, 0, primary.Width, primary.Height)" in sky_recovery
    assert "render.GlScissorFlag(false)" in sky_recovery
    assert "render.GlColorMask(true, true, true, true)" in sky_recovery
    assert "render.GLDepthMask(false)" in sky_recovery
    assert "render.GlDisableStencilTest()" in sky_recovery
    assert "shadowMapQuality" not in carl_renderer
    assert "public void Dispose()" in sky_recovery
    assert "IRenderer inherits IDisposable" in sky_recovery
    assert "RegisterRenderer(\n                        _skyRecoveryRenderer, EnumRenderStage.Opaque" in source
    assert "UnregisterRenderer(_skyRecoveryRenderer, EnumRenderStage.Opaque)" in source

    # Native-only mode must not activate the voxel program or change its blend/depth state.
    native_draw_start = source.index("if (_terrainShadowMesh == null && _silhouetteReceiverMesh == null) return;")
    native_draw_end = source.index("if (_useNativeSilhouetteShadows)\n                    DrawNativeShadowReceiver(player, render);", native_draw_start)
    native_draw = source[native_draw_start:native_draw_end]
    assert "if (_useVoxelTerrainShadows && _terrainShadowMesh != null)" in native_draw
    assert "_program.Use();" in native_draw
    assert "if (_useVoxelTerrainShadows && _program == null) return;" in source
    assert "_shaderRebuildPending = _useVoxelTerrainShadows;" in source

    # Prefer the GLES 3.x mandatory depth format before the compatibility fallback.
    depth_format_start = source.index("EnumTextureInternalFormat[] depthFormats")
    depth_format_end = source.index("string[] formatNames", depth_format_start)
    depth_formats = source[depth_format_start:depth_format_end]
    assert depth_formats.index("33190") < depth_formats.index("DepthComponent32")

    # Restore the block shadow shader state after the entity renderer.
    block_pass = source.index("DrawBlockShadowCasters(blockProgram, camera, render);")
    assert "ConfigureChunkShadowProgram(blockProgram, lightViewProjection, camera, render);" in source[:block_pass][-300:]
    assert "_shadowMapSunY" in source and "_lastSunY" not in source[source.index("float depthBias = 0.00008f") - 150:source.index("float depthBias = 0.00008f") + 200]
    assert "GL_VERSION" not in source or 'ReadGlString("Version")' in source
    assert "const float depthBias = 0.0014" not in source

    # Uploaded geometry and the private framebuffer must be released.
    assert "entry.Value?.Dispose()" in source
    assert "DestroyFrameBuffer(_silhouetteFramebuffer)" in source
    assert "DestroyFrameBuffer(_silhouetteFramebufferBuild)" in source
    assert "render.CurrentFrameBuffer = previousFramebuffer" in source
    assert "render.PMatrix.Pop()" in source and "render.MvMatrix.Pop()" in source

    # The native shader references preserve real joint transforms and alpha cutout.
    entity_vertex = (REPO / "shaders" / "shadowmapentityanimated.vsh").read_text(encoding="utf-8")
    entity_fragment = (REPO / "shaders" / "shadowmapentityanimated.fsh").read_text(encoding="utf-8")
    block_vertex = (REPO / "shaders" / "chunkshadowmap.vsh").read_text(encoding="utf-8")
    block_fragment = (REPO / "shaders" / "chunkshadowmap.fsh").read_text(encoding="utf-8")
    # Chunkshadowmap only exposes the uniforms declared by its shader and
    # vertex-warp include. addRenderFlags/dontWarpVertices are not declared
    # there; setting either through IShaderProgram.Uniform throws KeyNotFoundException.
    chunk_setup_start = source.index("private void ConfigureChunkShadowProgram(")
    chunk_setup_end = source.index("\n        private void DrawBlockShadowCasters(", chunk_setup_start)
    chunk_setup = source[chunk_setup_start:chunk_setup_end]
    assert 'blockProgram.Uniform("addRenderFlags"' not in chunk_setup
    assert 'blockProgram.Uniform("dontWarpVertices"' not in chunk_setup
    assert 'entityProgram.Uniform("addRenderFlags", 0);' in source
    assert "uniform int addRenderFlags;" in entity_vertex
    assert "uniform int addRenderFlags;" not in block_vertex
    assert "uniform int dontWarpVertices;" not in block_vertex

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
    # Both shadow paths consume the filtered solar direction, and terrain rebuilds
    # use the small angular threshold rather than the old ~1.62-degree snap.
    assert "float[] SurfaceHeights" in source
    assert "surfaceY = GetShadowReceiverSurfaceHeight(" in source
    assert "int receiverBlockY = (int)Math.Floor(surfaceY - 0.0001f);" in source
    assert "Math.Abs(surfaceHeights[sampleIndex] - centerHeight) > 0.01f" in source
    smooth_call = source.index("SmoothSunDirection(")
    fallback_start = source.index("StartTerrainShadowBuild(originX, player.Pos.Y, originZ, sunX, sunY, sunZ)")
    native_call = source.index("RebuildNativeShadowMap(player, sunX, sunY, sunZ, deltaTime, now)")
    assert smooth_call < fallback_start < native_call
    assert " > 0.0008f" not in source
    assert "if (previousNativeRefresh != _nativeShadowRefreshMs)" in source
    assert "nativeRefreshElapsed >= NativeCaptureMinimumIntervalMs" in source
    assert 'Clamp(_config.NativeShadowRefreshMs, 16, 500), 16, 500, 1, "ms"' in source
    assert "config.NativeShadowRefreshMs = Math.Max(16, Math.Min(500, config.NativeShadowRefreshMs));" in source
    assert "_nativeShadowRefreshMs = Math.Max(16, Math.Min(500, nativeShadowRefreshMs));" in source
    assert "_nativeShadowRefreshMs = Math.Max(16, Math.Min(500, config.NativeShadowRefreshMs));" in source
    assert "public int NativeShadowRefreshMs = 100;" in source
    assert "if (previousNativeRefresh != _nativeShadowRefreshMs || previousSync != _syncNativeShadowToCamera)" not in source
    assert "build.SurfaceHeights[index]\n                        + SilhouetteReceiverHeightOffset" in source
    # The procedural cloud renderer is an independent fallback; it must not
    # replace or modify the Native/Voxel-DDA shadow renderer.
    assert "public int CloudRenderingMode = 1;" in source
    assert "_cloudRenderer = new CarlCloudRenderer(api, config.CloudRenderingMode);" in source
    assert 'api.Event.RegisterRenderer(\n                        _cloudRenderer, EnumRenderStage.Opaque, "CARL Shadows - procedural clouds");' in source
    assert "if (_cloudRenderer != null) _cloudRenderer.ApplyMode(config.CloudRenderingMode);" in source
    assert "if (_cloudRenderer != null) _cloudRenderer.NotifyShaderReload();" in source
    assert "UnregisterRenderer(_cloudRenderer, EnumRenderStage.Opaque)" in source
    assert "GetCloudModeText(_config.CloudRenderingMode)" in source
    assert "private bool OnCloudModeChanged()" in source
    assert "_config.CloudRenderingMode = (_config.CloudRenderingMode + 1) % 3;" in source
    assert "CARL — NUVENS CLÁSSICAS PROCEDURAIS 2D" in source
    assert "CARL — NUVENS VOLUMÉTRICAS 3D (EXPERIMENTAL)" in source
    assert "VINTAGE STORY — NUVENS NATIVAS" in source
    assert "config.CloudRenderingMode = Math.Max(0, Math.Min(2, config.CloudRenderingMode));" in source
    assert 'case 1: return "carl-classic";' in source
    assert 'case 2: return "carl-volumetric";' in source
    assert 'default: return "vintage-native";' in source
    cloud_start = source.index("internal sealed class CarlCloudRenderer : IRenderer")
    shadow_start = source.index("internal sealed class CarlShadowsRenderer : IRenderer", cloud_start)
    cloud_renderer = source[cloud_start:shadow_start]
    for token in (
        "RenderOrder => 0.32", "EnumRenderStage.Opaque",
        "renderClassicClouds", "renderVolumetricClouds",
        "float fbm2(vec2 p)", "float noise3(vec3 p)",
        "uniform mat4 inverseProjectionMatrix;", "uniform mat4 inverseViewMatrix;",
        "TryInvertMatrix", "render.GLDisableDepthTest();",
        "render.GLDepthMask(false);", "render.GlToggleBlend(true, EnumBlendMode.Standard);",
        "render.RenderMesh(_quadMesh);", "render.GLEnableDepthTest();",
        "render.GlEnableCullFace();", "EnumRenderStage.Opaque",
        "new MeshData(4, 6", "UploadMesh(data)", "DeleteMesh(_quadMesh)",
        "new float[16]", "for (int i = 0; i < 8; i++)",
        "if (cloudMode == 1) renderClassicClouds(ray);",
        "else renderVolumetricClouds(ray);",
        "[CARL Shadows][CLOUDS]",
    ):
        assert token in cloud_renderer, f"missing procedural cloud behavior: {token}"
    assert "if (cloudMode == 1) renderClassicClouds(ray);" in cloud_renderer
    assert "else renderVolumetricClouds(ray);" in cloud_renderer
    assert "cloudmap" not in cloud_renderer.lower()
    assert "cloudvolumetric" not in cloud_renderer.lower()
    assert "NativeShadowRefreshMs" in source and "UseNativeSilhouetteShadows" in source

    print("PASS: CARL Shadows 0.6.55 Vintage-native/CARL-classic/CARL-volumetric cloud selector, reflection-safe cascade diagnostics, native-sky recovery, Native/DDA shadows, F6 and mobile safety")


if __name__ == "__main__":
    main()
