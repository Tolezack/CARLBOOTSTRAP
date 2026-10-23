#!/usr/bin/env python3
"""CARLBOOTSTRAP: expose the *existing* dnbootstrap data through Android SAF.

The upstream dnbootstrap project already has a DocumentsProvider backed by
getFilesDir(), so this patch adds a safe user-facing shortcut and changes the
provider authority to avoid collisions with another installed dnbootstrap.
No proprietary game contents or upstream sources are distributed here.
"""
from pathlib import Path
import argparse
import re

APP_ID = 'org.carlbootstrap.arm64test'  # Must match prepare_upstream.py
NEW_AUTHORITY = APP_ID + '.documents'

ACTIVITY = r'''package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.graphics.Color;
import android.graphics.Typeface;

import java.io.File;

import git.artdeell.dnbootstrap.utils.Utils;

/** File access shortcut for the game's existing private data via the system SAF. */
public final class FileAccessActivity extends Activity {
    private static final String AUTHORITY = "org.carlbootstrap.arm64test.documents";
    private int dp(int value) {
        return (int) (getResources().getDisplayMetrics().density * value + 0.5f);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(20), dp(30), dp(20), dp(24));
        column.setBackgroundColor(Color.rgb(20, 26, 31));
        scroll.addView(column);

        TextView title = new TextView(this);
        title.setText("CARLBOOTSTRAP Arquivos");
        title.setTextSize(24);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.WHITE);
        column.addView(title);

        TextView description = new TextView(this);
        description.setText("Edite os arquivos da instalação sem extrair o jogo de novo. "
                + "Use um gerenciador compatível com o seletor de arquivos do Android (SAF). "
                + "Evite modificar os arquivos enquanto o jogo estiver aberto.");
        description.setTextColor(Color.LTGRAY);
        description.setTextSize(15);
        description.setPadding(0, dp(12), 0, dp(18));
        column.addView(description);

        File game = new File(getFilesDir(), "vs/vintagestory");
        File data = new File(getFilesDir(), "home/.config/VintagestoryData");
        addButton(column, "Abrir jogo / assets / DLLs", () -> openFolder(game));
        addButton(column, "Abrir dados / Mods / saves", () -> openFolder(data));
        addButton(column, "Abrir pasta completa do CARLBOOTSTRAP", () -> openFolder(getFilesDir()));
        addButton(column, "Abrir pelo seletor de arquivos do Android", this::openSystemPicker);

        TextView note = new TextView(this);
        note.setText("As alterações feitas nessas pastas são usadas diretamente pelo jogo. "
                + "Alguns gerenciadores Samsung podem não editar pastas SAF; tente o app "
                + "Arquivos do sistema ou outro gerenciador com suporte a SAF.");
        note.setTextColor(Color.LTGRAY);
        note.setPadding(0, dp(20), 0, 0);
        column.addView(note);
        setContentView(scroll);
    }

    private void addButton(LinearLayout parent, String text, Runnable callback) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(text);
        button.setOnClickListener(v -> callback.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(10);
        parent.addView(button, params);
    }

    private void openFolder(File file) {
        if (!file.exists() || !file.isDirectory()) {
            Toast.makeText(this, "Pasta ainda não existe. Importe o jogo primeiro.", Toast.LENGTH_LONG).show();
            return;
        }
        Uri uri = DocumentsContract.buildDocumentUri(AUTHORITY, file.getAbsolutePath());
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            openSystemPicker(uri);
        }
    }

    private void openSystemPicker() {
        Uri uri = DocumentsContract.buildDocumentUri(AUTHORITY, getFilesDir().getAbsolutePath());
        openSystemPicker(uri);
    }

    private void openSystemPicker(Uri uri) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, uri);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "Abra o app Arquivos e selecione CARLBOOTSTRAP no menu lateral.",
                    Toast.LENGTH_LONG).show();
        }
    }
}
'''


def patch(root: Path):
    values = root / 'app/src/main/res/values/strings.xml'
    manifest = root / 'app/src/main/AndroidManifest.xml'
    java_file = root / 'app/src/main/java/git/artdeell/dnbootstrap/FileAccessActivity.java'
    for f in (values, manifest):
        if not f.is_file():
            raise RuntimeError(f'Upstream changed: missing {f}')

    s = values.read_text(encoding='utf-8')
    match = re.search(r'<string name="storageProviderAuthorities">([^<]+)</string>', s)
    if not match:
        raise RuntimeError('No existing storageProviderAuthorities; upstream provider changed')
    s = s.replace(match.group(0), f'<string name="storageProviderAuthorities">{NEW_AUTHORITY}</string>', 1)
    values.write_text(s, encoding='utf-8')

    s = manifest.read_text(encoding='utf-8')
    provider = 'android:name=".io.FolderProvider"'
    if provider not in s:
        raise RuntimeError('dnbootstrap DocumentsProvider not present in manifest')
    anchor = '        <activity android:name=".ManageDataActivity" android:exported="true"/>'
    if s.count(anchor) != 1:
        raise RuntimeError('Upstream ManageDataActivity entry changed; inspect manifest')
    extra = '''        <activity android:name=".FileAccessActivity"
            android:label="CARLBOOTSTRAP Arquivos" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>'''
    s = s.replace(anchor, anchor + '\n' + extra, 1)
    manifest.write_text(s, encoding='utf-8')

    java_file.parent.mkdir(parents=True, exist_ok=True)
    java_file.write_text(ACTIVITY, encoding='utf-8')
    print('CARLBOOTSTRAP SAF: FileAccessActivity shortcut added.')
    print('Authority:', NEW_AUTHORITY)
    print('No game files were moved or duplicated; game data remains in getFilesDir().')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('upstream', type=Path)
    patch(parser.parse_args().upstream.resolve())
