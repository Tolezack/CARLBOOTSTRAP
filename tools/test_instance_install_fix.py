#!/usr/bin/env python3
"""Tests for narrow patch anchors and output on a dnbootstrap-shaped fixture."""
from pathlib import Path
from tempfile import TemporaryDirectory
import sys
sys.path.insert(0, str(Path(__file__).parent))
import patch_instance_install_fix

with TemporaryDirectory() as tmp:
    root=Path(tmp)
    src=root/'app/src/main/java/git/artdeell/dnbootstrap'
    (src/'assets').mkdir(parents=True)
    (src/'CarlMenuActivity.java').write_bytes(Path(__file__).with_name('CarlMenuActivity.java').read_bytes())
    (src/'AssetsCheckActivity.java').write_text('''package git.artdeell.dnbootstrap;
import android.content.Intent;
import java.io.IOException;
public class AssetsCheckActivity {
    private static AssetsExtractor extractorTask;
    protected void onCreate() {
        try { CarlInstances.migrate(getFilesDir()); }
        catch (IOException e) { throw new IllegalStateException("Migration failed: " + e.getMessage(), e); }
        AppDirs appDirs = new AppDirs(getFilesDir());
    }
    private void fullExtract(Uri gameUri) {
        long gameSize = IOUtil.getFileSize(getContentResolver(), gameUri);
        extractorTask = new AssetsExtractor(getApplicationContext(), gameUri, gameSize);
        connectExtractionTask();
    }
    private void componentsOnlyExtract() {
        extractorTask = new AssetsExtractor(getApplicationContext(), null, 0);
        connectExtractionTask();
    }
    private void exit() {
        Intent intent = new Intent(this, MainActivity.class);
    }
    public void onProgressChanged() {
        runOnUiThread(()->{
            extractionProgress.setProgress((int) (extractorTask.getProgress() * extractionProgress.getMax()));
            if(extractorTask.progressComplete()) exit();
        });
    }
}''')
    (src/'assets/AssetsExtractor.java').write_text('''package git.artdeell.dnbootstrap.assets;
public class AssetsExtractor {
    private long totalSize;
    public AssetsExtractor(Context context, Uri gameUri, long gameSize) {
        this.appContext = context;
        this.gameUri = gameUri;
        this.totalSize = gameSize;
    }
    public void run() {
        try {
            runCatching();
        }catch (Exception e) {
            Log.i("AssetsExtractor", "Extraction failed", e);
        }
    }
    private void runCatching() throws Exception {
        AppDirs appDirs = new AppDirs(appContext.getFilesDir());
    }
    public double getProgress() {
        return 0.5;
    }
    private void callProgressCallback() {
        ProgressCallback callback = Utils.getWeakReference(this.callback);
        callback.onProgressChanged();
    }
}''')
    patch_instance_install_fix.patch(root)
    menu=(src/'CarlMenuActivity.java').read_text()
    check=(src/'AssetsCheckActivity.java').read_text()
    ext=(src/'assets/AssetsExtractor.java').read_text()
    assert 'Instância criada, vazia' in menu
    assert 'engineGroup.getCheckedRadioButtonId() == rustOption.getId()' in menu
    assert 'CarlInstances.create(getFilesDir(), input.getText().toString(), engine)' in menu
    assert 'showPage(PAGE_INSTALLS);' in menu
    assert 'startActivity(new Intent(this,AssetsCheckActivity.class))' not in menu
    assert 'if (gameUri == null) return' in check
    assert 'Outra instância ainda está sendo instalada' in check
    assert 'Vintage Story 1.22.x precisa de .NET 10' in check
    assert 'Falha ao descompactar' in check
    assert 'AppDirs appDirs = targetDirs;' in ext
    assert 'getErrorMessage' in ext
    assert 'if (callback != null)' in ext
    print('OK: instance import bug, error display, instance isolation, .NET10 guard')
