package git.artdeell.dnbootstrap;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Uploads one latest diagnostic report to a fixed path in the private
 * CARLBOOTSTRAP repository. Credentials are encrypted with Android Keystore.
 */
public final class CarlGitHubLogUploader {
    private static final String TAG = "CARLBOOTSTRAP_GITHUB";
    private static final String OWNER = "Tolezack";
    private static final String REPOSITORY = "CARLBOOTSTRAP";
    private static final String BRANCH = "main";
    private static final String REPORT_PATH = "vintage-story-debug-log.txt";
    private static final String API_ROOT = "https://api.github.com/repos/" + OWNER + "/" + REPOSITORY;
    private static final String CONTENT_URL = API_ROOT + "/contents/" + REPORT_PATH;
    private static final String KEY_ALIAS = "carlbootstrap.github.log-upload.aes";
    private static final String PREFS = "carl_debug_github";
    private static final String TOKEN_CIPHER = "token_ciphertext";
    private static final String LAST_DIGEST = "last_uploaded_sha256";
    private static final String LAST_TIME = "last_uploaded_time";
    private static final String LAST_STATUS = "last_upload_status";
    private static final int MAX_REPORT_BYTES = 5 * 1024 * 1024;
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "CARLBOOTSTRAP-GitHub-log-upload");
        thread.setDaemon(true);
        return thread;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Callback {
        void onFinished(boolean success, String message);
    }

    private CarlGitHubLogUploader() {}

    public static boolean isConfigured(Context context) {
        return !preferences(context).getString(TOKEN_CIPHER, "").isEmpty();
    }

    /** Reuses the encrypted private-repository credential for authenticated release checks. */
    public static String tokenForUpdateChecks(Context context) throws Exception {
        return readToken(context.getApplicationContext());
    }

    public static String status(Context context) {
        SharedPreferences prefs = preferences(context);
        if (!isConfigured(context)) {
            return "GitHub privado: não conectado. Configure um Fine-grained token limitado ao CARLBOOTSTRAP.";
        }
        long uploadedAt = prefs.getLong(LAST_TIME, 0L);
        String previous = prefs.getString(LAST_STATUS, "");
        if (uploadedAt > 0L) {
            return "GitHub privado conectado • último envio: " + new Date(uploadedAt)
                    + (previous.isEmpty() ? "" : " • " + previous);
        }
        return "GitHub privado conectado. O próximo relatório será enviado automaticamente.";
    }

    public static void saveToken(Context context, String token) throws Exception {
        String clean = token == null ? "" : token.trim();
        if (!clean.startsWith("github_pat_") || clean.length() < 30 || clean.length() > 512) {
            throw new IOException("Use um Fine-grained personal access token (github_pat_...).");
        }

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] encrypted = cipher.doFinal(clean.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        ByteBuffer combined = ByteBuffer.allocate(iv.length + encrypted.length);
        combined.put(iv);
        combined.put(encrypted);

        boolean saved = preferences(context).edit()
                .putString(TOKEN_CIPHER, Base64.encodeToString(combined.array(), Base64.NO_WRAP))
                .remove(LAST_STATUS)
                .commit();
        if (!saved) throw new IOException("Não foi possível salvar a credencial criptografada.");
    }

    public static void removeToken(Context context) throws Exception {
        preferences(context).edit().remove(TOKEN_CIPHER).remove(LAST_DIGEST)
                .remove(LAST_TIME).remove(LAST_STATUS).commit();
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS);
    }

    /** Called when the launcher resumes after collecting the previous game session. */
    public static void autoUploadIfPending(Context context) {
        if (!CarlDiagnostics.enabled(context) || !isConfigured(context)) return;
        uploadLatest(context, true, null);
    }

    /**
     * skipIfAlreadyUploaded avoids duplicate commits when the launcher resumes
     * more than once for the same diagnostic report.
     */
    public static void uploadLatest(Context context, boolean skipIfAlreadyUploaded,
                                    Callback callback) {
        final Context app = context.getApplicationContext();
        if (!isConfigured(app)) {
            notify(callback, false, "Configure primeiro o token do GitHub privado.");
            return;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            notify(callback, false, "Já existe um envio de log em andamento.");
            return;
        }

        EXECUTOR.execute(() -> {
            boolean success = false;
            String message;
            try {
                byte[] report = readReport(CarlDiagnostics.latestFile(app));
                String digest = sha256(report);
                SharedPreferences prefs = preferences(app);
                String previousDigest = prefs.getString(LAST_DIGEST, "");
                if (skipIfAlreadyUploaded && digest.equals(previousDigest)) {
                    message = "Este relatório já está atualizado no GitHub privado.";
                    success = true;
                } else {
                    String token = readToken(app);
                    uploadReport(token, report);
                    prefs.edit().putString(LAST_DIGEST, digest)
                            .putLong(LAST_TIME, System.currentTimeMillis())
                            .putString(LAST_STATUS, "sincronizado")
                            .commit();
                    message = "Log enviado; o arquivo anterior foi substituído no repositório privado.";
                    success = true;
                }
            } catch (Exception error) {
                message = safeError(error);
                preferences(app).edit().putString(LAST_STATUS, message).commit();
                android.util.Log.e(TAG, "Private GitHub diagnostic upload failed: " + message);
            } finally {
                RUNNING.set(false);
            }
            notify(callback, success, message);
        });
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            java.security.Key key = keyStore.getKey(KEY_ALIAS, null);
            if (key instanceof SecretKey) return (SecretKey) key;
            keyStore.deleteEntry(KEY_ALIAS);
        }

        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        generator.init(spec);
        return generator.generateKey();
    }

    private static String readToken(Context context) throws Exception {
        String encoded = preferences(context).getString(TOKEN_CIPHER, "");
        if (encoded.isEmpty()) throw new IOException("Credencial do GitHub não configurada.");
        byte[] combined = Base64.decode(encoded, Base64.NO_WRAP);
        if (combined.length <= 12) {
            throw new IOException("Credencial criptografada inválida; configure o token novamente.");
        }

        byte[] iv = new byte[12];
        byte[] ciphertext = new byte[combined.length - iv.length];
        System.arraycopy(combined, 0, iv, 0, iv.length);
        System.arraycopy(combined, iv.length, ciphertext, 0, ciphertext.length);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, iv));
        String token = new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        if (!token.startsWith("github_pat_")) {
            throw new IOException("Token armazenado inválido; configure novamente.");
        }
        return token;
    }

    private static byte[] readReport(File file) throws IOException {
        if (file == null || !file.isFile() || file.length() <= 0L) {
            throw new IOException("Nenhum relatório foi coletado. Ative o Modo Debug e abra o launcher após o crash.");
        }
        if (file.length() > MAX_REPORT_BYTES) {
            throw new IOException("O relatório excede o limite de 5 MiB do envio automático.");
        }
        try (InputStream input = new java.io.FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                if (output.size() > MAX_REPORT_BYTES) {
                    throw new IOException("O relatório excede o limite de 5 MiB do envio automático.");
                }
            }
            return output.toByteArray();
        }
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder text = new StringBuilder(digest.length * 2);
        for (byte value : digest) {
            text.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
        }
        return text.toString();
    }

    private static void uploadReport(String token, byte[] report) throws Exception {
        String encodedReport = Base64.encodeToString(report, Base64.NO_WRAP);
        for (int attempt = 0; attempt < 2; attempt++) {
            String currentSha = getRemoteContentSha(token);
            JSONObject payload = new JSONObject();
            payload.put("message", "Update latest Android diagnostic log");
            payload.put("content", encodedReport);
            payload.put("branch", BRANCH);
            if (currentSha != null && !currentSha.isEmpty()) payload.put("sha", currentSha);

            HttpResult result = request("PUT", CONTENT_URL, token,
                    payload.toString().getBytes(StandardCharsets.UTF_8));
            if (result.code == 200 || result.code == 201) return;
            if ((result.code == 409 || result.code == 422) && attempt == 0) continue;
            throw httpError(result, "substituir o arquivo de diagnóstico");
        }
        throw new IOException("O GitHub recusou a atualização concorrente do log. Tente novamente.");
    }

    private static String getRemoteContentSha(String token) throws Exception {
        // The Contents endpoint returns the whole Base64-encoded report. The request
        // helper intentionally caps response bodies, so parsing that response can fail
        // halfway through its content string for large diagnostic files. Git Trees
        // returns only metadata and the blob SHA, without downloading the old report.
        JSONObject ref = readApiObject(
                API_ROOT + "/git/ref/heads/" + BRANCH, token, "ler a referência da branch");
        JSONObject refObject = ref.optJSONObject("object");
        String commitSha = refObject == null ? "" : refObject.optString("sha", "");
        if (commitSha.isEmpty()) {
            throw new IOException("GitHub não retornou o commit atual da branch " + BRANCH + ".");
        }

        JSONObject commit = readApiObject(
                API_ROOT + "/git/commits/" + commitSha, token, "ler o commit atual");
        JSONObject commitTree = commit.optJSONObject("tree");
        String treeSha = commitTree == null ? "" : commitTree.optString("sha", "");
        if (treeSha.isEmpty()) {
            throw new IOException("GitHub não retornou a árvore do commit atual.");
        }

        JSONObject treeObject = readApiObject(
                API_ROOT + "/git/trees/" + treeSha, token, "localizar o relatório na árvore Git");
        if (treeObject.optBoolean("truncated", false)) {
            throw new IOException("A árvore Git foi truncada pela API; não foi possível localizar o log com segurança.");
        }
        org.json.JSONArray entries = treeObject.optJSONArray("tree");
        if (entries == null) {
            throw new IOException("GitHub não retornou os arquivos da árvore Git.");
        }
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null || !REPORT_PATH.equals(entry.optString("path", ""))) continue;
            if (!"blob".equals(entry.optString("type", ""))) {
                throw new IOException("O caminho do relatório não aponta para um arquivo Git.");
            }
            String sha = entry.optString("sha", "");
            if (sha.isEmpty()) {
                throw new IOException("GitHub não retornou o SHA do arquivo de diagnóstico.");
            }
            return sha;
        }
        return null; // First upload: the report does not exist yet.
    }

    private static JSONObject readApiObject(String address, String token,
                                            String operation) throws IOException {
        HttpResult result = request("GET", address, token, null);
        if (result.code != 200) throw httpError(result, operation);
        try {
            return new JSONObject(result.body);
        } catch (Exception malformed) {
            throw new IOException("GitHub retornou JSON inválido ao " + operation + ".", malformed);
        }
    }

    private static final class HttpResult {
        final int code;
        final String body;
        final String acceptedPermissions;
        final String rateLimitRemaining;
        final String rateLimitReset;
        final String retryAfter;
        HttpResult(int code, String body, String acceptedPermissions,
                   String rateLimitRemaining, String rateLimitReset, String retryAfter) {
            this.code = code;
            this.body = body;
            this.acceptedPermissions = emptyIfNull(acceptedPermissions);
            this.rateLimitRemaining = emptyIfNull(rateLimitRemaining);
            this.rateLimitReset = emptyIfNull(rateLimitReset);
            this.retryAfter = emptyIfNull(retryAfter);
        }
    }

    private static HttpResult request(String method, String address, String token,
                                      byte[] body) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            connection.setRequestProperty("User-Agent", "CARLBOOTSTRAP-Android");
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body);
                    output.flush();
                }
            }

            int code = connection.getResponseCode();
            InputStream response = code >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
            String text = "";
            if (response != null) {
                try (InputStream input = response;
                     ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[4096];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        output.write(buffer, 0, count);
                        if (output.size() > 128 * 1024) break;
                    }
                    text = new String(output.toByteArray(), StandardCharsets.UTF_8);
                }
            }
            return new HttpResult(code, text,
                    connection.getHeaderField("X-Accepted-GitHub-Permissions"),
                    connection.getHeaderField("X-RateLimit-Remaining"),
                    connection.getHeaderField("X-RateLimit-Reset"),
                    connection.getHeaderField("Retry-After"));
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String emptyIfNull(String value) {
        return value == null ? "" : value;
    }

    private static IOException httpError(HttpResult result, String operation) {
        int code = result.code;
        String apiMessage = githubApiMessage(result.body);
        StringBuilder detail = new StringBuilder();

        if (code == 403 || code == 429) {
            if ("0".equals(result.rateLimitRemaining)) {
                detail.append(" O limite principal da API foi atingido");
                if (result.rateLimitReset != null && !result.rateLimitReset.isEmpty()) {
                    detail.append("; tente novamente após o horário indicado pelo GitHub (epoch ")
                            .append(result.rateLimitReset).append(")");
                }
                detail.append(".");
            } else if (result.retryAfter != null && !result.retryAfter.isEmpty()) {
                detail.append(" O GitHub pediu para aguardar ")
                        .append(result.retryAfter).append(" segundos antes de tentar novamente.");
            }

            if (result.acceptedPermissions != null && !result.acceptedPermissions.isEmpty()) {
                detail.append(" Permissões exigidas pelo endpoint: ")
                        .append(result.acceptedPermissions).append(".");
                if (result.acceptedPermissions.contains("contents=read")) {
                    detail.append(" Este token precisa de Contents: Read and write e acesso ao repositório CARLBOOTSTRAP.");
                }
            }
            if (!apiMessage.isEmpty()) {
                detail.append(" Resposta do GitHub: ").append(apiMessage);
            } else if (code == 403 && detail.length() == 0) {
                detail.append(" Confira o acesso do token ao repositório e tente novamente.");
            }
            return new IOException("GitHub recusou " + operation + " (HTTP " + code + ")." + detail);
        }

        switch (code) {
            case 401:
                return new IOException("Token GitHub inválido ou expirado (HTTP 401). Gere outro Fine-grained token."
                        + (apiMessage.isEmpty() ? "" : " Resposta do GitHub: " + apiMessage));
            case 404:
                return new IOException("O token não encontrou o arquivo/repositório privado CARLBOOTSTRAP (HTTP 404)."
                        + (apiMessage.isEmpty() ? "" : " Resposta do GitHub: " + apiMessage));
            case 409:
            case 422:
                return new IOException("Conflito ao " + operation + " (HTTP " + code + "). Tente novamente."
                        + (apiMessage.isEmpty() ? "" : " Resposta do GitHub: " + apiMessage));
            default:
                return new IOException("Falha ao " + operation + " (HTTP " + code + ")."
                        + (apiMessage.isEmpty() ? "" : " Resposta do GitHub: " + apiMessage));
        }
    }

    /** Extracts only GitHub's short JSON error message; never logs the response body or credentials. */
    private static String githubApiMessage(String body) {
        if (body == null || body.isEmpty()) return "";
        try {
            String message = new JSONObject(body).optString("message", "");
            if (message == null) return "";
            message = message.replaceAll("[\\r\\n\\t]+", " ")
                    .replaceAll("\\p{Cntrl}", " ").trim();
            return message.length() > 180 ? message.substring(0, 180) : message;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String safeError(Exception error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "Falha no envio ao GitHub (" + error.getClass().getSimpleName() + ").";
        }
        return message.length() > 220 ? message.substring(0, 220) : message;
    }

    private static void notify(Callback callback, boolean success, String message) {
        if (callback == null) return;
        MAIN.post(() -> callback.onFinished(success, message));
    }
}
