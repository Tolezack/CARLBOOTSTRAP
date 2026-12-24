package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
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
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;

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

/** CARLBOOTSTRAP: single-screen launcher with Android SAF import for customized game files. */
public final class CarlMenuActivity extends Activity {
    private static final int REQUEST_FOLDER = 1131;
    private static final int REQUEST_FILES = 1132;
    private static final String[] PROJECTION = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
    };
    private static final long MAX_TOTAL_BYTES = 6L * 1024 * 1024 * 1024;
    private static final int MAX_FILES = 50000;

    private TextView status;
    private TextView instanceLabel;
    private Button cancelButton;
    private volatile boolean cancelled;
    private volatile boolean busy;
    private long bytesCopied;
    private int filesCopied;
    private String fileSubfolder = "";

    // CARLBOOTSTRAP mobile launcher UI v2 — inspired by the Reference launcher screens.
    private LinearLayout contentColumn;
    private LinearLayout navigationBar;
    private TextView[] navigationItems = new TextView[4];
    private int currentPage = 0;
    private Button footerPlayButton;

    private static final int PAGE_HOME = 0;
    private static final int PAGE_INSTALLS = 1;
    private static final int PAGE_FILES = 2;
    private static final int PAGE_SETTINGS = 3;

    private static final int BG_ROOT = 0xff10170f;
    private static final int BG_CARD = 0xe51c2918;
    private static final int BG_CARD_ALT = 0xdd202b1b;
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

        getWindow().setStatusBarColor(0xff0c120b);
        getWindow().setNavigationBarColor(0xff0c120b);

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackground(makeBackground(
                new int[]{0xff26351c, BG_ROOT, 0xff111710},
                GradientDrawable.Orientation.TOP_BOTTOM, 0, 0xff33442a));
        shell.setPadding(dp(14), dp(9), dp(14), dp(7));

        // Brand header — compact on phones, with the same dark/green visual language
        // as the desktop reference launcher.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), dp(5), dp(4), dp(11));

        TextView logo = new TextView(this);
        logo.setText("V");
        logo.setTextColor(Color.WHITE);
        logo.setTextSize(22);
        logo.setGravity(Gravity.CENTER);
        logo.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        logo.setBackground(makeBackground(new int[]{0xff71894b, 0xff364b2a},
                GradientDrawable.Orientation.TL_BR, dp(13), 0xff9dbb69));
        header.addView(logo, new LinearLayout.LayoutParams(dp(43), dp(43)));

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(11), 0, 0, 0);
        TextView brand = new TextView(this);
        brand.setText("CARLBOOTSTRAP");
        brand.setTextColor(Color.WHITE);
        brand.setTextSize(17);
        brand.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        brandText.addView(brand);
        TextView subtitle = new TextView(this);
        subtitle.setText("VINTAGE STORY • ANDROID ARM64");
        subtitle.setTextColor(TEXT_MUTED);
        subtitle.setTextSize(9);
        subtitle.setLetterSpacing(0.07f);
        brandText.addView(subtitle);
        header.addView(brandText, new LinearLayout.LayoutParams(0, -2, 1));

        TextView headerSettings = new TextView(this);
        headerSettings.setText("⚙");
        headerSettings.setTextColor(0xffe4e8d9);
        headerSettings.setTextSize(21);
        headerSettings.setGravity(Gravity.CENTER);
        headerSettings.setBackground(makeBackground(new int[]{0xdd263323, 0xdd171f16},
                GradientDrawable.Orientation.TOP_BOTTOM, dp(11), 0xff40513a));
        headerSettings.setOnClickListener(v -> showPage(PAGE_SETTINGS));
        header.addView(headerSettings, new LinearLayout.LayoutParams(dp(43), dp(43)));
        shell.addView(header);

        // Page content scrolls independently; footer and navigation stay visible.
        ScrollView pageScroll = new ScrollView(this);
        pageScroll.setFillViewport(true);
        pageScroll.setClipToPadding(false);
        contentColumn = new LinearLayout(this);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        contentColumn.setPadding(dp(2), dp(7), dp(2), dp(16));
        pageScroll.addView(contentColumn, new ScrollView.LayoutParams(-1, -2));
        shell.addView(pageScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        // Persistent operation status so a long copy never disappears when changing tabs.
        LinearLayout statusCard = makeCard(shell, BG_CARD_ALT);
        statusCard.setPadding(dp(12), dp(8), dp(12), dp(8));
        status = new TextView(this);
        status.setText("Pronto. Escolha uma instalação ou importe seus arquivos.");
        status.setTextColor(TEXT_MUTED);
        status.setTextSize(11);
        status.setMaxLines(3);
        statusCard.addView(status, new LinearLayout.LayoutParams(-1, -2));
        cancelButton = addButton(statusCard, "CANCELAR CÓPIA", () -> cancelled = true);
        cancelButton.setVisibility(View.GONE);

        // Sticky active installation + play action, matching the reference launcher's footer.
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(10), dp(8), dp(8), dp(8));
        footer.setBackground(makeBackground(new int[]{0xff273321, 0xff182116},
                GradientDrawable.Orientation.TOP_BOTTOM, dp(14), 0xff3c5034));
        LinearLayout footerInfo = new LinearLayout(this);
        footerInfo.setOrientation(LinearLayout.VERTICAL);
        footerInfo.setPadding(dp(3), dp(1), dp(7), dp(1));
        TextView activeCaption = new TextView(this);
        activeCaption.setText("INSTALAÇÃO ATIVA");
        activeCaption.setTextColor(ACCENT_GREEN);
        activeCaption.setTextSize(9);
        activeCaption.setLetterSpacing(0.08f);
        footerInfo.addView(activeCaption);
        instanceLabel = new TextView(this);
        instanceLabel.setTextColor(Color.WHITE);
        instanceLabel.setTextSize(12);
        instanceLabel.setMaxLines(2);
        footerInfo.addView(instanceLabel);
        footer.addView(footerInfo, new LinearLayout.LayoutParams(0, -2, 1));

        footerPlayButton = addPrimaryButton(footer, "▶  JOGAR", this::launchGame);
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(dp(126), dp(48));
        footerPlayButton.setLayoutParams(playParams);
        footer.addView(new View(this), new LinearLayout.LayoutParams(dp(0), 1));
        shell.addView(footer, new LinearLayout.LayoutParams(-1, -2));

        navigationBar = new LinearLayout(this);
        navigationBar.setOrientation(LinearLayout.HORIZONTAL);
        navigationBar.setGravity(Gravity.CENTER);
        navigationBar.setPadding(dp(3), dp(7), dp(3), dp(2));
        for (int i = 0; i < 4; i++) {
            final int page = i;
            String[] labels = {"Início", "Instalações", "Arquivos", "Ajustes"};
            String[] icons = {"⌂", "▦", "▣", "⚙"};
            TextView item = new TextView(this);
            item.setText(icons[i] + "\n" + labels[i]);
            item.setTextColor(TEXT_MUTED);
            item.setTextSize(10);
            item.setGravity(Gravity.CENTER);
            item.setLineSpacing(dp(1), 1.0f);
            item.setPadding(dp(2), dp(7), dp(2), dp(7));
            item.setBackground(makeBackground(new int[]{0x0010170f, 0x0010170f},
                    GradientDrawable.Orientation.TOP_BOTTOM, dp(11), Color.TRANSPARENT));
            LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(0, dp(53), 1);
            navParams.setMargins(dp(2), 0, dp(2), 0);
            navigationBar.addView(item, navParams);
            navigationItems[i] = item;
            item.setOnClickListener(v -> showPage(page));
        }
        shell.addView(navigationBar, new LinearLayout.LayoutParams(-1, -2));

        setContentView(shell);
        refreshInstanceLabel();
        showPage(PAGE_HOME);
    }

    private void launchGame() {
        if (busy) return;
        startActivity(new Intent(this, AssetsCheckActivity.class));
    }

    private void showPage(int page) {
        currentPage = page;
        contentColumn.removeAllViews();
        String[] overlines = {"PAINEL PRINCIPAL", "GERENCIAR INSTALAÇÕES",
                "ARQUIVOS DO JOGO", "PREFERÊNCIAS"};
        String[] titles = {"Seu mundo começa aqui", "Suas instalações",
                "Arquivos e conteúdo", "Configurações"};
        String[] descriptions = {
                "Abra o Vintage Story ou continue organizando suas instâncias.",
                "Mantenha versões e mundos separados, sem misturar os saves.",
                "Atualize arquivos modificados sem apagar o restante da instalação.",
                "Ajuste o launcher, o runtime .NET e os controles."
        };
        addText(contentColumn, overlines[page], 10, ACCENT_GREEN);
        TextView title = addText(contentColumn, titles[page], 25, Color.WHITE);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        TextView description = addText(contentColumn, descriptions[page], 13, TEXT_MUTED);
        description.setPadding(0, 0, 0, dp(15));

        if (page == PAGE_HOME) buildHomePage();
        else if (page == PAGE_INSTALLS) buildInstallPage();
        else if (page == PAGE_FILES) buildFilesPage();
        else buildSettingsPage();

        updateNavigationSelection();
        if (footerPlayButton != null) footerPlayButton.setEnabled(!busy);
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
        addPrimaryButton(hero, installed ? "ABRIR VERIFICAÇÃO E JOGAR" : "INSTALAR JOGO (.tar.gz)",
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
        addText(active, CarlInstances.name(getFilesDir(), CarlInstances.active(getFilesDir())),
                19, Color.WHITE);
        addText(active, gameVersionSummary(CarlInstances.gameDir(this)), 12, TEXT_MUTED);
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
        LinearLayout settings = makeCard(contentColumn, BG_CARD);
        addText(settings, "LAUNCHER", 10, ACCENT_GREEN);
        addButton(settings, "TELA, GRÁFICOS E RUNTIME .NET", () ->
                startActivity(new Intent(this, CarlSettingsActivity.class)));
        addButton(settings, "CONTROLES FÍSICOS", () -> {
            try {
                startActivity(new Intent(this, CarlControllerSettingsActivity.class));
            } catch (ActivityNotFoundException e) {
                message("Configurações de controle não estão disponíveis neste build.");
            }
        });
        LinearLayout about = makeCard(contentColumn, BG_CARD_ALT);
        addText(about, "COMPATIBILIDADE", 10, ACCENT_GREEN);
        addText(about, "O launcher usa OpenGL via ANGLE. O runtime é escolhido pela versão "
                + "declarada no runtimeconfig.json. Pacotes Linux ARM64/glibc não substituem "
                + "um runtime Android/Bionic.", 12, TEXT_MUTED);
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
                    active ? new int[]{0xff364a2c, 0xff253421}
                            : new int[]{0x0010170f, 0x0010170f},
                    GradientDrawable.Orientation.TOP_BOTTOM, dp(11),
                    active ? 0xff718a51 : Color.TRANSPARENT));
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
        card.setBackground(makeBackground(new int[]{color, BG_CARD_ALT},
                GradientDrawable.Orientation.TOP_BOTTOM, dp(15), 0xff3c4b34));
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
        button.setBackground(makeBackground(new int[]{0xff394832, 0xff253123},
                GradientDrawable.Orientation.TOP_BOTTOM, dp(11), 0xff526848));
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
        button.setBackground(makeBackground(new int[]{0xffc28a48, ACCENT_AMBER},
                GradientDrawable.Orientation.TOP_BOTTOM, dp(12), 0xffe1ad69));
        button.setOnClickListener(v -> fn.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        params.bottomMargin = dp(4);
        col.addView(button, params);
        return button;
    }

    @Override protected void onResume() {
        super.onResume();
        if (instanceLabel != null) refreshInstanceLabel();
    }
    private void refreshInstanceLabel() {
        File base = getFilesDir();
        String id = CarlInstances.active(base);
        String name = CarlInstances.name(base, id);
        File game = CarlInstances.gameDir(base);
        boolean installed = new File(game, "Vintagestory.dll").isFile()
                && new File(game, "assets").isDirectory();
        instanceLabel.setText(name + "\\n" + (installed
                ? "Arquivos do jogo detectados"
                : "Sem jogo • importe um .tar.gz"));
        if (footerPlayButton != null) footerPlayButton.setEnabled(!busy);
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
                        status.setText("Instância selecionada: " + labels[n]);
                    } catch(IOException e) { message(e.getMessage()); }
                }).setNegativeButton("Cancelar",null).show();
    }
    private void newInstance() {
        if(busy) return;
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Ex.: Vintage Story modificado");
        new AlertDialog.Builder(this).setTitle("Nova instância")
                .setMessage("A instalação atual será preservada. Escolha um nome e depois importe seu .tar.gz.")
                .setView(input).setNegativeButton("Cancelar",null)
                .setPositiveButton("Criar",(d,n)->{
                    try {
                        CarlInstances.create(getFilesDir(),input.getText().toString());
                        refreshInstanceLabel();
                        startActivity(new Intent(this,AssetsCheckActivity.class));
                    } catch(IOException e){message(e.getMessage());}
                }).show();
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

    private TextView addText(LinearLayout col, String value, int sp, int color) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextColor(color);
        tv.setTextSize(sp);
        tv.setPadding(0, dp(7), 0, dp(14));
        col.addView(tv);
        return tv;
    }
    private Button addButton(LinearLayout col, String label, Runnable fn) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> fn.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(7);
        col.addView(b, lp);
        return b;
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

    private void updateStatus(String line) { runOnUiThread(() -> status.setText(line)); }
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
