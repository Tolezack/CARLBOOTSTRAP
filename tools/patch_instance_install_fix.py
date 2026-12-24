#!/usr/bin/env python3
"""Fix instance extraction lifecycle and automatically prepare the matching .NET runtime."""
from pathlib import Path
import argparse


def replace_one(path: Path, before: str, after: str):
    source = path.read_text('utf-8')
    n = source.count(before)
    if n != 1:
        raise RuntimeError(f'{path}: expected exactly one anchor, got {n}: {before[:110]!r}')
    path.write_text(source.replace(before, after, 1), 'utf-8')


def patch(root: Path):
    src = root/'app/src/main/java/git/artdeell/dnbootstrap'
    menu = src/'CarlMenuActivity.java'
    check = src/'AssetsCheckActivity.java'
    extractor = src/'assets/AssetsExtractor.java'
    for f in (menu, check, extractor):
        if not f.is_file():
            raise RuntimeError(f'Missing input: {f}')

    # Creating an instance must NOT start the extraction screen or use a previous task.
    replace_one(menu, '''                        CarlInstances.create(getFilesDir(),input.getText().toString());
                        refreshInstanceLabel();
                        startActivity(new Intent(this,AssetsCheckActivity.class));''',
        '''                        CarlInstances.create(getFilesDir(),input.getText().toString());
                        refreshInstanceLabel();
                        status.setText("Instância criada, vazia. Toque em JOGAR / INSTALAR "
                                + "para escolher o .tar.gz. A instalação antiga foi preservada.");''')

    # Pin an extraction to the instance selected WHEN the user selected the archive.
    replace_one(extractor, '''    private long totalSize;''',
        '''    private long totalSize;
    private final AppDirs targetDirs;
    private volatile String errorMessage;''')
    replace_one(extractor, '''        this.totalSize = gameSize;''',
        '''        this.totalSize = gameSize;
        this.targetDirs = new AppDirs(context.getFilesDir());''')
    replace_one(extractor, '''        }catch (Exception e) {
            Log.i("AssetsExtractor", "Extraction failed", e);
        }''',
        '''        }catch (Exception e) {
            String detail = e.getMessage();
            errorMessage = e.getClass().getSimpleName()
                    + (detail == null ? "" : ": " + detail);
            Log.e("AssetsExtractor", "Extraction failed", e);
            callProgressCallback();
        }''')
    replace_one(extractor, '''        AppDirs appDirs = new AppDirs(appContext.getFilesDir());''',
        '''        AppDirs appDirs = targetDirs;''')
    replace_one(extractor, '''    public double getProgress() {''',
        '''    /** Null when running or successful; non-null when extraction failed. */
    public String getErrorMessage() { return errorMessage; }

    public double getProgress() {''')
    replace_one(extractor, '''        ProgressCallback callback = Utils.getWeakReference(this.callback);
        callback.onProgressChanged();''',
        '''        ProgressCallback callback = Utils.getWeakReference(this.callback);
        if (callback != null) callback.onProgressChanged();''')

    # Avoid reconnecting an extraction from one instance to a different active instance.
    replace_one(check, '''import android.content.Intent;''',
        '''import android.content.Intent;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import java.io.IOException;''')
    replace_one(check, '''    private static AssetsExtractor extractorTask;''',
        '''    private static AssetsExtractor extractorTask;
    private static String extractorInstanceId;
    private boolean leaving;
    private boolean preparingRuntime;
    private ProgressDialog runtimeDialog;''')
    replace_one(check, '''        AppDirs appDirs = new AppDirs(getFilesDir());''',
        '''        try { CarlInstances.migrate(getFilesDir()); }
        catch (IOException e) { throw new IllegalStateException("Migration failed: " + e.getMessage(), e); }
        AppDirs appDirs = new AppDirs(getFilesDir());
        String activeInstance = CarlInstances.active(getFilesDir());
        if (extractorTask != null && !activeInstance.equals(extractorInstanceId)) {
            if (!extractorTask.progressComplete() && extractorTask.getErrorMessage() == null) {
                new AlertDialog.Builder(this)
                        .setTitle("Extração anterior em andamento")
                        .setMessage("Outra instância ainda está sendo instalada. Termine "
                                + "essa extração antes de trocar de jogo.")
                        .setPositiveButton("Voltar", (dialog, which) -> finish())
                        .setCancelable(false).show();
                return;
            }
            extractorTask.setCallback(null);
            extractorTask = null;
            extractorInstanceId = null;
        }''')
    replace_one(check, '''    private void fullExtract(Uri gameUri) {
        long gameSize''',
        '''    private void fullExtract(Uri gameUri) {
        if (gameUri == null) return; // Android picker cancelled: never unpack.
        long gameSize''')
    replace_one(check, '''        extractorTask = new AssetsExtractor(getApplicationContext(), gameUri, gameSize);
        connectExtractionTask();''',
        '''        extractorTask = new AssetsExtractor(getApplicationContext(), gameUri, gameSize);
        extractorInstanceId = CarlInstances.active(getFilesDir());
        connectExtractionTask();''')
    replace_one(check, '''        extractorTask = new AssetsExtractor(getApplicationContext(), null, 0);
        connectExtractionTask();''',
        '''        extractorTask = new AssetsExtractor(getApplicationContext(), null, 0);
        extractorInstanceId = CarlInstances.active(getFilesDir());
        connectExtractionTask();''')

    # Once the selected game's archive is ready, automatically download its required Bionic runtime.
    replace_one(check, '''    private void exit() {
        Intent intent = new Intent(this, MainActivity.class);
        startActivity(intent);
        finish();
        if(extractorTask != null) {
            extractorTask.setCallback(null);
            extractorTask = null;
        }
    }''',
        '''    private void exit() {
        if (leaving || preparingRuntime) return;
        final File gameDir = CarlInstances.gameDir(this);
        final CarlRuntimeSupport.Requirement requirement;
        try {
            requirement = CarlRuntimeSupport.readRequirement(gameDir);
        } catch (IOException e) {
            new AlertDialog.Builder(this).setTitle("Não foi possível identificar o .NET")
                    .setMessage(e.getMessage())
                    .setPositiveButton("Voltar ao menu", (d, w) -> {
                        startActivity(new Intent(this, CarlMenuActivity.class));
                        finish();
                    }).show();
            return;
        }

        preparingRuntime = true;
        runtimeDialog = ProgressDialog.show(this, "CARLBOOTSTRAP",
                "Verificando / baixando .NET " + requirement.channel()
                        + " ARM64/Bionic...", true, false);
        new Thread(() -> {
            String installed = null;
            String error = null;
            try {
                installed = CarlRuntimeInstaller.ensureRuntime(getFilesDir(), gameDir);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                android.util.Log.e("CARLBOOTSTRAP", "Automatic .NET installation failed", e);
            }
            final String resultVersion = installed;
            final String resultError = error;
            runOnUiThread(() -> {
                if (runtimeDialog != null) {
                    runtimeDialog.dismiss();
                    runtimeDialog = null;
                }
                preparingRuntime = false;
                if (resultError == null) {
                    launchGame();
                } else {
                    new AlertDialog.Builder(this).setTitle("Falha ao preparar .NET")
                            .setMessage(resultError + "\n\nConfira a conexão com a internet e o espaço livre.")
                            .setPositiveButton("Tentar novamente", (d, w) -> exit())
                            .setNegativeButton("Voltar ao menu", (d, w) -> {
                                startActivity(new Intent(this, CarlMenuActivity.class));
                                finish();
                            }).setCancelable(false).show();
                }
            });
        }, "CarlRuntimeDownload").start();
    }

    private void launchGame() {
        if (leaving) return;
        leaving = true;
        Intent intent = new Intent(this, MainActivity.class);
        startActivity(intent);
        finish();
        if (extractorTask != null) {
            extractorTask.setCallback(null);
            extractorTask = null;
        }
        extractorInstanceId = null;
    }''')
    replace_one(check, '''            if(extractorTask.progressComplete()) exit();''',
        '''            String error = extractorTask == null ? null : extractorTask.getErrorMessage();
            if (error != null) {
                assetsMessage.setText("Falha ao descompactar: " + error
                        + "\\nConfira espaço livre, integridade do .tar.gz e tente novamente.");
                extractionProgress.setVisibility(View.GONE);
                selectButton.setVisibility(View.VISIBLE);
                selectButton.setText("TENTAR NOVAMENTE");
                selectButton.setOnClickListener(v -> {
                    extractorTask.setCallback(null);
                    extractorTask = null;
                    extractorInstanceId = null;
                    recreate();
                });
                return;
            }
            if (extractorTask != null && extractorTask.progressComplete()) exit();''')
    print('CARLBOOTSTRAP: instance extraction errors are visible and .NET is prepared automatically.')
    print('The previous runtime stays in place until the new download is verified and extracted.')


if __name__ == '__main__':
    p=argparse.ArgumentParser()
    p.add_argument('upstream', type=Path)
    patch(p.parse_args().upstream.resolve())
