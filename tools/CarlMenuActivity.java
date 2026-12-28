package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.Toast;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.RadioButton;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import git.artdeell.dnbootstrap.io.IOUtil;

/** CARLBOOTSTRAP responsive mobile launcher with Android SAF import for customized game files. */
public final class CarlMenuActivity extends Activity {
    private static final int REQUEST_FOLDER = 1131;
    private static final int REQUEST_FILES = 1132;
    private static final int REQUEST_RUNTIME = 2103;
    private static final int REQUEST_DEBUG_LOG = 1133;
    private static final int REQUEST_PROFILE_PHOTO = 1134;
    private static final long MAX_PROFILE_PHOTO_BYTES = 32L * 1024 * 1024;
    private TextView runtimeSettingsInfo;
    private volatile boolean runtimePreparing;
    private volatile boolean runtimeImporting;
    private static final String[] PROJECTION = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
    };
    private static final long MAX_TOTAL_BYTES = 6L * 1024 * 1024 * 1024;
    private static final int MAX_FILES = 50000;

    private TextView status;
    private LinearLayout operationStatusCard;
    private ProgressBar transferProgress;
    private Button cancelButton;
    private volatile boolean cancelled;
    private volatile boolean busy;
    private long bytesCopied;
    private int filesCopied;
    private String fileSubfolder = "";

    // CARLBOOTSTRAP landscape launcher UI v3 — transparent panels over the supplied Reference background.
    private LinearLayout contentColumn;
    private LinearLayout navigationBar;
    private TextView[] navigationItems = new TextView[6];
    private int currentPage = 0;
    private TextView profileNameView;
    private TextView profileSubtitleView;
    private FrameLayout profileAvatarFrame;
    private CarlPlayerModelView profileAvatarView;
    private ImageView profileAvatarPhotoView;
    private String profileAvatarKey = "";
    private boolean activityResumed;
    private TextView profileModelStatus;
    private AlertDialog profileDialog;
    private CarlPlayerModelView profileModelView;
    private CarlPlayerProfile.Profile currentProfile;

    private static final int PAGE_HOME = 0;
    private static final int PAGE_INSTALLS = 1;
    private static final int PAGE_FILES = 2;
    private static final int PAGE_DOWNLOADS = 3;
    private static final int PAGE_MODS = 4;
    private static final int PAGE_SETTINGS = 5;

    private static final int BG_ROOT = 0xff10170f;
    private static final int BG_CARD = 0x9a182116;
    private static final int BG_CARD_ALT = 0x80151d13;
    private static final int ACCENT_GREEN = 0xff9bb86a;
    private static final int ACCENT_AMBER = 0xffbd8140;
    private static final int TEXT_MUTED = 0xffb4b9a9;

    private int dp(int n) {
        return (int) (n * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            CarlInstances.migrate(getFilesDir());
        } catch (IOException e) {
            Toast.makeText(this, "Migração de instâncias: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
        final boolean previousDebugReport = CarlDiagnostics.collectPrevious(this);
        CarlDiagnostics.restoreOpenGlDebug(this);

        // Full-screen scenic background is optional until Reference/background.png is supplied.
        FrameLayout root = new FrameLayout(this);
        ImageView backdrop = new ImageView(this);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap backgroundBitmap = loadBackgroundBitmap();
        if (backgroundBitmap != null) backdrop.setImageBitmap(backgroundBitmap);
        else backdrop.setBackgroundColor(BG_ROOT);
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        View tint = new View(this);
        tint.setBackgroundColor(0x8f070c07);
        root.addView(tint, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.HORIZONTAL);
        shell.setPadding(dp(9), dp(8), dp(9), dp(8));
        root.addView(shell, new FrameLayout.LayoutParams(-1, -1));

        // Reference-style left rail: square edges, thin separators and translucent surfaces.
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setPadding(dp(12), dp(13), dp(12), dp(10));
        sidebar.setBackgroundColor(0xc710170f);
        shell.addView(sidebar, new LinearLayout.LayoutParams(dp(176), -1));

        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);
        brandRow.setPadding(dp(2), dp(2), dp(2), dp(2));
        brandRow.setBackground(makeBackground(new int[]{0x442b3828, 0x2210170f},
                GradientDrawable.Orientation.TOP_BOTTOM, 0, 0x557f9565));

        profileAvatarFrame = new FrameLayout(this);
        profileAvatarFrame.setBackground(makeBackground(new int[]{0xff263526, 0xff263526},
                GradientDrawable.Orientation.TOP_BOTTOM, dp(11), 0xff91ad65));
        profileAvatarFrame.setClipToOutline(true);
        profileAvatarFrame.setContentDescription("Modelo 3D do personagem");
        brandRow.addView(profileAvatarFrame,
                new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(9), 0, 0, 0);
        profileNameView = addText(brandText, "Jogador", 13, Color.WHITE);
        profileNameView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        profileNameView.setMaxLines(1);
        profileNameView.setEllipsize(TextUtils.TruncateAt.END);
        profileSubtitleView = addText(brandText, "PERFIL DO JOGADOR", 8, TEXT_MUTED);
        profileSubtitleView.setLetterSpacing(0.08f);
        brandRow.addView(brandText, new LinearLayout.LayoutParams(0, -2, 1));
        sidebar.addView(brandRow);
        brandRow.setFocusable(true);
        brandRow.setOnClickListener(v -> showPlayerProfile());
        brandRow.setContentDescription("Abrir perfil do jogador");

        View railDivider = new View(this);
        railDivider.setBackgroundColor(0x557f9565);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, dp(1));
        dividerParams.topMargin = dp(15);
        dividerParams.bottomMargin = dp(12);
        sidebar.addView(railDivider, dividerParams);

        navigationBar = new LinearLayout(this);
        navigationBar.setOrientation(LinearLayout.VERTICAL);
        navigationBar.setGravity(Gravity.TOP);
        String[] labels = {"Início", "Instalações", "Arquivos", "Versões", "Mods", "Ajustes"};
        String[] icons = {"⌂", "▦", "▤", "↓", "✣", "⚙"};
        for (int i = 0; i < labels.length; i++) {
            final int page = i;
            TextView item = new TextView(this);
            item.setText(icons[i] + "    " + labels[i]);
            item.setTextColor(TEXT_MUTED);
            item.setTextSize(12);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(11), 0, dp(7), 0);
            item.setBackground(makeBackground(new int[]{0x0010170f, 0x0010170f},
                    GradientDrawable.Orientation.TOP_BOTTOM, 0, Color.TRANSPARENT));
            LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(-1, dp(43));
            navParams.bottomMargin = dp(3);
            navigationBar.addView(item, navParams);
            navigationItems[i] = item;
            item.setOnClickListener(v -> showPage(page));
        }
        sidebar.addView(navigationBar, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView railFooter = addText(sidebar, "ANDROID ARM64  •  OPENGL", 8, 0xffa8b497);
        railFooter.setLetterSpacing(0.04f);

        // Main workspace.
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dp(17), dp(7), dp(14), dp(5));
        shell.addView(main, new LinearLayout.LayoutParams(0, -1, 1));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), dp(1), dp(3), dp(7));
        TextView headerTitle = addText(header, "VINTAGE STORY  /  GAME LAUNCHER", 10, 0xffd0d9c4);
        headerTitle.setLetterSpacing(0.09f);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TextView headerSettings = new TextView(this);
        headerSettings.setText("⚙");
        headerSettings.setTextColor(0xffe4e8d9);
        headerSettings.setTextSize(18);
        headerSettings.setGravity(Gravity.CENTER);
        headerSettings.setBackground(makeBackground(new int[]{0x88263123, 0x77171f16},
                GradientDrawable.Orientation.TOP_BOTTOM, 0, 0x557f9565));
        headerSettings.setOnClickListener(v -> showPage(PAGE_SETTINGS));
        header.addView(headerSettings, new LinearLayout.LayoutParams(dp(39), dp(35)));
        main.addView(header);

        // Page content scrolls independently; the left rail and launch controls stay visible.
        ScrollView pageScroll = new ScrollView(this);
        pageScroll.setFillViewport(true);
        pageScroll.setClipToPadding(false);
        contentColumn = new LinearLayout(this);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        contentColumn.setPadding(dp(2), dp(10), dp(2), dp(15));
        pageScroll.addView(contentColumn, new ScrollView.LayoutParams(-1, -2));
        main.addView(pageScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        // Persistent operation status, now a flat translucent strip.
        operationStatusCard = makeCard(main, BG_CARD_ALT);
        operationStatusCard.setOrientation(LinearLayout.HORIZONTAL);
        operationStatusCard.setGravity(Gravity.CENTER_VERTICAL);
        operationStatusCard.setPadding(dp(10), dp(5), dp(10), dp(5));
        status = new TextView(this);
        status.setText("");
        status.setTextColor(TEXT_MUTED);
        status.setTextSize(10);
        status.setMaxLines(2);
        operationStatusCard.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        transferProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        transferProgress.setMax(1000);
        transferProgress.setIndeterminate(false);
        transferProgress.setVisibility(View.GONE);
        LinearLayout.LayoutParams transferParams =
                new LinearLayout.LayoutParams(dp(112), dp(5));
        transferParams.leftMargin = dp(8);
        operationStatusCard.addView(transferProgress, transferParams);
        cancelButton = addButton(operationStatusCard, "CANCELAR", () -> cancelled = true);
        cancelButton.setVisibility(View.GONE);
        cancelButton.setMinHeight(dp(34));
        operationStatusCard.setVisibility(View.GONE);

        // No bottom play button: the page content occupies the available height.
        setContentView(root);
        hideSystemBars();
        refreshInstanceLabel();
        showPage(PAGE_HOME);
        if (previousDebugReport) root.post(() -> showDebugReportDialog());
        root.post(() -> CarlUpdateManager.checkForUpdates(CarlMenuActivity.this));
    }

    private Bitmap loadBackgroundBitmap() {
        String[] names = {"carlbootstrap-background.webp", "carlbootstrap-background.png",
                "carlbootstrap-background.jpg", "carlbootstrap-background.jpeg"};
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
                // The user-provided Reference background is optional during development.
            }
        }
        return null;
    }

    private void launchGame() {
        if (busy) return;
        startActivity(new Intent(this, AssetsCheckActivity.class));
    }

    private void showPage(int page) {
        if (page < PAGE_HOME || page > PAGE_SETTINGS) page = PAGE_HOME;
        currentPage = page;
        contentColumn.removeAllViews();
        String[] overlines = {"PAINEL PRINCIPAL", "GERENCIAR INSTALAÇÕES",
                "ARQUIVOS DO JOGO", "CATÁLOGO DE VERSÕES",
                "MODS DO VINTAGE STORY", "PREFERÊNCIAS"};
        String[] titles = {"Seu mundo começa aqui", "Suas instalações",
                "Arquivos e conteúdo", "Versões do Vintage Story",
                "Gerenciador de mods", "Configurações"};
        String[] descriptions = {
                "Abra o Vintage Story ou continue organizando suas instâncias.",
                "Mantenha versões e mundos separados, sem misturar os saves.",
                "Atualize arquivos modificados sem apagar o restante da instalação.",
                "Consulte o arquivo de versões e baixe releases pelo VSVersions.",
                "Explore o banco oficial de mods e gerencie os arquivos instalados.",
                "Ajuste o launcher, o runtime .NET e os controles."
        };
        addText(contentColumn, overlines[page], 9, ACCENT_GREEN);
        TextView title = addText(contentColumn, titles[page], 25, Color.WHITE);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        TextView description = addText(contentColumn, descriptions[page], 12, TEXT_MUTED);
        description.setPadding(0, 0, 0, dp(12));

        if (page == PAGE_HOME) buildHomePage();
        else if (page == PAGE_INSTALLS) buildInstallPage();
        else if (page == PAGE_FILES) buildFilesPage();
        else if (page == PAGE_DOWNLOADS) buildDownloadsPage();
        else if (page == PAGE_MODS) buildModsPage();
        else buildSettingsPage();

        updateNavigationSelection();
    }

    private void buildDownloadsPage() {
        LinearLayout catalog = makeCard(contentColumn, BG_CARD);
        addText(catalog, "ARQUIVO EXTERNO", 9, ACCENT_GREEN);
        addText(catalog, "Abra o VSVersions dentro do launcher. Ao baixar um pacote Linux (.tar.gz), "
                + "o CARLBOOTSTRAP instala diretamente na pasta privada da instância ativa, sem usar Downloads.", 12, Color.WHITE);
        addPrimaryButton(catalog, "ABRIR CATÁLOGO DE VERSÕES", () -> openCatalog("versions"));
        addText(catalog, "A página oferece pacotes para diferentes sistemas. O pacote Linux "
                + "x64 não é automaticamente compatível com Android ARM64/Bionic; confira a "
                + "plataforma antes de importar o arquivo.", 10, TEXT_MUTED);
    }

    private void buildModsPage() {
        LinearLayout mods = makeCard(contentColumn, BG_CARD);
        addText(mods, "VINTAGE STORY MOD DB", 9, ACCENT_GREEN);
        addText(mods, "Navegue pelo banco oficial, instale arquivos ZIP diretamente na pasta "
                + "Mods da instância atual ou remova mods instalados.", 12, Color.WHITE);
        addPrimaryButton(mods, "ABRIR BANCO DE MODS", () -> openCatalog("mods"));
        addButton(mods, "GERENCIAR MODS INSTALADOS", () -> {
            Intent intent = new Intent(this, CarlCatalogActivity.class);
            intent.putExtra("mode", "mods");
            intent.putExtra("tab", "installed");
            startActivity(intent);
        });
    }

    private void openCatalog(String mode) {
        Intent intent = new Intent(this, CarlCatalogActivity.class);
        intent.putExtra("mode", mode);
        startActivity(intent);
    }

    private void buildHomePage() {
        File gameDir = CarlInstances.gameDir(this);
        boolean installed = new File(gameDir, "Vintagestory.dll").isFile()
                && new File(gameDir, "assets").isDirectory();

        LinearLayout hero = makeCard(contentColumn, 0xe52b3b20);
        hero.setBackground(makeBackground(new int[]{0xe53b512b, 0xe51d2a19},
                GradientDrawable.Orientation.TL_BR, dp(18), 0xff617b45));
        TextView eyebrow = addText(hero, "VINTAGE STORY  •  CARL LAUNCHER", 10, 0xffd9e4bf);
        eyebrow.setLetterSpacing(0.06f);
        TextView gameTitle = addText(hero, "Vintage Story", 27, Color.WHITE);
        gameTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        addText(hero, installed ? "Arquivos do jogo detectados" : "Instalação ainda não configurada",
                13, installed ? 0xffd2e7a8 : 0xffffd29e);
        addText(hero, installed
                ? "Sua instalação está pronta para preparar o runtime e iniciar."
                : "Importe o pacote .tar.gz original para começar. Suas instâncias ficam separadas.",
                12, 0xffe0e5d8);
        addPrimaryButton(hero, installed ? "VERIFICAR INSTALAÇÃO" : "INSTALAR JOGO (.tar.gz)",
                this::launchGame);

        LinearLayout instanceCard = makeCard(contentColumn, BG_CARD);
        addText(instanceCard, "INSTÂNCIA ATUAL", 10, ACCENT_GREEN);
        addText(instanceCard, CarlInstances.name(getFilesDir(), CarlInstances.active(getFilesDir())),
                18, Color.WHITE);
        addText(instanceCard, gameVersionSummary(gameDir), 12, TEXT_MUTED);
        addButton(instanceCard, "GERENCIAR INSTALAÇÕES", () -> showPage(PAGE_INSTALLS));

        addText(contentColumn, "ACESSO RÁPIDO", 11, ACCENT_GREEN);
        addQuickAction(contentColumn, "ARQUIVOS MODIFICADOS",
                "Importar DLLs, texturas e pastas", "▣", () -> showPage(PAGE_FILES));
        addQuickAction(contentColumn, "RUNTIME E GRÁFICOS",
                "Compatibilidade .NET e tela", "⚙", () -> showPage(PAGE_SETTINGS));
    }

    private void buildInstallPage() {
        LinearLayout active = makeCard(contentColumn, BG_CARD);
        addText(active, "EM USO", 10, ACCENT_GREEN);
        String activeId = CarlInstances.active(getFilesDir());
        addText(active, CarlInstances.name(getFilesDir(), activeId), 19, Color.WHITE);
        addText(active, CarlInstances.engineLabel(getFilesDir(), activeId), 11, ACCENT_GREEN);
        addText(active, gameVersionSummary(CarlInstances.gameDir(this)), 12, TEXT_MUTED);
        if (CarlInstances.isRust(getFilesDir())) {
            addText(active, "A biblioteca Rust nativa analisa os assets e identifica candidatos "
                    + "a aceleração. O motor original .NET ainda executa o jogo nesta fase.",
                    11, TEXT_MUTED);
            addButton(active, "ANALISAR ASSETS COM RUST", this::analyzeRustAssets);
        }
        addButton(active, "TROCAR INSTÂNCIA", this::chooseInstance);
        addButton(active, "NOVA INSTÂNCIA", this::newInstance);
        addButton(active, "IMPORTAR / REINSTALAR JOGO (.tar.gz)", this::launchGame);

        LinearLayout other = makeCard(contentColumn, BG_CARD);
        addText(other, "MANUTENÇÃO", 10, ACCENT_GREEN);
        addText(other, "As instalações são isoladas. Remover uma instância não apaga as outras.",
                12, TEXT_MUTED);
        addButton(other, "APAGAR INSTÂNCIA NÃO ATIVA", this::deleteInstance);
        addText(contentColumn, "Cada instância mantém seus próprios arquivos e saves.",
                11, TEXT_MUTED);
    }

    private void buildFilesPage() {
        LinearLayout importing = makeCard(contentColumn, BG_CARD);
        addText(importing, "IMPORTAR CONTEÚDO", 10, ACCENT_GREEN);
        addText(importing, "Atualize o jogo com arquivos próprios ou versões modificadas.",
                12, TEXT_MUTED);
        addButton(importing, "IMPORTAR PASTA MODIFICADA", this::chooseFolder);
        addButton(importing, "IMPORTAR ARQUIVOS (DLL / TEXTURAS)", this::chooseFileDestination);

        LinearLayout folders = makeCard(contentColumn, BG_CARD);
        addText(folders, "ABRIR PASTAS", 10, ACCENT_GREEN);
        addButton(folders, "ARQUIVOS DO JOGO", () -> openInternalFolder(
                CarlInstances.gameDir(this)));
        addButton(folders, "MODS E SAVES", () -> openInternalFolder(
                new File(CarlInstances.dataHome(this), ".config/VintagestoryData")));

        LinearLayout warning = makeCard(contentColumn, BG_CARD_ALT);
        addText(warning, "ANTES DE IMPORTAR", 10, 0xffffd29e);
        addText(warning, "Feche o jogo. Arquivos com o mesmo nome serão substituídos; "
                + "os outros serão preservados. A origem pode estar em Documentos/CARLBOOTSTRAP.",
                12, TEXT_MUTED);
    }

    private void buildSettingsPage() {
        LinearLayout window = makeCard(contentColumn, BG_CARD);
        addText(window, "JANELA E TELA", 10, ACCENT_GREEN);
        boolean fullscreen = getSharedPreferences("carl_perf", MODE_PRIVATE).getBoolean("fullscreen", true);
        boolean cutout = getSharedPreferences("carl_perf", MODE_PRIVATE).getBoolean("use_cutout", true);
        addButton(window, "TELA CHEIA: " + (fullscreen ? "ATIVADA" : "DESATIVADA"), () -> {
            boolean next = !getSharedPreferences("carl_perf", MODE_PRIVATE).getBoolean("fullscreen", true);
            getSharedPreferences("carl_perf", MODE_PRIVATE).edit().putBoolean("fullscreen", next).apply();
            showPage(PAGE_SETTINGS);
        });
        addButton(window, "USAR RECORTE DA CÂMERA: " + (cutout ? "SIM" : "NÃO"), () -> {
            boolean next = !getSharedPreferences("carl_perf", MODE_PRIVATE).getBoolean("use_cutout", true);
            getSharedPreferences("carl_perf", MODE_PRIVATE).edit().putBoolean("use_cutout", next).apply();
            showPage(PAGE_SETTINGS);
        });

        LinearLayout debug = makeCard(contentColumn, BG_CARD);
        addText(debug, "DIAGNÓSTICO DO JOGO / SHADERS", 10, ACCENT_GREEN);
        boolean debugEnabled = CarlDiagnostics.enabled(this);
        addButton(debug, "MODO DEBUG: " + (debugEnabled ? "ATIVADO" : "DESATIVADO"), () -> {
            boolean next = !CarlDiagnostics.enabled(this);
            CarlDiagnostics.setEnabled(this, next);
            message(next
                    ? "Modo debug ativado. Depois de fechar ou ocorrer crash, o TXT será coletado na próxima abertura do launcher."
                    : "Modo debug desativado. Nenhum log novo será coletado.");
            showPage(PAGE_SETTINGS);
        });
        addButton(debug, "ABRIR / COPIAR / COMPARTILHAR ÚLTIMO LOG", this::showDebugReportDialog);
        addButton(debug, "IMPORTAR client-main.log / .txt", this::chooseDebugLogFile);
        addButton(debug, "GITHUB PRIVADO: " + (CarlGitHubLogUploader.isConfigured(this)
                ? "CONECTADO / CONFIGURAR" : "CONFIGURAR ENVIO AUTOMÁTICO"),
                this::showGitHubTokenDialog);
        addButton(debug, "ENVIAR ÚLTIMO LOG AO GITHUB AGORA", this::uploadLatestLogToGitHub);
        addText(debug, CarlGitHubLogUploader.status(this), 11, TEXT_MUTED);
        addButton(debug, "DEBUG OPENGL INTERNO: BLOQUEADO NO ANDROID", () -> {
            CarlDiagnostics.setOpenGlDebugArmed(this, false);
            CarlDiagnostics.setEnabled(this, true);
            message("O glDebugMode interno do Vintage Story pode travar drivers GLES/ANGLE no Android e foi bloqueado. A coleta normal de client-debug.log, client-main.log e logcat continua ativada.");
            showPage(PAGE_SETTINGS);
        });
        addText(debug, "O debug interno de OpenGL do Vintage Story não é ativado no Android porque pode derrubar drivers GLES/ANGLE antes de entrar no mundo. O modo debug do CARLBOOTSTRAP continua coletando client-debug.log, client-main.log, client-crash.log e logcat normalmente.",
                11, TEXT_MUTED);
        addText(debug, "O relatório reúne client-debug.log, client-main.log, client-crash.log, log.txt e mensagens do Android. Com o token do GitHub configurado, cada relatório novo é enviado automaticamente para o repositório privado CARLBOOTSTRAP, substituindo vintage-story-debug-log.txt. Sem token, o arquivo permanece somente no aparelho.",
                11, TEXT_MUTED);

        LinearLayout performance = makeCard(contentColumn, BG_CARD);
        addText(performance, "RESOLUÇÃO E DESEMPENHO", 10, ACCENT_GREEN);
        float scale = getSharedPreferences("carl_perf", MODE_PRIVATE).getFloat("render_scale", 1.0f);
        addText(performance, "Resolução interna manual: " + Math.round(scale * 100) + "%", 12, Color.WHITE);
        addButton(performance, "ESCOLHER RESOLUÇÃO (100% / 85% / 75%)", this::showRenderScaleDialog);
        addButton(performance, "PERFIL DE QUALIDADE — 100%", () -> applyRenderScale(1.0f));
        addButton(performance, "PERFIL EQUILIBRADO — 85%", () -> applyRenderScale(.85f));
        addButton(performance, "PERFIL ECONÔMICO — 75%", () -> applyRenderScale(.75f));
        boolean smartEnabled = CarlOptimization.enabled(getFilesDir());
        addButton(performance, "DESEMPENHO INTELIGENTE: " + (smartEnabled ? "ATIVADO" : "DESATIVADO"),
                this::toggleSmartPerformance);
        addText(performance, CarlOptimization.status(getFilesDir()), 11, TEXT_MUTED);
        addText(performance, "Ajustes de resolução valem na próxima abertura. O modo inteligente monitora FPS, RAM e temperatura.", 11, TEXT_MUTED);

        LinearLayout graphics = makeCard(contentColumn, BG_CARD);
        addText(graphics, "MOTOR GRÁFICO", 10, ACCENT_GREEN);
        addText(graphics, "ATIVO: OpenGL via ANGLE. Vulkan via ANGLE e Zink/Mesa não estão integrados neste APK.", 12, TEXT_MUTED);
        addButton(graphics, "SOMBRAS DINÂMICAS: " + CarlNativeShadows.label(this),
                this::chooseNativeShadowQuality);
        addText(graphics, "Sombras nativas do Vintage Story projetam sombra no terreno, blocos e criaturas. "
                + "Comece em BAIXA no Galaxy A16. SMAA é anti-serrilhamento separado e pode ficar desligado. "
                + "A alteração é aplicada ao reiniciar o jogo.", 11, TEXT_MUTED);
        boolean shaderSafe = getSharedPreferences("carl_perf", MODE_PRIVATE)
                .getBoolean("shader_safe_mode", false);
        addButton(graphics, "COMPATIBILIDADE SOMBRAS / SSAO: " + (shaderSafe ? "ATIVADA" : "DESATIVADA"), () -> {
            boolean next = !getSharedPreferences("carl_perf", MODE_PRIVATE)
                    .getBoolean("shader_safe_mode", false);
            getSharedPreferences("carl_perf", MODE_PRIVATE).edit()
                    .putBoolean("shader_safe_mode", next).apply();
            message(next
                    ? "Perfil alternativo armado. No próximo jogo, sombra dinâmica e SSAO serão desativados; os valores originais ficam em backup."
                    : "Perfil alternativo desligado. Os valores originais de sombras/SSAO serão restaurados na próxima inicialização.");
            showPage(PAGE_SETTINGS);
        });
        addText(graphics, "Este perfil só reduz sombras e SSAO. Ele não corrige os shaders de água/nuvens. O padrão mantém as configurações originais do Vintage Story.", 11, TEXT_MUTED);
        addButton(graphics, "SOBRE OS MOTORES GRÁFICOS", this::showGraphicsInfo);

        LinearLayout runtime = makeCard(contentColumn, BG_CARD);
        addText(runtime, "VERSÃO DO JOGO / RUNTIME .NET", 10, ACCENT_GREEN);
        runtimeSettingsInfo = addText(runtime, "Verificando a versão do jogo e o runtime .NET...", 11, Color.WHITE);
        addButton(runtime, "VERIFICAR INSTALAÇÃO E RUNTIME", this::refreshRuntimeSettingsInfo);
        Button prepare = addButton(runtime, "BAIXAR / PREPARAR .NET COMPATÍVEL", this::prepareRuntimeFromSettings);
        Button importRuntime = addButton(runtime, "IMPORTAR RUNTIME BIONIC LOCAL (.tar.gz)", this::chooseLocalRuntimePackage);
        boolean runtimeBusy = runtimePreparing || runtimeImporting;
        prepare.setEnabled(!runtimeBusy);
        importRuntime.setEnabled(!runtimeBusy);
        addText(runtime, "O CARLBOOTSTRAP escolhe a linha .NET pelo runtimeconfig.json. Pacotes Linux ARM64/glibc não substituem Android/Bionic.", 11, TEXT_MUTED);

        LinearLayout input = makeCard(contentColumn, BG_CARD);
        addText(input, "TECLADO, MOUSE E CONTROLE", 10, ACCENT_GREEN);
        addText(input, "Teclado e mouse USB/Bluetooth são encaminhados ao jogo. Os controles virtuais originais continuam disponíveis; o botão OCULTAR/MOSTRAR não desativa a camada de toque.", 12, Color.WHITE);
        addButton(input, "CONFIGURAR CONTROLE FÍSICO (USB / BLUETOOTH)",
                () -> startActivity(new Intent(this, CarlControllerSettingsActivity.class)));
        addText(input, "Conecte um controle Xbox, PlayStation ou genérico por Bluetooth ou USB/OTG para mapear botões, gatilhos e analógicos.", 11, TEXT_MUTED);

        LinearLayout overlay = makeCard(contentColumn, BG_CARD);
        addText(overlay, "CONTROLES VIRTUAIS NA TELA", 10, ACCENT_GREEN);
        android.content.SharedPreferences overlayPrefs = getSharedPreferences("carl_overlay", MODE_PRIVATE);
        boolean toggleEnabled = overlayPrefs.getBoolean("toggle_enabled", true);
        int toggleWidth = overlayPrefs.getInt("toggle_width_dp", 84);
        int opacity = Math.round(overlayPrefs.getFloat("toggle_opacity", .90f) * 100);
        addButton(overlay, "BOTÃO OCULTAR/MOSTRAR: " + (toggleEnabled ? "VISÍVEL" : "DESATIVADO"), () -> {
            android.content.SharedPreferences p = getSharedPreferences("carl_overlay", MODE_PRIVATE);
            boolean next = !p.getBoolean("toggle_enabled", true);
            p.edit().putBoolean("toggle_enabled", next).putBoolean("buttons_hidden", false).apply();
            showPage(PAGE_SETTINGS);
        });
        addButton(overlay, "TAMANHO DO BOTÃO: " + toggleWidth + "dp", () -> {
            android.content.SharedPreferences p = getSharedPreferences("carl_overlay", MODE_PRIVATE);
            int old = p.getInt("toggle_width_dp", 84);
            int next = old < 64 ? 84 : old < 84 ? 112 : old < 112 ? 144 : 56;
            p.edit().putInt("toggle_width_dp", next).apply();
            showPage(PAGE_SETTINGS);
        });
        addButton(overlay, "TRANSPARÊNCIA DO BOTÃO: " + opacity + "%", () -> {
            android.content.SharedPreferences p = getSharedPreferences("carl_overlay", MODE_PRIVATE);
            float old = p.getFloat("toggle_opacity", .90f);
            float next = old > .85f ? .70f : old > .60f ? .45f : 1f;
            p.edit().putFloat("toggle_opacity", next).apply();
            showPage(PAGE_SETTINGS);
        });
        addButton(overlay, "RESTAURAR POSIÇÃO DO BOTÃO", () -> {
            getSharedPreferences("carl_overlay", MODE_PRIVATE).edit()
                    .putFloat("toggle_x_frac", .98f).putFloat("toggle_y_frac", .02f).apply();
            message("Posição restaurada. Reinicie o jogo para aplicar.");
        });
        addText(overlay, "Arraste o botão dentro do jogo para movê-lo. Desativá-lo também restaura os controles na tela.", 11, TEXT_MUTED);

        LinearLayout turbo = makeCard(contentColumn, BG_CARD);
        addText(turbo, "TURBO COM PROTEÇÃO TÉRMICA", 10, ACCENT_GREEN);
        boolean turboEnabled = CarlTurbo.enabled(this);
        addButton(turbo, "TURBO AGRESSIVO: " + (turboEnabled ? "ATIVADO" : "DESATIVADO"), () -> {
            boolean next = !CarlTurbo.enabled(this);
            CarlTurbo.setEnabled(this, next);
            message(next ? "Turbo ligado. Reinicie o jogo para aplicar." : "Turbo desligado. Reinicie o jogo para aplicar.");
            showPage(PAGE_SETTINGS);
        });
        addText(turbo, "É prioridade de CPU com monitoramento térmico/bateria. Não faz overclock e reduz o impulso quando o aparelho aquece.", 11, TEXT_MUTED);
    }

    private void applyRenderScale(float scale) {
        getSharedPreferences("carl_perf", MODE_PRIVATE).edit().putFloat("render_scale", scale).apply();
        message("Resolução " + Math.round(scale * 100) + "% — reinicie o jogo para aplicar.");
        showPage(PAGE_SETTINGS);
    }

    private void showRenderScaleDialog() {
        String[] labels = {"100% (original)", "85% (equilibrado)", "75% (econômico)"};
        float current = getSharedPreferences("carl_perf", MODE_PRIVATE).getFloat("render_scale", 1.0f);
        int selected = current < .80f ? 2 : current < .92f ? 1 : 0;
        float[] values = {1.0f, .85f, .75f};
        new AlertDialog.Builder(this).setTitle("Resolução interna")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    dialog.dismiss();
                    applyRenderScale(values[which]);
                }).setNegativeButton("Cancelar", null).show();
    }

    private void toggleSmartPerformance() {
        boolean next = !CarlOptimization.enabled(getFilesDir());
        try {
            CarlOptimization.setEnabled(getFilesDir(), next);
            message(next ? "Desempenho inteligente ativado." : "Desempenho inteligente desativado.");
            showPage(PAGE_SETTINGS);
        } catch (IOException e) { message("Não foi possível salvar a opção: " + e.getMessage()); }
    }

    private void showGraphicsInfo() {
        new AlertDialog.Builder(this).setTitle("Motores gráficos")
                .setMessage("OpenGL via ANGLE é o único backend integrado nesta compilação. Vulkan via ANGLE e Zink/Mesa exigem bibliotecas ARM64 e adaptação EGL/GLFW próprias; escolher um deles não faria o jogo trocar de motor.")
                .setPositiveButton("OK", null).show();
    }

    private void chooseNativeShadowQuality() {
        String[] options = {"Desativadas (0)", "Baixa (1)", "Média (2)", "Alta (3)", "Muito alta (4)"};
        int current = CarlNativeShadows.quality(this);
        new AlertDialog.Builder(this)
                .setTitle("Sombras dinâmicas do Vintage Story")
                .setSingleChoiceItems(options, current, (dialog, which) -> {
                    dialog.dismiss();
                    try {
                        CarlNativeShadows.setQuality(this, which);
                        message("Sombras " + CarlNativeShadows.label(which)
                                + ". Feche e abra o Vintage Story para aplicar.");
                        showPage(PAGE_SETTINGS);
                    } catch (Exception exception) {
                        message("Não foi possível salvar a qualidade das sombras: "
                                + exception.getMessage());
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void refreshRuntimeSettingsInfo() {
        if (runtimeSettingsInfo == null) return;
        File gameDir = CarlInstances.gameDir(this);
        try {
            CarlRuntimeSupport.Requirement requirement = CarlRuntimeSupport.readRequirement(gameDir);
            File runtime = CarlRuntimeSupport.runtime(getFilesDir(), requirement.major);
            String installed = CarlRuntimeSupport.installedVersion(runtime, requirement);
            runtimeSettingsInfo.setText("Instância: "
                    + CarlInstances.name(getFilesDir(), CarlInstances.active(getFilesDir()))
                    + "\nJogo exige .NET " + requirement.version
                    + "\nLinha: .NET " + requirement.channel()
                    + "\nRuntime instalado: " + (installed == null ? "ausente / incompatível" : installed)
                    + "\nO launcher também verifica e prepara o runtime antes de abrir o jogo.");
        } catch (IOException e) {
            runtimeSettingsInfo.setText("Jogo/runtime não identificado.\n" + e.getMessage()
                    + "\nImporte primeiro uma versão do Vintage Story na instância ativa.");
        }
    }

    private void prepareRuntimeFromSettings() {
        if (runtimePreparing || runtimeImporting) return;
        final File gameDir = CarlInstances.gameDir(this);
        final CarlRuntimeSupport.Requirement requirement;
        try { requirement = CarlRuntimeSupport.readRequirement(gameDir); }
        catch (IOException e) { message(e.getMessage()); return; }
        runtimePreparing = true;
        ProgressDialog dialog = ProgressDialog.show(this, "CARLBOOTSTRAP",
                "Verificando / preparando .NET " + requirement.channel() + " ARM64/Bionic...", true, false);
        new Thread(() -> {
            String result = null, error = null;
            try { result = CarlRuntimeInstaller.ensureRuntime(getFilesDir(), gameDir); }
            catch (Exception e) { error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }
            final String installed = result, failure = error;
            runOnUiThread(() -> {
                dialog.dismiss(); runtimePreparing = false; refreshRuntimeSettingsInfo();
                new AlertDialog.Builder(this).setTitle("CARLBOOTSTRAP")
                        .setMessage(failure == null ? "Runtime .NET " + installed + " validado e pronto."
                                : "Não foi possível preparar o runtime: " + failure)
                        .setPositiveButton("OK", null).show();
            });
        }, "CarlRuntimeSettings").start();
    }

    private void chooseLocalRuntimePackage() {
        if (runtimePreparing || runtimeImporting) return;
        try { CarlRuntimeSupport.readRequirement(CarlInstances.gameDir(this)); }
        catch (IOException e) { message(e.getMessage()); return; }
        new AlertDialog.Builder(this).setTitle("Importar runtime Bionic local")
                .setMessage("Escolha somente um .tar.gz compilado para Android/Bionic ARM64 e para a linha .NET exigida pelo jogo. Não use Linux ARM64/glibc.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("ESCOLHER ARQUIVO", (dialog, which) -> {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivityForResult(intent, REQUEST_RUNTIME);
                }).show();
    }

    private void importLocalRuntime(Uri uri) {
        final File gameDir = CarlInstances.gameDir(this);
        runtimeImporting = true;
        ProgressDialog dialog = ProgressDialog.show(this, "CARLBOOTSTRAP",
                "Validando e importando runtime Bionic...", true, false);
        new Thread(() -> {
            String version = null, failure = null;
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                version = CarlRuntimeInstaller.importLocalRuntime(getFilesDir(), gameDir, stream);
            } catch (Exception e) {
                failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final String imported = version, error = failure;
            runOnUiThread(() -> {
                dialog.dismiss(); runtimeImporting = false; refreshRuntimeSettingsInfo();
                new AlertDialog.Builder(this).setTitle("CARLBOOTSTRAP")
                        .setMessage(error == null ? "Runtime .NET " + imported + " importado e validado."
                                : "Falha ao importar runtime: " + error)
                        .setPositiveButton("OK", null).show();
            });
        }, "CarlLocalRuntimeImport").start();
    }

    private String gameVersionSummary(File gameDir) {
        if (!new File(gameDir, "Vintagestory.dll").isFile()) return "Jogo não instalado";
        try {
            CarlRuntimeSupport.Requirement requirement = CarlRuntimeSupport.readRequirement(gameDir);
            File runtime = CarlRuntimeSupport.runtime(getFilesDir(), requirement.major);
            String installed = CarlRuntimeSupport.installedVersion(runtime, requirement);
            return "Vintage Story • .NET " + requirement.version + " • "
                    + (installed == null ? "runtime pendente" : "runtime " + installed);
        } catch (IOException e) {
            return "Jogo detectado • runtime ainda não identificado";
        }
    }

    private void addQuickAction(LinearLayout parent, String title, String sub,
                                String icon, Runnable action) {
        LinearLayout card = makeCard(parent, BG_CARD_ALT);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        TextView glyph = new TextView(this);
        glyph.setText(icon);
        glyph.setTextSize(25);
        glyph.setTextColor(ACCENT_GREEN);
        glyph.setGravity(Gravity.CENTER);
        card.addView(glyph, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(10), 0, 0, 0);
        TextView heading = addText(labels, title, 12, Color.WHITE);
        heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        addText(labels, sub, 11, TEXT_MUTED);
        card.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        card.setOnClickListener(v -> action.run());
    }

    private void updateNavigationSelection() {
        for (int i = 0; i < navigationItems.length; i++) {
            TextView item = navigationItems[i];
            if (item == null) continue;
            boolean active = i == currentPage;
            item.setTextColor(active ? 0xffe3efc9 : TEXT_MUTED);
            item.setBackground(makeBackground(
                    active ? new int[]{0x99617d43, 0x77334429}
                            : new int[]{0x0010170f, 0x0010170f},
                    GradientDrawable.Orientation.TOP_BOTTOM, 0,
                    active ? 0x887f9b5a : Color.TRANSPARENT));
        }
    }

    private GradientDrawable makeBackground(int[] colors,
            GradientDrawable.Orientation orientation, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable(orientation, colors);
        drawable.setCornerRadius(radius);
        if (stroke != Color.TRANSPARENT) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private LinearLayout makeCard(LinearLayout parent, int color) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(13), dp(14), dp(13));
        card.setBackground(makeBackground(new int[]{color, 0x66101810},
                GradientDrawable.Orientation.TOP_BOTTOM, 0, 0x557f9565));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        parent.addView(card, params);
        return card;
    }

    private TextView addText(LinearLayout col, String value, int sp, int color) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextColor(color);
        tv.setTextSize(sp);
        tv.setPadding(0, dp(4), 0, dp(6));
        tv.setIncludeFontPadding(true);
        col.addView(tv);
        return tv;
    }

    private Button addButton(LinearLayout col, String label, Runnable fn) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(0xffe5eadf);
        button.setTextSize(12);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setPadding(dp(13), dp(8), dp(13), dp(8));
        button.setBackground(makeBackground(new int[]{0x9946573b, 0x88303d2a},
                GradientDrawable.Orientation.TOP_BOTTOM, 0, 0x667b925f));
        button.setOnClickListener(v -> fn.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(7);
        col.addView(button, params);
        return button;
    }

    private Button addPrimaryButton(LinearLayout col, String label, Runnable fn) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setTextSize(13);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        button.setAllCaps(false);
        button.setMinHeight(dp(49));
        button.setPadding(dp(14), dp(8), dp(14), dp(8));
        button.setBackground(makeBackground(new int[]{0xe0c28a48, 0xd0a9703d},
                GradientDrawable.Orientation.TOP_BOTTOM, 0, 0x99e1ad69));
        button.setOnClickListener(v -> fn.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        params.bottomMargin = dp(4);
        col.addView(button, params);
        return button;
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        hideSystemBars();
        CarlUpdateManager.resumePendingInstall(this);
        if (profileAvatarView != null) profileAvatarView.onResume();
        if (profileModelView != null) profileModelView.onResume();
        CarlTransferState.addListener(transferListener);
        refreshInstanceLabel();
        if (currentPage == PAGE_SETTINGS && runtimeSettingsInfo != null) refreshRuntimeSettingsInfo();
        // If the game returned without killing the launcher process, collect its
        // final logs here as well. The onCreate collection handles a full process restart.
        if (CarlDiagnostics.collectPrevious(this)) showDebugReportDialog();
        CarlGitHubLogUploader.autoUploadIfPending(this);
        CarlDiagnostics.restoreOpenGlDebug(this);
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        if (profileAvatarView != null) profileAvatarView.onPause();
        if (profileModelView != null) profileModelView.onPause();
        CarlTransferState.removeListener(transferListener);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void hideSystemBars() {
        // Allow landscape short-edge display cutouts instead of reserving a black rail.
        if (Build.VERSION.SDK_INT >= 28) {
            android.view.WindowManager.LayoutParams params = getWindow().getAttributes();
            params.layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(params);
        }
        if (Build.VERSION.SDK_INT >= 30) {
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

    private final CarlTransferState.Listener transferListener = snapshot ->
            runOnUiThread(() -> applyTransferSnapshot(snapshot));

    private void applyTransferSnapshot(CarlTransferState.Snapshot snapshot) {
        if (operationStatusCard == null || status == null || transferProgress == null) return;
        if (snapshot.active) {
            status.setText(snapshot.message);
            cancelButton.setVisibility(View.GONE);
            transferProgress.setVisibility(View.VISIBLE);
            transferProgress.setIndeterminate(snapshot.indeterminate);
            if (!snapshot.indeterminate) transferProgress.setProgress(snapshot.progress);
            operationStatusCard.setVisibility(View.VISIBLE);
        } else if (!busy) {
            transferProgress.setIndeterminate(false);
            transferProgress.setProgress(0);
            transferProgress.setVisibility(View.GONE);
            operationStatusCard.setVisibility(View.GONE);
        }
    }

    private void refreshInstanceLabel() {
        currentProfile = CarlPlayerProfile.load(this);
        if (profileNameView != null) profileNameView.setText(currentProfile.name);
        updateProfileAvatar(currentProfile);
        if (profileSubtitleView != null) {
            String world = currentProfile.worldName;
            profileSubtitleView.setText("PERFIL  •  " + world);
            profileSubtitleView.setMaxLines(1);
            profileSubtitleView.setEllipsize(TextUtils.TruncateAt.END);
        }
    }

    private File profilePhotoFile() {
        return new File(new File(getFilesDir(), "profile"), "player-photo.img");
    }

    private void updateProfileAvatar(CarlPlayerProfile.Profile profile) {
        if (profileAvatarFrame == null || profile == null) return;
        File photoFile = profilePhotoFile();
        String photoVersion = photoFile.isFile()
                ? photoFile.lastModified() + ":" + photoFile.length() : "none";
        String key = CarlInstances.active(getFilesDir()) + "|" + profile.worldFileName
                + "|" + profile.skinParts.toString() + "|" + profile.equippedItems.toString()
                + "|photo:" + photoVersion;
        if (key.equals(profileAvatarKey)
                && ((photoFile.isFile() && profileAvatarPhotoView != null)
                || (!photoFile.isFile() && profileAvatarView != null))) return;

        if (profileAvatarView != null) {
            profileAvatarView.onPause();
            profileAvatarView = null;
        }
        profileAvatarPhotoView = null;
        profileAvatarFrame.removeAllViews();
        profileAvatarKey = key;

        if (photoFile.isFile()) {
            Bitmap photo = loadProfilePhoto(photoFile, 1200);
            if (photo != null) {
                profileAvatarPhotoView = new ImageView(this);
                profileAvatarPhotoView.setScaleType(ImageView.ScaleType.CENTER_CROP);
                profileAvatarPhotoView.setImageBitmap(photo);
                profileAvatarPhotoView.setContentDescription("Foto personalizada da galeria");
                profileAvatarFrame.addView(profileAvatarPhotoView,
                        new FrameLayout.LayoutParams(-1, -1));
                return;
            }
        }

        File game = CarlInstances.gameDir(this);
        if (!new File(game, "Vintagestory.dll").isFile()
                || !new File(game, "assets").isDirectory()) return;

        // Without a custom gallery photo, keep the original 3D character preview.
        profileAvatarView = new CarlPlayerModelView(this, profile, null, false, true);
        profileAvatarView.setClickable(false);
        profileAvatarView.setFocusable(false);
        profileAvatarView.setContentDescription("Prévia 3D do personagem");
        profileAvatarFrame.addView(profileAvatarView,
                new FrameLayout.LayoutParams(-1, -1));
        if (activityResumed) profileAvatarView.onResume();
    }

    private void showPlayerProfile() {
        if (currentProfile == null) refreshInstanceLabel();
        CarlPlayerProfile.Profile profile = currentProfile;
        if (profile == null) return;

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout identity = new LinearLayout(this);
        identity.setOrientation(LinearLayout.HORIZONTAL);
        identity.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout modelFrame = new FrameLayout(this);
        modelFrame.setBackground(makeBackground(new int[]{0xff121b14, 0xff1d2a1e},
                GradientDrawable.Orientation.TOP_BOTTOM, dp(4), 0x557f9565));
        modelFrame.setClipToOutline(true);
        File selectedPhoto = profilePhotoFile();
        Bitmap selectedPhotoBitmap = selectedPhoto.isFile()
                ? loadProfilePhoto(selectedPhoto, 1600) : null;
        if (selectedPhotoBitmap != null) {
            ImageView photoView = new ImageView(this);
            photoView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            photoView.setImageBitmap(selectedPhotoBitmap);
            photoView.setContentDescription("Foto personalizada escolhida na galeria");
            modelFrame.addView(photoView, new FrameLayout.LayoutParams(-1, -1));
            profileModelView = null;
        } else {
            profileModelView = new CarlPlayerModelView(this, profile, status -> {
                // The model status is shown in the text area to the right of the viewport.
                if (profileModelStatus != null) profileModelStatus.setText(status);
            });
            modelFrame.addView(profileModelView, new FrameLayout.LayoutParams(-1, -1));
        }
        LinearLayout.LayoutParams modelParams =
                new LinearLayout.LayoutParams(dp(168), dp(222));
        modelParams.rightMargin = dp(14);
        identity.addView(modelFrame, modelParams);

        LinearLayout identityText = new LinearLayout(this);
        identityText.setOrientation(LinearLayout.VERTICAL);
        identityText.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = addText(identityText, profile.name, 20, Color.WHITE);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        addText(identityText, "VINTAGE STORY • SERAPH", 10, ACCENT_GREEN);
        addText(identityText, "Mundo: " + profile.worldName, 12, Color.WHITE);
        addText(identityText, profile.skinSource, 10, TEXT_MUTED);
        profileModelStatus = addText(identityText, selectedPhotoBitmap != null
                ? "Foto personalizada da galeria" : "Carregando modelo 3D original...", 10, TEXT_MUTED);
        identity.addView(identityText, new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(identity);

        Button photoButton = addButton(content,
                selectedPhotoBitmap != null ? "TROCAR FOTO DA GALERIA" : "ESCOLHER UMA FOTO DA GALERIA",
                this::chooseProfilePhoto);
        photoButton.setTextSize(11);
        if (selectedPhotoBitmap != null) {
            Button useModelButton = addButton(content, "REMOVER FOTO E VOLTAR AO MODELO 3D",
                    this::clearProfilePhoto);
            useModelButton.setTextSize(11);
        }

        Button worldButton = addButton(content, "ESCOLHER APARÊNCIA DE OUTRO MUNDO", () -> {
            AlertDialog current = profileDialog;
            if (current != null) current.dismiss();
            chooseProfileWorld();
        });
        worldButton.setTextSize(11);

        TextView appearanceTitle = addText(content, "PEÇAS DA APARÊNCIA DESTE MUNDO", 10, ACCENT_GREEN);
        appearanceTitle.setPadding(0, dp(11), 0, dp(4));
        if (profile.skinParts.isEmpty()) {
            addText(content, "Nenhum skinConfig foi encontrado no save. O modelo usa apenas os assets base.", 11, TEXT_MUTED);
        } else {
            for (java.util.Map.Entry<String, String> entry : profile.skinParts.entrySet()) {
                LinearLayout line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setGravity(Gravity.CENTER_VERTICAL);
                line.setPadding(dp(2), dp(3), dp(2), dp(3));
                TextView part = addText(line, CarlPlayerProfile.displayName(entry.getKey()), 11, TEXT_MUTED);
                line.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
                TextView value = addText(line, entry.getValue(), 11, Color.WHITE);
                value.setGravity(Gravity.RIGHT);
                content.addView(line);
            }
        }

        TextView equipmentTitle = addText(content, "ROUPAS E ARMADURAS DESTE MUNDO", 10, ACCENT_GREEN);
        equipmentTitle.setPadding(0, dp(11), 0, dp(4));
        if (profile.equippedItems == null || profile.equippedItems.isEmpty()) {
            addText(content, "Nenhuma peça equipada foi encontrada neste save.", 11, TEXT_MUTED);
        } else {
            for (CarlPlayerProfile.EquippedItem worn : profile.equippedItems) {
                LinearLayout line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setGravity(Gravity.CENTER_VERTICAL);
                line.setPadding(dp(2), dp(3), dp(2), dp(3));
                addText(line, worn.slotName, 11, TEXT_MUTED);
                line.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
                String label = worn.code == null || worn.code.isEmpty()
                        ? "Item #" + worn.itemId : worn.code;
                int domain = label.indexOf(':');
                if (domain >= 0) label = label.substring(domain + 1);
                label = label.replace('_', ' ').replace('-', ' ');
                if (worn.armor) label += " • Armadura";
                TextView item = addText(line, label, 11, Color.WHITE);
                item.setGravity(Gravity.RIGHT);
                content.addView(line);
            }
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        profileDialog = new AlertDialog.Builder(this)
                .setTitle("PERFIL DO JOGADOR")
                .setView(scroll)
                .setPositiveButton("FECHAR", null)
                .create();
        profileDialog.setOnDismissListener(dialog -> {
            if (profileModelView != null) {
                profileModelView.onPause();
                profileModelView = null;
            }
            profileModelStatus = null;
            profileDialog = null;
        });
        profileDialog.show();
    }

    private void chooseProfilePhoto() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_PROFILE_PHOTO);
        } catch (ActivityNotFoundException e) {
            message("A galeria/seletor de imagens não está disponível.");
        }
    }

    private void clearProfilePhoto() {
        File photo = profilePhotoFile();
        if (photo.exists() && !photo.delete()) {
            message("Não foi possível remover a foto personalizada.");
            return;
        }
        refreshProfileAfterPhotoChange();
        message("Foto removida. O modelo 3D voltou a ser usado.");
    }

    private void refreshProfileAfterPhotoChange() {
        if (profileDialog != null) profileDialog.dismiss();
        profileAvatarKey = "";
        refreshInstanceLabel();
        showPlayerProfile();
    }

    private void saveProfilePhoto(Uri source) throws IOException {
        if (source == null) throw new IOException("Nenhuma foto foi selecionada.");
        File destination = profilePhotoFile();
        File folder = destination.getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("Não foi possível criar a pasta privada da foto.");
        }
        File temporary = new File(folder, "player-photo.tmp");
        try {
            long copied = 0;
            try (InputStream input = getContentResolver().openInputStream(source);
                 FileOutputStream output = new FileOutputStream(temporary, false)) {
                if (input == null) throw new IOException("Não foi possível abrir a imagem da galeria.");
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    copied += count;
                    if (copied > MAX_PROFILE_PHOTO_BYTES) {
                        throw new IOException("A foto excede o limite de 32 MiB.");
                    }
                    output.write(buffer, 0, count);
                }
                output.flush();
                output.getFD().sync();
            }

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(temporary.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                    || bounds.outWidth > 16000 || bounds.outHeight > 16000
                    || (long) bounds.outWidth * bounds.outHeight > 100_000_000L) {
                throw new IOException("O arquivo selecionado não é uma imagem válida ou tem dimensões excessivas.");
            }
            Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (temporary.exists()) temporary.delete();
        }
    }

    private Bitmap loadProfilePhoto(File file, int maxDimension) {
        if (file == null || !file.isFile() || file.length() <= 0) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (bounds.outWidth / options.inSampleSize > maxDimension
                || bounds.outHeight / options.inSampleSize > maxDimension) {
            options.inSampleSize *= 2;
        }
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (bitmap == null) return null;

        try {
            ExifInterface exif = new ExifInterface(file.getAbsolutePath());
            int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
            Matrix transform = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    transform.setScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    transform.setRotate(180f);
                    break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    transform.setScale(1f, -1f);
                    break;
                case ExifInterface.ORIENTATION_TRANSPOSE:
                    transform.setRotate(90f);
                    transform.postScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_90:
                    transform.setRotate(90f);
                    break;
                case ExifInterface.ORIENTATION_TRANSVERSE:
                    transform.setRotate(270f);
                    transform.postScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    transform.setRotate(270f);
                    break;
                default:
                    return bitmap;
            }
            Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0,
                    bitmap.getWidth(), bitmap.getHeight(), transform, true);
            if (oriented != bitmap) bitmap.recycle();
            return oriented;
        } catch (Exception ignored) {
            // Some gallery formats omit EXIF; the image is still usable as decoded.
            return bitmap;
        }
    }

    private void chooseProfileWorld() {
        if (currentProfile == null) refreshInstanceLabel();
        if (currentProfile == null || currentProfile.worlds.isEmpty()) {
            message("Nenhum mundo .vcdbs foi encontrado na pasta Saves.");
            return;
        }
        String[] labels = new String[currentProfile.worlds.size()];
        for (int i = 0; i < labels.length; i++) {
            CarlPlayerProfile.WorldSave world = currentProfile.worlds.get(i);
            labels[i] = world.displayName + (world.fileName.equals(currentProfile.worldFileName)
                    ? "  •  selecionado" : "");
        }
        new AlertDialog.Builder(this).setTitle("Usar skin salva em qual mundo?")
                .setItems(labels, (dialog, which) -> {
                    CarlPlayerProfile.selectWorld(this, currentProfile.worlds.get(which).fileName);
                    refreshInstanceLabel();
                    showPlayerProfile();
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void showGitHubTokenDialog() {
        boolean connected = CarlGitHubLogUploader.isConfigured(this);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(8), dp(12), dp(4));

        TextView explanation = new TextView(this);
        explanation.setText("Crie um Fine-grained personal access token no GitHub. Resource owner: Tolezack. Em Repository access, selecione Only select repositories > CARLBOOTSTRAP. Em Repository permissions, escolha Contents: Read and write (Metadata: read é incluído automaticamente pelo GitHub). Confira se o token não expirou. O token é criptografado pelo Android Keystore; não fica gravado no código, no APK ou nos logs. Ele é usado para enviar o log de diagnóstico e consultar/baixar os pacotes privados de atualização do launcher. Se o GitHub recusar, o launcher mostra a permissão exigida.");
        explanation.setTextColor(TEXT_MUTED);
        explanation.setTextSize(12);
        panel.addView(explanation, new LinearLayout.LayoutParams(-1, -2));

        EditText tokenInput = new EditText(this);
        tokenInput.setSingleLine(true);
        tokenInput.setTextSize(13);
        tokenInput.setHint("github_pat_...");
        tokenInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tokenInput.setSelectAllOnFocus(true);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, -2);
        inputParams.topMargin = dp(10);
        panel.addView(tokenInput, inputParams);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(connected ? "TOKEN GITHUB • TROCAR CONEXÃO" : "CONECTAR AO GITHUB PRIVADO")
                .setView(panel)
                .setPositiveButton("SALVAR TOKEN", (d, which) -> {
                    try {
                        CarlGitHubLogUploader.saveToken(this, tokenInput.getText().toString());
                        message("Token criptografado no Android. Iniciando envio do último relatório.");
                        CarlGitHubLogUploader.uploadLatest(this, true,
                                (success, result) -> message(result));
                        showPage(PAGE_SETTINGS);
                    } catch (Exception error) {
                        message("Não foi possível salvar o token: " + error.getMessage());
                    }
                })
                .setNeutralButton("CRIAR TOKEN NO GITHUB", (d, which) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW,
                                Uri.parse("https://github.com/settings/personal-access-tokens/new")));
                    } catch (ActivityNotFoundException error) {
                        message("Não foi possível abrir o GitHub no navegador.");
                    }
                })
                .setNegativeButton(connected ? "REMOVER TOKEN" : "CANCELAR", (d, which) -> {
                    if (connected) {
                        try {
                            CarlGitHubLogUploader.removeToken(this);
                            message("A conexão automática com o GitHub foi removida.");
                            showPage(PAGE_SETTINGS);
                        } catch (Exception error) {
                            message("Não foi possível remover a credencial: " + error.getMessage());
                        }
                    }
                })
                .create();
        dialog.show();
    }

    private void uploadLatestLogToGitHub() {
        if (!CarlGitHubLogUploader.isConfigured(this)) {
            showGitHubTokenDialog();
            return;
        }
        ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("Enviando log para o repositório privado...");
        progress.setCancelable(false);
        progress.show();
        CarlGitHubLogUploader.uploadLatest(this, true, (success, result) -> {
            if (progress.isShowing()) progress.dismiss();
            message(result);
        });
    }

    private void chooseDebugLogFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_DEBUG_LOG);
        } catch (ActivityNotFoundException e) {
            message("Seletor de arquivos indisponível.");
        }
    }

    private void showDebugReportDialog() {
        String report = CarlDiagnostics.readLatest(this);
        if (report == null || report.trim().isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("LOG DO VINTAGE STORY")
                    .setMessage("Nenhum relatório automático foi gerado ainda. Ative o Modo Debug ou importe client-main.log / client-crash.log pelo botão Importar.")
                    .setPositiveButton("OK", null)
                    .setNeutralButton("IMPORTAR LOG", (dialog, which) -> chooseDebugLogFile())
                    .show();
            return;
        }

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(10), dp(6), dp(10), dp(6));

        String preview = report.length() > 26000
                ? report.substring(0, 26000) + "\n\n[PRÉVIA TRUNCADA. COPIAR/COMPARTILHAR envia o TXT completo.]"
                : report;
        TextView body = new TextView(this);
        body.setText(preview);
        body.setTextColor(0xffe3e8dc);
        body.setTextSize(10);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        body.setPadding(dp(10), dp(8), dp(10), dp(8));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setBackgroundColor(0xff111811);
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        content.addView(scroll, new LinearLayout.LayoutParams(-1, dp(160)));

        TextView hint = addText(content,
                "O texto completo fica disponível nos botões abaixo. A prévia acima pode ser reduzida para não travar a janela.",
                10, TEXT_MUTED);
        hint.setPadding(dp(2), dp(5), dp(2), dp(4));

        Button copy = addButton(content, "COPIAR LOG COMPLETO", () -> {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard == null) {
                message("Área de transferência indisponível.");
                return;
            }
            clipboard.setPrimaryClip(ClipData.newPlainText("Vintage Story debug log", report));
            message("Log completo copiado.");
        });
        Button share = addButton(content, "COMPARTILHAR LOG COMPLETO", () -> {
            try {
                File export = CarlDiagnostics.exportShareFile(this);
                String authority = getString(R.string.storageProviderAuthorities);
                Uri uri = DocumentsContract.buildDocumentUri(authority, export.getAbsolutePath());
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_SUBJECT, "Vintage Story - diagnóstico OpenGL");
                send.putExtra(Intent.EXTRA_TEXT, "Log completo do Vintage Story em anexo.");
                send.putExtra(Intent.EXTRA_STREAM, uri);
                send.setClipData(ClipData.newUri(getContentResolver(), "vintage-story-debug-log.txt", uri));
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(send, "Compartilhar arquivo TXT completo"));
            } catch (ActivityNotFoundException e) {
                message("Nenhum aplicativo disponível para compartilhar arquivos.");
            } catch (IOException | SecurityException e) {
                message("Não foi possível preparar o TXT para compartilhar: " + e.getMessage());
            }
        });
        copy.setAllCaps(false);
        share.setAllCaps(false);

        new AlertDialog.Builder(this)
                .setTitle("LOG / DIAGNÓSTICO • TXT")
                .setView(content)
                .setPositiveButton("FECHAR", null)
                .show();
    }

    private void chooseInstance() {
        if(busy) return;
        List<String> ids = CarlInstances.ids(getFilesDir());
        if(ids.isEmpty()) { message("Crie uma instância primeiro"); return; }
        String[] labels = new String[ids.size()];
        for(int i=0; i<ids.size(); i++) labels[i]=CarlInstances.name(getFilesDir(), ids.get(i));
        new AlertDialog.Builder(this).setTitle("Escolher instalação")
                .setItems(labels, (d, n) -> {
                    try {
                        CarlInstances.select(getFilesDir(),ids.get(n));
                        refreshInstanceLabel();
                        if (currentPage == PAGE_INSTALLS) showPage(PAGE_INSTALLS);
                        updateStatus("Instância selecionada: " + labels[n]);
                    } catch(IOException e) { message(e.getMessage()); }
                }).setNegativeButton("Cancelar",null).show();
    }
    private void newInstance() {
        if (busy) return;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(8), dp(4), dp(8), dp(2));

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Ex.: Vintage Story Rust");
        form.addView(input, new LinearLayout.LayoutParams(-1, -2));

        TextView engineTitle = addText(form, "TIPO DE MOTOR", 10, ACCENT_GREEN);
        engineTitle.setPadding(0, dp(12), 0, dp(2));
        RadioGroup engineGroup = new RadioGroup(this);
        engineGroup.setOrientation(RadioGroup.VERTICAL);

        RadioButton dotnetOption = new RadioButton(this);
        dotnetOption.setId(View.generateViewId());
        dotnetOption.setText("Padrão — motor original .NET");
        dotnetOption.setTextColor(Color.WHITE);
        engineGroup.addView(dotnetOption);

        RadioButton rustOption = new RadioButton(this);
        rustOption.setId(View.generateViewId());
        rustOption.setText("Rust experimental — analisar assets com Rust");
        rustOption.setTextColor(Color.WHITE);
        engineGroup.addView(rustOption);
        engineGroup.check(dotnetOption.getId());
        form.addView(engineGroup);

        addText(form, "Rust experimental é uma instância isolada. Nesta primeira etapa, "
                + "o analisador nativo identifica formatos, tamanhos e possíveis gargalos; "
                + "não substitui automaticamente o motor .NET nem modifica os assets.",
                11, TEXT_MUTED);

        new AlertDialog.Builder(this).setTitle("Nova instância")
                .setMessage("A instalação atual será preservada. Escolha o nome e o tipo de motor.")
                .setView(form).setNegativeButton("Cancelar", null)
                .setPositiveButton("CRIAR", (d, n) -> {
                    try {
                        String engine = engineGroup.getCheckedRadioButtonId() == rustOption.getId()
                                ? CarlInstances.ENGINE_RUST : CarlInstances.ENGINE_DOTNET;
                        CarlInstances.create(getFilesDir(), input.getText().toString(), engine);
                        refreshInstanceLabel();
                        startActivity(new Intent(this, AssetsCheckActivity.class));
                    } catch (IOException e) {
                        message(e.getMessage());
                    }
                }).show();
    }

    private void analyzeRustAssets() {
        if (busy) return;
        File game = CarlInstances.gameDir(this);
        if (!game.isDirectory() || !new File(game, "assets").isDirectory()) {
            message("Importe primeiro os arquivos do Vintage Story nesta instância Rust.");
            return;
        }
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle("Analisador Rust");
        progress.setMessage("Examinando arquivos e classificando os assets...");
        progress.setIndeterminate(true);
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            String report;
            try {
                report = CarlRustAnalyzer.analyze(game);
            } catch (Exception e) {
                report = "Falha ao analisar assets: " + e.getMessage();
            }
            final String result = report;
            runOnUiThread(() -> {
                if (progress.isShowing()) progress.dismiss();
                if (isFinishing()) return;
                new AlertDialog.Builder(this).setTitle("Diagnóstico Rust • assets")
                        .setMessage(result).setPositiveButton("FECHAR", null).show();
            });
        }, "CarlRustAssetAnalysis").start();
    }
    private void deleteInstance() {
        if (busy) return;
        List<String> ids = new ArrayList<>();
        for (String id: CarlInstances.ids(getFilesDir()))
            if(!id.equals("default") && !id.equals(CarlInstances.active(getFilesDir()))) ids.add(id);
        if(ids.isEmpty()){ message("Não há outras instâncias para apagar");return; }
        String[] labels=new String[ids.size()];
        for(int i=0;i<ids.size();i++) labels[i]=CarlInstances.name(getFilesDir(),ids.get(i));
        new AlertDialog.Builder(this).setTitle("Excluir instância")
                .setItems(labels,(dialog,which)->{
                    String id=ids.get(which);
                    new AlertDialog.Builder(this)
                            .setTitle("Apagar '"+labels[which]+"'?")
                            .setMessage("Isso apaga os arquivos e os saves SOMENTE dessa instância. Não é reversível.")
                            .setNegativeButton("Cancelar",null)
                            .setPositiveButton("Apagar",(dd,ww)->{
                                // Potentially thousands of files: do not block the UI thread.
                                new Thread(()->{
                                    String err=null;
                                    try{CarlInstances.remove(getFilesDir(),id);}catch(IOException e){err=e.getMessage();}
                                    final String result=err==null?"Instância apagada":err;
                                    runOnUiThread(()->{message(result);refreshInstanceLabel();});
                                },"CarlDeleteInstance").start();
                            }).show();
                }).setNegativeButton("Cancelar",null).show();
    }

    private void chooseFolder() {
        if (busy) return;
        new AlertDialog.Builder(this)
                .setTitle("Importar pasta modificada")
                .setMessage("Isso copiará arquivos para a instalação privada vs/, sobrescrevendo "
                        + "arquivos de mesmo nome. Os outros ficam intactos. "
                        + "Feche o jogo antes. Continue?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Selecionar pasta", (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { startActivityForResult(i, REQUEST_FOLDER); }
                    catch (ActivityNotFoundException e) { message("Seletor de pastas indisponível"); }
                }).show();
    }

    private void chooseFileDestination() {
        if (busy) return;
        final String[] destinations = {"Raiz de vintagestory", "assets", "Lib", "Mods"};
        final String[] paths = {"", "assets", "Lib", "Mods"};
        new AlertDialog.Builder(this)
                .setTitle("Onde colocar os arquivos?")
                .setSingleChoiceItems(destinations, 0, (dialog, which) -> {
                    fileSubfolder = paths[which];
                    dialog.dismiss();
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.setType("*/*");
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { startActivityForResult(i, REQUEST_FILES); }
                    catch (ActivityNotFoundException e) { message("Seletor de arquivos indisponível"); }
                })
                .setNegativeButton("Cancelar", null).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_PROFILE_PHOTO) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    saveProfilePhoto(data.getData());
                    refreshProfileAfterPhotoChange();
                    message("Foto escolhida e salva no CARLBOOTSTRAP.");
                } catch (IOException e) {
                    message("Não foi possível usar essa foto: " + e.getMessage());
                }
            }
            return;
        }
        if (requestCode == REQUEST_DEBUG_LOG) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    CarlDiagnostics.importLog(this, data.getData());
                    message("Log importado. Agora pode copiar ou compartilhar o conteúdo completo.");
                    showDebugReportDialog();
                } catch (IOException e) {
                    message("Não foi possível importar o log: " + e.getMessage());
                }
            }
            return;
        }
        if (requestCode == REQUEST_RUNTIME) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null
                    && !runtimePreparing && !runtimeImporting) importLocalRuntime(data.getData());
            return;
        }
        if (resultCode != RESULT_OK || data == null || busy) return;
        if (requestCode == REQUEST_FOLDER && data.getData() != null) {
            Uri root = data.getData();
            startCopy(() -> {
                if (Build.VERSION.SDK_INT < 26) throw new IOException("Android 8+ necessário");
                String rootId = DocumentsContract.getTreeDocumentId(root);
                Uri rootDoc = DocumentsContract.buildDocumentUriUsingTree(root, rootId);
                String name = queryColumn(rootDoc, DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                File destination = locateTarget(root, rootId, name);
                if (destination == null) throw new IOException(
                        "Escolha a pasta vintagestory, assets, Lib, Mods ou vs; pasta inválida: " + name);
                copyTree(root, rootId, destination, 0);
                markGameIfComplete();
            });
        } else if (requestCode == REQUEST_FILES) {
            List<Uri> sources = new ArrayList<>();
            ClipData clips = data.getClipData();
            if (clips != null) {
                for (int n = 0; n < clips.getItemCount(); n++) sources.add(clips.getItemAt(n).getUri());
            } else if (data.getData() != null) {
                sources.add(data.getData());
            }
            startCopy(() -> {
                if (Build.VERSION.SDK_INT < 26) throw new IOException("Android 8+ necessário");
                File dest = new File(CarlInstances.gameDir(this), fileSubfolder);
                for (Uri uri : sources) {
                    String name = queryColumn(uri, OpenableColumns.DISPLAY_NAME);
                    copyOne(uri, dest, name);
                }
                markGameIfComplete();
            });
        }
    }

    private File locateTarget(Uri root, String id, String name) throws IOException {
        if (name == null) throw new IOException("Pasta sem nome");
        File files = getFilesDir();
        File vs = CarlInstances.vsRoot(files);
        File game = new File(vs, "vintagestory");
        if (name.equalsIgnoreCase("vs")) return vs;
        if (name.equalsIgnoreCase("vintagestory")) return game;
        if (name.equalsIgnoreCase("assets")) return new File(game, "assets");
        if (name.equalsIgnoreCase("Lib")) return new File(game, "Lib");
        if (name.equalsIgnoreCase("Mods")) return new File(game, "Mods");
        if (hasChild(root, id, "vs", true)) return CarlInstances.vsRoot(files).getParentFile();
        if (hasChild(root, id, "Vintagestory.dll", false)
                || hasChild(root, id, "assets", true)) return game;
        return null;
    }

    private boolean hasChild(Uri tree, String id, String childName, boolean directory) throws IOException {
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        try (Cursor c = getContentResolver().query(uri, PROJECTION, null, null, null)) {
            if (c == null) throw new IOException("Não foi possível listar pasta selecionada");
            while (c.moveToNext()) {
                String n = c.getString(1);
                boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2));
                if (childName.equalsIgnoreCase(n) && directory == isDir) return true;
            }
        }
        return false;
    }

    private void copyTree(Uri tree, String id, File dest, int depth) throws IOException {
        if (cancelled) throw new IOException("Cópia cancelada; arquivos anteriores foram mantidos");
        if (depth > 32) throw new IOException("Limite de profundidade excedido");
        if (!dest.isDirectory() && !dest.mkdirs()) throw new IOException("Não foi possível criar: " + dest);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        try (Cursor c = getContentResolver().query(children, PROJECTION, null, null, null)) {
            if (c == null) throw new IOException("Não foi possível listar: " + id);
            while (c.moveToNext()) {
                if (cancelled) throw new IOException("Cópia cancelada (parcial)");
                String childId = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                validateName(name);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    copyTree(tree, childId, new File(dest, name), depth + 1);
                } else {
                    Uri file = DocumentsContract.buildDocumentUriUsingTree(tree, childId);
                    copyOne(file, dest, name);
                }
            }
        }
    }

    private void validateName(String n) throws IOException {
        if (n == null || n.isEmpty() || n.equals(".") || n.equals("..")
                || n.indexOf('/') >= 0 || n.indexOf('\\') >= 0 || n.indexOf('\u0000') >= 0)
            throw new IOException("Nome de arquivo inseguro: " + n);
    }

    private void copyOne(Uri src, File destDir, String name) throws IOException {
        validateName(name);
        if (++filesCopied > MAX_FILES) throw new IOException("Limite de arquivos excedido");
        if (!destDir.isDirectory() && !destDir.mkdirs()) throw new IOException("Não foi possível criar: " + destDir);
        File dest = new File(destDir, name);
        String dirCanonical = destDir.getCanonicalPath() + File.separator;
        if (!dest.getCanonicalPath().startsWith(dirCanonical)) throw new IOException("Caminho fora da pasta de destino");
        File temp = File.createTempFile(".carl-copy-", ".part", destDir);
        try {
            try (InputStream in = getContentResolver().openInputStream(src);
                 FileOutputStream out = new FileOutputStream(temp)) {
                if (in == null) throw new IOException("Arquivo de origem indisponível: " + name);
                byte[] buffer = new byte[128 * 1024];
                int count;
                long nextUpdate = bytesCopied + 2 * 1024 * 1024;
                while ((count = in.read(buffer)) != -1) {
                    if (cancelled) throw new IOException("Cópia cancelada (parcial)");
                    bytesCopied += count;
                    if (bytesCopied > MAX_TOTAL_BYTES) throw new IOException("Limite de 6 GiB excedido");
                    out.write(buffer, 0, count);
                    if (bytesCopied > nextUpdate) {
                        updateStatus("Copiando: " + name + "\n" + filesCopied + " arquivos • "
                                + (bytesCopied / 1048576) + " MiB");
                        nextUpdate = bytesCopied + 2 * 1024 * 1024;
                    }
                }
                out.getFD().sync();
            }
            Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (temp.exists()) temp.delete();
        }
    }

    private void markGameIfComplete() throws IOException {
        File game = CarlInstances.gameDir(this);
        if (new File(game, "Vintagestory.dll").isFile() && new File(game, "assets").isDirectory()) {
            File vs = CarlInstances.vsRoot(this);
            IOUtil.markComponentInstalled(vs);
        }
    }

    private void startCopy(CopyTask task) {
        busy = true;
        cancelled = false;
        bytesCopied = 0;
        filesCopied = 0;
        cancelButton.setVisibility(View.VISIBLE);
        updateStatus("Preparando cópia...\nNão feche o aplicativo.");
        new Thread(() -> {
            String message;
            try {
                task.run();
                message = "Concluído: " + filesCopied + " arquivos e " + (bytesCopied / 1048576)
                        + " MiB copiados para vs/. Agora pode tocar em Jogar.";
            } catch (Exception e) {
                message = "Importação interrompida: " + e.getMessage()
                        + "\nArquivos já substituídos permanecem alterados; os demais foram preservados.";
            }
            String result = message;
            runOnUiThread(() -> {
                busy = false;
                cancelButton.setVisibility(View.GONE);
                status.setText(result);
                new AlertDialog.Builder(this).setTitle("CARLBOOTSTRAP")
                        .setMessage(result).setPositiveButton("OK", null).show();
            });
        }, "CarlImport").start();
    }

    private void updateStatus(String line) {
        runOnUiThread(() -> {
            if (operationStatusCard != null) operationStatusCard.setVisibility(View.VISIBLE);
            if (transferProgress != null) transferProgress.setVisibility(View.GONE);
            if (status != null) status.setText(line == null ? "" : line);
        });
    }
    private void message(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private String queryColumn(Uri uri, String column) throws IOException {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{column}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("Nome indisponível no seletor");
            return cursor.getString(0);
        }
    }

    private void openInternalFolder(File folder) {
        if (!folder.isDirectory()) {
            message("Essa pasta ainda não existe. Importe o jogo antes.");
            return;
        }
        String authority = getString(R.string.storageProviderAuthorities);
        Uri uri = DocumentsContract.buildDocumentUri(authority, folder.getAbsolutePath());
        Intent view = new Intent(Intent.ACTION_VIEW);
        view.setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR);
        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try { startActivity(view); }
        catch (ActivityNotFoundException | SecurityException e) {
            Intent tree = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            tree.putExtra(DocumentsContract.EXTRA_INITIAL_URI, uri);
            try { startActivity(tree); }
            catch (Exception ex) { message("Abra o seletor Arquivos e procure CARLBOOTSTRAP no menu lateral."); }
        }
    }

    private interface CopyTask { void run() throws Exception; }
}
