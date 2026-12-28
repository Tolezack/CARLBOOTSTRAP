package git.artdeell.dnbootstrap;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Isolates game installations and saves. Keeps .NET and fonts shared. */
public final class CarlInstances {
    private static final String DEFAULT = "default";
    public static final String ENGINE_DOTNET = "dotnet";
    public static final String ENGINE_RUST = "rust";
    private CarlInstances() {}
    private static File root(File base) { return new File(base, "instances"); }
    private static File selection(File base) { return new File(root(base), ".selected"); }
    private static boolean valid(String id) { return id != null && id.matches("[a-z0-9][a-z0-9_-]{0,48}"); }

    public static synchronized void migrate(File base) throws IOException {
        File r = root(base);
        if (!r.isDirectory() && !r.mkdirs()) throw new IOException("Falha ao criar pasta de instâncias");
        File d = new File(r, DEFAULT);
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("Falha ao criar instância principal");
        File oldVs = new File(base, "vs"), newVs = new File(d, "vs");
        if (oldVs.exists() && !newVs.exists() && !oldVs.renameTo(newVs))
            throw new IOException("Não foi possível migrar a instalação antiga; arquivos preservados");
        File oldHome = new File(base, "home"), newHome = new File(d, "home");
        if (oldHome.exists() && !newHome.exists() && !oldHome.renameTo(newHome))
            throw new IOException("Não foi possível migrar saves antigos; arquivos preservados");
        writeIfMissing(new File(d, ".name"), "Principal");
        writeIfMissing(new File(d, ".engine"), ENGINE_DOTNET);
    }
    private static void writeIfMissing(File f, String value) throws IOException {
        if (!f.exists()) Files.write(f.toPath(), value.getBytes(StandardCharsets.UTF_8));
    }
    public static synchronized String active(File base) {
        File selected = selection(base);
        try {
            String id = new String(Files.readAllBytes(selected.toPath()), StandardCharsets.UTF_8).trim();
            if (valid(id) && new File(root(base), id).isDirectory()) return id;
        } catch (Exception ignored) {}
        return DEFAULT;
    }
    public static synchronized void select(File base, String id) throws IOException {
        if (!valid(id) || !new File(root(base), id).isDirectory())
            throw new IOException("Instância não encontrada");
        File temp = new File(root(base), ".selected.tmp");
        Files.write(temp.toPath(), id.getBytes(StandardCharsets.UTF_8));
        Files.move(temp.toPath(), selection(base).toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
    public static synchronized String create(File base, String name) throws IOException {
        return create(base, name, ENGINE_DOTNET);
    }
    public static synchronized String create(File base, String name, String engine) throws IOException {
        if (name == null || name.trim().isEmpty() || name.trim().length() > 70)
            throw new IOException("Nome da instância inválido (1 a 70 caracteres)");
        if (!ENGINE_DOTNET.equals(engine) && !ENGINE_RUST.equals(engine))
            throw new IOException("Motor de instância inválido");
        migrate(base);
        String id = "i" + Long.toString(System.currentTimeMillis(), 36);
        for (int n = 0; new File(root(base), id).exists(); n++)
            id = "i" + Long.toString(System.currentTimeMillis(), 36) + "_" + n;
        File dir = new File(root(base), id);
        if (!dir.mkdirs()) throw new IOException("Não foi possível criar instância");
        Files.write(new File(dir, ".name").toPath(), name.trim().getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, ".engine").toPath(), engine.getBytes(StandardCharsets.UTF_8));
        select(base, id);
        return id;
    }
    public static String engine(File base, String id) {
        if (!valid(id)) return ENGINE_DOTNET;
        try {
            String value = new String(Files.readAllBytes(
                    new File(new File(root(base), id), ".engine").toPath()),
                    StandardCharsets.UTF_8).trim();
            if (ENGINE_RUST.equals(value)) return ENGINE_RUST;
        } catch (Exception ignored) {}
        // Instances created before engine profiles existed remain standard .NET installs.
        return ENGINE_DOTNET;
    }
    public static String activeEngine(File base) { return engine(base, active(base)); }
    public static boolean isRust(File base) { return ENGINE_RUST.equals(activeEngine(base)); }
    public static String engineLabel(File base, String id) {
        return ENGINE_RUST.equals(engine(base, id))
                ? "MOTOR: RUST HÍBRIDO EXPERIMENTAL"
                : "MOTOR: VINTAGE STORY ORIGINAL (.NET)";
    }
    public static List<String> ids(File base) {
        List<String> all = new ArrayList<>();
        File[] dirs = root(base).listFiles();
        if (dirs != null) for (File d : dirs) if (d.isDirectory() && valid(d.getName())) all.add(d.getName());
        Collections.sort(all);
        return all;
    }
    public static String name(File base, String id) {
        try {
            String value = new String(Files.readAllBytes(new File(new File(root(base), id), ".name").toPath()), StandardCharsets.UTF_8).trim();
            if (!value.isEmpty()) return value;
        } catch (Exception ignored) {}
        return id.equals(DEFAULT) ? "Principal" : id;
    }
    public static File vsRoot(File base) { return new File(new File(root(base), active(base)), "vs"); }
    public static File gameDir(File base) { return new File(vsRoot(base), "vintagestory"); }
    public static File dataHome(File base) { return new File(new File(root(base), active(base)), "home"); }
    public static File vsRoot(Context ctx) { return vsRoot(ctx.getFilesDir()); }
    public static File gameDir(Context ctx) { return gameDir(ctx.getFilesDir()); }
    public static File dataHome(Context ctx) { return dataHome(ctx.getFilesDir()); }

    /** Never deletes the active instance or the migrated default instance. */
    public static synchronized void remove(File base, String id) throws IOException {
        if (!valid(id) || DEFAULT.equals(id) || active(base).equals(id))
            throw new IOException("A instância principal ou ativa não pode ser apagada");
        File dir = new File(root(base), id);
        if (!dir.isDirectory() || !dir.getCanonicalPath().startsWith(root(base).getCanonicalPath() + File.separator))
            throw new IOException("Caminho inválido");
        deleteRecursively(dir);
    }
    private static void deleteRecursively(File file) throws IOException {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        if (file.exists() && !file.delete()) throw new IOException("Não foi possível apagar: " + file.getName());
    }
}
