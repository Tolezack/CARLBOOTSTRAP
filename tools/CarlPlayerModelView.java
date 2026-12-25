package git.artdeell.dnbootstrap;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.util.Log;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Interactive GLES2 preview built from the installed Vintage Story assets.
 *
 * It reads game/entities/humanoid/player.json, the Seraph base shape and its
 * selected skinnable shape/texture variants. No placeholder character mesh or
 * generated skin artwork is used.
 */
public final class CarlPlayerModelView extends GLSurfaceView {
    public interface StatusListener { void onStatus(String status); }

    private final AvatarRenderer avatarRenderer;
    private float lastTouchX;
    private float lastTouchY;

    public CarlPlayerModelView(Context context, CarlPlayerProfile.Profile profile,
                               StatusListener listener) {
        this(context, profile, listener, true, false);
    }

    /** Thumbnail mode renders the same original model tightly framed without touch controls. */
    public CarlPlayerModelView(Context context, CarlPlayerProfile.Profile profile,
                               StatusListener listener, boolean interactive, boolean thumbnail) {
        super(context);
        setEGLContextClientVersion(2);
        setPreserveEGLContextOnPause(true);
        avatarRenderer = new AvatarRenderer(context.getApplicationContext(), profile, listener,
                this::requestRender, thumbnail);
        setRenderer(avatarRenderer);
        setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        setClickable(interactive);
        setFocusable(interactive);
        if (interactive) {
            setOnTouchListener((view, event) -> {
                if (event.getAction() == MotionEvent.ACTION_DOWN) {
                    lastTouchX = event.getX();
                    lastTouchY = event.getY();
                    return true;
                }
                if (event.getAction() == MotionEvent.ACTION_MOVE) {
                    float dx = event.getX() - lastTouchX;
                    float dy = event.getY() - lastTouchY;
                    lastTouchX = event.getX();
                    lastTouchY = event.getY();
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    avatarRenderer.rotate(dx * 0.75f, dy * 0.55f);
                    requestRender();
                    return true;
                }
                return event.getAction() == MotionEvent.ACTION_UP;
            });
        }
    }

    private static final class AvatarRenderer implements GLSurfaceView.Renderer {
        private final Context context;
        private final CarlPlayerProfile.Profile profile;
        private final StatusListener listener;
        private final Runnable requestRender;
        private final boolean thumbnail;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());
        private volatile Scene scene;
        private volatile float yaw = 0f;
        private volatile float pitch = 0f;
        private int program;
        private int positionLocation;
        private int uvLocation;
        private int normalLocation;
        private int mvpLocation;
        private int samplerLocation;
        private int viewportWidth = 1;
        private int viewportHeight = 1;
        private final float[] projection = new float[16];
        private final float[] view = new float[16];
        private final float[] model = new float[16];
        private final float[] viewModel = new float[16];
        private final float[] mvp = new float[16];
        private final Map<String, Integer> textureIds = new HashMap<>();
        private volatile boolean loading = false;

        AvatarRenderer(Context context, CarlPlayerProfile.Profile profile, StatusListener listener,
                       Runnable requestRender, boolean thumbnail) {
            this.context = context;
            this.profile = profile;
            this.listener = listener;
            this.requestRender = requestRender;
            this.thumbnail = thumbnail;
            setStatus("Lendo o modelo e as texturas originais do Vintage Story...");
            loadInBackground();
        }

        void rotate(float dx, float dy) {
            yaw += dx;
            pitch = Math.max(-25f, Math.min(25f, pitch + dy));
        }

        private void setStatus(String value) {
            if (listener != null) {
                postToUi(() -> listener.onStatus(value));
            }
        }

        private void postToUi(Runnable action) {
            if (context instanceof android.app.Activity) {
                ((android.app.Activity) context).runOnUiThread(action);
            } else {
                mainHandler.post(action);
            }
        }

        private void loadInBackground() {
            if (loading) return;
            loading = true;
            new Thread(() -> {
                try {
                    Scene loaded = loadCachedScene(context, profile);
                    scene = loaded;
                    requestRender.run();
                    setStatus("Modelo 3D original carregado • arraste para girar");
                } catch (Exception e) {
                    Log.e("CARLBOOTSTRAP_MODEL", "Could not build Vintage Story player preview", e);
                    setStatus("Não foi possível montar o modelo original: "
                            + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                } finally {
                    loading = false;
                }
            }, "CarlPlayerModelLoader").start();
        }

        @Override
        public void onSurfaceCreated(GL10 gl, EGLConfig config) {
            GLES20.glClearColor(0.035f, 0.055f, 0.04f, 1f);
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthFunc(GLES20.GL_LEQUAL);
            GLES20.glDisable(GLES20.GL_CULL_FACE);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER);
            positionLocation = GLES20.glGetAttribLocation(program, "aPosition");
            uvLocation = GLES20.glGetAttribLocation(program, "aUv");
            normalLocation = GLES20.glGetAttribLocation(program, "aNormal");
            mvpLocation = GLES20.glGetUniformLocation(program, "uMvp");
            samplerLocation = GLES20.glGetUniformLocation(program, "uTexture");
            textureIds.clear();
        }

        @Override
        public void onSurfaceChanged(GL10 gl, int width, int height) {
            viewportWidth = Math.max(1, width);
            viewportHeight = Math.max(1, height);
            GLES20.glViewport(0, 0, viewportWidth, viewportHeight);
            float aspect = (float) viewportWidth / (float) viewportHeight;
            Matrix.perspectiveM(projection, 0, thumbnail ? 30f : 32f, aspect, 0.1f, 100f);
            float cameraDistance = thumbnail ? 3.25f : 4.3f;
            Matrix.setLookAtM(view, 0, 0f, thumbnail ? 0.02f : 0.15f, -cameraDistance,
                    0f, 0f, 0f, 0f, 1f, 0f);
        }

        @Override
        public void onDrawFrame(GL10 gl) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            Scene current = scene;
            if (current == null || program == 0) return;

            Matrix.setIdentityM(model, 0);
            Matrix.rotateM(model, 0, yaw, 0f, 1f, 0f);
            Matrix.rotateM(model, 0, pitch, 1f, 0f, 0f);
            float previewScale = current.scale * (thumbnail ? 1.48f : 1f);
            Matrix.scaleM(model, 0, previewScale, previewScale, previewScale);
            float targetY = thumbnail ? current.portraitCenterY : current.centerY;
            Matrix.translateM(model, 0, -current.centerX, -targetY, -current.centerZ);
            Matrix.multiplyMM(viewModel, 0, view, 0, model, 0);
            Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0);

            GLES20.glUseProgram(program);
            GLES20.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0);
            GLES20.glUniform1i(samplerLocation, 0);

            for (Mesh mesh : current.meshes) {
                if (mesh.vertexCount == 0 || mesh.bitmap == null) continue;
                int texture = ensureTexture(mesh.textureKey, mesh.bitmap);
                if (texture == 0) continue;
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);

                FloatBuffer buffer = mesh.vertexBuffer;
                buffer.position(0);

                int stride = 8 * 4;
                buffer.position(0);
                GLES20.glEnableVertexAttribArray(positionLocation);
                GLES20.glVertexAttribPointer(positionLocation, 3, GLES20.GL_FLOAT,
                        false, stride, buffer);
                buffer.position(3);
                GLES20.glEnableVertexAttribArray(uvLocation);
                GLES20.glVertexAttribPointer(uvLocation, 2, GLES20.GL_FLOAT,
                        false, stride, buffer);
                buffer.position(5);
                GLES20.glEnableVertexAttribArray(normalLocation);
                GLES20.glVertexAttribPointer(normalLocation, 3, GLES20.GL_FLOAT,
                        false, stride, buffer);

                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.vertexCount);
            }
            GLES20.glDisableVertexAttribArray(positionLocation);
            GLES20.glDisableVertexAttribArray(uvLocation);
            GLES20.glDisableVertexAttribArray(normalLocation);
        }

        private int ensureTexture(String key, Bitmap bitmap) {
            Integer existing = textureIds.get(key);
            if (existing != null) return existing;
            int[] id = new int[1];
            GLES20.glGenTextures(1, id, 0);
            if (id[0] == 0) return 0;
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
            textureIds.put(key, id[0]);
            return id[0];
        }

        private static int createProgram(String vertex, String fragment) {
            int vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex);
            int fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment);
            int p = GLES20.glCreateProgram();
            GLES20.glAttachShader(p, vs);
            GLES20.glAttachShader(p, fs);
            GLES20.glLinkProgram(p);
            int[] status = new int[1];
            GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0);
            if (status[0] == 0) {
                String error = GLES20.glGetProgramInfoLog(p);
                GLES20.glDeleteProgram(p);
                throw new IllegalStateException("Falha ao compilar o preview GLES: " + error);
            }
            GLES20.glDeleteShader(vs);
            GLES20.glDeleteShader(fs);
            return p;
        }

        private static int compileShader(int type, String source) {
            int shader = GLES20.glCreateShader(type);
            GLES20.glShaderSource(shader, source);
            GLES20.glCompileShader(shader);
            int[] status = new int[1];
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
            if (status[0] == 0) {
                String error = GLES20.glGetShaderInfoLog(shader);
                GLES20.glDeleteShader(shader);
                throw new IllegalStateException("Falha ao compilar shader do preview: " + error);
            }
            return shader;
        }
    }

    private static final String VERTEX_SHADER =
            "uniform mat4 uMvp;\n" +
            "attribute vec3 aPosition;\n" +
            "attribute vec2 aUv;\n" +
            "attribute vec3 aNormal;\n" +
            "varying vec2 vUv;\n" +
            "varying vec3 vNormal;\n" +
            "void main(){ vUv=aUv; vNormal=aNormal; gl_Position=uMvp*vec4(aPosition,1.0); }\n";

    private static final String FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform sampler2D uTexture;\n" +
            "varying vec2 vUv;\n" +
            "varying vec3 vNormal;\n" +
            "void main(){ vec4 c=texture2D(uTexture,vUv); if(c.a<0.06) discard; " +
            "vec3 n=normalize(vNormal); vec3 l=normalize(vec3(-0.45,0.75,0.55)); " +
            "float d=max(dot(n,l),0.0); float light=0.42+0.58*d; " +
            "gl_FragColor=vec4(c.rgb*light,c.a); }\n";

    private static final class Scene {
        final List<Mesh> meshes;
        final float centerX, centerY, centerZ, scale;
        final float portraitCenterY;
        Scene(List<Mesh> meshes, float cx, float cy, float cz, float scale, float portraitCenterY) {
            this.meshes = meshes;
            centerX = cx; centerY = cy; centerZ = cz; this.scale = scale;
            this.portraitCenterY = portraitCenterY;
        }
    }

    private static final Object SCENE_CACHE_LOCK = new Object();
    private static String cachedSceneKey;
    private static Scene cachedScene;

    private static Scene loadCachedScene(Context context, CarlPlayerProfile.Profile profile)
            throws Exception {
        File gameDir = CarlInstances.gameDir(context);
        String key = gameDir.getCanonicalPath() + "|" + profile.worldFileName
                + "|" + profile.skinParts.toString() + "|" + profile.equippedItems.toString();
        synchronized (SCENE_CACHE_LOCK) {
            if (key.equals(cachedSceneKey) && cachedScene != null) return cachedScene;
            Scene loaded = new SceneLoader(new AssetStore(gameDir), profile).load();
            cachedSceneKey = key;
            cachedScene = loaded;
            return loaded;
        }
    }

    private static final class Mesh {
        final String textureKey;
        final Bitmap bitmap;
        final int vertexCount;
        final FloatBuffer vertexBuffer;
        Mesh(String textureKey, Bitmap bitmap, float[] vertices) {
            this.textureKey = textureKey;
            this.bitmap = bitmap;
            this.vertexCount = vertices.length / 8;
            this.vertexBuffer = ByteBuffer.allocateDirect(vertices.length * Float.BYTES)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            this.vertexBuffer.put(vertices).position(0);
        }
    }

    private static final class MeshBucket {
        final String key;
        final Bitmap bitmap;
        final ArrayList<Float> values = new ArrayList<>();
        MeshBucket(String key, Bitmap bitmap) { this.key = key; this.bitmap = bitmap; }
        void vertex(float x, float y, float z, float u, float v,
                    float nx, float ny, float nz) {
            values.add(x); values.add(y); values.add(z);
            values.add(u); values.add(v);
            values.add(nx); values.add(ny); values.add(nz);
        }
        float[] toArray() {
            float[] output = new float[values.size()];
            for (int i = 0; i < values.size(); i++) output[i] = values.get(i);
            return output;
        }
    }

    private static final class Bounds {
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        void add(float x, float y, float z) {
            minX = Math.min(minX, x); minY = Math.min(minY, y); minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); maxZ = Math.max(maxZ, z);
        }
        boolean valid() { return minX != Float.MAX_VALUE; }
    }

    private static final class AssetStore {
        private final File gameDir;
        private final File assetsDir;
        private final List<File> archives = new ArrayList<>();
        private final Map<String, byte[]> bytesCache = new HashMap<>();
        private final Map<String, Bitmap> bitmapCache = new HashMap<>();

        AssetStore(File gameDir) throws IOException {
            this.gameDir = gameDir;
            this.assetsDir = new File(gameDir, "assets");
            collectArchives(assetsDir, 0);
            collectArchives(gameDir, 0);
        }

        private void collectArchives(File directory, int depth) {
            if (directory == null || depth > 1 || !directory.isDirectory()) return;
            File[] files = directory.listFiles();
            if (files == null) return;
            for (File file : files) {
                if (file.isFile() && file.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    if (!archives.contains(file)) archives.add(file);
                } else if (file.isDirectory() && depth == 0
                        && ("game".equalsIgnoreCase(file.getName())
                        || "assets".equalsIgnoreCase(file.getName()))) {
                    collectArchives(file, depth + 1);
                }
            }
        }

        JSONObject readJson(String kind, String value) throws IOException {
            byte[] data = read(kind, value, ".json");
            if (data == null) return null;
            try {
                return CarlJson5.parseObject(data);
            } catch (Exception e) {
                throw new IOException("JSON/JSON5 inválido em " + kind + ":" + value
                        + " — " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), e);
            }
        }

        JSONArray readJsonArray(String kind, String value) throws IOException {
            byte[] data = read(kind, value, ".json");
            if (data == null) return null;
            try { return CarlJson5.parseArray(data); }
            catch (Exception e) { throw new IOException("JSON/JSON5 inválido em " + kind + ":" + value, e); }
        }

        Bitmap readTexture(String value) throws IOException {
            if (value == null || value.trim().isEmpty()) return null;
            String cacheKey = value.toLowerCase(Locale.ROOT);
            Bitmap cached = bitmapCache.get(cacheKey);
            if (cached != null && !cached.isRecycled()) return cached;
            byte[] data = read("textures", value, ".png");
            if (data == null) return null;
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bitmap != null) bitmapCache.put(cacheKey, bitmap);
            return bitmap;
        }

        private byte[] read(String kind, String rawValue, String extension) throws IOException {
            String value = rawValue == null ? "" : rawValue.trim().replace('\\', '/');
            if (value.isEmpty() || value.contains("..")) return null;
            String domain = "game";
            int colon = value.indexOf(':');
            if (colon > 0) {
                domain = value.substring(0, colon);
                value = value.substring(colon + 1);
            }
            value = value.replaceFirst("^/+", "");
            value = value.replaceFirst("^(shapes|textures|entities)/", "");
            if (!value.toLowerCase(Locale.ROOT).endsWith(extension)) value += extension;
            String cacheKey = domain + "/" + kind + "/" + value;
            if (bytesCache.containsKey(cacheKey)) return bytesCache.get(cacheKey);

            String[] candidates = {
                    "assets/" + domain + "/" + kind + "/" + value,
                    "assets/" + kind + "/" + value,
                    domain + "/" + kind + "/" + value,
                    kind + "/" + value
            };
            for (String candidate : candidates) {
                File direct = new File(gameDir, candidate);
                if (!direct.isFile() && assetsDir.isDirectory()) direct = new File(assetsDir, candidate.replaceFirst("^assets/", ""));
                if (direct.isFile()) {
                    byte[] bytes = readFile(direct);
                    bytesCache.put(cacheKey, bytes);
                    return bytes;
                }
            }

            for (File archive : archives) {
                try (ZipFile zip = new ZipFile(archive)) {
                    for (String candidate : candidates) {
                        ZipEntry entry = zip.getEntry(candidate);
                        if (entry == null) entry = zip.getEntry(candidate.replaceFirst("^assets/", ""));
                        if (entry != null && !entry.isDirectory()) {
                            try (java.io.InputStream input = zip.getInputStream(entry);
                                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                                byte[] buffer = new byte[8192];
                                int count;
                                while ((count = input.read(buffer)) != -1) {
                                    output.write(buffer, 0, count);
                                    if (output.size() > 16 * 1024 * 1024) {
                                        throw new IOException("Asset muito grande: " + value);
                                    }
                                }
                                byte[] bytes = output.toByteArray();
                                bytesCache.put(cacheKey, bytes);
                                return bytes;
                            }
                        }
                    }
                } catch (IOException ignored) {
                    // Continue with the next asset pack; one invalid mod ZIP must not hide vanilla assets.
                }
            }
            bytesCache.put(cacheKey, null);
            return null;
        }

        private static byte[] readFile(File file) throws IOException {
            try (FileInputStream input = new FileInputStream(file);
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    if (output.size() > 16 * 1024 * 1024) throw new IOException("Asset muito grande: " + file.getName());
                }
                return output.toByteArray();
            }
        }
    }

    private static final class SceneLoader {
        private final AssetStore store;
        private final CarlPlayerProfile.Profile profile;
        private final Map<String, Bitmap> bitmaps = new HashMap<>();
        private final Map<String, MeshBucket> buckets = new HashMap<>();
        private final Map<String, float[]> anchors = new HashMap<>();
        private final Set<String> disabledElements = new HashSet<>();
        private final Bounds bounds = new Bounds();
        private String mainTextureKey = "seraph";

        // Ported from the official VSMC2 ShapeTesselator: face order, vertex
        // winding and UV corners must stay together to preserve the Seraph atlas.
        private static final int[] VSMC_CUBE_VERTICES = {
                -1,-1,-1,  -1, 1,-1,   1, 1,-1,   1,-1,-1,
                 1,-1,-1,   1, 1,-1,   1, 1, 1,   1,-1, 1,
                -1,-1, 1,   1,-1, 1,   1, 1, 1,  -1, 1, 1,
                -1,-1,-1,  -1,-1, 1,  -1, 1, 1,  -1, 1,-1,
                -1, 1,-1,  -1, 1, 1,   1, 1, 1,   1, 1,-1,
                -1,-1,-1,   1,-1,-1,   1,-1, 1,  -1,-1, 1
        };
        private static final int[] VSMC_CUBE_UV = {
                1,0, 1,1, 0,1, 0,0,
                1,0, 1,1, 0,1, 0,0,
                0,0, 1,0, 1,1, 0,1,
                0,0, 1,0, 1,1, 0,1,
                0,1, 0,0, 1,0, 1,1,
                1,1, 0,1, 0,0, 1,0
        };
        private static final int[] VSMC_TRIANGLES = {0, 2, 1, 0, 3, 2};
        private Bitmap mainTexture;
        private boolean useSlotPrefix;

        SceneLoader(AssetStore store, CarlPlayerProfile.Profile profile) {
            this.store = store;
            this.profile = profile;
        }

        Scene load() throws Exception {
            JSONObject player = store.readJson("entities", "humanoid/player");
            if (player == null) throw new IOException("assets/game/entities/humanoid/player.json não encontrado");
            JSONObject client = player.optJSONObject("client");
            if (client == null) client = player;
            JSONObject attributes = player.optJSONObject("attributes");
            if (attributes == null) attributes = new JSONObject();
            useSlotPrefix = attributes.optBoolean("useSlotPrefix", false);

            JSONObject shapeSpec = client.optJSONObject("shape");
            if (shapeSpec == null) shapeSpec = player.optJSONObject("shape");
            String baseShapePath = compositeBase(shapeSpec);
            if (baseShapePath.isEmpty()) baseShapePath = "entity/humanoid/seraph-faceless";
            JSONObject baseShape = store.readJson("shapes", baseShapePath);
            if (baseShape == null) {
                throw new IOException("Modelo base não encontrado: " + baseShapePath + ".json");
            }

            mainTextureKey = attributes.optString("skinBaseTextureKey", "seraph");
            JSONObject entityTextures = client.optJSONObject("textures");
            if (entityTextures == null) entityTextures = player.optJSONObject("textures");
            Map<String, String> entityTexturePaths = readEntityTexturePaths(entityTextures, client, player);
            mainTexture = findMainTexture(entityTexturePaths, mainTextureKey, baseShape);
            if (mainTexture == null) {
                throw new IOException("Textura base do Seraph não encontrada em assets/game/textures");
            }
            registerSeraphTextureAliases();

            JSONArray parts = mergeSkinnableParts(attributes.optJSONArray("skinnableParts"),
                    store.readJsonArray("config", "seraphskinnableparts"));
            collectDisabledElements(parts);
            collectWornGearDisabledElements();
            applyTextureParts(parts, entityTexturePaths);
            applyWornSkinTextures();
            JSONObject shapeTextures = baseShape.optJSONObject("textures");
            float[] playerShapeTransform = createPlayerShapeTransform(shapeSpec);
            addShape(baseShape, playerShapeTransform, entityTexturePaths, shapeTextures, true);

            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part == null) continue;
                String type = part.optString("type", "shape");
                if (!"shape".equalsIgnoreCase(type)) continue;
                String partCode = part.optString("code", "");
                String selected = profile.skinParts.get(partCode);
                if (selected == null || selected.trim().isEmpty()
                        || "none".equalsIgnoreCase(selected) || "null".equalsIgnoreCase(selected)) continue;
                JSONObject variant = findVariant(part.optJSONArray("variants"), selected);
                if (variant == null) continue;
                JSONObject shapeSource = variant.optJSONObject("shape");
                if (shapeSource == null) shapeSource = part.optJSONObject("shapeTemplate");
                if (shapeSource == null) continue;
                String partShapePath = resolveSkinTemplate(compositeBase(shapeSource), selected, parts);
                if (partShapePath.isEmpty()) continue;
                JSONObject partShape = store.readJson("shapes", partShapePath);
                if (partShape == null) continue;

                // EntityBehaviorExtraSkinnable calls SubclassForStepParenting("skinpart-")
                // and then Shape.StepParentShape(partShape). It does not apply a
                // separate stepParentElementTo transform: each shape element must
                // attach through its own StepParentName, exactly like vanilla.
                JSONObject rawPartTextures = partShape.optJSONObject("textures");
                JSONObject prefixedPartTextures = new JSONObject();
                Map<String, String> partTexturePaths = new HashMap<>(entityTexturePaths);
                if (rawPartTextures != null) {
                    copyTextureMembersWithPrefix(rawPartTextures, prefixedPartTextures, "skinpart-");
                    addTexturePaths(partTexturePaths, rawPartTextures, "skinpart-", selected, "", "default");
                }
                addShape(partShape, identity(), partTexturePaths, prefixedPartTextures,
                        false, true, "skinpart-");
            }

            addWornGear(entityTexturePaths);

            List<Mesh> meshes = new ArrayList<>();
            for (MeshBucket bucket : buckets.values()) {
                float[] values = bucket.toArray();
                if (values.length > 0) meshes.add(new Mesh(bucket.key, bucket.bitmap, values));
            }
            if (meshes.isEmpty() || !bounds.valid()) {
                throw new IOException("O modelo Seraph foi lido, mas não gerou geometria");
            }
            float width = bounds.maxX - bounds.minX;
            float height = bounds.maxY - bounds.minY;
            float depth = bounds.maxZ - bounds.minZ;
            float largest = Math.max(height, Math.max(width, depth));
            float scale = largest <= 0.001f ? 1f : 1.85f / largest;
            float centerX = (bounds.minX + bounds.maxX) * 0.5f;
            float centerY = (bounds.minY + bounds.maxY) * 0.5f;
            float centerZ = (bounds.minZ + bounds.maxZ) * 0.5f;
            // The small sidebar portrait is framed around the face and upper torso.
            float portraitCenterY = bounds.minY + height * 0.80f;
            return new Scene(meshes, centerX, centerY, centerZ, scale, portraitCenterY);
        }


        private void registerSeraphTextureAliases() throws IOException {
            // The selected body/underwear layers are applied later using the
            // exact TextureTarget and TextureRenderTo metadata from skinnableParts.
            // The stock Seraph shapes reference these exact texture keys:
            // #seraph/#skin for the body, #eye for eye/face details and #hair for hair.
            bitmaps.put("main:" + mainTextureKey, mainTexture);
            bitmaps.put("key:" + mainTextureKey, mainTexture);
            bitmaps.put("key:seraph", mainTexture);
            bitmaps.put("key:skin", mainTexture);
            bitmaps.put("key:skinpart-" + mainTextureKey, mainTexture);

            String eyeColor = profile.skinParts.get("eyecolor");
            if (eyeColor == null || eyeColor.isEmpty() || "none".equalsIgnoreCase(eyeColor)) {
                eyeColor = "azure";
            }
            Bitmap eyeTexture = store.readTexture(
                    "entity/humanoid/seraphskinparts/eyes/" + eyeColor);
            if (eyeTexture != null) {
                bitmaps.put("key:eye", eyeTexture);
                bitmaps.put("key:skinpart-eye", eyeTexture);
            }

            String hairColor = profile.skinParts.get("haircolor");
            if (hairColor == null || hairColor.isEmpty() || "none".equalsIgnoreCase(hairColor)) {
                hairColor = "lightgray";
            }
            Bitmap hairTexture = store.readTexture(
                    "entity/humanoid/seraphskinparts/hair/" + hairColor);
            if (hairTexture != null) {
                bitmaps.put("key:hair", hairTexture);
                bitmaps.put("key:skinpart-hair", hairTexture);
            }

        }

        private JSONArray mergeSkinnableParts(JSONArray baseParts, JSONArray additions) throws Exception {
            JSONArray merged = new JSONArray();
            Map<String, Integer> positions = new HashMap<>();
            if (baseParts != null) for (int i = 0; i < baseParts.length(); i++) {
                JSONObject part = baseParts.optJSONObject(i);
                if (part == null) continue;
                JSONObject copy = new JSONObject(part.toString());
                String code = copy.optString("code", "");
                if (!code.isEmpty()) positions.put(code, merged.length());
                merged.put(copy);
            }
            if (additions == null) return merged;
            for (int i = 0; i < additions.length(); i++) {
                JSONObject extra = additions.optJSONObject(i);
                if (extra == null) continue;
                String code = extra.optString("code", "");
                Integer index = positions.get(code);
                if (index == null) {
                    JSONObject copy = new JSONObject(extra.toString());
                    if (!code.isEmpty()) positions.put(code, merged.length());
                    merged.put(copy);
                    continue;
                }
                JSONObject existing = merged.optJSONObject(index);
                JSONArray combined = new JSONArray();
                JSONArray baseVariants = existing.optJSONArray("variants");
                JSONArray addedVariants = extra.optJSONArray("variants");
                if (baseVariants != null) for (int n = 0; n < baseVariants.length(); n++) combined.put(baseVariants.opt(n));
                if (addedVariants != null) for (int n = 0; n < addedVariants.length(); n++) {
                    JSONObject candidate = addedVariants.optJSONObject(n);
                    if (candidate == null) continue;
                    String candidateCode = candidate.optString("code", "");
                    boolean duplicate = false;
                    for (int p = 0; p < combined.length(); p++) {
                        JSONObject known = combined.optJSONObject(p);
                        if (known != null && candidateCode.equals(known.optString("code", ""))) {
                            duplicate = true;
                            break;
                        }
                    }
                    if (!duplicate) combined.put(candidate);
                }
                existing.put("variants", combined);
            }
            return merged;
        }

        private String resolveSkinTemplate(String template, String code, JSONArray parts) {
            if (template == null) return "";
            String result = template.replace("{code}", code == null ? "" : code);
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part == null) continue;
                String partCode = part.optString("code", "");
                String placeholder = "{" + partCode + "}";
                if (partCode.isEmpty() || !result.contains(placeholder)) continue;
                String selected = profile.skinParts.get(partCode);
                if (selected == null || selected.isEmpty()) {
                    JSONArray variants = part.optJSONArray("variants");
                    JSONObject first = variants == null ? null : variants.optJSONObject(0);
                    if (first != null) selected = first.optString("code", "");
                }
                if (selected != null && !selected.isEmpty()) result = result.replace(placeholder, selected);
            }
            return result;
        }


        private void collectWornGearDisabledElements() throws IOException {
            if (profile.equippedItems == null) return;
            for (CarlPlayerProfile.EquippedItem worn : profile.equippedItems) {
                if (worn.itemClass != 1 || worn.code == null || worn.code.isEmpty()) continue;
                JSONObject item = store.readJson("itemtypes", worn.code);
                JSONObject attrs = item == null ? null : item.optJSONObject("attributes");
                JSONObject attachable = attrs == null ? null : attrs.optJSONObject("attachableToEntity");
                JSONArray disabled = attachable == null ? null : attachable.optJSONArray("disableElements");
                if (disabled == null && attrs != null) disabled = attrs.optJSONArray("disableElements");
                if (disabled != null) for (int n = 0; n < disabled.length(); n++) {
                    String name = disabled.optString(n, "");
                    if (!name.isEmpty()) disabledElements.add(name.toLowerCase(Locale.ROOT));
                }

                // BehaviorContainer applies KeepElements after DisableElements so
                // one wearable can preserve a body element covered by another.
                JSONArray keep = attachable == null ? null : attachable.optJSONArray("keepElements");
                if (keep == null && attrs != null) keep = attrs.optJSONArray("keepElements");
                if (keep != null) for (int n = 0; n < keep.length(); n++) {
                    String name = keep.optString(n, "");
                    if (!name.isEmpty()) disabledElements.remove(name.toLowerCase(Locale.ROOT));
                }
            }
        }

        private void applyWornSkinTextures() throws IOException {
            if (profile.equippedItems == null || profile.equippedItems.isEmpty() || mainTexture == null) return;
            int[] order = {3, 4, 2, 11, 9, 1, 7, 6, 0, 5, 10, 8};
            Bitmap composed = mainTexture;
            boolean changed = false;
            Paint paint = new Paint();
            paint.setFilterBitmap(false);

            for (int slotId : order) {
                for (CarlPlayerProfile.EquippedItem worn : profile.equippedItems) {
                    if (worn.slotId != slotId || worn.itemClass != 1
                            || worn.code == null || worn.code.isEmpty()) continue;
                    JSONObject item = store.readJson("itemtypes", worn.code);
                    JSONObject attrs = item == null ? null : item.optJSONObject("attributes");
                    if (attrs == null || !attrs.optBoolean("renderOntoSkin", false)) continue;

                    // Vanilla uses Item.FirstTexture, not the attachable shape texture map,
                    // then copies that texture over the player's skin atlas from the origin.
                    String path = firstWearableTexture(item.optJSONObject("textures"));
                    if (path.isEmpty()) continue;
                    path = resolveWearablePath(path, worn.shapeVariant, worn.textureVariant, "default");
                    Bitmap overlay = store.readTexture(path);
                    if (overlay == null) continue;

                    if (!changed) composed = copyBitmap(composed);
                    Canvas canvas = new Canvas(composed);
                    canvas.drawBitmap(overlay, 0f, 0f, paint);
                    changed = true;
                }
            }
            if (changed) {
                mainTexture = composed;
                bitmaps.put("main:" + mainTextureKey, composed);
                bitmaps.put("key:" + mainTextureKey, composed);
                bitmaps.put("key:seraph", composed);
                bitmaps.put("key:skin", composed);
                bitmaps.put("key:skinpart-" + mainTextureKey, composed);
            }
        }

        private void addWornGear(Map<String, String> entityTexturePaths) throws Exception {
            if (profile.equippedItems == null || profile.equippedItems.isEmpty()) return;
            final String slotCode = "default";

            for (CarlPlayerProfile.EquippedItem worn : profile.equippedItems) {
                if (worn.itemClass != 1 || worn.code == null || worn.code.isEmpty()) continue;
                JSONObject item = store.readJson("itemtypes", worn.code);
                if (item == null) continue;
                JSONObject attrs = item.optJSONObject("attributes");
                JSONObject attachable = attrs == null ? null : attrs.optJSONObject("attachableToEntity");
                String shapeVariant = worn.shapeVariant == null ? "" : worn.shapeVariant;
                String textureVariant = worn.textureVariant == null ? "" : worn.textureVariant;

                JSONObject shapeSource = resolveAttachedShape(attachable, shapeVariant, slotCode);
                if (shapeSource == null) shapeSource = item.optJSONObject("shape");
                String shapePath = resolveWearablePath(compositeBase(shapeSource),
                        shapeVariant, textureVariant, slotCode);
                if (shapePath.isEmpty()) continue;

                JSONObject shape = store.readJson("shapes", shapePath);
                if (shape == null) continue;

                JSONObject itemTextures = item.optJSONObject("textures");
                JSONObject attachedTextures = resolveAttachedTextures(attachable, shapeVariant, slotCode);

                String prefix = attachable == null ? "" : attachable.optString("texturePrefixCode", "");
                if (useSlotPrefix) prefix = prefix.isEmpty() ? slotCode : prefix + "-" + slotCode;

                JSONObject combinedTextures = new JSONObject();
                JSONObject shapeTextures = shape.optJSONObject("textures");
                if (shapeTextures != null) copyResolvedTextureMembersWithPrefix(
                        shapeTextures, combinedTextures, prefix, shapeVariant, textureVariant, slotCode);
                // IAttachableToEntity.CollectTexturesFromCollectible() gives item
                // textures precedence over the shape's own texture table.
                if (itemTextures != null) copyResolvedTextureMembersWithPrefix(
                        itemTextures, combinedTextures, prefix, shapeVariant, textureVariant, slotCode);
                // GetAttachedTextures() is applied after the collectible textures
                // and therefore has the final word for matching texture codes.
                if (attachedTextures != null) copyResolvedTextureMembersWithPrefix(
                        attachedTextures, combinedTextures, prefix, shapeVariant, textureVariant, slotCode);

                Map<String, String> gearPaths = new HashMap<>(entityTexturePaths);
                addTexturePaths(gearPaths, shapeTextures, prefix, shapeVariant, textureVariant, slotCode);
                addTexturePaths(gearPaths, itemTextures, prefix, shapeVariant, textureVariant, slotCode);
                addTexturePaths(gearPaths, attachedTextures, prefix, shapeVariant, textureVariant, slotCode);

                JSONArray ignoredElements = shapeSource == null ? null : shapeSource.optJSONArray("ignoreElements");
                removeIgnoredElements(shape, ignoredElements);
                addShape(shape, identity(), gearPaths, combinedTextures,
                        false, true, prefix);

                // CompositeShape overlays are additional wearable meshes and use the
                // same slot prefix and attachment rules as the base garment.
                JSONArray overlays = shapeSource == null ? null : shapeSource.optJSONArray("overlays");
                if (overlays != null) {
                    for (int i = 0; i < overlays.length(); i++) {
                        JSONObject overlayDef = overlays.optJSONObject(i);
                        if (overlayDef == null) continue;
                        String overlayPath = resolveWearablePath(compositeBase(overlayDef),
                                shapeVariant, textureVariant, slotCode);
                        if (overlayPath.isEmpty()) continue;
                        JSONObject overlayShape = store.readJson("shapes", overlayPath);
                        if (overlayShape == null) continue;
                        JSONObject overlayTextures = new JSONObject();
                        JSONObject overlayShapeTextures = overlayShape.optJSONObject("textures");
                        if (overlayShapeTextures != null) copyResolvedTextureMembersWithPrefix(
                                overlayShapeTextures, overlayTextures, prefix, shapeVariant, textureVariant, slotCode);
                        if (itemTextures != null) copyResolvedTextureMembersWithPrefix(
                                itemTextures, overlayTextures, prefix, shapeVariant, textureVariant, slotCode);
                        if (attachedTextures != null) copyResolvedTextureMembersWithPrefix(
                                attachedTextures, overlayTextures, prefix, shapeVariant, textureVariant, slotCode);
                        if (overlayDef.optJSONArray("ignoreElements") != null) {
                            removeIgnoredElements(overlayShape, overlayDef.optJSONArray("ignoreElements"));
                        }
                        addShape(overlayShape, identity(), gearPaths, overlayTextures,
                                false, true, prefix);
                    }
                }
            }
        }

        private JSONObject resolveAttachedShape(JSONObject attachable, String variant, String slotCode) {
            if (attachable == null) return null;
            if (variant != null && !variant.isEmpty()) {
                JSONObject byVariantBySlot = attachable.optJSONObject("attachedShapeByVariantBySlotCode");
                JSONObject slotVariants = findWildcardObject(byVariantBySlot, slotCode);
                JSONObject selected = findWildcardObject(slotVariants, variant);
                if (selected != null) return selected;

                selected = findWildcardObject(attachable.optJSONObject("attachedShapeByVariant"), variant);
                if (selected != null) return selected;
            }

            JSONObject selected = findWildcardObject(
                    attachable.optJSONObject("attachedShapeBySlotCode"), slotCode);
            if (selected != null) return selected;

            return attachable.optJSONObject("attachedShape");
        }

        private JSONObject resolveAttachedTextures(JSONObject attachable, String variant, String slotCode) {
            if (attachable == null) return null;
            if (variant != null && !variant.isEmpty()) {
                JSONObject byVariantBySlot = attachable.optJSONObject("attachedTexturesByVariantBySlotCode");
                JSONObject slotVariants = findWildcardObject(byVariantBySlot, slotCode);
                JSONObject selected = findWildcardObject(slotVariants, variant);
                if (selected != null) return selected;

                selected = findWildcardObject(attachable.optJSONObject("attachedTexturesByVariant"), variant);
                if (selected != null) return selected;
            }

            JSONObject selected = findWildcardObject(
                    attachable.optJSONObject("attachedTexturesBySlotCode"), slotCode);
            if (selected != null) return selected;

            return attachable.optJSONObject("attachedTextures");
        }

        private static JSONObject findWildcardObject(JSONObject object, String value) {
            if (object == null || value == null) return null;
            JSONObject exact = object.optJSONObject(value);
            if (exact != null) return exact;
            JSONArray names = object.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String pattern = names.optString(i, "");
                if (matchesWildcard(pattern, value)) return object.optJSONObject(pattern);
            }
            return null;
        }

        private static boolean matchesWildcard(String pattern, String value) {
            if (pattern == null || pattern.isEmpty() || value == null) return false;
            if ("*".equals(pattern)) return true;
            if (pattern.equals(value)) return true;
            StringBuilder regex = new StringBuilder("^");
            for (int i = 0; i < pattern.length(); i++) {
                char ch = pattern.charAt(i);
                if (ch == '*') regex.append(".*");
                else if (ch == '?') regex.append('.');
                else {
                    if ("\\\\.^$|()[]{}+".indexOf(ch) >= 0) regex.append('\\');
                    regex.append(ch);
                }
            }
            return value.matches(regex.append('$').toString());
        }

        private static void addTexturePaths(Map<String, String> target, JSONObject textures,
                                             String prefix, String shapeVariant,
                                             String textureVariant, String slotCode) {
            if (textures == null) return;
            JSONArray names = textures.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String key = names.optString(i, "");
                if (key.isEmpty()) continue;
                String path = resolveWearablePath(texturePath(textures.opt(key)),
                        shapeVariant, textureVariant, slotCode);
                if (!path.isEmpty()) target.put((prefix == null ? "" : prefix) + key, path);
            }
        }

        private static void removeIgnoredElements(JSONObject shape, JSONArray ignored) throws org.json.JSONException {
            if (shape == null || ignored == null || ignored.length() == 0) return;
            Set<String> names = new HashSet<>();
            for (int i = 0; i < ignored.length(); i++) {
                String name = ignored.optString(i, "");
                if (!name.isEmpty()) names.add(name.toLowerCase(Locale.ROOT));
            }
            removeIgnoredElementsRecursive(shape.optJSONArray("elements"), names);
        }

        private static void removeIgnoredElementsRecursive(JSONArray elements, Set<String> ignored)
                throws org.json.JSONException {
            if (elements == null || ignored.isEmpty()) return;
            for (int i = elements.length() - 1; i >= 0; i--) {
                JSONObject element = elements.optJSONObject(i);
                if (element == null) continue;
                String name = element.optString("name", element.optString("Name", ""));
                if (!name.isEmpty() && ignored.contains(name.toLowerCase(Locale.ROOT))) {
                    elements.remove(i);
                    continue;
                }
                removeIgnoredElementsRecursive(element.optJSONArray("children"), ignored);
            }
        }

        private static float[] createPlayerShapeTransform(JSONObject shapeSpec) {
            JSONObject shape = shapeSpec == null ? new JSONObject() : shapeSpec;
            float[] composite = identity();
            Matrix.translateM(composite, 0,
                    (float) shape.optDouble("offsetX", 0),
                    (float) shape.optDouble("offsetY", 0),
                    (float) shape.optDouble("offsetZ", 0));
            Matrix.translateM(composite, 0, 0.5f, 0.5f, 0.5f);
            Matrix.rotateM(composite, 0, (float) shape.optDouble("rotateX", 0), 1f, 0f, 0f);
            Matrix.rotateM(composite, 0, (float) shape.optDouble("rotateY", 0), 0f, 1f, 0f);
            Matrix.rotateM(composite, 0, (float) shape.optDouble("rotateZ", 0), 0f, 0f, 1f);
            Matrix.translateM(composite, 0, -0.5f, -0.5f, -0.5f);

            // VSMC2 mirrors Z in ShapeElementGameObject. Since this renderer
            // builds vertices in unflipped local space, only the outer Z flip
            // remains; the in-world player renderer's extra +90° yaw is absent.
            float[] flipZ = identity();
            Matrix.scaleM(flipZ, 0, 1f, 1f, -1f);
            float[] result = new float[16];
            Matrix.multiplyMM(result, 0, flipZ, 0, composite, 0);
            return result;
        }


        private static void copyResolvedTextureMembersWithPrefix(JSONObject source, JSONObject target,
                                                                      String prefix, String shapeVariant,
                                                                      String textureVariant, String slotCode)
                throws org.json.JSONException {
            if (source == null || target == null) return;
            JSONArray names = source.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String key = names.optString(i, "");
                if (key.isEmpty()) continue;
                Object value = source.opt(key);
                String rawPath = texturePath(value);
                if (rawPath.isEmpty()) {
                    target.put((prefix == null ? "" : prefix) + key, value);
                    continue;
                }
                String resolved = resolveWearablePath(rawPath, shapeVariant, textureVariant, slotCode);
                target.put((prefix == null ? "" : prefix) + key, resolved);
            }
        }

        private static void copyTextureMembersWithPrefix(JSONObject source, JSONObject target,
                                                          String prefix) throws org.json.JSONException {
            JSONArray names = source.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String key = names.optString(i, "");
                if (!key.isEmpty()) target.put((prefix == null ? "" : prefix) + key, source.opt(key));
            }
        }

        private static String firstWearableTexture(JSONObject textures) {
            if (textures == null) return "";
            JSONArray names = textures.names();
            if (names == null || names.length() == 0) return "";
            return texturePath(textures.opt(names.optString(0, "")));
        }

        private static String resolveWearablePath(String path, String shapeVariant, String textureVariant) {
            return resolveWearablePath(path, shapeVariant, textureVariant, "default");
        }

        private static String resolveWearablePath(String path, String shapeVariant,
                                                  String textureVariant, String slotCode) {
            if (path == null) return "";
            String result = path;
            if (shapeVariant != null) result = result.replace("{variant}", shapeVariant)
                    .replace("{shapevariant}", shapeVariant).replace("{shapeVariant}", shapeVariant);
            if (textureVariant != null) result = result.replace("{additionalvariant}", textureVariant)
                    .replace("{texturevariant}", textureVariant).replace("{textureVariant}", textureVariant);
            if (slotCode != null) result = result.replace("{slot}", slotCode)
                    .replace("{Slot}", slotCode).replace("{slotcode}", slotCode)
                    .replace("{slotCode}", slotCode);
            return result;
        }

        private Map<String, String> readEntityTexturePaths(JSONObject textures,
                                                            JSONObject client, JSONObject player) {
            Map<String, String> result = new HashMap<>();
            if (textures != null) {
                JSONArray names = textures.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String name = names.optString(i, "");
                        String path = compositeBase(textures.opt(name));
                        if (!name.isEmpty() && !path.isEmpty()) result.put(name, path);
                    }
                }
            }
            String defaultTexture = compositeBase(client.opt("texture"));
            if (defaultTexture.isEmpty()) defaultTexture = compositeBase(player.opt("texture"));
            if (!defaultTexture.isEmpty()) result.put("all", defaultTexture);
            return result;
        }

        private Bitmap findMainTexture(Map<String, String> paths, String key, JSONObject shape) throws IOException {
            String path = paths.get(key);
            if (path == null || path.isEmpty()) path = paths.get("all");
            if (path == null || path.isEmpty()) {
                JSONObject shapeMap = shape.optJSONObject("textures");
                if (shapeMap != null) path = texturePath(shapeMap.opt(key));
                if ((path == null || path.isEmpty()) && shapeMap != null) {
                    JSONArray names = shapeMap.names();
                    if (names != null && names.length() > 0) path = texturePath(shapeMap.opt(names.optString(0)));
                }
            }
            if (path == null || path.isEmpty()) path = "entity/humanoid/player";
            Bitmap bitmap = store.readTexture(path);
            if (bitmap == null && !"entity/humanoid/player".equals(path)) {
                bitmap = store.readTexture("entity/humanoid/player");
            }
            return bitmap;
        }

        private void collectDisabledElements(JSONArray parts) {
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part == null) continue;
                String selected = profile.skinParts.get(part.optString("code", ""));
                if (selected == null || selected.isEmpty()
                        || "none".equalsIgnoreCase(selected) || "null".equalsIgnoreCase(selected)) continue;
                JSONArray disabled = part.optJSONArray("disableElements");
                if (disabled == null) continue;
                for (int n = 0; n < disabled.length(); n++) {
                    String name = disabled.optString(n, "");
                    if (!name.isEmpty()) disabledElements.add(name.toLowerCase(Locale.ROOT));
                }
            }
        }

        private void applyTextureParts(JSONArray parts, Map<String, String> entityTexturePaths) throws IOException {
            Map<String, Bitmap> composed = new HashMap<>();
            Paint paint = new Paint();
            paint.setFilterBitmap(false);

            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part == null || !"texture".equalsIgnoreCase(part.optString("type", ""))) continue;
                String code = part.optString("code", "");
                String selected = profile.skinParts.get(code);
                if (selected == null || selected.isEmpty()
                        || "none".equalsIgnoreCase(selected) || "null".equalsIgnoreCase(selected)) continue;

                JSONObject variant = findVariant(part.optJSONArray("variants"), selected);
                if (variant == null) continue;

                String templatePath = texturePath(part.opt("textureTemplate"));
                String overlayPath = templatePath.isEmpty()
                        ? texturePath(variant.opt("texture")) : templatePath;
                overlayPath = resolveSkinTemplate(overlayPath, selected, parts);
                if (overlayPath.isEmpty()) continue;
                Bitmap overlay = store.readTexture(overlayPath);
                if (overlay == null) continue;

                String target = part.optString("textureTarget", mainTextureKey).trim();
                if (target.isEmpty() || "null".equalsIgnoreCase(target)) target = mainTextureKey;

                if (!target.equals(mainTextureKey)) {
                    bitmaps.put("key:skinpart-" + target, overlay);
                    continue;
                }

                Bitmap base = composed.get(target);
                if (base == null) base = mainTexture;
                if (base == null) continue;

                Bitmap copy = copyBitmap(base);
                Canvas canvas = new Canvas(copy);
                int[] offset = intPair(part.opt("textureRenderTo"));
                canvas.drawBitmap(overlay, offset[0], offset[1], paint);
                composed.put(target, copy);
            }

            for (Map.Entry<String, Bitmap> entry : composed.entrySet()) {
                String target = entry.getKey();
                Bitmap result = entry.getValue();
                bitmaps.put("key:" + target, result);
                bitmaps.put("main:" + target, result);
                if (target.equals(mainTextureKey)) {
                    mainTexture = result;
                    bitmaps.put("key:" + mainTextureKey, result);
                    bitmaps.put("key:seraph", result);
                    bitmaps.put("key:skin", result);
                    bitmaps.put("key:skinpart-" + mainTextureKey, result);
                }
            }
        }

        private void addShape(JSONObject shape, float[] parentTransform,
                               Map<String, String> entityTexturePaths,
                               JSONObject shapeTextures, boolean recordAnchors) throws IOException {
            addShape(shape, parentTransform, entityTexturePaths, shapeTextures,
                    recordAnchors, false, "");
        }

        private void addShape(JSONObject shape, float[] parentTransform,
                              Map<String, String> entityTexturePaths,
                              JSONObject shapeTextures, boolean recordAnchors,
                              boolean rootRequiresStepParent, String texturePrefixCode) throws IOException {
            if (shape == null) return;
            int texWidth = Math.max(1, shape.optInt("textureWidth", 16));
            int texHeight = Math.max(1, shape.optInt("textureHeight", 16));
            JSONArray elements = shape.optJSONArray("elements");
            if (elements == null) elements = shape.optJSONArray("Elements");
            if (elements == null) return;
            for (int i = 0; i < elements.length(); i++) {
                JSONObject element = elements.optJSONObject(i);
                if (element != null) {
                    addElement(element, parentTransform, entityTexturePaths, shape,
                            shapeTextures, texWidth, texHeight, recordAnchors,
                            true, true, rootRequiresStepParent, texturePrefixCode);
                }
            }
        }

        private void addElement(JSONObject element, float[] parentTransform,
                                Map<String, String> entityTexturePaths, JSONObject shapeData,
                                JSONObject shapeTextures, int texWidth, int texHeight,
                                boolean recordAnchors, boolean isRoot, boolean parentAttached,
                                boolean rootRequiresStepParent, String texturePrefixCode) throws IOException {
            float[] from = floatArray(element.optJSONArray("from"), new float[]{0, 0, 0});
            float[] to = floatArray(element.optJSONArray("to"), new float[]{0, 0, 0});
            float[] origin = floatArray(element.optJSONArray("rotationOrigin"), new float[]{0, 0, 0});
            float[] size = new float[]{
                    (to[0] - from[0]) / 16f,
                    (to[1] - from[1]) / 16f,
                    (to[2] - from[2]) / 16f
            };
            float originX = origin[0] / 16f;
            float originY = origin[1] / 16f;
            float originZ = origin[2] / 16f;

            float[] local = identity();
            Matrix.translateM(local, 0, originX, originY, originZ);
            Matrix.rotateM(local, 0, (float) element.optDouble("rotationX", 0), 1f, 0f, 0f);
            Matrix.rotateM(local, 0, (float) element.optDouble("rotationY", 0), 0f, 1f, 0f);
            Matrix.rotateM(local, 0, (float) element.optDouble("rotationZ", 0), 0f, 0f, 1f);
            Matrix.scaleM(local, 0,
                    (float) element.optDouble("scaleX", 1),
                    (float) element.optDouble("scaleY", 1),
                    (float) element.optDouble("scaleZ", 1));
            Matrix.translateM(local, 0,
                    from[0] / 16f - originX,
                    from[1] / 16f - originY,
                    from[2] / 16f - originZ);

            String stepParentName = element.optString("stepParentName",
                    element.optString("StepParentName", ""));
            if ("null".equalsIgnoreCase(stepParentName)) stepParentName = "";
            boolean attached = parentAttached;
            float[] effectiveParent = parentTransform;
            if (!stepParentName.isEmpty()) {
                float[] attachment = anchors.get(stepParentName.toLowerCase(Locale.ROOT));
                if (attachment == null) {
                    attached = false;
                } else {
                    effectiveParent = attachment;
                }
            } else if (isRoot && rootRequiresStepParent) {
                // Vintage Story skips wearable root elements without a step parent.
                // Its children are only visible if they explicitly attach to a body element.
                attached = false;
            }

            float[] transform = new float[16];
            Matrix.multiplyMM(transform, 0, effectiveParent, 0, local, 0);
            String elementName = element.optString("name", element.optString("Name", ""));
            if (recordAnchors && !elementName.isEmpty()) {
                anchors.put(elementName.toLowerCase(Locale.ROOT), transform.clone());
            }
            if (recordAnchors && !elementName.isEmpty()
                    && disabledElements.contains(elementName.toLowerCase(Locale.ROOT))) {
                return;
            }

            if (attached) {
                JSONObject faces = element.optJSONObject("faces");
                if (faces == null) faces = element.optJSONObject("Faces");
                if (faces != null) {
                    for (String face : new String[]{"north", "south", "east", "west", "up", "down"}) {
                        JSONObject faceData = faces.optJSONObject(face);
                        if (faceData == null) continue;
                        if (!faceData.optBoolean("enabled", faceData.optBoolean("Enabled", true))) continue;

                        String rawTextureCode = faceData.optString("texture",
                                faceData.optString("Texture", ""));
                        String textureCode = prefixTextureCode(texturePrefixCode, rawTextureCode);
                        Bitmap texture = resolveFaceTexture(textureCode, shapeTextures, entityTexturePaths);
                        if (texture == null) continue;

                        String textureKey = textureKey(textureCode, shapeTextures, entityTexturePaths);
                        if (textureKey == null) textureKey = "texture-" + System.identityHashCode(texture);
                        MeshBucket bucket = buckets.get(textureKey);
                        if (bucket == null) {
                            bucket = new MeshBucket(textureKey, texture);
                            buckets.put(textureKey, bucket);
                        }
                        float[] uv = floatArray(faceData.optJSONArray("uv"),
                                floatArray(faceData.optJSONArray("Uv"), new float[]{0, 0, 16, 16}));
                        int[] dimensions = textureDimensions(shapeData, rawTextureCode,
                                texturePrefixCode, texWidth, texHeight);
                        addFace(bucket, face, size, uv, dimensions[0], dimensions[1],
                                (float) faceData.optDouble("rotation", faceData.optDouble("Rotation", 0)),
                                transform);
                    }
                }
            }

            JSONArray children = element.optJSONArray("children");
            if (children == null) children = element.optJSONArray("Children");
            if (children != null) {
                for (int i = 0; i < children.length(); i++) {
                    JSONObject child = children.optJSONObject(i);
                    if (child != null) {
                        addElement(child, transform, entityTexturePaths, shapeData,
                                shapeTextures, texWidth, texHeight, recordAnchors,
                                false, attached, rootRequiresStepParent, texturePrefixCode);
                    }
                }
            }
        }

        private static String prefixTextureCode(String prefix, String token) {
            if (token == null || token.isEmpty() || prefix == null || prefix.isEmpty()) return token;
            if (token.charAt(0) == '#') return "#" + prefix + token.substring(1);
            return prefix + token;
        }

        private static int[] textureDimensions(JSONObject shape, String textureCode,
                                                String texturePrefixCode,
                                                int fallbackWidth, int fallbackHeight) {
            JSONObject sizes = shape.optJSONObject("textureSizes");
            if (sizes != null && textureCode != null) {
                String raw = textureCode.startsWith("#") ? textureCode.substring(1) : textureCode;
                String prefix = texturePrefixCode == null ? "" : texturePrefixCode;
                Object value = null;
                if (!prefix.isEmpty()) value = sizes.opt(prefix + raw);
                if (value == null) value = sizes.opt(raw);
                if (value instanceof JSONArray) {
                    JSONArray array = (JSONArray) value;
                    if (array.length() >= 2) return new int[]{
                            Math.max(1, array.optInt(0, fallbackWidth)),
                            Math.max(1, array.optInt(1, fallbackHeight))};
                }
            }
            return new int[]{fallbackWidth, fallbackHeight};
        }

        private Bitmap resolveFaceTexture(String token, JSONObject shapeTextures,
                                          Map<String, String> entityTexturePaths) throws IOException {
            String code = token == null ? "" : (token.startsWith("#") ? token.substring(1) : token);
            Bitmap attached = bitmaps.get("key:" + code);
            if (attached != null) return attached;
            String path = resolveTexturePath(token, shapeTextures, entityTexturePaths);
            if ("$main".equals(path)) return mainTexture;
            if (path == null || path.isEmpty()) return mainTexture;
            if (path.startsWith("@key:")) return bitmaps.get("key:" + path.substring(5));
            Bitmap known = bitmaps.get(path);
            if (known != null) return known;
            Bitmap bitmap = store.readTexture(path);
            if (bitmap != null) bitmaps.put(path, bitmap);
            return bitmap == null ? mainTexture : bitmap;
        }

        private String textureKey(String token, JSONObject shapeTextures,
                                  Map<String, String> entityTexturePaths) {
            String path = resolveTexturePath(token, shapeTextures, entityTexturePaths);
            if ("$main".equals(path)) return "main:" + mainTextureKey;
            if (path != null && path.startsWith("@key:")) return path;
            return path == null || path.isEmpty() ? "main:" + mainTextureKey : path;
        }

        private String resolveTexturePath(String token, JSONObject shapeTextures,
                                          Map<String, String> entityTexturePaths) {
            if (token == null || token.isEmpty()) return "$main";
            String key = token.startsWith("#") ? token.substring(1) : token;
            if (bitmaps.containsKey("key:" + key)) return "@key:" + key;
            if ("all".equalsIgnoreCase(key)) return "$main";
            String path = shapeTextures == null ? "" : texturePath(shapeTextures.opt(key));
            if (!path.isEmpty()) {
                if (key.equals(mainTextureKey)) return "$main";
                return path;
            }
            path = entityTexturePaths.get(key);
            if (path != null && !path.isEmpty()) {
                if (key.equals(mainTextureKey)) return "$main";
                return path;
            }
            if (key.equals(mainTextureKey) || key.equals("seraph")) return "$main";
            return key.contains("/") ? key : "$main";
        }

        private static String compositeBase(Object value) {
            if (value instanceof String) return ((String) value).trim();
            if (value instanceof JSONObject) {
                JSONObject object = (JSONObject) value;
                String base = object.optString("base", "");
                if (base.isEmpty()) base = object.optString("Base", "");
                return base.trim();
            }
            return "";
        }

        private static String texturePath(Object value) {
            String path = compositeBase(value);
            if (path.isEmpty() && value instanceof String) path = ((String) value).trim();
            return path;
        }

        private static JSONObject findVariant(JSONArray variants, String selected) {
            if (variants == null || selected == null) return null;
            for (int i = 0; i < variants.length(); i++) {
                JSONObject variant = variants.optJSONObject(i);
                if (variant != null && selected.equals(variant.optString("code", ""))) return variant;
            }
            return null;
        }

        private static int[] intPair(Object value) {
            if (value instanceof JSONArray) {
                JSONArray array = (JSONArray) value;
                return new int[]{array.optInt(0, 0), array.optInt(1, 0)};
            }
            if (value instanceof JSONObject) {
                JSONObject object = (JSONObject) value;
                return new int[]{object.optInt("x", 0), object.optInt("y", 0)};
            }
            return new int[]{0, 0};
        }

        private static float[] floatArray(JSONArray array, float[] fallback) {
            if (array == null || array.length() < fallback.length) return fallback.clone();
            float[] values = new float[fallback.length];
            for (int i = 0; i < values.length; i++) {
                values[i] = (float) array.optDouble(i, fallback[i]);
            }
            return values;
        }

        private static float[] identity() {
            float[] matrix = new float[16];
            Matrix.setIdentityM(matrix, 0);
            return matrix;
        }

        private static void applyModelTransform(float[] parent, JSONObject data) {
            if (data == null) return;

            // Vintage Story ModelTransformNoDefaults stores its vectors as
            // {x,y,z} objects and applies T(translation) T(origin) Rx Ry Rz
            // S(scaleXYZ) T(-origin). A scalar "scale" multiplies all axes.
            float[] translation = vector3(data.opt("translation"), new float[]{0, 0, 0});
            float[] rotation = vector3(data.opt("rotation"), new float[]{0, 0, 0});
            float[] origin = vector3(data.opt("origin"), new float[]{0.5f, 0.5f, 0.5f});
            float[] scale = vector3(data.opt("scaleXYZ"), new float[]{1, 1, 1});
            float uniform = (float) data.optDouble("scale", 1);
            scale[0] *= uniform;
            scale[1] *= uniform;
            scale[2] *= uniform;

            Matrix.translateM(parent, 0, translation[0], translation[1], translation[2]);
            Matrix.translateM(parent, 0, origin[0], origin[1], origin[2]);
            Matrix.rotateM(parent, 0, rotation[0], 1f, 0f, 0f);
            Matrix.rotateM(parent, 0, rotation[1], 0f, 1f, 0f);
            Matrix.rotateM(parent, 0, rotation[2], 0f, 0f, 1f);
            Matrix.scaleM(parent, 0, scale[0], scale[1], scale[2]);
            Matrix.translateM(parent, 0, -origin[0], -origin[1], -origin[2]);
        }

        private static float[] vector3(Object value, float[] fallback) {
            if (value instanceof JSONArray) return floatArray((JSONArray) value, fallback);
            if (value instanceof JSONObject) {
                JSONObject object = (JSONObject) value;
                return new float[]{
                        (float) object.optDouble("x", fallback[0]),
                        (float) object.optDouble("y", fallback[1]),
                        (float) object.optDouble("z", fallback[2])
                };
            }
            return fallback.clone();
        }

        private static Bitmap copyBitmap(Bitmap source) {
            Bitmap.Config config = source.getConfig() == null ? Bitmap.Config.ARGB_8888 : source.getConfig();
            return source.copy(config, true);
        }

        private void addFace(MeshBucket bucket, String face, float[] size,
                             float[] uv, int textureWidth, int textureHeight,
                             float faceRotation, float[] transform) {
            int faceIndex;
            switch (face) {
                case "north": faceIndex = 0; break;
                case "east":  faceIndex = 1; break;
                case "south": faceIndex = 2; break;
                case "west":  faceIndex = 3; break;
                case "up":    faceIndex = 4; break;
                case "down":  faceIndex = 5; break;
                default: return;
            }

            float centerX = size[0] * 0.5f;
            float centerY = size[1] * 0.5f;
            float centerZ = size[2] * 0.5f;
            float[][] points = new float[4][3];
            for (int corner = 0; corner < 4; corner++) {
                int vertexOffset = faceIndex * 12 + corner * 3;
                float x = centerX + size[0] * VSMC_CUBE_VERTICES[vertexOffset] * 0.5f;
                float y = centerY + size[1] * VSMC_CUBE_VERTICES[vertexOffset + 1] * 0.5f;
                float z = centerZ + size[2] * VSMC_CUBE_VERTICES[vertexOffset + 2] * 0.5f;
                float[] transformed = new float[4];
                Matrix.multiplyMV(transformed, 0, transform, 0, new float[]{x, y, z, 1f}, 0);
                points[corner][0] = transformed[0];
                points[corner][1] = transformed[1];
                points[corner][2] = transformed[2];
            }

            int turns = ((int) (faceRotation / 90f)) % 4;
            if (turns < 0) turns += 4;
            float uStart = uv[0];
            float vStart = uv[3];
            float uSize = uv[2] - uv[0];
            float vSize = uv[1] - uv[3];

            // Same triangle winding as the official VSMC2 ShapeTesselator.
            float[] a = points[0], b = points[2], d = points[1];
            float abX = b[0] - a[0], abY = b[1] - a[1], abZ = b[2] - a[2];
            float adX = d[0] - a[0], adY = d[1] - a[1], adZ = d[2] - a[2];
            float nx = abY * adZ - abZ * adY;
            float ny = abZ * adX - abX * adZ;
            float nz = abX * adY - abY * adX;
            float normalLength = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (normalLength < 0.0001f) normalLength = 1f;
            nx /= normalLength;
            ny /= normalLength;
            nz /= normalLength;

            for (int index : VSMC_TRIANGLES) {
                int uvIndex = 2 * ((turns + index) % 4) + faceIndex * 8;
                float pixelU = uStart + uSize * VSMC_CUBE_UV[uvIndex];
                float pixelV = vStart + vSize * VSMC_CUBE_UV[uvIndex + 1];
                float px = points[index][0];
                float py = points[index][1];
                float pz = points[index][2];
                bounds.add(px, py, pz);
                float u = pixelU / Math.max(1f, textureWidth);
                float v = 1f - pixelV / Math.max(1f, textureHeight);
                bucket.vertex(px, py, pz, u, v, nx, ny, nz);
            }
        }
    }
}
