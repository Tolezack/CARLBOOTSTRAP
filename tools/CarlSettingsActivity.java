package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** Settings for display, graphics and automatic game-framework runtime setup. */
public final class CarlSettingsActivity extends Activity {
    private static final String PREF = "carl_perf";
    private TextView runtimeInfo;
    private Button runtimeButton;
    private Button importButton;
    private boolean installingRuntime = false;
    private boolean importingRuntime = false;
    private static final int PICK_RUNTIME = 2103;

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + .5f);
    }

    private SharedPreferences pref() {
        return getSharedPreferences(PREF, MODE_PRIVATE);
    }

    private void text(LinearLayout column, String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, dp(7), 0, dp(12));
        column.addView(view);
    }

    private Button button(LinearLayout column, String label, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(6);
        column.addView(button, params);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(Color.rgb(19, 26, 36));
        column.setPadding(dp(16), dp(20), dp(16), dp(24));
        scroll.addView(column);
        setContentView(scroll);

        text(column, "CARLBOOTSTRAP", 25, Color.WHITE);
        text(column, "Configurações • as alterações gráficas valem na próxima inicialização",
                14, Color.LTGRAY);
        text(column, "Instância: " + CarlInstances.name(
                getFilesDir(), CarlInstances.active(getFilesDir())), 14, 0xff63dfbf);

        text(column, "JANELA E TELA", 18, 0xff63dfbf);
        button(column, "Tela cheia / barras do Android", () -> {
            boolean next = !pref().getBoolean("fullscreen", true);
            pref().edit().putBoolean("fullscreen", next).apply();
            toast(next ? "Tela cheia ativada" : "Barras do Android visíveis");
        });
        button(column, "Usar área do recorte da câmera (notch)", () -> {
            boolean next = !pref().getBoolean("use_cutout", false);
            pref().edit().putBoolean("use_cutout", next).apply();
            toast(next ? "Recorte permitido" : "Recorte respeitado");
        });

        text(column, "RESOLUÇÃO E DESEMPENHO", 18, 0xff63dfbf);
        button(column, "Resolução interna (100% / 85% / 75%)", this::renderScale);
        button(column, "Perfil: qualidade 100%", () -> applyScale(1.0f));
        button(column, "Perfil: equilibrado 85%", () -> applyScale(.85f));
        button(column, "Perfil: econômico 75%", () -> applyScale(.75f));
        text(column, "A resolução reduz o tamanho do buffer SurfaceView. Não altera a qualidade "
                + "dos shaders do jogo. Distância de renderização, sombras, nuvens e FPS devem "
                + "ser ajustados no menu Graphics do Vintage Story.", 13, Color.LTGRAY);

        text(column, "MOTOR GRÁFICO", 18, 0xff63dfbf);
        button(column, "Selecionar motor gráfico", this::graphicsDialog);
        text(column, "ATIVO: OpenGL via ANGLE. Vulkan nativo e Zink precisam de bibliotecas "
                + "e integração próprias; não estão disponíveis neste APK.", 13, Color.LTGRAY);

        text(column, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);
        runtimeInfo = new TextView(this);
        runtimeInfo.setTextSize(14);
        runtimeInfo.setTextColor(Color.WHITE);
        runtimeInfo.setPadding(0, dp(8), 0, dp(12));
        column.addView(runtimeInfo);
        button(column, "Verificar instalação e runtime", this::updateRuntime);
        runtimeButton = button(column, "Baixar / preparar .NET compatível", this::prepareRuntime);
        text(column, "O launcher lê a versão exigida em Vintagestory.runtimeconfig.json e "
                + "seleciona o runtime ARM64/Bionic da mesma linha major.minor. Quando existe "
                + "pacote oficial, baixa da Microsoft e valida SHA-512. Para linhas antigas sem "
                + "pacote Bionic oficial, importe um runtime Android/Bionic compatível. "
                + "Linux ARM64 comum (glibc) nunca é usado.", 13, Color.LTGRAY);
        importButton = button(column, "Importar runtime Bionic local (.tar.gz)", this::pickRuntime);
        text(column, "Importação local é um recurso avançado: escolha somente um pacote confiável "
                + "compilado para Bionic/Android ARM64 e para a linha .NET mostrada acima. "
                + "A versão é validada antes de substituir qualquer runtime.", 13, Color.LTGRAY);

        button(column, "Voltar", this::finish);
        updateRuntime();
    }

    private void applyScale(float scale) {
        pref().edit().putFloat("render_scale", scale).apply();
        toast("Resolução: " + Math.round(scale * 100) + "% — reinicie o jogo");
    }

    private void renderScale() {
        final String[] names = {"100% (original)", "85% (equilibrado)", "75% (econômico)"};
        final float[] values = {1f, .85f, .75f};
        float value = pref().getFloat("render_scale", 1f);
        int selected = value < .8f ? 2 : value < .92f ? 1 : 0;
        new AlertDialog.Builder(this).setTitle("Resolução interna")
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    applyScale(values[which]);
                    dialog.dismiss();
                }).setNegativeButton("Cancelar", null).show();
    }

    private void graphicsDialog() {
        final String[] names = {"OpenGL via ANGLE (disponível)",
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
                }).setNegativeButton("Fechar", null).show();
    }

    private void updateRuntime() {
        File gameDir = CarlRuntimeSupport.gameDir(this);
        try {
            CarlRuntimeSupport.Requirement requirement =
                    CarlRuntimeSupport.readRequirement(gameDir);
            File runtime = CarlRuntimeSupport.runtime(getFilesDir(), requirement.major);
            String installed = CarlRuntimeSupport.installedVersion(runtime, requirement);
            runtimeInfo.setText("Jogo selecionado: .NET " + requirement.version
                    + "\nLinha exigida: .NET " + requirement.channel()
                    + "\nRuntime instalado: " + (installed == null ? "ausente / incompatível" : installed)
                    + "\nDownload: Microsoft Bionic quando disponível; importação local nos demais canais"
                    + "\n" + (installed == null
                        ? "O runtime será baixado automaticamente ao iniciar o jogo."
                        : "Runtime compatível detectado."));
            runtimeButton.setEnabled(!installingRuntime && !importingRuntime);
            importButton.setEnabled(!installingRuntime && !importingRuntime);
        } catch (IOException e) {
            runtimeInfo.setText("Jogo instalado: versão .NET ainda não identificada.\n"
                    + e.getMessage() + "\nImporte primeiro uma instalação do Vintage Story.");
            runtimeButton.setEnabled(false);
            importButton.setEnabled(false);
        }
    }

    private void prepareRuntime() {
        if (installingRuntime) return;
        final File gameDir = CarlRuntimeSupport.gameDir(this);
        final CarlRuntimeSupport.Requirement requirement;
        try {
            requirement = CarlRuntimeSupport.readRequirement(gameDir);
        } catch (IOException e) {
            new AlertDialog.Builder(this).setTitle("Versão do jogo não identificada")
                    .setMessage(e.getMessage()).setPositiveButton("OK", null).show();
            return;
        }

        installingRuntime = true;
        runtimeButton.setEnabled(false);
        importButton.setEnabled(false);
        ProgressDialog progress = ProgressDialog.show(this, "CARLBOOTSTRAP",
                "Verificando / preparando .NET " + requirement.channel()
                        + " ARM64/Bionic...", true, false);
        new Thread(() -> {
            String result = null;
            String error = null;
            try {
                result = CarlRuntimeInstaller.ensureRuntime(getFilesDir(), gameDir);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                android.util.Log.e("CARLBOOTSTRAP", "Runtime preparation failed", e);
            }
            final String installed = result;
            final String failure = error;
            runOnUiThread(() -> {
                progress.dismiss();
                installingRuntime = false;
                updateRuntime();
                new AlertDialog.Builder(this).setTitle("CARLBOOTSTRAP")
                        .setMessage(failure == null
                                ? "Runtime .NET " + installed + " validado e pronto. "
                                    + "A compatibilidade final do jogo ainda depende das bibliotecas nativas usadas por ele."
                                : "Não foi possível preparar o runtime: " + failure)
                        .setPositiveButton("OK", null).show();
            });
        }, "CarlRuntimeSettings").start();
    }

    private void pickRuntime() {
        if (installingRuntime || importingRuntime) return;
        final CarlRuntimeSupport.Requirement requirement;
        try {
            requirement = CarlRuntimeSupport.readRequirement(CarlRuntimeSupport.gameDir(this));
        } catch (IOException e) {
            new AlertDialog.Builder(this).setTitle("Versão do jogo não identificada")
                    .setMessage(e.getMessage()).setPositiveButton("OK", null).show();
            return;
        }

        new AlertDialog.Builder(this).setTitle("Importar runtime Bionic local")
                .setMessage("Selecione somente um .tar.gz de .NET " + requirement.channel()
                        + " compilado para Android/Bionic ARM64. Não use Linux ARM64/glibc. "
                        + "O pacote será validado contra a versão exigida pelo jogo antes da instalação.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Escolher arquivo", (dialog, which) -> {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivityForResult(intent, PICK_RUNTIME);
                }).show();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_RUNTIME || result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || importingRuntime || installingRuntime) return;

        final File gameDir = CarlRuntimeSupport.gameDir(this);
        importingRuntime = true;
        runtimeButton.setEnabled(false);
        importButton.setEnabled(false);
        ProgressDialog progress = ProgressDialog.show(this, "CARLBOOTSTRAP",
                "Validando e importando runtime Bionic...", true, false);
        new Thread(() -> {
            String version = null;
            String failure = null;
            try {
                InputStream stream = getContentResolver().openInputStream(uri);
                version = CarlRuntimeInstaller.importLocalRuntime(getFilesDir(), gameDir, stream);
            } catch (Exception e) {
                failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                android.util.Log.e("CARLBOOTSTRAP", "Local Bionic runtime import failed", e);
            }
            final String importedVersion = version;
            final String error = failure;
            runOnUiThread(() -> {
                progress.dismiss();
                importingRuntime = false;
                updateRuntime();
                new AlertDialog.Builder(this).setTitle("CARLBOOTSTRAP")
                        .setMessage(error == null
                                ? "Runtime .NET " + importedVersion
                                    + " importado e validado. A compatibilidade final do jogo "
                                    + "ainda depende das bibliotecas nativas."
                                : "Falha ao importar runtime: " + error)
                        .setPositiveButton("OK", null).show();
            });
        }, "CarlLocalRuntimeImport").start();
    }

    private void toast(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }
}
