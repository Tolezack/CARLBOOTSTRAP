package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;

/** Self-contained launcher settings; unsupported graphics backends are not selectable. */
public final class CarlSettingsActivity extends Activity {
    private static final int PICK_NET10 = 2103;
    private static final long MAX_EXTRACTED = 1500L * 1024L * 1024L;
    private static final int MAX_FILES = 20000;
    private final String PREF = "carl_perf";
    private TextView runtimeInfo, graphicsInfo;
    private Button net10Button;
    private boolean importing = false;

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + .5f); }
    private SharedPreferences pref() { return getSharedPreferences(PREF, MODE_PRIVATE); }
    private void text(LinearLayout col, String value, int size, int color) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setPadding(0, dp(7), 0, dp(12)); col.addView(t);
    }
    private Button button(LinearLayout col, String label, Runnable click) {
        Button b = new Button(this); b.setAllCaps(false); b.setText(label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(6); col.addView(b, lp); b.setOnClickListener(v -> click.run());
        return b;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(Color.rgb(19, 26, 36)); col.setPadding(dp(16), dp(20), dp(16), dp(24));
        scroll.addView(col); setContentView(scroll);
        text(col, "CARLBOOTSTRAP", 25, Color.WHITE);
        text(col, "Configurações • as alterações gráficas valem na próxima inicialização", 14, Color.LTGRAY);
        text(col, "Instância: " + CarlInstances.name(getFilesDir(), CarlInstances.active(getFilesDir())), 14, 0xff63dfbf);
        text(col, "JANELA E TELA", 18, 0xff63dfbf);
        button(col, "Tela cheia / barras do Android", () -> {
            boolean next = !pref().getBoolean("fullscreen", true);
            pref().edit().putBoolean("fullscreen", next).apply();
            toast(next ? "Tela cheia ativada" : "Barras do Android visíveis");
        });
        button(col, "Usar área do recorte da câmera (notch)", () -> {
            boolean next = !pref().getBoolean("use_cutout", false);
            pref().edit().putBoolean("use_cutout", next).apply();
            toast(next ? "Recorte permitido" : "Recorte respeitado");
        });
        text(col, "RESOLUÇÃO E DESEMPENHO", 18, 0xff63dfbf);
        button(col, "Resolução interna (100% / 85% / 75%)", this::renderScale);
        button(col, "Perfil: qualidade 100%", () -> applyScale(1.0f));
        button(col, "Perfil: equilibrado 85%", () -> applyScale(.85f));
        button(col, "Perfil: econômico 75%", () -> applyScale(.75f));
        text(col, "A resolução reduz o tamanho do buffer SurfaceView. Não altera a qualidade dos "
                + "shaders do jogo. Distância de renderização, sombras, nuvens e FPS devem ser "
                + "ajustados no menu Graphics do Vintage Story.", 13, Color.LTGRAY);
        text(col, "MOTOR GRÁFICO", 18, 0xff63dfbf);
        button(col, "Selecionar motor gráfico", this::graphicsDialog);
        graphicsInfo = new TextView(this); graphicsInfo.setTextSize(13);
        graphicsInfo.setTextColor(Color.LTGRAY); col.addView(graphicsInfo);
        graphicsInfo.setText("ATIVO: OpenGL via ANGLE. Vulkan nativo e Zink precisam de "
                + "bibliotecas e integração próprias; não estão disponíveis neste APK.");
        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);
        runtimeInfo = new TextView(this); runtimeInfo.setTextSize(14);
        runtimeInfo.setTextColor(Color.WHITE); runtimeInfo.setPadding(0, dp(8), 0, dp(12));
        col.addView(runtimeInfo);
        button(col, "Verificar instalação e runtime", this::updateRuntime);
        net10Button = button(col, "Importar runtime .NET 10 ARM64 Android (.tgz) — experimental", this::pickRuntime10);
        text(col, "Somente um runtime adaptado para Android/Bionic serve. O pacote Linux ARM64 "
                + "comum da Microsoft não é compatível. A validação ELF não garante funcionamento "
                + "de todas as bibliotecas ou suporte gráfico ao 1.22.7.", 13, Color.LTGRAY);
        button(col, "Voltar", this::finish);
        updateRuntime();
    }
    private void applyScale(float scale) {
        pref().edit().putFloat("render_scale", scale).apply();
        toast("Resolução: " + Math.round(scale * 100) + "% — reinicie o jogo");
    }
    private void renderScale() {
        final String[] names = {"100% (original)", "85% (equilibrado)", "75% (econômico)"};
        final float[] values = {1f, .85f, .75f};
        float v = pref().getFloat("render_scale", 1f);
        int selected = v < .8f ? 2 : v < .92f ? 1 : 0;
        new AlertDialog.Builder(this).setTitle("Resolução interna")
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    applyScale(values[which]); dialog.dismiss();
                }).setNegativeButton("Cancelar", null).show();
    }
    private void graphicsDialog() {
        final String[] names = {"OpenGL via ANGLE (disponível)",
                "Vulkan via ANGLE (não integrado)", "Zink / Mesa Vulkan (não integrado)"};
        new AlertDialog.Builder(this).setTitle("Motor gráfico")
                .setItems(names, (d, which) -> {
                    if (which == 0) toast("ANGLE/OpenGL ativo");
                    else new AlertDialog.Builder(this)
                            .setTitle("Motor ainda indisponível")
                            .setMessage("Esse backend necessita bibliotecas ARM64 compatíveis, "
                                    + "seleção de dispositivo e configuração do EGL/Vulkan no host. "
                                    + "Selecioná-lo agora não faria o jogo usar esse motor.")
                            .setPositiveButton("OK", null).show();
                }).setNegativeButton("Fechar", null).show();
    }
    private void updateRuntime() {
        int major = CarlRuntimeSupport.requiredMajor(CarlRuntimeSupport.gameDir(this));
        boolean net8 = CarlRuntimeSupport.hasRequiredLibraries(CarlRuntimeSupport.runtime(this,8),8);
        boolean net10 = CarlRuntimeSupport.hasRequiredLibraries(CarlRuntimeSupport.runtime(this,10),10);
        runtimeInfo.setText("Jogo instalado: " + (major < 0 ? "versão .NET não identificada" : ".NET " + major)
                + "\n.NET 8 ARM64: " + (net8 ? "arquivos detectados" : "não detectado")
                + "\n.NET 10 ARM64: " + (net10 ? "arquivos detectados (não testados)" : "ausente")
                + "\n" + (major >= 10 ?
                  (net10 ? "Tentativa experimental permitida; podem faltar libs/GLFW compatíveis." :
                  "1.22.x exige port .NET 10 Android, que NÃO acompanha este APK.") :
                  "A versão 1.21.x continua usando o runtime 8 existente."));
    }
    private void pickRuntime10() {
        if (importing) return;
        new AlertDialog.Builder(this).setTitle("Runtime experimental")
                .setMessage("Selecione apenas um pacote .tgz de .NET 10 compilado especificamente "
                        + "para Android ARM64/Bionic, de procedência confiável. Não use o tar.gz "
                        + "Linux ARM64 padrão. O jogo 1.22.7 ainda não foi validado.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Escolher arquivo", (d,w) -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivityForResult(i, PICK_NET10);
                }).show();
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_NET10 || result != RESULT_OK || data == null || importing) return;
        Uri uri = data.getData(); if (uri == null) return;
        importing = true; net10Button.setEnabled(false);
        new Thread(() -> {
            String error = null;
            try { extractRuntime10(uri); } catch (Exception e) { error = e.getMessage(); }
            final String message = error == null ? "Arquivos ARM64 detectados. O runtime ainda precisa ser testado ao iniciar o jogo." :
                    "Falha ao importar: " + error;
            runOnUiThread(() -> {
                importing = false; net10Button.setEnabled(true); updateRuntime();
                new AlertDialog.Builder(this).setTitle("CARLBOOTSTRAP")
                        .setMessage(message).setPositiveButton("OK", null).show();
            });
        }, "CarlRuntimeImport").start();
    }
    private void extractRuntime10(Uri uri) throws IOException {
        File base = getFilesDir(), staging = new File(base, "dotnet-runtime10-staging");
        if (staging.exists()) deleteTree(staging);
        if (!staging.mkdirs()) throw new IOException("Não foi possível criar a pasta temporária");
        long total = 0; int entries = 0;
        try {
            try (InputStream raw = getContentResolver().openInputStream(uri)) {
                if (raw == null) throw new IOException("Arquivo não pôde ser aberto");
                try (TarArchiveInputStream tar = new TarArchiveInputStream(new GZIPInputStream(raw))) {
                    TarArchiveEntry e;
                    while ((e = tar.getNextEntry()) != null) {
                        if (++entries > MAX_FILES) throw new IOException("Arquivo contém entradas demais");
                        if (!e.isDirectory() && !e.isFile()) throw new IOException("Links não são permitidos");
                        String name = e.getName();
                        while (name.startsWith("./")) name = name.substring(2);
                        if (name.isEmpty() && e.isDirectory()) continue;
                        if (name.startsWith("/") || name.indexOf('\\') >= 0) throw new IOException("Caminho inválido");
                        File dest = new File(staging, name);
                        String canonical = staging.getCanonicalPath() + File.separator;
                        if (!dest.getCanonicalPath().startsWith(canonical)) throw new IOException("Saída da pasta de runtime");
                        if (e.isDirectory()) {
                            if (!dest.isDirectory() && !dest.mkdirs()) throw new IOException("Pasta inválida");
                        } else {
                            File parent = dest.getParentFile();
                            if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Falha ao criar pasta");
                            try (FileOutputStream out = new FileOutputStream(dest)) {
                                byte[] buf = new byte[64*1024]; int n;
                                while ((n = tar.read(buf)) > 0) {
                                    total += n; if (total > MAX_EXTRACTED) throw new IOException("Limite de 1,5 GB excedido");
                                    out.write(buf, 0, n);
                                }
                            }
                        }
                    }
                }
            }
            if (!CarlRuntimeSupport.hasRequiredLibraries(staging, 10))
                throw new IOException("Pacote sem hostfxr/coreclr .NET 10 ELF ARM64 na raiz esperada");
            File target = new File(base, "dotnet-runtime10");
            File old = new File(base, "dotnet-runtime10-old");
            if (old.exists()) deleteTree(old);
            if (target.exists() && !target.renameTo(old)) throw new IOException("Não foi possível preservar runtime antigo");
            if (!staging.renameTo(target)) {
                if (old.exists()) old.renameTo(target);
                throw new IOException("Não foi possível instalar runtime");
            }
            if (old.exists()) deleteTree(old);
        } finally {
            if (staging.exists()) deleteTree(staging);
        }
    }
    private void deleteTree(File f) throws IOException {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteTree(c);
        }
        if (f.exists() && !f.delete()) throw new IOException("Não foi possível limpar " + f.getName());
    }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }
}
