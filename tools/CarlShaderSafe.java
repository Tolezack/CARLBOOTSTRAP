package git.artdeell.dnbootstrap;

import android.content.Context;
import android.util.Log;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Reversible conservative 1.22.x shader safety profile.
 * Only touches two confirmed client settings, BEFORE the .NET game starts.
 * Does not claim to repair GLSL compilation or volumetric cloud code.
 */
public final class CarlShaderSafe {
    private static final String TAG="CARLBOOTSTRAP";
    private CarlShaderSafe() {}

    public static void prepare(Context ctx) {
        boolean enabled=ctx.getSharedPreferences("carl_perf",Context.MODE_PRIVATE)
                .getBoolean("shader_safe_mode",false);
        File data = new File(CarlInstances.dataHome(ctx), ".config/VintagestoryData");
        File setting = new File(data,"clientsettings.json");
        File backup = new File(data,"carlboost-shader-original-values.json");
        if (!setting.isFile()) {
            Log.i(TAG,"SHADER_SAFE: clientsettings not yet created; no changes");
            return;
        }
        try {
            JSONObject doc = new JSONObject(new String(Files.readAllBytes(setting.toPath()), StandardCharsets.UTF_8));
            JSONObject ints = doc.optJSONObject("intSettings");
            if (ints==null) {
                Log.i(TAG,"SHADER_SAFE: intSettings missing; preserving user configuration");
                return;
            }
            boolean changed = false;
            if (enabled) {
                if (!backup.isFile()) {
                    JSONObject original = new JSONObject();
                    if (ints.has("shadowMapQuality")) original.put("shadowMapQuality",ints.getInt("shadowMapQuality"));
                    if (ints.has("ssaoQuality")) original.put("ssaoQuality",ints.getInt("ssaoQuality"));
                    atomicWrite(backup,original.toString(2));
                }
                if (ints.has("shadowMapQuality") && ints.optInt("shadowMapQuality")!=0) {
                    ints.put("shadowMapQuality",0); changed=true;
                }
                if (ints.has("ssaoQuality") && ints.optInt("ssaoQuality")!=0) {
                    ints.put("ssaoQuality",0); changed=true;
                }
            } else if (backup.isFile()) {
                JSONObject original = new JSONObject(new String(Files.readAllBytes(backup.toPath()),StandardCharsets.UTF_8));
                for (String key : new String[]{"shadowMapQuality","ssaoQuality"}) {
                    if (original.has(key) && ints.has(key) && ints.optInt(key)==0) {
                        ints.put(key,original.getInt(key)); changed=true;
                    }
                }
                // Preserve backup if restore write fails.
            }
            if (changed) atomicWrite(setting,doc.toString(2));
            if (!enabled && backup.isFile()) Files.deleteIfExists(backup.toPath());
            Log.i(TAG,"SHADER_SAFE enabled="+enabled+" changed="+changed+
                "; clouds untouched, no shader patching");
        } catch(Exception e) {
            Log.w(TAG,"SHADER_SAFE: could not safely update settings; no overwrite",e);
        }
    }

    /** Summarises previous shader failures from the client's own log. Read-only. */
    public static String lastFailures(Context ctx) {
        File logs=new File(CarlInstances.dataHome(ctx), ".config/VintagestoryData/Logs");
        File file=new File(logs,"client-main.log");
        if (!file.isFile()) file=new File(logs,"client-main.txt");
        if (!file.isFile()) return "Sem log anterior para diagnosticar";
        try {
            long length=file.length();
            int wanted=(int)Math.min(length, 768 * 1024);
            byte[] chunk=new byte[wanted];
            try (java.io.RandomAccessFile raf=new java.io.RandomAccessFile(file,"r")) {
                raf.seek(length - wanted);
                raf.readFully(chunk);
            }
            String text=new String(chunk,StandardCharsets.UTF_8);
            java.util.regex.Matcher matcher=java.util.regex.Pattern.compile(
                    "Link error in shader program for pass ([a-zA-Z0-9_-]+)").matcher(text);
            java.util.LinkedHashSet<String> found=new java.util.LinkedHashSet<>();
            while (matcher.find() && found.size()<25) found.add(matcher.group(1));
            return found.isEmpty()?"Nenhuma falha de shader registrada" :
                    "Falhas registradas (não corrigidas): "+android.text.TextUtils.join(", ",found);
        } catch(Exception e) {
            return "Não foi possível ler log anterior: "+e.getClass().getSimpleName();
        }
    }

    private static void atomicWrite(File target,String text) throws Exception {
        File tmp=new File(target.getParentFile(),target.getName()+".carl-tmp");
        Files.write(tmp.toPath(),text.getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING);
    }
}
