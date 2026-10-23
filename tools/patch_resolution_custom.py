#!/usr/bin/env python3
"""Allow percentage presets with actual display dimensions and a custom SurfaceView buffer."""
from pathlib import Path
import argparse

def once(path, old, new):
    data=path.read_text('utf-8')
    if data.count(old)!=1:raise RuntimeError(f'{path}: expected once {old[:90]!r}, found {data.count(old)}')
    path.write_text(data.replace(old,new,1),'utf-8')

def patch(root):
    main=root/'app/src/main/java/git/artdeell/dnbootstrap/MainActivity.java'
    settings=root/'app/src/main/java/git/artdeell/dnbootstrap/CarlSettingsActivity.java'
    once(main,
        '''        if (carlRenderScale < 0.99f) {
            final float scale = Math.max(0.5f, Math.min(1.0f, carlRenderScale));''',
        '''        final android.content.SharedPreferences carlPrefsRes = getSharedPreferences("carl_perf", MODE_PRIVATE);
        final boolean useCustom = carlPrefsRes.getBoolean("use_custom", false);
        final int targetW = carlPrefsRes.getInt("custom_w", 1280);
        final int targetH = carlPrefsRes.getInt("custom_h", 720);
        if (useCustom || carlRenderScale < 0.99f) {
            final float scale = Math.max(0.5f, Math.min(1.0f, carlRenderScale));''')
    once(main,
        '''                    int bufW = Math.max(320, Math.round(viewW * scale));
                    int bufH = Math.max(180, Math.round(viewH * scale));''',
        '''                    int bufW = useCustom ? Math.max(320, Math.min(4096, targetW))
                            : Math.max(320, Math.round(viewW * scale));
                    int bufH = useCustom ? Math.max(180, Math.min(2160, targetH))
                            : Math.max(180, Math.round(viewH * scale));''')
    once(settings,'import android.widget.Button;', '''import android.widget.Button;
import android.widget.EditText;
import android.text.InputType;
import android.graphics.Point;''')
    once(settings,'''        button(col, "Perfil: econômico 75%", () -> applyScale(.75f));''',
         '''        button(col, "Perfil: econômico 75%", () -> applyScale(.75f));
        button(col, "Resolução personalizada (largura x altura)", this::customResolution);''')
    once(settings, '''        pref().edit().putFloat("render_scale", scale).apply();''',
         '''        pref().edit().putFloat("render_scale", scale).putBoolean("use_custom", false).apply();''')
    a=slice(None)
    start='''    private void renderScale() {
        final String[] names = {"100% (original)", "85% (equilibrado)", "75% (econômico)"};
        final float[] values = {1f, .85f, .75f};
        float v = pref().getFloat("render_scale", 1f);
        int selected = v < .8f ? 2 : v < .92f ? 1 : 0;
        new AlertDialog.Builder(this).setTitle("Resolução interna")
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    applyScale(values[which]); dialog.dismiss();
                }).setNegativeButton("Cancelar", null).show();
    }'''
    replacement='''    private Point physicalLandscapeSize() {
        Point p=new Point();
        getWindowManager().getDefaultDisplay().getRealSize(p);
        return new Point(Math.max(p.x,p.y),Math.min(p.x,p.y));
    }
    private void renderScale() {
        Point device = physicalLandscapeSize();
        final float[] values={1f,.85f,.75f};
        String[] names=new String[4];
        for(int i=0;i<3;i++) names[i]=Math.round(values[i]*100)+"% — "
                + Math.round(device.x*values[i])+" x "+Math.round(device.y*values[i]);
        names[3]="Personalizado (digitar tamanho)";
        float v=pref().getFloat("render_scale",1f);
        int selected = pref().getBoolean("use_custom",false)?3 : v<.80f?2:v<.92f?1:0;
        new AlertDialog.Builder(this).setTitle("Resolução interna — tela " + device.x+" x "+device.y)
                .setSingleChoiceItems(names,selected,(dialog,which)->{
                    dialog.dismiss();
                    if(which==3) customResolution();
                    else applyScale(values[which]);
                }).setNegativeButton("Cancelar",null).show();
    }
    private void customResolution() {
        Point device=physicalLandscapeSize();
        LinearLayout inputs=new LinearLayout(this);
        inputs.setOrientation(LinearLayout.VERTICAL);
        inputs.setPadding(dp(16),dp(8),dp(16),dp(8));
        EditText w=new EditText(this), h=new EditText(this);
        w.setHint("Largura em pixels");h.setHint("Altura em pixels");
        w.setInputType(InputType.TYPE_CLASS_NUMBER);h.setInputType(InputType.TYPE_CLASS_NUMBER);
        w.setText(String.valueOf(pref().getInt("custom_w",device.x)));
        h.setText(String.valueOf(pref().getInt("custom_h",device.y)));
        inputs.addView(w);inputs.addView(h);
        new AlertDialog.Builder(this).setTitle("Resolução personalizada")
                .setMessage("Tela física: "+device.x+" x "+device.y
                        +". Tamanhos fora da proporção poderão ficar esticados. Reinicie o jogo.")
                .setView(inputs).setNegativeButton("Cancelar",null)
                .setPositiveButton("Salvar",(d,which)->{
                    try {
                        int width=Integer.parseInt(w.getText().toString());
                        int height=Integer.parseInt(h.getText().toString());
                        if(width<320 || width>4096 || height<180 || height>2160) {
                            toast("Limite: 320–4096 x 180–2160 pixels"); return;
                        }
                        pref().edit().putInt("custom_w",width).putInt("custom_h",height)
                                .putBoolean("use_custom",true).apply();
                        toast("Nova resolução: "+width+" x "+height+" (reinicie o jogo)");
                    } catch(NumberFormatException ex){toast("Digite largura e altura válidas");}
                }).show();
    }'''
    once(settings,start,replacement)
    print('Resolution menu: 100/85/75% computed from real display, plus custom WxH')
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('upstream',type=Path);patch(p.parse_args().upstream.resolve())
