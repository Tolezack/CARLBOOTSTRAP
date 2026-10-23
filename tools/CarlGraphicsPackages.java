package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.widget.EditText;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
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
    private static final int MAX_APK = 300 * 1024 * 1024;
    private static final int MAX_MANIFEST = 64 * 1024;
    // Existing third-party repos are for inspection and upstream source only.
    // Their APKs are NOT CARLBOOTSTRAP engine updates or plug-and-play renderers.
    private static final String ANGLE_SOURCE = "https://github.com/google/angle";
    private static final String ZINK_SOURCE = "https://github.com/GoyDevv/IronizedZink/releases";
    private static final String ZINK_MESA_DOCS = "https://docs.mesa3d.org/drivers/zink.html";

    public static void openSources(Activity a) {
        new AlertDialog.Builder(a)
            .setTitle("Projetos gráficos existentes")
            .setMessage("Esses projetos já existem. Não é preciso criar um GitHub seu. "
                + "Abrir a página não instala um driver. ANGLE é o código-fonte oficial; "
                + "Ironized Zink é um plugin de terceiros para Zalith/Fold Craft, "
                + "não compatível diretamente com CARLBOOTSTRAP.")
            .setItems(new String[]{
                "ANGLE — Google (código-fonte)",
                "Zink — Ironized Zink (Releases de terceiros)",
                "Mesa Zink — documentação oficial"
            }, (d,which)->{
                String url = which==0 ? ANGLE_SOURCE :
                             which==1 ? ZINK_SOURCE : ZINK_MESA_DOCS;
                openRepo(a,url);
            })
            .setNegativeButton("Fechar",null)
            .show();
    }

    private static void openRepo(Activity a, String url) {
        // Fixed allowlist: no unverified user-supplied URLs or silent installation.
        if(!ANGLE_SOURCE.equals(url) && !ZINK_SOURCE.equals(url)
                && !ZINK_MESA_DOCS.equals(url)) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            a.startActivity(intent);
        } catch(Exception e) {
            new AlertDialog.Builder(a).setTitle("Navegador não disponível")
                .setMessage("Endereço do projeto: " + url)
                .setPositiveButton("OK",null).show();
        }
    }

    // Only a pinned, self-signed CARLBOOTSTRAP *APK update* can be installed.
    // Upstream ANGLE/Zink repos do not publish such updates.
    // Follow GitHub Release asset redirects, refusing HTTPS -> HTTP downgrade.
    private static HttpURLConnection openHttps(String target) throws Exception {
        for(int hop=0;hop<6;hop++) {
            URL u = new URL(target);
            if(!"https".equalsIgnoreCase(u.getProtocol())) throw new Exception("URL não HTTPS rejeitada");
            HttpURLConnection c=(HttpURLConnection)u.openConnection();
            c.setConnectTimeout(20000); c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "CARLBOOTSTRAP-Graphics/1");
            int code=c.getResponseCode();
            if(code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String next=c.getHeaderField("Location");
                c.disconnect();
                if(next==null || next.isEmpty()) throw new Exception("Redirecionamento inválido");
                target = new URL(u,next).toExternalForm();
                continue;
            }
            if(code!=200) {c.disconnect();throw new Exception("HTTP "+code);}
            return c;
        }
        throw new Exception("Redirecionamentos demais");
    }
    private static JSONObject loadCatalog(Activity a) throws Exception {
        try (InputStream in=a.getAssets().open("carl_graphics_catalog.json")) {
            return new JSONObject(readLimited(in, MAX_MANIFEST));
        }
    }
    private static String readLimited(InputStream in, int limit) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buf=new byte[8192];int n,total=0;
        while((n=in.read(buf))!=-1) {
            total+=n; if(total>limit)throw new Exception("Catálogo grande demais");
            out.write(buf,0,n);
        }
        return out.toString("UTF-8");
    }
    private static boolean sameSignature(Activity a, File apk) throws Exception {
        PackageManager pm=a.getPackageManager();
        int flags=Build.VERSION.SDK_INT>=28 ? PackageManager.GET_SIGNING_CERTIFICATES
                                           : PackageManager.GET_SIGNATURES;
        PackageInfo incoming=pm.getPackageArchiveInfo(apk.getAbsolutePath(),flags);
        PackageInfo installed=pm.getPackageInfo(a.getPackageName(),flags);
        if(incoming==null || installed==null || !a.getPackageName().equals(incoming.packageName))return false;
        Signature[] first=signatures(incoming), second=signatures(installed);
        if(first==null||second==null||first.length==0||second.length==0)return false;
        // Require the exact signer of the installed APK; no automatic key rotation.
        if(first.length!=second.length)return false;
        for(Signature x:first) {
            boolean found=false;
            for(Signature y:second) if(Arrays.equals(x.toByteArray(),y.toByteArray())) {found=true;break;}
            if(!found)return false;
        }
        return true;
    }
    @SuppressWarnings("deprecation")
    private static Signature[] signatures(PackageInfo p) {
        if(Build.VERSION.SDK_INT>=28) return p.signingInfo==null ? null : p.signingInfo.getApkContentsSigners();
        return p.signatures;
    }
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
                    .setMessage("Algumas bibliotecas nativas foram encontradas no APK, mas isso "
                            +"não comprova integração EGL/GLFW nem o uso de Vulkan. "
                            +"O CARLBOOTSTRAP continuará no renderizador atual até "
                            +"existir um host compatível e testado.")
                    .setNegativeButton("Fechar",null)
                    .setPositiveButton("Ver código-fonte",(d,w)->openSources(a)).show();
            return;
        }
        new AlertDialog.Builder(a).setTitle("Motor gráfico ainda não integrado")
                .setMessage("Motor: " + display(id) + "\n\n"
                      + "Existem projetos públicos com ANGLE e Zink, mas os arquivos "
                      + "deles não podem ser instalados diretamente como motor do "
                      + "CARLBOOTSTRAP. É necessário adaptar o host EGL/GLFW e gerar "
                      + "uma atualização APK ARM64 assinada com a mesma chave.\n\n"
                      + "Você pode abrir os repositórios existentes. O instalador "
                      + "também pode verificar se já há uma atualização específica "
                      + "do CARLBOOTSTRAP no catálogo incluído no APK."
                      + " Nenhum download será feito sem autorização.")
                .setNegativeButton("Cancelar",null)
                .setNeutralButton("Abrir repositórios",(d,w)->openSources(a))
                .setPositiveButton("Verificar atualização",(d,w)->install(a,id))
                .show();
    }
    private static JSONObject entry(Activity a, String id) throws Exception {
        JSONObject root=loadCatalog(a);
        if(root.optInt("schema", -1)!=1)throw new Exception("Schema de catálogo desconhecido");
        return root.getJSONObject("packages").getJSONObject(id);
    }
    private static String hex(byte[] bs) {
        StringBuilder b=new StringBuilder();for(byte x:bs)b.append(String.format("%02x",x&255));return b.toString();
    }
    private static void install(Activity activity, String id) {
        Toast.makeText(activity, "Verificando o repositório…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File tmp = null;
            try {
                JSONObject pkg = entry(activity, id);
                String link = pkg.optString("url", "").trim();
                String checksum = pkg.optString("sha256", "")
                        .trim().toLowerCase(java.util.Locale.ROOT);
                if(!link.startsWith("https://") || !checksum.matches("[0-9a-f]{64}")) {
                    activity.runOnUiThread(() -> new AlertDialog.Builder(activity)
                            .setTitle("Pacote ainda não publicado")
                            .setMessage("Não existe um APK assinado e verificado de " + display(id)
                                    + " no catálogo configurado. Nenhum arquivo foi executado ou instalado.")
                            .setPositiveButton("OK",null).show());
                    return;
                }
                File targetDir=new File(activity.getCacheDir(),"carl_updates");
                if(!targetDir.isDirectory() && !targetDir.mkdirs()) throw new Exception("Sem pasta temporária");
                tmp=new File(targetDir,id+".apk.part");
                HttpURLConnection c=openHttps(link);
                MessageDigest digest=MessageDigest.getInstance("SHA-256");
                int total=0;
                try {
                    int len=c.getContentLength();
                    if(len>MAX_APK)throw new Exception("APK excede 300 MiB");
                    try(InputStream in=c.getInputStream(); FileOutputStream out=new FileOutputStream(tmp)) {
                        byte[] buffer=new byte[65536];int n;
                        while((n=in.read(buffer))!=-1) {
                            total+=n; if(total>MAX_APK)throw new Exception("APK excedeu 300 MiB");
                            digest.update(buffer,0,n);out.write(buffer,0,n);
                        }
                        out.getFD().sync();
                    }
                } finally {c.disconnect();}
                if(total<=0 || !hex(digest.digest()).equals(checksum))
                    throw new Exception("SHA-256 inválido: atualização rejeitada");
                File finalApk=new File(targetDir,id+".apk");
                if(finalApk.exists() && !finalApk.delete())throw new Exception("APK temporário em uso");
                if(!tmp.renameTo(finalApk))throw new Exception("Falha ao concluir download");
                if(!sameSignature(activity,finalApk)) {
                    finalApk.delete();
                    throw new Exception("Assinatura diferente do APK instalado. Atualização BLOQUEADA. "
                            + "Não remova o app para contornar isso sem backup.");
                }
                final int sizeMiB=(total+1048575)/1048576;
                activity.runOnUiThread(() -> new AlertDialog.Builder(activity)
                        .setTitle("Arquivo verificado — deseja instalar?")
                        .setMessage("Motor: " + display(id) + "\n"
                                + "Tipo: atualização APK assinada\n"
                                + "Tamanho: " + sizeMiB + " MiB\n"
                                + "SHA-256: " + checksum.substring(0,16) + "…\n\n"
                                + "O arquivo passou nas verificações, mas ainda pode ter erros "
                                + "ou comportamento inesperado. O Android e o Play Protect "
                                + "podem mostrar avisos adicionais. Não os ignore sem entender o risco.")
                        .setNegativeButton("Cancelar", (d,w)->finalApk.delete())
                        .setPositiveButton("Abrir instalador Android",(d,w)->{
                            try {
                                Uri uri=FileProvider.getUriForFile(activity,
                                        activity.getPackageName()+".carlupdates",finalApk);
                                Intent intent=new Intent(Intent.ACTION_VIEW);
                                intent.setDataAndType(uri,"application/vnd.android.package-archive");
                                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                activity.startActivity(intent);
                            } catch(Exception e) {
                                new AlertDialog.Builder(activity).setTitle("Instalação não iniciada")
                                        .setMessage(e.getMessage()+"\nConfirme a permissão de instalar aplicativos desconhecidos se o Android solicitar.")
                                        .setPositiveButton("OK",null).show();
                            }
                        }).show());
            } catch(Exception e) {
                if(tmp!=null)tmp.delete();
                String msg=e.getMessage();
                activity.runOnUiThread(()->new AlertDialog.Builder(activity)
                        .setTitle("Atualização bloqueada")
                        .setMessage(msg==null?"Falha desconhecida":msg)
                        .setPositiveButton("OK",null).show());
            }
        },"CarlGraphicsDownload").start();
    }
}
