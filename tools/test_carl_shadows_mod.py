#!/usr/bin/env python3
"""Validate CARL Shadows 0.6.36: lazy settings GUI, Native path and GLES receiver."""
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
    assert info["version"] == "0.6.36"
    assert info["dependencies"]["game"] == "1.22.8"
    # Native flicker diagnostics: counters, timing, texture-pair and projection deltas.
    assert "EnableNativeDiagnostics" in source
    assert "NativeDebugView" in source
    assert "nativeDebugView" in source
    assert "[CARL Shadows][NATIVE-DIAG]" in source
    assert "sampleIsActive={15}" in source
    assert "delta(matrix/anchor/camera/sun)" in source
    assert "diagnosticCaptureStartTicks" in source
    assert "_nativeDiagCaptureFailures++" in source
    assert "_nativeDiagReceiverFailures++" in source
    assert "fragColor = vec4(1.0, 0.0, 0.72, 0.88);" in source
    assert "if (nativeAlpha < 0.004) discard;" in source
    assert 'program.Uniform("nativeDebugView", _nativeDebugView ? 1 : 0);' in source
    assert "LogNativeDiagnostics(player, _api.ElapsedMilliseconds, sunX, sunY, sunZ);" in source
    assert "config.EnableNativeDiagnostics" in source
    assert "config.NativeDebugView" in source
    assert "EnableInGameGui" in source
    assert "RegisterHotKey" in source and "GlKeys.F7" in source
    assert "class CarlShadowsSettingsDialog : GuiDialogGeneric" in source
    assert "class CarlShadowsTouchLauncher : GuiDialogGeneric" in source
    assert "tap the SOMBRAS touch button" in source
    # The full settings dialog is composed only after a user explicitly opens it.
    # It must not allocate all Cairo controls during StartClientSide/audio loading.
    start_client_start = source.index("public override void StartClientSide(")
    lazy_dialog_method = source.index("private void OpenSettingsDialog()", start_client_start)
    startup_body = source[start_client_start:lazy_dialog_method]
    assert "new CarlShadowsSettingsDialog(" not in startup_body
    assert "api.Gui.RegisterDialog(_settingsDialog)" not in startup_body
    assert "new CarlShadowsTouchLauncher(api, OpenSettingsDialog)" in startup_body
    assert "_touchLauncher.TryOpen();" in startup_body
    dialog_method_end = source.index("private bool OnSettingsHotkey(", lazy_dialog_method)
    lazy_dialog_body = source[lazy_dialog_method:dialog_method_end]
    assert "_settingsDialog = new CarlShadowsSettingsDialog(" in lazy_dialog_body
    assert "_api.Gui.RegisterDialog(_settingsDialog);" in lazy_dialog_body
    assert "_settingsDialog.TryOpen();" in lazy_dialog_body
    assert "OpenSettingsDialog();" in source[source.index("private bool OnSettingsHotkey("):source.index("private bool OnSettingsChanged(")]
    assert "CaptureAllInputs() => false" in source
    assert "CaptureRawMouse() => false" in source
    assert "_touchLauncher.TryOpen();" in source
    assert "SyncNativeShadowToCamera" in source
    assert "_syncNativeShadowToCamera" in source
    assert "_nativeShadowRefreshMs" in source
    assert "_voxelEntityRefreshMs" in source
    assert "_terrainRefreshMs" in source
    assert "SetValues(" in source and "Salvar configurações" in source
    assert "ElementBounds.Fixed(0, 0, 590, 650)" in source
    # Android Cairo title-bar blur crashes in GuiElementDialogTitleBar.ComposeTextElements.
    # The settings dialog must use a plain static title and a regular close button.
    assert ".AddDialogTitleBar(" not in source
    assert "private bool OnCloseSettings()" in source
    assert 'ElementBounds.Fixed(500, 4, 74, 30)' in source
    assert ' "nativeDiagStatus"' in source
    assert "UpdateNativeDiagnostics(string status)" in source
    assert "_nativeDiagnosticsUi?.Invoke(diagnosticStatus)" in source
    assert "CAPTURAS: {0}/{1} OK" in source
    assert "private bool OnSettingsChanged(CarlShadowsConfig config, bool saveToDisk)" in source
    assert "private readonly System.Func<CarlShadowsConfig, bool, bool> _onChanged;" in source
    assert "System.Func<CarlShadowsConfig, bool, bool> onChanged" in source
    assert "private readonly Func<CarlShadowsConfig, bool, bool> _onChanged;" not in source
    assert "bool saved = _onChanged != null && _onChanged(_config, true);" in source

    # All mod-owned programs target Android OpenGL ES 3.0, not desktop GLSL 330.
    assert source.count('#version 300 es') == 4
    assert source.count('precision highp float;') == 4
    assert source.count('precision highp int;') == 4
    assert "#version 330 core" not in source
    assert "vertex.Code = VertexShaderSource;" in source
    assert "fragment.Code = FragmentShaderSource;" in source
    assert "vertex.Code = SilhouetteReceiverVertexShader;" in source
    assert "fragment.Code = SilhouetteReceiverFragmentShader;" in source

    # StartClientSide must not compile shaders before the render context is active.
    constructor_start = source.index("public CarlShadowsRenderer(")
    constructor_end = source.index("private void CreateShader()", constructor_start)
    constructor = source[constructor_start:constructor_end]
    assert "CreateShader();" not in constructor
    assert "CreateSilhouetteReceiverShader();" not in constructor
    assert "_receiverShaderRebuildPending = true;" in constructor
    assert "frameNow >= _nextReceiverShaderRetryMs" in source

    assert "voxel shadow masks" in info["description"].lower()
    assert "voxel/dda shadows remain visible" in info["description"].lower()
    assert "chunkshadowmap uniform" in info["description"].lower()
    assert "30 hz refresh" in info["description"].lower()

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
        "TerrainSunDirectionThresholdSquared = 0.00008f",
        "RefreshIntervalMs = 2500f", "LoadModConfig<CarlShadowsConfig>",
        "StoreModConfig", "carlshadows.json", "ShadowOpacity", "Enabled",
        "ReloadShader += OnReloadShader", "NotifyShaderReload",
        "UseNativeSilhouetteShadows", "UseVoxelTerrainShadows",
        "_useNativeSilhouetteShadows", "_useVoxelTerrainShadows",
        "Layer selection: native silhouettes={0}, voxel terrain fallback={1}; options are independent.",
        "Both masks will be composited on one native receiver mesh; no duplicate terrain overlay.",
        "voxelShadowAmount = vertexColor.r;",
        "max(nativeAlpha, voxelAlpha)",
        "MeshData meshData = _useVoxelTerrainShadows ? BuildTerrainMesh(build) : null;",
        "if (_useVoxelTerrainShadows && !_useNativeSilhouetteShadows",
        "Preserve the texture state used by the known-visible 0.6.10",
        "localPlayer.CameraPos.X, localPlayer.CameraPos.Y, localPlayer.CameraPos.Z",
        "voxelShadowOpacity", "Voxel receiver mask probe:",
        "Native block raster probe:", "renderedBlockMeshes", "skippedBlockMeshes",
        "out int renderedMeshes", "out int skippedWithoutGeometry",
        "bool insideNativeMap =", "nativeAlpha = 0.0;",
        "if (shadowPosition.w > 0.0)",
        "if (_useNativeSilhouetteShadows)",
        "nativeDebugIsolationActive",
        "bool nativeReceiverDrawn = false;",
        "if (_useVoxelTerrainShadows\n                    && (!_useNativeSilhouetteShadows || !nativeReceiverDrawn)",
        "&& (!_useNativeSilhouetteShadows || !nativeReceiverDrawn)",
        "_shadowMapSunY = sunY;",
        "float mapSunY = float.IsNaN(_shadowMapSunY) ? 0.5f : _shadowMapSunY;",
        "ConfigureChunkShadowProgram(blockProgram, lightViewProjection, renderOrigin, render);",
        "System.Threading.Interlocked.Increment", "GridSize = 36",
        "TerrainShadowStrength", "RayLength = 36f", "TerrainRowsPerFrame = 1",
        "StartTerrainShadowBuild", "ProcessTerrainShadowBuild", "FinishTerrainShadowBuild",
        "BuildSilhouetteReceiverMesh", "DrawNativeShadowReceiver",
        "CreateFrameBuffer", "DepthComponent32", "DepthComponent24",
        "DepthComponent16", "DepthTextureId", "mandatory formats",
        "No supported depth texture format", "Shadowmapentityanimated", "Chunkshadowmap",
        "DoRender3DOpaqueBatched", "ConfigureChunkShadowProgram",
        "EnumShaderProgram chunkShadowProgram = EnumShaderProgram.Chunkshadowmap;",
        "TryGetEntityAtlasTextureInfo", "failureReason", "EntityTextureAtlas is null",
        "AtlasTextures collection is null", "entityCaptureEnabled",
        "Entity silhouettes skipped", "continuing native capture with {1} cached block casters.",
        "_loggedNativeEntityUnavailable", "block-only entity-atlas fallback",
        'typeof(ITextureAtlasAPI).GetProperty("AtlasTextures")',
        'GetProperty("EntityTextureAtlas")',
        'GetProperty("TextureId")',
        'GetField("TextureId")',
        'GetProperty("Item", new Type[] { typeof(int) })',
        "entityAtlasTextureId", "entityAtlasPageCount",
        "BindTexture2D(",
        "preparationProgram.Use()", "renderer.DoRender3DOpaque(renderDelta, true)",
        "renderer.DoRender3DOpaqueBatched(renderDelta, true)",
        "int renderedEntities = RenderEntitySilhouettes(",
        "player, entityProgram, blockProgram, renderDeltaTime,",
        "out localPlayerRendered, out allEntityCastersSucceeded);",
        "float renderDeltaTime = Math.Min(0.05f, Math.Max(0f, deltaTime));",
        "_silhouetteFramebufferBuild",
        "CreateSilhouetteFramebufferInstance(\"active\", out activeFormat)",
        "CreateSilhouetteFramebufferInstance(\"build\", out buildFormat)",
        "FrameBufferRef previousActiveMap = _silhouetteFramebuffer;",
        "_silhouetteFramebuffer = buildFramebuffer;",
        "_silhouetteFramebufferBuild = previousActiveMap;",
        "preserving previous valid map",
        "float[] eye = new float[] { sunX * 72f, sunY * 72f, sunZ * 72f };",
        "float[] target = new float[] { 0f, 0f, 0f };",
        "Native shadow projection restored to the 0.6.10 camera-relative baseline.",
        "Native receiver mesh uploaded: available={0}, cells={1}, receiver height offset={2:F3}.",
        "Native receiver skipped: shader={0}, mesh={1}, framebuffer={2}, mapValid={3}.",
        "Native receiver mesh submitted to the camera-relative world pass.",
        "out bool localPlayerRendered",
        "out bool allCastersSucceeded",
        "localPlayerRendered = true",
        "allCastersSucceeded = false",
        "Native capture is publishing the available casters",
        "if (isLocalPlayer) _api.Render.GLDepthMask(false);",
        'RenderMultiTextureMesh(mesh, "tex2d")',
        "GetDefaultBlockMesh(caster.Block)",
        'BindTexture2D("shadowMap", _silhouetteFramebuffer.DepthTextureId, 0)',
        "storedDepth", "shadowTexelSize", "depthBias",
        "float depthBias = 0.00025f", "shadowAmount /= 9.0;",
        "EntityRefreshIntervalMs = 33f",
        "EnumDrawType.Cross", "EnumDrawType.CrossAndSnowlayer",
        "typeof(ITextureAtlasAPI).GetProperty(\"AtlasTextures\")",
        "EnumTextureWrap.ClampToEdge", "any(isnan(projected))",
        "any(isinf(projected))", "vec2 sampleUv = clamp(",
        "new Vec3d(player.CameraPos.X, player.CameraPos.Y, player.CameraPos.Z)",
        "EnumBlockMaterial.Leaves", "EnumBlockMaterial.Plant",
        "IsMeshSilhouetteBlock(block)", "CollectBlockShadowCasters",
        "GL runtime:", 'ReadGlStringSafely("Version")',
        'ReadGlStringSafely("ShadingLanguageVersion")',
        'ReadGlStringSafely("Renderer")', 'ReadGlStringSafely("Vendor")',
        "IsDesktopOpenGl43OrNewer", "GLDepthMask(true)",
        "player.CameraPos", "ShadowMapResolution = 1024",
        "SilhouetteReceiverHeightOffset = 0.075f",
        "VoxelReceiverHeightOffset = 0.075f",
        "public bool UseNativeSilhouetteShadows = true;",
        "public bool UseVoxelTerrainShadows = false;",
        "bool useNativeSilhouetteShadows = config.UseNativeSilhouetteShadows;",
        "bool useVoxelTerrainShadows = config.UseVoxelTerrainShadows;",
        "Layer selection: native silhouettes={0}, voxel terrain fallback={1}; options are independent.",
        "stableShadowAnchor = new Vec3d(player.Pos.X, player.Pos.Y, player.Pos.Z);",
        "Native shadow projection restored to the 0.6.10 camera-relative baseline.",
        "TryGetScissorStackState(render, out scissorWasActive)",
        'GetProperty("ScissorStack")',
        "render.GlScissorFlag(false);",
        "if (scissorAdjusted) render.GlScissorFlag(restoreScissor);",
        "MaxBlockShadowCasters = 144",
    ):
        assert token in source, f"missing native silhouette/fix behavior: {token}"

    receiver_start = source.index("private bool DrawNativeShadowReceiver(")
    receiver_end = source.index("private void StartTerrainShadowBuild(", receiver_start)
    receiver_body = source[receiver_start:receiver_end]
    assert "NotifyShaderReload();" in receiver_body
    assert "preserving the last valid depth map" in receiver_body.lower()

    # CameraMatrixOriginf is player-camera-relative. Rendered geometry and the
    # stored light-space map origin must therefore use CameraPos, not feet Pos.
    for token in (
        "_shadowMapOriginX = renderOrigin.X",
        "_shadowMapOriginY = renderOrigin.Y",
        "_shadowMapOriginZ = renderOrigin.Z",
        "uniform vec3 shadowOriginOffset",
        "worldPosition.xyz + shadowOriginOffset",
        "terrainModel[12] = (float)(_meshOriginX - player.CameraPos.X)",
        "model[12] = (float)(_meshOriginX - player.CameraPos.X)",
        "Native capture origin uses CameraPos",
        "player.CameraPos.X - _shadowMapOriginX",
        "player.CameraPos.Y - _shadowMapOriginY",
        "player.CameraPos.Z - _shadowMapOriginZ",
    ):
        assert token in source, f"missing camera-origin compensation: {token}"

    # Native projection failure must not discard voxel/DDA receiver fragments.
    receiver_fragment_start = source.index("private const string SilhouetteReceiverFragmentShader")
    receiver_fragment_end = source.index("private void CreateSilhouetteReceiverShader(", receiver_fragment_start)
    receiver_fragment = source[receiver_fragment_start:receiver_fragment_end]
    assert "if (shadowPosition.w <= 0.0 || receiverAlpha <= 0.002) discard;" not in receiver_fragment
    assert receiver_fragment.index("float nativeAlpha = 0.0;") < receiver_fragment.index("if (shadowPosition.w > 0.0)")
    assert receiver_fragment.index("float voxelAlpha = clamp(voxelShadowAmount") > receiver_fragment.index("if (shadowPosition.w > 0.0)")
    assert "if (insideNativeMap)" in receiver_fragment

    # The engine's existing atlas binding is preserved; atlas lookup is diagnostic.
    # Cached block casters still render when the animated entity shader is unavailable.
    capture_start = source.index("bool entityCaptureEnabled = entityProgram != null;")
    entity_branch = source.index("if (entityCaptureEnabled)", capture_start)
    block_draw = source.index("DrawBlockShadowCasters(\n                    blockProgram, renderOrigin, render,", entity_branch)
    assert "else if (!_loggedNativeEntityUnavailable)" in source[entity_branch:block_draw]
    assert "ConfigureChunkShadowProgram(blockProgram, lightViewProjection, renderOrigin, render);" in source[block_draw - 500:block_draw]
    assert 'entityProgram.BindTexture2D("entityTex"' not in source
    assert "CreateTexelSnappedLightCamera(" not in source
    assert "LayerSelectionVersion" not in source
    assert "public int ConfigVersion = 1;" in source
    assert "if (config.ConfigVersion < 2)" in source
    assert "config.UseNativeSilhouetteShadows = true;" in source
    assert "config.UseVoxelTerrainShadows = false;" in source
    assert "config.NativeDebugView = true;" in source
    assert "config.EnableInGameGui = true;" in source
    assert "status => _settingsDialog?.UpdateNativeDiagnostics(status)" in source
    assert "EnumShaderProgram.Chunkshadowmap_NoSSBOs" not in source
    assert "entity.Pos.X - localPlayer.Pos.X" in source
    assert "entity.Pos.Z - localPlayer.Pos.Z" in source
    assert "useVoxelTerrainShadows = false;" not in source
    assert "using native silhouette-only mode" not in source
    assert "SnapLightViewTranslationToTexelGrid(" not in source
    assert "Native shadow projection restored to the 0.6.10 camera-relative baseline." in source
    assert "uniform float normalBias;" not in source
    assert "vec3(0.0, normalBias, 0.0)" not in source
    assert "float totalWeight = 0.0;" not in source
    assert "weighted PCF 3x3" not in source
    assert "if (!localPlayerRendered || !allEntityCastersSucceeded)" not in source
    assert "Native capture is publishing the available casters" in source
    # The renderer's preparation pass uses the chunk shader for attachments;
    # the skinned body pass uses the animated entity shader.
    assert "preparationProgram.Use()" in source
    assert "shadowProgram.Use()" in source
    # Chunkshadowmap must be stopped before the engine permits the animated shader.
    shader_setup = source.index("ConfigureChunkShadowProgram(blockProgram, lightViewProjection, renderOrigin, render);")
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

    assert "RebuildEntityShadowMesh(player, sunX, sunY, sunZ, now)" in source
    assert "VoxelEntityRefreshIntervalMs = 150f;" in source
    assert "_entityShadowMesh != null" in source
    assert "Voxel entity shadow mesh uploaded" in source
    assert "|| (!entity.IsRendered && !isLocalPlayer)" not in source
    assert "IsBlockVolumeOccludingRay(" in source
    assert "Math.Abs(localX - localZ) <= crossHalfThickness" in source
    assert "block.GetCollisionBoxes(blocks, position)" in source
    assert "DrawNativeShadowReceiver(player, render)" in source
    assert "if (_useNativeSilhouetteShadows)" in source
    assert "_useNativeSilhouetteShadows\n                    && (_silhouetteFramebuffer == null || _silhouetteFramebufferBuild == null)" in source
    assert "build.RawShadowMask[index] = _useVoxelTerrainShadows" in source
    assert "_useVoxelTerrainShadows\n                        && IsPointOccluded(" in source
    assert "if (!isReceiverBlock && block != null && block.Id != 0)" in source
    assert "!IsMeshSilhouetteBlock(block)" not in source[source.index("private bool IsPointOccluded("):source.index("private bool IsBlockVolumeOccludingRay(")]
    assert "MeshData meshData = _useVoxelTerrainShadows" in source
    assert "MeshData receiverData = _useNativeSilhouetteShadows" in source
    assert "RebuildNativeShadowMap(player, sunX, sunY, sunZ, deltaTime, now)" in source
    assert "GetDefaultBlockMeshRef(caster.Block)" not in source
    assert "shadowMapQuality" not in source

    # When native is selected without Voxel, the voxel pass stays inactive.
    native_draw_start = source.index("if (_terrainShadowMesh == null && _silhouetteReceiverMesh == null\n                    && _entityShadowMesh == null) return;")
    native_draw_end = source.index("if (_useNativeSilhouetteShadows)\n                    LogNativeDiagnostics", native_draw_start)
    native_draw = source[native_draw_start:native_draw_end]
    assert "bool nativeReceiverDrawn = false;" in native_draw
    assert "if (_useVoxelTerrainShadows" in native_draw
    assert "(_terrainShadowMesh != null || _entityShadowMesh != null)" in native_draw
    assert "&& (!_useNativeSilhouetteShadows || !nativeReceiverDrawn)" in native_draw
    assert "&& !nativeDebugIsolationActive" in native_draw
    assert "_program.Use();" in native_draw
    assert "if (_useVoxelTerrainShadows && !_useNativeSilhouetteShadows && _program == null) return;" in source
    assert "_shaderRebuildPending = _useVoxelTerrainShadows;" in source
    assert "private bool DrawNativeShadowReceiver(" in source
    assert "nativeReceiverDrawn = DrawNativeShadowReceiver(player, render);" in source

    # Prefer the GLES 3.x mandatory depth format before the compatibility fallback.
    depth_format_start = source.index("EnumTextureInternalFormat[] depthFormats")
    depth_format_end = source.index("string[] formatNames", depth_format_start)
    depth_formats = source[depth_format_start:depth_format_end]
    assert depth_formats.index("33190") < depth_formats.index("DepthComponent32")

    # Restore the block shadow shader state after the entity renderer.
    block_pass = source.index("DrawBlockShadowCasters(\n                    blockProgram, renderOrigin, render,")
    assert "ConfigureChunkShadowProgram(blockProgram, lightViewProjection, renderOrigin, render);" in source[:block_pass][-300:]
    bias_index = source.index("float depthBias = 0.00025f")
    assert "_shadowMapSunY" in source and "_lastSunY" not in source[bias_index - 250:bias_index + 250]
    assert "GL_VERSION" not in source or 'ReadGlString("Version")' in source
    assert "const float depthBias = 0.0014" not in source

    assert "entityAtlas.AtlasTextures" not in source
    assert "entityAtlas.AtlasTextures.Count" not in source

    # Uploaded geometry and the private framebuffer must be released.
    assert "entry.Value?.Dispose()" in source
    assert "DestroyFrameBuffer(_silhouetteFramebuffer)" in source
    assert "DestroyFrameBuffer(_silhouetteFramebufferBuild)" in source
    assert "render.CurrentFrameBuffer = previousFramebuffer" in source
    assert "render.PMatrix.Pop()" in source and "render.MvMatrix.Pop()" in source

    # A stale engine scissor or depth-write mask must not clip the private depth clear.
    clear_method = source.index("private void RebuildNativeShadowMap(")
    clear_index = source.index("render.ClearFrameBuffer(", clear_method)
    depth_mask_index = source.rindex("render.GLDepthMask(true);", clear_method, clear_index)
    scissor_disable_index = source.rindex("render.GlScissorFlag(false);", clear_method, clear_index)
    assert depth_mask_index < clear_index
    assert scissor_disable_index < clear_index
    assert "true,\n                    true);" in source[clear_index:clear_index + 300]
    assert "if (scissorAdjusted) render.GlScissorFlag(restoreScissor);" in source
    assert "render.ScissorStack" not in source
    assert 'PropertyInfo stackProperty = render.GetType().GetProperty("ScissorStack");' in source
    assert "System.Collections.Generic.Stack<T>" in source
    assert "build.SurfaceHeights[index] + SilhouetteReceiverHeightOffset" in source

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
    print("PASS: CARL Shadows 0.6.36 lazy Android GUI, 0.6.10 Native capture, magenta debug and live diagnostics")


if __name__ == "__main__":
    main()
