using System;
using Vintagestory.API.Client;
using Vintagestory.API.Common;
using Vintagestory.API.Common.Entities;
using Vintagestory.API.MathTools;

namespace CarlShadows
{
    /// <summary>
    /// Client-only prototype. Builds a low-resolution light-occlusion mesh from
    /// nearby world blocks and draws it directly over the terrain. It does not
    /// enable or modify the engine's native shadow-map setting.
    /// </summary>
    public sealed class CarlShadowsConfig
    {
        public bool Enabled = true;
        public float ShadowOpacity = 0.30f;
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
                    ? 0.30f : Math.Max(0.05f, Math.Min(0.80f, config.ShadowOpacity));
                _renderer = new CarlShadowsRenderer(api, opacity);
                api.Event.RegisterRenderer(_renderer, EnumRenderStage.Opaque, "CARL Shadows");
                api.Logger.Notification("[CARL Shadows] Terrain overlay registered; opacity {0:F2}. "
                    + "Native entity/block shadow maps are controlled by the game graphics setting.", opacity);
            }
            catch (Exception exception)
            {
                api.Logger.Error("[CARL Shadows] Renderer could not be initialized: {0}", exception);
                _renderer?.Dispose();
                _renderer = null;
            }
        }

        public override void Dispose()
        {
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
            IShader vertex = _api.Shader.NewShader(EnumShaderType.VertexShader);
            vertex.Code = VertexShaderSource;

            IShader fragment = _api.Shader.NewShader(EnumShaderType.FragmentShader);
            fragment.Code = FragmentShaderSource;

            _program = _api.Shader.NewShaderProgram();
            _program.VertexShader = vertex;
            _program.FragmentShader = fragment;

            // Vintage Story assigns the pass metadata when registering the in-memory
            // program; compile only after registration (same order as vanilla code mods).
            _api.Shader.RegisterMemoryShaderProgram("carlshadows", _program);

            if (!_program.Compile())
            {
                throw new InvalidOperationException("The CARL Shadows GLSL program did not compile.");
            }
        }

        public void OnRenderFrame(float deltaTime, EnumRenderStage stage)
        {
            if (_disposed || stage != EnumRenderStage.Opaque || _program == null) return;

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
                try
                {
                    _api.Render.GlToggleBlend(false, EnumBlendMode.Standard);
                    _api.Render.GLDepthMask(true);
                    _program?.Stop();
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

            for (int z = 0; z < GridSize; z++)
            {
                for (int x = 0; x < GridSize; x++)
                {
                    float localX = (x - half) * spacing;
                    float localZ = (z - half) * spacing;
                    int worldX = (int)Math.Floor(originX + localX);
                    int worldZ = (int)Math.Floor(originZ + localZ);
                    int terrainBlockY = blocks.GetRainMapHeightAt(worldX, worldZ);
                    int surfaceY = terrainBlockY + 1;

                    if (surfaceY < 1) surfaceY = 1;

                    bool occluded = IsPointOccluded(
                        blocks, worldX, surfaceY, worldZ,
                        sunX, sunY, sunZ);

                    vertexColor[3] = occluded ? (byte)220 : (byte)0;
                    data.AddVertex(
                        localX,
                        (float)(surfaceY + 0.035 - originY),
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

            DeleteTerrainMesh();
            _program?.Dispose();
            _program = null;
        }
    }
}
