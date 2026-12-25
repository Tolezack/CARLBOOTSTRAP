#!/usr/bin/env python3
"""Installable graphics UI. Only signed, pinned backend APK updates; no fake drivers."""
from pathlib import Path
import argparse, shutil

def once(p,old,new):
    s=p.read_text('utf-8');n=s.count(old)
    if n!=1:raise RuntimeError(f'{p}: expected one graphics anchor, found {n}')
    p.write_text(s.replace(old,new,1),'utf-8')

def patch(root):
    java=root/'app/src/main/java/git/artdeell/dnbootstrap'
    shutil.copy2(Path(__file__).with_name('CarlGraphicsPackages.java'), java/'CarlGraphicsPackages.java')
    asset=root/'app/src/main/assets/carl_graphics_catalog.json'
    asset.parent.mkdir(parents=True,exist_ok=True)
    shutil.copy2(Path(__file__).with_name('carl_graphics_catalog.json'), asset)
    settings=java/'CarlSettingsActivity.java'
    once(settings,
        '''        final String[] names = {"OpenGL via ANGLE (disponível)",
                "Vulkan via ANGLE (não integrado)", "Zink / Mesa Vulkan (não integrado)"};
        new AlertDialog.Builder(this).setTitle("Motor gráfico")
                .setItems(names, (dialog, which) -> {
                    if (which == 0) {
                        toast("ANGLE/OpenGL ativo");
                    } else {
                        new AlertDialog.Builder(this).setTitle("Motor ainda indisponível")
                                .setMessage("Esse backend necessita bibliotecas ARM64 compatíveis, "
                                        + "seleção de dispositivo e configuração do EGL/Vulkan no host. "
                                        + "Selecioná-lo agora não faria o jogo usar esse motor.")
                                .setPositiveButton("OK", null).show();
                    }
                }).setNegativeButton("Fechar", null).show();''',
        '''        final String[] ids={"angle_gl","angle_vulkan","zink"};
        String[] names=new String[ids.length];
        for(int n=0;n<ids.length;n++) names[n]=CarlGraphicsPackages.display(ids[n])
                +(CarlGraphicsPackages.bundled(this,ids[n])?" (bibliotecas detectadas)":" (ver repositório)");
        new AlertDialog.Builder(this).setTitle("Motor gráfico")
                .setItems(names,(d,which)->CarlGraphicsPackages.choose(this,ids[which]))
                .setNegativeButton("Fechar",null).show();''')
    once(settings,
        '''        text(col, "ATIVO: OpenGL via ANGLE. Vulkan nativo e Zink precisam de bibliotecas "
                + "e integração próprias; não estão disponíveis neste APK.", 13, Color.LTGRAY);''',
        '''        text(col, "Solicitado: " + CarlGraphicsPackages.display(CarlGraphicsPackages.requested(this))
                + "\\nVulkan/Zink requerem uma atualização APK assinada com bibliotecas funcionais."
                + "\\nO backend efetivo deve ser confirmado pelos logs EGL/Vulkan.",
                13, Color.LTGRAY);''')
    manifest=root/'app/src/main/AndroidManifest.xml'
    once(manifest, '''    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />''',
         '''    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />''')
    once(manifest,'''        <activity android:name=".ManageDataActivity" android:exported="true"/>''',
         '''        <provider android:name="androidx.core.content.FileProvider"
            android:authorities="${applicationId}.carlupdates"
            android:grantUriPermissions="true" android:exported="false">
            <meta-data android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/carl_update_paths" />
        </provider>
        <activity android:name=".ManageDataActivity" android:exported="true"/>''')
    xml=root/'app/src/main/res/xml/carl_update_paths.xml'
    xml.parent.mkdir(parents=True,exist_ok=True)
    xml.write_text('''<?xml version="1.0" encoding="utf-8"?>
<paths xmlns:android="http://schemas.android.com/apk/res/android">
    <cache-path name="verified_updates" path="carl_updates/" />
</paths>
''','utf-8')
    print('Graphics installer UI: optional verified same-package APK update; no unverified .so downloads')

if __name__=='__main__':
    ap=argparse.ArgumentParser();ap.add_argument('upstream',type=Path);patch(ap.parse_args().upstream.resolve())
