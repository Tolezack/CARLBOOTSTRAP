package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.text.InputType;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Small JSON/JSON5 editor for the ModConfig files already created by Vintage Story.
 * It never creates a missing third-party configuration or guesses mod defaults.
 */
public final class CarlModConfigEditor {
    private static final long MAX_CONFIG_BYTES = 1024L * 1024L;
    private static final int MAX_CONFIG_FILES = 2048;
    private static final int MAX_FIELDS = 160;
    private static final String CONFIG_FOLDER = ".config/VintagestoryData/ModConfig";

    private CarlModConfigEditor() { }

    public static List<File> findConfigs(Context context, String modId) {
        if (context == null || modId == null || modId.trim().isEmpty()) {
            return Collections.emptyList();
        }
        File root = new File(CarlInstances.dataHome(context), CONFIG_FOLDER);
        if (!root.isDirectory()) return Collections.emptyList();

        String normalizedId = normalize(modId);
        List<File> matches = new ArrayList<>();
        collectConfigs(root, root, normalizedId, 0, new int[]{0}, matches);
        Collections.sort(matches, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        return matches;
    }

    private static void collectConfigs(File root, File current, String normalizedId,
                                       int depth, int[] visited, List<File> matches) {
        if (matches.size() >= 32 || depth > 4 || visited[0] >= MAX_CONFIG_FILES) return;
        final File canonicalRoot;
        final File canonicalCurrent;
        try {
            canonicalRoot = root.getCanonicalFile();
            canonicalCurrent = current.getCanonicalFile();
            if (!canonicalCurrent.equals(canonicalRoot)
                    && !canonicalCurrent.getPath().startsWith(canonicalRoot.getPath() + File.separator)) {
                return;
            }
        } catch (IOException ignored) {
            return;
        }
        File[] children = current.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (matches.size() >= 32 || visited[0] >= MAX_CONFIG_FILES) return;
            visited[0]++;
            if (child.isDirectory()) {
                collectConfigs(root, child, normalizedId, depth + 1, visited, matches);
                continue;
            }
            if (!child.isFile() || child.length() <= 0 || child.length() > MAX_CONFIG_BYTES) continue;
            String name = child.getName().toLowerCase(Locale.ROOT);
            if (!(name.endsWith(".json") || name.endsWith(".json5"))) continue;
            if (!matchesModConfig(root, child, normalizedId)) continue;
            try {
                File canonicalRoot = root.getCanonicalFile();
                File canonical = child.getCanonicalFile();
                if (canonical.getPath().startsWith(canonicalRoot.getPath() + File.separator)) {
                    matches.add(canonical);
                }
            } catch (IOException ignored) {
                // Ignore symbolic links and inaccessible paths outside the config directory.
            }
        }
    }

    private static boolean matchesModConfig(File root, File file, String normalizedId) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String normalizedStem = normalize(stem);
        if (normalizedStem.equals(normalizedId)) return true;
        if (normalizedStem.startsWith(normalizedId)) {
            String suffix = normalizedStem.substring(normalizedId.length());
            if (suffix.equals("client") || suffix.equals("server")
                    || suffix.equals("config") || suffix.equals("clientconfig")
                    || suffix.equals("serverconfig")) return true;
        }
        try {
            File parent = file.getParentFile();
            while (parent != null && !parent.equals(root)) {
                if (normalize(parent.getName()).equals(normalizedId)) return true;
                parent = parent.getParentFile();
            }
        } catch (Exception ignored) { }
        return false;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    public static void show(Activity activity, String modName, String modId, Runnable onSaved) {
        if (activity == null || activity.isFinishing()) return;
        List<File> configs = findConfigs(activity, modId);
        if (configs.isEmpty()) {
            new AlertDialog.Builder(activity).setTitle("Configuração indisponível")
                    .setMessage("Não encontrei um arquivo de configuração de '" + modName + "' "
                            + "na pasta ModConfig desta instância. Alguns mods só criam esse arquivo "
                            + "depois que o jogo é iniciado e o mod é carregado.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        if (configs.size() == 1) {
            confirmOpen(activity, modName, configs.get(0), onSaved);
            return;
        }

        String[] labels = new String[configs.size()];
        File root = new File(CarlInstances.dataHome(activity), CONFIG_FOLDER);
        for (int i = 0; i < configs.size(); i++) {
            labels[i] = relative(root, configs.get(i));
        }
        new AlertDialog.Builder(activity).setTitle("Escolher configuração • " + modName)
                .setItems(labels, (dialog, which) ->
                        confirmOpen(activity, modName, configs.get(which), onSaved))
                .setNegativeButton("CANCELAR", null).show();
    }

    private static String relative(File root, File file) {
        try {
            return root.getCanonicalFile().toPath().relativize(file.getCanonicalFile().toPath()).toString();
        } catch (Exception ignored) {
            return file.getName();
        }
    }

    private static void confirmOpen(Activity activity, String modName, File file, Runnable onSaved) {
        new AlertDialog.Builder(activity).setTitle("Configurar • " + modName)
                .setMessage("Feche o Vintage Story antes de salvar. As alterações serão lidas "
                        + "quando o jogo iniciar novamente. O editor reconhece JSON5; ao salvar, "
                        + "a formatação será normalizada e uma cópia do arquivo original ficará guardada.")
                .setNegativeButton("CANCELAR", null)
                .setPositiveButton("ABRIR CONFIGURAÇÃO",
                        (dialog, which) -> openEditor(activity, modName, file, onSaved))
                .show();
    }

    private static final class EditField {
        final JSONObject parent;
        final String key;
        final Object original;
        final EditText text;
        final Switch toggle;
        final int kind;

        EditField(JSONObject parent, String key, Object original,
                  EditText text, Switch toggle, int kind) {
            this.parent = parent;
            this.key = key;
            this.original = original;
            this.text = text;
            this.toggle = toggle;
            this.kind = kind;
        }
    }

    private static void openEditor(Activity activity, String modName, File file, Runnable onSaved) {
        final File configRoot = new File(CarlInstances.dataHome(activity), CONFIG_FOLDER);
        final JSONObject document;
        try {
            ensureInsideRoot(configRoot, file);
            if (!file.isFile() || file.length() <= 0 || file.length() > MAX_CONFIG_BYTES) {
                throw new IOException("O arquivo está vazio, ausente ou acima de 1 MiB.");
            }
            document = CarlJson5.parseObject(Files.readAllBytes(file.toPath()));
        } catch (Exception exception) {
            showError(activity, "Não foi possível abrir a configuração", exception);
            return;
        }

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 12);
        panel.setPadding(pad, pad, pad, pad);
        scroll.addView(panel, new ScrollView.LayoutParams(-1, -2));

        TextView path = new TextView(activity);
        path.setText(relative(configRoot, file));
        path.setTextColor(0xffa8b497);
        path.setTextSize(10);
        panel.addView(path);

        List<EditField> fields = new ArrayList<>();
        addObjectFields(activity, panel, document, "", fields, 0);
        if (fields.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText("Este arquivo não contém campos editáveis compatíveis.");
            empty.setTextColor(Color.WHITE);
            empty.setPadding(0, pad, 0, pad);
            panel.addView(empty);
        }

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("CONFIGURAÇÕES • " + modName)
                .setView(scroll)
                .setNegativeButton("CANCELAR", null)
                .setPositiveButton("SALVAR", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    try {
                        applyFields(fields);
                        saveAtomically(configRoot, file, document);
                        Toast.makeText(activity, "Configuração salva. Reinicie o Vintage Story.",
                                Toast.LENGTH_LONG).show();
                        dialog.dismiss();
                        if (onSaved != null) onSaved.run();
                    } catch (Exception exception) {
                        showError(activity, "Não foi possível salvar", exception);
                    }
                }));
        dialog.show();
    }

    private static void addObjectFields(Activity activity, LinearLayout panel, JSONObject object,
                                        String prefix, List<EditField> fields, int depth) {
        if (depth > 5 || fields.size() >= MAX_FIELDS) return;
        Set<String> keys = new TreeSet<>();
        Iterator<String> names = object.keys();
        while (names.hasNext()) keys.add(names.next());

        for (String key : keys) {
            if (fields.size() >= MAX_FIELDS) return;
            Object value = object.opt(key);
            String path = prefix.isEmpty() ? key : prefix + " / " + key;

            if (value instanceof JSONObject) {
                TextView section = new TextView(activity);
                section.setText(path.toUpperCase(Locale.ROOT));
                section.setTextColor(0xff9bb86a);
                section.setTextSize(11);
                section.setPadding(0, dp(activity, 12), 0, dp(activity, 4));
                panel.addView(section);
                addObjectFields(activity, panel, (JSONObject) value, path, fields, depth + 1);
                continue;
            }
            if (value == JSONObject.NULL) continue;

            TextView label = new TextView(activity);
            label.setText(path);
            label.setTextColor(Color.WHITE);
            label.setTextSize(12);
            label.setPadding(0, dp(activity, 7), 0, dp(activity, 3));
            panel.addView(label);

            if (value instanceof Boolean) {
                Switch toggle = new Switch(activity);
                toggle.setText(((Boolean) value) ? "Ativado" : "Desativado");
                toggle.setChecked((Boolean) value);
                toggle.setTextColor(0xffd4ddca);
                toggle.setOnCheckedChangeListener((button, checked) ->
                        button.setText(checked ? "Ativado" : "Desativado"));
                panel.addView(toggle);
                fields.add(new EditField(object, key, value, null, toggle, 1));
            } else if (value instanceof Number || value instanceof String) {
                EditText input = new EditText(activity);
                input.setText(String.valueOf(value));
                input.setTextColor(Color.WHITE);
                input.setTextSize(12);
                input.setSingleLine(!(value instanceof String));
                input.setPadding(dp(activity, 8), dp(activity, 5), dp(activity, 8), dp(activity, 5));
                if (value instanceof Number) {
                    input.setInputType(InputType.TYPE_CLASS_NUMBER
                            | InputType.TYPE_NUMBER_FLAG_DECIMAL
                            | InputType.TYPE_NUMBER_FLAG_SIGNED);
                } else {
                    input.setInputType(InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                    input.setMaxLines(3);
                }
                panel.addView(input, new LinearLayout.LayoutParams(-1, -2));
                fields.add(new EditField(object, key, value, input, null,
                        value instanceof Number ? 2 : 0));
            } else if (value instanceof JSONArray) {
                EditText input = new EditText(activity);
                input.setText(((JSONArray) value).toString(2));
                input.setTextColor(Color.WHITE);
                input.setTextSize(11);
                input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                input.setMinLines(2);
                input.setMaxLines(7);
                input.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
                panel.addView(input, new LinearLayout.LayoutParams(-1, -2));
                fields.add(new EditField(object, key, value, input, null, 3));
            }
        }
    }

    private static void applyFields(List<EditField> fields) throws Exception {
        for (EditField field : fields) {
            if (field.kind == 1) {
                field.parent.put(field.key, field.toggle.isChecked());
            } else if (field.kind == 0) {
                field.parent.put(field.key, field.text.getText().toString());
            } else if (field.kind == 2) {
                String raw = field.text.getText().toString().trim();
                if (raw.isEmpty()) throw new IOException("O campo numérico '" + field.key + "' está vazio.");
                BigDecimal number;
                try {
                    number = new BigDecimal(raw);
                } catch (NumberFormatException exception) {
                    throw new IOException("Valor numérico inválido em '" + field.key + "'.", exception);
                }
                Object original = field.original;
                Number converted;
                if (original instanceof Integer) converted = number.intValueExact();
                else if (original instanceof Long) converted = number.longValueExact();
                else if (original instanceof Float) converted = number.floatValue();
                else if (original instanceof Double) converted = number.doubleValue();
                else converted = number;
                field.parent.put(field.key, converted);
            } else if (field.kind == 3) {
                String raw = field.text.getText().toString();
                JSONArray array = CarlJson5.parseArray(raw.getBytes(StandardCharsets.UTF_8));
                field.parent.put(field.key, array);
            }
        }
    }

    private static void saveAtomically(File root, File file, JSONObject document) throws IOException {
        ensureInsideRoot(root, file);
        File parent = file.getParentFile();
        if (parent == null || !parent.isDirectory()) throw new IOException("Pasta da configuração ausente.");

        File backup = new File(parent, file.getName() + ".carlbootstrap-backup");
        if (!backup.exists()) Files.copy(file.toPath(), backup.toPath());

        File temporary = new File(parent, file.getName() + ".carlbootstrap-tmp");
        final byte[] bytes;
        try {
            bytes = (document.toString(2) + "\n").getBytes(StandardCharsets.UTF_8);
        } catch (Exception exception) {
            throw new IOException("Não foi possível serializar o arquivo de configuração.", exception);
        }
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            output.write(bytes);
            output.getFD().sync();
        }
        try {
            Files.move(temporary.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (temporary.exists()) temporary.delete();
        }
    }

    private static void ensureInsideRoot(File root, File file) throws IOException {
        File canonicalRoot = root.getCanonicalFile();
        File canonical = file.getCanonicalFile();
        if (!canonical.getPath().startsWith(canonicalRoot.getPath() + File.separator)) {
            throw new IOException("O arquivo está fora da pasta ModConfig permitida.");
        }
    }

    private static void showError(Activity activity, String title, Exception exception) {
        if (activity == null || activity.isFinishing()) return;
        String message = exception.getMessage() == null
                ? exception.getClass().getSimpleName() : exception.getMessage();
        new AlertDialog.Builder(activity).setTitle(title).setMessage(message)
                .setPositiveButton("OK", null).show();
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + .5f);
    }
}
