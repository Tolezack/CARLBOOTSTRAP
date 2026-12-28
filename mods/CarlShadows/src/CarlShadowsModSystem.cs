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
    /// Client-only shadow renderer. Keeps the inexpensive voxel fallback for solid
    /// terrain and uses the engine's animated entity and block shadow shaders to
    /// rasterize actual model/mesh silhouettes into a private depth map.
    /// </summary>
    public sealed class CarlShadowsConfig
    {
        public bool Enabled = true;
        public int ConfigVersion = 1;
        public float ShadowOpacity = 0.40f;
        public bool UseNativeSilhouetteShadows = true;
        public bool UseVoxelTerrainShadows = false;
        public bool EnableNativeDiagnostics = true;
        public bool NativeDebugView = false;
        public bool EnableInGameGui = true;
        public int NativeShadowRefreshMs = 33;
        public bool SyncNativeShadowToCamera = false;
        public int VoxelEntityRefreshMs = 150;
        public int TerrainRefreshMs = 2500;
    }

    public sealed class CarlShadowsModSystem : ModSystem
    {
        private const string ConfigFileName = "carlshadows.json";
        private const string SettingsHotkeyCode = "carlshadows-settings";
        private ICoreClientAPI _api;
        private CarlShadowsRenderer _renderer;
        private CarlShadowsConfig _config;
        private CarlShadowsSettingsDialog _settingsDialog;
        private CarlShadowsTouchLauncher _touchLauncher;
        private bool _configWritable;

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
                bool configLoadedSafely = false;
                try
                {
                    config = api.LoadModConfig<CarlShadowsConfig>(ConfigFileName);
                    if (config == null) config = new CarlShadowsConfig();
                    configLoadedSafely = true;
                }
                catch (Exception configError)
                {
                    // Never overwrite a config file that failed to parse.
                    api.Logger.Error("[CARL Shadows] Could not read {0}; using defaults without saving: {1}",
                        ConfigFileName, configError);
                    config = new CarlShadowsConfig();
                }

                _config = config;
                _configWritable = configLoadedSafely;

                if (config.ConfigVersion < 2)
                {
                    // 0.6.34 intentionally starts from the known-visible 0.6.10
                    // Native capture path and exposes its raw result in magenta.
                    // This is a one-time migration; F7/SOMBRAS can turn it off
                    // and the user's later choice is persisted normally.
                    config.ConfigVersion = 2;
                    config.UseNativeSilhouetteShadows = true;
                    config.UseVoxelTerrainShadows = false;
                    config.EnableNativeDiagnostics = true;
                    config.NativeDebugView = true;
                    config.EnableInGameGui = true;
                    config.NativeShadowRefreshMs = 33;
                    config.SyncNativeShadowToCamera = false;
                    api.Logger.Notification(
                        "[CARL Shadows] 0.6.34 diagnostic profile applied: Native 0.6.10 path, Voxel disabled, magenta Native view enabled. Use SOMBRAS/F7 to inspect or disable the debug view.");
                }

                if (configLoadedSafely)
                {
                    try
                    {
                        // Persist newly introduced layer switches so the launcher config editor
                        // can display them for existing installations as well as fresh installs.
                        api.StoreModConfig(config, ConfigFileName);
                    }
                    catch (Exception saveError)
                    {
                        api.Logger.Warning(
                            "[CARL Shadows] Could not persist the layer switches to {0}: {1}",
                            ConfigFileName, saveError.Message);
                    }
                }

                if (!config.Enabled)
                {
                    api.Logger.Notification("[CARL Shadows] Disabled by carlshadows.json.");
                    return;
                }

                bool useNativeSilhouetteShadows = config.UseNativeSilhouetteShadows;
                bool useVoxelTerrainShadows = config.UseVoxelTerrainShadows;

                float opacity = float.IsNaN(config.ShadowOpacity)
                    ? 0.40f : Math.Max(0.05f, Math.Min(0.80f, config.ShadowOpacity));
                _renderer = new CarlShadowsRenderer(
                    api, opacity,
                    useNativeSilhouetteShadows,
                    useVoxelTerrainShadows,
                    config.EnableNativeDiagnostics,
                    config.NativeDebugView,
                    config.NativeShadowRefreshMs,
                    config.SyncNativeShadowToCamera,
                    config.VoxelEntityRefreshMs,
                    config.TerrainRefreshMs,
                    status => _settingsDialog?.UpdateNativeDiagnostics(status));
                api.Event.ReloadShader += OnReloadShader;
                api.Event.RegisterRenderer(_renderer, EnumRenderStage.Opaque, "CARL Shadows");
                if (config.EnableInGameGui)
                {
                    // Compose the large settings dialog only when requested. During
                    // client startup, Vintage Story is decoding OGG assets on a worker
                    // thread; building every Cairo control here adds avoidable memory
                    // pressure and overlaps two expensive initialization tasks.
                    _touchLauncher = new CarlShadowsTouchLauncher(api, OpenSettingsDialog);
                    api.Gui.RegisterDialog(_touchLauncher);
                    _touchLauncher.TryOpen();
                    api.Input.RegisterHotKey(
                        SettingsHotkeyCode,
                        "CARL Shadows - abrir configurador",
                        GlKeys.F7,
                        HotkeyType.GUIOrOtherControls);
                    api.Input.SetHotKeyHandler(SettingsHotkeyCode, OnSettingsHotkey);
                    api.Logger.Notification("[CARL Shadows] In-game settings GUI enabled; tap the SOMBRAS touch button or press F7; full dialog is composed on demand.");
                }
                api.Logger.Notification(
                    "[CARL Shadows] Layer selection: native silhouettes={0}, voxel terrain fallback={1}; options are independent.",
                    useNativeSilhouetteShadows, useVoxelTerrainShadows);
                if (useNativeSilhouetteShadows && useVoxelTerrainShadows)
                {
                    api.Logger.Notification(
                        "[CARL Shadows] Both masks will be composited on one native receiver mesh; no duplicate terrain overlay.");
                }
                api.Logger.Notification(
                    "[CARL Shadows] Shadow renderer active; opacity {0:F2}; Native diagnostics={1}; Native mask debug view={2}.",
                    opacity, config.EnableNativeDiagnostics, config.NativeDebugView);
            }
            catch (Exception exception)
            {
                api.Event.ReloadShader -= OnReloadShader;
                api.Logger.Error("[CARL Shadows] Renderer could not be initialized: {0}", exception);
                _renderer?.Dispose();
                _renderer = null;
            }
        }


        private void OpenSettingsDialog()
        {
            if (_api == null || _config == null) return;

            if (_settingsDialog == null)
            {
                _settingsDialog = new CarlShadowsSettingsDialog(
                    _api, _config, OnSettingsChanged, _configWritable);
                _api.Gui.RegisterDialog(_settingsDialog);
                _api.Logger.Notification("[CARL Shadows] Settings dialog composed on demand.");
            }

            _settingsDialog.TryOpen();
        }

        private bool OnSettingsHotkey(KeyCombination keyCombination)
        {
            if (_settingsDialog != null && _settingsDialog.IsOpened())
                _settingsDialog.TryClose();
            else
                OpenSettingsDialog();

            return true;
        }

        private bool OnSettingsChanged(CarlShadowsConfig config, bool saveToDisk)
        {
            if (config == null) return false;
            _config = config;
            if (_renderer != null) _renderer.ApplyRuntimeSettings(config);
            if (!saveToDisk) return true;
            if (!_configWritable)
            {
                _api?.Logger.Warning("[CARL Shadows] Settings changed for this session, but the original config could not be parsed; refusing to overwrite it.");
                return false;
            }
            try
            {
                _api?.StoreModConfig(config, ConfigFileName);
                _api?.Logger.Notification("[CARL Shadows] In-game settings saved to {0}.", ConfigFileName);
                return true;
            }
            catch (Exception exception)
            {
                _api?.Logger.Warning("[CARL Shadows] Could not save in-game settings: {0}", exception.Message);
                return false;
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
            if (_api != null)
            {
                _api.Event.ReloadShader -= OnReloadShader;
                try { _api.Input.SetHotKeyHandler(SettingsHotkeyCode, null); } catch { }
            }
            try { _settingsDialog?.TryClose(); } catch { }
            try { _settingsDialog?.Dispose(); } catch { }
            _settingsDialog = null;
            try { _touchLauncher?.TryClose(); } catch { }
            try { _touchLauncher?.Dispose(); } catch { }
            _touchLauncher = null;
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

    internal sealed class CarlShadowsTouchLauncher : GuiDialogGeneric
    {
        private readonly Action _openSettings;

        public override string ToggleKeyCombinationCode => null;
        public override bool Focusable => false;
        public override bool CaptureAllInputs() => false;
        public override bool CaptureRawMouse() => false;
        public override bool PrefersUngrabbedMouse => false;
        public override double DrawOrder => 0.075;
        public override double InputOrder => 9999;

        public CarlShadowsTouchLauncher(ICoreClientAPI capi, Action openSettings)
            : base("CARL Shadows touch button", capi)
        {
            _openSettings = openSettings;
            ElementBounds dialogBounds = ElementBounds.Fixed(-12, 138, 104, 44)
                .WithAlignment(EnumDialogArea.RightTop);

            SingleComposer = capi.Gui.CreateCompo("carlshadows-touch-launcher", dialogBounds)
                .AddDialogBG(ElementBounds.Fill, false, 0.78f)
                .AddButton(
                    "SOMBRAS",
                    OnOpenSettings,
                    ElementBounds.Fixed(4, 4, 96, 36),
                    EnumButtonStyle.Normal,
                    "openSettings")
                .Compose();
        }

        private bool OnOpenSettings()
        {
            _openSettings?.Invoke();
            return true;
        }
    }

    internal sealed class CarlShadowsSettingsDialog : GuiDialogGeneric
    {
        private readonly CarlShadowsConfig _config;
        private readonly System.Func<CarlShadowsConfig, bool, bool> _onChanged;
        private readonly bool _canPersist;

        public override string ToggleKeyCombinationCode => null;
        public override bool DisableMouseGrab => true;

        public CarlShadowsSettingsDialog(
            ICoreClientAPI capi,
            CarlShadowsConfig config,
            System.Func<CarlShadowsConfig, bool, bool> onChanged,
            bool canPersist)
            : base("CARL Shadows - configurações", capi)
        {
            _config = config ?? new CarlShadowsConfig();
            _onChanged = onChanged;
            _canPersist = canPersist;
            SetupDialog();
        }

        private void SetupDialog()
        {
            ElementBounds dialogBounds = ElementBounds.Fixed(0, 0, 590, 650)
                .WithAlignment(EnumDialogArea.CenterMiddle);
            ElementBounds backgroundBounds = ElementBounds.Fill.WithFixedPadding(8);

            SingleComposer = capi.Gui.CreateCompo("carlshadows-settings", dialogBounds)
                .AddShadedDialogBG(backgroundBounds, true)
                // Avoid GuiElementDialogTitleBar on Android: its Cairo GaussianBlur
                // path crashes the native runtime while composing the dialog title.
                // Use plain text plus a regular button instead.
                .AddStaticText(
                    "CARL Shadows - configurações",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 4, 440, 30))
                .AddButton(
                    "FECHAR",
                    OnCloseSettings,
                    ElementBounds.Fixed(500, 4, 74, 30),
                    EnumButtonStyle.Normal,
                    "closeSettings")

                .AddStaticText(
                    "CAPTURA NATIVA",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 44, 260, 24))
                .AddStaticText(
                    "Intervalo entre mapas Native",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 72, 340, 22))
                .AddSlider(
                    OnNativeRefreshChanged,
                    ElementBounds.Fixed(18, 96, 420, 26),
                    "nativeRefresh")
                .AddDynamicText(
                    _config.NativeShadowRefreshMs + " ms",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(448, 96, 112, 26),
                    "nativeRefreshValue")
                .AddSwitch(
                    OnSyncNativeChanged,
                    ElementBounds.Fixed(18, 132, 42, 28),
                    "syncNative")
                .AddStaticText(
                    "Sincronizar com a câmera (capturar em todo quadro)",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(70, 134, 470, 24))
                .AddDynamicText(
                    "Quando ativado, o intervalo Native é ignorado e a captura roda a cada quadro Opaque. É mais pesado, principalmente no celular.",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 166, 540, 42),
                    "nativeSyncInfo")

                .AddStaticText(
                    "ATUALIZAÇÃO DAS ENTIDADES VOXEL",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 218, 420, 24))
                .AddStaticText(
                    "Intervalo de reconstrução das sombras de entidades",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 245, 430, 22))
                .AddSlider(
                    OnVoxelRefreshChanged,
                    ElementBounds.Fixed(18, 269, 420, 26),
                    "voxelRefresh")
                .AddDynamicText(
                    _config.VoxelEntityRefreshMs + " ms",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(448, 269, 112, 26),
                    "voxelRefreshValue")

                .AddStaticText(
                    "ATUALIZAÇÃO DO TERRENO",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 311, 320, 24))
                .AddStaticText(
                    "Intervalo para reconstruir a máscara DDA/terreno",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 338, 430, 22))
                .AddSlider(
                    OnTerrainRefreshChanged,
                    ElementBounds.Fixed(18, 362, 420, 26),
                    "terrainRefresh")
                .AddDynamicText(
                    _config.TerrainRefreshMs + " ms",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(448, 362, 112, 26),
                    "terrainRefreshValue")

                .AddSwitch(
                    OnDiagnosticsChanged,
                    ElementBounds.Fixed(18, 405, 42, 28),
                    "diagnostics")
                .AddStaticText(
                    "Diagnóstico Native (logs periódicos)",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(70, 407, 430, 24))
                .AddSwitch(
                    OnNativeDebugChanged,
                    ElementBounds.Fixed(18, 438, 42, 28),
                    "nativeDebug")
                .AddStaticText(
                    "Visualização isolada Native em magenta (somente sombras Native)",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(70, 440, 500, 24))
                .AddStaticText(
                    "DIAGNÓSTICO NATIVO AO VIVO",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 470, 360, 22))
                .AddDynamicText(
                    "Aguardando a primeira captura Native. Magenta indica pixels de sombra encontrados no mapa.",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 493, 545, 64),
                    "nativeDiagStatus")

                .AddButton(
                    "Restaurar padrões",
                    OnResetDefaults,
                    ElementBounds.Fixed(18, 568, 165, 34),
                    EnumButtonStyle.Normal,
                    "resetDefaults")
                .AddButton(
                    "Salvar configurações",
                    OnSaveSettings,
                    ElementBounds.Fixed(194, 568, 190, 34),
                    EnumButtonStyle.Normal,
                    "saveSettings")
                .AddDynamicText(
                    _canPersist ? "As alterações entram em vigor imediatamente. Salve para manter após reiniciar."
                        : "Configuração original inválida: alterações funcionam nesta sessão, mas não podem ser salvas sem sobrescrever o arquivo.",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 606, 545, 34),
                    "saveStatus")
                .Compose();

            SingleComposer.GetSlider("nativeRefresh").SetValues(
                Clamp(_config.NativeShadowRefreshMs, 16, 250), 16, 250, 1, "ms");
            SingleComposer.GetSlider("nativeRefresh").Enabled = !_config.SyncNativeShadowToCamera;

            SingleComposer.GetSlider("voxelRefresh").SetValues(
                Clamp(_config.VoxelEntityRefreshMs, 33, 1000), 33, 1000, 1, "ms");
            SingleComposer.GetSlider("terrainRefresh").SetValues(
                Clamp(_config.TerrainRefreshMs, 500, 10000), 500, 10000, 100, "ms");

            SingleComposer.GetSwitch("syncNative").SetValue(_config.SyncNativeShadowToCamera);
            SingleComposer.GetSwitch("diagnostics").SetValue(_config.EnableNativeDiagnostics);
            SingleComposer.GetSwitch("nativeDebug").SetValue(_config.NativeDebugView);
        }

        private bool OnCloseSettings()
        {
            TryClose();
            return true;
        }

        public void UpdateNativeDiagnostics(string status)
        {
            if (SingleComposer == null) return;
            try
            {
                SingleComposer.GetDynamicText("nativeDiagStatus").SetNewText(
                    string.IsNullOrEmpty(status) ? "Aguardando dados Native..." : status);
            }
            catch
            {
                // The settings dialog may be rebuilding its composer after Reset.
            }
        }

        private static int Clamp(int value, int minimum, int maximum)
        {
            return Math.Max(minimum, Math.Min(maximum, value));
        }

        private void MarkChanged()
        {
            if (_onChanged != null) _onChanged(_config, false);
            SingleComposer.GetDynamicText("saveStatus").SetNewText(
                _canPersist
                    ? "Alterações aplicadas em tempo real. Clique em Salvar configurações para persistir."
                    : "Alterações aplicadas somente nesta sessão: o arquivo original não pôde ser lido.");
        }

        private bool OnNativeRefreshChanged(int value)
        {
            _config.NativeShadowRefreshMs = Clamp(value, 16, 250);
            SingleComposer.GetDynamicText("nativeRefreshValue").SetNewText(
                _config.NativeShadowRefreshMs + " ms");
            MarkChanged();
            return true;
        }

        private bool OnVoxelRefreshChanged(int value)
        {
            _config.VoxelEntityRefreshMs = Clamp(value, 33, 1000);
            SingleComposer.GetDynamicText("voxelRefreshValue").SetNewText(
                _config.VoxelEntityRefreshMs + " ms");
            MarkChanged();
            return true;
        }

        private bool OnTerrainRefreshChanged(int value)
        {
            _config.TerrainRefreshMs = Clamp(value, 500, 10000);
            SingleComposer.GetDynamicText("terrainRefreshValue").SetNewText(
                _config.TerrainRefreshMs + " ms");
            MarkChanged();
            return true;
        }

        private void OnSyncNativeChanged(bool enabled)
        {
            _config.SyncNativeShadowToCamera = enabled;
            SingleComposer.GetSlider("nativeRefresh").Enabled = !enabled;
            SingleComposer.GetDynamicText("nativeSyncInfo").SetNewText(
                enabled
                    ? "Ativo: o mapa Native será reconstruído em cada quadro Opaque da câmera. Pode reduzir bastante o FPS."
                    : "Desativado: a captura Native usa o intervalo em milissegundos definido acima.");
            MarkChanged();
        }

        private void OnDiagnosticsChanged(bool enabled)
        {
            _config.EnableNativeDiagnostics = enabled;
            MarkChanged();
        }

        private void OnNativeDebugChanged(bool enabled)
        {
            _config.NativeDebugView = enabled;
            MarkChanged();
        }

        private bool OnSaveSettings()
        {
            if (!_canPersist)
            {
                SingleComposer.GetDynamicText("saveStatus").SetNewText(
                    "Não foi salvo: o arquivo anterior estava inválido e foi preservado para evitar perda de dados.");
                return true;
            }

            bool saved = _onChanged != null && _onChanged(_config, true);
            SingleComposer.GetDynamicText("saveStatus").SetNewText(
                saved
                    ? "Salvo em Mods/CarlShadows/carlshadows.json."
                    : "Falha ao salvar. Veja o log; os ajustes continuam ativos nesta sessão.");
            return true;
        }

        private bool OnResetDefaults()
        {
            _config.NativeShadowRefreshMs = 33;
            _config.SyncNativeShadowToCamera = false;
            _config.VoxelEntityRefreshMs = 150;
            _config.TerrainRefreshMs = 2500;
            _config.UseNativeSilhouetteShadows = true;
            _config.UseVoxelTerrainShadows = false;
            _config.EnableNativeDiagnostics = true;
            _config.NativeDebugView = true;
            if (_onChanged != null) _onChanged(_config, false);

            ClearComposers();
            SetupDialog();
            SingleComposer.GetDynamicText("saveStatus").SetNewText(
                "Padrões restaurados nesta sessão. Salve para manter após reiniciar.");
            return true;
        }
    }

    internal sealed class CarlShadowsRenderer : IRenderer
    {
        // One cell per world block. Each cell owns a flat quad at its own height,
        // so height-map steps cannot delete whole patches or stretch across cliffs.
        private const int GridSize = 36;
        private const float GridRadius = 18f;
        private const float RayLength = 36f;
        private const int MaxShadowSurfaceScanDepth = 96;
        private const float RefreshIntervalMs = 2500f;
        // Smooth tiny calendar-vector changes so the shadow projection does not crawl.
        private const float SunDirectionSmoothingRate = 5f;
        // Squared unit-vector delta ~= 0.26 degrees; the old 0.0008 threshold snapped ~1.62 degrees.
        private const float TerrainSunDirectionThresholdSquared = 0.00008f;
        private const float MaxPlayerDrift = 7.5f;
        private const int TerrainRowsPerFrame = 1;
        private const float EntityRefreshIntervalMs = 33f;
        // The polygon-based Voxel entity path is CPU-side; update it less often
        // than the GPU Native capture to keep mobile frame time predictable.
        private const float VoxelEntityRefreshIntervalMs = 150f;
        private const int MaxEntityShadows = 8;
        private const int MaxShapePartsPerEntity = 48;
        private const int MaxShadowPolygons = 320;
        private const float EntityShadowStrength = 0.74f;
        private const float TerrainShadowStrength = 0.96f;
        private const float VoxelReceiverHeightOffset = 0.075f;
        private const int ShadowMapResolution = 1024;
        private const float ShadowMapRadius = 31f;
        private const float SilhouetteReceiverHeightOffset = 0.075f;
        private const int BlockCasterRadius = 13;
        private const int MaxBlockShadowCasters = 144;
        private static int _programSequence;

        private struct BlockShadowCaster
        {
            public Block Block;
            public int X;
            public int Y;
            public int Z;

            public BlockShadowCaster(Block block, int x, int y, int z)
            {
                Block = block;
                X = x;
                Y = y;
                Z = z;
            }
        }

        private sealed class TerrainBuildState
        {
            public readonly double OriginX;
            public readonly double OriginY;
            public readonly double OriginZ;
            public readonly float SunX;
            public readonly float SunY;
            public readonly float SunZ;
            public readonly float[] RawShadowMask = new float[GridSize * GridSize];
            public readonly float[] SurfaceHeights = new float[GridSize * GridSize];
            public int CorrectedSurfaceColumns;
            public float MaxSurfaceHeightCorrection;
            public readonly List<BlockShadowCaster> BlockCasters =
                new List<BlockShadowCaster>(MaxBlockShadowCasters * 3);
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

        private const string VertexShaderSource = @"#version 300 es
precision highp float;
precision highp int;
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

        private const string FragmentShaderSource = @"#version 300 es
precision highp float;
precision highp int;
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
        private readonly bool _useNativeSilhouetteShadows;
        private readonly bool _useVoxelTerrainShadows;
        private IShaderProgram _program;
        private IShaderProgram _silhouetteReceiverProgram;
        private FrameBufferRef _silhouetteFramebuffer;
        private FrameBufferRef _silhouetteFramebufferBuild;
        private MeshRef _terrainShadowMesh;
        private MeshRef _entityShadowMesh;
        private MeshRef _silhouetteReceiverMesh;
        private readonly List<BlockShadowCaster> _blockShadowCasters =
            new List<BlockShadowCaster>(MaxBlockShadowCasters);
        private readonly Dictionary<int, MultiTextureMeshRef> _blockShadowMeshes =
            new Dictionary<int, MultiTextureMeshRef>(32);
        private readonly float[] _lastLightViewProjection = IdentityMatrix();
        // The shadow map is rendered in a camera-relative coordinate frame.
        // Keep that origin so the receiver can compensate for camera movement
        // between shadow-map refreshes.
        private double _shadowMapOriginX;
        private double _shadowMapOriginY;
        private double _shadowMapOriginZ;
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
        private bool _loggedGraphicsRuntime;
        private bool _loggedNativeShadowFailure;
        private bool _loggedNativeShadowReady;
        private bool _loggedNativeEntityCount;
        private bool _loggedNativePartialCapture;
        private bool _loggedNativeEntityUnavailable;
        private bool _loggedNativeBlockCasterCount;
        private bool _loggedNativeBlockRasterProbe;
        private bool _loggedVoxelMaskProbe;
        private bool _loggedVoxelFallbackDrawn;
        private bool _loggedVoxelEntityShadowReady;
        private bool _nativeReceiverDrawFailed;
        private bool _loggedNativeBiasProbe;
        private bool _loggedNativeProjectionMode;
        private bool _loggedNativeReceiverMeshReady;
        private bool _loggedNativeReceiverSkip;
        private bool _loggedNativeReceiverDrawn;
        private bool _loggedSurfaceHeightProbe;
        private bool _receiverShaderRebuildPending;
        private bool _loggedReceiverShaderFailure;
        private bool _nativeShadowMapUnavailable;
        private bool _nativeShadowMapValid;
        private float _shadowMapSunY = float.NaN;
        private long _nextShaderRetryMs;
        private long _nextReceiverShaderRetryMs;
        private long _lastNativeShadowRefreshMs;
        private long _lastEntityRasterFailureMs;
        private float _smoothedSunX;
        private float _smoothedSunY;
        private float _smoothedSunZ;
        private bool _hasSmoothedSunDirection;

        private bool _enableNativeDiagnostics;
        private bool _nativeDebugView;
        private int _nativeShadowRefreshMs = (int)EntityRefreshIntervalMs;
        private bool _syncNativeShadowToCamera;
        private int _voxelEntityRefreshMs = (int)VoxelEntityRefreshIntervalMs;
        private int _terrainRefreshMs = (int)RefreshIntervalMs;
        private long _nativeDiagLastReportMs;
        private long _nativeDiagCaptureAttempts;
        private long _nativeDiagCaptureSuccesses;
        private long _nativeDiagCaptureFailures;
        private long _nativeDiagReceiverDraws;
        private long _nativeDiagReceiverSkips;
        private long _nativeDiagReceiverFailures;
        private long _nativeDiagTotalCaptureTicks;
        private long _nativeDiagLastCaptureTicks;
        private long _nativeDiagMaxCaptureTicks;
        private long _nativeDiagLastSuccessMs;
        private long _nativeDiagLastCaptureIntervalMs;
        private int _nativeDiagEntityCasters;
        private int _nativeDiagBlockDraws;
        private int _nativeDiagBlockSkips;
        private int _nativeDiagActiveDepthTextureId;
        private int _nativeDiagBuildDepthTextureId;
        private int _nativeDiagLastSampledTextureId;
        private double _nativeDiagMatrixDelta;
        private double _nativeDiagAnchorDelta;
        private double _nativeDiagCameraDelta;
        private double _nativeDiagSunDelta;
        private double _nativeDiagReceiverCameraOffset;
        private double _nativeDiagPreviousAnchorX;
        private double _nativeDiagPreviousAnchorY;
        private double _nativeDiagPreviousAnchorZ;
        private double _nativeDiagPreviousCameraX;
        private double _nativeDiagPreviousCameraY;
        private double _nativeDiagPreviousCameraZ;
        private float _nativeDiagPreviousSunX;
        private float _nativeDiagPreviousSunY;
        private float _nativeDiagPreviousSunZ;
        private bool _nativeDiagHasPreviousCapture;
        private string _nativeDiagLastFailure = "none";
        private string _nativeDiagLastReceiverSkip = "none";
        private readonly Action<string> _nativeDiagnosticsUi;

        public double RenderOrder => 0.48;
        public int RenderRange => 48;

        public CarlShadowsRenderer(
            ICoreClientAPI api,
            float shadowOpacity,
            bool useNativeSilhouetteShadows,
            bool useVoxelTerrainShadows,
            bool enableNativeDiagnostics,
            bool nativeDebugView,
            int nativeShadowRefreshMs,
            bool syncNativeShadowToCamera,
            int voxelEntityRefreshMs,
            int terrainRefreshMs,
            Action<string> nativeDiagnosticsUi)
        {
            _api = api ?? throw new ArgumentNullException(nameof(api));
            _nativeDiagnosticsUi = nativeDiagnosticsUi;
            _shadowOpacity = Math.Max(0.05f, Math.Min(0.80f, shadowOpacity));
            _useNativeSilhouetteShadows = useNativeSilhouetteShadows;
            _useVoxelTerrainShadows = useVoxelTerrainShadows;
            _enableNativeDiagnostics = enableNativeDiagnostics;
            _nativeDebugView = nativeDebugView;
            _nativeShadowRefreshMs = Math.Max(16, Math.Min(250, nativeShadowRefreshMs));
            _syncNativeShadowToCamera = syncNativeShadowToCamera;
            _voxelEntityRefreshMs = Math.Max(33, Math.Min(1000, voxelEntityRefreshMs));
            _terrainRefreshMs = Math.Max(500, Math.Min(10000, terrainRefreshMs));
            // Do not compile or touch OpenGL during StartClientSide. The renderer
            // first creates its programs from the active render callback, where the
            // GLES context is guaranteed to be current.
            if (_useVoxelTerrainShadows)
            {
                _shaderRebuildPending = true;
                _nextShaderRetryMs = 0;
            }

            if (_useNativeSilhouetteShadows)
            {
                _receiverShaderRebuildPending = true;
                _nextReceiverShaderRetryMs = 0;
            }
        }

        public void ApplyRuntimeSettings(CarlShadowsConfig config)
        {
            if (config == null) return;
            int previousNativeInterval = _nativeShadowRefreshMs;
            bool previousCameraSync = _syncNativeShadowToCamera;
            _nativeShadowRefreshMs = Math.Max(16, Math.Min(250, config.NativeShadowRefreshMs));
            _syncNativeShadowToCamera = config.SyncNativeShadowToCamera;
            _voxelEntityRefreshMs = Math.Max(33, Math.Min(1000, config.VoxelEntityRefreshMs));
            _terrainRefreshMs = Math.Max(500, Math.Min(10000, config.TerrainRefreshMs));
            _enableNativeDiagnostics = config.EnableNativeDiagnostics;
            _nativeDebugView = config.NativeDebugView;
            if (previousNativeInterval != _nativeShadowRefreshMs
                || previousCameraSync != _syncNativeShadowToCamera)
            {
                // Force the next Opaque callback to publish a map using the new mode.
                _lastNativeShadowRefreshMs = 0;
            }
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

            // The engine may already have disposed registered shader programs.
            // Keep the framebuffer and uploaded meshes, but rebuild our receiver shader.
            _program = null;
            _shaderRebuildPending = _useVoxelTerrainShadows;
            _nextShaderRetryMs = 0;
            _silhouetteReceiverProgram = null;
            _receiverShaderRebuildPending = true;
            _nextReceiverShaderRetryMs = 0;
        }

        private void SmoothSunDirection(
            float targetX, float targetY, float targetZ,
            float deltaTime,
            out float sunX, out float sunY, out float sunZ)
        {
            if (!_hasSmoothedSunDirection)
            {
                _smoothedSunX = targetX;
                _smoothedSunY = targetY;
                _smoothedSunZ = targetZ;
                _hasSmoothedSunDirection = true;
            }
            else
            {
                float frameSeconds = Math.Max(0.001f, Math.Min(0.1f, deltaTime));
                float blend = 1f - (float)Math.Exp(-frameSeconds * SunDirectionSmoothingRate);
                _smoothedSunX += (targetX - _smoothedSunX) * blend;
                _smoothedSunY += (targetY - _smoothedSunY) * blend;
                _smoothedSunZ += (targetZ - _smoothedSunZ) * blend;

                float length = (float)Math.Sqrt(
                    _smoothedSunX * _smoothedSunX +
                    _smoothedSunY * _smoothedSunY +
                    _smoothedSunZ * _smoothedSunZ);
                if (length > 0.0001f)
                {
                    float inverseLength = 1f / length;
                    _smoothedSunX *= inverseLength;
                    _smoothedSunY *= inverseLength;
                    _smoothedSunZ *= inverseLength;
                }
            }

            sunX = _smoothedSunX;
            sunY = _smoothedSunY;
            sunZ = _smoothedSunZ;
        }

        public void OnRenderFrame(float deltaTime, EnumRenderStage stage)
        {
            if (_disposed || stage != EnumRenderStage.Opaque) return;

            long frameNow = _api.ElapsedMilliseconds;
            if (_useVoxelTerrainShadows
                && (_program == null || _shaderRebuildPending))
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

            if (_useVoxelTerrainShadows && !_useNativeSilhouetteShadows && _program == null) return;

            try
            {
                if (!_loggedGraphicsRuntime) LogGraphicsRuntime();

                if (_useNativeSilhouetteShadows
                    && (_silhouetteFramebuffer == null || _silhouetteFramebufferBuild == null)
                    && !_nativeShadowMapUnavailable)
                {
                    try
                    {
                        CreateSilhouetteFramebuffer();
                    }
                    catch (Exception framebufferError)
                    {
                        _nativeShadowMapUnavailable = true;
                        _api.Logger.Warning(
                            "[CARL Shadows] Private silhouette framebuffer could not be created on the active GL context; voxel fallback remains available: {0}",
                            framebufferError.Message);
                    }
                }

                if (_useNativeSilhouetteShadows
                    && (_silhouetteReceiverProgram == null || _receiverShaderRebuildPending)
                    && frameNow >= _nextReceiverShaderRetryMs)
                {
                    try
                    {
                        CreateSilhouetteReceiverShader();
                    }
                    catch (Exception receiverShaderError)
                    {
                        _silhouetteReceiverProgram = null;
                        _receiverShaderRebuildPending = true;
                        _nextReceiverShaderRetryMs = frameNow + 2500;
                        if (!_loggedReceiverShaderFailure)
                        {
                            _api.Logger.Warning(
                                "[CARL Shadows] Receiver shader recreation failed; retrying safely: {0}",
                                receiverShaderError.Message);
                            _loggedReceiverShaderFailure = true;
                        }
                    }
                }

                EntityPlayer player = _api.World?.Player?.Entity;
                if (player == null || player.Pos == null) return;
                if (!_useNativeSilhouetteShadows && !_useVoxelTerrainShadows) return;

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

                float targetSunX = sunDirection.X / sunLength;
                float targetSunY = sunDirection.Y / sunLength;
                float targetSunZ = sunDirection.Z / sunLength;
                float sunX;
                float sunY;
                float sunZ;
                SmoothSunDirection(
                    targetSunX, targetSunY, targetSunZ, deltaTime,
                    out sunX, out sunY, out sunZ);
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
                    || sunDeltaX * sunDeltaX + sunDeltaY * sunDeltaY + sunDeltaZ * sunDeltaZ
                        > TerrainSunDirectionThresholdSquared;

                // DDA sampling is deliberately spread over frames. The old 64x64
                // build queried thousands of voxel cells synchronously in one frame.
                if (_terrainBuild == null
                    && (recenter || sunMoved || now - _lastRefreshMs >= (long)_terrainRefreshMs))
                {
                    double originX = Math.Floor(player.Pos.X - GridRadius);
                    double originZ = Math.Floor(player.Pos.Z - GridRadius);
                    StartTerrainShadowBuild(originX, player.Pos.Y, originZ, sunX, sunY, sunZ);
                }

                if (_terrainBuild != null) ProcessTerrainShadowBuild();

                bool voxelEntityFallbackNeeded = !_useNativeSilhouetteShadows
                    || _nativeReceiverDrawFailed
                    || _silhouetteReceiverProgram == null
                    || _silhouetteReceiverMesh == null
                    || _silhouetteFramebuffer == null
                    || !_nativeShadowMapValid;
                if (_useVoxelTerrainShadows && voxelEntityFallbackNeeded
                    && now - _lastEntityRefreshMs >= (long)_voxelEntityRefreshMs)
                {
                    RebuildEntityShadowMesh(player, sunX, sunY, sunZ, now);
                }

                if (_useNativeSilhouetteShadows
                    && (_syncNativeShadowToCamera
                        || now - _lastNativeShadowRefreshMs >= (long)_nativeShadowRefreshMs))
                {
                    RebuildNativeShadowMap(player, sunX, sunY, sunZ, deltaTime, now);
                }

                if (_terrainShadowMesh == null && _silhouetteReceiverMesh == null
                    && _entityShadowMesh == null) return;

                IRenderAPI render = _api.Render;
                bool nativeReceiverDrawn = false;
                if (_useNativeSilhouetteShadows)
                    nativeReceiverDrawn = DrawNativeShadowReceiver(player, render);

                // Keep the voxel mask as a real fallback if the private Native map,
                // receiver shader, receiver mesh or receiver draw is unavailable.
                // When Native succeeds, both masks are already composed on its mesh.
                // NativeDebugView deliberately suppresses this fallback to isolate
                // the magenta Native-only comparison.
                bool nativeDebugIsolationActive =
                    _useNativeSilhouetteShadows && _nativeDebugView;
                if (_useVoxelTerrainShadows
                    && (!_useNativeSilhouetteShadows || !nativeReceiverDrawn)
                    && !nativeDebugIsolationActive
                    && (_terrainShadowMesh != null || _entityShadowMesh != null)
                    && _program != null)
                {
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
                        terrainModel[12] = (float)(_meshOriginX - player.CameraPos.X);
                        terrainModel[13] = (float)(_meshOriginY - player.CameraPos.Y);
                        terrainModel[14] = (float)(_meshOriginZ - player.CameraPos.Z);
                        _program.UniformMatrix("modelMatrix", terrainModel);
                        render.RenderMesh(_terrainShadowMesh);
                    }

                    // Entity polygons are stored relative to the player's position
                    // at the last CPU projection update; rebase them to CameraPos.
                    if (_entityShadowMesh != null)
                    {
                        float[] entityModel = IdentityMatrix();
                        entityModel[12] = (float)(_entityMeshOriginX - player.CameraPos.X);
                        entityModel[13] = (float)(_entityMeshOriginY - player.CameraPos.Y);
                        entityModel[14] = (float)(_entityMeshOriginZ - player.CameraPos.Z);
                        _program.UniformMatrix("modelMatrix", entityModel);
                        render.RenderMesh(_entityShadowMesh);
                    }

                    render.GlToggleBlend(false, EnumBlendMode.Standard);
                    render.GLDepthMask(true);
                    _program.Stop();

                    if (!_loggedVoxelFallbackDrawn)
                    {
                        _api.Logger.Notification(
                            "[CARL Shadows] Voxel terrain/entity fallback is rendering independently because the Native receiver did not draw successfully.");
                        _loggedVoxelFallbackDrawn = true;
                    }
                }

                if (_useNativeSilhouetteShadows)
                    LogNativeDiagnostics(player, _api.ElapsedMilliseconds, sunX, sunY, sunZ);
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

        private const string SilhouetteReceiverVertexShader = @"#version 300 es
precision highp float;
precision highp int;
layout(location = 0) in vec3 vertexPosition;
layout(location = 2) in vec4 vertexColor;

uniform mat4 projectionMatrix;
uniform mat4 viewMatrix;
uniform mat4 modelMatrix;
uniform mat4 lightViewProjection;
uniform vec3 shadowOriginOffset;

out vec4 shadowPosition;
out float receiverAlpha;
out float voxelShadowAmount;

void main()
{
    vec4 worldPosition = modelMatrix * vec4(vertexPosition, 1.0);
    shadowPosition = lightViewProjection
        * vec4(worldPosition.xyz + shadowOriginOffset, worldPosition.w);
    receiverAlpha = vertexColor.a;
    voxelShadowAmount = vertexColor.r;
    gl_Position = projectionMatrix * viewMatrix * worldPosition;
}";

        private const string SilhouetteReceiverFragmentShader = @"#version 300 es
precision highp float;
precision highp int;
in vec4 shadowPosition;
in float receiverAlpha;
in float voxelShadowAmount;

uniform sampler2D shadowMap;
uniform vec2 shadowTexelSize;
uniform float shadowOpacity;
uniform float voxelShadowOpacity;
uniform float depthBias;
uniform int nativeDebugView;

out vec4 fragColor;

void main()
{
    if (receiverAlpha <= 0.002) discard;

    // The voxel/DDA mask is already projected into the receiver mesh. It must
    // remain visible even if the native light-space coordinate is outside the
    // shadow map or invalid; native projection failure must not discard both.
    float nativeAlpha = 0.0;
    if (shadowPosition.w > 0.0)
    {
        vec3 projected = shadowPosition.xyz / shadowPosition.w;
        if (!any(isnan(projected)) && !any(isinf(projected)))
        {
            vec2 uv = projected.xy * 0.5 + 0.5;
            float receiverDepth = projected.z * 0.5 + 0.5;
            bool insideNativeMap =
                uv.x >= 0.0 && uv.y >= 0.0 && uv.x <= 1.0 && uv.y <= 1.0
                && receiverDepth >= 0.0 && receiverDepth <= 1.0;

            if (insideNativeMap)
            {
                float shadowAmount = 0.0;
                for (int y = -1; y <= 1; y++)
                {
                    for (int x = -1; x <= 1; x++)
                    {
                        vec2 sampleUv = clamp(
                            uv + vec2(float(x), float(y)) * shadowTexelSize,
                            shadowTexelSize * 0.5,
                            vec2(1.0) - shadowTexelSize * 0.5
                        );
                        float storedDepth = texture(shadowMap, sampleUv).r;
                        shadowAmount += receiverDepth - depthBias > storedDepth ? 1.0 : 0.0;
                    }
                }

                shadowAmount /= 9.0;
                nativeAlpha = shadowAmount * receiverAlpha * shadowOpacity;
            }
        }
    }

    // Diagnostic mode isolates the Native depth-map comparison from the voxel
    // layer and normal dark overlay. A solid magenta silhouette makes flicker
    // in the native mask immediately visible without changing the capture pass.
    if (nativeDebugView != 0)
    {
        if (nativeAlpha < 0.004) discard;
        fragColor = vec4(1.0, 0.0, 0.72, 0.88);
        return;
    }

    float voxelAlpha = clamp(voxelShadowAmount, 0.0, 1.0)
        * receiverAlpha * voxelShadowOpacity;
    float alpha = clamp(max(nativeAlpha, voxelAlpha), 0.0, 0.85);
    if (alpha < 0.004) discard;
    fragColor = vec4(0.012, 0.016, 0.012, alpha);
}";

        private void CreateSilhouetteReceiverShader()
        {
            IShaderProgram program = null;
            try
            {
                IShader vertex = _api.Shader.NewShader(EnumShaderType.VertexShader);
                vertex.Code = SilhouetteReceiverVertexShader;
                IShader fragment = _api.Shader.NewShader(EnumShaderType.FragmentShader);
                fragment.Code = SilhouetteReceiverFragmentShader;

                program = _api.Shader.NewShaderProgram();
                program.VertexShader = vertex;
                program.FragmentShader = fragment;

                string shaderName = "carlshadows-receiver-" +
                    System.Threading.Interlocked.Increment(ref _programSequence).ToString();
                _api.Shader.RegisterMemoryShaderProgram(shaderName, program);
                if (!program.Compile())
                    throw new InvalidOperationException("The CARL Shadows silhouette receiver shader did not compile.");

                _silhouetteReceiverProgram = program;
                _receiverShaderRebuildPending = false;
                _loggedReceiverShaderFailure = false;
                _loggedNativeShadowFailure = false;
                _loggedNativeReceiverSkip = false;
                _loggedNativeReceiverDrawn = false;
            }
            catch
            {
                try { program?.Dispose(); } catch { }
                throw;
            }
        }

        private void CreateSilhouetteFramebuffer()
        {
            FrameBufferRef active = null;
            FrameBufferRef build = null;
            string activeFormat;
            string buildFormat;
            try
            {
                active = CreateSilhouetteFramebufferInstance("active", out activeFormat);
                build = CreateSilhouetteFramebufferInstance("build", out buildFormat);
                _silhouetteFramebuffer = active;
                _silhouetteFramebufferBuild = build;
                _api.Logger.Notification(
                    "[CARL Shadows] Double-buffered silhouette maps created at {0}x{0} using {1}/{2}.",
                    ShadowMapResolution, activeFormat, buildFormat);
            }
            catch
            {
                try { if (build != null) _api.Render.DestroyFrameBuffer(build); } catch { }
                try { if (active != null) _api.Render.DestroyFrameBuffer(active); } catch { }
                _silhouetteFramebuffer = null;
                _silhouetteFramebufferBuild = null;
                throw;
            }
        }

        private FrameBufferRef CreateSilhouetteFramebufferInstance(
            string instanceName,
            out string selectedFormat)
        {
            // Prefer GLES 3.x mandatory formats first. DepthComponent32 is
            // retained as a compatibility fallback for desktop/wrapper contexts.
            EnumTextureInternalFormat[] depthFormats = new EnumTextureInternalFormat[]
            {
                (EnumTextureInternalFormat)33190, // GL_DEPTH_COMPONENT24
                EnumTextureInternalFormat.DepthComponent32,
                (EnumTextureInternalFormat)33189  // GL_DEPTH_COMPONENT16
            };
            string[] formatNames = new string[]
            {
                "DepthComponent24",
                "DepthComponent32",
                "DepthComponent16"
            };
            List<string> failures = new List<string>();

            for (int formatIndex = 0; formatIndex < depthFormats.Length; formatIndex++)
            {
                FrameBufferRef framebuffer = null;
                try
                {
                    FramebufferAttrs attributes = new FramebufferAttrs(
                        "carlshadows-native-silhouette-" + instanceName,
                        ShadowMapResolution, ShadowMapResolution);
                    RawTexture colorTexture = new RawTexture
                    {
                        Width = ShadowMapResolution,
                        Height = ShadowMapResolution,
                        PixelInternalFormat = EnumTextureInternalFormat.Rgba8,
                        PixelFormat = EnumTexturePixelFormat.Rgba,
                        MinFilter = EnumTextureFilter.Nearest,
                        MagFilter = EnumTextureFilter.Nearest,
                        WrapS = EnumTextureWrap.ClampToEdge,
                        WrapT = EnumTextureWrap.ClampToEdge
                    };
                    RawTexture depthTexture = new RawTexture
                    {
                        Width = ShadowMapResolution,
                        Height = ShadowMapResolution,
                        PixelInternalFormat = depthFormats[formatIndex],
                        PixelFormat = EnumTexturePixelFormat.DepthComponent,
                        MinFilter = EnumTextureFilter.Nearest,
                        MagFilter = EnumTextureFilter.Nearest,
                        WrapS = EnumTextureWrap.ClampToEdge,
                        WrapT = EnumTextureWrap.ClampToEdge
                    };

                    attributes.Attachments = new FramebufferAttrsAttachment[]
                    {
                        new FramebufferAttrsAttachment
                        {
                            Texture = colorTexture,
                            AttachmentType = EnumFramebufferAttachment.ColorAttachment0
                        },
                        new FramebufferAttrsAttachment
                        {
                            Texture = depthTexture,
                            AttachmentType = EnumFramebufferAttachment.DepthAttachment
                        }
                    };

                    framebuffer = _api.Render.CreateFrameBuffer(attributes);
                    if (framebuffer == null || framebuffer.DepthTextureId <= 0)
                        throw new InvalidOperationException(
                            formatNames[formatIndex] + " did not produce a readable depth texture.");

                    selectedFormat = formatNames[formatIndex];
                    return framebuffer;
                }
                catch (Exception exception)
                {
                    failures.Add(formatNames[formatIndex] + ": " + exception.Message);
                    try
                    {
                        if (framebuffer != null)
                            _api.Render.DestroyFrameBuffer(framebuffer);
                    }
                    catch { }
                }
            }

            selectedFormat = "unavailable";
            throw new InvalidOperationException(
                "No supported depth texture format could create the private silhouette framebuffer. "
                + string.Join(" | ", failures.ToArray()));
        }

        private void LogGraphicsRuntime()
        {
            _loggedGraphicsRuntime = true;

            // Query each string independently. Some GLES implementations reject the
            // legacy Extensions token while still returning Version, Renderer and GLSL.
            string version = ReadGlStringSafely("Version");
            string shadingLanguage = ReadGlStringSafely("ShadingLanguageVersion");
            string renderer = ReadGlStringSafely("Renderer");
            string vendor = ReadGlStringSafely("Vendor");
            string extensions = ReadGlStringSafely("Extensions");

            string extensionSummary = "unavailable";
            if (!string.IsNullOrEmpty(extensions) && extensions != "unavailable")
            {
                string[] known = new string[]
                {
                    "GL_OES_depth_texture",
                    "GL_EXT_color_buffer_float",
                    "GL_EXT_color_buffer_half_float",
                    "GL_EXT_texture_format_BGRA8888",
                    "GL_EXT_shader_texture_lod",
                    "GL_OES_element_index_uint",
                    "GL_ARB_depth_texture"
                };
                List<string> present = new List<string>();
                for (int i = 0; i < known.Length; i++)
                    if (extensions.IndexOf(known[i], StringComparison.Ordinal) >= 0)
                        present.Add(known[i]);
                extensionSummary = "count=" + CountExtensionTokens(extensions)
                    + "; key=[" + string.Join(", ", present.ToArray()) + "]";
            }

            bool desktop43 = IsDesktopOpenGl43OrNewer(version);
            _api.Logger.Notification(
                "[CARL Shadows] GL runtime: version='{0}', GLSL='{1}', vendor='{2}', renderer='{3}', desktop-OpenGL-4.3-or-newer={4}, UseSSBOs={5}, extensions={6}.",
                SafeLogValue(version), SafeLogValue(shadingLanguage),
                SafeLogValue(vendor), SafeLogValue(renderer), desktop43,
                _api.Render.UseSSBOs, extensionSummary);
        }

        private static string ReadGlStringSafely(string enumName)
        {
            try
            {
                string value = ReadGlString(enumName);
                return string.IsNullOrEmpty(value) ? "unavailable" : value;
            }
            catch
            {
                return "unavailable";
            }
        }

        private static string ReadGlString(string enumName)
        {
            Assembly[] assemblies = AppDomain.CurrentDomain.GetAssemblies();
            string[] glTypeNames = new string[]
            {
                "OpenTK.Graphics.OpenGL.GL",
                "OpenTK.Graphics.OpenGL4.GL",
                "OpenTK.Graphics.ES20.GL"
            };

            for (int a = 0; a < assemblies.Length; a++)
            {
                for (int t = 0; t < glTypeNames.Length; t++)
                {
                    Type glType = assemblies[a].GetType(glTypeNames[t], false);
                    if (glType == null) continue;

                    MethodInfo[] methods = glType.GetMethods(BindingFlags.Public | BindingFlags.Static);
                    for (int m = 0; m < methods.Length; m++)
                    {
                        MethodInfo method = methods[m];
                        if (method.Name != "GetString") continue;
                        ParameterInfo[] parameters = method.GetParameters();
                        if (parameters.Length != 1 || !parameters[0].ParameterType.IsEnum) continue;

                        Type enumType = parameters[0].ParameterType;
                        if (!Enum.IsDefined(enumType, enumName)) continue;
                        object enumValue = Enum.Parse(enumType, enumName);
                        object result = method.Invoke(null, new object[] { enumValue });
                        if (result != null) return result.ToString();
                    }
                }
            }

            return "unavailable";
        }

        private static int CountExtensionTokens(string extensions)
        {
            int count = 0;
            bool inToken = false;
            for (int i = 0; i < extensions.Length; i++)
            {
                bool whitespace = char.IsWhiteSpace(extensions[i]);
                if (!whitespace && !inToken) count++;
                inToken = !whitespace;
            }
            return count;
        }

        private static string SafeLogValue(string value)
        {
            return string.IsNullOrEmpty(value) ? "unavailable" : value.Replace("\r", " ").Replace("\n", " ");
        }

        private static bool IsDesktopOpenGl43OrNewer(string version)
        {
            if (string.IsNullOrEmpty(version)
                || version == "unavailable"
                || version.IndexOf("OpenGL ES", StringComparison.OrdinalIgnoreCase) >= 0)
                return false;

            for (int i = 0; i < version.Length - 2; i++)
            {
                if (!char.IsDigit(version[i])) continue;
                int dot = version.IndexOf('.', i + 1);
                if (dot < 0) return false;
                int end = dot + 1;
                while (end < version.Length && char.IsDigit(version[end])) end++;
                int major;
                int minor;
                if (int.TryParse(version.Substring(i, dot - i), out major)
                    && int.TryParse(version.Substring(dot + 1, end - dot - 1), out minor))
                {
                    return major > 4 || (major == 4 && minor >= 3);
                }
                return false;
            }
            return false;
        }

        private static double[] ToDoubleMatrix(float[] source)
        {
            double[] result = new double[16];
            for (int i = 0; i < 16; i++) result[i] = source[i];
            return result;
        }

        private static bool TryGetScissorStackState(IRenderAPI render, out bool isActive)
        {
            isActive = false;
            if (render == null) return false;

            try
            {
                // Read ScissorStack by reflection. Its public API signature exposes
                // System.Collections.Generic.Stack<T>, which is not referenced by
                // the Vintage Story in-game mod compiler on all supported runtimes.
                // Reflection keeps the optional state query without binding this mod
                // to the generic collection assembly at compile time.
                PropertyInfo stackProperty = render.GetType().GetProperty("ScissorStack");
                if (stackProperty == null) return false;

                object stack = stackProperty.GetValue(render, null);
                if (stack == null) return true;

                PropertyInfo countProperty = stack.GetType().GetProperty("Count");
                if (countProperty == null) return false;

                object count = countProperty.GetValue(stack, null);
                if (count == null) return false;

                isActive = Convert.ToInt32(count) > 0;
                return true;
            }
            catch
            {
                // If the current renderer implementation cannot expose the stack,
                // do not change scissor state because it could not be restored safely.
                return false;
            }
        }

        private bool TryGetEntityAtlasTextureInfo(
            out int textureId,
            out int pageCount,
            out string failureReason)
        {
            textureId = 0;
            pageCount = 0;
            failureReason = null;
            if (_api == null)
            {
                failureReason = "client API is unavailable";
                return false;
            }

            try
            {
                // ITextureAtlasAPI.AtlasTextures exposes List<LoadedTexture>.
                // The in-game mod compiler may not reference System.Collections,
                // so inspect the atlas, collection, indexer and TextureId only
                // through reflection instead of binding the generic return type.
                PropertyInfo atlasProperty = typeof(ICoreClientAPI).GetProperty("EntityTextureAtlas");
                if (atlasProperty == null)
                {
                    failureReason = "ICoreClientAPI.EntityTextureAtlas property was not found";
                    return false;
                }

                object atlas = atlasProperty.GetValue(_api, null);
                if (atlas == null)
                {
                    failureReason = "EntityTextureAtlas is null";
                    return false;
                }

                ITextureAtlasAPI entityAtlas = atlas as ITextureAtlasAPI;
                if (entityAtlas == null)
                {
                    failureReason = "EntityTextureAtlas does not implement ITextureAtlasAPI";
                    return false;
                }

                PropertyInfo texturesProperty = typeof(ITextureAtlasAPI).GetProperty("AtlasTextures");
                if (texturesProperty == null)
                {
                    failureReason = "AtlasTextures property was not found on ITextureAtlasAPI";
                    return false;
                }

                // Interface reflection invokes the interface getter even when the
                // implementation is explicit/private on the game's internal class.
                object textures = texturesProperty.GetValue(entityAtlas, null);
                if (textures == null)
                {
                    failureReason = "AtlasTextures collection is null";
                    return false;
                }

                Type collectionType = textures.GetType();
                PropertyInfo countProperty = collectionType.GetProperty("Count");
                if (countProperty == null)
                {
                    failureReason = "AtlasTextures.Count property was not found";
                    return false;
                }

                object countValue = countProperty.GetValue(textures, null);
                if (countValue == null)
                {
                    failureReason = "AtlasTextures.Count returned null";
                    return false;
                }

                pageCount = Convert.ToInt32(countValue);
                if (pageCount <= 0)
                {
                    failureReason = "entity texture atlas has no pages";
                    return false;
                }

                PropertyInfo itemProperty = collectionType.GetProperty("Item", new Type[] { typeof(int) });
                if (itemProperty == null)
                {
                    failureReason = "AtlasTextures integer indexer was not found";
                    return false;
                }

                object firstTexture = itemProperty.GetValue(textures, new object[] { 0 });
                if (firstTexture == null)
                {
                    failureReason = "first entity atlas page is null";
                    return false;
                }

                Type textureType = firstTexture.GetType();
                FieldInfo textureIdField = textureType.GetField("TextureId");
                if (textureIdField != null)
                {
                    object value = textureIdField.GetValue(firstTexture);
                    if (value != null) textureId = Convert.ToInt32(value);
                }
                else
                {
                    PropertyInfo textureIdProperty = textureType.GetProperty("TextureId");
                    if (textureIdProperty == null)
                    {
                        failureReason = "TextureId field/property was not found on " + textureType.FullName;
                        return false;
                    }
                    object value = textureIdProperty.GetValue(firstTexture, null);
                    if (value != null) textureId = Convert.ToInt32(value);
                }

                if (textureId <= 0)
                {
                    failureReason = "first entity atlas page has an invalid GL texture ID";
                    return false;
                }

                return true;
            }
            catch (Exception exception)
            {
                // A reflection failure should affect entity casters only. The
                // caller still captures block silhouettes into the same depth map.
                textureId = 0;
                pageCount = 0;
                failureReason = exception.GetType().Name + ": " + exception.Message;
                return false;
            }
        }

        private void RebuildNativeShadowMap(
            EntityPlayer player,
            float sunX,
            float sunY,
            float sunZ,
            float deltaTime,
            long now)
        {
            _lastNativeShadowRefreshMs = now;
            // This capture belongs to the current render frame. Do not pass the
            // 33 ms shadow refresh interval to the entity renderer as another dt:
            // that advances render interpolation independently of the game frame.
            float renderDeltaTime = Math.Min(0.05f, Math.Max(0f, deltaTime));
            if (_nativeShadowMapUnavailable || _silhouetteFramebuffer == null
                || _silhouetteFramebufferBuild == null
                || player == null || sunY <= 0.015f)
            {
                if (_enableNativeDiagnostics)
                    _nativeDiagLastFailure = "capture precondition: unavailable framebuffer/player or sun below horizon";
                return;
            }

            long diagnosticCaptureStartTicks = Stopwatch.GetTimestamp();
            if (_enableNativeDiagnostics) _nativeDiagCaptureAttempts++;
            int diagnosticEntityCasters = 0;
            int diagnosticBlockDraws = 0;
            int diagnosticBlockSkips = 0;

            IRenderAPI render = _api.Render;
            FrameBufferRef previousFramebuffer = render.CurrentFrameBuffer;
            IShaderProgram previousShader = render.CurrentActiveShader;
            int previousWidth = render.FrameWidth;
            int previousHeight = render.FrameHeight;
            bool modelViewPushed = false;
            bool projectionPushed = false;
            bool scissorAdjusted = false;
            bool restoreScissor = false;
            IShaderProgram entityProgram = null;
            IShaderProgram blockProgram = null;

            try
            {
                Vec3d renderOrigin = new Vec3d(player.CameraPos.X, player.CameraPos.Y, player.CameraPos.Z);
                Vec3d stableShadowAnchor = new Vec3d(player.Pos.X, player.Pos.Y, player.Pos.Z);
                FrameBufferRef buildFramebuffer = _silhouetteFramebufferBuild;
                float[] lightView = Mat4f.Create();
                float[] lightProjection = Mat4f.Create();
                float[] lightViewProjection = Mat4f.Create();
                // Restore the camera-relative light view from the last known-visible
                // 0.6.10 projection. The texel-grid offset made capture and receiver
                // diverge on the Android OpenGL ES path.
                float[] eye = new float[] { sunX * 72f, sunY * 72f, sunZ * 72f };
                float[] target = new float[] { 0f, 0f, 0f };
                float[] up = Math.Abs(sunY) > 0.95f
                    ? new float[] { 0f, 0f, 1f }
                    : new float[] { 0f, 1f, 0f };
                Mat4f.LookAt(lightView, eye, target, up);
                if (!_loggedNativeProjectionMode)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Native shadow projection restored to the 0.6.10 camera-relative baseline.");
                    _loggedNativeProjectionMode = true;
                }
                Mat4f.Ortho(
                    lightProjection,
                    -ShadowMapRadius, ShadowMapRadius,
                    -ShadowMapRadius, ShadowMapRadius,
                    0.1f, 160f);
                Mat4f.Mul(lightViewProjection, lightProjection, lightView);

                if (previousShader != null) previousShader.Stop();
                render.CurrentFrameBuffer = buildFramebuffer;
                render.GlViewport(0, 0, ShadowMapResolution, ShadowMapResolution);

                // glClear respects depth/color write masks and the scissor test.
                // A previous engine/mod pass can leave depth writes disabled or a
                // partial scissor active, which would retain stale silhouettes.
                render.GLDepthMask(true);
                bool scissorWasActive;
                bool scissorStateKnown = TryGetScissorStackState(render, out scissorWasActive);
                restoreScissor = scissorWasActive;
                if (scissorStateKnown)
                {
                    render.GlScissorFlag(false);
                    scissorAdjusted = true;
                }
                render.ClearFrameBuffer(
                    buildFramebuffer,
                    new float[] { 1f, 1f, 1f, 1f },
                    true,
                    true);

                render.GLEnableDepthTest();
                render.GlToggleBlend(false, EnumBlendMode.Standard);
                render.GlDisableCullFace();

                render.MvMatrix.Push(ToDoubleMatrix(lightView));
                modelViewPushed = true;
                render.PMatrix.Push(ToDoubleMatrix(lightProjection));
                projectionPushed = true;

                // Match Vintage Story's shadow-stage shader selection. On renderers
                // using SSBOs, the engine deliberately switches attachments/items to
                // the NoSSBOs chunk shader before drawing entity geometry.
                // Use Vintage Story's native programs backed by the repository's
                // shaders/chunkshadowmap.* and shaders/shadowmapentityanimated.*.
                // This preserves engine includes, animation UBOs and SSBO variants.
                EnumShaderProgram chunkShadowProgram = EnumShaderProgram.Chunkshadowmap;
                blockProgram = render.GetEngineShader(chunkShadowProgram);
                entityProgram = render.GetEngineShader(EnumShaderProgram.Shadowmapentityanimated);
                if (blockProgram == null)
                    throw new InvalidOperationException(
                        "Vintage Story did not provide Chunkshadowmap (the 0.6.10 Native attachment pass).");

                int entityAtlasTextureId;
                int entityAtlasPageCount;
                string entityAtlasFailure;
                bool entityAtlasReady = TryGetEntityAtlasTextureInfo(
                    out entityAtlasTextureId, out entityAtlasPageCount, out entityAtlasFailure);
                // Keep the engine's existing entity-atlas binding, as in 0.6.10.
                // The lookup remains diagnostic only; do not replace entityTex here.
                bool entityCaptureEnabled = entityProgram != null;

                if (entityCaptureEnabled)
                {
                    ConfigureChunkShadowProgram(blockProgram, lightViewProjection, renderOrigin, render);
                    // Vintage Story keeps one engine shader active at a time. The block
                    // uniforms are now configured, so release Chunkshadowmap before
                    // activating Shadowmapentityanimated for the skinned entity pass.
                    blockProgram.Stop();
                    entityProgram.Use();
                    // Preserve the texture state used by the known-visible 0.6.10
                    // renderer path. Do not overwrite entityTex during this capture.
                    entityProgram.UniformMatrix("projectionMatrix", render.CurrentProjectionMatrix);
                    entityProgram.Uniform("addRenderFlags", 0);
                    // RenderEntitySilhouettes starts with Chunkshadowmap for attachments.
                    // Do not leave the animated shader active while it switches programs.
                    entityProgram.Stop();

                    bool localPlayerRendered;
                    bool allEntityCastersSucceeded;
                    int renderedEntities = RenderEntitySilhouettes(
                        player, entityProgram, blockProgram, renderDeltaTime,
                        out localPlayerRendered, out allEntityCastersSucceeded);
                    diagnosticEntityCasters = renderedEntities;
                    if ((!localPlayerRendered || !allEntityCastersSucceeded)
                        && !_loggedNativePartialCapture)
                    {
                        _api.Logger.Warning(
                            "[CARL Shadows] Native capture is publishing the available casters despite a partial entity render (local player rendered: {0}, all casters succeeded: {1}).",
                            localPlayerRendered, allEntityCastersSucceeded);
                        _loggedNativePartialCapture = true;
                    }
                    if (!_loggedNativeEntityCount)
                    {
                        _api.Logger.Notification(
                            "[CARL Shadows] Animated entity silhouette casters rendered: {0} (limit {1}); attachment shader={2}, UseSSBOs={3}, engine atlas lookup ready={4}, pages={5}, textureId={6}.",
                            renderedEntities, MaxEntityShadows, chunkShadowProgram,
                            render.UseSSBOs, entityAtlasReady, entityAtlasPageCount, entityAtlasTextureId);
                        _loggedNativeEntityCount = true;
                    }
                }
                else if (!_loggedNativeEntityUnavailable)
                {
                    string skipReason = "Shadowmapentityanimated shader is unavailable.";
                    _api.Logger.Warning(
                        "[CARL Shadows] Entity silhouettes skipped ({0}); continuing native capture with {1} cached block casters.",
                        skipReason, _blockShadowCasters.Count);
                    _loggedNativeEntityUnavailable = true;
                }

                // Entity preparation can change uniforms on the shared Chunkshadowmap
                // program. Configure it again whether entity rendering ran or was
                // skipped, then always rasterize cached block silhouettes.
                ConfigureChunkShadowProgram(blockProgram, lightViewProjection, renderOrigin, render);
                int renderedBlockMeshes;
                int skippedBlockMeshes;
                DrawBlockShadowCasters(
                    blockProgram, renderOrigin, render,
                    out renderedBlockMeshes, out skippedBlockMeshes);
                diagnosticBlockDraws = renderedBlockMeshes;
                diagnosticBlockSkips = skippedBlockMeshes;
                if (!_loggedNativeBlockRasterProbe && _blockShadowCasters.Count > 0)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Native block raster probe: cached={0}, mesh draw calls={1}, skipped without geometry={2}.",
                        _blockShadowCasters.Count, renderedBlockMeshes, skippedBlockMeshes);
                    _loggedNativeBlockRasterProbe = true;
                }
                blockProgram.Stop();

                // Compare this capture with the previous committed map. Matrix movement
                // is reported separately from actual player/camera/sun movement so camera
                // bob can be distinguished from a changing light-space projection.
                double diagnosticMatrixDelta = 0.0;
                double diagnosticAnchorDelta = 0.0;
                double diagnosticCameraDelta = 0.0;
                double diagnosticSunDelta = 0.0;
                if (_enableNativeDiagnostics && _nativeDiagHasPreviousCapture)
                {
                    for (int i = 0; i < 16; i++)
                    {
                        diagnosticMatrixDelta = Math.Max(
                            diagnosticMatrixDelta,
                            Math.Abs(lightViewProjection[i] - _lastLightViewProjection[i]));
                    }
                    double adx = stableShadowAnchor.X - _nativeDiagPreviousAnchorX;
                    double ady = stableShadowAnchor.Y - _nativeDiagPreviousAnchorY;
                    double adz = stableShadowAnchor.Z - _nativeDiagPreviousAnchorZ;
                    diagnosticAnchorDelta = Math.Sqrt(adx * adx + ady * ady + adz * adz);
                    double cdx = renderOrigin.X - _nativeDiagPreviousCameraX;
                    double cdy = renderOrigin.Y - _nativeDiagPreviousCameraY;
                    double cdz = renderOrigin.Z - _nativeDiagPreviousCameraZ;
                    diagnosticCameraDelta = Math.Sqrt(cdx * cdx + cdy * cdy + cdz * cdz);
                    double sdx = sunX - _nativeDiagPreviousSunX;
                    double sdy = sunY - _nativeDiagPreviousSunY;
                    double sdz = sunZ - _nativeDiagPreviousSunZ;
                    diagnosticSunDelta = Math.Sqrt(sdx * sdx + sdy * sdy + sdz * sdz);
                }

                // Save the exact camera origin paired with this map. The player/camera
                // can move before the next 33 ms map refresh; the receiver shader compensates.
                _shadowMapOriginX = renderOrigin.X;
                _shadowMapOriginY = renderOrigin.Y;
                _shadowMapOriginZ = renderOrigin.Z;
                if (!_loggedNativeShadowReady)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Native capture origin uses CameraPos (CameraMatrixOriginf local origin).");
                }
                for (int i = 0; i < 16; i++)
                    _lastLightViewProjection[i] = lightViewProjection[i];
                // Publish only after a complete capture. A failed refresh keeps
                // the previous depth map alive instead of flashing the shadow off.
                FrameBufferRef previousActiveMap = _silhouetteFramebuffer;
                _silhouetteFramebuffer = buildFramebuffer;
                _silhouetteFramebufferBuild = previousActiveMap;
                _nativeShadowMapValid = true;
                _shadowMapSunY = sunY;

                if (_enableNativeDiagnostics)
                {
                    long elapsedTicks = Math.Max(0L, Stopwatch.GetTimestamp() - diagnosticCaptureStartTicks);
                    _nativeDiagCaptureSuccesses++;
                    _nativeDiagTotalCaptureTicks += elapsedTicks;
                    _nativeDiagLastCaptureTicks = elapsedTicks;
                    _nativeDiagMaxCaptureTicks = Math.Max(_nativeDiagMaxCaptureTicks, elapsedTicks);
                    _nativeDiagLastCaptureIntervalMs = _nativeDiagLastSuccessMs == 0
                        ? 0 : Math.Max(0, now - _nativeDiagLastSuccessMs);
                    _nativeDiagLastSuccessMs = now;
                    _nativeDiagEntityCasters = diagnosticEntityCasters;
                    _nativeDiagBlockDraws = diagnosticBlockDraws;
                    _nativeDiagBlockSkips = diagnosticBlockSkips;
                    _nativeDiagActiveDepthTextureId = _silhouetteFramebuffer.DepthTextureId;
                    _nativeDiagBuildDepthTextureId = _silhouetteFramebufferBuild.DepthTextureId;
                    _nativeDiagMatrixDelta = diagnosticMatrixDelta;
                    _nativeDiagAnchorDelta = diagnosticAnchorDelta;
                    _nativeDiagCameraDelta = diagnosticCameraDelta;
                    _nativeDiagSunDelta = diagnosticSunDelta;
                    _nativeDiagPreviousAnchorX = stableShadowAnchor.X;
                    _nativeDiagPreviousAnchorY = stableShadowAnchor.Y;
                    _nativeDiagPreviousAnchorZ = stableShadowAnchor.Z;
                    _nativeDiagPreviousCameraX = renderOrigin.X;
                    _nativeDiagPreviousCameraY = renderOrigin.Y;
                    _nativeDiagPreviousCameraZ = renderOrigin.Z;
                    _nativeDiagPreviousSunX = sunX;
                    _nativeDiagPreviousSunY = sunY;
                    _nativeDiagPreviousSunZ = sunZ;
                    _nativeDiagHasPreviousCapture = true;
                    _nativeDiagLastFailure = "none";
                }

                if (!_loggedNativeShadowReady)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Native silhouette pass active: {0} + alpha-tested block meshes; {1} block casters cached.",
                        _loggedNativeEntityCount ? "animated entity meshes" : "block-only entity-atlas fallback",
                        _blockShadowCasters.Count);
                    _loggedNativeShadowReady = true;
                }
            }
            catch (Exception exception)
            {
                if (_enableNativeDiagnostics)
                {
                    _nativeDiagCaptureFailures++;
                    _nativeDiagLastFailure = "capture " + exception.GetType().Name + ": " + exception.Message;
                }
                if (exception.Message != null && exception.Message.IndexOf(
                    "disposed shader", StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    NotifyShaderReload();
                }

                // The build target is disposable; the active texture still contains
                // the last successful capture and remains valid for the receiver.
                if (!_loggedNativeShadowFailure)
                {
                    _api.Logger.Warning(
                        "[CARL Shadows] Native silhouette refresh failed; preserving previous valid map: {0}",
                        exception);
                    _loggedNativeShadowFailure = true;
                }
            }
            finally
            {
                try { entityProgram?.Stop(); } catch { }
                try { blockProgram?.Stop(); } catch { }
                try
                {
                    if (projectionPushed) render.PMatrix.Pop();
                    if (modelViewPushed) render.MvMatrix.Pop();
                }
                catch { }
                try { render.CurrentFrameBuffer = previousFramebuffer; } catch { }
                try { render.GlViewport(0, 0, previousWidth, previousHeight); } catch { }
                try
                {
                    if (scissorAdjusted) render.GlScissorFlag(restoreScissor);
                }
                catch { }
                try
                {
                    render.GLDepthMask(true);
                    render.GlToggleBlend(false, EnumBlendMode.Standard);
                    render.GlEnableCullFace();
                }
                catch { }
                try { previousShader?.Use(); } catch { }
            }
        }

        private void LogNativeDiagnostics(
            EntityPlayer player,
            long now,
            float sunX,
            float sunY,
            float sunZ)
        {
            if (!_enableNativeDiagnostics || player == null
                || now - _nativeDiagLastReportMs < 1500) return;

            long reportInterval = _nativeDiagLastReportMs == 0
                ? 1500 : Math.Max(1, now - _nativeDiagLastReportMs);
            _nativeDiagLastReportMs = now;

            double averageCaptureMs = _nativeDiagCaptureSuccesses == 0
                ? 0.0
                : (_nativeDiagTotalCaptureTicks * 1000.0)
                    / Stopwatch.Frequency / _nativeDiagCaptureSuccesses;
            double lastCaptureMs = (_nativeDiagLastCaptureTicks * 1000.0) / Stopwatch.Frequency;
            double maxCaptureMs = (_nativeDiagMaxCaptureTicks * 1000.0) / Stopwatch.Frequency;
            long mapAgeMs = _nativeDiagLastSuccessMs == 0
                ? -1 : Math.Max(0, now - _nativeDiagLastSuccessMs);
            bool sampledCurrentMap = _nativeDiagLastSampledTextureId > 0
                && _nativeDiagLastSampledTextureId == _nativeDiagActiveDepthTextureId;

            _api.Logger.Notification(
                "[CARL Shadows][NATIVE-DIAG] windowMs={0} captures(attempt/ok/fail)={1}/{2}/{3} receiver(draw/skip/fail)={4}/{5}/{6} captureMs(last/avg/max)={7:F2}/{8:F2}/{9:F2} mapAgeMs={10} refreshMs={11} depthTex(active/build/sampled)={12}/{13}/{14} sampleIsActive={15} casters(entity/blockDraw/blockSkip/cache)={16}/{17}/{18}/{19} delta(matrix/anchor/camera/sun)={20:F6}/{21:F4}/{22:F4}/{23:F6} receiverCameraOffset={24:F4} player=({25:F2},{26:F2},{27:F2}) camera=({28:F2},{29:F2},{30:F2}) sun=({31:F4},{32:F4},{33:F4}) debugMask={34} lastFailure={35} receiverSkip={36}.",
                reportInterval,
                _nativeDiagCaptureAttempts, _nativeDiagCaptureSuccesses, _nativeDiagCaptureFailures,
                _nativeDiagReceiverDraws, _nativeDiagReceiverSkips, _nativeDiagReceiverFailures,
                lastCaptureMs, averageCaptureMs, maxCaptureMs, mapAgeMs,
                _nativeDiagLastCaptureIntervalMs,
                _nativeDiagActiveDepthTextureId, _nativeDiagBuildDepthTextureId,
                _nativeDiagLastSampledTextureId, sampledCurrentMap,
                _nativeDiagEntityCasters, _nativeDiagBlockDraws, _nativeDiagBlockSkips,
                _blockShadowCasters.Count,
                _nativeDiagMatrixDelta, _nativeDiagAnchorDelta,
                _nativeDiagCameraDelta, _nativeDiagSunDelta,
                _nativeDiagReceiverCameraOffset,
                player.Pos.X, player.Pos.Y, player.Pos.Z,
                player.CameraPos.X, player.CameraPos.Y, player.CameraPos.Z,
                sunX, sunY, sunZ, _nativeDebugView,
                _nativeDiagLastFailure, _nativeDiagLastReceiverSkip);

            string diagnosticStatus = String.Format(
                "CAPTURAS: {0}/{1} OK, {2} falhas | RECEPTOR: {3} desenhos, {4} ignorados, {5} erros\n"
                + "CASTERS: {6} entidades, {7} blocos (+{8} sem malha) | MAPA válido={9}, textura amostrada={10}\n"
                + "RECEPTOR shader={11}, malha={12} | debug magenta={13}\n"
                + "Última falha: {14}\nMotivo do último skip: {15}",
                _nativeDiagCaptureSuccesses, _nativeDiagCaptureAttempts, _nativeDiagCaptureFailures,
                _nativeDiagReceiverDraws, _nativeDiagReceiverSkips, _nativeDiagReceiverFailures,
                _nativeDiagEntityCasters, _nativeDiagBlockDraws, _nativeDiagBlockSkips,
                _nativeShadowMapValid, sampledCurrentMap,
                _silhouetteReceiverProgram != null, _silhouetteReceiverMesh != null,
                _nativeDebugView, _nativeDiagLastFailure, _nativeDiagLastReceiverSkip);
            try { _nativeDiagnosticsUi?.Invoke(diagnosticStatus); } catch { }

            // The counters above describe the just-finished window; keep the last
            // successful map details while resetting only interval counters.
            _nativeDiagCaptureAttempts = 0;
            _nativeDiagCaptureSuccesses = 0;
            _nativeDiagCaptureFailures = 0;
            _nativeDiagReceiverDraws = 0;
            _nativeDiagReceiverSkips = 0;
            _nativeDiagReceiverFailures = 0;
            _nativeDiagTotalCaptureTicks = 0;
            _nativeDiagMaxCaptureTicks = 0;
        }

        private void ConfigureChunkShadowProgram(
            IShaderProgram blockProgram,
            float[] lightViewProjection,
            Vec3d renderOrigin,
            IRenderAPI render)
        {
            blockProgram.Use();
            blockProgram.UniformMatrix("mvpMatrix", lightViewProjection);
            blockProgram.Uniform(
                "subpixelPaddingX", _api.BlockTextureAtlas.SubPixelPaddingX);
            blockProgram.Uniform(
                "subpixelPaddingY", _api.BlockTextureAtlas.SubPixelPaddingY);
            blockProgram.Uniform("playerpos",
                (float)renderOrigin.X, (float)renderOrigin.Y, (float)renderOrigin.Z);
            blockProgram.Uniform("windWaveIntensity", render.ShaderUniforms.WindWaveIntensity);
            blockProgram.Uniform("windWaveCounter", render.ShaderUniforms.WindWaveCounter);
            blockProgram.Uniform("windWaveCounterHighFreq", render.ShaderUniforms.WindWaveCounterHighFreq);
            blockProgram.Uniform("waterWaveCounter", render.ShaderUniforms.WaterWaveCounter);
            blockProgram.Uniform("windSpeed", render.ShaderUniforms.WindSpeed);
            blockProgram.Uniform("timeCounter", render.ShaderUniforms.TimeCounter);
            blockProgram.Uniform("globalWarpIntensity", render.ShaderUniforms.GlobalWorldWarp);
            blockProgram.Uniform("glitchWaviness", render.ShaderUniforms.GlitchWaviness);
            blockProgram.Uniform("perceptionEffectId", render.ShaderUniforms.PerceptionEffectId);
            blockProgram.Uniform("perceptionEffectIntensity", render.ShaderUniforms.PerceptionEffectIntensity);
            // Chunkshadowmap does not declare addRenderFlags or dontWarpVertices.
            // Those uniforms belong to other engine passes; IShaderProgram.Uniform
            // throws KeyNotFoundException for names absent from this shader.
            // Keep only uniforms declared by Chunkshadowmap and its vertex-warp include.
        }

        private void DrawBlockShadowCasters(
            IShaderProgram blockProgram,
            Vec3d renderOrigin,
            IRenderAPI render,
            out int renderedMeshes,
            out int skippedWithoutGeometry)
        {
            renderedMeshes = 0;
            skippedWithoutGeometry = 0;
            for (int i = 0; i < _blockShadowCasters.Count; i++)
            {
                BlockShadowCaster caster = _blockShadowCasters[i];
                if (caster.Block == null)
                {
                    skippedWithoutGeometry++;
                    continue;
                }

                MultiTextureMeshRef mesh;
                if (!_blockShadowMeshes.TryGetValue(caster.Block.Id, out mesh) || mesh == null)
                {
                    MeshData blockMeshData = _api.TesselatorManager.GetDefaultBlockMesh(caster.Block);
                    if (blockMeshData == null || blockMeshData.VerticesCount <= 0)
                    {
                        skippedWithoutGeometry++;
                        continue;
                    }
                    mesh = render.UploadMultiTextureMesh(blockMeshData);
                    if (mesh == null)
                    {
                        skippedWithoutGeometry++;
                        continue;
                    }
                    _blockShadowMeshes[caster.Block.Id] = mesh;
                }

                blockProgram.Uniform("origin",
                    (float)(caster.X - renderOrigin.X),
                    (float)(caster.Y - renderOrigin.Y),
                    (float)(caster.Z - renderOrigin.Z));
                render.RenderMultiTextureMesh(mesh, "tex2d");
                renderedMeshes++;
            }
        }

        private int RenderEntitySilhouettes(
            EntityPlayer localPlayer,
            IShaderProgram shadowProgram,
            IShaderProgram preparationProgram,
            float deltaTime,
            out bool localPlayerRendered,
            out bool allCastersSucceeded)
        {
            localPlayerRendered = false;
            allCastersSucceeded = true;
            IClientWorldAccessor clientWorld = _api.World as IClientWorldAccessor;
            if (clientWorld == null || localPlayer == null) return 0;

            Vec3d renderOrigin = new Vec3d(
                localPlayer.CameraPos.X, localPlayer.CameraPos.Y, localPlayer.CameraPos.Z);
            double searchRadius = GridRadius + 12.0;
            Entity[] nearby = clientWorld.GetEntitiesAround(
                renderOrigin,
                (float)searchRadius,
                48f);

            List<Entity> candidates = new List<Entity>(
                (nearby == null ? 0 : nearby.Length) + 1);
            candidates.Add(localPlayer);
            if (nearby != null)
            {
                for (int i = 0; i < nearby.Length; i++)
                {
                    Entity candidate = nearby[i];
                    if (candidate == null || candidate.Pos == null
                        || ReferenceEquals(candidate, localPlayer)) continue;
                    candidates.Add(candidate);
                }
            }

            // Stable nearest-first order prevents an unordered world entity list from
            // making shadows jump between mobs when the eight-caster budget is reached.
            candidates.Sort((left, right) =>
            {
                if (ReferenceEquals(left, right)) return 0;
                if (ReferenceEquals(left, localPlayer)) return -1;
                if (ReferenceEquals(right, localPlayer)) return 1;

                double leftX = left.Pos.X - localPlayer.Pos.X;
                double leftY = left.Pos.Y - localPlayer.Pos.Y;
                double leftZ = left.Pos.Z - localPlayer.Pos.Z;
                double rightX = right.Pos.X - localPlayer.Pos.X;
                double rightY = right.Pos.Y - localPlayer.Pos.Y;
                double rightZ = right.Pos.Z - localPlayer.Pos.Z;
                double leftDistance = leftX * leftX + leftY * leftY + leftZ * leftZ;
                double rightDistance = rightX * rightX + rightY * rightY + rightZ * rightZ;
                int distanceOrder = leftDistance.CompareTo(rightDistance);
                return distanceOrder != 0
                    ? distanceOrder
                    : left.EntityId.CompareTo(right.EntityId);
            });

            int rendered = 0;
            float renderDelta = Math.Min(0.05f, Math.Max(0f, deltaTime));
            for (int i = 0; i < candidates.Count && rendered < MaxEntityShadows; i++)
            {
                Entity entity = candidates[i];
                if (entity == null || entity.Pos == null || entity.Pos.Dimension != 0) continue;

                bool isLocalPlayer = ReferenceEquals(entity, localPlayer);
                bool isPlayer = entity is EntityPlayer;
                if (!isLocalPlayer && !isPlayer && !entity.IsCreature) continue;
                // Do not require entity.IsRendered: that flag follows the main camera
                // frustum and used to make a nearby mob lose its shadow while off-screen.
                if (entity.Properties == null || entity.Properties.Client == null) continue;

                double dx = entity.Pos.X - localPlayer.Pos.X;
                double dz = entity.Pos.Z - localPlayer.Pos.Z;
                if (dx * dx + dz * dz > searchRadius * searchRadius) continue;

                EntityRenderer renderer = entity.Properties.Client.Renderer;
                if (renderer == null) continue;

                string renderPhase = "preparation shader activation";
                try
                {
                    // Native EntityShapeRenderer uses the chunk shadow shader for the
                    // preparation pass (held items/attachments) and the animated entity
                    // shader only for the skinned body mesh.
                    preparationProgram.Use();
                    renderPhase = "player preparation renderer";
                    // The local-player preparation pass also emits held items and
                    // camera-attached geometry. Keep it for renderer setup, but stop
                    // those non-batched pieces from writing into the depth map. The
                    // animated body pass below still writes the actual player pose.
                    if (isLocalPlayer) _api.Render.GLDepthMask(false);
                    renderer.DoRender3DOpaque(renderDelta, true);
                    _api.Render.GLDepthMask(true);
                    preparationProgram.Stop();

                    renderPhase = "animated body shader activation";
                    shadowProgram.Use();
                    renderPhase = "animated body renderer";
                    renderer.DoRender3DOpaqueBatched(renderDelta, true);
                    shadowProgram.Stop();
                    if (isLocalPlayer) localPlayerRendered = true;
                    rendered++;
                }
                catch (Exception exception)
                {
                    allCastersSucceeded = false;
                    try
                    {
                        _api.Render.GLDepthMask(true);
                        preparationProgram.Stop();
                        shadowProgram.Stop();
                    }
                    catch { }

                    long failureNow = _api.ElapsedMilliseconds;
                    if (_lastEntityRasterFailureMs == 0
                        || failureNow - _lastEntityRasterFailureMs >= 2500)
                    {
                        _api.Logger.Debug(
                            "[CARL Shadows] Could not rasterize entity {0} ({1}) during {2}: {3}",
                            entity.EntityId, entity.Code, renderPhase, exception.Message);
                        _lastEntityRasterFailureMs = failureNow;
                    }
                }
            }

            return rendered;
        }

        private bool DrawNativeShadowReceiver(EntityPlayer player, IRenderAPI render)
        {
            if (_silhouetteReceiverProgram == null || _silhouetteReceiverMesh == null
                || _silhouetteFramebuffer == null || !_nativeShadowMapValid)
            {
                if (_enableNativeDiagnostics)
                {
                    _nativeDiagReceiverSkips++;
                    _nativeDiagLastReceiverSkip = "shader=" + (_silhouetteReceiverProgram != null)
                        + ",mesh=" + (_silhouetteReceiverMesh != null)
                        + ",framebuffer=" + (_silhouetteFramebuffer != null)
                        + ",mapValid=" + _nativeShadowMapValid;
                }
                if (!_loggedNativeReceiverSkip)
                {
                    _api.Logger.Warning(
                        "[CARL Shadows] Native receiver skipped: shader={0}, mesh={1}, framebuffer={2}, mapValid={3}.",
                        _silhouetteReceiverProgram != null, _silhouetteReceiverMesh != null,
                        _silhouetteFramebuffer != null, _nativeShadowMapValid);
                    _loggedNativeReceiverSkip = true;
                }
                _nativeReceiverDrawFailed = true;
                return false;
            }

            IShaderProgram program = _silhouetteReceiverProgram;
            try
            {
                program.Use();
                program.UniformMatrix("projectionMatrix", render.CurrentProjectionMatrix);
                program.UniformMatrix("viewMatrix", render.CameraMatrixOriginf);

                float[] model = IdentityMatrix();
                model[12] = (float)(_meshOriginX - player.CameraPos.X);
                model[13] = (float)(_meshOriginY - player.CameraPos.Y);
                model[14] = (float)(_meshOriginZ - player.CameraPos.Z);
                program.UniformMatrix("modelMatrix", model);
                program.UniformMatrix("lightViewProjection", _lastLightViewProjection);
                program.Uniform("shadowOriginOffset",
                    (float)(player.CameraPos.X - _shadowMapOriginX),
                    (float)(player.CameraPos.Y - _shadowMapOriginY),
                    (float)(player.CameraPos.Z - _shadowMapOriginZ));
                program.Uniform("shadowOpacity", Math.Min(0.80f, _shadowOpacity * 1.35f));
                program.Uniform("voxelShadowOpacity", _shadowOpacity);
                program.Uniform("shadowTexelSize",
                    1f / ShadowMapResolution, 1f / ShadowMapResolution);
                // Use the depth comparison from the known-visible 0.6.10 receiver.
                float mapSunY = float.IsNaN(_shadowMapSunY) ? 0.5f : _shadowMapSunY;
                float depthBias = 0.00025f
                    + (1f - Math.Max(0f, Math.Min(1f, mapSunY))) * 0.00025f;
                program.Uniform("depthBias", depthBias);
                program.Uniform("nativeDebugView", _nativeDebugView ? 1 : 0);
                if (!_loggedNativeBiasProbe)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Native receiver baseline: uniform PCF 3x3, depth bias={0:F6}, receiver offset={1:F3}.",
                        depthBias, SilhouetteReceiverHeightOffset);
                    _loggedNativeBiasProbe = true;
                }
                program.BindTexture2D("shadowMap", _silhouetteFramebuffer.DepthTextureId, 0);
                if (_enableNativeDiagnostics)
                {
                    _nativeDiagLastSampledTextureId = _silhouetteFramebuffer.DepthTextureId;
                    double cameraDx = player.CameraPos.X - _shadowMapOriginX;
                    double cameraDy = player.CameraPos.Y - _shadowMapOriginY;
                    double cameraDz = player.CameraPos.Z - _shadowMapOriginZ;
                    _nativeDiagReceiverCameraOffset = Math.Sqrt(
                        cameraDx * cameraDx + cameraDy * cameraDy + cameraDz * cameraDz);
                }

                render.GLEnableDepthTest();
                render.GLDepthMask(false);
                render.GlToggleBlend(true, EnumBlendMode.Standard);
                render.RenderMesh(_silhouetteReceiverMesh);
                if (_enableNativeDiagnostics)
                {
                    _nativeDiagReceiverDraws++;
                    _nativeDiagLastReceiverSkip = "none";
                }
                if (!_loggedNativeReceiverDrawn)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Native receiver mesh submitted to the camera-relative world pass.");
                    _loggedNativeReceiverDrawn = true;
                }
                render.GlToggleBlend(false, EnumBlendMode.Standard);
                render.GLDepthMask(true);
                program.Stop();
                _nativeReceiverDrawFailed = false;
                return true;
            }
            catch (Exception exception)
            {
                if (_enableNativeDiagnostics)
                {
                    _nativeDiagReceiverFailures++;
                    _nativeDiagLastFailure = "receiver " + exception.GetType().Name + ": " + exception.Message;
                }
                if (exception.Message != null && exception.Message.IndexOf(
                    "disposed shader", StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    // This catch handles the error locally; without invalidating the
                    // stale program, OnRenderFrame never sees it and cannot rebuild it.
                    // Keep the last valid depth map and recreate the receiver next frame.
                    NotifyShaderReload();
                    _api.Logger.Warning(
                        "[CARL Shadows] Receiver shader was disposed; rebuilding it on the next render frame while preserving the last valid depth map.");
                }

                try
                {
                    render.GlToggleBlend(false, EnumBlendMode.Standard);
                    render.GLDepthMask(true);
                    program.Stop();
                }
                catch { }

                if (!_loggedNativeShadowFailure)
                {
                    _api.Logger.Warning(
                        "[CARL Shadows] Could not composite the native silhouette map onto terrain: {0}",
                        exception.Message);
                    _loggedNativeShadowFailure = true;
                }
                _nativeReceiverDrawFailed = true;
                return false;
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
                    float surfaceY = GetShadowReceiverSurfaceHeight(
                        blocks, worldX, worldZ, topBlockY);
                    float rainMapSurfaceY = Math.Max(1, topBlockY + 1);
                    float heightCorrection = Math.Abs(surfaceY - rainMapSurfaceY);
                    if (heightCorrection > 0.05f)
                    {
                        build.CorrectedSurfaceColumns++;
                        build.MaxSurfaceHeightCorrection = Math.Max(
                            build.MaxSurfaceHeightCorrection, heightCorrection);
                    }

                    build.SurfaceHeights[index] = surfaceY;
                    if (_useNativeSilhouetteShadows
                        && Math.Abs(x - GridSize / 2) <= BlockCasterRadius
                        && Math.Abs(z - GridSize / 2) <= BlockCasterRadius)
                    {
                        CollectBlockShadowCasters(build, blocks, worldX, topBlockY, worldZ);
                    }
                    build.RawShadowMask[index] = _useVoxelTerrainShadows
                        && IsPointOccluded(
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
            if (!_loggedVoxelMaskProbe)
            {
                int activeVoxelCells = 0;
                float maximumVoxelMask = 0f;
                for (int i = 0; i < build.RawShadowMask.Length; i++)
                {
                    float value = build.RawShadowMask[i];
                    if (value > 0.001f) activeVoxelCells++;
                    maximumVoxelMask = Math.Max(maximumVoxelMask, value);
                }
                _api.Logger.Notification(
                    "[CARL Shadows] Voxel receiver mask probe: enabled={0}, active cells={1}/{2}, max strength={3:F3}.",
                    _useVoxelTerrainShadows, activeVoxelCells,
                    build.RawShadowMask.Length, maximumVoxelMask);
                _loggedVoxelMaskProbe = true;
            }

            // Build the standalone voxel mesh whenever Voxel is enabled. It is
            // drawn only if the Native receiver cannot complete a draw, avoiding
            // duplicate overlays while guaranteeing an actual fallback path.
            MeshData meshData = _useVoxelTerrainShadows ? BuildTerrainMesh(build) : null;
            MeshData receiverData = _useNativeSilhouetteShadows
                ? BuildSilhouetteReceiverMesh(build) : null;
            MeshRef newMesh = null;
            MeshRef newReceiverMesh = null;
            try
            {
                if (meshData != null) newMesh = _api.Render.UploadMesh(meshData);
                if (receiverData != null) newReceiverMesh = _api.Render.UploadMesh(receiverData);
            }
            finally
            {
                meshData?.Dispose();
                receiverData?.Dispose();
            }
            double meshMilliseconds =
                (Stopwatch.GetTimestamp() - meshStart) * 1000.0 / Stopwatch.Frequency;
            double samplingMilliseconds =
                build.WorkTicks * 1000.0 / Stopwatch.Frequency;
            if (!_loggedSurfaceHeightProbe)
            {
                _api.Logger.Notification(
                    "[CARL Shadows] Solid receiver surface probe: corrected {0}/{1} columns from the rain map; maximum height correction {2:F2} blocks.",
                    build.CorrectedSurfaceColumns,
                    GridSize * GridSize,
                    build.MaxSurfaceHeightCorrection);
                _loggedSurfaceHeightProbe = true;
            }
            if (samplingMilliseconds >= 30.0 || meshMilliseconds >= 25.0)
            {
                _api.Logger.Warning(
                    "[CARL Shadows] Terrain update cost: sampling {0:F1} ms across {1} frames; mesh build/upload {2:F1} ms.",
                    samplingMilliseconds, build.FramesProcessed, meshMilliseconds);
            }

            MeshRef previousMesh = _terrainShadowMesh;
            MeshRef previousReceiverMesh = _silhouetteReceiverMesh;
            _terrainShadowMesh = newMesh;
            _silhouetteReceiverMesh = newReceiverMesh;
            if (!_loggedNativeReceiverMeshReady)
            {
                _api.Logger.Notification(
                    "[CARL Shadows] Native receiver mesh uploaded: available={0}, cells={1}, receiver height offset={2:F3}.",
                    _silhouetteReceiverMesh != null, GridSize * GridSize,
                    SilhouetteReceiverHeightOffset);
                _loggedNativeReceiverMeshReady = true;
            }
            build.BlockCasters.Sort((a, b) =>
            {
                double ax = a.X + 0.5 - (build.OriginX + GridRadius);
                double az = a.Z + 0.5 - (build.OriginZ + GridRadius);
                double bx = b.X + 0.5 - (build.OriginX + GridRadius);
                double bz = b.Z + 0.5 - (build.OriginZ + GridRadius);
                return (ax * ax + az * az).CompareTo(bx * bx + bz * bz);
            });
            if (build.BlockCasters.Count > MaxBlockShadowCasters)
            {
                build.BlockCasters.RemoveRange(
                    MaxBlockShadowCasters,
                    build.BlockCasters.Count - MaxBlockShadowCasters);
            }
            _blockShadowCasters.Clear();
            _blockShadowCasters.AddRange(build.BlockCasters);
            if (_useNativeSilhouetteShadows && !_loggedNativeBlockCasterCount
                && _blockShadowCasters.Count > 0)
            {
                _api.Logger.Notification(
                    "[CARL Shadows] Native block silhouette casters cached after terrain build: {0}.",
                    _blockShadowCasters.Count);
                _loggedNativeBlockCasterCount = true;
            }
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
            if (previousReceiverMesh != null) _api.Render.DeleteMesh(previousReceiverMesh);

            if (!_loggedSunVector)
            {
                _api.Logger.Notification(
                    "[CARL Shadows] Block-cell shadow grid ready; sun ({0:F3}, {1:F3}, {2:F3}).",
                    build.SunX, build.SunY, build.SunZ);
                _loggedSunVector = true;
            }
        }

        private MeshData BuildSilhouetteReceiverMesh(TerrainBuildState build)
        {
            int cellCount = GridSize * GridSize;
            MeshData data = new MeshData(cellCount * 4, cellCount * 6, false, true, true, false);
            data.mode = EnumDrawMode.Triangles;
            data.XyzStatic = true;
            data.UvStatic = true;
            data.RgbaStatic = true;
            data.IndicesStatic = true;

            float[] voxelMask = _useVoxelTerrainShadows
                ? SoftenShadowMask(build.RawShadowMask, build.SurfaceHeights)
                : null;
            byte[] color = new byte[] { 0, 3, 2, 255 };
            for (int z = 0; z < GridSize; z++)
            {
                for (int x = 0; x < GridSize; x++)
                {
                    int index = z * GridSize + x;
                    int vertexBase = index * 4;
                    float edgeDistance = Math.Min(
                        Math.Min(x, GridSize - 1 - x),
                        Math.Min(z, GridSize - 1 - z));
                    float edgeFade = SmoothStep(0f, 3f, edgeDistance);
                    color[0] = voxelMask == null ? (byte)0 : (byte)Math.Max(0, Math.Min(255,
                        (int)Math.Round(voxelMask[index] * 255f)));
                    color[3] = (byte)Math.Max(0, Math.Min(255,
                        (int)Math.Round(edgeFade * 255f)));

                    float x0 = x;
                    float z0 = z;
                    float y = build.SurfaceHeights[index] + SilhouetteReceiverHeightOffset - (float)build.OriginY;
                    data.AddVertex(x0, y, z0, 0f, 0f, color);
                    data.AddVertex(x0, y, z0 + 1f, 0f, 0f, color);
                    data.AddVertex(x0 + 1f, y, z0 + 1f, 0f, 0f, color);
                    data.AddVertex(x0 + 1f, y, z0, 0f, 0f, color);
                    data.AddIndices(
                        vertexBase, vertexBase + 1, vertexBase + 2,
                        vertexBase, vertexBase + 2, vertexBase + 3);
                }
            }

            return data;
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
                    float surfaceY = build.SurfaceHeights[cellIndex] + VoxelReceiverHeightOffset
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
            if (!_loggedVoxelEntityShadowReady)
            {
                _api.Logger.Notification(
                    "[CARL Shadows] Voxel entity shadow mesh uploaded: projected parts={0}.",
                    polygons.Count);
                _loggedVoxelEntityShadowReady = true;
            }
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

        private static float[] SoftenShadowMask(float[] source, float[] surfaceHeights)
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

                    float centerHeight = surfaceHeights[cellIndex];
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
                            if (Math.Abs(surfaceHeights[sampleIndex] - centerHeight) > 0.01f) continue;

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

        private static bool IsMeshSilhouetteBlock(Block block)
        {
            if (block == null || block.Id == 0) return false;
            if (block.BlockMaterial == EnumBlockMaterial.Leaves
                || block.BlockMaterial == EnumBlockMaterial.Plant) return true;

            switch (block.DrawType)
            {
                case EnumDrawType.JSON:
                case EnumDrawType.Cross:
                case EnumDrawType.Transparent:
                case EnumDrawType.CrossAndSnowlayer:
                case EnumDrawType.JSONAndWater:
                case EnumDrawType.JSONAndSnowLayer:
                case EnumDrawType.CrossAndSnowlayer_2:
                case EnumDrawType.CrossAndSnowlayer_3:
                case EnumDrawType.CrossAndSnowlayer_4:
                case EnumDrawType.SurfaceLayer:
                    return true;
                default:
                    return false;
            }
        }

        private void CollectBlockShadowCasters(
            TerrainBuildState build,
            IBlockAccessor blocks,
            int worldX,
            int topBlockY,
            int worldZ)
        {
            if (build.BlockCasters.Count >= MaxBlockShadowCasters * 3) return;

            int minY = Math.Max(1, topBlockY - 1);
            int maxY = Math.Min(255, topBlockY + 17);
            for (int y = minY; y <= maxY; y++)
            {
                Block block = blocks.GetBlock(worldX, y, worldZ);
                if (!IsMeshSilhouetteBlock(block)) continue;

                build.BlockCasters.Add(new BlockShadowCaster(block, worldX, y, worldZ));
                if (build.BlockCasters.Count >= MaxBlockShadowCasters * 3) return;
            }
        }

        private float GetShadowReceiverSurfaceHeight(
            IBlockAccessor blocks,
            int worldX,
            int worldZ,
            int rainMapY)
        {
            // RainHeightMap follows the highest block that blocks rain, which can
            // be foliage, a roof, or a decorative block with no actual top surface.
            // Search downward for the highest collision surface under the column.
            int startY = Math.Max(1, rainMapY);
            int minY = Math.Max(1, startY - MaxShadowSurfaceScanDepth);
            BlockPos position = new BlockPos(worldX, startY, worldZ);

            for (int y = startY; y >= minY; y--)
            {
                position.Y = y;
                Block block = blocks.GetMostSolidBlock(position);
                if (block == null || block.Id == 0) continue;

                Cuboidf[] collisionBoxes;
                try
                {
                    collisionBoxes = block.GetCollisionBoxes(blocks, position);
                }
                catch
                {
                    collisionBoxes = block.CollisionBoxes;
                }

                if (collisionBoxes == null || collisionBoxes.Length == 0) continue;

                float topY = 0f;
                for (int boxIndex = 0; boxIndex < collisionBoxes.Length; boxIndex++)
                {
                    Cuboidf box = collisionBoxes[boxIndex];
                    if (box == null) continue;

                    // A one-cell receiver quad is valid only when the collision
                    // surface actually crosses its center, avoiding floating quads
                    // over the empty half of fences and other partial blocks.
                    if (box.X1 > 0.5f || box.X2 < 0.5f
                        || box.Z1 > 0.5f || box.Z2 < 0.5f) continue;

                    topY = Math.Max(topY, box.Y2);
                }

                if (topY > 0.001f) return y + topY;
            }

            // WorldGenTerrainHeightMap is the stable last resort when the current
            // rain-map column contains no collidable block within the scan range.
            position.Y = startY;
            int terrainY = blocks.GetTerrainMapheightAt(position);
            if (terrainY >= 0 && terrainY < startY) return terrainY + 1f;

            return startY + 1f;
        }

        private bool IsPointOccluded(
            IBlockAccessor blocks,
            int worldX,
            float surfaceY,
            int worldZ,
            float sunX,
            float sunY,
            float sunZ)
        {
            // Traverse the exact voxel cells crossed by the sun ray. This avoids
            // fixed-step misses and cuts repeated GetBlock calls on mobile GPUs/CPUs.
            double startX = worldX + 0.5 + sunX * 0.08;
            double startY = surfaceY + 0.06 + sunY * 0.08;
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
                int receiverBlockY = (int)Math.Floor(surfaceY - 0.0001f);
                bool isReceiverBlock = cellX == worldX
                    && cellY == receiverBlockY
                    && cellZ == worldZ;
                if (!isReceiverBlock && block != null && block.Id != 0)
                {
                    double rayX = startX + sunX * travelled - cellX;
                    double rayY = startY + sunY * travelled - cellY;
                    double rayZ = startZ + sunZ * travelled - cellZ;
                    if (IsBlockVolumeOccludingRay(
                        blocks, block, cellX, cellY, cellZ, rayX, rayY, rayZ))
                    {
                        return true;
                    }
                }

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

        private bool IsBlockVolumeOccludingRay(
            IBlockAccessor blocks,
            Block block,
            int cellX,
            int cellY,
            int cellZ,
            double localX,
            double localY,
            double localZ)
        {
            // Cross-shaped plants have no useful collision volume. Test their two
            // diagonal planes instead of treating them as a fully occupied cube.
            switch (block.DrawType)
            {
                case EnumDrawType.Cross:
                case EnumDrawType.CrossAndSnowlayer:
                case EnumDrawType.CrossAndSnowlayer_2:
                case EnumDrawType.CrossAndSnowlayer_3:
                case EnumDrawType.CrossAndSnowlayer_4:
                    const double crossHalfThickness = 0.055;
                    return Math.Abs(localX - localZ) <= crossHalfThickness
                        || Math.Abs(localX + localZ - 1.0) <= crossHalfThickness;
            }

            bool isMeshCaster = IsMeshSilhouetteBlock(block);
            // Most terrain blocks are one full cube. Resolve that common case from
            // the cached shape without calling GetCollisionBoxes for every ray hit.
            Cuboidf[] collisionBoxes = block.CollisionBoxes;
            if (collisionBoxes != null && collisionBoxes.Length == 1)
            {
                Cuboidf onlyBox = collisionBoxes[0];
                if (onlyBox != null
                    && onlyBox.X1 <= 0.0005f && onlyBox.Y1 <= 0.0005f && onlyBox.Z1 <= 0.0005f
                    && onlyBox.X2 >= 0.9995f && onlyBox.Y2 >= 0.9995f && onlyBox.Z2 >= 0.9995f)
                {
                    return true;
                }
            }

            // A normal solid block with no explicit collision array keeps the
            // original full-cell DDA behavior. Special models still get a query.
            if ((collisionBoxes == null || collisionBoxes.Length == 0) && !isMeshCaster)
                return true;

            // Use collision volumes for JSON blocks, fences, slabs and other partial
            // shapes. Only non-full cached shapes pay for the contextual lookup.
            BlockPos position = new BlockPos(cellX, cellY, cellZ);
            try
            {
                Cuboidf[] contextualBoxes = block.GetCollisionBoxes(blocks, position);
                if (contextualBoxes != null && contextualBoxes.Length > 0)
                    collisionBoxes = contextualBoxes;
            }
            catch
            {
                // Keep the cached CollisionBoxes array when contextual lookup is unavailable.
            }

            if (collisionBoxes != null && collisionBoxes.Length > 0)
            {
                const double epsilon = 0.0005;
                for (int i = 0; i < collisionBoxes.Length; i++)
                {
                    Cuboidf box = collisionBoxes[i];
                    if (box == null) continue;
                    if (localX >= box.X1 - epsilon && localX <= box.X2 + epsilon
                        && localY >= box.Y1 - epsilon && localY <= box.Y2 + epsilon
                        && localZ >= box.Z1 - epsilon && localZ <= box.Z2 + epsilon)
                    {
                        return true;
                    }
                }

                return false;
            }

            // Some foliage and JSON meshes intentionally have no collision boxes.
            // Keep them as conservative voxel casters rather than silently omitting them.
            return true;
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
            if (_terrainShadowMesh != null)
            {
                _api.Render.DeleteMesh(_terrainShadowMesh);
                _terrainShadowMesh = null;
            }

            DeleteSilhouetteReceiverMesh();
        }

        private void DeleteSilhouetteReceiverMesh()
        {
            if (_silhouetteReceiverMesh == null) return;
            _api.Render.DeleteMesh(_silhouetteReceiverMesh);
            _silhouetteReceiverMesh = null;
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
            _blockShadowCasters.Clear();
            foreach (KeyValuePair<int, MultiTextureMeshRef> entry in _blockShadowMeshes)
            {
                try { entry.Value?.Dispose(); } catch { }
            }
            _blockShadowMeshes.Clear();
            try { _silhouetteReceiverProgram?.Dispose(); } catch { }
            _silhouetteReceiverProgram = null;
            try
            {
                if (_silhouetteFramebuffer != null)
                    _api.Render.DestroyFrameBuffer(_silhouetteFramebuffer);
            }
            catch { }
            try
            {
                if (_silhouetteFramebufferBuild != null)
                    _api.Render.DestroyFrameBuffer(_silhouetteFramebufferBuild);
            }
            catch { }
            _silhouetteFramebuffer = null;
            _silhouetteFramebufferBuild = null;
            try { _program?.Dispose(); } catch { }
            _program = null;
        }
    }
}
