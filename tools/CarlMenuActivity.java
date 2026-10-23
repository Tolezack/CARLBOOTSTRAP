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

    private int dp(int n) {
        return (int) (n * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try { CarlInstances.migrate(getFilesDir()); }
        catch (IOException e) { Toast.makeText(this, "Migração de instâncias: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
        ScrollView scroll = new ScrollView(this);
        LinearLayout column = new LinearLayout(this);
        column.setBackgroundColor(Color.rgb(21, 26, 31));
        column.setPadding(dp(18), dp(26), dp(18), dp(30));
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column);
        addText(column, "CARLBOOTSTRAP", 25, Color.WHITE);
        addText(column, "Vintage Story • .NET ARM64 • arquivos editáveis", 14, Color.LTGRAY);
        instanceLabel = addText(column, "", 16, 0xff63dfbf);
        addButton(column, "ESCOLHER INSTÂNCIA", this::chooseInstance);
        addButton(column, "NOVA INSTÂNCIA (.tar.gz)", this::newInstance);
        addButton(column, "APAGAR INSTÂNCIA NÃO ATIVA", this::deleteInstance);
        addButton(column, "JOGAR / INSTALAR .tar.gz", () -> {
            if (!busy) startActivity(new Intent(this, AssetsCheckActivity.class));
        });
        addButton(column, "IMPORTAR PASTA MODIFICADA PARA vs/", this::chooseFolder);
        addButton(column, "IMPORTAR ARQUIVOS (DLL, texturas...)", this::chooseFileDestination);
        addButton(column, "ABRIR ARQUIVOS DO JOGO", () -> openInternalFolder(
                CarlInstances.gameDir(this)));
        addButton(column, "ABRIR MODS / SAVES", () -> openInternalFolder(
                new File(CarlInstances.dataHome(this), ".config/VintagestoryData")));
        addText(column, "A pasta de origem pode estar em Documentos/CARLBOOTSTRAP. "
                + "Selecione 'vintagestory', 'assets', 'Lib' ou 'vs'. "
                + "Arquivos com o mesmo nome serão substituídos; os outros serão preservados. "
                + "Feche o jogo antes de importar.", 14, Color.LTGRAY);
        status = addText(column, "Pronto. Selecione uma pasta para atualizar sua instalação.", 14, Color.WHITE);
        cancelButton = addButton(column, "CANCELAR CÓPIA", () -> cancelled = true);
        cancelButton.setVisibility(View.GONE);
        setContentView(scroll);
        refreshInstanceLabel();
    }

    @Override protected void onResume() {
        super.onResume();
        if (instanceLabel != null) refreshInstanceLabel();
    }
    private void refreshInstanceLabel() {
        File base=getFilesDir(); String id=CarlInstances.active(base);
        String name=CarlInstances.name(base,id);
        File game=CarlInstances.gameDir(base);
        instanceLabel.setText("Instância ativa: " + name + " (" + id + ")\n"
                + (new File(game,"Vintagestory.dll").isFile() ? "Arquivos encontrados" : "Sem jogo — importe um .tar.gz"));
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
