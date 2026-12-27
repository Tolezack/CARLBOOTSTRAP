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
        private const int GridSize = 32;
        private const float GridRadius = 20f;
        private const float RayStep = 1.25f;
        private const float RayLength = 48f;
        private const float RefreshIntervalMs = 900f;
        private const float MaxPlayerDrift = 1.25f;
        private const int MaxEntityShadows = 24;
        private const float EntityShadowStrength = 0.56f;
        private static int _programSequence;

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
                    DeleteTerrainMesh();
                    _hasGeneratedAtLeastOnce = true;
                    _lastRefreshMs = _api.ElapsedMilliseconds;
                    return;
                }

                IClientGameCalendar calendar = _api.World.Calendar as IClientGameCalendar;
                if (calendar == null)
                {
                    DeleteTerrainMesh();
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
                    DeleteTerrainMesh();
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
                    DeleteTerrainMesh();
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

                double dx = player.Pos.X - _meshOriginX;
                double dz = player.Pos.Z - _meshOriginZ;
                bool moved = !_hasGeneratedAtLeastOnce
                    || dx * dx + dz * dz >= MaxPlayerDrift * MaxPlayerDrift;
                float sunDeltaX = sunX - _lastSunX;
                float sunDeltaY = sunY - _lastSunY;
                float sunDeltaZ = sunZ - _lastSunZ;
                bool sunMoved = float.IsNaN(_lastSunX)
                    || sunDeltaX * sunDeltaX + sunDeltaY * sunDeltaY + sunDeltaZ * sunDeltaZ > 0.000025f;

                if (!_hasGeneratedAtLeastOnce
                    || moved
                    || sunMoved
                    || now - _lastRefreshMs >= (long)RefreshIntervalMs)
                {
                    RebuildTerrainShadowMesh(player, sunX, sunY, sunZ, daylight, now);
                }

                if (_terrainShadowMesh == null) return;

                float[] model = IdentityMatrix();
                model[12] = (float)(_meshOriginX - player.Pos.X);
                model[13] = (float)(_meshOriginY - player.Pos.Y);
                model[14] = (float)(_meshOriginZ - player.Pos.Z);

                IRenderAPI render = _api.Render;
                _program.Use();
                _program.UniformMatrix("projectionMatrix", render.CurrentProjectionMatrix);
                _program.UniformMatrix("viewMatrix", render.CameraMatrixOriginf);
                _program.UniformMatrix("modelMatrix", model);
                _program.Uniform("shadowOpacity", _shadowOpacity);

                render.GLEnableDepthTest();
                render.GLDepthMask(false);
                render.GlToggleBlend(true, EnumBlendMode.Standard);
                render.RenderMesh(_terrainShadowMesh);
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

        private void RebuildTerrainShadowMesh(
            EntityAgent player,
            float sunX,
            float sunY,
            float sunZ,
            float daylight,
            long now)
        {
            double originX = player.Pos.X;
            double originY = player.Pos.Y;
            double originZ = player.Pos.Z;

            MeshData meshData = BuildTerrainMesh(
                originX, originY, originZ,
                sunX, sunY, sunZ);

            MeshRef newMesh = null;
            try
            {
                newMesh = _api.Render.UploadMesh(meshData);
            }
            finally
            {
                meshData.Dispose();
            }

            DeleteTerrainMesh();
            _terrainShadowMesh = newMesh;
            _meshOriginX = originX;
            _meshOriginY = originY;
            _meshOriginZ = originZ;
            _lastRefreshMs = now;
            _lastSunX = sunX;
            _lastSunY = sunY;
            _lastSunZ = sunZ;
            _hasGeneratedAtLeastOnce = true;

            if (!_loggedSunVector)
            {
                _api.Logger.Notification(
                    "[CARL Shadows] Using game sun vector ({0:F3}, {1:F3}, {2:F3}), daylight {3:F2}.",
                    sunX, sunY, sunZ, daylight);
                _loggedSunVector = true;
            }
        }

        private MeshData BuildTerrainMesh(
            double originX,
            double originY,
            double originZ,
            float sunX,
            float sunY,
            float sunZ)
        {
            int vertexCount = GridSize * GridSize;
            int indexCount = (GridSize - 1) * (GridSize - 1) * 6;
            MeshData data = new MeshData(vertexCount, indexCount, false, true, true, false);
            data.mode = EnumDrawMode.Triangles;
            data.XyzStatic = true;
            data.UvStatic = true;
            data.RgbaStatic = true;
            data.IndicesStatic = true;

            float spacing = (GridRadius * 2f) / (GridSize - 1);
            float half = (GridSize - 1) * 0.5f;
            IBlockAccessor blocks = _api.World.BlockAccessor;
            byte[] vertexColor = new byte[] { 12, 16, 12, 0 };
            float[] rawShadowMask = new float[vertexCount];
            float[] surfaceHeights = new float[vertexCount];
            List<EntityShadow> entityShadows = CollectEntityShadows(
                originX, originY, originZ, sunX, sunY, sunZ);

            // Build the terrain occlusion mask on the CPU. A tiny blur pass softens
            // the binary ray-march result without requiring a render target or native
            // Vintage Story shadow-map data.
            for (int z = 0; z < GridSize; z++)
            {
                for (int x = 0; x < GridSize; x++)
                {
                    int index = z * GridSize + x;
                    float localX = (x - half) * spacing;
                    float localZ = (z - half) * spacing;
                    int worldX = (int)Math.Floor(originX + localX);
                    int worldZ = (int)Math.Floor(originZ + localZ);
                    int terrainBlockY = blocks.GetRainMapHeightAt(worldX, worldZ);
                    int surfaceY = Math.Max(1, terrainBlockY + 1);

                    surfaceHeights[index] = (float)(surfaceY + 0.035 - originY);
                    rawShadowMask[index] = IsPointOccluded(
                        blocks, worldX, surfaceY, worldZ, sunX, sunY, sunZ)
                        ? 0.82f : 0.0f;
                }
            }

            float[] softenedMask = SoftenShadowMask(rawShadowMask);

            for (int z = 0; z < GridSize; z++)
            {
                for (int x = 0; x < GridSize; x++)
                {
                    int index = z * GridSize + x;
                    float localX = (x - half) * spacing;
                    float localZ = (z - half) * spacing;
                    double worldX = originX + localX;
                    double worldZ = originZ + localZ;

                    float alpha = softenedMask[index];
                    for (int shadowIndex = 0; shadowIndex < entityShadows.Count; shadowIndex++)
                    {
                        float entityAlpha = EvaluateEntityShadow(
                            entityShadows[shadowIndex], worldX, worldZ);
                        if (entityAlpha > alpha) alpha = entityAlpha;
                    }

                    vertexColor[3] = (byte)Math.Max(0, Math.Min(255,
                        (int)Math.Round(alpha * 255f)));
                    data.AddVertex(
                        localX,
                        surfaceHeights[index],
                        localZ,
                        x / (float)(GridSize - 1),
                        z / (float)(GridSize - 1),
                        vertexColor);
                }
            }

            for (int z = 0; z < GridSize - 1; z++)
            {
                for (int x = 0; x < GridSize - 1; x++)
                {
                    int a = z * GridSize + x;
                    int b = a + 1;
                    int c = a + GridSize + 1;
                    int d = a + GridSize;

                    // Winding is upward-facing for a grid laid out in the X/Z plane.
                    data.AddIndices(a, d, c, a, c, b);
                }
            }

            return data;
        }

        private struct EntityShadow
        {
            public double CenterX;
            public double CenterZ;
            public float DirectionX;
            public float DirectionZ;
            public float RadiusAlong;
            public float RadiusAcross;
            public float Strength;
        }

        private List<EntityShadow> CollectEntityShadows(
            double originX,
            double originY,
            double originZ,
            float sunX,
            float sunY,
            float sunZ)
        {
            List<EntityShadow> shadows = new List<EntityShadow>(MaxEntityShadows);
            IClientWorldAccessor clientWorld = _api.World as IClientWorldAccessor;
            if (clientWorld == null || sunY <= 0.015f) return shadows;

            float horizontalLength = (float)Math.Sqrt(sunX * sunX + sunZ * sunZ);
            float directionX = horizontalLength > 0.001f ? -sunX / horizontalLength : 0f;
            float directionZ = horizontalLength > 0.001f ? -sunZ / horizontalLength : 1f;
            float projectionDenominator = Math.Max(0.18f, sunY);
            double maxDistance = GridRadius + 8.0;

            // Do not enumerate IClientWorldAccessor.LoadedEntities directly here.
            // That property exposes Dictionary<long, Entity> from System.Collections;
            // the in-game mod compiler on the Android/.NET 10 runtime does not include
            // that reference when compiling standalone source mods. The public
            // IWorldAccessor query returns an Entity[] and keeps the scan local.
            Entity[] nearbyEntities = clientWorld.GetEntitiesAround(
                new Vec3d(originX, originY, originZ),
                (float)(maxDistance + 7.0),
                48f);
            if (nearbyEntities == null) return shadows;

            foreach (Entity entity in nearbyEntities)
            {
                if (shadows.Count >= MaxEntityShadows) break;
                if (entity == null || entity.Pos == null || !entity.IsRendered) continue;
                if (entity.Pos.Dimension != 0) continue;

                Cuboidf bounds = entity.OriginCollisionBox;
                if (bounds == null || bounds.Empty) bounds = entity.CollisionBox;
                if (bounds == null || bounds.Empty) continue;

                float width = Math.Max(0.25f, Math.Min(2.8f, Math.Abs(bounds.XSize)));
                float depth = Math.Max(0.25f, Math.Min(2.8f, Math.Abs(bounds.ZSize)));
                float height = Math.Max(0.45f, Math.Min(4.5f, Math.Abs(bounds.YSize)));
                float projectedHalfLength = height * 0.5f * horizontalLength
                    / projectionDenominator;

                double entityX = entity.Pos.X + (bounds.X1 + bounds.X2) * 0.5;
                double entityZ = entity.Pos.Z + (bounds.Z1 + bounds.Z2) * 0.5;
                EntityShadow shadow = new EntityShadow
                {
                    CenterX = entityX + directionX * projectedHalfLength,
                    CenterZ = entityZ + directionZ * projectedHalfLength,
                    DirectionX = directionX,
                    DirectionZ = directionZ,
                    RadiusAlong = Math.Min(7.0f,
                        Math.Max(0.85f, Math.Max(width, depth) * 0.45f + projectedHalfLength)),
                    RadiusAcross = Math.Max(0.62f,
                        Math.Min(1.8f, Math.Max(width, depth) * 0.55f)),
                    Strength = EntityShadowStrength
                };

                double dx = shadow.CenterX - originX;
                double dz = shadow.CenterZ - originZ;
                double margin = maxDistance + shadow.RadiusAlong;
                if (dx * dx + dz * dz > margin * margin) continue;

                shadows.Add(shadow);
            }

            return shadows;
        }

        private static float EvaluateEntityShadow(EntityShadow shadow, double worldX, double worldZ)
        {
            float dx = (float)(worldX - shadow.CenterX);
            float dz = (float)(worldZ - shadow.CenterZ);
            float along = dx * shadow.DirectionX + dz * shadow.DirectionZ;
            float across = -dx * shadow.DirectionZ + dz * shadow.DirectionX;
            float normalized = along * along / (shadow.RadiusAlong * shadow.RadiusAlong)
                + across * across / (shadow.RadiusAcross * shadow.RadiusAcross);

            // A smooth radial falloff makes these projected silhouettes read as soft shadows.
            return shadow.Strength * (1f - SmoothStep(0.28f, 1.0f, normalized));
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
                            int weight = dx == 0 && dz == 0 ? 4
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
            // March from the ground toward the actual sun vector. A hit means
            // this surface point is blocked from sunlight and belongs to a shadow.
            for (float distance = 1.0f; distance <= RayLength; distance += RayStep)
            {
                int sampleX = (int)Math.Floor(worldX + sunX * distance);
                int sampleZ = (int)Math.Floor(worldZ + sunZ * distance);
                int sampleY = (int)Math.Floor(terrainY + 1.0f + sunY * distance);

                Block block = blocks.GetBlock(sampleX, sampleY, sampleZ);
                if (block != null && block.Id != 0) return true;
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

        public void Dispose()
        {
            if (_disposed) return;
            _disposed = true;

            try { DeleteTerrainMesh(); } catch { }
            try { _program?.Dispose(); } catch { }
            _program = null;
        }
    }
}
