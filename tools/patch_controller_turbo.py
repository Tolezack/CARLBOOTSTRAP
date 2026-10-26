#!/usr/bin/env python3
"""Physical gamepad remapping and opt-in thermal-guarded CPU turbo.

Apply AFTER patch_smart_performance; not a touchscreen controller replacement.
No root, no SystemUI kill, no Vulkan/Zink and no runtime world DLL edits.
"""
import argparse
from pathlib import Path
import shutil


def once(path: Path, before: str, after: str):
    contents=path.read_text('utf-8')
    n=contents.count(before)
    if n!=1: raise RuntimeError(f'{path}: anchor count {n}, expected 1: {before[:130]}')
    path.write_text(contents.replace(before,after,1),'utf-8')


def patch(root: Path):
    java=root/'app/src/main/java/git/artdeell/dnbootstrap'
    menu=java/'CarlMenuActivity.java'
    settings=java/'CarlSettingsActivity.java'
    main=java/'MainActivity.java'
    manifest=root/'app/src/main/AndroidManifest.xml'
    for p in (menu,settings,main,manifest):
        if not p.exists(): raise RuntimeError('Missing preceding patch source '+str(p))
    for fname in ('CarlGamepad.java','CarlControllerSettingsActivity.java','CarlTurbo.java'):
        shutil.copyfile(Path(__file__).with_name(fname),java/fname)

    once(settings,
        '        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);',
        '''        text(col, "CONTROLES FÍSICOS", 18, 0xff63dfbf);
        button(col, "Detectar controle e configurar botões", () ->
                startActivity(new Intent(this, CarlControllerSettingsActivity.class)));
        text(col, "Bluetooth ou USB/OTG: Xbox, PlayStation e genéricos. "
                + "Toque numa função e aperte o botão do controle para associar. "
                + "O editor de controles da tela original permanece igual.", 13, Color.LTGRAY);
        text(col, "TURBO AGRESSIVO", 18, 0xff63dfbf);
        button(col, CarlTurbo.enabled(this) ? "Turbo agressivo: ATIVADO" : "Turbo agressivo: DESATIVADO", () -> {
            boolean next = !CarlTurbo.enabled(this);
            CarlTurbo.setEnabled(this,next);
            toast(next ? "Turbo ligado: proteção térmica automática. Reinicie o jogo." :
                    "Turbo desligado. Reinicie o jogo.");
            recreate();
        });
        text(col, "Prioriza o thread principal do jogo quando houver margem térmica. "
                + "Reduz automaticamente o impulso quando o Android indicar calor, "
                + "economia de bateria ou bateria baixa. Não resfria fisicamente, "
                + "não faz overclock e não garante mais FPS.", 13, Color.LTGRAY);
        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);''')

    # The menu already launches CarlSettingsActivity after earlier patches.
    once(menu,
        '        addButton(column, "ESCOLHER INSTÂNCIA", this::chooseInstance);',
        '''        addButton(column, "CONFIGURAR CONTROLE (USB / Bluetooth)", () ->
                startActivity(new Intent(this, CarlControllerSettingsActivity.class)));
        addButton(column, "ESCOLHER INSTÂNCIA", this::chooseInstance);''')
    once(menu,
        '    private void refreshInstanceLabel() {',
        '''    private android.hardware.input.InputManager carlPadManager;
    private android.hardware.input.InputManager.InputDeviceListener carlPadListener;
    private void carlDetectConnectedPads() {
        for(int id: android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice device = android.view.InputDevice.getDevice(id);
            if(device == null || !CarlGamepad.isController(device)) continue;
            String key="device_seen_"+CarlGamepad.identity(device);
            android.content.SharedPreferences pref=getSharedPreferences("carl_gamepad",MODE_PRIVATE);
            if(pref.getBoolean(key,false)) continue;
            pref.edit().putBoolean(key,true).apply();
            new AlertDialog.Builder(this).setTitle("Controle detectado")
                .setMessage(device.getName()+" conectado. Configurar agora?")
                .setNegativeButton("Depois",null)
                .setPositiveButton("Configurar",(d,w)->startActivity(
                    new Intent(this,CarlControllerSettingsActivity.class))).show();
            break;
        }
    }
    private void carlStartPadDetection() {
        if(carlPadManager == null) carlPadManager=(android.hardware.input.InputManager)
                getSystemService(android.content.Context.INPUT_SERVICE);
        if(carlPadManager!=null && carlPadListener==null) {
            carlPadListener=new android.hardware.input.InputManager.InputDeviceListener() {
                @Override public void onInputDeviceAdded(int id) { carlDetectConnectedPads(); }
                @Override public void onInputDeviceRemoved(int id) { }
                @Override public void onInputDeviceChanged(int id) { }
            };
            carlPadManager.registerInputDeviceListener(carlPadListener,new android.os.Handler(getMainLooper()));
        }
        carlDetectConnectedPads();
    }
    private void carlStopPadDetection() {
        if(carlPadManager!=null && carlPadListener!=null)
            carlPadManager.unregisterInputDeviceListener(carlPadListener);
        carlPadListener=null;
    }
    @Override protected void onPause() {
        carlStopPadDetection(); super.onPause();
    }

    private void refreshInstanceLabel() {''')
    once(menu,
        '        if (instanceLabel != null) refreshInstanceLabel();',
        '''        if (instanceLabel != null) refreshInstanceLabel();
        carlStartPadDetection();''')

    once(main,
        '    private TouchCharInput touchCharInput;',
        '''    private CarlGamepad carlGamepad;
    private TouchCharInput touchCharInput;''')
    once(main,
        '        controlLayout = findViewById(R.id.control_layout);',
        '''        controlLayout = findViewById(R.id.control_layout);
        carlGamepad = new CarlGamepad(this);
        CarlTurbo.start(this);''')
    once(main,
        '    public void kickstart() {',
        '''    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (carlGamepad != null && carlGamepad.key(event)) return true;
        return super.dispatchKeyEvent(event);
    }
    @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        if (carlGamepad != null && carlGamepad.motion(event)) return true;
        return super.dispatchGenericMotionEvent(event);
    }
    @Override protected void onPause() {
        if(carlGamepad != null) carlGamepad.pause();
        super.onPause();
    }
    @Override protected void onResume() {
        super.onResume();
        if(carlGamepad != null) carlGamepad.resume();
    }

    public void kickstart() {''')
    once(main,
        '''        try {
            DotnetStarter.kickstart(new AppDirs(getFilesDir()), new File(getApplicationInfo().nativeLibraryDir));''',
        '''        try {
            CarlTurbo.onGameThread();
            DotnetStarter.kickstart(new AppDirs(getFilesDir()), new File(getApplicationInfo().nativeLibraryDir));''')
    once(main,
        '''        CarlOptimization.stopWatch();
        CarlTelemetry.detach(this);''',
        '''        CarlOptimization.stopWatch();
        CarlTurbo.stop();
        if (carlGamepad != null) carlGamepad.pause();
        CarlTelemetry.detach(this);''')

    once(manifest,
        '''        <activity android:name=".CarlSettingsActivity"''',
        '''        <activity android:name=".CarlControllerSettingsActivity"
            android:label="CARLBOOTSTRAP Controles"
            android:exported="false" />
        <activity android:name=".CarlSettingsActivity"''')
    print('CARLBOOTSTRAP Controller + Turbo: physical input -> GLFW; thermal guard; controls overlay untouched')


if __name__=='__main__':
    ap=argparse.ArgumentParser();ap.add_argument('upstream',type=Path)
    patch(ap.parse_args().upstream.resolve())
