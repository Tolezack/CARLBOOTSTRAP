package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/** Opt-in, SHA-256-pinned same-package APK update, not execution of downloaded .so. */
public final class CarlGraphicsPackages {
    private CarlGraphicsPackages() {}
    public static String display(String id) {
        if ("angle_vulkan".equals(id)) return "ANGLE / Vulkan";
        if ("zink".equals(id)) return "Mesa Zink / Vulkan";
        return "OpenGL atual";
    }
    public static boolean bundled(Activity a, String id) {
        if ("angle_gl".equals(id)) return true;
        File dir=new File(a.getApplicationInfo().nativeLibraryDir);
        // These intentionally distinct library names must be produced by a compatible build.
        if ("angle_vulkan".equals(id))
            return new File(dir,"libEGL_carl_vulkan.so").isFile()
                    && new File(dir,"libGLESv2_carl_vulkan.so").isFile();
        if ("zink".equals(id)) return new File(dir,"libOSMesa_carl_zink.so").isFile();
        return false;
    }
    public static String requested(Activity a) {
        String id=a.getSharedPreferences("carl_graphics",0).getString("backend","angle_gl");
        return bundled(a,id)?id:"angle_gl";
    }
    public static void choose(Activity a, String id) {
        if ("angle_gl".equals(id)) {
            a.getSharedPreferences("carl_graphics",0).edit().putString("backend","angle_gl").apply();
            Toast.makeText(a,"OpenGL atual selecionado. Reinicie o jogo.",Toast.LENGTH_LONG).show();
            return;
        }
        if (bundled(a,id)) {
            new AlertDialog.Builder(a).setTitle(display(id))
                    .setMessage("Bibliotecas detectadas no APK. O uso desse backend ainda depende do suporte "
                            +"na inicialização EGL/GLFW. Ativar modo experimental?")
                    .setNegativeButton("Cancelar",null)
                    .setPositiveButton("Testar",(d,w)->{
                        a.getSharedPreferences("carl_graphics",0).edit().putString("backend",id).apply();
                        Toast.makeText(a,"Backend experimental selecionado. Reinicie o jogo.",Toast.LENGTH_LONG).show();
                    }).show();
            return;
        }
        new AlertDialog.Builder(a).setTitle("Instalar "+display(id))
                .setMessage("Este motor não está instalado. Para Android 16, as bibliotecas nativas "
                        +"precisam estar em um APK compatível. O CARLBOOTSTRAP tentará baixar uma atualização "
                        +"verificada por SHA-256 e abrir o instalador do Android. Seus dados ficam preservados "
                        +"somente se a assinatura for a mesma. Continuar?")
                .setNegativeButton("Cancelar",null)
                .setPositiveButton("Instalar",(d,w)->install(a,id)).show();
    }
    private static JSONObject entry(Activity a, String id) throws Exception {
        try(InputStream in=a.getAssets().open("carl_graphics_catalog.json")) {
            byte[] content=new byte[64*1024];int n=in.read(content);
            if(n<=0)throw new Exception("Catálogo ausente");
            return new JSONObject(new String(content,0,n,"UTF-8")).getJSONObject("packages").getJSONObject(id);
        }
    }
    private static String hex(byte[] bs) {
        StringBuilder b=new StringBuilder();for(byte x:bs)b.append(String.format("%02x",x&255));return b.toString();
    }
    private static void install(Activity activity, String id) {
        final JSONObject pkg;
        final String link, checksum;
        try {
            pkg=entry(activity,id);link=pkg.optString("url","").trim();
            checksum=pkg.optString("sha256","").trim().toLowerCase(java.util.Locale.ROOT);
            if(!link.startsWith("https://") || !checksum.matches("[0-9a-f]{64}")) {
                new AlertDialog.Builder(activity).setTitle("Pacote ainda não publicado")
                        .setMessage("Ainda não existe um APK de "+display(id)
                                +" validado para este CARLBOOTSTRAP. Não foi feito nenhum download. "
                                +"O catálogo precisa apontar para uma compilação real assinada e testada.")
                        .setPositiveButton("OK",null).show();
                return;
            }
        } catch(Exception e){ Toast.makeText(activity,"Erro no catálogo: "+e.getMessage(),Toast.LENGTH_LONG).show();return; }
        Toast.makeText(activity,"Baixando "+display(id)+"…",Toast.LENGTH_LONG).show();
        new Thread(()->{
            File tmp=null;
            try {
                File targetDir=new File(activity.getCacheDir(),"carl_updates");
                if(!targetDir.isDirectory() && !targetDir.mkdirs())throw new Exception("Sem pasta temporária");
                tmp=new File(targetDir,id+".apk.part");
                URL url=new URL(link);HttpURLConnection connection=(HttpURLConnection)url.openConnection();
                connection.setConnectTimeout(20000);connection.setReadTimeout(30000);
                connection.setInstanceFollowRedirects(false);
                if(connection.getResponseCode()!=200)throw new Exception("HTTP "+connection.getResponseCode());
                int len=connection.getContentLength();
                if(len>300*1024*1024)throw new Exception("APK excede limite de 300 MB");
                MessageDigest digest=MessageDigest.getInstance("SHA-256");
                int total=0;
                try(InputStream in=connection.getInputStream();FileOutputStream out=new FileOutputStream(tmp)) {
                    byte[] buf=new byte[64*1024];int n;
                    while((n=in.read(buf))!=-1){total+=n;
                        if(total>300*1024*1024)throw new Exception("Download excedeu 300 MB");
                        digest.update(buf,0,n);out.write(buf,0,n);
                    }
                    out.getFD().sync();
                } finally { connection.disconnect(); }
                if(!hex(digest.digest()).equals(checksum))throw new Exception("SHA-256 inválido (arquivo rejeitado)");
                PackageInfo info=activity.getPackageManager().getPackageArchiveInfo(tmp.getAbsolutePath(),0);
                if(info==null || !activity.getPackageName().equals(info.packageName))
                    throw new Exception("APK não é uma atualização do CARLBOOTSTRAP");
                File finalApk=new File(targetDir,id+".apk");
                if(finalApk.exists())finalApk.delete();
                if(!tmp.renameTo(finalApk))throw new Exception("Não foi possível finalizar arquivo");
                activity.runOnUiThread(()->{
                    try {
                        Uri uri=FileProvider.getUriForFile(activity,
                                activity.getPackageName()+".carlupdates",finalApk);
                        Intent intent=new Intent(Intent.ACTION_VIEW);
                        intent.setDataAndType(uri,"application/vnd.android.package-archive");
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        activity.startActivity(intent);
                    } catch(Exception e){new AlertDialog.Builder(activity).setTitle("Instalação não iniciada")
                            .setMessage(e.getMessage()+"\nVerifique a permissão 'Instalar apps desconhecidos'.")
                            .setPositiveButton("OK",null).show();}
                });
            } catch(Exception e) {
                if(tmp!=null)tmp.delete();
                String msg=e.getMessage();
                activity.runOnUiThread(()->new AlertDialog.Builder(activity).setTitle("Download cancelado")
                        .setMessage(msg).setPositiveButton("OK",null).show());
            }
        },"CarlGraphicsDownload").start();
    }
}
