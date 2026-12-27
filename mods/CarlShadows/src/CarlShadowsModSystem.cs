using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Reflection;
using Vintagestory.API.Client;
using Vintagestory.API.Common;
using Vintagestory.API.Common.Entities;
using Vintagestory.API.MathTools;

namespace CarlShadows
{
    /// <summary>
    /// Client-only simulated shadow renderer. Builds a low-resolution terrain
    /// occlusion mask and adds soft projected silhouettes for nearby rendered entities.
    /// It does not read or modify the engine's native shadow-map buffers.
    /// </summary>
    public sealed class CarlShadowsConfig
    {
        public bool Enabled = true;
        public float ShadowOpacity = 0.40f;
    }

    public sealed class CarlShadowsModSystem : ModSystem
    {
        private const string ConfigFileName = "carlshadows.json";
        private ICoreClientAPI _api;
        private CarlShadowsRenderer _renderer;

        public override bool ShouldLoad(EnumAppSide forSide)
        {
            return forSide == EnumAppSide.Client;
        }

        public override void StartClientSide(ICoreClientAPI api)
        {
            base.StartClientSide(api);
            _api = api;

            try
            {
                CarlShadowsConfig config;
                try
                {
                    config = api.LoadModConfig<CarlShadowsConfig>(ConfigFileName);
                    if (config == null)
                    {
                        config = new CarlShadowsConfig();
                        api.StoreModConfig(config, ConfigFileName);
                    }
                }
                catch (Exception configError)
                {
                    // Never overwrite a config file that failed to parse.
                    api.Logger.Error("[CARL Shadows] Could not read {0}; using defaults without saving: {1}",
                        ConfigFileName, configError);
                    config = new CarlShadowsConfig();
                }

                if (!config.Enabled)
                {
                    api.Logger.Notification("[CARL Shadows] Disabled by carlshadows.json.");
                    return;
                }

                float opacity = float.IsNaN(config.ShadowOpacity)
                    ? 0.40f : Math.Max(0.05f, Math.Min(0.80f, config.ShadowOpacity));
                _renderer = new CarlShadowsRenderer(api, opacity);
                api.Event.ReloadShader += OnReloadShader;
                api.Event.RegisterRenderer(_renderer, EnumRenderStage.Opaque, "CARL Shadows");
                api.Logger.Notification("[CARL Shadows] Simulated terrain/entity shadows active; opacity {0:F2}. "
                    + "Native shadow maps are not used by this renderer.", opacity);
            }
            catch (Exception exception)
            {
                api.Event.ReloadShader -= OnReloadShader;
                api.Logger.Error("[CARL Shadows] Renderer could not be initialized: {0}", exception);
                _renderer?.Dispose();
                _renderer = null;
            }
        }

        private bool OnReloadShader()
        {
            if (_api == null || _renderer == null) return true;

            // The engine disposes compiled programs during a graphics reload.
            // Recreate ours on the main thread after that reload has completed.
            try
            {
                _api.Event.RegisterCallback(_ =>
                {
                    if (_renderer != null) _renderer.NotifyShaderReload();
                }, 150, true);
            }
            catch (Exception exception)
            {
                _api.Logger.Warning("[CARL Shadows] Could not schedule shader recovery: {0}", exception.Message);
            }

            return true;
        }

        public override void Dispose()
        {
            if (_api != null) _api.Event.ReloadShader -= OnReloadShader;
            if (_api != null && _renderer != null)
            {
                _api.Event.UnregisterRenderer(_renderer, EnumRenderStage.Opaque);
                _renderer.Dispose();
            }

            _renderer = null;
            _api = null;
            base.Dispose();
        }
    }

    internal sealed class CarlShadowsRenderer : IRenderer
    {
        // One cell per world block. Each cell owns a flat quad at its own height,
        // so height-map steps cannot delete whole patches or stretch across cliffs.
        private const int GridSize = 36;
        private const float GridRadius = 18f;
        private const float RayLength = 36f;
        private const float RefreshIntervalMs = 650f;
        private const float MaxPlayerDrift = 7.5f;
        private const int TerrainRowsPerFrame = 1;
        private const float EntityRefreshIntervalMs = 33f;
        private const int MaxEntityShadows = 8;
        private const int MaxShapePartsPerEntity = 48;
        private const int MaxShadowPolygons = 320;
        private const float EntityShadowStrength = 0.74f;
        private const float TerrainShadowStrength = 0.96f;
        private static int _programSequence;

        private sealed class TerrainBuildState
        {
            public readonly double OriginX;
            public readonly double OriginY;
            public readonly double OriginZ;
            public readonly float SunX;
            public readonly float SunY;
            public readonly float SunZ;
            public readonly float[] RawShadowMask = new float[GridSize * GridSize];
            public readonly int[] SurfaceHeights = new int[GridSize * GridSize];
            public int NextRow;
            public int FramesProcessed;
            public long WorkTicks;

            public TerrainBuildState(
                double originX, double originY, double originZ,
                float sunX, float sunY, float sunZ)
            {
                OriginX = originX;
                OriginY = originY;
                OriginZ = originZ;
                SunX = sunX;
                SunY = sunY;
                SunZ = sunZ;
            }
        }

        private const string VertexShaderSource = @"#version 330 core
layout(location = 0) in vec3 vertexPosition;
layout(location = 2) in vec4 vertexColor;

uniform mat4 projectionMatrix;
uniform mat4 viewMatrix;
uniform mat4 modelMatrix;

out float shadowVertexAlpha;

void main()
{
    shadowVertexAlpha = vertexColor.a;
    gl_Position = projectionMatrix * viewMatrix * modelMatrix * vec4(vertexPosition, 1.0);
}";

        private const string FragmentShaderSource = @"#version 330 core
in float shadowVertexAlpha;

uniform float shadowOpacity;

out vec4 fragColor;

void main()
{
    float alpha = clamp(shadowVertexAlpha * shadowOpacity, 0.0, 1.0);
    fragColor = vec4(0.012, 0.016, 0.012, alpha);
}";

        private readonly ICoreClientAPI _api;
        private readonly float _shadowOpacity;
        private IShaderProgram _program;
        private MeshRef _terrainShadowMesh;
        private MeshRef _entityShadowMesh;
        private TerrainBuildState _terrainBuild;
        private readonly Dictionary<long, int> _entityGroundHeightCache =
            new Dictionary<long, int>(2048);
        private readonly Dictionary<Shape, ShapeModelCache> _shapeModelCache =
            new Dictionary<Shape, ShapeModelCache>(32);
        private readonly Dictionary<ShapeElement[], ShapeModelCache> _animatorShapeModelCache =
            new Dictionary<ShapeElement[], ShapeModelCache>(8);
        private double _entityMeshOriginX;
        private double _entityMeshOriginY;
        private double _entityMeshOriginZ;
        private long _lastEntityRefreshMs;
        private double _meshOriginX;
        private double _meshOriginY;
        private double _meshOriginZ;
        private long _lastRefreshMs;
        private float _lastSunX = float.NaN;
        private float _lastSunY = float.NaN;
        private float _lastSunZ = float.NaN;
        private bool _disposed;
        private bool _loggedFirstMesh;
        private bool _loggedSunVector;
        private bool _loggedLocalPlayerShadowProbe;
        private bool _hasGeneratedAtLeastOnce;
        private bool _shaderRebuildPending;
        private bool _loggedShaderFailure;
        private long _nextShaderRetryMs;

        public double RenderOrder => 0.48;
        public int RenderRange => 48;

        public CarlShadowsRenderer(ICoreClientAPI api, float shadowOpacity)
        {
            _api = api ?? throw new ArgumentNullException(nameof(api));
            _shadowOpacity = Math.Max(0.05f, Math.Min(0.80f, shadowOpacity));
            CreateShader();
        }

        private void CreateShader()
        {
            IShaderProgram program = null;
            try
            {
                IShader vertex = _api.Shader.NewShader(EnumShaderType.VertexShader);
                vertex.Code = VertexShaderSource;

                IShader fragment = _api.Shader.NewShader(EnumShaderType.FragmentShader);
                fragment.Code = FragmentShaderSource;

                program = _api.Shader.NewShaderProgram();
                program.VertexShader = vertex;
                program.FragmentShader = fragment;

                // Use a fresh registry name after each engine shader reload. The previous
                // program may already have been disposed by the engine's shader manager.
                string shaderName = "carlshadows-" +
                    System.Threading.Interlocked.Increment(ref _programSequence).ToString();
                _api.Shader.RegisterMemoryShaderProgram(shaderName, program);

                if (!program.Compile())
                {
                    throw new InvalidOperationException("The CARL Shadows GLSL program did not compile.");
                }

                _program = program;
                _shaderRebuildPending = false;
                _loggedShaderFailure = false;
            }
            catch
            {
                try { program?.Dispose(); } catch { }
                throw;
            }
        }

        public void NotifyShaderReload()
        {
            if (_disposed) return;

            // Do not dispose the old reference here: the engine may already own and
            // have disposed it as part of ReloadShaders().
            _program = null;
            _shaderRebuildPending = true;
            _nextShaderRetryMs = 0;
        }

        public void OnRenderFrame(float deltaTime, EnumRenderStage stage)
        {
            if (_disposed || stage != EnumRenderStage.Opaque) return;

            long frameNow = _api.ElapsedMilliseconds;
            if (_program == null || _shaderRebuildPending)
            {
                if (frameNow < _nextShaderRetryMs) return;
                _shaderRebuildPending = false;
                try
                {
                    CreateShader();
                }
                catch (Exception shaderError)
                {
                    _program = null;
                    _shaderRebuildPending = true;
                    _nextShaderRetryMs = frameNow + 2500;
                    if (!_loggedShaderFailure)
                    {
                        _api.Logger.Warning("[CARL Shadows] Shader recreation failed; retrying safely: {0}",
                            shaderError.Message);
                        _loggedShaderFailure = true;
                    }
                    return;
                }
            }

            if (_program == null) return;

            try
            {
                EntityAgent player = _api.World?.Player?.Entity;
                if (player == null || player.Pos == null) return;

                // The height-map APIs used by this prototype describe the main world only.
                if (player.Pos.Dimension != 0)
                {
                    _terrainBuild = null;
                    DeleteTerrainMesh();
                    DeleteEntityShadowMesh();
                    _hasGeneratedAtLeastOnce = true;
                    _lastRefreshMs = _api.ElapsedMilliseconds;
                    return;
                }

                IClientGameCalendar calendar = _api.World.Calendar as IClientGameCalendar;
                if (calendar == null)
                {
                    _terrainBuild = null;
                    DeleteTerrainMesh();
                    DeleteEntityShadowMesh();
                    _hasGeneratedAtLeastOnce = true;
                    return;
                }

                // Use the exact vector used by the client sky, including latitude and season.
                Vec3f sunDirection = calendar.SunPositionNormalized;
                float sunLength = (float)Math.Sqrt(
                    sunDirection.X * sunDirection.X +
                    sunDirection.Y * sunDirection.Y +
                    sunDirection.Z * sunDirection.Z);

                if (sunLength < 0.001f)
                {
                    _terrainBuild = null;
                    DeleteTerrainMesh();
                    DeleteEntityShadowMesh();
                    _hasGeneratedAtLeastOnce = true;
                    return;
                }

                float sunX = sunDirection.X / sunLength;
                float sunY = sunDirection.Y / sunLength;
                float sunZ = sunDirection.Z / sunLength;
                float daylight = calendar.DayLightStrength;
                long now = _api.ElapsedMilliseconds;

                // No direct sunlight below the horizon: remove the daytime terrain overlay.
                if (daylight <= 0.015f || sunY <= 0.015f)
                {
                    _terrainBuild = null;
                    DeleteTerrainMesh();
                    DeleteEntityShadowMesh();
                    _lastEntityRefreshMs = now;
                    _meshOriginX = player.Pos.X;
                    _meshOriginY = player.Pos.Y;
                    _meshOriginZ = player.Pos.Z;
                    _lastSunX = sunX;
                    _lastSunY = sunY;
                    _lastSunZ = sunZ;
                    _lastRefreshMs = now;
                    _hasGeneratedAtLeastOnce = true;
                    return;
                }

                // _meshOriginX/Z are the lower-left block-cell corner of the grid.
                double dx = player.Pos.X - (_meshOriginX + GridRadius);
                double dz = player.Pos.Z - (_meshOriginZ + GridRadius);
                bool recenter = !_hasGeneratedAtLeastOnce
                    || dx * dx + dz * dz >= MaxPlayerDrift * MaxPlayerDrift;
                float sunDeltaX = sunX - _lastSunX;
                float sunDeltaY = sunY - _lastSunY;
                float sunDeltaZ = sunZ - _lastSunZ;
                bool sunMoved = float.IsNaN(_lastSunX)
                    || sunDeltaX * sunDeltaX + sunDeltaY * sunDeltaY + sunDeltaZ * sunDeltaZ > 0.0008f;

                // DDA sampling is deliberately spread over frames. The old 64x64
                // build queried thousands of voxel cells synchronously in one frame.
                if (_terrainBuild == null
                    && (recenter || sunMoved || now - _lastRefreshMs >= (long)RefreshIntervalMs))
                {
                    double originX = Math.Floor(player.Pos.X - GridRadius);
                    double originZ = Math.Floor(player.Pos.Z - GridRadius);
                    StartTerrainShadowBuild(originX, player.Pos.Y, originZ, sunX, sunY, sunZ);
                }

                if (_terrainBuild != null) ProcessTerrainShadowBuild();

                if (now - _lastEntityRefreshMs >= (long)EntityRefreshIntervalMs)
                {
                    RebuildEntityShadowMesh(player, sunX, sunY, sunZ, now);
                }

                if (_terrainShadowMesh == null && _entityShadowMesh == null) return;

                IRenderAPI render = _api.Render;
                _program.Use();
                _program.UniformMatrix("projectionMatrix", render.CurrentProjectionMatrix);
                _program.UniformMatrix("viewMatrix", render.CameraMatrixOriginf);
                _program.Uniform("shadowOpacity", _shadowOpacity);

                render.GLEnableDepthTest();
                render.GLDepthMask(false);
                render.GlToggleBlend(true, EnumBlendMode.Standard);

                if (_terrainShadowMesh != null)
                {
                    float[] terrainModel = IdentityMatrix();
                    terrainModel[12] = (float)(_meshOriginX - player.Pos.X);
                    terrainModel[13] = (float)(_meshOriginY - player.Pos.Y);
                    terrainModel[14] = (float)(_meshOriginZ - player.Pos.Z);
                    _program.UniformMatrix("modelMatrix", terrainModel);
                    render.RenderMesh(_terrainShadowMesh);
                }

                if (_entityShadowMesh != null)
                {
                    float[] entityModel = IdentityMatrix();
                    entityModel[12] = (float)(_entityMeshOriginX - player.Pos.X);
                    entityModel[13] = (float)(_entityMeshOriginY - player.Pos.Y);
                    entityModel[14] = (float)(_entityMeshOriginZ - player.Pos.Z);
                    _program.UniformMatrix("modelMatrix", entityModel);
                    render.RenderMesh(_entityShadowMesh);
                }

                render.GlToggleBlend(false, EnumBlendMode.Standard);
                render.GLDepthMask(true);
                _program.Stop();
            }
            catch (Exception exception)
            {
                if (exception.Message != null && exception.Message.IndexOf(
                    "disposed shader", StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    NotifyShaderReload();
                }

                try
                {
                    _api.Render.GlToggleBlend(false, EnumBlendMode.Standard);
                    _api.Render.GLDepthMask(true);
                    if (_program != null) _program.Stop();
                }
                catch
                {
                    // A failed frame must not terminate the game render loop.
                }

                if (!_loggedFirstMesh)
                {
                    _api.Logger.Warning("[CARL Shadows] Shadow frame skipped: {0}", exception.Message);
                    _loggedFirstMesh = true;
                }
            }
        }

        private void StartTerrainShadowBuild(
            double originX,
            double originY,
            double originZ,
            float sunX,
            float sunY,
            float sunZ)
        {
            _terrainBuild = new TerrainBuildState(
                originX, originY, originZ, sunX, sunY, sunZ);
        }

        private void ProcessTerrainShadowBuild()
        {
            TerrainBuildState build = _terrainBuild;
            if (build == null) return;

            long workStart = Stopwatch.GetTimestamp();
            IBlockAccessor blocks = _api.World.BlockAccessor;
            int endRow = Math.Min(GridSize, build.NextRow + TerrainRowsPerFrame);
            for (int z = build.NextRow; z < endRow; z++)
            {
                int worldZ = (int)build.OriginZ + z;
                for (int x = 0; x < GridSize; x++)
                {
                    int index = z * GridSize + x;
                    int worldX = (int)build.OriginX + x;
                    int topBlockY = blocks.GetRainMapHeightAt(worldX, worldZ);
                    int surfaceY = Math.Max(1, topBlockY + 1);

                    build.SurfaceHeights[index] = surfaceY;
                    build.RawShadowMask[index] = IsPointOccluded(
                        blocks, worldX, surfaceY, worldZ,
                        build.SunX, build.SunY, build.SunZ)
                        ? TerrainShadowStrength : 0f;
                }
            }

            build.WorkTicks += Stopwatch.GetTimestamp() - workStart;
            build.FramesProcessed++;
            build.NextRow = endRow;
            if (build.NextRow >= GridSize) FinishTerrainShadowBuild(build);
        }

        private void FinishTerrainShadowBuild(TerrainBuildState build)
        {
            long meshStart = Stopwatch.GetTimestamp();
            MeshData meshData = BuildTerrainMesh(build);
            MeshRef newMesh = null;
            try
            {
                newMesh = _api.Render.UploadMesh(meshData);
            }
            finally
            {
                meshData.Dispose();
            }
            double meshMilliseconds =
                (Stopwatch.GetTimestamp() - meshStart) * 1000.0 / Stopwatch.Frequency;
            double samplingMilliseconds =
                build.WorkTicks * 1000.0 / Stopwatch.Frequency;
            if (samplingMilliseconds >= 30.0 || meshMilliseconds >= 25.0)
            {
                _api.Logger.Warning(
                    "[CARL Shadows] Terrain update cost: sampling {0:F1} ms across {1} frames; mesh build/upload {2:F1} ms.",
                    samplingMilliseconds, build.FramesProcessed, meshMilliseconds);
            }

            MeshRef previousMesh = _terrainShadowMesh;
            _terrainShadowMesh = newMesh;
            _meshOriginX = build.OriginX;
            _meshOriginY = build.OriginY;
            _meshOriginZ = build.OriginZ;
            _lastRefreshMs = _api.ElapsedMilliseconds;
            _lastSunX = build.SunX;
            _lastSunY = build.SunY;
            _lastSunZ = build.SunZ;
            _hasGeneratedAtLeastOnce = true;
            if (ReferenceEquals(_terrainBuild, build)) _terrainBuild = null;

            if (previousMesh != null) _api.Render.DeleteMesh(previousMesh);

            if (!_loggedSunVector)
            {
                _api.Logger.Notification(
                    "[CARL Shadows] Block-cell shadow grid ready; sun ({0:F3}, {1:F3}, {2:F3}).",
                    build.SunX, build.SunY, build.SunZ);
                _loggedSunVector = true;
            }
        }

        private MeshData BuildTerrainMesh(TerrainBuildState build)
        {
            int cellCount = GridSize * GridSize;
            int vertexCount = cellCount * 4;
            int indexCount = cellCount * 6;
            MeshData data = new MeshData(vertexCount, indexCount, false, true, true, false);
            data.mode = EnumDrawMode.Triangles;
            data.XyzStatic = true;
            data.UvStatic = true;
            data.RgbaStatic = true;
            data.IndicesStatic = true;

            float[] softenedMask = SoftenShadowMask(build.RawShadowMask, build.SurfaceHeights);
            byte[] vertexColor = new byte[] { 2, 3, 2, 0 };

            // Each world block receives its own flat quad at that column's actual
            // rain-map surface. This removes the old height-threshold holes and
            // prevents interpolation from stretching a shadow across a cliff.
            for (int z = 0; z < GridSize; z++)
            {
                for (int x = 0; x < GridSize; x++)
                {
                    int cellIndex = z * GridSize + x;
                    int vertexBase = cellIndex * 4;
                    float edgeDistance = Math.Min(
                        Math.Min(x, GridSize - 1 - x),
                        Math.Min(z, GridSize - 1 - z));
                    float edgeFade = SmoothStep(0f, 3f, edgeDistance);
                    float alpha = softenedMask[cellIndex] * edgeFade;
                    vertexColor[3] = (byte)Math.Max(0, Math.Min(255,
                        (int)Math.Round(alpha * 255f)));

                    // The mesh origin is the lower-left world block corner,
                    // so cell coordinates are local 0..GridSize, not centered.
                    float x0 = x;
                    float z0 = z;
                    float surfaceY = build.SurfaceHeights[cellIndex] + 0.045f
                        - (float)build.OriginY;

                    data.AddVertex(x0, surfaceY, z0, 0f, 0f, vertexColor);
                    data.AddVertex(x0, surfaceY, z0 + 1f, 0f, 0f, vertexColor);
                    data.AddVertex(x0 + 1f, surfaceY, z0 + 1f, 0f, 0f, vertexColor);
                    data.AddVertex(x0 + 1f, surfaceY, z0, 0f, 0f, vertexColor);

                    if (alpha >= 0.015f)
                    {
                        data.AddIndices(
                            vertexBase, vertexBase + 1, vertexBase + 2,
                            vertexBase, vertexBase + 2, vertexBase + 3);
                    }
                }
            }

            return data;
        }

        private struct ShadowPoint
        {
            public float X;
            public float Z;

            public ShadowPoint(float x, float z)
            {
                X = x;
                Z = z;
            }
        }

        private sealed class ShadowPolygon
        {
            public float[] X;
            public float[] Z;
            public float Strength;
        }

        private sealed class ShapeModelCache
        {
            public readonly List<ShapeElement> Elements = new List<ShapeElement>(64);
            public readonly Dictionary<ShapeElement, float[]> StaticMatrices =
                new Dictionary<ShapeElement, float[]>(64);
            public double MinX = double.MaxValue;
            public double MinY = double.MaxValue;
            public double MinZ = double.MaxValue;
            public double MaxX = double.MinValue;
            public double MaxY = double.MinValue;
            public double MaxZ = double.MinValue;
        }

        private sealed class AnimatorPoseDiagnostics
        {
            public string AnimatorType = "none";
            public int RootPoseCount;
            public int ActiveAnimationCount;
            public bool HasCalculateMatrices;
            public bool CalculateMatricesEnabled;
            public bool RecalculationAttempted;
            public bool RecalculationSucceeded;
        }

        private List<ShadowPolygon> CollectEntityShadows(
            double originX,
            double originY,
            double originZ,
            float sunX,
            float sunY,
            float sunZ)
        {
            List<ShadowPolygon> shadows = new List<ShadowPolygon>(MaxEntityShadows * 8);
            IClientWorldAccessor clientWorld = _api.World as IClientWorldAccessor;
            if (clientWorld == null || sunY <= 0.015f) return shadows;

            IBlockAccessor blocks = _api.World.BlockAccessor;
            double maxDistance = GridRadius + 10.0;
            Entity[] nearbyEntities = clientWorld.GetEntitiesAround(
                new Vec3d(originX, originY, originZ),
                (float)(maxDistance + 6.0),
                48f);

            EntityAgent localPlayerEntity = _api.World?.Player?.Entity;
            List<Entity> candidates = new List<Entity>(
                (nearbyEntities == null ? 0 : nearbyEntities.Length) + 1);
            bool localPlayerIncluded = false;

            if (nearbyEntities != null)
            {
                for (int i = 0; i < nearbyEntities.Length; i++)
                {
                    Entity candidate = nearbyEntities[i];
                    if (candidate == null) continue;
                    if (ReferenceEquals(candidate, localPlayerEntity))
                    {
                        if (localPlayerIncluded) continue;
                        localPlayerIncluded = true;
                    }
                    candidates.Add(candidate);
                }
            }

            // The local first-person player is not guaranteed to be present in the
            // spatial query (and IsRendered is false in first person). Add it explicitly.
            if (localPlayerEntity != null && !localPlayerIncluded)
            {
                candidates.Insert(0, localPlayerEntity);
            }
            else if (localPlayerEntity != null && candidates.Count > 0
                && !ReferenceEquals(candidates[0], localPlayerEntity))
            {
                int playerIndex = candidates.FindIndex(
                    candidate => ReferenceEquals(candidate, localPlayerEntity));
                if (playerIndex > 0)
                {
                    Entity first = candidates[0];
                    candidates[0] = candidates[playerIndex];
                    candidates[playerIndex] = first;
                }
            }

            int acceptedEntities = 0;
            for (int entityIndex = 0; entityIndex < candidates.Count; entityIndex++)
            {
                if (acceptedEntities >= MaxEntityShadows
                    || shadows.Count >= MaxShadowPolygons) break;

                Entity entity = candidates[entityIndex];
                bool isLocalPlayer = ReferenceEquals(entity, localPlayerEntity);
                if (entity == null || entity.Pos == null
                    || (!entity.IsRendered && !isLocalPlayer)
                    || (!entity.IsCreature && !isLocalPlayer)) continue;
                if (entity.Pos.Dimension != 0) continue;

                double entityDx = entity.Pos.X - originX;
                double entityDz = entity.Pos.Z - originZ;
                if (entityDx * entityDx + entityDz * entityDz > maxDistance * maxDistance) continue;

                int floorX = (int)Math.Floor(entity.Pos.X);
                int floorZ = (int)Math.Floor(entity.Pos.Z);
                double groundY = GetCachedRainMapHeightAt(blocks, floorX, floorZ) + 1.0;
                Shape shape = entity.Properties != null && entity.Properties.Client != null
                    ? entity.Properties.Client.LoadedShapeForEntity : null;
                bool addedShape = false;

                // Use the exact ShapeElement instances owned by the animator. The
                // separately loaded entity shape can be a different resource instance,
                // which makes identity-based pose lookup fail even for matching names.
                object animator = entity.AnimManager == null
                    ? null : entity.AnimManager.Animator;
                ShapeElement[] animatorRootElements =
                    ReadReflectedProperty(animator, "RootElements") as ShapeElement[];
                ShapeModelCache shapeCache = GetShapeModelCache(shape, animatorRootElements);

                AnimatorPoseDiagnostics poseDiagnostics;
                Dictionary<ShapeElement, float[]> animatedMatrices =
                    CollectAnimatedPoseMatrices(
                        entity,
                        shapeCache == null ? 8 : shapeCache.Elements.Count,
                        out poseDiagnostics);

                if (isLocalPlayer && !_loggedLocalPlayerShadowProbe)
                {
                    int matchedPoseCount = 0;
                    if (shapeCache != null)
                    {
                        for (int poseIndex = 0; poseIndex < shapeCache.Elements.Count; poseIndex++)
                        {
                            if (animatedMatrices.ContainsKey(shapeCache.Elements[poseIndex]))
                            {
                                matchedPoseCount++;
                            }
                        }
                    }

                    string shapeSource = animatorRootElements != null && animatorRootElements.Length > 0
                        ? "animator-root-elements"
                        : (shape == null ? "none" : "loaded-shape");
                    string calculateMatrices = !poseDiagnostics.HasCalculateMatrices
                        ? "unknown"
                        : (poseDiagnostics.CalculateMatricesEnabled ? "true" : "false");

                    _api.Logger.Notification(
                        "[CARL Shadows] Local player pose probe: source={0}, shape parts={1}, root poses={2}, matches={3}, active animations={4}, CalculateMatrices={5}, recalc attempted={6}, recalc succeeded={7}, animator={8}.",
                        shapeSource,
                        shapeCache == null ? 0 : shapeCache.Elements.Count,
                        poseDiagnostics.RootPoseCount,
                        matchedPoseCount,
                        poseDiagnostics.ActiveAnimationCount,
                        calculateMatrices,
                        poseDiagnostics.RecalculationAttempted,
                        poseDiagnostics.RecalculationSucceeded,
                        poseDiagnostics.AnimatorType);
                    _loggedLocalPlayerShadowProbe = true;
                }

                if (shapeCache != null && shapeCache.Elements.Count > 0
                    && shapeCache.MaxY - shapeCache.MinY > 0.1
                    && shapeCache.MaxX - shapeCache.MinX > 0.1
                    && shapeCache.MaxZ - shapeCache.MinZ > 0.1)
                {
                    float yaw = entity is EntityAgent
                        ? ((EntityAgent)entity).BodyYaw : entity.Pos.Yaw;
                    float cosYaw = (float)Math.Cos(yaw);
                    float sinYaw = (float)Math.Sin(yaw);
                    int partCount = 0;

                    for (int elementIndex = 0;
                        elementIndex < shapeCache.Elements.Count;
                        elementIndex++)
                    {
                        if (partCount >= MaxShapePartsPerEntity
                            || shadows.Count >= MaxShadowPolygons) break;

                        ShapeElement element = shapeCache.Elements[elementIndex];
                        if (element.From == null || element.To == null
                            || element.From.Length < 3 || element.To.Length < 3) continue;

                        ShadowPolygon polygon = BuildShapeElementShadow(
                            entity, element, shapeCache, animatedMatrices,
                            groundY, sunX, sunY, sunZ, cosYaw, sinYaw);
                        if (polygon == null) continue;

                        shadows.Add(polygon);
                        partCount++;
                        addedShape = true;
                    }
                }

                if (!addedShape && shadows.Count < MaxShadowPolygons)
                {
                    Cuboidf bounds = entity.OriginCollisionBox;
                    if (bounds == null || bounds.Empty) bounds = entity.CollisionBox;
                    if (bounds != null && !bounds.Empty)
                    {
                        ShadowPolygon fallback = BuildCollisionBoxShadow(
                            entity, bounds, groundY, sunX, sunY, sunZ);
                        if (fallback != null)
                        {
                            shadows.Add(fallback);
                            addedShape = true;
                        }
                    }
                }

                if (addedShape) acceptedEntities++;
            }

            return shadows;
        }

        private void CollectShapeElements(
            ShapeElement[] elements,
            List<ShapeElement> output)
        {
            if (elements == null) return;
            for (int i = 0; i < elements.Length; i++)
            {
                ShapeElement element = elements[i];
                if (element == null) continue;

                if (element.From != null && element.To != null
                    && element.From.Length >= 3 && element.To.Length >= 3)
                {
                    output.Add(element);
                }

                if (element.Children != null)
                {
                    CollectShapeElements(element.Children, output);
                }
            }
        }

        private ShapeModelCache GetShapeModelCache(
            Shape shape,
            ShapeElement[] animatorRootElements)
        {
            bool useAnimatorRootElements = animatorRootElements != null
                && animatorRootElements.Length > 0;
            bool useLoadedShape = !useAnimatorRootElements
                && shape != null && shape.Elements != null && shape.Elements.Length > 0;
            ShapeElement[] rootElements = useAnimatorRootElements
                ? animatorRootElements
                : (useLoadedShape ? shape.Elements : null);

            if (rootElements == null || rootElements.Length == 0) return null;

            ShapeModelCache cached;
            if (useAnimatorRootElements)
            {
                if (_animatorShapeModelCache.TryGetValue(rootElements, out cached)) return cached;
            }
            else if (useLoadedShape && _shapeModelCache.TryGetValue(shape, out cached))
            {
                return cached;
            }

            ShapeModelCache created = new ShapeModelCache();
            CollectShapeElements(rootElements, created.Elements);

            for (int elementIndex = 0; elementIndex < created.Elements.Count; elementIndex++)
            {
                ShapeElement element = created.Elements[elementIndex];
                if (element.From == null || element.To == null
                    || element.From.Length < 3 || element.To.Length < 3) continue;

                double sizeX = (element.To[0] - element.From[0]) / 16.0;
                double sizeY = (element.To[1] - element.From[1]) / 16.0;
                double sizeZ = (element.To[2] - element.From[2]) / 16.0;
                if (sizeX <= 0.0001 || sizeY <= 0.0001 || sizeZ <= 0.0001) continue;

                float[] modelMatrix;
                try
                {
                    modelMatrix = BuildStaticElementModelMatrix(element);
                }
                catch
                {
                    continue;
                }

                created.StaticMatrices[element] = modelMatrix;
                for (int corner = 0; corner < 8; corner++)
                {
                    double x = (corner & 1) == 0 ? 0.0 : sizeX;
                    double y = (corner & 2) == 0 ? 0.0 : sizeY;
                    double z = (corner & 4) == 0 ? 0.0 : sizeZ;
                    double modelX;
                    double modelY;
                    double modelZ;
                    TransformModelPoint(modelMatrix, x, y, z,
                        out modelX, out modelY, out modelZ);

                    if (double.IsNaN(modelX) || double.IsNaN(modelY) || double.IsNaN(modelZ)
                        || double.IsInfinity(modelX) || double.IsInfinity(modelY)
                        || double.IsInfinity(modelZ)) continue;

                    created.MinX = Math.Min(created.MinX, modelX);
                    created.MinY = Math.Min(created.MinY, modelY);
                    created.MinZ = Math.Min(created.MinZ, modelZ);
                    created.MaxX = Math.Max(created.MaxX, modelX);
                    created.MaxY = Math.Max(created.MaxY, modelY);
                    created.MaxZ = Math.Max(created.MaxZ, modelZ);
                }
            }

            // Keep both caches bounded because entity outfits and shape resources
            // can be reloaded independently while a world remains open.
            if (useAnimatorRootElements)
            {
                if (_animatorShapeModelCache.Count >= 64) _animatorShapeModelCache.Clear();
                _animatorShapeModelCache[rootElements] = created;
            }
            else if (useLoadedShape)
            {
                if (_shapeModelCache.Count >= 64) _shapeModelCache.Clear();
                _shapeModelCache[shape] = created;
            }

            return created;
        }

        private static Dictionary<ShapeElement, float[]> CollectAnimatedPoseMatrices(
            Entity entity,
            int capacity,
            out AnimatorPoseDiagnostics diagnostics)
        {
            diagnostics = new AnimatorPoseDiagnostics();
            Dictionary<ShapeElement, float[]> matrices =
                new Dictionary<ShapeElement, float[]>(Math.Max(8, capacity));
            try
            {
                object animator = entity.AnimManager == null
                    ? null : entity.AnimManager.Animator;
                if (animator == null) return matrices;

                diagnostics.AnimatorType = animator.GetType().FullName
                    ?? animator.GetType().Name;

                object activeCount = ReadReflectedProperty(animator, "ActiveAnimationCount");
                if (activeCount is int) diagnostics.ActiveAnimationCount = (int)activeCount;

                // Lazy-pose optimizers can defer matrix generation while the animation
                // clock continues. RecalculateMatrices rebuilds matrices at the current
                // frame with dt=0 and restores the CalculateMatrices flag afterwards.
                object calculateValue = ReadReflectedProperty(animator, "CalculateMatrices");
                if (calculateValue is bool)
                {
                    diagnostics.HasCalculateMatrices = true;
                    diagnostics.CalculateMatricesEnabled = (bool)calculateValue;
                    if (!diagnostics.CalculateMatricesEnabled)
                    {
                        diagnostics.RecalculationAttempted = true;
                        diagnostics.RecalculationSucceeded =
                            TryRecalculateAnimatorMatrices(animator);
                    }
                }

                object rootPoses = ReadReflectedProperty(animator, "RootPoses");
                diagnostics.RootPoseCount = GetReflectedCollectionCount(rootPoses);
                CollectPoseMatrices(rootPoses, matrices);
            }
            catch
            {
                // Static cached transforms remain available if the animator is not ready.
            }

            return matrices;
        }

        private static bool TryRecalculateAnimatorMatrices(object animator)
        {
            if (animator == null) return false;

            try
            {
                MethodInfo recalculate = animator.GetType().GetMethod(
                    "RecalculateMatrices",
                    BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic,
                    null,
                    Type.EmptyTypes,
                    null);
                if (recalculate == null) return false;

                recalculate.Invoke(animator, null);
                return true;
            }
            catch
            {
                return false;
            }
        }

        private static void CollectPoseMatrices(
            object poses,
            Dictionary<ShapeElement, float[]> output)
        {
            if (poses == null || output == null) return;

            int count = GetReflectedCollectionCount(poses);
            for (int i = 0; i < count; i++)
            {
                object pose = GetReflectedCollectionItem(poses, i);
                if (pose == null) continue;

                ShapeElement element = ReadReflectedProperty(pose, "ForElement") as ShapeElement;
                float[] matrix = ReadReflectedProperty(pose, "AnimModelMatrix") as float[];
                if (element != null && matrix != null && matrix.Length >= 16)
                {
                    output[element] = matrix;
                }

                object childPoses = ReadReflectedProperty(pose, "ChildElementPoses");
                if (childPoses != null) CollectPoseMatrices(childPoses, output);
            }
        }

        private static float[] GetElementModelMatrix(
            ShapeElement element,
            ShapeModelCache shapeCache,
            Dictionary<ShapeElement, float[]> animatedMatrices)
        {
            float[] matrix;
            if (animatedMatrices != null
                && animatedMatrices.TryGetValue(element, out matrix)
                && matrix != null && matrix.Length >= 16)
            {
                return matrix;
            }

            if (shapeCache != null
                && shapeCache.StaticMatrices.TryGetValue(element, out matrix)
                && matrix != null && matrix.Length >= 16)
            {
                return matrix;
            }

            return BuildStaticElementModelMatrix(element);
        }

        private static object ReadReflectedProperty(object target, string propertyName)
        {
            // Some Vintage Story API versions expose these values as public fields,
            // others as properties. Support both without importing their collection types.
            return ReadReflectedMember(target, propertyName);
        }

        private static int GetReflectedCollectionCount(object collection)
        {
            object count = ReadReflectedProperty(collection, "Count");
            return count is int ? (int)count : 0;
        }

        private static object GetReflectedCollectionItem(object collection, int index)
        {
            if (collection == null) return null;

            try
            {
                PropertyInfo itemProperty = collection.GetType().GetProperty(
                    "Item", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
                return itemProperty == null
                    ? null : itemProperty.GetValue(collection, new object[] { index });
            }
            catch
            {
                return null;
            }
        }

        private static object ReadReflectedMember(object target, string memberName)
        {
            if (target == null) return null;

            try
            {
                Type targetType = target.GetType();
                PropertyInfo property = targetType.GetProperty(
                    memberName, BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
                if (property != null) return property.GetValue(target, null);

                FieldInfo field = targetType.GetField(
                    memberName, BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
                return field == null ? null : field.GetValue(target);
            }
            catch
            {
                return null;
            }
        }

        private static float[] BuildStaticElementModelMatrix(ShapeElement element)
        {
            float[] modelMatrix = IdentityMatrix();

            // Compose the full ancestor chain directly. ShapeElement.ParentElement is
            // a field, so this avoids allocating the API's List<ShapeElement> from
            // GetParentPath for every model cuboid.
            List<ShapeElement> reversedParents = new List<ShapeElement>(16);
            object parent = ReadReflectedMember(element, "ParentElement");
            while (parent is ShapeElement && reversedParents.Count < 128)
            {
                ShapeElement parentElement = (ShapeElement)parent;
                reversedParents.Add(parentElement);
                parent = ReadReflectedMember(parentElement, "ParentElement");
            }

            for (int i = reversedParents.Count - 1; i >= 0; i--)
            {
                float[] localTransform = reversedParents[i].GetLocalTransformMatrix(0);
                Mat4f.Mul(modelMatrix, modelMatrix, localTransform);
            }

            float[] ownTransform = element.GetLocalTransformMatrix(0);
            Mat4f.Mul(modelMatrix, modelMatrix, ownTransform);
            return modelMatrix;
        }

        private static void TransformModelPoint(
            float[] matrix,
            double x,
            double y,
            double z,
            out double transformedX,
            out double transformedY,
            out double transformedZ)
        {
            transformedX = matrix[0] * x + matrix[4] * y
                + matrix[8] * z + matrix[12];
            transformedY = matrix[1] * x + matrix[5] * y
                + matrix[9] * z + matrix[13];
            transformedZ = matrix[2] * x + matrix[6] * y
                + matrix[10] * z + matrix[14];
        }

        private ShadowPolygon BuildShapeElementShadow(
            Entity entity,
            ShapeElement element,
            ShapeModelCache shapeCache,
            Dictionary<ShapeElement, float[]> animatedMatrices,
            double groundY,
            float sunX,
            float sunY,
            float sunZ,
            float cosYaw,
            float sinYaw)
        {
            List<ShadowPoint> projected = new List<ShadowPoint>(8);
            double[] from = element.From;
            double[] to = element.To;
            double sizeX = (to[0] - from[0]) / 16.0;
            double sizeY = (to[1] - from[1]) / 16.0;
            double sizeZ = (to[2] - from[2]) / 16.0;
            if (sizeX <= 0.0001 || sizeY <= 0.0001 || sizeZ <= 0.0001) return null;

            float[] modelMatrix;
            try
            {
                modelMatrix = GetElementModelMatrix(element, shapeCache, animatedMatrices);
            }
            catch
            {
                return null;
            }
            if (modelMatrix == null || modelMatrix.Length < 16) return null;

            double centerX = (shapeCache.MinX + shapeCache.MaxX) * 0.5;
            double minY = shapeCache.MinY;
            double centerZ = (shapeCache.MinZ + shapeCache.MaxZ) * 0.5;

            // Element matrices already include From, rotation origins, scale and
            // ancestor transforms. Their geometry is therefore local to 0..size.
            for (int corner = 0; corner < 8; corner++)
            {
                double modelX = (corner & 1) == 0 ? 0.0 : sizeX;
                double modelY = (corner & 2) == 0 ? 0.0 : sizeY;
                double modelZ = (corner & 4) == 0 ? 0.0 : sizeZ;
                double transformedX;
                double transformedY;
                double transformedZ;
                TransformModelPoint(modelMatrix, modelX, modelY, modelZ,
                    out transformedX, out transformedY, out transformedZ);

                double localX = transformedX - centerX;
                double localY = transformedY - minY;
                double localZ = transformedZ - centerZ;
                double worldX = entity.Pos.X + localX * cosYaw - localZ * sinYaw;
                double worldZ = entity.Pos.Z + localX * sinYaw + localZ * cosYaw;
                double worldY = entity.Pos.Y + localY;
                double height = Math.Max(0.02, worldY - groundY);
                double shadowX = worldX - sunX / Math.Max(0.12f, sunY) * height;
                double shadowZ = worldZ - sunZ / Math.Max(0.12f, sunY) * height;
                projected.Add(new ShadowPoint((float)shadowX, (float)shadowZ));
            }

            return BuildConvexShadowPolygon(projected, EntityShadowStrength);
        }

        private ShadowPolygon BuildCollisionBoxShadow(
            Entity entity,
            Cuboidf bounds,
            double groundY,
            float sunX,
            float sunY,
            float sunZ)
        {
            List<ShadowPoint> projected = new List<ShadowPoint>(8);
            for (int corner = 0; corner < 8; corner++)
            {
                double localX = (corner & 1) == 0 ? bounds.X1 : bounds.X2;
                double localY = (corner & 2) == 0 ? bounds.Y1 : bounds.Y2;
                double localZ = (corner & 4) == 0 ? bounds.Z1 : bounds.Z2;
                double worldX = entity.Pos.X + localX;
                double worldZ = entity.Pos.Z + localZ;
                double worldY = entity.Pos.Y + localY;
                double height = Math.Max(0.02, worldY - groundY);
                double shadowX = worldX - sunX / Math.Max(0.12f, sunY) * height;
                double shadowZ = worldZ - sunZ / Math.Max(0.12f, sunY) * height;
                projected.Add(new ShadowPoint((float)shadowX, (float)shadowZ));
            }

            return BuildConvexShadowPolygon(projected, EntityShadowStrength * 0.78f);
        }

        private ShadowPolygon BuildConvexShadowPolygon(List<ShadowPoint> input, float strength)
        {
            if (input == null || input.Count < 3) return null;
            input.Sort((a, b) =>
            {
                int compareX = a.X.CompareTo(b.X);
                return compareX != 0 ? compareX : a.Z.CompareTo(b.Z);
            });

            List<ShadowPoint> hull = new List<ShadowPoint>(input.Count * 2);
            for (int i = 0; i < input.Count; i++)
            {
                ShadowPoint point = input[i];
                while (hull.Count >= 2
                    && Cross(hull[hull.Count - 2], hull[hull.Count - 1], point) <= 0f)
                {
                    hull.RemoveAt(hull.Count - 1);
                }
                hull.Add(point);
            }

            int lowerCount = hull.Count;
            for (int i = input.Count - 2; i >= 0; i--)
            {
                ShadowPoint point = input[i];
                while (hull.Count > lowerCount
                    && Cross(hull[hull.Count - 2], hull[hull.Count - 1], point) <= 0f)
                {
                    hull.RemoveAt(hull.Count - 1);
                }
                hull.Add(point);
            }

            if (hull.Count > 1) hull.RemoveAt(hull.Count - 1);
            if (hull.Count < 3) return null;

            double area = 0.0;
            for (int i = 0; i < hull.Count; i++)
            {
                ShadowPoint a = hull[i];
                ShadowPoint b = hull[(i + 1) % hull.Count];
                area += (double)a.X * b.Z - (double)b.X * a.Z;
            }
            if (Math.Abs(area) < 0.0005) return null;

            // Clockwise X/Z winding gives upward-facing triangles in the game world.
            if (area > 0.0) hull.Reverse();

            float[] xs = new float[hull.Count];
            float[] zs = new float[hull.Count];
            for (int i = 0; i < hull.Count; i++)
            {
                xs[i] = hull[i].X;
                zs[i] = hull[i].Z;
            }

            return new ShadowPolygon { X = xs, Z = zs, Strength = strength };
        }

        private static float Cross(ShadowPoint a, ShadowPoint b, ShadowPoint c)
        {
            return (b.X - a.X) * (c.Z - a.Z) - (b.Z - a.Z) * (c.X - a.X);
        }

        private int GetCachedRainMapHeightAt(IBlockAccessor blocks, int worldX, int worldZ)
        {
            long key = ((long)worldX << 32) | (uint)worldZ;
            int height;
            if (_entityGroundHeightCache.TryGetValue(key, out height)) return height;
            height = blocks.GetRainMapHeightAt(worldX, worldZ);
            _entityGroundHeightCache[key] = height;
            return height;
        }

        private void RebuildEntityShadowMesh(
            EntityAgent player,
            float sunX,
            float sunY,
            float sunZ,
            long now)
        {
            long rebuildStart = Stopwatch.GetTimestamp();
            if (player == null || player.Pos == null || sunY <= 0.015f)
            {
                DeleteEntityShadowMesh();
                _lastEntityRefreshMs = now;
                return;
            }

            double originX = player.Pos.X;
            double originY = player.Pos.Y;
            double originZ = player.Pos.Z;
            _entityGroundHeightCache.Clear();
            List<ShadowPolygon> polygons = CollectEntityShadows(
                originX, originY, originZ, sunX, sunY, sunZ);
            _lastEntityRefreshMs = now;

            if (polygons.Count == 0)
            {
                DeleteEntityShadowMesh();
                LogSlowEntityShadowUpdate(rebuildStart, 0);
                return;
            }

            int vertexCount = 0;
            int indexCount = 0;
            for (int i = 0; i < polygons.Count; i++)
            {
                int count = polygons[i].X.Length;
                vertexCount += count * 3 + 1;
                indexCount += count * 15;
            }

            MeshData data = new MeshData(vertexCount, indexCount, false, true, true, false);
            data.mode = EnumDrawMode.Triangles;
            data.XyzStatic = true;
            data.UvStatic = true;
            data.RgbaStatic = true;
            data.IndicesStatic = true;
            IBlockAccessor blocks = _api.World.BlockAccessor;
            byte[] color = new byte[] { 2, 3, 2, 0 };
            int vertexBase = 0;

            for (int polygonIndex = 0; polygonIndex < polygons.Count; polygonIndex++)
            {
                ShadowPolygon polygon = polygons[polygonIndex];
                int count = polygon.X.Length;
                float centerX = 0f;
                float centerZ = 0f;
                for (int i = 0; i < count; i++)
                {
                    centerX += polygon.X[i];
                    centerZ += polygon.Z[i];
                }
                centerX /= count;
                centerZ /= count;

                // One terrain sample per projected body part is sufficient.
                // Reusing it for all soft rings avoids hundreds of height-map reads
                // and keeps each polygon planar instead of warping its rings.
                int polygonGroundY = GetCachedRainMapHeightAt(
                    blocks, (int)Math.Floor(centerX), (int)Math.Floor(centerZ));
                float polygonWorldY = polygonGroundY + 1.055f;
                float[] scales = new float[] { 1.28f, 1.10f, 1.0f };
                float[] alphas = new float[] { 0f, 0.13f, 0.60f };
                for (int ring = 0; ring < 3; ring++)
                {
                    for (int i = 0; i < count; i++)
                    {
                        float worldX = centerX + (polygon.X[i] - centerX) * scales[ring];
                        float worldZ = centerZ + (polygon.Z[i] - centerZ) * scales[ring];
                        color[3] = (byte)Math.Max(0, Math.Min(255,
                            (int)Math.Round(alphas[ring] * polygon.Strength * 255f)));
                        data.AddVertex(
                            (float)(worldX - originX),
                            (float)(polygonWorldY - originY),
                            (float)(worldZ - originZ),
                            0f, 0f,
                            color);
                    }
                }

                int centerIndex = vertexBase + count * 3;
                color[3] = (byte)Math.Max(0, Math.Min(255,
                    (int)Math.Round(0.60f * polygon.Strength * 255f)));
                data.AddVertex(
                    (float)(centerX - originX),
                    (float)(polygonWorldY - originY),
                    (float)(centerZ - originZ),
                    0f, 0f, color);

                for (int i = 0; i < count; i++)
                {
                    int next = (i + 1) % count;
                    int outerA = vertexBase + i;
                    int outerB = vertexBase + next;
                    int middleA = vertexBase + count + i;
                    int middleB = vertexBase + count + next;
                    int innerA = vertexBase + count * 2 + i;
                    int innerB = vertexBase + count * 2 + next;

                    data.AddIndices(outerA, outerB, middleB, outerA, middleB, middleA);
                    data.AddIndices(middleA, middleB, innerB, middleA, innerB, innerA);
                    data.AddIndex(centerIndex);
                    data.AddIndex(innerA);
                    data.AddIndex(innerB);
                }

                vertexBase += count * 3 + 1;
            }

            MeshRef newMesh = null;
            try
            {
                newMesh = _api.Render.UploadMesh(data);
            }
            finally
            {
                data.Dispose();
            }

            MeshRef previousMesh = _entityShadowMesh;
            _entityShadowMesh = newMesh;
            _entityMeshOriginX = originX;
            _entityMeshOriginY = originY;
            _entityMeshOriginZ = originZ;
            if (previousMesh != null) _api.Render.DeleteMesh(previousMesh);
            LogSlowEntityShadowUpdate(rebuildStart, polygons.Count);
        }

        private void LogSlowEntityShadowUpdate(long startTicks, int polygonCount)
        {
            double elapsedMilliseconds =
                (Stopwatch.GetTimestamp() - startTicks) * 1000.0 / Stopwatch.Frequency;
            if (elapsedMilliseconds >= 25.0)
            {
                _api.Logger.Warning(
                    "[CARL Shadows] Entity shadow update took {0:F1} ms for {1} projected parts.",
                    elapsedMilliseconds, polygonCount);
            }
        }

        private static float[] SoftenShadowMask(float[] source, int[] surfaceHeights)
        {
            float[] result = new float[source.Length];
            for (int z = 0; z < GridSize; z++)
            {
                for (int x = 0; x < GridSize; x++)
                {
                    int cellIndex = z * GridSize + x;

                    // Never grow a shadow into a cell whose own sun ray is clear.
                    // This prevents the old 3x3 blur from painting a false shadow
                    // onto the block directly behind another block at the same height.
                    if (source[cellIndex] <= 0f)
                    {
                        result[cellIndex] = 0f;
                        continue;
                    }

                    int centerHeight = surfaceHeights[cellIndex];
                    float total = 0f;
                    float weightTotal = 0f;
                    for (int dz = -1; dz <= 1; dz++)
                    {
                        for (int dx = -1; dx <= 1; dx++)
                        {
                            int sampleX = x + dx;
                            int sampleZ = z + dz;
                            if (sampleX < 0 || sampleX >= GridSize
                                || sampleZ < 0 || sampleZ >= GridSize) continue;

                            int sampleIndex = sampleZ * GridSize + sampleX;
                            if (surfaceHeights[sampleIndex] != centerHeight) continue;

                            int weight = dx == 0 && dz == 0 ? 8
                                : (dx == 0 || dz == 0 ? 2 : 1);
                            total += source[sampleIndex] * weight;
                            weightTotal += weight;
                        }
                    }

                    result[cellIndex] = weightTotal > 0f
                        ? Math.Min(source[cellIndex], total / weightTotal)
                        : source[cellIndex];
                }
            }

            return result;
        }

        private static float SmoothStep(float edge0, float edge1, float value)
        {
            float amount = Math.Max(0f, Math.Min(1f, (value - edge0) / (edge1 - edge0)));
            return amount * amount * (3f - 2f * amount);
        }

        private bool IsPointOccluded(
            IBlockAccessor blocks,
            int worldX,
            int terrainY,
            int worldZ,
            float sunX,
            float sunY,
            float sunZ)
        {
            // Traverse the exact voxel cells crossed by the sun ray. This avoids
            // fixed-step misses and cuts repeated GetBlock calls on mobile GPUs/CPUs.
            double startX = worldX + 0.5 + sunX * 0.08;
            double startY = terrainY + 0.06 + sunY * 0.08;
            double startZ = worldZ + 0.5 + sunZ * 0.08;

            int cellX = (int)Math.Floor(startX);
            int cellY = (int)Math.Floor(startY);
            int cellZ = (int)Math.Floor(startZ);
            int stepX = sunX > 0.000001f ? 1 : (sunX < -0.000001f ? -1 : 0);
            int stepY = sunY > 0.000001f ? 1 : (sunY < -0.000001f ? -1 : 0);
            int stepZ = sunZ > 0.000001f ? 1 : (sunZ < -0.000001f ? -1 : 0);

            double deltaX = stepX == 0 ? double.MaxValue : Math.Abs(1.0 / sunX);
            double deltaY = stepY == 0 ? double.MaxValue : Math.Abs(1.0 / sunY);
            double deltaZ = stepZ == 0 ? double.MaxValue : Math.Abs(1.0 / sunZ);
            double maxX = stepX > 0 ? (cellX + 1.0 - startX) / sunX
                : (stepX < 0 ? (cellX - startX) / sunX : double.MaxValue);
            double maxY = stepY > 0 ? (cellY + 1.0 - startY) / sunY
                : (stepY < 0 ? (cellY - startY) / sunY : double.MaxValue);
            double maxZ = stepZ > 0 ? (cellZ + 1.0 - startZ) / sunZ
                : (stepZ < 0 ? (cellZ - startZ) / sunZ : double.MaxValue);

            double travelled = 0.0;
            // A normalized ray travels at most 36 * sqrt(3) voxel boundaries.
            // 80 iterations leave a safe margin without an unnecessarily high cap.
            for (int step = 0; step < 80 && travelled <= RayLength; step++)
            {
                Block block = blocks.GetBlock(cellX, cellY, cellZ);
                if (block != null && block.Id != 0) return true;

                double next = Math.Min(maxX, Math.Min(maxY, maxZ));
                if (next == double.MaxValue || double.IsInfinity(next)) break;
                travelled = next;

                // Advance all axes tied at a voxel edge/corner so diagonal rays
                // do not repeatedly sample zero-width neighbour cells.
                const double epsilon = 0.0000001;
                if (maxX <= next + epsilon)
                {
                    cellX += stepX;
                    maxX += deltaX;
                }
                if (maxY <= next + epsilon)
                {
                    cellY += stepY;
                    maxY += deltaY;
                }
                if (maxZ <= next + epsilon)
                {
                    cellZ += stepZ;
                    maxZ += deltaZ;
                }
            }

            return false;
        }

        private static float[] IdentityMatrix()
        {
            return new float[]
            {
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 0f, 0f, 1f
            };
        }

        private void DeleteTerrainMesh()
        {
            if (_terrainShadowMesh == null) return;

            _api.Render.DeleteMesh(_terrainShadowMesh);
            _terrainShadowMesh = null;
        }

        private void DeleteEntityShadowMesh()
        {
            if (_entityShadowMesh == null) return;
            _api.Render.DeleteMesh(_entityShadowMesh);
            _entityShadowMesh = null;
        }

        public void Dispose()
        {
            if (_disposed) return;
            _disposed = true;

            try { DeleteTerrainMesh(); } catch { }
            try { DeleteEntityShadowMesh(); } catch { }
            _shapeModelCache.Clear();
            _animatorShapeModelCache.Clear();
            _entityGroundHeightCache.Clear();
            try { _program?.Dispose(); } catch { }
            _program = null;
        }
    }
}
