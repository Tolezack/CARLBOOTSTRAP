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
        public float ShadowOpacity = 0.40f;
        public bool UseNativeSilhouetteShadows = true;
        public bool UseVoxelTerrainShadows = true;
        // Keep the local player's Native silhouette enabled by default.
        // Disable it in the settings GUI to isolate player-pose capture flicker.
        public bool IncludeLocalPlayerShadow = true;
        public bool EnableInGameGui = true;
        public int NativeShadowRefreshMs = 100;
        public bool SyncNativeShadowToCamera = false;
        public int TerrainRefreshMs = 500;
        // Attempts to restore the game's vanilla sky only while Vintage Story's own shadow maps are enabled.
        public bool RestoreSkyForEngineShadows = false;
        // 0 = disabled, 1 = classic procedural cloud sheet, 2 = volumetric ray march.
        // Classic mode is the default because it is cheaper on mobile GPUs.
        public int CloudRenderingMode = 1;
    }

    public sealed class CarlShadowsModSystem : ModSystem
    {
        private const string ConfigFileName = "carlshadows.json";
        private const string SettingsHotkeyCode = "carlshadows-settings";
        private const string CameraTestHotkeyCode = "carlshadows-camera-test";
        private ICoreClientAPI _api;
        private CarlShadowsRenderer _renderer;
        private CarlCloudRenderer _cloudRenderer;
        private bool _cloudRendererRegistered;
        private CarlShadowsConfig _config;
        private CarlShadowsSettingsDialog _settingsDialog;
        private CarlShadowsTouchLauncher _touchLauncher;
        private CarlShadowsNativeSkyRecoveryRenderer _skyRecoveryRenderer;
        private bool _skyRecoveryRendererRegistered;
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
                NormalizeConfig(config);

                if (configLoadedSafely)
                {
                    try
                    {
                        api.StoreModConfig(config, ConfigFileName);
                    }
                    catch (Exception saveError)
                    {
                        api.Logger.Warning(
                            "[CARL Shadows] Could not persist settings to {0}: {1}",
                            ConfigFileName, saveError.Message);
                    }
                }

                if (!config.Enabled)
                {
                    api.Logger.Notification("[CARL Shadows] Disabled by carlshadows.json.");
                    return;
                }

                _renderer = new CarlShadowsRenderer(
                    api,
                    config.ShadowOpacity,
                    config.UseNativeSilhouetteShadows,
                    config.UseVoxelTerrainShadows,
                    config.NativeShadowRefreshMs,
                    config.SyncNativeShadowToCamera,
                    config.TerrainRefreshMs,
                    config.IncludeLocalPlayerShadow);

                api.Event.ReloadShader += OnReloadShader;
                api.Event.RegisterRenderer(_renderer, EnumRenderStage.Opaque, "CARL Shadows");
                ApplySkyRecoverySetting(config.RestoreSkyForEngineShadows);

                // Independent fallback: native cloud passes stay untouched.
                // Opaque 0.32 is after sky/sun and before opaque terrain.
                try
                {
                    _cloudRenderer = new CarlCloudRenderer(api, config.CloudRenderingMode);
                    api.Event.RegisterRenderer(
                        _cloudRenderer, EnumRenderStage.Opaque, "CARL Shadows - procedural clouds");
                    _cloudRendererRegistered = true;
                    api.Logger.Notification(
                        "[CARL Shadows][CLOUDS] Procedural fallback registered at Opaque order 0.32; mode={0}.",
                        CarlCloudRenderer.GetModeName(config.CloudRenderingMode));
                }
                catch (Exception cloudError)
                {
                    try { _cloudRenderer?.Dispose(); } catch { }
                    _cloudRenderer = null;
                    _cloudRendererRegistered = false;
                    api.Logger.Warning(
                        "[CARL Shadows][CLOUDS] Procedural fallback could not be registered; native cloud passes remain untouched: {0}",
                        cloudError.Message);
                }

                if (config.EnableInGameGui)
                {
                    // Keep the startup path light. The full Cairo control tree is
                    // composed only when the player opens the settings dialog.
                    _touchLauncher = new CarlShadowsTouchLauncher(api, OpenSettingsDialog);
                    api.Gui.RegisterDialog(_touchLauncher);
                    _touchLauncher.TryOpen();

                    api.Input.RegisterHotKey(
                        SettingsHotkeyCode,
                        "CARL Shadows - abrir configurador",
                        GlKeys.F7,
                        HotkeyType.GUIOrOtherControls);
                    api.Input.SetHotKeyHandler(SettingsHotkeyCode, OnSettingsHotkey);
                    api.Logger.Notification(
                        "[CARL Shadows] Settings GUI ready: tap SOMBRAS or press F7.");
                }

                // F6 freezes the current Native depth map and receiver mesh while
                // leaving the live camera transform active. This isolates capture
                // updates from camera-space compositing without opening the GUI.
                api.Input.RegisterHotKey(
                    CameraTestHotkeyCode,
                    "CARL Shadows - teste de câmera (congelar mapa)",
                    GlKeys.F6,
                    HotkeyType.GUIOrOtherControls);
                api.Input.SetHotKeyHandler(CameraTestHotkeyCode, OnCameraTestHotkey);

                api.Logger.Notification(
                    "[CARL Shadows] Layer isolation: native silhouettes={0}, voxel terrain fallback={1}.",
                    config.UseNativeSilhouetteShadows, config.UseVoxelTerrainShadows);
                api.Logger.Notification(
                    "[CARL Shadows] Hybrid shadows active; opacity {0:F2}, Native refresh {1} ms (configurable 16-500 ms), terrain refresh {2} ms.",
                    config.ShadowOpacity, config.NativeShadowRefreshMs, config.TerrainRefreshMs);
            }
            catch (Exception exception)
            {
                api.Event.ReloadShader -= OnReloadShader;
                UnregisterSkyRecoveryRenderer();
                if (_cloudRenderer != null && _cloudRendererRegistered)
                {
                    try { api.Event.UnregisterRenderer(_cloudRenderer, EnumRenderStage.Opaque); } catch { }
                }
                _cloudRendererRegistered = false;
                try { _cloudRenderer?.Dispose(); } catch { }
                _cloudRenderer = null;
                api.Logger.Error("[CARL Shadows] Renderer could not be initialized: {0}", exception);
                _renderer?.Dispose();
                _renderer = null;
            }
        }

        private static void NormalizeConfig(CarlShadowsConfig config)
        {
            if (config == null) return;
            if (float.IsNaN(config.ShadowOpacity) || float.IsInfinity(config.ShadowOpacity))
                config.ShadowOpacity = 0.40f;
            config.ShadowOpacity = Math.Max(0.05f, Math.Min(0.80f, config.ShadowOpacity));
            config.NativeShadowRefreshMs = Math.Max(16, Math.Min(500, config.NativeShadowRefreshMs));
            config.TerrainRefreshMs = Math.Max(250, Math.Min(5000, config.TerrainRefreshMs));
            config.CloudRenderingMode = Math.Max(0, Math.Min(2, config.CloudRenderingMode));
        }

        private void OpenSettingsDialog()
        {
            if (_api == null || _config == null) return;

            try
            {
                if (_settingsDialog == null)
                {
                    CarlShadowsSettingsDialog dialog = new CarlShadowsSettingsDialog(
                        _api, _config, OnSettingsChanged, _configWritable);
                    _api.Gui.RegisterDialog(dialog);
                    _settingsDialog = dialog;
                    _api.Logger.Notification(
                        "[CARL Shadows] Lightweight settings dialog composed on demand.");
                }

                _api.Logger.Notification("[CARL Shadows] Opening settings dialog.");
                _settingsDialog.TryOpen();
                _api.Logger.Notification("[CARL Shadows] Settings dialog opened.");
            }
            catch (Exception exception)
            {
                _api.Logger.Error(
                    "[CARL Shadows] Could not open the settings dialog safely: {0}",
                    exception);
                try { _settingsDialog?.TryClose(); } catch { }
                try { _settingsDialog?.Dispose(); } catch { }
                _settingsDialog = null;
            }
        }

        private bool OnSettingsHotkey(KeyCombination keyCombination)
        {
            if (_settingsDialog != null && _settingsDialog.IsOpened())
                _settingsDialog.TryClose();
            else
                OpenSettingsDialog();
            return true;
        }

        private bool OnCameraTestHotkey(KeyCombination keyCombination)
        {
            int mode;
            if (_renderer == null || !_renderer.AdvanceCameraDiagnosticMode(out mode))
            {
                _api?.Logger.Warning(
                    "[CARL Shadows][CAMERA TEST] Native map/receiver is not ready. Wait until the shadow appears, then press F6.");
                return true;
            }

            switch (mode)
            {
                case 1:
                    _api?.Logger.Notification(
                        "[CARL Shadows][CAMERA TEST] MODE 1/3: Native depth-map capture FROZEN; terrain receiver mesh LIVE.");
                    break;
                case 2:
                    _api?.Logger.Notification(
                        "[CARL Shadows][CAMERA TEST] MODE 2/3: Native depth-map capture LIVE; terrain receiver mesh FROZEN.");
                    break;
                case 3:
                    _api?.Logger.Notification(
                        "[CARL Shadows][CAMERA TEST] MODE 3/3: depth map and receiver mesh BOTH FROZEN.");
                    break;
                default:
                    _api?.Logger.Notification(
                        "[CARL Shadows][CAMERA TEST] MODE 0/3: LIVE; capture and receiver updates resumed.");
                    break;
            }
            return true;
        }

        private void ApplySkyRecoverySetting(bool enabled)
        {
            if (_api == null) return;

            if (enabled)
            {
                if (_skyRecoveryRenderer == null)
                    _skyRecoveryRenderer = new CarlShadowsNativeSkyRecoveryRenderer(_api);

                if (!_skyRecoveryRendererRegistered)
                {
                    // The vanilla sky renderer draws at Opaque order 0.1. Run
                    // after the engine's shadow stages but immediately before it.
                    _api.Event.RegisterRenderer(
                        _skyRecoveryRenderer, EnumRenderStage.Opaque, "CARL Shadows - native sky recovery");
                    _skyRecoveryRendererRegistered = true;
                    _api.Logger.Notification(
                        "[CARL Shadows][SKY RECOVERY] Armed; waiting for Vintage Story native shadows (shadowMapQuality > 0).");
                }
            }
            else
            {
                UnregisterSkyRecoveryRenderer();
            }
        }

        private void UnregisterSkyRecoveryRenderer()
        {
            if (_api != null && _skyRecoveryRenderer != null && _skyRecoveryRendererRegistered)
            {
                try
                {
                    _api.Event.UnregisterRenderer(_skyRecoveryRenderer, EnumRenderStage.Opaque);
                }
                catch { }
            }

            _skyRecoveryRendererRegistered = false;
        }

        private bool OnSettingsChanged(CarlShadowsConfig config, bool saveToDisk)
        {
            if (config == null) return false;
            NormalizeConfig(config);
            _config = config;
            if (_renderer != null) _renderer.ApplyRuntimeSettings(config);
            if (_cloudRenderer != null) _cloudRenderer.ApplyMode(config.CloudRenderingMode);
            ApplySkyRecoverySetting(config.RestoreSkyForEngineShadows);
            if (!saveToDisk) return true;

            if (!_configWritable)
            {
                _api?.Logger.Warning(
                    "[CARL Shadows] Settings changed for this session, but the original config could not be parsed; refusing to overwrite it.");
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
            if (_api == null || (_renderer == null && _cloudRenderer == null)) return true;

            try
            {
                _api.Event.RegisterCallback(_ =>
                {
                    if (_renderer != null) _renderer.NotifyShaderReload();
                    if (_cloudRenderer != null) _cloudRenderer.NotifyShaderReload();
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
                UnregisterSkyRecoveryRenderer();
                if (_cloudRenderer != null && _cloudRendererRegistered)
                {
                    try { _api.Event.UnregisterRenderer(_cloudRenderer, EnumRenderStage.Opaque); } catch { }
                }
                _cloudRendererRegistered = false;
                try { _api.Input.SetHotKeyHandler(SettingsHotkeyCode, null); } catch { }
                try { _api.Input.SetHotKeyHandler(CameraTestHotkeyCode, null); } catch { }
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
            try { _cloudRenderer?.Dispose(); } catch { }
            _cloudRenderer = null;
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
            ElementBounds dialogBounds = ElementBounds.Fixed(0, 0, 620, 700)
                .WithAlignment(EnumDialogArea.CenterMiddle);
            ElementBounds backgroundBounds = ElementBounds.Fill.WithFixedPadding(8);

            SingleComposer = capi.Gui.CreateCompo("carlshadows-settings", dialogBounds)
                // The plain background avoids the extra shaded/Cairo path on Android.
                .AddDialogBG(backgroundBounds, true, 0.94f)
                .AddStaticText(
                    "CARL Shadows - configurações",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 4, 500, 30))
                .AddButton(
                    "FECHAR",
                    OnCloseSettings,
                    ElementBounds.Fixed(528, 4, 74, 30),
                    EnumButtonStyle.Normal,
                    "closeSettings")

                .AddStaticText(
                    "CAMADAS DE SOMBRA",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 42, 300, 24))
                .AddSwitch(
                    OnNativeChanged,
                    ElementBounds.Fixed(18, 70, 42, 28),
                    "nativeEnabled")
                .AddStaticText(
                    "Native Silhouette — contorno real de jogadores, mobs e blocos",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(70, 72, 520, 24))
                .AddSwitch(
                    OnVoxelChanged,
                    ElementBounds.Fixed(18, 106, 42, 28),
                    "voxelEnabled")
                .AddStaticText(
                    "Fallback DDA / terreno — sombras de blocos sólidos",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(70, 108, 520, 24))
                .AddSwitch(
                    OnLocalPlayerShadowChanged,
                    ElementBounds.Fixed(18, 142, 42, 28),
                    "localPlayerShadow")
                .AddStaticText(
                    "Incluir a minha sombra no Native (desative para testar o flicker)",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(70, 144, 520, 24))

                .AddSwitch(
                    OnSkyRecoveryChanged,
                    ElementBounds.Fixed(18, 176, 42, 28),
                    "restoreSky")
                .AddStaticText(
                    "Tentar recuperar o céu com as sombras nativas do Vintage Story",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(70, 178, 520, 24))

                .AddStaticText(
                    "NUVENS ALTERNATIVAS DO CARL",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 218, 350, 24))
                .AddButton(
                    "ALTERAR MODO",
                    OnCloudModeChanged,
                    ElementBounds.Fixed(18, 246, 155, 30),
                    EnumButtonStyle.Normal,
                    "cloudMode")
                .AddDynamicText(
                    GetCloudModeText(_config.CloudRenderingMode),
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(186, 246, 390, 30),
                    "cloudModeValue")

                .AddStaticText(
                    "OPACIDADE DAS SOMBRAS",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 288, 300, 24))
                .AddSlider(
                    OnOpacityChanged,
                    ElementBounds.Fixed(18, 318, 450, 26),
                    "opacity")
                .AddDynamicText(
                    ((int)Math.Round(_config.ShadowOpacity * 100f)) + "%",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(478, 318, 110, 26),
                    "opacityValue")

                .AddStaticText(
                    "ATUALIZAÇÃO DO MAPA NATIVO",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 358, 350, 24))
                .AddSlider(
                    OnNativeRefreshChanged,
                    ElementBounds.Fixed(18, 388, 450, 26),
                    "nativeRefresh")
                .AddDynamicText(
                    _config.NativeShadowRefreshMs + " ms",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(478, 388, 110, 26),
                    "nativeRefreshValue")
                .AddSwitch(
                    OnSyncNativeChanged,
                    ElementBounds.Fixed(18, 424, 42, 28),
                    "syncNative")
                .AddStaticText(
                    "Atualizar após 4 blocos de deslocamento (mínimo 16 ms)",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(70, 426, 520, 24))
                .AddDynamicText(
                    "Normal: atualiza pelo intervalo escolhido. A origem da câmera é compensada no shader receptor.",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 458, 570, 38),
                    "nativeSyncInfo")

                .AddStaticText(
                    "ATUALIZAÇÃO DO TERRENO / DDA",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 506, 360, 24))
                .AddSlider(
                    OnTerrainRefreshChanged,
                    ElementBounds.Fixed(18, 536, 450, 26),
                    "terrainRefresh")
                .AddDynamicText(
                    _config.TerrainRefreshMs + " ms",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(478, 536, 110, 26),
                    "terrainRefreshValue")

                .AddButton(
                    "RESTAURAR PADRÕES",
                    OnResetDefaults,
                    ElementBounds.Fixed(18, 586, 175, 34),
                    EnumButtonStyle.Normal,
                    "resetDefaults")
                .AddButton(
                    "SALVAR CONFIGURAÇÕES",
                    OnSaveSettings,
                    ElementBounds.Fixed(204, 586, 195, 34),
                    EnumButtonStyle.Normal,
                    "saveSettings")
                .AddDynamicText(
                    _canPersist
                        ? "Alterações aplicadas em tempo real. Salve para manter após reiniciar."
                        : "O arquivo anterior não pôde ser lido; as alterações funcionam nesta sessão, mas não serão gravadas.",
                    CairoFont.WhiteDetailText(),
                    ElementBounds.Fixed(18, 628, 570, 48),
                    "saveStatus")
                .Compose();

            SingleComposer.GetSwitch("nativeEnabled").SetValue(_config.UseNativeSilhouetteShadows);
            SingleComposer.GetSwitch("voxelEnabled").SetValue(_config.UseVoxelTerrainShadows);
            SingleComposer.GetSwitch("localPlayerShadow").SetValue(_config.IncludeLocalPlayerShadow);
            SingleComposer.GetSwitch("restoreSky").SetValue(_config.RestoreSkyForEngineShadows);
            SingleComposer.GetSlider("opacity").SetValues(
                Clamp((int)Math.Round(_config.ShadowOpacity * 100f), 5, 80), 5, 80, 1, "%");
            SingleComposer.GetSlider("nativeRefresh").SetValues(
                Clamp(_config.NativeShadowRefreshMs, 16, 500), 16, 500, 1, "ms");
            SingleComposer.GetDynamicText("nativeSyncInfo").SetNewText(
                GetNativeRefreshInfoText());
            SingleComposer.GetSlider("terrainRefresh").SetValues(
                Clamp(_config.TerrainRefreshMs, 250, 5000), 250, 5000, 100, "ms");
            SingleComposer.GetSlider("nativeRefresh").Enabled = true;
            SingleComposer.GetSwitch("syncNative").SetValue(_config.SyncNativeShadowToCamera);
        }

        private static string GetCloudModeText(int mode)
        {
            switch (mode)
            {
                case 1: return "CLÁSSICAS — camada procedural 2D, mais leve";
                case 2: return "VOLUMÉTRICAS — ray march 3D simplificado";
                default: return "DESATIVADAS — usar somente as nuvens do jogo/mods";
            }
        }

        private bool OnCloudModeChanged()
        {
            _config.CloudRenderingMode = (_config.CloudRenderingMode + 1) % 3;
            SingleComposer.GetDynamicText("cloudModeValue").SetNewText(
                GetCloudModeText(_config.CloudRenderingMode));
            MarkChanged();
            return true;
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
                    ? "Alterações aplicadas imediatamente. Salve para manter após reiniciar."
                    : "Alterações aplicadas nesta sessão; o arquivo inválido original foi preservado.");
        }

        private bool OnCloseSettings()
        {
            TryClose();
            return true;
        }

        private void OnNativeChanged(bool enabled)
        {
            _config.UseNativeSilhouetteShadows = enabled;
            MarkChanged();
        }

        private void OnVoxelChanged(bool enabled)
        {
            _config.UseVoxelTerrainShadows = enabled;
            MarkChanged();
        }

        private void OnLocalPlayerShadowChanged(bool enabled)
        {
            _config.IncludeLocalPlayerShadow = enabled;
            MarkChanged();
        }

        private void OnSkyRecoveryChanged(bool enabled)
        {
            _config.RestoreSkyForEngineShadows = enabled;
            MarkChanged();
        }

        private bool OnOpacityChanged(int value)
        {
            _config.ShadowOpacity = Clamp(value, 5, 80) / 100f;
            SingleComposer.GetDynamicText("opacityValue").SetNewText(
                Clamp(value, 5, 80) + "%");
            MarkChanged();
            return true;
        }

        private bool OnNativeRefreshChanged(int value)
        {
            _config.NativeShadowRefreshMs = Clamp(value, 16, 500);
            SingleComposer.GetDynamicText("nativeRefreshValue").SetNewText(
                _config.NativeShadowRefreshMs + " ms");
            SingleComposer.GetDynamicText("nativeSyncInfo").SetNewText(
                GetNativeRefreshInfoText());
            MarkChanged();
            return true;
        }

        private string GetNativeRefreshInfoText()
        {
            return _config.SyncNativeShadowToCamera
                ? "ATIVO: recaptura após 4 blocos; intervalo mínimo configurado: "
                    + _config.NativeShadowRefreshMs + " ms."
                : "Intervalo: " + _config.NativeShadowRefreshMs
                    + " ms. Em 16 ms pode chegar a 62,5 capturas/s e reduzir o FPS.";
        }

        private void OnSyncNativeChanged(bool enabled)
        {
            _config.SyncNativeShadowToCamera = enabled;
            SingleComposer.GetSlider("nativeRefresh").Enabled = true;
            SingleComposer.GetDynamicText("nativeSyncInfo").SetNewText(
                GetNativeRefreshInfoText());
            MarkChanged();
        }

        private bool OnTerrainRefreshChanged(int value)
        {
            _config.TerrainRefreshMs = Clamp(value, 250, 5000);
            SingleComposer.GetDynamicText("terrainRefreshValue").SetNewText(
                _config.TerrainRefreshMs + " ms");
            MarkChanged();
            return true;
        }

        private bool OnSaveSettings()
        {
            if (!_canPersist)
            {
                SingleComposer.GetDynamicText("saveStatus").SetNewText(
                    "Não foi salvo: o arquivo anterior estava inválido e foi preservado.");
                return true;
            }

            bool saved = _onChanged != null && _onChanged(_config, true);
            SingleComposer.GetDynamicText("saveStatus").SetNewText(
                saved
                    ? "Configurações salvas em Mods/CarlShadows/carlshadows.json."
                    : "Falha ao salvar. Os ajustes continuam ativos nesta sessão; veja o log.");
            return true;
        }

        private bool OnResetDefaults()
        {
            _config.Enabled = true;
            _config.ShadowOpacity = 0.40f;
            _config.UseNativeSilhouetteShadows = true;
            _config.UseVoxelTerrainShadows = true;
            _config.IncludeLocalPlayerShadow = true;
            _config.EnableInGameGui = true;
            _config.NativeShadowRefreshMs = 100;
            _config.SyncNativeShadowToCamera = false;
            _config.TerrainRefreshMs = 500;
            _config.RestoreSkyForEngineShadows = false;
            _config.CloudRenderingMode = 1;

            if (_onChanged != null) _onChanged(_config, false);
            ClearComposers();
            SetupDialog();
            SingleComposer.GetDynamicText("saveStatus").SetNewText(
                "Padrões restaurados e aplicados. Salve para manter após reiniciar.");
            return true;
        }
    }

    /// <summary>
    /// Repairs only the render target/state expected by the vanilla sky renderer.
    /// It is registered ahead of the game's Opaque sky pass and is gated by the
    /// Vintage Story shadowMapQuality setting, not CARL's own Native option.
    /// </summary>
    internal sealed class CarlShadowsNativeSkyRecoveryRenderer : IRenderer
    {
        private readonly ICoreClientAPI _api;
        private bool _loggedRecovery;
        private bool _loggedFailure;
        private int _lastShadowQuality = int.MinValue;

        public double RenderOrder => 0.05;
        public int RenderRange => 9999;

        public CarlShadowsNativeSkyRecoveryRenderer(ICoreClientAPI api)
        {
            _api = api ?? throw new ArgumentNullException(nameof(api));
        }

        public void OnRenderFrame(float deltaTime, EnumRenderStage stage)
        {
            if (stage != EnumRenderStage.Opaque || _api == null) return;

            int shadowQuality;
            try
            {
                // This is the game's setting for its own ShadowmapFar/Near stages.
                // CARL's UseNativeSilhouetteShadows does not participate here.
                shadowQuality = _api.Settings.Int.Get("shadowMapQuality", 0);
            }
            catch (Exception exception)
            {
                if (!_loggedFailure)
                {
                    _api.Logger.Warning(
                        "[CARL Shadows][SKY RECOVERY] Could not read Vintage Story shadowMapQuality: {0}",
                        exception.Message);
                    _loggedFailure = true;
                }
                return;
            }

            if (shadowQuality <= 0)
            {
                _lastShadowQuality = 0;
                _loggedRecovery = false;
                _loggedFailure = false;
                return;
            }

            try
            {
                IRenderAPI render = _api.Render;
                FrameBufferRef primary = GetPrimaryFramebuffer(render);
                if (primary == null || primary.Disposed || primary.Width <= 0 || primary.Height <= 0)
                {
                    if (!_loggedFailure)
                    {
                        _api.Logger.Warning(
                            "[CARL Shadows][SKY RECOVERY] Vintage Story shadows are enabled, but the primary framebuffer is unavailable.");
                        _loggedFailure = true;
                    }
                    return;
                }

                bool restoredPrimary = !object.ReferenceEquals(render.CurrentFrameBuffer, primary);
                if (restoredPrimary)
                    render.CurrentFrameBuffer = primary;

                // Allow the vanilla skybox to cover the complete game framebuffer.
                // Keep depth writes off while the sky draws; do not clear or sample
                // any framebuffer, and leave the vanilla sky shader in control.
                render.GlViewport(0, 0, primary.Width, primary.Height);
                render.GlScissorFlag(false);
                render.GlColorMask(true, true, true, true);
                render.GLDepthMask(false);
                render.GlDisableStencilTest();

                if (!_loggedRecovery || _lastShadowQuality != shadowQuality)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows][SKY RECOVERY] Vintage Story native shadows detected (shadowMapQuality={0}); primary framebuffer and pre-sky render state restored. primaryTargetChanged={1}.",
                        shadowQuality,
                        restoredPrimary);
                }

                _loggedRecovery = true;
                _loggedFailure = false;
                _lastShadowQuality = shadowQuality;
            }
            catch (Exception exception)
            {
                if (!_loggedFailure)
                {
                    _api.Logger.Warning(
                        "[CARL Shadows][SKY RECOVERY] Could not restore the vanilla sky render state safely: {0}",
                        exception.Message);
                    _loggedFailure = true;
                }
            }
        }

        // IRenderer inherits IDisposable. This helper owns no GL resources;
        // the registration owner only needs a safe, explicit no-op disposal.
        public void Dispose()
        {
            _loggedRecovery = false;
            _loggedFailure = false;
            _lastShadowQuality = int.MinValue;
        }

        private static FrameBufferRef GetPrimaryFramebuffer(IRenderAPI render)
        {
            if (render == null) return null;

            try
            {
                // Resolve FrameBuffers through reflection to avoid the Android
                // dynamic compiler's System.Collections/List<FrameBufferRef> issue.
                PropertyInfo buffersProperty = render.GetType().GetProperty(
                    "FrameBuffers", BindingFlags.Instance | BindingFlags.Public);
                object collection = buffersProperty == null
                    ? null : buffersProperty.GetValue(render, null);
                if (collection == null) return null;

                PropertyInfo itemProperty = collection.GetType().GetProperty(
                    "Item", new Type[] { typeof(int) });
                object primary = itemProperty == null
                    ? null : itemProperty.GetValue(
                        collection, new object[] { (int)EnumFrameBuffer.Primary });
                return primary as FrameBufferRef;
            }
            catch
            {
                return null;
            }
        }
    }

    /// <summary>
    /// Procedural cloud fallback independent from Vintage Story's native cloud
    /// passes. Draws after sky/sun/moon and before opaque terrain so world geometry
    /// stays in front. Mode 1 is a classic 2D sheet; mode 2 is a lightweight 3D march.
    /// </summary>
    internal sealed class CarlCloudRenderer : IRenderer
    {
        private const string VertexShaderSource = @"#version 330 core
layout(location = 0) in vec3 vertexPosition;
out vec2 ndc;
void main()
{
    ndc = vertexPosition.xy;
    gl_Position = vec4(vertexPosition.xy, 0.0, 1.0);
}";

        private const string FragmentShaderSource = @"#version 330 core
in vec2 ndc;
uniform mat4 inverseProjectionMatrix;
uniform mat4 inverseViewMatrix;
uniform vec3 cameraPosition;
uniform vec3 sunDirection;
uniform float elapsedTime;
uniform float cloudHeight;
uniform float cloudOpacity;
uniform int cloudMode;
out vec4 fragColor;

float hash21(vec2 p)
{
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float hash31(vec3 p)
{
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

float noise2(vec2 p)
{
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float noise3(vec3 p)
{
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float n000 = hash31(i + vec3(0.0, 0.0, 0.0));
    float n100 = hash31(i + vec3(1.0, 0.0, 0.0));
    float n010 = hash31(i + vec3(0.0, 1.0, 0.0));
    float n110 = hash31(i + vec3(1.0, 1.0, 0.0));
    float n001 = hash31(i + vec3(0.0, 0.0, 1.0));
    float n101 = hash31(i + vec3(1.0, 0.0, 1.0));
    float n011 = hash31(i + vec3(0.0, 1.0, 1.0));
    float n111 = hash31(i + vec3(1.0, 1.0, 1.0));
    float low = mix(mix(n000, n100, f.x), mix(n010, n110, f.x), f.y);
    float high = mix(mix(n001, n101, f.x), mix(n011, n111, f.x), f.y);
    return mix(low, high, f.z);
}

float fbm2(vec2 p)
{
    float value = 0.0;
    float amplitude = 0.55;
    for (int i = 0; i < 4; i++)
    {
        value += noise2(p) * amplitude;
        p = p * 2.03 + vec2(13.1, 7.7);
        amplitude *= 0.5;
    }
    return value / 0.9375;
}

vec3 getWorldRay()
{
    vec4 viewPoint = inverseProjectionMatrix * vec4(ndc, 1.0, 1.0);
    vec3 viewDirection = normalize(viewPoint.xyz / max(abs(viewPoint.w), 0.00001));
    return normalize((inverseViewMatrix * vec4(viewDirection, 0.0)).xyz);
}

vec3 cloudColor()
{
    float daylight = clamp(0.28 + max(sunDirection.y, 0.0) * 0.78, 0.16, 1.0);
    return mix(vec3(0.16, 0.19, 0.25), vec3(0.94, 0.95, 0.97), daylight);
}

void renderClassicClouds(vec3 ray)
{
    if (abs(ray.y) < 0.0001) discard;
    float distanceToLayer = (cloudHeight - cameraPosition.y) / ray.y;
    if (distanceToLayer <= 0.0 || distanceToLayer > 5200.0) discard;
    vec3 worldPosition = cameraPosition + ray * distanceToLayer;
    vec2 wind = vec2(elapsedTime * 0.010, elapsedTime * 0.006);
    vec2 field = worldPosition.xz * 0.0025 + wind;
    float broad = fbm2(field);
    float detail = noise2(field * 3.4 + vec2(18.2, 6.7));
    float cloudShape = broad * 0.82 + detail * 0.18;
    float coverage = smoothstep(0.48, 0.68, cloudShape);
    float distanceFade = 1.0 - smoothstep(2500.0, 5200.0, distanceToLayer);
    float horizonFade = smoothstep(0.0005, 0.012, abs(ray.y));
    float alpha = coverage * distanceFade * horizonFade * cloudOpacity;
    if (alpha < 0.008) discard;
    float lightAmount = clamp(0.78 + max(normalize(sunDirection).y, 0.0) * 0.22, 0.55, 1.0);
    fragColor = vec4(cloudColor() * lightAmount, clamp(alpha, 0.0, 0.90));
}

void renderVolumetricClouds(vec3 ray)
{
    float slabBottom = cloudHeight - 10.0;
    float slabTop = cloudHeight + 24.0;
    float tNear;
    float tFar;
    if (abs(ray.y) < 0.0001)
    {
        if (cameraPosition.y < slabBottom || cameraPosition.y > slabTop) discard;
        tNear = 0.0;
        tFar = 1900.0;
    }
    else
    {
        float a = (slabBottom - cameraPosition.y) / ray.y;
        float b = (slabTop - cameraPosition.y) / ray.y;
        tNear = max(0.0, min(a, b));
        tFar = min(1900.0, max(a, b));
    }
    if (tFar <= tNear) discard;

    float stepLength = (tFar - tNear) / 8.0;
    vec3 accumulated = vec3(0.0);
    float transmittance = 1.0;
    vec2 wind = vec2(elapsedTime * 0.008, elapsedTime * 0.004);
    for (int i = 0; i < 8; i++)
    {
        float sampleDistance = tNear + (float(i) + 0.5) * stepLength;
        vec3 worldPosition = cameraPosition + ray * sampleDistance;
        float relativeHeight = (worldPosition.y - cloudHeight) / 24.0;
        float verticalShape = smoothstep(-1.0, -0.48, relativeHeight)
                            * (1.0 - smoothstep(0.32, 1.0, relativeHeight));
        vec3 noisePosition = vec3(worldPosition.xz * 0.0026 + wind,
                                  relativeHeight * 2.8 + elapsedTime * 0.0015);
        float shape = noise3(noisePosition);
        float density = smoothstep(0.43, 0.76, shape) * verticalShape;
        float segmentAlpha = 1.0 - exp(-density * stepLength * 0.00055);
        accumulated += transmittance * segmentAlpha * cloudColor();
        transmittance *= 1.0 - segmentAlpha;
        if (transmittance < 0.035) break;
    }

    float alpha = (1.0 - transmittance) * cloudOpacity;
    alpha *= 1.0 - smoothstep(1500.0, 2300.0, tFar);
    if (alpha < 0.008) discard;
    vec3 color = accumulated / max(0.0001, 1.0 - transmittance);
    fragColor = vec4(color, clamp(alpha, 0.0, 0.92));
}

void main()
{
    vec3 ray = getWorldRay();
    if (cloudMode == 1) renderClassicClouds(ray);
    else renderVolumetricClouds(ray);
}";

        private static int _programSequence;
        private readonly ICoreClientAPI _api;
        private readonly double[,] _projectionScratch = new double[4, 8];
        private readonly double[,] _viewScratch = new double[4, 8];
        private readonly float[] _inverseProjection = new float[16];
        private readonly float[] _inverseView = new float[16];
        private IShaderProgram _program;
        private MeshRef _quadMesh;
        private int _mode;
        private long _nextRetryMs;
        private bool _loggedCompileFailure;
        private bool _loggedRenderFailure;
        private bool _disposed;

        public double RenderOrder => 0.32;
        public int RenderRange => 9999;

        public CarlCloudRenderer(ICoreClientAPI api, int mode)
        {
            _api = api ?? throw new ArgumentNullException(nameof(api));
            _mode = Math.Max(0, Math.Min(2, mode));
        }

        public static string GetModeName(int mode)
        {
            switch (mode)
            {
                case 1: return "classic";
                case 2: return "volumetric";
                default: return "disabled";
            }
        }

        public void ApplyMode(int mode)
        {
            int normalized = Math.Max(0, Math.Min(2, mode));
            if (_mode == normalized) return;
            _mode = normalized;
            _loggedRenderFailure = false;
            if (_mode > 0 && _program == null) _nextRetryMs = 0;
            _api.Logger.Notification("[CARL Shadows][CLOUDS] Mode changed to {0}.", GetModeName(_mode));
        }

        public void NotifyShaderReload()
        {
            _program = null;
            _nextRetryMs = 0;
            _loggedCompileFailure = false;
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
                string shaderName = "carl-clouds-" +
                    System.Threading.Interlocked.Increment(ref _programSequence).ToString();
                _api.Shader.RegisterMemoryShaderProgram(shaderName, program);
                if (!program.Compile())
                    throw new InvalidOperationException("The CARL procedural cloud shader did not compile.");
                _program = program;
                _loggedCompileFailure = false;
            }
            catch
            {
                try { program?.Dispose(); } catch { }
                throw;
            }
        }

        private void CreateQuadMesh()
        {
            MeshData data = new MeshData(4, 6, false, true, true, false);
            try
            {
                data.mode = EnumDrawMode.Triangles;
                data.XyzStatic = true;
                data.UvStatic = true;
                data.RgbaStatic = true;
                data.IndicesStatic = true;
                byte[] white = new byte[] { 255, 255, 255, 255 };
                data.AddVertex(-1f, -1f, 0f, 0f, 0f, white);
                data.AddVertex(1f, -1f, 0f, 1f, 0f, white);
                data.AddVertex(1f, 1f, 0f, 1f, 1f, white);
                data.AddVertex(-1f, 1f, 0f, 0f, 1f, white);
                data.AddIndices(0, 1, 2, 0, 2, 3);
                _quadMesh = _api.Render.UploadMesh(data);
                if (_quadMesh == null)
                    throw new InvalidOperationException("Vintage Story did not upload the procedural cloud quad.");
            }
            finally
            {
                data.Dispose();
            }
        }

        private static bool TryInvertMatrix(float[] source, float[] destination, double[,] scratch)
        {
            if (source == null || source.Length < 16 || destination == null
                || destination.Length < 16 || scratch == null) return false;

            for (int row = 0; row < 4; row++)
            {
                for (int column = 0; column < 4; column++)
                {
                    scratch[row, column] = source[column * 4 + row];
                    scratch[row, column + 4] = row == column ? 1.0 : 0.0;
                }
            }

            for (int column = 0; column < 4; column++)
            {
                int pivotRow = column;
                double pivotMagnitude = Math.Abs(scratch[pivotRow, column]);
                for (int row = column + 1; row < 4; row++)
                {
                    double candidate = Math.Abs(scratch[row, column]);
                    if (candidate > pivotMagnitude)
                    {
                        pivotMagnitude = candidate;
                        pivotRow = row;
                    }
                }
                if (pivotMagnitude < 1.0e-12) return false;

                if (pivotRow != column)
                {
                    for (int k = 0; k < 8; k++)
                    {
                        double swap = scratch[column, k];
                        scratch[column, k] = scratch[pivotRow, k];
                        scratch[pivotRow, k] = swap;
                    }
                }

                double pivot = scratch[column, column];
                for (int k = 0; k < 8; k++) scratch[column, k] /= pivot;
                for (int row = 0; row < 4; row++)
                {
                    if (row == column) continue;
                    double factor = scratch[row, column];
                    for (int k = 0; k < 8; k++)
                        scratch[row, k] -= factor * scratch[column, k];
                }
            }

            for (int row = 0; row < 4; row++)
            {
                for (int column = 0; column < 4; column++)
                {
                    float value = (float)scratch[row, column + 4];
                    if (float.IsNaN(value) || float.IsInfinity(value)) return false;
                    destination[column * 4 + row] = value;
                }
            }
            return true;
        }

        public void OnRenderFrame(float deltaTime, EnumRenderStage stage)
        {
            if (_disposed || _mode <= 0 || stage != EnumRenderStage.Opaque) return;
            long now = _api.ElapsedMilliseconds;

            if (_program == null)
            {
                if (now < _nextRetryMs) return;
                try
                {
                    CreateShader();
                    _nextRetryMs = 0;
                }
                catch (Exception exception)
                {
                    _nextRetryMs = now + 2500;
                    if (!_loggedCompileFailure)
                    {
                        _api.Logger.Warning(
                            "[CARL Shadows][CLOUDS] Shader compilation failed; retrying without interrupting the game: {0}",
                            exception.Message);
                        _loggedCompileFailure = true;
                    }
                    return;
                }
            }

            if (_quadMesh == null)
            {
                try { CreateQuadMesh(); }
                catch (Exception exception)
                {
                    _nextRetryMs = now + 2500;
                    if (!_loggedRenderFailure)
                    {
                        _api.Logger.Warning(
                            "[CARL Shadows][CLOUDS] Fullscreen cloud mesh creation failed: {0}",
                            exception.Message);
                        _loggedRenderFailure = true;
                    }
                    return;
                }
            }

            EntityPlayer player = _api.World?.Player?.Entity;
            if (player == null || player.Pos == null) return;

            if (!TryInvertMatrix(_api.Render.CurrentProjectionMatrix, _inverseProjection, _projectionScratch)
                || !TryInvertMatrix(_api.Render.CameraMatrixOriginf, _inverseView, _viewScratch))
            {
                if (!_loggedRenderFailure)
                {
                    _api.Logger.Warning(
                        "[CARL Shadows][CLOUDS] Could not invert active camera matrices; cloud draw skipped.");
                    _loggedRenderFailure = true;
                }
                return;
            }

            IClientGameCalendar calendar = _api.World.Calendar as IClientGameCalendar;
            Vec3f sun = calendar == null ? null : calendar.SunPositionNormalized;
            float sunX = sun == null ? 0.25f : sun.X;
            float sunY = sun == null ? 0.65f : sun.Y;
            float sunZ = sun == null ? 0.25f : sun.Z;
            float sunLength = (float)Math.Sqrt(sunX * sunX + sunY * sunY + sunZ * sunZ);
            if (sunLength > 0.0001f)
            {
                sunX /= sunLength;
                sunY /= sunLength;
                sunZ /= sunLength;
            }

            IRenderAPI render = _api.Render;
            bool shaderStarted = false;
            try
            {
                _program.Use();
                shaderStarted = true;
                _program.UniformMatrix("inverseProjectionMatrix", _inverseProjection);
                _program.UniformMatrix("inverseViewMatrix", _inverseView);
                Vec3d camera = player.CameraPos;
                _program.Uniform("cameraPosition", (float)camera.X, (float)camera.Y, (float)camera.Z);
                _program.Uniform("sunDirection", sunX, sunY, sunZ);
                _program.Uniform("elapsedTime", (_api.ElapsedMilliseconds % 1000000L) * 0.001f);
                _program.Uniform("cloudHeight", 150f);
                _program.Uniform("cloudOpacity", _mode == 2 ? 0.78f : 0.66f);
                _program.Uniform("cloudMode", _mode);

                render.GLDisableDepthTest();
                render.GLDepthMask(false);
                render.GlDisableCullFace();
                render.GlToggleBlend(true, EnumBlendMode.Standard);
                render.RenderMesh(_quadMesh);
                render.GlToggleBlend(false, EnumBlendMode.Standard);
                render.GLDepthMask(true);
                render.GLEnableDepthTest();
                render.GlEnableCullFace();
                _program.Stop();
                shaderStarted = false;
                _loggedRenderFailure = false;
            }
            catch (Exception exception)
            {
                try { render.GlToggleBlend(false, EnumBlendMode.Standard); } catch { }
                try { render.GLDepthMask(true); } catch { }
                try { render.GLEnableDepthTest(); } catch { }
                try { render.GlEnableCullFace(); } catch { }
                if (shaderStarted)
                {
                    try { _program.Stop(); } catch { }
                }
                if (!_loggedRenderFailure)
                {
                    _api.Logger.Warning(
                        "[CARL Shadows][CLOUDS] Procedural cloud draw failed; the shadow renderer continues: {0}",
                        exception.Message);
                    _loggedRenderFailure = true;
                }
            }
        }

        public void Dispose()
        {
            if (_disposed) return;
            _disposed = true;
            try { if (_quadMesh != null) _api.Render.DeleteMesh(_quadMesh); } catch { }
            _quadMesh = null;
            try { _program?.Dispose(); } catch { }
            _program = null;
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
        private const float RefreshIntervalMs = 500f;
        // Smooth tiny calendar-vector changes so the shadow projection does not crawl.
        private const float SunDirectionSmoothingRate = 5f;
        // Squared unit-vector delta ~= 0.26 degrees; the old 0.0008 threshold snapped ~1.62 degrees.
        private const float TerrainSunDirectionThresholdSquared = 0.00002f;
        private const float MaxPlayerDrift = 7.5f;
        private const int TerrainRowsPerFrame = 1;
        private const float EntityRefreshIntervalMs = 100f;
        private const int NativeCaptureMinimumIntervalMs = 16;
        private const double NativeShadowGridAnchorRebaseDistance = 24.0;
        // The 31-block light-space map covers the 36x36 receiver grid with a small
        // margin. Recenter after four blocks, not every half-block camera movement.
        // The projection itself is texel-locked to player.Pos to avoid sub-texel crawl.
        private const double NativeCameraSyncDistance = 4.0;
        private const int MaxEntityShadows = 8;
        private const int MaxShapePartsPerEntity = 48;
        private const int MaxShadowPolygons = 320;
        private const float EntityShadowStrength = 0.74f;
        private const float TerrainShadowStrength = 0.96f;
        private const float SilhouetteReceiverHeightOffset = 0.025f;
        private const int ShadowMapResolution = 1024;
        private const float ShadowMapRadius = 31f;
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
        private float _shadowOpacity;
        private bool _useNativeSilhouetteShadows;
        private bool _useVoxelTerrainShadows;
        private bool _includeLocalPlayerShadow;
        private IShaderProgram _program;
        private IShaderProgram _silhouetteReceiverProgram;
        private FrameBufferRef _silhouetteFramebuffer;
        private FrameBufferRef _silhouetteFramebufferBuild;
        private MeshRef _terrainShadowMesh;
        private MeshRef _entityShadowMesh;
        private MeshRef _silhouetteReceiverMesh;
        private readonly List<BlockShadowCaster> _blockShadowCasters =
            new List<BlockShadowCaster>(MaxBlockShadowCasters);
        private readonly List<Entity> _nativeEntityCandidates = new List<Entity>(64);
        private readonly Dictionary<int, MultiTextureMeshRef> _blockShadowMeshes =
            new Dictionary<int, MultiTextureMeshRef>(32);
        private readonly float[] _lastLightViewProjection = IdentityMatrix();
        // The shadow map is rendered in a camera-relative coordinate frame.
        // Keep that origin so the receiver can compensate for camera movement
        // between shadow-map refreshes.
        private double _shadowMapCameraX;
        private double _shadowMapCameraY;
        private double _shadowMapCameraZ;
        private long _nativeShadowMapCaptureMs;
        private long _nativeShadowCaptureSequence;
        private long _lastNativeCameraDiagnosticLogMs;
        private bool _cameraDiagnosticFreeze;
        private bool _nativeCaptureDiagnosticFreeze;
        private bool _terrainReceiverDiagnosticFreeze;
        private int _cameraDiagnosticMode;
        private long _lastCameraDiagnosticModeChangeMs;
        private Vec3d _nativeShadowGridAnchor;
        private bool _hasNativeShadowGridAnchor;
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
        private bool _loggedNativeProjectionMode;
        private bool _loggedNativeBiasProbe;
        private bool _loggedNativeEntityCount;
        private bool _loggedNativeBlockCasterCount;
        private bool _loggedSurfaceHeightProbe;
        private long _lastNativeCascadeDiagnosticMs;
        private string _lastNativeCascadeDiagnosticState;
        private bool _hasNativeCascadeDiagnostic;
        private bool _loggedNativeCascadeDiagnosticFailure;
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
        private int _nativeShadowRefreshMs = (int)EntityRefreshIntervalMs;
        private int _terrainRefreshMs = (int)RefreshIntervalMs;
        private bool _syncNativeShadowToCamera;

        public double RenderOrder => 0.48;
        public int RenderRange => 48;

        public CarlShadowsRenderer(
            ICoreClientAPI api,
            float shadowOpacity,
            bool useNativeSilhouetteShadows,
            bool useVoxelTerrainShadows,
            int nativeShadowRefreshMs,
            bool syncNativeShadowToCamera,
            int terrainRefreshMs,
            bool includeLocalPlayerShadow)
        {
            _api = api ?? throw new ArgumentNullException(nameof(api));
            _shadowOpacity = Math.Max(0.05f, Math.Min(0.80f, shadowOpacity));
            _useNativeSilhouetteShadows = useNativeSilhouetteShadows;
            _useVoxelTerrainShadows = useVoxelTerrainShadows;
            _nativeShadowRefreshMs = Math.Max(16, Math.Min(500, nativeShadowRefreshMs));
            _syncNativeShadowToCamera = syncNativeShadowToCamera;
            _terrainRefreshMs = Math.Max(250, Math.Min(5000, terrainRefreshMs));
            _includeLocalPlayerShadow = includeLocalPlayerShadow;
            _api.Logger.Notification(
                "[CARL Shadows] Local player silhouette caster: {0}.",
                _includeLocalPlayerShadow ? "enabled" : "disabled");
            if (_useVoxelTerrainShadows) CreateShader();

            if (_useNativeSilhouetteShadows)
            {
                try
                {
                    CreateSilhouetteReceiverShader();
                }
                catch (Exception exception)
                {
                    _receiverShaderRebuildPending = true;
                    _nextReceiverShaderRetryMs = _api.ElapsedMilliseconds + 2500;
                    _api.Logger.Warning(
                        "[CARL Shadows] Silhouette receiver shader unavailable; native mesh shadows are temporarily disabled: {0}",
                        exception.Message);
                }
            }
        }

        public bool AdvanceCameraDiagnosticMode(out int mode)
        {
            mode = _cameraDiagnosticMode;
            if (_disposed || !_useNativeSilhouetteShadows) return false;
            if (!_nativeShadowMapValid || _silhouetteReceiverMesh == null) return false;

            long now = _api.ElapsedMilliseconds;
            if (_lastCameraDiagnosticModeChangeMs > 0
                && now - _lastCameraDiagnosticModeChangeMs < 450)
            {
                return true;
            }
            _lastCameraDiagnosticModeChangeMs = now;

            int previousMode = _cameraDiagnosticMode;
            _cameraDiagnosticMode = (_cameraDiagnosticMode + 1) % 4;

            bool previousCaptureFreeze = _nativeCaptureDiagnosticFreeze;
            bool previousReceiverFreeze = _terrainReceiverDiagnosticFreeze;

            _nativeCaptureDiagnosticFreeze =
                _cameraDiagnosticMode == 1 || _cameraDiagnosticMode == 3;
            _terrainReceiverDiagnosticFreeze =
                _cameraDiagnosticMode == 2 || _cameraDiagnosticMode == 3;
            _cameraDiagnosticFreeze =
                _nativeCaptureDiagnosticFreeze && _terrainReceiverDiagnosticFreeze;

            if (previousCaptureFreeze && !_nativeCaptureDiagnosticFreeze)
            {
                _lastNativeShadowRefreshMs = 0;
            }

            if (previousReceiverFreeze && !_terrainReceiverDiagnosticFreeze)
            {
                _terrainBuild = null;
                _lastRefreshMs = 0;
            }

            mode = _cameraDiagnosticMode;
            _api.Logger.Notification(
                "[CARL Shadows][CAMERA TEST] mode={0}, nativeCaptureFrozen={1}, terrainReceiverFrozen={2}, previousMode={3}.",
                mode, _nativeCaptureDiagnosticFreeze,
                _terrainReceiverDiagnosticFreeze, previousMode);
            return true;
        }

        public bool ToggleCameraDiagnosticFreeze(out bool frozen)
        {
            int mode;
            if (!AdvanceCameraDiagnosticMode(out mode))
            {
                frozen = _cameraDiagnosticFreeze;
                return false;
            }
            frozen = _cameraDiagnosticFreeze;
            return true;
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

        public void ApplyRuntimeSettings(CarlShadowsConfig config)
        {
            if (_disposed || config == null) return;

            bool previousNative = _useNativeSilhouetteShadows;
            bool previousVoxel = _useVoxelTerrainShadows;
            int previousNativeRefresh = _nativeShadowRefreshMs;
            int previousTerrainRefresh = _terrainRefreshMs;
            bool previousSync = _syncNativeShadowToCamera;
            bool previousLocalPlayerShadow = _includeLocalPlayerShadow;

            _shadowOpacity = Math.Max(0.05f, Math.Min(0.80f, config.ShadowOpacity));
            _useNativeSilhouetteShadows = config.UseNativeSilhouetteShadows;
            _useVoxelTerrainShadows = config.UseVoxelTerrainShadows;
            _nativeShadowRefreshMs = Math.Max(16, Math.Min(500, config.NativeShadowRefreshMs));
            _syncNativeShadowToCamera = config.SyncNativeShadowToCamera;
            _terrainRefreshMs = Math.Max(250, Math.Min(5000, config.TerrainRefreshMs));
            _includeLocalPlayerShadow = config.IncludeLocalPlayerShadow;

            if (_useNativeSilhouetteShadows && !previousNative)
            {
                _nativeShadowMapUnavailable = false;
                _nativeShadowMapValid = false;
                _hasNativeShadowGridAnchor = false;
                _nativeShadowGridAnchor = null;
                _lastNativeShadowRefreshMs = 0;
                if (_silhouetteReceiverProgram == null)
                {
                    _receiverShaderRebuildPending = true;
                    _nextReceiverShaderRetryMs = 0;
                }
            }
            else if (!_useNativeSilhouetteShadows && previousNative)
            {
                _nativeShadowMapValid = false;
                _hasNativeShadowGridAnchor = false;
                _nativeShadowGridAnchor = null;
            }

            if (_useVoxelTerrainShadows && !previousVoxel && _program == null)
            {
                _shaderRebuildPending = true;
                _nextShaderRetryMs = 0;
                _loggedShaderFailure = false;
            }

            // Changing Sync must not force an extra, potentially expensive capture
            // in the same frame. The existing refresh timer remains authoritative.
            if (previousNativeRefresh != _nativeShadowRefreshMs)
                _lastNativeShadowRefreshMs = 0;
            if (previousLocalPlayerShadow != _includeLocalPlayerShadow)
            {
                // The caster list is consumed by the next depth-map build.
                // Force that build promptly so the setting takes effect immediately.
                _lastNativeShadowRefreshMs = 0;
                _api.Logger.Notification(
                    "[CARL Shadows] Local player silhouette caster {0}; the next Native capture will apply this setting.",
                    _includeLocalPlayerShadow ? "enabled" : "disabled");
            }
            if (previousSync != _syncNativeShadowToCamera)
            {
                _api.Logger.Notification(
                    "[CARL Shadows] Camera sync {0}; light-space texel lock enabled; early recenter threshold {1:F1} blocks; minimum capture interval {2} ms.",
                    _syncNativeShadowToCamera ? "enabled" : "disabled",
                    NativeCameraSyncDistance,
                    NativeCaptureMinimumIntervalMs);
            }
            if (previousTerrainRefresh != _terrainRefreshMs)
                _lastRefreshMs = 0;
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
            if (_useVoxelTerrainShadows && (_program == null || _shaderRebuildPending))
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

            if (_useVoxelTerrainShadows && _program == null) return;

            try
            {
                if (!_loggedGraphicsRuntime) LogGraphicsRuntime();
                if (_useNativeSilhouetteShadows)
                    LogNativeShadowCascadeDiagnostics(_api.Render);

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
                    _hasNativeShadowGridAnchor = false;
                    _nativeShadowGridAnchor = null;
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
                if (!_terrainReceiverDiagnosticFreeze && _terrainBuild == null
                    && (recenter || sunMoved || now - _lastRefreshMs >= _terrainRefreshMs))
                {
                    double originX = Math.Floor(player.Pos.X - GridRadius);
                    double originZ = Math.Floor(player.Pos.Z - GridRadius);
                    StartTerrainShadowBuild(originX, player.Pos.Y, originZ, sunX, sunY, sunZ);
                }

                if (!_terrainReceiverDiagnosticFreeze && _terrainBuild != null)
                    ProcessTerrainShadowBuild();

                long nativeRefreshElapsed = now - _lastNativeShadowRefreshMs;
                bool nativeRefreshIntervalElapsed =
                    nativeRefreshElapsed >= _nativeShadowRefreshMs;
                bool nativeCaptureCooldownElapsed =
                    nativeRefreshElapsed >= NativeCaptureMinimumIntervalMs;
                bool cameraMovedBeyondSyncThreshold = false;
                if (_useNativeSilhouetteShadows && _syncNativeShadowToCamera
                    && _nativeShadowMapValid)
                {
                    Vec3d currentCamera = player.CameraPos;
                    double cameraDeltaX = currentCamera.X - _shadowMapCameraX;
                    double cameraDeltaY = currentCamera.Y - _shadowMapCameraY;
                    double cameraDeltaZ = currentCamera.Z - _shadowMapCameraZ;
                    double cameraDeltaSquared = cameraDeltaX * cameraDeltaX
                        + cameraDeltaY * cameraDeltaY + cameraDeltaZ * cameraDeltaZ;
                    cameraMovedBeyondSyncThreshold = cameraDeltaSquared
                        >= NativeCameraSyncDistance * NativeCameraSyncDistance;
                }

                bool cameraSyncRefreshReady =
                    cameraMovedBeyondSyncThreshold && nativeCaptureCooldownElapsed;
                if (!_nativeCaptureDiagnosticFreeze && _useNativeSilhouetteShadows
                    && (nativeRefreshIntervalElapsed || cameraSyncRefreshReady))
                {
                    RebuildNativeShadowMap(player, sunX, sunY, sunZ, deltaTime, now);
                }

                if (_terrainShadowMesh == null && _silhouetteReceiverMesh == null) return;

                IRenderAPI render = _api.Render;
                if (_useVoxelTerrainShadows && _terrainShadowMesh != null)
                {
                    if (_program == null) return;

                    _program.Use();
                    _program.UniformMatrix("projectionMatrix", render.CurrentProjectionMatrix);
                    _program.UniformMatrix("viewMatrix", render.CameraMatrixOriginf);
                    _program.Uniform("shadowOpacity", _shadowOpacity);

                    render.GLEnableDepthTest();
                    render.GLDepthMask(false);
                    render.GlToggleBlend(true, EnumBlendMode.Standard);

                    float[] terrainModel = IdentityMatrix();
                    terrainModel[12] = (float)(_meshOriginX - player.CameraPos.X);
                    terrainModel[13] = (float)(_meshOriginY - player.CameraPos.Y);
                    terrainModel[14] = (float)(_meshOriginZ - player.CameraPos.Z);
                    _program.UniformMatrix("modelMatrix", terrainModel);
                    render.RenderMesh(_terrainShadowMesh);

                    render.GlToggleBlend(false, EnumBlendMode.Standard);
                    render.GLDepthMask(true);
                    _program.Stop();
                }

                if (_useNativeSilhouetteShadows)
                    DrawNativeShadowReceiver(player, render);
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

        private const string SilhouetteReceiverVertexShader = @"#version 330 core
layout(location = 0) in vec3 vertexPosition;
layout(location = 2) in vec4 vertexColor;

uniform mat4 projectionMatrix;
uniform mat4 viewMatrix;
uniform mat4 modelMatrix;
uniform mat4 lightViewProjection;
// Reconstruct capture-relative coordinates; do not use the live camera for the lookup.
uniform vec3 receiverShadowOrigin;
uniform float normalBias;

out vec4 shadowPosition;
out float receiverAlpha;

void main()
{
    vec4 viewPosition = modelMatrix * vec4(vertexPosition, 1.0);
    // Rebuild the receiver point in the exact camera-relative coordinate frame
    // used by the active shadow capture. Live camera interpolation/offsets must
    // not change which point is sampled in the depth texture.
    vec3 captureRelativePosition = receiverShadowOrigin + vertexPosition;
    shadowPosition = lightViewProjection
        * vec4(captureRelativePosition + vec3(0.0, normalBias, 0.0), 1.0);
    receiverAlpha = vertexColor.a;
    gl_Position = projectionMatrix * viewMatrix * viewPosition;
}";

        private const string SilhouetteReceiverFragmentShader = @"#version 330 core
in vec4 shadowPosition;
in float receiverAlpha;

uniform sampler2D shadowMap;
uniform vec2 shadowTexelSize;
uniform float shadowOpacity;
uniform float depthBias;

out vec4 fragColor;

void main()
{
    if (shadowPosition.w <= 0.0 || receiverAlpha <= 0.002) discard;

    vec3 projected = shadowPosition.xyz / shadowPosition.w;
    vec2 uv = projected.xy * 0.5 + 0.5;
    float receiverDepth = projected.z * 0.5 + 0.5;

    if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0
        || receiverDepth < 0.0 || receiverDepth > 1.0) discard;

    float shadowAmount = 0.0;
    for (int y = -1; y <= 1; y++)
    {
        for (int x = -1; x <= 1; x++)
        {
            float storedDepth = texture(
                shadowMap,
                uv + vec2(float(x), float(y)) * shadowTexelSize
            ).r;
            shadowAmount += receiverDepth - depthBias > storedDepth ? 1.0 : 0.0;
        }
    }

    shadowAmount /= 9.0;
    float alpha = clamp(shadowAmount * receiverAlpha * shadowOpacity, 0.0, 0.85);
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
                        MagFilter = EnumTextureFilter.Nearest
                    };
                    RawTexture depthTexture = new RawTexture
                    {
                        Width = ShadowMapResolution,
                        Height = ShadowMapResolution,
                        PixelInternalFormat = depthFormats[formatIndex],
                        PixelFormat = EnumTexturePixelFormat.DepthComponent,
                        MinFilter = EnumTextureFilter.Nearest,
                        MagFilter = EnumTextureFilter.Nearest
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


        // Snapshot the engine-owned cascades after the native shadow stages have
        // completed and before CARL draws its Opaque-stage receiver. This is a
        // read-only probe: it never binds, clears, resizes or samples those buffers.
        private void LogNativeShadowCascadeDiagnostics(IRenderAPI render)
        {
            if (render == null) return;

            long now = _api.ElapsedMilliseconds;
            if (_hasNativeCascadeDiagnostic
                && now - _lastNativeCascadeDiagnosticMs < 1000)
            {
                return;
            }

            try
            {
                // Resolve the generic FrameBuffers property through reflection.
                // The Android mod compiler can fail to bind System.Collections v10
                // when this List<FrameBufferRef> API property is referenced directly.
                object frameBuffers = GetNativeShadowFramebufferCollection(render);
                int framebufferCount = GetNativeShadowCollectionCount(frameBuffers);
                string farState = DescribeNativeShadowFramebuffer(
                    frameBuffers, EnumFrameBuffer.ShadowmapFar);
                string nearState = DescribeNativeShadowFramebuffer(
                    frameBuffers, EnumFrameBuffer.ShadowmapNear);

                float[] farMatrix = render.ShaderUniforms == null
                    ? null : render.ShaderUniforms.ToShadowMapSpaceMatrixFar;
                float[] nearMatrix = render.ShaderUniforms == null
                    ? null : render.ShaderUniforms.ToShadowMapSpaceMatrixNear;

                string matrixState =
                    GetNativeShadowMatrixState(farMatrix) + "|"
                    + GetNativeShadowMatrixState(nearMatrix);
                string state = (frameBuffers == null ? "null" : framebufferCount.ToString())
                    + "|" + farState + "|" + nearState + "|" + matrixState;
                bool stateChanged = !string.Equals(
                    state, _lastNativeCascadeDiagnosticState, StringComparison.Ordinal);

                // Log immediately when allocation/validity changes; otherwise emit
                // a matrix snapshot every five seconds so camera/light updates can
                // be inspected without flooding the mobile game log.
                if (_hasNativeCascadeDiagnostic && !stateChanged
                    && now - _lastNativeCascadeDiagnosticMs < 5000)
                {
                    return;
                }

                _hasNativeCascadeDiagnostic = true;
                _lastNativeCascadeDiagnosticMs = now;
                _lastNativeCascadeDiagnosticState = state;
                _loggedNativeCascadeDiagnosticFailure = false;

                _api.Logger.Notification(
                    "[CARL Shadows][NATIVE CASCADES] stage={0}, framebufferCount={1}, far(index={2})={3}, near(index={4})={5}, ToShadowMapSpaceMatrixFar={6}, ToShadowMapSpaceMatrixNear={7}.",
                    render.CurrentRenderStage,
                    framebufferCount,
                    (int)EnumFrameBuffer.ShadowmapFar, farState,
                    (int)EnumFrameBuffer.ShadowmapNear, nearState,
                    DescribeNativeShadowMatrix(farMatrix),
                    DescribeNativeShadowMatrix(nearMatrix));
            }
            catch (Exception exception)
            {
                if (!_loggedNativeCascadeDiagnosticFailure)
                {
                    _api.Logger.Warning(
                        "[CARL Shadows][NATIVE CASCADES] Could not inspect engine shadow cascades safely: {0}",
                        exception.Message);
                    _loggedNativeCascadeDiagnosticFailure = true;
                }
            }
        }

        private static object GetNativeShadowFramebufferCollection(IRenderAPI render)
        {
            if (render == null) return null;

            try
            {
                PropertyInfo property = render.GetType().GetProperty(
                    "FrameBuffers", BindingFlags.Instance | BindingFlags.Public);
                return property == null ? null : property.GetValue(render, null);
            }
            catch
            {
                return null;
            }
        }

        private static object ReadNativeShadowCollectionMember(object target, string memberName)
        {
            if (target == null) return null;

            Type targetType = target.GetType();
            FieldInfo field = targetType.GetField(
                memberName, BindingFlags.Instance | BindingFlags.Public);
            if (field != null) return field.GetValue(target);

            PropertyInfo property = targetType.GetProperty(
                memberName, BindingFlags.Instance | BindingFlags.Public);
            return property == null ? null : property.GetValue(target, null);
        }

        private static int GetNativeShadowCollectionCount(object collection)
        {
            object countValue = ReadNativeShadowCollectionMember(collection, "Count");
            if (countValue == null) return -1;

            try
            {
                return Convert.ToInt32(
                    countValue, System.Globalization.CultureInfo.InvariantCulture);
            }
            catch
            {
                return -1;
            }
        }

        private static object GetNativeShadowCollectionItem(object collection, int index)
        {
            if (collection == null) return null;

            try
            {
                PropertyInfo itemProperty = collection.GetType().GetProperty(
                    "Item", BindingFlags.Instance | BindingFlags.Public);
                return itemProperty == null
                    ? null
                    : itemProperty.GetValue(collection, new object[] { index });
            }
            catch
            {
                return null;
            }
        }

        private static int ReadNativeShadowFramebufferInt(object framebuffer, string memberName)
        {
            object value = ReadNativeShadowCollectionMember(framebuffer, memberName);
            if (value == null) return 0;

            try
            {
                return Convert.ToInt32(
                    value, System.Globalization.CultureInfo.InvariantCulture);
            }
            catch
            {
                return 0;
            }
        }

        private static bool ReadNativeShadowFramebufferBool(object framebuffer, string memberName)
        {
            object value = ReadNativeShadowCollectionMember(framebuffer, memberName);
            if (value == null) return false;

            try
            {
                return Convert.ToBoolean(
                    value, System.Globalization.CultureInfo.InvariantCulture);
            }
            catch
            {
                return false;
            }
        }

        private static string DescribeNativeShadowFramebuffer(
            object frameBuffers,
            EnumFrameBuffer framebufferType)
        {
            int index = (int)framebufferType;
            int count = GetNativeShadowCollectionCount(frameBuffers);
            if (frameBuffers == null) return "framebuffer-list-null";
            if (count < 0) return "framebuffer-count-unavailable";
            if (index < 0 || index >= count) return "index-out-of-range";

            object framebuffer = GetNativeShadowCollectionItem(frameBuffers, index);
            if (framebuffer == null) return "null-slot";

            bool disposed = ReadNativeShadowFramebufferBool(framebuffer, "Disposed");
            int fboId = ReadNativeShadowFramebufferInt(framebuffer, "FboId");
            int depthTextureId = ReadNativeShadowFramebufferInt(framebuffer, "DepthTextureId");
            int width = ReadNativeShadowFramebufferInt(framebuffer, "Width");
            int height = ReadNativeShadowFramebufferInt(framebuffer, "Height");
            bool usable = !disposed && fboId > 0 && depthTextureId > 0
                && width > 0 && height > 0;

            return string.Format(
                "usable={0}, fbo={1}, depthTexture={2}, size={3}x{4}, disposed={5}",
                usable, fboId, depthTextureId, width, height, disposed);
        }

        private static string GetNativeShadowMatrixState(float[] matrix)
        {
            if (matrix == null) return "null";
            if (matrix.Length < 16) return "short:" + matrix.Length;

            bool finite = true;
            bool nonZero = false;
            for (int i = 0; i < 16; i++)
            {
                float value = matrix[i];
                if (float.IsNaN(value) || float.IsInfinity(value)) finite = false;
                if (!float.IsNaN(value) && !float.IsInfinity(value)
                    && Math.Abs(value) > 0.0000001f) nonZero = true;
            }

            return "finite=" + finite + ",nonZero=" + nonZero;
        }

        private static string DescribeNativeShadowMatrix(float[] matrix)
        {
            if (matrix == null) return "null";
            if (matrix.Length < 16) return "length=" + matrix.Length;

            string[] values = new string[16];
            bool finite = true;
            for (int i = 0; i < 16; i++)
            {
                float value = matrix[i];
                if (float.IsNaN(value) || float.IsInfinity(value))
                {
                    finite = false;
                    values[i] = value.ToString();
                }
                else
                {
                    values[i] = value.ToString("0.#####",
                        System.Globalization.CultureInfo.InvariantCulture);
                }
            }

            return "finite=" + finite + ",values=[" + string.Join(",", values) + "]";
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
                "[CARL Shadows] GL runtime: version='{0}', GLSL='{1}', vendor='{2}', renderer='{3}', desktop-OpenGL-4.3-or-newer={4}, extensions={5}.",
                SafeLogValue(version), SafeLogValue(shadingLanguage),
                SafeLogValue(vendor), SafeLogValue(renderer), desktop43, extensionSummary);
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


        private static float SnapLightViewTranslationToTexelGrid(
            float[] lightView,
            Vec3d renderOrigin,
            Vec3d stableAnchor)
        {
            if (lightView == null || lightView.Length < 16
                || renderOrigin == null || stableAnchor == null)
            {
                throw new ArgumentException(
                    "A valid camera origin and stable shadow anchor are required.");
            }

            // Mat4f.LookAt uses column-major storage. Its light-space X/Y axes
            // are [0,4,8] and [1,5,9]. Keep the basis from this exact matrix.
            double worldUnitsPerTexel =
                (2.0 * ShadowMapRadius) / ShadowMapResolution;
            double cameraLightX =
                (double)lightView[0] * renderOrigin.X
                + (double)lightView[4] * renderOrigin.Y
                + (double)lightView[8] * renderOrigin.Z;
            double cameraLightY =
                (double)lightView[1] * renderOrigin.X
                + (double)lightView[5] * renderOrigin.Y
                + (double)lightView[9] * renderOrigin.Z;

            // Anchor the shadow grid to player.Pos, not CameraPos. Camera bob,
            // view sway and eye-height interpolation must not move a stationary
            // player's world-space shadow projection.
            double stableAnchorLightX =
                (double)lightView[0] * stableAnchor.X
                + (double)lightView[4] * stableAnchor.Y
                + (double)lightView[8] * stableAnchor.Z
                + lightView[12];
            double stableAnchorLightY =
                (double)lightView[1] * stableAnchor.X
                + (double)lightView[5] * stableAnchor.Y
                + (double)lightView[9] * stableAnchor.Z
                + lightView[13];

            double snappedAnchorLightX =
                Math.Round(stableAnchorLightX / worldUnitsPerTexel,
                    MidpointRounding.AwayFromZero) * worldUnitsPerTexel;
            double snappedAnchorLightY =
                Math.Round(stableAnchorLightY / worldUnitsPerTexel,
                    MidpointRounding.AwayFromZero) * worldUnitsPerTexel;

            // EntityRenderer.ModelMat and block origins are camera-relative.
            // Adjust only the light-view translation so those vertices land on
            // the same world-anchored texel grid as the receiver lookup.
            lightView[12] += (float)(cameraLightX - snappedAnchorLightX);
            lightView[13] += (float)(cameraLightY - snappedAnchorLightY);
            return (float)worldUnitsPerTexel;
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
                || player == null || sunY <= 0.015f) return;

            IRenderAPI render = _api.Render;
            FrameBufferRef previousFramebuffer = render.CurrentFrameBuffer;
            IShaderProgram previousShader = render.CurrentActiveShader;
            int previousWidth = render.FrameWidth;
            int previousHeight = render.FrameHeight;
            bool modelViewPushed = false;
            bool projectionPushed = false;
            IShaderProgram entityProgram = null;
            IShaderProgram blockProgram = null;

            try
            {
                Vec3d camera = player.CameraPos;
                double anchorDeltaX = _hasNativeShadowGridAnchor
                    ? player.Pos.X - _nativeShadowGridAnchor.X : 0.0;
                double anchorDeltaY = _hasNativeShadowGridAnchor
                    ? player.Pos.Y - _nativeShadowGridAnchor.Y : 0.0;
                double anchorDeltaZ = _hasNativeShadowGridAnchor
                    ? player.Pos.Z - _nativeShadowGridAnchor.Z : 0.0;
                bool rebaseShadowGridAnchor = !_hasNativeShadowGridAnchor
                    || anchorDeltaX * anchorDeltaX
                        + anchorDeltaY * anchorDeltaY
                        + anchorDeltaZ * anchorDeltaZ
                        >= NativeShadowGridAnchorRebaseDistance
                            * NativeShadowGridAnchorRebaseDistance;
                if (rebaseShadowGridAnchor)
                {
                    _nativeShadowGridAnchor = new Vec3d(
                        player.Pos.X, player.Pos.Y, player.Pos.Z);
                    _hasNativeShadowGridAnchor = true;
                    _api.Logger.Notification(
                        "[CARL Shadows] Native world texel anchor rebased after {0:F1} blocks of displacement.",
                        NativeShadowGridAnchorRebaseDistance);
                }

                FrameBufferRef buildFramebuffer = _silhouetteFramebufferBuild;
                float[] lightView = Mat4f.Create();
                float[] lightProjection = Mat4f.Create();
                float[] lightViewProjection = Mat4f.Create();
                float[] eye = new float[] { sunX * 72f, sunY * 72f, sunZ * 72f };
                float[] target = new float[] { 0f, 0f, 0f };
                float[] up = Math.Abs(sunY) > 0.95f
                    ? new float[] { 0f, 0f, 1f }
                    : new float[] { 0f, 1f, 0f };

                // EntityRenderer.ModelMat is camera-relative. Keep CameraPos as the
                // render origin but use the persistent world anchor so player movement
                // does not move the texel grid on every capture.
                Mat4f.LookAt(lightView, eye, target, up);
                float worldUnitsPerTexel = SnapLightViewTranslationToTexelGrid(
                    lightView, camera, _nativeShadowGridAnchor);
                if (!_loggedNativeProjectionMode)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Native projection texel-lock active: {0:F6} blocks/texel; persistent world anchor, render origin=CameraPos.",
                        worldUnitsPerTexel);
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
                render.ClearFrameBuffer(
                    buildFramebuffer,
                    new float[] { 1f, 1f, 1f, 1f },
                    true,
                    true);

                render.GLEnableDepthTest();
                render.GLDepthMask(true);
                render.GlToggleBlend(false, EnumBlendMode.Standard);
                render.GlDisableCullFace();

                render.MvMatrix.Push(ToDoubleMatrix(lightView));
                modelViewPushed = true;
                render.PMatrix.Push(ToDoubleMatrix(lightProjection));
                projectionPushed = true;

                // The native renderer uses Chunkshadowmap while DoRender3DOpaque()
                // prepares the model matrix and draws held items/attachments. It then
                // switches to Shadowmapentityanimated for the skinned body mesh.
                blockProgram = render.GetEngineShader(EnumShaderProgram.Chunkshadowmap);
                entityProgram = render.GetEngineShader(EnumShaderProgram.Shadowmapentityanimated);
                if (blockProgram == null)
                    throw new InvalidOperationException("Vintage Story did not provide Chunkshadowmap.");
                if (entityProgram == null)
                    throw new InvalidOperationException("Vintage Story did not provide Shadowmapentityanimated.");

                ConfigureChunkShadowProgram(blockProgram, lightViewProjection, camera, render);
                // Vintage Story keeps one engine shader active at a time. The block
                // uniforms are now configured, so release Chunkshadowmap before
                // activating Shadowmapentityanimated for the skinned entity pass.
                blockProgram.Stop();
                entityProgram.Use();
                entityProgram.UniformMatrix("projectionMatrix", render.CurrentProjectionMatrix);
                entityProgram.Uniform("addRenderFlags", 0);
                // RenderEntitySilhouettes starts with Chunkshadowmap for attachments.
                // Do not leave the animated shader active while it switches programs.
                entityProgram.Stop();

                int renderedEntities = RenderEntitySilhouettes(
                    player, entityProgram, blockProgram, renderDeltaTime);
                if (!_loggedNativeEntityCount)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Animated entity silhouette casters rendered: {0} (limit {1}).",
                        renderedEntities, MaxEntityShadows);
                    _loggedNativeEntityCount = true;
                }

                // The entity preparation renderer may have changed uniforms on the
                // shared Chunkshadowmap program. Restore the complete light-pass state
                // before drawing cached block meshes.
                ConfigureChunkShadowProgram(blockProgram, lightViewProjection, camera, render);
                DrawBlockShadowCasters(blockProgram, camera, render);
                blockProgram.Stop();

                // Save the exact camera origin paired with this map. The receiver
                // reconstructs capture-relative coordinates from its absolute mesh origin.
                _shadowMapCameraX = camera.X;
                _shadowMapCameraY = camera.Y;
                _shadowMapCameraZ = camera.Z;
                for (int i = 0; i < 16; i++)
                    _lastLightViewProjection[i] = lightViewProjection[i];
                // Publish only after a complete capture. A failed refresh keeps
                // the previous depth map alive instead of flashing the shadow off.
                FrameBufferRef previousActiveMap = _silhouetteFramebuffer;
                _silhouetteFramebuffer = buildFramebuffer;
                _silhouetteFramebufferBuild = previousActiveMap;
                _nativeShadowMapValid = true;
                _shadowMapSunY = sunY;
                _nativeShadowMapCaptureMs = now;
                _nativeShadowCaptureSequence++;

                if (!_loggedNativeShadowReady)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Native silhouette pass active: engine animated entity mesh + alpha-tested block meshes; {0} block casters cached.",
                        _blockShadowCasters.Count);
                    _loggedNativeShadowReady = true;
                }
            }
            catch (Exception exception)
            {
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
                    render.GLDepthMask(true);
                    render.GlToggleBlend(false, EnumBlendMode.Standard);
                    render.GlEnableCullFace();
                }
                catch { }
                try { previousShader?.Use(); } catch { }
            }
        }

        private void ConfigureChunkShadowProgram(
            IShaderProgram blockProgram,
            float[] lightViewProjection,
            Vec3d camera,
            IRenderAPI render)
        {
            blockProgram.Use();
            blockProgram.UniformMatrix("mvpMatrix", lightViewProjection);
            blockProgram.Uniform(
                "subpixelPaddingX", _api.BlockTextureAtlas.SubPixelPaddingX);
            blockProgram.Uniform(
                "subpixelPaddingY", _api.BlockTextureAtlas.SubPixelPaddingY);
            blockProgram.Uniform("playerpos",
                (float)camera.X, (float)camera.Y, (float)camera.Z);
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
            Vec3d camera,
            IRenderAPI render)
        {
            for (int i = 0; i < _blockShadowCasters.Count; i++)
            {
                BlockShadowCaster caster = _blockShadowCasters[i];
                if (caster.Block == null) continue;

                MultiTextureMeshRef mesh;
                if (!_blockShadowMeshes.TryGetValue(caster.Block.Id, out mesh) || mesh == null)
                {
                    MeshData blockMeshData = _api.TesselatorManager.GetDefaultBlockMesh(caster.Block);
                    if (blockMeshData == null || blockMeshData.VerticesCount <= 0) continue;
                    mesh = render.UploadMultiTextureMesh(blockMeshData);
                    if (mesh == null) continue;
                    _blockShadowMeshes[caster.Block.Id] = mesh;
                }

                blockProgram.Uniform("origin",
                    (float)(caster.X - camera.X),
                    (float)(caster.Y - camera.Y),
                    (float)(caster.Z - camera.Z));
                render.RenderMultiTextureMesh(mesh, "tex2d");
            }
        }

        private int RenderEntitySilhouettes(
            EntityPlayer localPlayer,
            IShaderProgram shadowProgram,
            IShaderProgram preparationProgram,
            float deltaTime)
        {
            IClientWorldAccessor clientWorld = _api.World as IClientWorldAccessor;
            if (clientWorld == null || localPlayer == null) return 0;

            Vec3d camera = localPlayer.CameraPos;
            double searchRadius = GridRadius + 12.0;
            Entity[] nearby = clientWorld.GetEntitiesAround(
                new Vec3d(camera.X, camera.Y, camera.Z),
                (float)searchRadius,
                48f);

            List<Entity> candidates = _nativeEntityCandidates;
            candidates.Clear();
            if (_includeLocalPlayerShadow) candidates.Add(localPlayer);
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
                    rendered++;
                }
                catch (Exception exception)
                {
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

            candidates.Clear();
            return rendered;
        }

        private void LogNativeCameraDiagnostic(Vec3d currentCamera, IRenderAPI render)
        {
            long now = _api.ElapsedMilliseconds;
            if (now - _lastNativeCameraDiagnosticLogMs < 1000) return;
            _lastNativeCameraDiagnosticLogMs = now;

            double deltaX = currentCamera.X - _shadowMapCameraX;
            double deltaY = currentCamera.Y - _shadowMapCameraY;
            double deltaZ = currentCamera.Z - _shadowMapCameraZ;
            float[] view = render.CameraMatrixOriginf;
            string cameraBasis = "unavailable";
            if (view != null && view.Length >= 11)
            {
                cameraBasis = string.Format(
                    "{0:F3},{1:F3},{2:F3}|{3:F3},{4:F3},{5:F3}|{6:F3},{7:F3},{8:F3}",
                    view[0], view[1], view[2],
                    view[4], view[5], view[6],
                    view[8], view[9], view[10]);
            }

            _api.Logger.Debug(
                "[CARL Shadows][CAMERA TEST] mode={0}, captureFrozen={1}, receiverFrozen={2}, map={3}, age={4}ms, savedCamera=({5:F3},{6:F3},{7:F3}), liveCamera=({8:F3},{9:F3},{10:F3}), delta=({11:F3},{12:F3},{13:F3}), meshOrigin=({14:F3},{15:F3},{16:F3}), lookupOrigin=({17:F3},{18:F3},{19:F3}), screenOrigin=({20:F3},{21:F3},{22:F3}), cameraBasis=[{23}]",
                _cameraDiagnosticMode,
                _nativeCaptureDiagnosticFreeze,
                _terrainReceiverDiagnosticFreeze,
                _nativeShadowCaptureSequence,
                Math.Max(0L, now - _nativeShadowMapCaptureMs),
                _shadowMapCameraX, _shadowMapCameraY, _shadowMapCameraZ,
                currentCamera.X, currentCamera.Y, currentCamera.Z,
                deltaX, deltaY, deltaZ,
                _meshOriginX, _meshOriginY, _meshOriginZ,
                _meshOriginX - _shadowMapCameraX,
                _meshOriginY - _shadowMapCameraY,
                _meshOriginZ - _shadowMapCameraZ,
                _meshOriginX - currentCamera.X,
                _meshOriginY - currentCamera.Y,
                _meshOriginZ - currentCamera.Z,
                cameraBasis);
        }

        private void DrawNativeShadowReceiver(EntityPlayer player, IRenderAPI render)
        {
            if (_silhouetteReceiverProgram == null || _silhouetteReceiverMesh == null
                || _silhouetteFramebuffer == null || !_nativeShadowMapValid) return;

            IShaderProgram program = _silhouetteReceiverProgram;
            try
            {
                Vec3d currentCamera = player.CameraPos;
                LogNativeCameraDiagnostic(currentCamera, render);
                program.Use();
                program.UniformMatrix("projectionMatrix", render.CurrentProjectionMatrix);
                program.UniformMatrix("viewMatrix", render.CameraMatrixOriginf);

                float[] model = IdentityMatrix();
                model[12] = (float)(_meshOriginX - currentCamera.X);
                model[13] = (float)(_meshOriginY - currentCamera.Y);
                model[14] = (float)(_meshOriginZ - currentCamera.Z);
                program.UniformMatrix("modelMatrix", model);
                program.UniformMatrix("lightViewProjection", _lastLightViewProjection);
                // Reconstruct the exact capture-relative receiver coordinates in
                // double precision on the CPU. The current camera affects screen
                // placement only; it must not shift the lookup inside the depth map.
                program.Uniform("receiverShadowOrigin",
                    (float)(_meshOriginX - _shadowMapCameraX),
                    (float)(_meshOriginY - _shadowMapCameraY),
                    (float)(_meshOriginZ - _shadowMapCameraZ));
                program.Uniform("shadowOpacity", Math.Min(0.80f, _shadowOpacity * 1.35f));
                program.Uniform("shadowTexelSize",
                    1f / ShadowMapResolution, 1f / ShadowMapResolution);
                // Smaller bias keeps the projected silhouette attached to the
                // receiving surface instead of appearing detached above the floor.
                float mapSunY = float.IsNaN(_shadowMapSunY) ? 0.5f : _shadowMapSunY;
                float clampedSunY = Math.Max(0f, Math.Min(1f, mapSunY));
                // Small normal offset reduces acne; a low depth bias avoids the
                // detached "peter-panning" look on the receiving surface.
                float normalBias = 0.004f + (1f - clampedSunY) * 0.012f;
                float depthBias = 0.00008f + (1f - clampedSunY) * 0.00006f;
                program.Uniform("normalBias", normalBias);
                program.Uniform("depthBias", depthBias);
                if (!_loggedNativeBiasProbe)
                {
                    _api.Logger.Notification(
                        "[CARL Shadows] Native receiver bias: normal offset={0:F3} blocks, depth bias={1:F6}, receiver offset={2:F3}.",
                        normalBias, depthBias, SilhouetteReceiverHeightOffset);
                    _loggedNativeBiasProbe = true;
                }
                program.BindTexture2D("shadowMap", _silhouetteFramebuffer.DepthTextureId, 0);

                render.GLEnableDepthTest();
                render.GLDepthMask(false);
                render.GlToggleBlend(true, EnumBlendMode.Standard);
                render.RenderMesh(_silhouetteReceiverMesh);
                render.GlToggleBlend(false, EnumBlendMode.Standard);
                render.GLDepthMask(true);
                program.Stop();
            }
            catch (Exception exception)
            {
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
            MeshData meshData = _useVoxelTerrainShadows
                ? BuildTerrainMesh(build) : null;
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

            byte[] color = new byte[] { 2, 3, 2, 255 };
            for (int z = 0; z < GridSize; z++)
            {
                for (int x = 0; x < GridSize; x++)
                {
                    int index = z * GridSize + x;
                    int vertexBase = index * 4;
                    float edgeDistance = Math.Min(
                        Math.Min(x, GridSize - 1 - x),
                        Math.Min(z, GridSize - 1 - z));
                    color[3] = (byte)Math.Max(0, Math.Min(255,
                        (int)Math.Round(SmoothStep(0f, 3f, edgeDistance) * 255f)));

                    float x0 = x;
                    float z0 = z;
                    float y = build.SurfaceHeights[index]
                        + SilhouetteReceiverHeightOffset - (float)build.OriginY;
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
                if (!isReceiverBlock && block != null && block.Id != 0
                    && !IsMeshSilhouetteBlock(block))
                {
                    return true;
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
