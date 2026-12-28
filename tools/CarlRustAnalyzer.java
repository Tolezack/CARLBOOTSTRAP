package git.artdeell.dnbootstrap;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * Optional native Rust asset scanner. It does not rewrite game assets or replace the
 * managed Vintage Story engine; its report is used to prioritize later native ports.
 */
public final class CarlRustAnalyzer {
    private static volatile boolean loadAttempted;
    private static volatile boolean libraryLoaded;

    private CarlRustAnalyzer() {}

    private static synchronized void loadLibrary() throws IOException {
        if (loadAttempted) {
            if (!libraryLoaded) throw new IOException("Biblioteca Rust ARM64 não está disponível neste APK");
            return;
        }
        loadAttempted = true;
        try {
            System.loadLibrary("carlrust");
            libraryLoaded = true;
        } catch (UnsatisfiedLinkError | SecurityException e) {
            throw new IOException("Não foi possível carregar a biblioteca nativa Rust: " + e.getMessage(), e);
        }
    }

    private static native String nativeAnalyze(String gameDirectory);

    public static String analyze(File gameDirectory) throws IOException {
        if (gameDirectory == null || !gameDirectory.isDirectory()
                || !new File(gameDirectory, "assets").isDirectory()) {
            throw new IOException("Pasta do Vintage Story ou assets não encontrada");
        }
        loadLibrary();
        final String json;
        try {
            json = nativeAnalyze(gameDirectory.getCanonicalPath());
        } catch (UnsatisfiedLinkError e) {
            throw new IOException("A função de análise Rust não foi carregada: " + e.getMessage(), e);
        }
        if (json == null || json.trim().isEmpty())
            throw new IOException("O analisador Rust retornou uma resposta vazia");

        final JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (Exception e) {
            throw new IOException("Resposta inválida do analisador Rust", e);
        }
        String error = root.optString("error", "");
        if (!error.isEmpty()) throw new IOException(error);

        saveReport(gameDirectory, json);

        StringBuilder report = new StringBuilder();
        report.append("ANÁLISE NATIVA RUST • ARM64\n");
        report.append("Arquivos: ").append(root.optLong("fileCount")).append("\n");
        report.append("Volume verificado: ")
                .append(formatBytes(root.optLong("totalBytes"))).append("\n");
        report.append("Entradas ignoradas: ").append(root.optLong("skippedEntries"));
        if (root.optBoolean("truncated")) report.append(" • limite de segurança atingido");
        report.append("\n\nCATEGORIAS POR TAMANHO:\n");

        JSONObject categories = root.optJSONObject("categories");
        List<String> names = new ArrayList<>();
        if (categories != null) {
            Iterator<String> iterator = categories.keys();
            while (iterator.hasNext()) names.add(iterator.next());
        }
        Collections.sort(names, (a, b) -> Long.compare(
                categories.optJSONObject(b).optLong("bytes"),
                categories.optJSONObject(a).optLong("bytes")));
        for (String name : names) {
            JSONObject item = categories.optJSONObject(name);
            if (item == null) continue;
            report.append("• ").append(label(name)).append(": ")
                    .append(item.optLong("files")).append(" arquivos, ")
                    .append(formatBytes(item.optLong("bytes")))
                    .append("\n");
        }

        report.append("\nCANDIDATOS PARA INVESTIGAÇÃO EM RUST:\n");
        JSONArray recommendations = root.optJSONArray("recommendations");
        if (recommendations == null || recommendations.length() == 0) {
            report.append("• Nenhuma categoria ultrapassou os limites iniciais. Será necessário perfilar o jogo em execução.\n");
        } else {
            for (int i = 0; i < recommendations.length(); i++)
                report.append("• ").append(recommendations.optString(i)).append("\n");
        }
        report.append("\nEste protótipo apenas analisa. Nenhum asset foi convertido ou sobrescrito; "
                + "o motor do jogo continua sendo o Vintage Story original em .NET.");
        return report.toString();
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L)
            return String.format(Locale.US, "%.2f GiB", bytes / (1024.0 * 1024.0 * 1024.0));
        if (bytes >= 1024L * 1024L)
            return String.format(Locale.US, "%.1f MiB", bytes / (1024.0 * 1024.0));
        if (bytes >= 1024L)
            return String.format(Locale.US, "%.1f KiB", bytes / 1024.0);
        return bytes + " B";
    }

    private static String label(String key) {
        switch (key) {
            case "textures": return "Texturas e imagens";
            case "models": return "Modelos";
            case "audio": return "Áudio";
            case "shaders": return "Shaders";
            case "data": return "Dados e definições";
            case "managed": return "Bibliotecas executáveis .NET";
            case "archives": return "Arquivos compactados";
            default: return "Outros";
        }
    }

    private static void saveReport(File gameDirectory, String json) throws IOException {
        File instance = gameDirectory.getParentFile() == null
                ? null : gameDirectory.getParentFile().getParentFile();
        if (instance == null || !instance.isDirectory()) return;
        File temp = new File(instance, ".carlrust-analysis.json.tmp");
        File target = new File(instance, ".carlrust-analysis.json");
        Files.write(temp.toPath(), json.getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            temp.delete();
            throw new IOException("Não foi possível salvar o relatório Rust", e);
        }
    }
}
