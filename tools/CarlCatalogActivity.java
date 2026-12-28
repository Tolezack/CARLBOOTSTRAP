package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import android.webkit.DownloadListener;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import git.artdeell.dnbootstrap.io.IOUtil;

/** External Vintage Story catalogs with direct, validated installation/removal of Mod DB ZIPs. */
public final class CarlCatalogActivity extends Activity {
    private static final String VERSIONS_URL = "https://www.vsversions.com/";
    private static final String MODS_URL = "https://mods.vintagestory.at/list/mod";
    private static final long MAX_MOD_BYTES = 512L * 1024L * 1024L;
    private static final String CARL_SHADOWS_BRANCH = "carlshadows-updates";
    private static final String CARL_SHADOWS_API_ROOT =
            "https://api.github.com/repos/Tolezack/CARLBOOTSTRAP/contents/";
    private static final long MAX_CARL_SHADOWS_ARCHIVE_BYTES = 16L * 1024L * 1024L;
    private static final long MAX_CARL_SHADOWS_UNPACKED_BYTES = 32L * 1024L * 1024L;
    private static final long MAX_VERSION_ARCHIVE_BYTES = 2L * 1024L * 1024L * 1024L;
    private static final long MAX_VERSION_FILE_BYTES = 3L * 1024L * 1024L * 1024L;
    private static final long MAX_VERSION_UNPACKED_BYTES = 8L * 1024L * 1024L * 1024L;
    private static final int MAX_VERSION_ENTRIES = 100000;
    private static final int MODE_VERSIONS = 0;
    private static final int MODE_MODS = 1;

    private int mode = MODE_MODS;
    private boolean installedTab;
    private FrameLayout contentHost;
    private WebView browser;
    private TextView status;
    private ProgressBar downloadProgress;
    private Button browseTab;
    private Button installedTabButton;
    private volatile boolean downloading;
    private volatile boolean installingLocalMod;

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + .5f);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        mode = "versions".equals(getIntent().getStringExtra("mode"))
                ? MODE_VERSIONS : MODE_MODS;
        installedTab = getIntent().getBooleanExtra("installed", false)
                || "installed".equalsIgnoreCase(getIntent().getStringExtra("tab"));

        FrameLayout root = new FrameLayout(this);
        ImageView backdrop = new ImageView(this);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bitmap = loadBackgroundBitmap();
        if (bitmap != null) backdrop.setImageBitmap(bitmap);
        else backdrop.setBackgroundColor(0xff10170f);
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        View tint = new View(this);
        tint.setBackgroundColor(0xa0070c07);
        root.addView(tint, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setPadding(dp(10), dp(8), dp(10), dp(8));
        root.addView(shell, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(7), dp(9), dp(7));
        header.setBackgroundColor(0xc610180f);
        LinearLayout titleColumn = new LinearLayout(this);
        titleColumn.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(titleColumn,
                mode == MODE_VERSIONS ? "VERSÕES DO VINTAGE STORY" : "VINTAGE STORY MOD DB",
                15, Color.WHITE);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        text(titleColumn,
                mode == MODE_VERSIONS ? "CATÁLOGO EXTERNO • VSVERSIONS"
                        : "MODS OFICIAIS • INSTALAÇÃO NA INSTÂNCIA ATIVA",
                8, 0xffb7c29f);
        header.addView(titleColumn, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = button("VOLTAR", false);
        close.setOnClickListener(v -> finish());
        header.addView(close, new LinearLayout.LayoutParams(dp(92), dp(34)));
        shell.addView(header);

        if (mode == MODE_MODS) {
            LinearLayout tabs = new LinearLayout(this);
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            tabs.setPadding(0, dp(6), 0, dp(6));
            browseTab = button("EXPLORAR MODS", false);
            installedTabButton = button("INSTALADOS", false);
            LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(36), 1);
            p1.rightMargin = dp(4);
            tabs.addView(browseTab, p1);
            LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, dp(36), 1);
            p2.leftMargin = dp(4);
            tabs.addView(installedTabButton, p2);
            browseTab.setOnClickListener(v -> showModsTab(false));
            installedTabButton.setOnClickListener(v -> showModsTab(true));
            shell.addView(tabs);
        } else {
            TextView note = text(shell,
                    "Escolha um pacote Linux (.tar.gz). O download será feito em área privada e instalado diretamente na instância ativa, sem passar pela pasta Downloads.",
                    10, 0xffd5ddcb);
            note.setPadding(dp(9), dp(5), dp(9), dp(7));
        }

        contentHost = new FrameLayout(this);
        contentHost.setBackgroundColor(0x33101710);
        shell.addView(contentHost, new LinearLayout.LayoutParams(-1, 0, 1));
        status = text(shell, "Conectando ao catálogo...", 10, 0xffd1d8c6);
        status.setMaxLines(2);
        status.setPadding(dp(8), dp(5), dp(8), dp(2));
        downloadProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        downloadProgress.setMax(1000);
        downloadProgress.setProgress(0);
        downloadProgress.setIndeterminate(false);
        downloadProgress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(-1, dp(5));
        progressParams.leftMargin = dp(8);
        progressParams.rightMargin = dp(8);
        progressParams.bottomMargin = dp(2);
        shell.addView(downloadProgress, progressParams);

        if (mode == MODE_VERSIONS) showVersionsBrowser();
        else showModsTab(installedTab);
        setContentView(root);
        hideSystemBars();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void hideSystemBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(android.view.WindowInsets.Type.statusBars()
                        | android.view.WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private Bitmap loadBackgroundBitmap() {
        String[] names = {"carlbootstrap-background.jpg", "carlbootstrap-background.webp",
                "carlbootstrap-background.png"};
        for (String name : names) {
            try (InputStream in = getAssets().open(name)) {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeStream(in, null, bounds);
                int targetW = getResources().getDisplayMetrics().widthPixels;
                int targetH = getResources().getDisplayMetrics().heightPixels;
                int sample = 1;
                while (bounds.outWidth / (sample * 2) >= targetW
                        && bounds.outHeight / (sample * 2) >= targetH) sample *= 2;
                try (InputStream decoded = getAssets().open(name)) {
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inSampleSize = sample;
                    options.inPreferredConfig = Bitmap.Config.RGB_565;
                    return BitmapFactory.decodeStream(decoded, null, options);
                }
            } catch (IOException ignored) {
                // The main launcher still works with a flat fallback if the asset is missing.
            }
        }
        return null;
    }

    private void showVersionsBrowser() {
        browser = createBrowser(false);
        contentHost.removeAllViews();
        contentHost.addView(browser, new FrameLayout.LayoutParams(-1, -1));
        browser.loadUrl(VERSIONS_URL);
        setStatus("VSVersions • selecione uma versão e a plataforma.");
    }

    private void showModsTab(boolean installed) {
        installedTab = installed;
        if (browseTab != null) browseTab.setBackground(background(!installed));
        if (installedTabButton != null) installedTabButton.setBackground(background(installed));
        contentHost.removeAllViews();

        if (installed) {
            if (browser != null) {
                browser.stopLoading();
                browser.destroy();
                browser = null;
            }
            showInstalledMods();
            setStatus("Mods da instância atual: " + modsFolder().getAbsolutePath());
            return;
        }
        if (browser == null) browser = createBrowser(true);
        if (browser.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) browser.getParent()).removeView(browser);
        }
        contentHost.addView(browser, new FrameLayout.LayoutParams(-1, -1));
        if (browser.getUrl() == null) browser.loadUrl(MODS_URL);
        setStatus("Banco oficial • clique em Download para instalar o ZIP.");
    }

    private WebView createBrowser(boolean modsBrowser) {
        WebView view = new WebView(this);
        view.setBackgroundColor(Color.TRANSPARENT);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setDomStorageEnabled(true);
        view.getSettings().setLoadsImagesAutomatically(true);
        view.getSettings().setSupportZoom(true);
        view.getSettings().setBuiltInZoomControls(true);
        view.getSettings().setDisplayZoomControls(false);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        CookieManager.getInstance().setAcceptCookie(true);
        view.setWebChromeClient(new WebChromeClient());
        view.setDownloadListener((url, userAgent, disposition, mimeType, length) -> {
            if (modsBrowser) promptInstallMod(url, disposition);
            else promptInstallVersion(url, userAgent, disposition, mimeType);
        });
        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView web, WebResourceRequest request) {
                return routeUrl(request.getUrl().toString(), modsBrowser);
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView web, String url) {
                return routeUrl(url, modsBrowser);
            }
            @Override
            public void onPageFinished(WebView web, String url) {
                super.onPageFinished(web, url);
                setStatus(modsBrowser
                        ? "Mod DB oficial • ZIPs são instalados na pasta Mods da instância ativa."
                        : "VSVersions • downloads Linux são instalados diretamente na instância ativa.");
            }
        });
        return view;
    }

    private boolean routeUrl(String raw, boolean modsBrowser) {
        Uri uri = Uri.parse(raw);
        String host = lower(uri.getHost());
        String path = uri.getPath() == null ? "" : uri.getPath();
        if (modsBrowser && isOfficialModHost(host)) {
            if (path.startsWith("/download/")) {
                promptInstallMod(raw, null);
                return true;
            }
            return false;
        }
        if (!modsBrowser && (isVersionsHost(host) || isVersionsDownloadHost(host))) return false;
        if ("https".equalsIgnoreCase(uri.getScheme())) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (Exception e) {
                setStatus("Não foi possível abrir o endereço externo.");
            }
        } else {
            setStatus("Link externo bloqueado: apenas HTTPS é aceito.");
        }
        return true;
    }

    private void promptInstallVersion(String rawUrl, String userAgent,
                                      String disposition, String mimeType) {
        Uri uri = Uri.parse(rawUrl);
        String host = lower(uri.getHost());
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !(isVersionsHost(host) || isVersionsDownloadHost(host))) {
            setStatus("Download de versão bloqueado: origem HTTPS não reconhecida.");
            return;
        }

        String guessed = URLUtil.guessFileName(rawUrl, disposition, mimeType);
        String fileName = safeVersionArchiveName(guessed);
        if (fileName == null) {
            String pathName = uri.getLastPathSegment();
            fileName = safeVersionArchiveName(pathName);
        }
        if (fileName == null) {
            setStatus("Escolha o pacote de cliente Linux (.tar.gz). Pacotes Windows, macOS e servidor não são instalados aqui.");
            return;
        }

        final String instanceId = CarlInstances.active(getFilesDir());
        final String instanceName = CarlInstances.name(getFilesDir(), instanceId);
        final File targetGameDir = CarlInstances.gameDir(this);
        final File targetVsRoot = CarlInstances.vsRoot(this);
        final String cookie = CookieManager.getInstance().getCookie(rawUrl);
        final String packageName = fileName;

        String compatibilityWarning = packageName.toLowerCase(Locale.ROOT).contains("linux-x64")
                ? "\n\nATENÇÃO: o VSVersions fornece o pacote Linux x64. Ele pode conter bibliotecas nativas x64 e não é uma compilação Android ARM64. O launcher vai instalar os arquivos, mas a inicialização no aparelho não é garantida."
                : "";
        new AlertDialog.Builder(this)
                .setTitle("Instalar Vintage Story")
                .setMessage("Baixar " + packageName + " e instalar diretamente na pasta privada da instância \""
                        + instanceName + "\"?\n\n"
                        + "A instalação atual só será substituída depois que o pacote for extraído e validado. "
                        + "Os saves e mods ficam separados e serão preservados."
                        + compatibilityWarning)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("BAIXAR E INSTALAR",
                        (dialog, which) -> downloadAndInstallVersion(
                                rawUrl, userAgent, cookie, packageName,
                                instanceId, instanceName, targetVsRoot, targetGameDir))
                .show();
    }

    private String safeVersionArchiveName(String raw) {
        if (raw == null) return null;
        String name = raw.trim();
        try { name = URLDecoder.decode(name, "UTF-8"); }
        catch (Exception ignored) {}
        name = new File(name).getName().replaceAll("[^A-Za-z0-9._-]", "_");
        String lowerName = name.toLowerCase(Locale.ROOT);
        if (!lowerName.startsWith("vs_client_linux-")
                || !lowerName.endsWith(".tar.gz")
                || lowerName.contains("server")) return null;
        return name;
    }

    private void downloadAndInstallVersion(String rawUrl, String userAgent, String cookie,
                                           String fileName, String instanceId, String instanceName,
                                           File versionRoot, File gameDir) {
        if (downloading) {
            setStatus("Já existe um download em andamento.");
            return;
        }
        downloading = true;
        postTransferProgress("Preparando download de " + fileName + "...", 0L, -1L);
        new Thread(() -> {
            File workDir = new File(versionRoot, ".carl-version-" + System.currentTimeMillis());
            String error = null;
            try {
                if (!versionRoot.isDirectory() && !versionRoot.mkdirs())
                    throw new IOException("Não foi possível criar a pasta privada da instalação.");
                if (!workDir.mkdir())
                    throw new IOException("Não foi possível criar a área temporária privada.");

                File archive = new File(workDir, fileName);
                downloadVersionArchive(rawUrl, userAgent, cookie, archive);
                if (archive.length() < 2)
                    throw new IOException("O pacote baixado está vazio.");

                long requiredFree = archive.length() + 128L * 1024L * 1024L;
                if (versionRoot.getUsableSpace() < requiredFree)
                    throw new IOException("Espaço insuficiente. Libere espaço na área privada do CARLBOOTSTRAP e tente novamente.");

                File extracted = new File(workDir, "extracted");
                if (!extracted.mkdir())
                    throw new IOException("Não foi possível preparar a extração.");
                postStatus("Download concluído. Extraindo e verificando " + fileName + "...");

                extractVersionArchive(archive, extracted);
                File payload = findGamePayload(extracted);
                if (payload == null)
                    throw new IOException("O pacote não contém Vintagestory.dll, runtimeconfig.json e assets/. Escolha um pacote de cliente Linux, não servidor.");

                CarlRuntimeSupport.readRequirement(payload);
                postStatus("Instalando na instância " + instanceName + "...");
                installVersionPayload(payload, versionRoot, gameDir);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            } finally {
                deleteRecursivelyQuietly(workDir);
                downloading = false;
            }

            final String result = error;
            runOnUiThread(() -> {
                if (result == null) {
                    finishTransfer("Vintage Story instalado em " + instanceName
                            + ". O runtime .NET será preparado automaticamente ao iniciar.");
                    Toast.makeText(this, "Versão instalada na instância " + instanceName,
                            Toast.LENGTH_LONG).show();
                } else {
                    finishTransfer("Falha ao instalar " + fileName + ": " + result);
                    new AlertDialog.Builder(this).setTitle("Falha ao instalar versão")
                            .setMessage(result).setPositiveButton("OK", null).show();
                }
            });
        }, "CarlVersionInstall").start();
    }

    private void postStatus(String message) {
        postTransferProgress(message, -1L, -1L);
    }

    private void postTransferProgress(String message, long current, long total) {
        CarlTransferState.update(message, current, total);
        int progress = total > 0 ? (int)Math.max(0, Math.min(1000, current * 1000L / total)) : -1;
        if (isFinishing() || isDestroyed()) return;
        runOnUiThread(() -> {
            setStatus(message);
            if (downloadProgress != null) {
                downloadProgress.setVisibility(View.VISIBLE);
                if (progress < 0) downloadProgress.setIndeterminate(true);
                else {
                    downloadProgress.setIndeterminate(false);
                    downloadProgress.setProgress(progress);
                }
            }
        });
    }

    private void finishTransfer(String message) {
        CarlTransferState.finish();
        if (isFinishing() || isDestroyed()) return;
        runOnUiThread(() -> {
            if (downloadProgress != null) {
                downloadProgress.setIndeterminate(false);
                downloadProgress.setProgress(0);
                downloadProgress.setVisibility(View.GONE);
            }
            setStatus(message);
        });
    }

    private void downloadVersionArchive(String rawUrl, String userAgent, String cookie,
                                        File destination) throws IOException {
        URL current = new URL(rawUrl);
        String originalHost = lower(current.getHost());

        for (int redirects = 0; redirects <= 5; redirects++) {
            String host = lower(current.getHost());
            if (!"https".equalsIgnoreCase(current.getProtocol())
                    || !(isVersionsHost(host) || isVersionsDownloadHost(host)))
                throw new IOException("Redirecionamento para domínio de download não autorizado.");

            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("User-Agent",
                    userAgent == null || userAgent.trim().isEmpty()
                            ? "CARLBOOTSTRAP Android" : userAgent);
            connection.setRequestProperty("Accept-Encoding", "identity");
            if (cookie != null && !cookie.isEmpty() && host.equals(originalHost))
                connection.setRequestProperty("Cookie", cookie);

            int code = connection.getResponseCode();
            if (code >= 300 && code < 400) {
                String next = connection.getHeaderField("Location");
                connection.disconnect();
                if (next == null) throw new IOException("Redirecionamento sem destino.");
                current = new URL(current, next);
                continue;
            }
            if (code < 200 || code >= 300) {
                connection.disconnect();
                throw new IOException("Servidor respondeu HTTP " + code + ".");
            }

            long expected = connection.getContentLengthLong();
            if (expected > MAX_VERSION_ARCHIVE_BYTES) {
                connection.disconnect();
                throw new IOException("O pacote ultrapassa o limite de 2 GiB.");
            }

            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream output = new FileOutputStream(destination)) {
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                long lastUpdate = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (count == 0) continue;
                    total += count;
                    if (total > MAX_VERSION_ARCHIVE_BYTES)
                        throw new IOException("O download ultrapassou o limite de 2 GiB.");
                    output.write(buffer, 0, count);

                    long now = System.currentTimeMillis();
                    if (now - lastUpdate >= 900) {
                        final long currentBytes = total;
                        final long expectedBytes = expected;
                        postTransferProgress(expectedBytes > 0
                                ? "Baixando versão: " + readableSize(currentBytes) + " / "
                                    + readableSize(expectedBytes)
                                : "Baixando versão: " + readableSize(currentBytes),
                                currentBytes, expectedBytes);
                        lastUpdate = now;
                    }
                }
                output.getFD().sync();
                if (expected >= 0 && total != expected)
                    throw new IOException("Download incompleto: tamanho recebido diferente do informado pelo servidor.");
                if (total < 2) throw new IOException("O servidor retornou um arquivo vazio.");
            } finally {
                connection.disconnect();
            }

            try (FileInputStream input = new FileInputStream(destination)) {
                if (input.read() != 0x1f || input.read() != 0x8b)
                    throw new IOException("O arquivo não é um pacote GZIP .tar.gz válido.");
            }
            return;
        }
        throw new IOException("O servidor excedeu o limite de redirecionamentos.");
    }

    private void extractVersionArchive(File archive, File destinationRoot) throws IOException {
        File root = destinationRoot.getCanonicalFile();
        if (!root.isDirectory() && !root.mkdirs())
            throw new IOException("Não foi possível criar a pasta de extração.");
        String rootPath = root.getCanonicalPath();
        byte[] buffer = new byte[64 * 1024];
        long totalBytes = 0;
        int entryCount = 0;

        try (InputStream file = new BufferedInputStream(new FileInputStream(archive));
             GZIPInputStream gzip = new GZIPInputStream(file);
             TarArchiveInputStream tar = new TarArchiveInputStream(gzip)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextTarEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_VERSION_ENTRIES)
                    throw new IOException("O pacote contém entradas demais.");

                if (!entry.isDirectory() && !entry.isFile())
                    throw new IOException("O pacote contém link ou tipo de arquivo não suportado: "
                            + entry.getName());

                File output = new File(root, entry.getName()).getCanonicalFile();
                String outputPath = output.getPath();
                boolean atRoot = outputPath.equals(rootPath);
                boolean insideRoot = outputPath.startsWith(rootPath + File.separator);
                if (!insideRoot && !(atRoot && entry.isDirectory()))
                    throw new IOException("Caminho inseguro encontrado no pacote: " + entry.getName());

                if (entry.isDirectory()) {
                    if (!output.isDirectory() && !output.mkdirs())
                        throw new IOException("Não foi possível criar uma pasta do pacote.");
                    continue;
                }
                if (atRoot)
                    throw new IOException("O pacote tentou gravar um arquivo na raiz de extração.");

                long declaredSize = entry.getSize();
                if (declaredSize < 0 || declaredSize > MAX_VERSION_FILE_BYTES
                        || totalBytes + declaredSize > MAX_VERSION_UNPACKED_BYTES)
                    throw new IOException("O pacote excede os limites de extração.");

                File parent = output.getParentFile();
                if (parent == null || (!parent.isDirectory() && !parent.mkdirs()))
                    throw new IOException("Não foi possível criar a pasta de um arquivo do pacote.");
                if (output.exists())
                    throw new IOException("O pacote contém um arquivo duplicado: " + entry.getName());

                long fileBytes = 0;
                try (FileOutputStream out = new FileOutputStream(output)) {
                    int count;
                    while ((count = tar.read(buffer)) != -1) {
                        if (count == 0) continue;
                        fileBytes += count;
                        totalBytes += count;
                        if (fileBytes > MAX_VERSION_FILE_BYTES
                                || totalBytes > MAX_VERSION_UNPACKED_BYTES)
                            throw new IOException("O pacote ultrapassou o limite de 8 GiB extraídos.");
                        out.write(buffer, 0, count);
                    }
                    out.getFD().sync();
                }
                if (fileBytes != declaredSize)
                    throw new IOException("Arquivo incompleto dentro do pacote: " + entry.getName());
            }
        }
    }

    private File findGamePayload(File extractedRoot) throws IOException {
        ArrayList<File> pending = new ArrayList<>();
        ArrayList<Integer> depths = new ArrayList<>();
        pending.add(extractedRoot);
        depths.add(0);

        for (int index = 0; index < pending.size() && index < 4096; index++) {
            File candidate = pending.get(index);
            int depth = depths.get(index);
            if (isCompleteGameDirectory(candidate)) return candidate.getCanonicalFile();
            if (depth >= 4) continue;

            File[] children = candidate.listFiles();
            if (children == null) continue;
            for (File child : children) {
                if (child.isDirectory() && !child.getName().startsWith(".")
                        && pending.size() < 4096) {
                    pending.add(child);
                    depths.add(depth + 1);
                }
            }
        }
        return null;
    }

    private boolean isCompleteGameDirectory(File directory) {
        return directory != null
                && new File(directory, "Vintagestory.dll").isFile()
                && new File(directory, "Vintagestory.runtimeconfig.json").isFile()
                && new File(directory, "assets").isDirectory();
    }

    private void installVersionPayload(File payload, File versionRoot, File gameDir)
            throws IOException {
        File root = versionRoot.getCanonicalFile();
        File target = gameDir.getCanonicalFile();
        if (!root.isDirectory() && !root.mkdirs())
            throw new IOException("Não foi possível criar a pasta da instância.");
        if (!root.equals(target.getParentFile()))
            throw new IOException("A pasta de instalação não pertence à instância ativa.");

        File source = payload.getCanonicalFile();
        String rootPath = root.getCanonicalPath();
        if (!source.getPath().startsWith(rootPath + File.separator))
            throw new IOException("O conteúdo extraído está fora da pasta privada da instância.");

        File backup = new File(root, ".vintagestory-backup-" + System.currentTimeMillis());
        boolean hadOldInstall = target.exists();
        if (hadOldInstall) movePath(target, backup);

        boolean installed = false;
        try {
            movePath(source, target);
            if (!isCompleteGameDirectory(target))
                throw new IOException("A nova instalação não passou na verificação final.");
            CarlRuntimeSupport.readRequirement(target);
            IOUtil.markComponentInstalled(root);
            installed = true;
        } catch (IOException e) {
            if (target.exists()) deleteRecursivelyQuietly(target);
            if (hadOldInstall && backup.exists()) movePath(backup, target);
            throw e;
        } finally {
            if (installed && backup.exists()) deleteRecursivelyQuietly(backup);
        }
    }

    private void movePath(File source, File destination) throws IOException {
        try {
            Files.move(source.toPath(), destination.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(source.toPath(), destination.toPath());
        }
    }

    private void deleteRecursively(File file) throws IOException {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        if (file.exists() && !file.delete())
            throw new IOException("Não foi possível limpar " + file.getName());
    }

    private void deleteRecursivelyQuietly(File file) {
        try { deleteRecursively(file); }
        catch (IOException ignored) {}
    }

    private void promptInstallMod(String rawUrl, String disposition) {
        Uri uri = Uri.parse(rawUrl);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !isOfficialModHost(lower(uri.getHost()))) {
            setStatus("Download de mod bloqueado: origem não oficial.");
            return;
        }
        String name = safeFileName(URLUtil.guessFileName(rawUrl, disposition, "application/zip"));
        if (!name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            setStatus("O Mod DB não retornou um ZIP de mod.");
            return;
        }
        File destination = new File(modsFolder(), name);
        boolean replace = destination.isFile();
        new AlertDialog.Builder(this)
                .setTitle(replace ? "Substituir mod" : "Instalar mod")
                .setMessage((replace ? "O arquivo " : "Instalar ")
                        + name + " na pasta Mods da instância ativa?\n\n"
                        + "Mods de terceiros podem executar código dentro do jogo.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton(replace ? "SUBSTITUIR" : "INSTALAR",
                        (dialog, which) -> downloadMod(rawUrl, name))
                .show();
    }

    private void downloadMod(String rawUrl, String fileName) {
        if (downloading) {
            setStatus("Já existe um download de mod em andamento.");
            return;
        }
        downloading = true;
        postTransferProgress("Preparando download do mod " + fileName + "...", 0L, -1L);
        new Thread(() -> {
            File temp = null;
            String error = null;
            try {
                File folder = modsFolder();
                if (!folder.isDirectory() && !folder.mkdirs())
                    throw new IOException("Não foi possível criar a pasta Mods.");
                temp = File.createTempFile(".carl-mod-", ".part", folder);
                downloadOfficialZip(rawUrl, temp);
                postTransferProgress("Download concluído. Verificando modinfo.json...", 1L, 1L);
                if (!containsModInfo(temp))
                    throw new IOException("O ZIP não contém um modinfo.json válido com modid; não foi instalado.");
                File destination = new File(folder, fileName);
                if (!destination.getCanonicalFile().getParentFile().getCanonicalPath()
                        .equals(folder.getCanonicalPath()))
                    throw new IOException("Nome de arquivo inválido.");
                Files.move(temp.toPath(), destination.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            } finally {
                if (temp != null && temp.exists()) temp.delete();
                downloading = false;
            }
            final String result = error;
            runOnUiThread(() -> {
                if (result == null) {
                    finishTransfer("Mod instalado: " + fileName);
                    Toast.makeText(this, "Mod instalado: " + fileName, Toast.LENGTH_LONG).show();
                    if (installedTab) showModsTab(true);
                } else {
                    finishTransfer("Falha ao instalar " + fileName + ": " + result);
                    new AlertDialog.Builder(this).setTitle("Falha ao instalar")
                            .setMessage(result).setPositiveButton("OK", null).show();
                }
            });
        }, "CarlModDownload").start();
    }

    private void downloadOfficialZip(String rawUrl, File destination) throws IOException {
        URL current = new URL(rawUrl);
        for (int redirects = 0; redirects <= 5; redirects++) {
            if (!"https".equalsIgnoreCase(current.getProtocol())
                    || !isOfficialModHost(lower(current.getHost())))
                throw new IOException("Redirecionamento para domínio não oficial bloqueado.");
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(45000);
            connection.setRequestProperty("User-Agent", "CARLBOOTSTRAP Android");
            int code = connection.getResponseCode();
            if (code >= 300 && code < 400) {
                String next = connection.getHeaderField("Location");
                connection.disconnect();
                if (next == null) throw new IOException("Redirecionamento sem destino.");
                current = new URL(current, next);
                continue;
            }
            if (code < 200 || code >= 300) {
                connection.disconnect();
                throw new IOException("Servidor respondeu HTTP " + code);
            }
            long expected = connection.getContentLengthLong();
            if (expected > MAX_MOD_BYTES) {
                connection.disconnect();
                throw new IOException("Mod ultrapassa o limite de 512 MiB.");
            }
            try (InputStream in = connection.getInputStream();
                 FileOutputStream out = new FileOutputStream(destination)) {
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                long lastUiUpdate = 0L;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_MOD_BYTES) throw new IOException("Download ultrapassou 512 MiB.");
                    out.write(buffer, 0, read);
                    long now = System.currentTimeMillis();
                    if (now - lastUiUpdate >= 350L) {
                        postTransferProgress(expected > 0
                                ? "Baixando mod: " + readableSize(total) + " / " + readableSize(expected)
                                : "Baixando mod: " + readableSize(total), total, expected);
                        lastUiUpdate = now;
                    }
                }
                out.getFD().sync();
                if (total < 4) throw new IOException("Arquivo baixado vazio ou inválido.");
            } finally {
                connection.disconnect();
            }
            return;
        }
        throw new IOException("O servidor excedeu o limite de redirecionamentos.");
    }

    private boolean containsModInfo(File zipPath) {
        // A filename alone is not enough: Vintage Story parses ModInfo fields
        // immediately after discovery. Reject malformed JSON and missing mod IDs
        // before an archive is copied into the active Mods directory.
        return !readModId(zipPath).isEmpty();
    }


    /**
     * Adds the built-in CARL Shadows action to the existing Installed tab.
     * The mod is copied from APK assets into the active instance's Mods folder.
     */
    private void addCarlShadowsLocalOption(LinearLayout list) {
        File target = new File(modsFolder(), "CarlShadows");
        boolean exists = target.exists();
        boolean managed = isManagedCarlShadows(target);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(8), dp(8));
        row.setBackgroundColor(0xb51a2718);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.bottomMargin = dp(7);
        list.addView(row, 0, rowParams);

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        text(labels, "CARL SHADOWS • MOD LOCAL", 10, 0xffd9e7c2);
        text(labels, managed ? "Instalado nesta instância"
                : exists ? "Pasta existente não gerenciada; preservada"
                : "Pronto para criar na pasta Mods", 9, 0xffb8c4ac);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));

        Button create = button(exists && !managed ? "PROTEGIDO"
                : managed ? "ATUALIZAR" : "CRIAR", false);
        create.setEnabled(!exists || managed);
        create.setOnClickListener(v -> confirmInstallCarlShadows());
        row.addView(create, new LinearLayout.LayoutParams(dp(94), dp(34)));

        if (managed) {
            Button remove = button("REMOVER", false);
            remove.setOnClickListener(v -> confirmRemoveCarlShadows());
            LinearLayout.LayoutParams removeParams = new LinearLayout.LayoutParams(dp(84), dp(34));
            removeParams.leftMargin = dp(5);
            row.addView(remove, removeParams);
        }
        addModConfigButton(row, target, "CARL Shadows");
    }

    private String readModId(File source) {
        if (source == null) return "";
        try {
            byte[] bytes;
            if (source.isDirectory()) {
                File info = new File(source, "modinfo.json");
                if (!info.isFile() || info.length() <= 0 || info.length() > 1024L * 1024L) return "";
                try (InputStream input = new FileInputStream(info)) {
                    bytes = readLimited(input, 1024 * 1024);
                }
            } else if (source.isFile() && source.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                try (ZipFile zip = new ZipFile(source)) {
                    ZipEntry selected = null;
                    Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry entry = entries.nextElement();
                        String name = entry.getName().replace('\\', '/').toLowerCase(Locale.ROOT);
                        if (!entry.isDirectory() && name.endsWith("/modinfo.json")) {
                            selected = entry;
                            if (name.equals("modinfo.json")) break;
                        } else if (!entry.isDirectory() && name.equals("modinfo.json")) {
                            selected = entry;
                            break;
                        }
                    }
                    if (selected == null || selected.getSize() > 1024L * 1024L) return "";
                    try (InputStream input = zip.getInputStream(selected)) {
                        bytes = readLimited(input, 1024 * 1024);
                    }
                }
            } else {
                return "";
            }
            JSONObject info = CarlJson5.parseObject(bytes);
            return info.optString("modid", "").trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private byte[] readLimited(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > limit) throw new IOException("modinfo.json muito grande.");
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private void addModConfigButton(LinearLayout row, File source, String modName) {
        String modId = readModId(source);
        if (modId.isEmpty() || CarlModConfigEditor.findConfigs(this, modId).isEmpty()) return;

        Button gear = button("⚙", false);
        gear.setContentDescription("Configurar " + modName);
        gear.setOnClickListener(v -> CarlModConfigEditor.show(this, modName, modId,
                () -> setStatus("Configuração de " + modName + " salva. Reinicie o Vintage Story.")));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(38), dp(34));
        params.leftMargin = dp(5);
        row.addView(gear, params);
    }

    private boolean isManagedCarlShadows(File target) {
        try {
            File root = modsFolder().getCanonicalFile();
            File canonical = target.getCanonicalFile();
            if (!canonical.getParentFile().equals(root) || !canonical.isDirectory()) return false;

            File marker = new File(canonical, ".carlbootstrap-managed");
            File info = new File(canonical, "modinfo.json");
            if (!marker.isFile() || !info.isFile()) return false;

            String json = new String(Files.readAllBytes(info.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            return json.toLowerCase(Locale.ROOT).contains("\"modid\"")
                    && json.toLowerCase(Locale.ROOT).contains("carlshadows");
        } catch (Exception ignored) {
            return false;
        }
    }

    private void confirmInstallCarlShadows() {
        File target = new File(modsFolder(), "CarlShadows");
        boolean managed = isManagedCarlShadows(target);
        if (target.exists() && !managed) {
            new AlertDialog.Builder(this)
                    .setTitle("Pasta preservada")
                    .setMessage("Já existe uma pasta CarlShadows que não foi criada pelo CARLBOOTSTRAP. "
                            + "Ela não será sobrescrita. Renomeie ou remova essa pasta manualmente "
                            + "antes de instalar esta versão.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle(managed ? "Atualizar CARL Shadows" : "Instalar CARL Shadows")
                .setMessage(managed
                        ? "Buscar a versão mais recente na branch privada " + CARL_SHADOWS_BRANCH
                            + ", conferir o SHA-256 e substituir somente o CARL Shadows desta instância?\n\n"
                            + "O APK, os outros mods, as configurações e os mundos não serão alterados."
                        : "Criar o CARL Shadows incluído neste APK na pasta Mods da instância ativa?\n\n"
                            + "O mod será carregado na próxima inicialização do Vintage Story.")
                .setNegativeButton("CANCELAR", null)
                .setPositiveButton(managed ? "BAIXAR E ATUALIZAR" : "CRIAR MOD",
                        (dialog, which) -> {
                            if (managed) updateCarlShadowsFromGitHub();
                            else installCarlShadowsLocally();
                        })
                .show();
    }

    /**
     * Downloads the private mod manifest and ZIP using the encrypted GitHub token
     * already configured for diagnostic uploads. The APK itself is never downloaded.
     */
    private void updateCarlShadowsFromGitHub() {
        if (downloading || installingLocalMod) {
            setStatus("Já existe uma instalação ou download de mod em andamento.");
            return;
        }

        downloading = true;
        installingLocalMod = true;
        postTransferProgress("Consultando a versão do CARL Shadows no GitHub privado...", 0L, -1L);
        new Thread(() -> {
            String error = null;
            String resultMessage = null;
            try {
                File root = modsFolder().getCanonicalFile();
                File target = new File(root, "CarlShadows");
                if (!target.getCanonicalFile().getParentFile().equals(root)
                        || !isManagedCarlShadows(target)) {
                    throw new IOException("A pasta atual não é um CARL Shadows gerenciado pelo launcher.");
                }

                File installedInfoFile = new File(target, "modinfo.json");
                JSONObject installedInfo = CarlJson5.parseObject(Files.readAllBytes(installedInfoFile.toPath()));
                String installedVersion = installedInfo.optString("version", "0.0.0");

                String token = CarlGitHubLogUploader.tokenForUpdateChecks(getApplicationContext());
                byte[] manifestBytes = fetchPrivateCarlShadowsFile("update.json", token, 128 * 1024);
                JSONObject manifest = new JSONObject(new String(manifestBytes,
                        java.nio.charset.StandardCharsets.UTF_8));

                if (manifest.optInt("schema", 0) != 1
                        || !"carlshadows".equals(manifest.optString("modid", ""))
                        || !"1.22.8".equals(manifest.optString("gameVersion", ""))) {
                    throw new IOException("O manifesto do CARL Shadows tem identidade ou versão de jogo inválida.");
                }

                String remoteVersion = manifest.optString("version", "");
                if (!remoteVersion.matches("[0-9]+\\.[0-9]+\\.[0-9]+")) {
                    throw new IOException("A versão publicada do CARL Shadows é inválida.");
                }
                String packageName = manifest.optString("package", "");
                String expectedPackage = "CARLShadows-" + remoteVersion + ".zip";
                if (!expectedPackage.equals(packageName)) {
                    throw new IOException("O nome do pacote no manifesto não corresponde à versão publicada.");
                }

                String expectedDigest = manifest.optString("sha256", "").toLowerCase(Locale.ROOT);
                if (!expectedDigest.matches("[0-9a-f]{64}")) {
                    throw new IOException("O SHA-256 publicado para o CARL Shadows é inválido.");
                }
                long expectedSize = manifest.optLong("size", -1L);
                if (expectedSize < 1L || expectedSize > MAX_CARL_SHADOWS_ARCHIVE_BYTES) {
                    throw new IOException("O tamanho do pacote CARL Shadows está fora do limite permitido.");
                }

                int comparison = compareVersions(remoteVersion, installedVersion);
                if (comparison <= 0) {
                    resultMessage = comparison == 0
                            ? "CARL Shadows " + installedVersion + " já está atualizado."
                            : "A versão instalada (" + installedVersion
                                + ") é mais recente que a publicada (" + remoteVersion + "). Nenhuma alteração foi feita.";
                } else {
                    postTransferProgress("Baixando CARL Shadows " + remoteVersion + "...", 0L, expectedSize);
                    byte[] archive = fetchPrivateCarlShadowsFile(packageName, token,
                            (int) MAX_CARL_SHADOWS_ARCHIVE_BYTES);
                    if (archive.length != expectedSize) {
                        throw new IOException("O ZIP baixado tem tamanho diferente do manifesto. A versão instalada foi preservada.");
                    }

                    String actualDigest = sha256Hex(archive);
                    if (!expectedDigest.equals(actualDigest)) {
                        throw new IOException("O SHA-256 do ZIP não confere. A versão instalada foi preservada.");
                    }

                    postTransferProgress("Download verificado. Instalando CARL Shadows "
                            + remoteVersion + "...", archive.length, archive.length);
                    installCarlShadowsArchive(archive, remoteVersion);
                    resultMessage = "CARL Shadows atualizado para " + remoteVersion
                            + ". Feche e abra o Vintage Story para carregar a nova versão.";
                }
            } catch (Exception exception) {
                error = exception.getMessage() == null
                        ? exception.getClass().getSimpleName() : exception.getMessage();
            } finally {
                downloading = false;
                installingLocalMod = false;
            }

            final String failure = error;
            final String success = resultMessage;
            runOnUiThread(() -> {
                if (failure == null) {
                    finishTransfer(success);
                    Toast.makeText(this, success, Toast.LENGTH_LONG).show();
                    showModsTab(true);
                } else {
                    finishTransfer("Falha ao atualizar CARL Shadows: " + failure);
                    new AlertDialog.Builder(this).setTitle("Falha ao atualizar CARL Shadows")
                            .setMessage(failure)
                            .setPositiveButton("OK", null).show();
                }
            });
        }, "CarlShadowsGitHubUpdate").start();
    }

    private byte[] fetchPrivateCarlShadowsFile(String fileName, String token, int maximumBytes)
            throws IOException {
        if (!"update.json".equals(fileName)
                && !fileName.matches("CARLShadows-[0-9]+\\.[0-9]+\\.[0-9]+\\.zip")) {
            throw new IOException("Nome de arquivo CARL Shadows não autorizado.");
        }

        String address = CARL_SHADOWS_API_ROOT + fileName + "?ref=" + CARL_SHADOWS_BRANCH;
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(45000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/vnd.github.raw+json");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            connection.setRequestProperty("User-Agent", "CARLBOOTSTRAP-Android");

            int code = connection.getResponseCode();
            if (code != 200) {
                String detail = "";
                InputStream response = code >= 400 ? connection.getErrorStream() : null;
                if (response != null) {
                    try (InputStream input = response) {
                        ByteArrayOutputStream output = new ByteArrayOutputStream();
                        byte[] buffer = new byte[2048];
                        int read;
                        while ((read = input.read(buffer)) != -1 && output.size() < 8192) {
                            output.write(buffer, 0, read);
                        }
                        detail = new String(output.toByteArray(),
                                java.nio.charset.StandardCharsets.UTF_8);
                    } catch (Exception ignored) {}
                }
                if (code == 401) {
                    throw new IOException("Token do GitHub inválido ou expirado. Reconfigure GitHub Privado nas configurações.");
                }
                if (code == 403) {
                    throw new IOException("GitHub respondeu HTTP 403. O token precisa ter Contents: Read and write e acesso ao CARLBOOTSTRAP.");
                }
                if (code == 404) {
                    throw new IOException("Pacote não encontrado na branch privada " + CARL_SHADOWS_BRANCH
                            + ". Verifique o acesso do token ao repositório.");
                }
                if (code >= 300 && code < 400) {
                    throw new IOException("O GitHub tentou redirecionar o download do mod; a resposta foi bloqueada por segurança.");
                }
                throw new IOException("GitHub respondeu HTTP " + code
                        + (detail.isEmpty() ? "." : ": " + detail));
            }

            long contentLength = connection.getContentLengthLong();
            if (contentLength > maximumBytes) {
                throw new IOException("Arquivo remoto ultrapassa o limite permitido.");
            }
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream(
                         contentLength > 0 ? (int) contentLength : 8192)) {
                byte[] buffer = new byte[16 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    if (output.size() > maximumBytes) {
                        throw new IOException("Download do CARL Shadows excedeu o limite permitido.");
                    }
                }
                if (output.size() == 0) throw new IOException("O GitHub retornou um arquivo vazio.");
                return output.toByteArray();
            }
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private String sha256Hex(byte[] data) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            }
            return result.toString();
        } catch (Exception error) {
            throw new IOException("Não foi possível calcular o SHA-256 do pacote.", error);
        }
    }

    private int compareVersions(String first, String second) throws IOException {
        try {
            String[] a = first.split("\\.");
            String[] b = second.split("\\.");
            for (int i = 0; i < 3; i++) {
                int left = Integer.parseInt(a[i]);
                int right = Integer.parseInt(b[i]);
                if (left != right) return left < right ? -1 : 1;
            }
            return 0;
        } catch (Exception invalid) {
            throw new IOException("A versão instalada do CARL Shadows é inválida.", invalid);
        }
    }

    private void installCarlShadowsArchive(byte[] archive, String expectedVersion) throws IOException {
        File folder = modsFolder();
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("Não foi possível criar a pasta Mods da instância.");
        }

        File root = folder.getCanonicalFile();
        File target = new File(root, "CarlShadows");
        if (!target.getCanonicalFile().getParentFile().equals(root)
                || !isManagedCarlShadows(target)) {
            throw new IOException("A pasta CARL Shadows atual deixou de ser gerenciada; ela foi preservada.");
        }

        Set<String> expectedEntries = new HashSet<>(Arrays.asList(
                "Mods/CarlShadows/modinfo.json",
                "Mods/CarlShadows/README.md",
                "Mods/CarlShadows/src/CarlShadowsModSystem.cs"));
        Set<String> seenEntries = new HashSet<>();
        File stage = File.createTempFile(".carlshadows-update-", "", root);
        File backup = null;
        boolean installed = false;
        try {
            if (!stage.delete() || !stage.mkdir()) {
                throw new IOException("Não foi possível preparar a instalação temporária do mod.");
            }

            long totalBytes = 0L;
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
                ZipEntry entry;
                byte[] buffer = new byte[16 * 1024];
                while ((entry = zip.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (entry.isDirectory() || !expectedEntries.contains(name) || !seenEntries.add(name)) {
                        throw new IOException("O ZIP contém caminho inesperado ou entrada duplicada: " + name);
                    }

                    String relative = name.substring("Mods/CarlShadows/".length());
                    File outputFile = new File(stage, relative);
                    String stagePrefix = stage.getCanonicalPath() + File.separator;
                    if (!outputFile.getCanonicalPath().startsWith(stagePrefix)) {
                        throw new IOException("O ZIP tentou gravar fora da pasta temporária.");
                    }
                    File parent = outputFile.getParentFile();
                    if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                        throw new IOException("Não foi possível criar a estrutura temporária do mod.");
                    }

                    long entryBytes = 0L;
                    try (FileOutputStream output = new FileOutputStream(outputFile)) {
                        int count;
                        while ((count = zip.read(buffer)) != -1) {
                            entryBytes += count;
                            totalBytes += count;
                            if (entryBytes > 8L * 1024L * 1024L
                                    || totalBytes > MAX_CARL_SHADOWS_UNPACKED_BYTES) {
                                throw new IOException("O conteúdo descompactado do mod excede o limite permitido.");
                            }
                            output.write(buffer, 0, count);
                        }
                        output.getFD().sync();
                    }
                    zip.closeEntry();
                }
            }

            if (!seenEntries.equals(expectedEntries)) {
                throw new IOException("O ZIP não contém todos os arquivos obrigatórios do CARL Shadows.");
            }

            File infoFile = new File(stage, "modinfo.json");
            if (infoFile.length() <= 0 || infoFile.length() > 64 * 1024) {
                throw new IOException("O modinfo.json publicado tem tamanho inválido.");
            }
            JSONObject info;
            try {
                info = new JSONObject(new String(Files.readAllBytes(infoFile.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8));
            } catch (org.json.JSONException malformed) {
                throw new IOException("O modinfo.json publicado não é um JSON válido.", malformed);
            }
            JSONObject dependencies = info.optJSONObject("dependencies");
            if (!"carlshadows".equals(info.optString("modid", ""))
                    || !"code".equalsIgnoreCase(info.optString("type", ""))
                    || !"Client".equalsIgnoreCase(info.optString("side", ""))
                    || !"1.22.8".equals(dependencies == null ? "" : dependencies.optString("game", ""))
                    || !expectedVersion.equals(info.optString("version", ""))) {
                throw new IOException("A identidade, dependência ou versão do mod baixado não passou na validação.");
            }

            File marker = new File(stage, ".carlbootstrap-managed");
            try (FileOutputStream output = new FileOutputStream(marker)) {
                output.write("CARLBOOTSTRAP managed mod - do not edit this marker\n"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                output.getFD().sync();
            }

            if (target.exists()) {
                backup = File.createTempFile(".carlshadows-previous-", "", root);
                if (!backup.delete() || !target.renameTo(backup)) {
                    throw new IOException("Não foi possível guardar a versão anterior do CARL Shadows.");
                }
            }

            if (!stage.renameTo(target)) {
                if (backup != null && backup.exists()) backup.renameTo(target);
                throw new IOException("Não foi possível substituir o CARL Shadows na pasta Mods.");
            }
            installed = true;
            stage = null;

            if (backup != null && backup.exists()) {
                deleteModTree(backup);
                backup = null;
            }
        } finally {
            if (stage != null && stage.exists()) deleteRecursivelyQuietly(stage);
            if (!installed && backup != null && backup.exists() && !target.exists()) {
                backup.renameTo(target);
            }
            if (installed && backup != null && backup.exists()) deleteRecursivelyQuietly(backup);
        }
    }

    private void installCarlShadowsLocally() {
        if (downloading || installingLocalMod) {
            setStatus("Já existe uma instalação de mod em andamento.");
            return;
        }

        installingLocalMod = true;
        postTransferProgress("Criando CARL Shadows na instância ativa...", 0L, -1L);
        new Thread(() -> {
            File folder = modsFolder();
            File stage = null;
            File backup = null;
            String error = null;
            try {
                if (!folder.isDirectory() && !folder.mkdirs()) {
                    throw new IOException("Não foi possível criar a pasta Mods da instância.");
                }

                File canonicalRoot = folder.getCanonicalFile();
                File target = new File(canonicalRoot, "CarlShadows");
                if (!target.getCanonicalFile().getParentFile().equals(canonicalRoot)) {
                    throw new IOException("O destino do mod está fora da pasta Mods.");
                }
                if (target.exists() && !isManagedCarlShadows(target)) {
                    throw new IOException("A pasta CarlShadows existente não pertence ao CARLBOOTSTRAP; ela foi preservada.");
                }

                stage = File.createTempFile(".carlshadows-stage-", "", canonicalRoot);
                if (!stage.delete() || !stage.mkdir()) {
                    throw new IOException("Não foi possível preparar a pasta temporária do mod.");
                }

                copyShadowAssetsRecursively("carlbootstrap-mods/CarlShadows", stage, 0);

                File info = new File(stage, "modinfo.json");
                File source = new File(stage, "src/CarlShadowsModSystem.cs");
                if (!info.isFile() || !source.isFile()) {
                    throw new IOException("Os arquivos internos do CARL Shadows estão incompletos no APK.");
                }

                String json = new String(Files.readAllBytes(info.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
                if (!json.toLowerCase(Locale.ROOT).contains("\"modid\"")
                        || !json.toLowerCase(Locale.ROOT).contains("carlshadows")
                        || !json.toLowerCase(Locale.ROOT).contains("\"type\"")
                        || !json.toLowerCase(Locale.ROOT).contains("code")) {
                    throw new IOException("O modinfo.json do CARL Shadows não passou pela validação.");
                }

                File marker = new File(stage, ".carlbootstrap-managed");
                try (FileOutputStream out = new FileOutputStream(marker)) {
                    out.write("CARLBOOTSTRAP managed mod - do not edit this marker\n"
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    out.getFD().sync();
                }

                if (target.exists()) {
                    backup = File.createTempFile(".carlshadows-backup-", "", canonicalRoot);
                    if (!backup.delete() || !target.renameTo(backup)) {
                        throw new IOException("Não foi possível guardar a versão anterior do mod.");
                    }
                }

                if (!stage.renameTo(target)) {
                    if (backup != null && backup.exists()) backup.renameTo(target);
                    throw new IOException("Não foi possível mover o mod para a pasta Mods.");
                }
                stage = null;

                if (backup != null && backup.exists()) {
                    deleteModTree(backup);
                    backup = null;
                }
            } catch (Exception exception) {
                error = exception.getMessage() == null
                        ? exception.getClass().getSimpleName() : exception.getMessage();
            } finally {
                if (stage != null && stage.exists()) {
                    try { deleteModTree(stage); } catch (Exception ignored) {}
                }
                if (backup != null && backup.exists()) {
                    File target = new File(folder, "CarlShadows");
                    if (!target.exists()) backup.renameTo(target);
                }
                installingLocalMod = false;
            }

            final String result = error;
            runOnUiThread(() -> {
                if (result == null) {
                    finishTransfer("CARL Shadows criado na pasta Mods da instância ativa.");
                    Toast.makeText(this, "CARL Shadows instalado localmente.", Toast.LENGTH_LONG).show();
                    showModsTab(true);
                } else {
                    finishTransfer("Falha ao criar CARL Shadows: " + result);
                    new AlertDialog.Builder(this).setTitle("Falha ao criar o mod")
                            .setMessage(result).setPositiveButton("OK", null).show();
                }
            });
        }, "CarlShadowsLocalInstall").start();
    }

    private void copyShadowAssetsRecursively(String assetPath, File destination, int depth)
            throws IOException {
        if (depth > 12) throw new IOException("Estrutura de arquivos do mod muito profunda.");
        String[] children = getAssets().list(assetPath);
        if (children != null && children.length > 0) {
            if (!destination.isDirectory() && !destination.mkdirs()) {
                throw new IOException("Não foi possível criar " + destination.getName());
            }
            for (String child : children) {
                copyShadowAssetsRecursively(assetPath + "/" + child,
                        new File(destination, child), depth + 1);
            }
            return;
        }

        File parent = destination.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Não foi possível criar a pasta " + parent.getName());
        }
        try (InputStream input = getAssets().open(assetPath);
             FileOutputStream output = new FileOutputStream(destination)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            output.getFD().sync();
        }
    }

    private void confirmRemoveCarlShadows() {
        File target = new File(modsFolder(), "CarlShadows");
        if (!isManagedCarlShadows(target)) {
            setStatus("A pasta CARL Shadows não é gerenciada pelo CARLBOOTSTRAP.");
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Remover CARL Shadows")
                .setMessage("Apagar somente a pasta CARL Shadows criada pelo CARLBOOTSTRAP? "
                        + "Os demais mods e os saves serão mantidos.")
                .setNegativeButton("CANCELAR", null)
                .setPositiveButton("REMOVER", (dialog, which) -> {
                    try {
                        File root = modsFolder().getCanonicalFile();
                        File canonical = target.getCanonicalFile();
                        if (!canonical.getParentFile().equals(root)
                                || !isManagedCarlShadows(canonical)) {
                            throw new IOException("A pasta deixou de ser um mod gerenciado.");
                        }
                        deleteModTree(canonical);
                        setStatus("CARL Shadows removido. Outros mods e saves não foram alterados.");
                        showModsTab(true);
                    } catch (IOException exception) {
                        setStatus("Falha ao remover CARL Shadows: " + exception.getMessage());
                    }
                }).show();
    }

    private void deleteModTree(File file) throws IOException {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteModTree(child);
            }
        }
        if (file.exists() && !file.delete()) {
            throw new IOException("Não foi possível remover " + file.getName());
        }
    }

    private void showInstalledMods() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(7), dp(8), dp(7), dp(12));
        scroll.addView(list);
        contentHost.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        File folder = modsFolder();
        addCarlShadowsLocalOption(list);
        File[] mods = folder.listFiles(file -> file.isFile()
                && file.getName().toLowerCase(Locale.ROOT).endsWith(".zip")
                || file.isDirectory() && !file.getName().equalsIgnoreCase("CarlShadows")
                && new File(file, "modinfo.json").isFile());
        if (mods == null || mods.length == 0) {
            boolean hasCarlShadows = new File(folder, "CarlShadows/modinfo.json").isFile();
            if (!hasCarlShadows) {
                TextView empty = text(list, folder.isDirectory()
                        ? "Nenhum mod instalado nesta instância."
                        : "A pasta Mods ainda não existe. Instale um mod pelo banco oficial.",
                        12, Color.WHITE);
                empty.setPadding(dp(12), dp(15), dp(12), dp(15));
            }
            return;
        }
        Arrays.sort(mods, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        TextView count = text(list, mods.length + " MOD(S) INSTALADO(S)", 9, 0xffc4d7a5);
        count.setPadding(dp(4), dp(3), dp(4), dp(8));
        for (File file : mods) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(7), dp(8), dp(7));
            row.setBackgroundColor(0x99131d13);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            rowParams.bottomMargin = dp(4);
            list.addView(row, rowParams);
            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            TextView name = text(labels, file.getName(), 11, Color.WHITE);
            name.setMaxLines(2);
            String installedStatus = file.isDirectory() ? "MOD EM PASTA" : readableSize(file.length());
            int installedStatusColor = 0xffb3bea8;
            if (file.isFile()
                    && file.getName().toLowerCase(Locale.ROOT).endsWith(".zip")
                    && readModId(file).isEmpty()) {
                installedStatus = "MODINFO INVÁLIDO - REMOVER";
                installedStatusColor = 0xffff9d83;
            }
            text(labels, installedStatus, 9, installedStatusColor);
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            addModConfigButton(row, file, file.getName());
            Button remove = button("REMOVER", false);
            remove.setOnClickListener(v -> confirmRemove(file));
            row.addView(remove, new LinearLayout.LayoutParams(dp(92), dp(34)));
        }
    }

    private void confirmRemove(File mod) {
        boolean directoryMod = mod != null && mod.isDirectory()
                && new File(mod, "modinfo.json").isFile();
        new AlertDialog.Builder(this)
                .setTitle("Remover mod")
                .setMessage("Apagar " + mod.getName() + " da instância ativa?\n"
                        + (directoryMod ? "A pasta inteira deste mod será removida." :
                        "O arquivo não poderá ser recuperado pelo launcher."))
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("REMOVER", (dialog, which) -> {
                    try {
                        File root = modsFolder().getCanonicalFile();
                        File target = mod.getCanonicalFile();
                        if (!root.equals(target.getParentFile()))
                            throw new IOException("Arquivo fora da pasta Mods.");
                        if (target.isDirectory()) {
                            if (!new File(target, "modinfo.json").isFile())
                                throw new IOException("A pasta não contém modinfo.json.");
                            deleteUserModTree(root, target);
                        } else if (!target.delete()) {
                            throw new IOException("Não foi possível remover o arquivo.");
                        }
                        setStatus("Mod removido: " + mod.getName());
                        showModsTab(true);
                    } catch (IOException e) {
                        setStatus("Falha ao remover: " + e.getMessage());
                    }
                }).show();
    }

    private void deleteUserModTree(File modsRoot, File file) throws IOException {
        if (java.nio.file.Files.isSymbolicLink(file.toPath())) {
            java.nio.file.Files.delete(file.toPath());
            return;
        }
        File canonicalRoot = modsRoot.getCanonicalFile();
        File canonical = file.getCanonicalFile();
        if (!canonical.getPath().startsWith(canonicalRoot.getPath() + File.separator)) {
            throw new IOException("Um item do mod aponta para fora da pasta Mods; remoção interrompida.");
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteUserModTree(canonicalRoot, child);
            }
        }
        if (file.exists() && !file.delete()) {
            throw new IOException("Não foi possível remover " + file.getName());
        }
    }

    private File modsFolder() {
        return new File(CarlInstances.dataHome(this), ".config/VintagestoryData/Mods");
    }

    private String readableSize(long bytes) {
        if (bytes >= 1024L * 1024L) return String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576.0);
        return (bytes / 1024L) + " KiB";
    }

    private String safeFileName(String raw) {
        String name = raw == null ? "mod.zip" : raw.trim();
        try { name = URLDecoder.decode(name, "UTF-8"); }
        catch (Exception ignored) {}
        name = new File(name).getName().replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "mod.zip";
        if (!name.toLowerCase(Locale.ROOT).endsWith(".zip")) name += ".zip";
        return name;
    }

    private boolean isOfficialModHost(String host) {
        return "mods.vintagestory.at".equals(host)
                || "moddbcdn.vintagestory.at".equals(host)
                || (host != null && host.endsWith(".vintagestory.at"));
    }

    private boolean isVersionsHost(String host) {
        return "vsversions.com".equals(host) || "www.vsversions.com".equals(host);
    }

    private boolean isVersionsDownloadHost(String host) {
        return "cdn.vintagestory.at".equals(host)
                || "account.vintagestory.at".equals(host);
    }

    private String lower(String host) {
        return host == null ? "" : host.toLowerCase(Locale.ROOT);
    }

    private GradientDrawable background(boolean selected) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                selected ? new int[]{0x995c7840, 0x7734472c}
                        : new int[]{0x88505d45, 0x66313d2a});
        drawable.setCornerRadius(0);
        drawable.setStroke(dp(1), selected ? 0x887d9c59 : 0x556f8060);
        return drawable;
    }

    private TextView text(LinearLayout parent, String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        parent.addView(view);
        return view;
    }

    private Button button(String label, boolean selected) {
        Button result = new Button(this);
        result.setText(label);
        result.setTextColor(Color.WHITE);
        result.setTextSize(10);
        result.setAllCaps(false);
        result.setMinHeight(dp(34));
        result.setPadding(dp(8), 0, dp(8), 0);
        result.setBackground(background(selected));
        return result;
    }

    private void setStatus(String message) {
        if (status != null) status.setText(message == null ? "" : message);
    }

    @Override
    public void onBackPressed() {
        if (browser != null && browser.canGoBack() && !installedTab) browser.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (browser != null) {
            browser.stopLoading();
            browser.setWebChromeClient(null);
            browser.setWebViewClient(null);
            browser.destroy();
            browser = null;
        }
        super.onDestroy();
    }
}
