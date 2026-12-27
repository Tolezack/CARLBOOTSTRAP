using System;
using System.Collections.Generic;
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
        private const float EntityRefreshIntervalMs = 66f;
        private const int MaxEntityShadows = 12;
        private const int MaxShapePartsPerEntity = 18;
        private const int MaxShadowPolygons = 144;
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

            build.NextRow = endRow;
            if (build.NextRow >= GridSize) FinishTerrainShadowBuild(build);
        }

        private void FinishTerrainShadowBuild(TerrainBuildState build)
        {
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

            float[] softenedMask = SoftenShadowMask(build.RawShadowMask);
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

        private List<ShadowPolygon> CollectEntityShadows(
            double originX,
            double originY,
            double originZ,
            float sunX,
            float sunY,
            float sunZ)
        {
            List<ShadowPolygon> shadows = new List<ShadowPolygon>(MaxEntityShadows * 4);
            IClientWorldAccessor clientWorld = _api.World as IClientWorldAccessor;
            if (clientWorld == null || sunY <= 0.015f) return shadows;

            IBlockAccessor blocks = _api.World.BlockAccessor;
            double maxDistance = GridRadius + 10.0;
            Entity[] nearbyEntities = clientWorld.GetEntitiesAround(
                new Vec3d(originX, originY, originZ),
                (float)(maxDistance + 6.0),
                48f);
            if (nearbyEntities == null) return shadows;

            EntityAgent localPlayerEntity = _api.World?.Player?.Entity;
            if (localPlayerEntity != null && nearbyEntities.Length > 0)
            {
                // Keep the local player ahead of distant creatures when the query
                // reaches its entity cap, even in first person when IsRendered is false.
                for (int i = 0; i < nearbyEntities.Length; i++)
                {
                    if (!ReferenceEquals(nearbyEntities[i], localPlayerEntity)) continue;
                    Entity first = nearbyEntities[0];
                    nearbyEntities[0] = nearbyEntities[i];
                    nearbyEntities[i] = first;
                    break;
                }
            }

            int acceptedEntities = 0;
            foreach (Entity entity in nearbyEntities)
            {
                if (acceptedEntities >= MaxEntityShadows || shadows.Count >= MaxShadowPolygons) break;
                bool isLocalPlayer = ReferenceEquals(entity, localPlayerEntity);
                if (entity == null || entity.Pos == null
                    || (!entity.IsRendered && !isLocalPlayer) || !entity.IsCreature) continue;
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

                if (shape != null && shape.Elements != null && shape.Elements.Length > 0)
                {
                    List<ShapeElement> elements = new List<ShapeElement>(32);
                    double minX = double.MaxValue;
                    double minY = double.MaxValue;
                    double minZ = double.MaxValue;
                    double maxX = double.MinValue;
                    double maxY = double.MinValue;
                    double maxZ = double.MinValue;
                    CollectShapeElements(shape.Elements, elements,
                        ref minX, ref minY, ref minZ, ref maxX, ref maxY, ref maxZ);

                    if (elements.Count > 0 && maxY - minY > 0.1
                        && maxX - minX > 0.1 && maxZ - minZ > 0.1)
                    {
                        double centerX = (minX + maxX) * 0.5;
                        double centerZ = (minZ + maxZ) * 0.5;
                        float yaw = entity.Pos.Yaw;
                        float cosYaw = (float)Math.Cos(yaw);
                        float sinYaw = (float)Math.Sin(yaw);
                        int partCount = 0;

                        for (int elementIndex = 0; elementIndex < elements.Count; elementIndex++)
                        {
                            if (partCount >= MaxShapePartsPerEntity
                                || shadows.Count >= MaxShadowPolygons) break;

                            ShapeElement element = elements[elementIndex];
                            if (element.From == null || element.To == null
                                || element.From.Length < 3 || element.To.Length < 3) continue;

                            ShadowPolygon polygon = BuildShapeElementShadow(
                                entity, element,
                                centerX, minY, centerZ,
                                groundY, sunX, sunY, sunZ, cosYaw, sinYaw);
                            if (polygon == null) continue;

                            shadows.Add(polygon);
                            partCount++;
                            addedShape = true;
                        }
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
            List<ShapeElement> output,
            ref double minX,
            ref double minY,
            ref double minZ,
            ref double maxX,
            ref double maxY,
            ref double maxZ)
        {
            if (elements == null) return;
            for (int i = 0; i < elements.Length; i++)
            {
                ShapeElement element = elements[i];
                if (element == null) continue;
                output.Add(element);
                if (element.From != null && element.To != null
                    && element.From.Length >= 3 && element.To.Length >= 3)
                {
                    minX = Math.Min(minX, Math.Min(element.From[0], element.To[0]));
                    minY = Math.Min(minY, Math.Min(element.From[1], element.To[1]));
                    minZ = Math.Min(minZ, Math.Min(element.From[2], element.To[2]));
                    maxX = Math.Max(maxX, Math.Max(element.From[0], element.To[0]));
                    maxY = Math.Max(maxY, Math.Max(element.From[1], element.To[1]));
                    maxZ = Math.Max(maxZ, Math.Max(element.From[2], element.To[2]));
                }

                if (element.Children != null)
                {
                    CollectShapeElements(element.Children, output,
                        ref minX, ref minY, ref minZ, ref maxX, ref maxY, ref maxZ);
                }
            }
        }

        private ShadowPolygon BuildShapeElementShadow(
            Entity entity,
            ShapeElement element,
            double centerX,
            double minY,
            double centerZ,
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
            float[] animationMatrix = null;

            // Use the current hierarchical animation pose when the entity has one.
            // AnimModelMatrix carries this element and its parent transforms for the
            // current frame, rather than the unanimated JSON rotation alone.
            try
            {
                if (!string.IsNullOrEmpty(element.Name))
                {
                    ElementPose pose = entity.AnimManager?.Animator?.GetPosebyName(element.Name);
                    if (pose != null && pose.AnimModelMatrix != null
                        && pose.AnimModelMatrix.Length >= 16)
                    {
                        animationMatrix = pose.AnimModelMatrix;
                    }
                }
            }
            catch
            {
                // Static shape fallback below is used for elements without a pose.
            }

            for (int corner = 0; corner < 8; corner++)
            {
                double px = (corner & 1) == 0 ? from[0] : to[0];
                double py = (corner & 2) == 0 ? from[1] : to[1];
                double pz = (corner & 4) == 0 ? from[2] : to[2];
                double localX;
                double localY;
                double localZ;

                if (animationMatrix != null)
                {
                    // Shape coordinates are authored in sixteenths of a block.
                    // AnimModelMatrix already contains this element's From offset
                    // and every parent transform. Feed it element-local corner
                    // coordinates, then recenter the complete model on the entity.
                    double modelX = (px - from[0]) / 16.0;
                    double modelY = (py - from[1]) / 16.0;
                    double modelZ = (pz - from[2]) / 16.0;
                    double transformedX = animationMatrix[0] * modelX
                        + animationMatrix[4] * modelY
                        + animationMatrix[8] * modelZ
                        + animationMatrix[12];
                    double transformedY = animationMatrix[1] * modelX
                        + animationMatrix[5] * modelY
                        + animationMatrix[9] * modelZ
                        + animationMatrix[13];
                    double transformedZ = animationMatrix[2] * modelX
                        + animationMatrix[6] * modelY
                        + animationMatrix[10] * modelZ
                        + animationMatrix[14];
                    localX = transformedX - centerX / 16.0;
                    localY = transformedY - minY / 16.0;
                    localZ = transformedZ - centerZ / 16.0;
                }
                else
                {
                    RotateShapeCorner(element, ref px, ref py, ref pz);
                    localX = (px - centerX) / 16.0;
                    localY = (py - minY) / 16.0;
                    localZ = (pz - centerZ) / 16.0;
                }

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

        private void RotateShapeCorner(ShapeElement element, ref double x, ref double y, ref double z)
        {
            double[] pivot = element.RotationOrigin;
            double pivotX = pivot != null && pivot.Length >= 3
                ? pivot[0] : (element.From[0] + element.To[0]) * 0.5;
            double pivotY = pivot != null && pivot.Length >= 3
                ? pivot[1] : (element.From[1] + element.To[1]) * 0.5;
            double pivotZ = pivot != null && pivot.Length >= 3
                ? pivot[2] : (element.From[2] + element.To[2]) * 0.5;

            double scaleX = Math.Abs(element.ScaleX) < 0.0001 ? 1.0 : element.ScaleX;
            double scaleY = Math.Abs(element.ScaleY) < 0.0001 ? 1.0 : element.ScaleY;
            double scaleZ = Math.Abs(element.ScaleZ) < 0.0001 ? 1.0 : element.ScaleZ;
            x = pivotX + (x - pivotX) * scaleX;
            y = pivotY + (y - pivotY) * scaleY;
            z = pivotZ + (z - pivotZ) * scaleZ;

            double dx = x - pivotX;
            double dy = y - pivotY;
            double dz = z - pivotZ;
            double rx = element.RotationX * Math.PI / 180.0;
            double ry = element.RotationY * Math.PI / 180.0;
            double rz = element.RotationZ * Math.PI / 180.0;

            if (Math.Abs(rx) > 0.0001)
            {
                double nextY = dy * Math.Cos(rx) - dz * Math.Sin(rx);
                double nextZ = dy * Math.Sin(rx) + dz * Math.Cos(rx);
                dy = nextY;
                dz = nextZ;
            }
            if (Math.Abs(ry) > 0.0001)
            {
                double nextX = dx * Math.Cos(ry) + dz * Math.Sin(ry);
                double nextZ = -dx * Math.Sin(ry) + dz * Math.Cos(ry);
                dx = nextX;
                dz = nextZ;
            }
            if (Math.Abs(rz) > 0.0001)
            {
                double nextX = dx * Math.Cos(rz) - dy * Math.Sin(rz);
                double nextY = dx * Math.Sin(rz) + dy * Math.Cos(rz);
                dx = nextX;
                dy = nextY;
            }

            x = pivotX + dx;
            y = pivotY + dy;
            z = pivotZ + dz;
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

                float[] scales = new float[] { 1.28f, 1.10f, 1.0f };
                float[] alphas = new float[] { 0f, 0.13f, 0.60f };
                for (int ring = 0; ring < 3; ring++)
                {
                    for (int i = 0; i < count; i++)
                    {
                        float worldX = centerX + (polygon.X[i] - centerX) * scales[ring];
                        float worldZ = centerZ + (polygon.Z[i] - centerZ) * scales[ring];
                        int groundBlockY = GetCachedRainMapHeightAt(
                            blocks, (int)Math.Floor(worldX), (int)Math.Floor(worldZ));
                        float worldY = groundBlockY + 1.055f;
                        color[3] = (byte)Math.Max(0, Math.Min(255,
                            (int)Math.Round(alphas[ring] * polygon.Strength * 255f)));
                        data.AddVertex(
                            (float)(worldX - originX),
                            (float)(worldY - originY),
                            (float)(worldZ - originZ),
                            0f, 0f,
                            color);
                    }
                }

                int centerIndex = vertexBase + count * 3;
                int centerGroundY = GetCachedRainMapHeightAt(
                    blocks, (int)Math.Floor(centerX), (int)Math.Floor(centerZ));
                color[3] = (byte)Math.Max(0, Math.Min(255,
                    (int)Math.Round(0.60f * polygon.Strength * 255f)));
                data.AddVertex(
                    (float)(centerX - originX),
                    (float)(centerGroundY + 1.055f - originY),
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
        }

        private static float[] SoftenShadowMask(float[] source)
        {
            float[] result = new float[source.Length];
            for (int z = 0; z < GridSize; z++)
            {
                for (int x = 0; x < GridSize; x++)
                {
                    float total = 0f;
                    float weightTotal = 0f;
                    for (int dz = -1; dz <= 1; dz++)
                    {
                        for (int dx = -1; dx <= 1; dx++)
                        {
                            int sampleX = Math.Max(0, Math.Min(GridSize - 1, x + dx));
                            int sampleZ = Math.Max(0, Math.Min(GridSize - 1, z + dz));
                            int weight = dx == 0 && dz == 0 ? 8
                                : (dx == 0 || dz == 0 ? 2 : 1);
                            total += source[sampleZ * GridSize + sampleX] * weight;
                            weightTotal += weight;
                        }
                    }

                    result[z * GridSize + x] = total / weightTotal;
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
            for (int step = 0; step < 160 && travelled <= RayLength; step++)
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
            try { _program?.Dispose(); } catch { }
            _program = null;
        }
    }
}
