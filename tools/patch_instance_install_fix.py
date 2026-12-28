#!/usr/bin/env python3
"""Fix new-instance auto-unpacking, frozen extraction errors, and .NET10 launch guard.

Apply after all preceding CARLBOOTSTRAP patches. Source edits are intentionally
narrow and fail loudly when Temder/dnbootstrap changes upstream APIs.
"""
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
    replace_one(menu, '''                        String engine = engineGroup.getCheckedRadioButtonId() == rustOption.getId()
                                ? CarlInstances.ENGINE_RUST : CarlInstances.ENGINE_DOTNET;
                        CarlInstances.create(getFilesDir(), input.getText().toString(), engine);
                        refreshInstanceLabel();
                        startActivity(new Intent(this, AssetsCheckActivity.class));''',
        '''                        String engine = engineGroup.getCheckedRadioButtonId() == rustOption.getId()
                                ? CarlInstances.ENGINE_RUST : CarlInstances.ENGINE_DOTNET;
                        CarlInstances.create(getFilesDir(), input.getText().toString(), engine);
                        refreshInstanceLabel();
                        showPage(PAGE_INSTALLS);
                        status.setText(engine.equals("rust")
                                ? "Instância criada, vazia. Rust experimental selecionado. Importe o jogo e analise os assets."
                                : "Instância criada, vazia. Motor padrão .NET selecionado. Importe o pacote do jogo.");''')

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

    # The old static extractorTask could connect a new instance to another
    # instance's unfinished extraction. Block the switch rather than mixing paths.
    replace_one(check, '''import android.content.Intent;''',
        '''import android.content.Intent;
import android.app.AlertDialog;''')
    replace_one(check, '''    private static AssetsExtractor extractorTask;''',
        '''    private static AssetsExtractor extractorTask;
    private static String extractorInstanceId;
    private boolean leaving;''')
    replace_one(check, '''        AppDirs appDirs = new AppDirs(getFilesDir());''',
        '''        AppDirs appDirs = new AppDirs(getFilesDir());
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
    replace_one(check, '''    private void exit() {
        Intent intent = new Intent(this, MainActivity.class);''',
        '''    private void exit() {
        if (leaving) return;
        leaving = true;
        int major = CarlRuntimeSupport.requiredMajor(CarlInstances.gameDir(this));
        if (major >= 10 && !CarlRuntimeSupport.hasRequiredLibraries(
                CarlRuntimeSupport.runtime(this, 10), 10)) {
            if (extractorTask != null) extractorTask.setCallback(null);
            extractorTask = null;
            extractorInstanceId = null;
            new AlertDialog.Builder(this).setTitle("Vintage Story 1.22.x precisa de .NET 10")
                    .setMessage("Os arquivos do jogo foram importados. Porém este APK não "
                            + "inclui um runtime .NET 10 Android ARM64/Bionic verificado. "
                            + "Não é possível iniciar esta versão com o runtime .NET 8.")
                    .setNegativeButton("Menu", (d, which) -> {
                        startActivity(new Intent(this, CarlMenuActivity.class));
                        finish();
                    })
                    .setPositiveButton("Configurações", (d, which) -> {
                        startActivity(new Intent(this, CarlSettingsActivity.class));
                        finish();
                    })
                    .setCancelable(false).show();
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);''')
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
    print('CARLBOOTSTRAP: instance creation now stays on menu; extraction errors visible; .NET10 guard applied.')


if __name__ == '__main__':
    p=argparse.ArgumentParser()
    p.add_argument('upstream', type=Path)
    patch(p.parse_args().upstream.resolve())
