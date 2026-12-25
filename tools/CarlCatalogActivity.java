package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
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
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** External Vintage Story catalogs with direct, validated installation/removal of Mod DB ZIPs. */
public final class CarlCatalogActivity extends Activity {
    private static final String VERSIONS_URL = "https://www.vsversions.com/";
    private static final String MODS_URL = "https://mods.vintagestory.at/list/mod";
    private static final long MAX_MOD_BYTES = 512L * 1024L * 1024L;
    private static final int MODE_VERSIONS = 0;
    private static final int MODE_MODS = 1;

    private int mode = MODE_MODS;
    private boolean installedTab;
    private FrameLayout contentHost;
    private WebView browser;
    private TextView status;
    private Button browseTab;
    private Button installedTabButton;
    private volatile boolean downloading;

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + .5f);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        mode = "versions".equals(getIntent().getStringExtra("mode"))
                ? MODE_VERSIONS : MODE_MODS;
        installedTab = getIntent().getBooleanExtra("installed", false);

        getWindow().setStatusBarColor(0x990a1009);
        getWindow().setNavigationBarColor(0x990a1009);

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
                    "Escolha a versão e baixe o pacote correspondente. Downloads são salvos na pasta Downloads do Android.",
                    10, 0xffd5ddcb);
            note.setPadding(dp(9), dp(5), dp(9), dp(7));
        }

        contentHost = new FrameLayout(this);
        contentHost.setBackgroundColor(0x33101710);
        shell.addView(contentHost, new LinearLayout.LayoutParams(-1, 0, 1));
        status = text(shell, "Conectando ao catálogo...", 10, 0xffd1d8c6);
        status.setMaxLines(2);
        status.setPadding(dp(8), dp(5), dp(8), dp(2));

        if (mode == MODE_VERSIONS) showVersionsBrowser();
        else showModsTab(installedTab);
        setContentView(root);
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
            else enqueueVersionDownload(url, userAgent, disposition, mimeType);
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
                        ? "Mod DB oficial • ZIPs podem ser instalados nesta instância."
                        : "VSVersions • downloads vão para Downloads do Android.");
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

    private void enqueueVersionDownload(String rawUrl, String userAgent,
                                        String disposition, String mimeType) {
        Uri uri = Uri.parse(rawUrl);
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            setStatus("Download bloqueado: conexão HTTPS obrigatória.");
            return;
        }
        try {
            String name = safeFileName(URLUtil.guessFileName(rawUrl, disposition, mimeType));
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (manager == null) throw new IOException("DownloadManager indisponível");
            DownloadManager.Request request = new DownloadManager.Request(uri);
            request.setTitle(name);
            request.setDescription("Vintage Story • CARLBOOTSTRAP");
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(false);
            if (mimeType != null && !mimeType.isEmpty()) request.setMimeType(mimeType);
            if (userAgent != null && !userAgent.isEmpty())
                request.addRequestHeader("User-Agent", userAgent);
            String cookie = CookieManager.getInstance().getCookie(rawUrl);
            if (cookie != null && !cookie.isEmpty()) request.addRequestHeader("Cookie", cookie);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            long id = manager.enqueue(request);
            setStatus("Download iniciado: " + name + " • confira a notificação do Android.");
            Toast.makeText(this, "Download iniciado (#" + id + ")", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            setStatus("Falha ao iniciar download: " + e.getMessage());
        }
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
        setStatus("Baixando e verificando " + fileName + "...");
        new Thread(() -> {
            File temp = null;
            String error = null;
            try {
                File folder = modsFolder();
                if (!folder.isDirectory() && !folder.mkdirs())
                    throw new IOException("Não foi possível criar a pasta Mods.");
                temp = File.createTempFile(".carl-mod-", ".part", folder);
                downloadOfficialZip(rawUrl, temp);
                if (!containsModInfo(temp))
                    throw new IOException("O ZIP não contém modinfo.json; não foi instalado.");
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
                    setStatus("Mod instalado: " + fileName);
                    Toast.makeText(this, "Mod instalado: " + fileName, Toast.LENGTH_LONG).show();
                    if (installedTab) showModsTab(true);
                } else {
                    setStatus("Falha ao instalar " + fileName + ": " + result);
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
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_MOD_BYTES) throw new IOException("Download ultrapassou 512 MiB.");
                    out.write(buffer, 0, read);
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
        try (ZipFile zip = new ZipFile(zipPath)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory() && "modinfo.json".equalsIgnoreCase(entry.getName())) return true;
            }
        } catch (IOException ignored) {}
        return false;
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
        File[] mods = folder.listFiles(file -> file.isFile()
                && file.getName().toLowerCase(Locale.ROOT).endsWith(".zip"));
        if (mods == null || mods.length == 0) {
            TextView empty = text(list, folder.isDirectory()
                    ? "Nenhum ZIP de mod instalado nesta instância."
                    : "A pasta Mods ainda não existe. Instale um mod pelo banco oficial.",
                    12, Color.WHITE);
            empty.setPadding(dp(12), dp(15), dp(12), dp(15));
            return;
        }
        Arrays.sort(mods, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        TextView count = text(list, mods.length + " MOD(S) ZIP INSTALADO(S)", 9, 0xffc4d7a5);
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
            text(labels, readableSize(file.length()), 9, 0xffb3bea8);
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            Button remove = button("REMOVER", false);
            remove.setOnClickListener(v -> confirmRemove(file));
            row.addView(remove, new LinearLayout.LayoutParams(dp(92), dp(34)));
        }
    }

    private void confirmRemove(File mod) {
        new AlertDialog.Builder(this)
                .setTitle("Remover mod")
                .setMessage("Apagar " + mod.getName() + " da instância ativa?\n"
                        + "O arquivo não poderá ser recuperado pelo launcher.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("REMOVER", (dialog, which) -> {
                    try {
                        File root = modsFolder().getCanonicalFile();
                        File target = mod.getCanonicalFile();
                        if (!root.equals(target.getParentFile()))
                            throw new IOException("Arquivo fora da pasta Mods.");
                        if (!target.delete()) throw new IOException("Não foi possível remover o arquivo.");
                        setStatus("Mod removido: " + mod.getName());
                        showModsTab(true);
                    } catch (IOException e) {
                        setStatus("Falha ao remover: " + e.getMessage());
                    }
                }).show();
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
