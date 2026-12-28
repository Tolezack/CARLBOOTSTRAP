package git.artdeell.dnbootstrap;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Runs the real Android-side shader transformation against synthetic fixtures. */
public final class CarlShaderPatcherTest {
    private static void put(File root, String relative, String text) throws Exception {
        File file = new File(root, relative);
        File parent = file.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new AssertionError("mkdir " + parent);
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String get(File root, String relative) throws Exception {
        return new String(Files.readAllBytes(new File(root, relative).toPath()), StandardCharsets.UTF_8);
    }

    private static void contains(String source, String value, String label) {
        if (!source.contains(value)) throw new AssertionError(label + ": missing " + value);
    }

    private static void notContains(String source, String value, String label) {
        if (source.contains(value)) throw new AssertionError(label + ": unexpected " + value);
    }

    private static final class ConditionalFrame {
        final boolean parentActive;
        boolean branchTaken;
        ConditionalFrame(boolean parentActive, boolean branchTaken) {
            this.parentActive = parentActive;
            this.branchTaken = branchTaken;
        }
    }

    /**
     * Expands shader includes before evaluating GLSL preprocessor guards.
     * This models the important ordering used by the game's text include loader:
     * all expanded source is then seen by one shader-stage preprocessor.
     */
    private static String expandShaderIncludes(File assetsRoot, String relativeShader)
            throws Exception {
        String source = get(assetsRoot, relativeShader);
        return expandIncludes(assetsRoot, source, new HashSet<Path>(), 0);
    }

    private static String expandIncludes(File assetsRoot, String source,
                                         Set<Path> activeIncludes, int depth)
            throws Exception {
        if (depth > 48) throw new AssertionError("shader include depth exceeded");
        Pattern include = Pattern.compile(
                "(?m)^[\\t ]*#include[\\t ]+([A-Za-z0-9_./-]+)[\\t ]*(?:\\r?\\n|$)");
        Matcher matcher = include.matcher(source);
        StringBuffer expanded = new StringBuffer();
        while (matcher.find()) {
            File includeFile = resolveShaderInclude(assetsRoot, matcher.group(1));
            if (includeFile == null) {
                throw new AssertionError("unresolved shader include: " + matcher.group(1));
            }
            Path canonical = includeFile.getCanonicalFile().toPath();
            if (!activeIncludes.add(canonical)) {
                throw new AssertionError("cyclic shader include: " + canonical);
            }
            String nested = new String(Files.readAllBytes(canonical), StandardCharsets.UTF_8);
            String replacement = expandIncludes(assetsRoot, nested, activeIncludes, depth + 1);
            activeIncludes.remove(canonical);
            matcher.appendReplacement(expanded, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(expanded);
        return expanded.toString();
    }

    private static File resolveShaderInclude(File assetsRoot, String includeName)
            throws Exception {
        File direct = new File(assetsRoot, "game/shaderincludes/" + includeName);
        if (direct.isFile()) return direct;
        direct = new File(assetsRoot, "game/shaders/" + includeName);
        if (direct.isFile()) return direct;
        direct = new File(assetsRoot, includeName);
        if (direct.isFile()) return direct;

        String basename = new File(includeName).getName();
        try (Stream<Path> walk = Files.walk(assetsRoot.toPath())) {
            Path found = walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().equals(basename))
                    .sorted((a, b) -> {
                        String as = a.toString();
                        String bs = b.toString();
                        boolean ag = as.contains(File.separator + "game" + File.separator + "shaderincludes" + File.separator);
                        boolean bg = bs.contains(File.separator + "game" + File.separator + "shaderincludes" + File.separator);
                        if (ag != bg) return ag ? -1 : 1;
                        return as.compareTo(bs);
                    })
                    .findFirst().orElse(null);
            return found == null ? null : found.toFile();
        }
    }

    private static String evaluateShaderGuards(String source) {
        Map<String, String> macros = new HashMap<>();
        Deque<ConditionalFrame> stack = new ArrayDeque<>();
        StringBuilder output = new StringBuilder();
        boolean active = true;

        for (String line : source.split("(?<=\\n)", -1)) {
            String trimmed = line.trim();
            Matcher open = Pattern.compile("^#\\s*(if|ifdef|ifndef)\\b(.*)$").matcher(trimmed);
            Matcher define = Pattern.compile("^#\\s*define\\s+([A-Za-z_][A-Za-z0-9_]*)(?:\\s+(.*))?$").matcher(trimmed);
            Matcher undef = Pattern.compile("^#\\s*undef\\s+([A-Za-z_][A-Za-z0-9_]*)").matcher(trimmed);

            if (open.matches()) {
                boolean condition;
                String kind = open.group(1);
                String expression = open.group(2).trim();
                if ("ifdef".equals(kind)) condition = macros.containsKey(expression);
                else if ("ifndef".equals(kind)) condition = !macros.containsKey(expression);
                else condition = evaluateShaderCondition(expression, macros);
                stack.push(new ConditionalFrame(active, condition));
                active = active && condition;
                continue;
            }

            if (trimmed.matches("^#\\s*else\\b.*$")) {
                if (stack.isEmpty()) throw new AssertionError("orphan #else in expanded shader");
                ConditionalFrame frame = stack.peek();
                active = frame.parentActive && !frame.branchTaken;
                frame.branchTaken = true;
                continue;
            }

            Matcher elif = Pattern.compile("^#\\s*elif\\b(.*)$").matcher(trimmed);
            if (elif.matches()) {
                if (stack.isEmpty()) throw new AssertionError("orphan #elif in expanded shader");
                ConditionalFrame frame = stack.peek();
                boolean condition = !frame.branchTaken
                        && evaluateShaderCondition(elif.group(1).trim(), macros);
                active = frame.parentActive && condition;
                frame.branchTaken = frame.branchTaken || condition;
                continue;
            }

            if (trimmed.matches("^#\\s*endif\\b.*$")) {
                if (stack.isEmpty()) throw new AssertionError("orphan #endif in expanded shader");
                active = stack.pop().parentActive;
                continue;
            }

            if (define.matches()) {
                if (active) macros.put(define.group(1),
                        define.group(2) == null || define.group(2).trim().isEmpty()
                                ? "1" : define.group(2).trim());
                continue;
            }
            if (undef.matches()) {
                if (active) macros.remove(undef.group(1));
                continue;
            }
            if (active) output.append(line);
        }

        if (!stack.isEmpty()) throw new AssertionError("unterminated GLSL conditional in expanded shader");
        return output.toString();
    }

    private static boolean evaluateShaderCondition(String expression, Map<String, String> macros) {
        String value = expression.trim();
        while (value.startsWith("(") && value.endsWith(")")) {
            value = value.substring(1, value.length() - 1).trim();
        }
        String[] orParts = value.split("\\|\\|");
        if (orParts.length > 1) {
            for (String part : orParts) if (evaluateShaderCondition(part, macros)) return true;
            return false;
        }
        String[] andParts = value.split("&&");
        if (andParts.length > 1) {
            for (String part : andParts) if (!evaluateShaderCondition(part, macros)) return false;
            return true;
        }
        if (value.startsWith("!")) return !evaluateShaderCondition(value.substring(1), macros);

        Matcher defined = Pattern.compile("^defined\\s*\\(?\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\)?$").matcher(value);
        if (defined.matches()) return macros.containsKey(defined.group(1));

        Matcher comparison = Pattern.compile(
                "^([A-Za-z_][A-Za-z0-9_]*|-?\\d+)\\s*(==|!=|>=|<=|>|<)\\s*([A-Za-z_][A-Za-z0-9_]*|-?\\d+)$")
                .matcher(value);
        if (comparison.matches()) {
            int left = shaderMacroNumber(comparison.group(1), macros);
            int right = shaderMacroNumber(comparison.group(3), macros);
            String op = comparison.group(2);
            if ("==".equals(op)) return left == right;
            if ("!=".equals(op)) return left != right;
            if (">=".equals(op)) return left >= right;
            if ("<=".equals(op)) return left <= right;
            if (">".equals(op)) return left > right;
            return left < right;
        }
        return shaderMacroNumber(value, macros) != 0;
    }

    private static int shaderMacroNumber(String token, Map<String, String> macros) {
        String value = macros.containsKey(token) ? macros.get(token) : token;
        try { return Integer.decode(value.trim()); }
        catch (Exception ignored) { return 0; }
    }

    private static int countFogDeclarations(String source, String qualifier) {
        Pattern declaration = Pattern.compile(
                "(?m)^[\\t ]*(?:layout\\s*\\([^\\r\\n]*\\)\\s*)?"
                + "(?:(?:flat|smooth|noperspective|centroid|sample|invariant|precise|"
                + "highp|mediump|lowp|coherent|volatile|restrict|readonly|writeonly)\\s+)*"
                + Pattern.quote(qualifier) + "\\s+(?:(?:highp|mediump|lowp)\\s+)?"
                + "[A-Za-z_][A-Za-z0-9_]*\\s+rgbaFog\\s*;[\\t ]*(?://[^\\r\\n]*)?$");
        Matcher matcher = declaration.matcher(source);
        int count = 0;
        while (matcher.find()) count++;
        return count;
    }

    private static void assertOneFogDeclaration(String source, String qualifier, String label) {
        int count = countFogDeclarations(source, qualifier);
        if (count != 1) {
            throw new AssertionError(label + ": expected exactly one " + qualifier
                    + " rgbaFog declaration after include expansion, found " + count);
        }
    }

    private static File fixture(Path root) throws Exception {
        File game = root.toFile();
        File assets = new File(game, "assets");
        put(assets, "game/shaderincludes/shadowcoords.vsh",
                "#if SHADOWQUALITY > 0\n"
                + "uniform float shadowRangeFar;\n"
                + "uniform mat4 toShadowMapSpaceMatrixFar;\n"
                + "out vec4 shadowCoordsFar;\n"
                + "#endif\n"
                + "#if SHADOWQUALITY > 1\n"
                + "uniform float shadowRangeNear;\n"
                + "uniform mat4 toShadowMapSpaceMatrixNear;\n"
                + "out vec4 shadowCoordsNear;\n"
                + "#endif\n"
                + "void calcShadowMapCoords(mat4 m, vec4 p) {\n"
                + "  shadowCoordsFar = toShadowMapSpaceMatrixFar * p;\n"
                + "  shadowCoordsNear = toShadowMapSpaceMatrixNear * p;\n"
                + "}\n");
        put(assets, "game/shaderincludes/vertexflagbits.ash",
                "const int GlowLevelBitMask = 0xFF;\n"
                + "const int WindModePosition = 25;\n");
        put(assets, "game/shaderincludes/indirectfogcolor.ash",
                "#if SHADOWQUALITY > 0\n"
                + "layout(location = 5) out highp vec4 rgbaFog; // extra nested declaration\n"
                + "#endif\n");
        put(assets, "survival/shaderincludes/domainfogcolor.ash",
                "out mediump vec4 rgbaFog;\n");
        put(assets, "game/shaders/shared/nestedFog.ash",
                "layout(location = 7) flat out vec4 rgbaFog; // lives outside shaderincludes\n");
        put(assets, "game/shaderincludes/fogandlight.vsh",
                "out vec4 rgbaFog;\n"
                + "#if SHADOWQUALITY > 0\n"
                + "out float blockBrightness;\n"
                + "#endif\n"
                + "out float glowLevel;\n"
                + "out vec3 blockLight;\n"
                + "void applyTestLight() { blockBrightness = 0.5; rgbaFog = vec4(0.0); }\n");
        put(assets, "game/shaderincludes/fogandlight.fsh",
                "in vec4 rgbaFog;\n"
                + "#if SHADOWQUALITY > 0\n"
                + "in float blockBrightness;\n"
                + "in vec4 shadowCoordsFar;\n"
                + "uniform sampler2DShadow shadowMapFar;\n"
                + "uniform float shadowMapWidthInv;\n"
                + "uniform float shadowMapHeightInv;\n"
                + "#endif\n"
                + "#if SHADOWQUALITY > 1\n"
                + "in vec4 shadowCoordsNear;\n"
                + "uniform sampler2DShadow shadowMapNear;\n"
                + "#endif\n"
                + "float testShadow() { return shadowCoordsFar.w + shadowCoordsNear.w + blockBrightness; }\n"
                + "vec4 applyFogTest() { return rgbaFog; }\n");

        // This ordinary pass does not need varying-interface repair, but still
        // requires an explicit ESSL precision default on Android.
        put(assets, "game/shaders/particlesquad.vsh",
                "#version 330 core\n"
                + "uniform vec4 rgbaFogIn;\n"
                + "out vec4 rgbaFog;\n"
                + "#include fogandlight.vsh\n"
                + "void main () { rgbaFog = rgbaFogIn; gl_Position = vec4(0.0); }\n");
        put(assets, "game/shaders/particlesquad.fsh",
                "#version 330 core\n"
                + "precision mediump float;\n"
                + "in vec4 rgbaFog;\n"
                + "#include fogandlight.fsh\n"
                + "out vec4 color;\n"
                + "void main () { color = applyFogTest(); }\n");
        put(assets, "game/shaders/particlesquad2d.vsh",
                "#version 330 core\n"
                + "layout(location = 0) in vec3 vertexPosition;\n"
                + "void main () { gl_Position = vec4(vertexPosition, 1.0); }\n");
        put(assets, "game/shaders/particlesquad2d.fsh",
                "#version 330 core\n"
                + "in vec4 color;\n"
                + "uniform sampler2D particleTex;\n"
                + "#include oit.fsh\n"
                + "void main () { OIT(color * texture(particleTex, vec2(0.5)), 0.0); }\n");
        put(assets, "game/shaders/oit.fsh",
                "layout(location = 0) out vec4 OITreveal;\n"
                + "void OIT(vec4 colorIn, float glow) { OITreveal = colorIn; }\n");

        put(assets, "game/shaders/sky.vsh",
                "#version 330 core\n"
                + "out vec3 vertexPosition;\n"
                + "out float nightVisionStrengthv;\n"
                + "#include shadowcoords.vsh\n"
                + "#include fogandlight.vsh\n"
                + "void main() {\n"
                + "  vec4 cameraPos = vec4(vertexPosition, 1.0);\n"
                + "  gl_Position = cameraPos;\n"
                + "}\n");
        put(assets, "game/shaders/sky.fsh", "#version 330 core\n#include fogandlight.fsh\nvoid main() {}\n");

        put(assets, "game/shaders/nightsky.vsh",
                "#version 330 core\n"
                + "out vec3 texCoords;\n"
                + "out float nightVisionStrengthv;\n"
                + "#include shadowcoords.vsh\n"
                + "#include fogandlight.vsh\n"
                + "void main () {\n"
                + "  texCoords = vec3(0.0);\n"
                + "  vec4 worldPos = modelMatrix * vec4(vertexPosition, 1.0);\n"
                + "  nightVisionStrengthv = nightVisionStrength * 0.33;\n"
                + "  gl_Position = projectionMatrix * viewMatrix * worldPos;\n"
                + "}\n");
        put(assets, "game/shaders/nightsky.fsh",
                "#version 330 core\nin float worldPosY;\n#include fogandlight.fsh\nvoid main() {}\n");

        put(assets, "game/shaders/celestialobject.vsh",
                "#version 330 core\n"
                + "out vec3 vertexPosition;\n"
                + "#if SSAOLEVEL > 0\n"
                + "out vec4 fragPosition;\n"
                + "out vec4 gnormal;\n"
                + "#endif\n"
                + "#include shadowcoords.vsh\n"
                + "#include fogandlight.vsh\n"
                + "void main(void) {\n"
                + "  vec4 worldPos = modelMatrix * vec4(vertexPositionIn, 1.0);\n"
                + "  vec4 cameraPos = viewMatrix * worldPos;\n"
                + "  gl_Position = projectionMatrix * cameraPos;\n"
                + "}\n");
        put(assets, "game/shaders/celestialobject.fsh",
                "#version 330 core\n"
                + "#if SSAOLEVEL > 0\n"
                + "in vec4 fragPosition;\n"
                + "in vec4 gnormal;\n"
                + "layout(location = 2) out vec4 outGNormal;\n"
                + "layout(location = 3) out vec4 outGPosition;\n"
                + "#endif\n"
                + "#include fogandlight.fsh\nvoid main() {}\n");

        put(assets, "game/shaders/cloudmap.vsh",
                "#version 330 core\n"
                + "out vec2 uv;\n"
                + "out vec2 ndc;\n"
                + "#include fogandlight.vsh\n"
                + "void main(){ gl_Position = vec4(0.0); uv = vec2(0.0); ndc = vec2(0.0); }\n");
        put(assets, "game/shaders/cloudmap.fsh",
                "#version 330 core\n#include fogandlight.fsh\n"
                + "void main() { float linearfade = 0.5; float opaque = 1.0; "
                + "opaque *= smoothstep(0.95, 0.9, linearfade); }\n");

        put(assets, "game/shaders/clouds.vsh",
                "#version 330 core\n"
                + "out vec4 rgbaCloud;\n"
                + "out vec4 rgbaFog;\n"
                + "#include fogandlight.vsh\n"
                + "void main() { rgbaCloud = vec4(1.0); rgbaFog = vec4(0.0); gl_Position = vec4(0.0); }\n");
        put(assets, "game/shaders/clouds.fsh",
                "#version 330 core\n"
                + "in vec4 rgbaCloud;\n"
                + "in vec4 rgbaFog;\n"
                + "#include fogandlight.fsh\n"
                + "out vec4 outColor;\n"
                + "void main() { outColor = rgbaCloud + rgbaFog * 0.0; }\n");

        put(assets, "game/shaders/cloudvolumetric.vsh",
                "#version 330 core\n"
                + "layout(location = 0) in vec2 p;\n"
                + "out vec2 uv;\n"
                + "out vec2 ndc;\n"
                + "void main(){ gl_Position = vec4(p, 0.0, 1.0); uv = p * 0.5 + 0.5; ndc = p; }\n");
        put(assets, "game/shaders/cloudvolumetric.fsh",
                "#version 330 core\n"
                + "uniform mat4 iMvpMatrix;\n"
                + "uniform sampler2D depthTex;\n"
                + "uniform sampler2D cloudMap;\n"
                + "uniform sampler2D cloudCol;\n"
                + "uniform sampler2D liquidDepth;\n"
                + "vec3 unproject(vec4 x){ return x.xyz / max(x.w, 0.0001); }\n"
                + "float volume(float o, float d, vec2 m, float t, float f){\n"
                + "    m = (m - o) / d;\n"
                + "    return 1.0 - exp(-max(0.0, min(max(m.x, m.y), t) - max(0.0, min(m.x, m.y))) * f);\n"
                + "}\n"
                + "vec2 intersect(float o, float d, vec2 m){\n"
                + "    m = (m - o) / d;\n"
                + "    float near = min(m.x, m.y);\n"
                + "    float far = max(m.x, m.y);\n"
                + "    if(near > far || far < 0.0) return vec2(-1.0);\n"
                + "    return vec2(max(0.0, near), max(0.0, far - max(0.0, near)));\n"
                + "}\n"
                + "vec4 traverse(vec3 o, vec3 d, float far, float T){\n"
                + "    ivec2 p = ivec2(floor(o.xz));\n"
                + "    ivec2 istep = ivec2(sign(d.xz));\n"
                + "    for(int i = 0; i < 200; i++){\n\n"
                + "        vec4 map = texelFetch(cloudMap, p, 0);\n"
                + "        vec4 col = texelFetch(cloudCol, p, 0);\n"
                + "    }\n"
                + "    return vec4(0.0);\n"
                + "}\n"
                + "void main(){\n"
                + "    vec3 world = unproject(iMvpMatrix * vec4(ndc, texelFetch(depthTex, ivec2(gl_FragCoord), 0).r * 2.0 - 1.0, 1.0));\n"
                + "    vec3 liquid = unproject(iMvpMatrix * vec4(ndc, texelFetch(liquidDepth, ivec2(gl_FragCoord / 4.0), 0).r * 2.0 - 1.0, 1.0));\n"
                + "}\n");

        put(assets, "survival/shaders/machinegear.vsh",
                "#version 330 core\n"
                + "out vec2 uv;\n"
                + "#if SHADOWQUALITY > 0\n"
                + "out vec4 shadowCoordsFar;\n"
                + "#endif\n"
                + "#if SHADOWQUALITY > 1\n"
                + "out vec4 shadowCoordsNear;\n"
                + "#endif\n"
                + "#include fogandlight.vsh\n"
                + "void main () { uv = uvIn; gl_Position = vec4(0.0); rgbaFog = vec4(0.0); }\n");
        put(assets, "survival/shaders/machinegear.fsh",
                "#version 330 core\n#include fogandlight.fsh\nvoid main() {}\n");
        put(assets, "creative/shaders/celestialobject.vsh",
                "#version 330 core\n"
                + "out vec3 vertexPosition;\n"
                + "#include shadowcoords.vsh\n"
                + "#include fogandlight.vsh\n"
                + "void main(void) {\n"
                + "  vec4 worldPos = modelMatrix * vec4(vertexPositionIn, 1.0);\n"
                + "  vec4 cameraPos = viewMatrix * worldPos;\n"
                + "  gl_Position = projectionMatrix * cameraPos;\n"
                + "}\n"
                + "// CREATIVE SOURCE SHOULD LOSE TO SURVIVAL\n");
        put(assets, "creative/shaders/celestialobject.fsh",
                "#version 330 core\n"
                + "#if SSAOLEVEL > 0\n"
                + "in vec4 fragPosition;\n"
                + "in vec4 gnormal;\n"
                + "#endif\n"
                + "#include fogandlight.fsh\nvoid main() {}\n"
                + "// CREATIVE FRAGMENT SHOULD LOSE TO SURVIVAL\n");

        put(assets, "survival/shaders/celestialobject.vsh",
                "#version 330 core\n"
                + "out vec3 vertexPosition;\n"
                + "#if SSAOLEVEL > 0\n"
                + "out vec4 fragPosition;\n"
                + "out vec4 gnormal;\n"
                + "#endif\n"
                + "#include shadowcoords.vsh\n"
                + "#include fogandlight.vsh\n"
                + "void main(void) {\n"
                + "  vec4 worldPos = modelMatrix * vec4(vertexPositionIn, 1.0);\n"
                + "  vec4 cameraPos = viewMatrix * worldPos;\n"
                + "  gl_Position = projectionMatrix * cameraPos;\n"
                + "}\n"
                + "// SURVIVAL SOURCE MUST WIN\n");
        put(assets, "survival/shaders/celestialobject.fsh",
                "#version 330 core\n"
                + "#if SSAOLEVEL > 0\n"
                + "in vec4 fragPosition;\n"
                + "in vec4 gnormal;\n"
                + "#endif\n"
                + "#include fogandlight.fsh\nvoid main() {}\n"
                + "// SURVIVAL FRAGMENT MUST MATCH\n");

        put(assets, "game/shaders/standard.vsh",
                "#version 330 core\n"
                + "out vec2 uv;\n"
                + "void main () { uv = vec2(0.0); gl_Position = vec4(0.0); }\n"
                + "// GAME STANDARD MUST LOSE\n");
        put(assets, "game/shaders/standard.fsh",
                "#version 330 core\nvoid main () {}\n");
        put(assets, "survival/shaders/standard.vsh",
                "#version 330 core\n"
                + "#if SHADOWQUALITY > 0\n"
                + "#include vertexflagbits.ash\n"
                + "#endif\n"
                + "#if SHADOWQUALITY > 1\n"
                + "#include shadowcoords.vsh\n"
                + "#endif\n"
                + "#include fogandlight.vsh\n"
                + "out vec2 uv;\n"
                + "void main () { uv = vec2(0.0); gl_Position = vec4(0.0); }\n"
                + "// SURVIVAL STANDARD MUST WIN\n");
        put(assets, "survival/shaders/standard.fsh",
                "#version 330 core\n"
                + "#if SHADOWQUALITY > 1\n"
                + "#include fogandlight.fsh\n"
                + "#endif\n"
                + "void main () {}\n");

        // Regression: the vertex include alone can reference shadowCoordsNear.
        put(assets, "survival/shaders/fogvertexonly.vsh",
                "#version 330 core\n"
                + "out vec2 uv;\n"
                + "#include fogandlight.vsh\n"
                + "void main () { uv = vec2(0.0); gl_Position = vec4(0.0); }\n");
        put(assets, "survival/shaders/fogvertexonly.fsh",
                "#version 330 core\nvoid main () {}\n");

        // Nested includes are not visible to the patcher's root-level scan. The
        // shared includes must therefore retain guarded declarations as fallbacks.
        put(assets, "game/shaderincludes/indirectshadow.vsh",
                "#include shadowcoords.vsh\nvoid indirectShadowPass() {}\n");
        put(assets, "game/shaderincludes/indirectfog.fsh",
                "#include fogandlight.fsh\nfloat indirectFogPass() { return testShadow(); }\n");
        put(assets, "survival/shaders/unpatchednested.vsh",
                "#version 330 core\n#include indirectshadow.vsh\n"
                + "void main () { gl_Position = vec4(0.0); }\n");
        put(assets, "survival/shaders/unpatchednested.fsh",
                "#version 330 core\n#include indirectfog.fsh\nvoid main () {}\n");
        return game;
    }

    public static void main(String[] args) throws Exception {
        Path temp = Files.createTempDirectory("carl-shader-compat-test");
        try {
            File game = fixture(temp.resolve("game"));
            File assets = new File(game, "assets");

            String originalStandardVertex = get(assets, "survival/shaders/standard.vsh");
            String originalStandardFragment = get(assets, "survival/shaders/standard.fsh");
            String originalShadowInclude = get(assets, "game/shaderincludes/shadowcoords.vsh");
            String originalFogVertexInclude = get(assets, "game/shaderincludes/fogandlight.vsh");
            String originalFogFragmentInclude = get(assets, "game/shaderincludes/fogandlight.fsh");
            String originalSkyVertex = get(assets, "game/shaders/sky.vsh");
            String originalCloudMapVertex = get(assets, "game/shaders/cloudmap.vsh");
            String originalCloudMapFragment = get(assets, "game/shaders/cloudmap.fsh");
            String originalCloudsVertex = get(assets, "game/shaders/clouds.vsh");
            String originalCloudsFragment = get(assets, "game/shaders/clouds.fsh");
            String originalCloudVolumetricVertex = get(assets, "game/shaders/cloudvolumetric.vsh");
            String originalCloudVolumetricFragment = get(assets, "game/shaders/cloudvolumetric.fsh");
            String originalSkyFragment = get(assets, "game/shaders/sky.fsh");
            String originalNightSkyVertex = get(assets, "game/shaders/nightsky.vsh");
            String originalNightSkyFragment = get(assets, "game/shaders/nightsky.fsh");
            String originalCelestialVertex = get(assets, "survival/shaders/celestialobject.vsh");
            String originalCelestialFragment = get(assets, "survival/shaders/celestialobject.fsh");
            String originalIndirectFog = get(assets, "game/shaderincludes/indirectfogcolor.ash");
            String originalDomainFog = get(assets, "survival/shaderincludes/domainfogcolor.ash");
            String originalNestedFog = get(assets, "game/shaders/shared/nestedFog.ash");
            String originalParticlesVertex = get(assets, "game/shaders/particlesquad.vsh");
            String originalParticlesFragment = get(assets, "game/shaders/particlesquad.fsh");
            String originalParticles2dVertex = get(assets, "game/shaders/particlesquad2d.vsh");
            String originalParticles2dFragment = get(assets, "game/shaders/particlesquad2d.fsh");

            int patched = CarlShaderPatcher.install(game);
            if (patched < 8) throw new AssertionError("expected core shaders to be patched, got " + patched);

            File backup = new File(game, ".carlbootstrap-shader-backup");
            if (!new File(backup, ".carlbootstrap-managed").isFile()) {
                throw new AssertionError("original shader asset backup marker is missing");
            }
            if (!new File(backup, "manifest.tsv").isFile()) {
                throw new AssertionError("shader backup manifest is missing");
            }

            String particlesVertex = get(assets, "game/shaders/particlesquad.vsh");
            String particlesFragment = get(assets, "game/shaders/particlesquad.fsh");
            contains(particlesVertex, "#include fogandlight.vsh",
                    "particlesquad keeps its vanilla vertex fog include");
            contains(particlesFragment, "#include fogandlight.fsh",
                    "particlesquad keeps its vanilla fragment fog include");
            contains(particlesVertex, "rgbaFog = rgbaFogIn;",
                    "particlesquad keeps its original fog output assignment");
            notContains(particlesVertex, "out vec4 rgbaFog;",
                    "particlesquad uses the shared vertex include as the only fog declaration");
            notContains(particlesFragment, "in vec4 rgbaFog;",
                    "particlesquad uses the shared fragment include as the only fog declaration");
            notContains(particlesVertex, "// CARLBOOTSTRAP: root fog color output",
                    "particlesquad must not receive a redundant vertex fallback");
            notContains(particlesFragment, "// CARLBOOTSTRAP: root fog color input",
                    "particlesquad must not receive a redundant fragment fallback");
            String expandedParticlesVertex = evaluateShaderGuards(
                    expandShaderIncludes(assets, "game/shaders/particlesquad.vsh"));
            String expandedParticlesFragment = evaluateShaderGuards(
                    expandShaderIncludes(assets, "game/shaders/particlesquad.fsh"));
            assertOneFogDeclaration(expandedParticlesVertex, "out", "particlesquad vertex");
            assertOneFogDeclaration(expandedParticlesFragment, "in", "particlesquad fragment");
            notContains(particlesVertex, "rgbaFog = vec4(0.0);",
                    "particlesquad keeps original fog output values");
            contains(particlesVertex, "// CARLBOOTSTRAP: ESSL high precision defaults",
                    "unmodified vertex pass ESSL precision");
            contains(particlesVertex, "precision highp float;",
                    "unmodified vertex pass highp float default");
            contains(particlesFragment, "// CARLBOOTSTRAP: ESSL high precision defaults",
                    "unmodified fragment pass ESSL precision");
            contains(particlesFragment, "precision highp float;",
                    "unmodified fragment pass highp float default");
            contains(particlesFragment, "precision highp int;",
                    "unmodified fragment pass highp int default");
            if (particlesFragment.indexOf("precision mediump float;")
                    > particlesFragment.indexOf("precision highp float;")) {
                throw new AssertionError("ESSL highp default must follow and override an earlier mediump default");
            }

            String standardVertex = get(assets, "survival/shaders/standard.vsh");
            contains(standardVertex, "SURVIVAL STANDARD MUST WIN", "effective SurvivalCoreSystem standard source");
            contains(standardVertex, "#include shadowcoords.vsh", "standard vertex shadow include");
            contains(standardVertex, "#include fogandlight.vsh", "standard vertex fog include");
            contains(standardVertex, "#include vertexflagbits.ash", "standard vertex flag include");
            if (standardVertex.indexOf("#include vertexflagbits.ash")
                    > standardVertex.indexOf("#include fogandlight.vsh")) {
                throw new AssertionError("vertexflagbits.ash must load before fogandlight.vsh");
            }
            contains(standardVertex, "out vec4 shadowCoordsFar;", "standard root far varying");
            contains(standardVertex, "out vec4 shadowCoordsNear;", "standard root near varying");
            contains(standardVertex, "out float blockBrightness;", "standard root block brightness");
            if (standardVertex.split("out vec4 shadowCoordsNear;", -1).length - 1 != 1) {
                throw new AssertionError("standard root must declare shadowCoordsNear exactly once");
            }
            if (standardVertex.split("out float blockBrightness;", -1).length - 1 != 1) {
                throw new AssertionError("standard root must declare blockBrightness exactly once");
            }
            notContains(standardVertex, "GAME STANDARD MUST LOSE", "effective shader source priority");

            String standardFragment = get(assets, "survival/shaders/standard.fsh");
            contains(standardFragment, "#include fogandlight.fsh", "standard fragment fog include");
            notContains(standardFragment, "// CARLBOOTSTRAP: root fog color input",
                    "standard fragment uses the shared fog include instead of a root fallback");
            assertOneFogDeclaration(evaluateShaderGuards(
                    expandShaderIncludes(assets, "survival/shaders/standard.fsh")),
                    "in", "standard fragment");
            contains(get(assets, "game/shaderincludes/fogandlight.fsh"),
                    "in vec4 rgbaFog;", "shared fog fragment keeps original color input");
            contains(standardFragment, "in vec4 shadowCoordsFar;", "standard root far input");
            contains(standardFragment, "in vec4 shadowCoordsNear;", "standard root near input");
            contains(standardFragment, "in float blockBrightness;", "standard root block brightness input");
            if (standardFragment.split("in vec4 shadowCoordsNear;", -1).length - 1 != 1) {
                throw new AssertionError("standard root must declare shadowCoordsNear input exactly once");
            }

            String indirectFog = get(assets, "game/shaderincludes/indirectfogcolor.ash");
            contains(indirectFog, "layout(location = 5) out highp vec4 rgbaFog;",
                    "nested include preserves the original fog declaration");
            contains(indirectFog, "#ifndef CARLBOOTSTRAP_RGBAFOG_OUT_DEFINED",
                    "nested include shares the vertex-stage guard");
            String domainFog = get(assets, "survival/shaderincludes/domainfogcolor.ash");
            contains(domainFog, "out mediump vec4 rgbaFog;",
                    "domain-specific include stays untouched");
            String nestedFog = get(assets, "game/shaders/shared/nestedFog.ash");
            contains(nestedFog, "layout(location = 7) flat out vec4 rgbaFog;",
                    "shader-folder include stays untouched");

            String shadow = get(assets, "game/shaderincludes/shadowcoords.vsh");
            contains(shadow, "#ifndef CARLBOOTSTRAP_SHADOW_OUTPUTS_DEFINED", "shared shadow output fallback guard");
            contains(shadow, "out vec4 shadowCoordsFar;", "shared shadow fallback far output");
            contains(shadow, "out vec4 shadowCoordsNear;", "shared shadow fallback near output");
            contains(shadow, "void calcShadowMapCoords", "shared shadow calculations remain intact");

            String fogVertex = get(assets, "game/shaderincludes/fogandlight.vsh");
            contains(fogVertex, "out vec4 rgbaFog;", "shared fog vertex preserves vanilla color varying");
            contains(fogVertex, "#ifndef CARLBOOTSTRAP_RGBAFOG_OUT_DEFINED",
                    "shared fog vertex uses the stage-wide output guard");
            contains(fogVertex, "#ifndef CARLBOOTSTRAP_BLOCK_BRIGHTNESS_OUTPUT_DEFINED", "shared fog vertex fallback guard");
            contains(fogVertex, "out float blockBrightness;", "shared fog vertex fallback output");
            contains(fogVertex, "void applyTestLight()", "shared fog vertex body remains intact");

            String fogFragment = get(assets, "game/shaderincludes/fogandlight.fsh");
            contains(fogFragment, "in vec4 rgbaFog;", "shared fog fragment preserves vanilla color varying");
            contains(fogFragment, "#ifndef CARLBOOTSTRAP_RGBAFOG_IN_DEFINED",
                    "shared fog fragment uses the stage-wide input guard");
            contains(fogFragment, "#ifndef CARLBOOTSTRAP_SHADOW_INPUTS_DEFINED", "shared fog fragment fallback guard");
            contains(fogFragment, "in float blockBrightness;", "shared fog fragment fallback brightness input");
            contains(fogFragment, "return rgbaFog;", "shared fog fragment body consumes color varying");
            contains(fogFragment, "in vec4 shadowCoordsFar;", "shared fog fragment fallback far input");
            contains(fogFragment, "in vec4 shadowCoordsNear;", "shared fog fragment fallback near input");
            contains(fogFragment, "float testShadow()", "shared fragment shadow body remains intact");

            String unpatchedNestedVertex = get(assets, "survival/shaders/unpatchednested.vsh");
            String unpatchedNestedFragment = get(assets, "survival/shaders/unpatchednested.fsh");
            notContains(unpatchedNestedVertex, "CARLBOOTSTRAP: root shadow varying declarations",
                    "nested vertex keeps original shadow interface");
            notContains(unpatchedNestedFragment, "CARLBOOTSTRAP: root shadow varying inputs",
                    "nested fragment keeps original shadow interface");
            contains(unpatchedNestedVertex, "CARLBOOTSTRAP: ESSL high precision defaults",
                    "nested vertex receives only the ESSL precision guard");
            contains(unpatchedNestedFragment, "CARLBOOTSTRAP: ESSL high precision defaults",
                    "nested fragment receives only the ESSL precision guard");
            contains(unpatchedNestedVertex, "#include indirectshadow.vsh", "nested shadow include path");
            contains(unpatchedNestedFragment, "#include indirectfog.fsh", "nested fog include path");
            assertOneFogDeclaration(evaluateShaderGuards(
                    expandShaderIncludes(assets, "survival/shaders/unpatchednested.fsh")),
                    "in", "nested fog fragment");

            String sky = get(assets, "game/shaders/sky.vsh");
            contains(sky, "out vec4 shadowCoordsFar;", "sky root interface");
            contains(sky, "out float blockBrightness;", "sky root interface");
            notContains(sky, "// CARLBOOTSTRAP: root fog color output",
                    "sky uses its shared fog include instead of a root fallback");
            notContains(sky, "rgbaFog = vec4(0.0);",
                    "shadow fallback must not overwrite vanilla fog behavior");
            contains(sky, "shadowCoordsFar = vec4(0.0);", "sky neutral defaults");
            contains(sky, "blockBrightness = 0.0;", "sky neutral defaults");

            String night = get(assets, "game/shaders/nightsky.vsh");
            contains(night, "out float worldPosY;", "night sky");
            contains(night, "worldPosY = worldPos.y;", "night sky");
            contains(night, "out vec4 shadowCoordsNear;", "night sky root shadow interface");
            contains(night, "shadowCoordsNear = vec4(0.0);", "night sky neutral defaults");

            String celestialVertex = get(assets, "survival/shaders/celestialobject.vsh");
            contains(celestialVertex, "out vec4 fragPosition;", "celestial vertex");
            contains(celestialVertex, "fragPosition = cameraPos;", "celestial vertex");
            contains(celestialVertex, "gnormal = vec4(0.0);", "celestial vertex");
            notContains(celestialVertex, "#if SSAOLEVEL > 0\nout vec4 fragPosition;", "celestial vertex");
            contains(celestialVertex, "SURVIVAL SOURCE MUST WIN", "effective shader source priority");
            notContains(celestialVertex, "CREATIVE SOURCE SHOULD LOSE", "effective shader source priority");

            String celestialFragment = get(assets, "survival/shaders/celestialobject.fsh");
            notContains(celestialFragment, "// CARLBOOTSTRAP: root fog color input",
                    "celestial fragment uses the shared fog include instead of a root fallback");
            assertOneFogDeclaration(evaluateShaderGuards(
                    expandShaderIncludes(assets, "survival/shaders/celestialobject.fsh")),
                    "in", "celestial object fragment");
            contains(celestialFragment, "in vec4 fragPosition;", "celestial fragment");
            notContains(celestialFragment, "#if SSAOLEVEL > 0\nin vec4 fragPosition;", "celestial fragment");
            contains(celestialFragment, "SURVIVAL FRAGMENT MUST MATCH", "matching effective fragment source");
            notContains(celestialFragment, "CREATIVE FRAGMENT SHOULD LOSE", "matching effective fragment source");

            String cloud = get(assets, "game/shaders/cloudmap.vsh");
            contains(cloud, "#include shadowcoords.vsh", "cloud map shared shadow include");
            contains(cloud, "#include fogandlight.vsh", "cloud map shared fog include");
            notContains(cloud, "// CARLBOOTSTRAP: root fog color output",
                    "cloud map uses its shared fog include instead of a root fallback");
            assertOneFogDeclaration(evaluateShaderGuards(
                    expandShaderIncludes(assets, "game/shaders/cloudmap.vsh")),
                    "out", "cloud map vertex");
            contains(cloud, "out vec4 shadowCoordsFar;", "cloud map root shadow output");
            contains(cloud, "out float blockBrightness;", "cloud map root block brightness");
            contains(cloud, "shadowCoordsFar = vec4(0.0);", "cloud map defaults");

            String cloudFragment = get(assets, "game/shaders/cloudmap.fsh");
            contains(cloudFragment, "1.0 - smoothstep(0.9, 0.95, linearfade)",
                    "cloud map edge fade has valid smoothstep limits");
            notContains(cloudFragment, "smoothstep(0.95, 0.9, linearfade)",
                    "cloud map has no reversed smoothstep limits");

            String cloudVolumetric = get(assets, "game/shaders/cloudvolumetric.fsh");
            contains(cloudVolumetric, "if (abs(d) < 0.0001)",
                    "volumetric clouds handle horizontal rays");
            contains(cloudVolumetric, "textureSize(cloudMap, 0)",
                    "volumetric clouds query cloud map dimensions");
            contains(cloudVolumetric, "greaterThanEqual(p, cloudMapSize)",
                    "volumetric clouds stop before out-of-range map reads");
            contains(cloudVolumetric, "vec2(liquidSize) / vec2(depthSize)",
                    "volumetric clouds scale liquid depth samples");
            notContains(cloudVolumetric, "gl_FragCoord / 4.0",
                    "volumetric clouds do not hardcode quarter-resolution depth");

            String fogVertexOnly = get(assets, "survival/shaders/fogvertexonly.vsh");
            contains(fogVertexOnly, "#include shadowcoords.vsh", "survival fog-only shared shadow include");
            contains(fogVertexOnly, "#include fogandlight.vsh", "survival fog-only fog include");
            contains(fogVertexOnly, "out vec4 shadowCoordsNear;", "survival fog-only root shadow output");
            contains(fogVertexOnly, "shadowCoordsNear = vec4(0.0);", "survival fog-only vertex shader default");

            String gear = get(assets, "survival/shaders/machinegear.vsh");
            contains(gear, "#include shadowcoords.vsh", "survival machinegear shared shadow include");
            contains(gear, "out vec4 shadowCoordsFar;", "survival machinegear root shadow output");
            contains(gear, "shadowCoordsNear = vec4(0.0);", "survival machinegear defaults");
            notContains(gear, "#if SHADOWQUALITY > 0\nout vec4 shadowCoordsFar;", "survival machinegear");

            if (new File(game, "Mods/CarlShaderCompat").exists()) {
                throw new AssertionError("compatibility must be applied before mod registration, not as a content mod");
            }

            CarlShaderPatcher.install(game); // Restore then reapply, without duplicate declarations.
            String standardAgain = get(assets, "survival/shaders/standard.vsh");
            if (standardAgain.split("out vec4 shadowCoordsNear;", -1).length - 1 != 1) {
                throw new AssertionError("repeated install duplicated the standard shadow varying");
            }

            CarlShaderPatcher.remove(game);
            if (backup.exists()) throw new AssertionError("shader backup was not removed after restoration");
            if (!originalStandardVertex.equals(get(assets, "survival/shaders/standard.vsh"))) {
                throw new AssertionError("original standard.vsh was not restored byte-for-byte");
            }
            if (!originalStandardFragment.equals(get(assets, "survival/shaders/standard.fsh"))) {
                throw new AssertionError("original standard.fsh was not restored byte-for-byte");
            }
            if (!originalShadowInclude.equals(get(assets, "game/shaderincludes/shadowcoords.vsh"))) {
                throw new AssertionError("original shadowcoords.vsh was not restored byte-for-byte");
            }
            if (!originalFogVertexInclude.equals(get(assets, "game/shaderincludes/fogandlight.vsh"))) {
                throw new AssertionError("original fogandlight.vsh was not restored byte-for-byte");
            }
            if (!originalFogFragmentInclude.equals(get(assets, "game/shaderincludes/fogandlight.fsh"))) {
                throw new AssertionError("original fogandlight.fsh was not restored byte-for-byte");
            }
            if (!originalSkyVertex.equals(get(assets, "game/shaders/sky.vsh"))) {
                throw new AssertionError("original sky.vsh was not restored byte-for-byte");
            }
            if (!originalIndirectFog.equals(get(assets, "game/shaderincludes/indirectfogcolor.ash"))) {
                throw new AssertionError("original indirect fog include was not restored byte-for-byte");
            }
            if (!originalDomainFog.equals(get(assets, "survival/shaderincludes/domainfogcolor.ash"))) {
                throw new AssertionError("original domain fog include was not restored byte-for-byte");
            }
            if (!originalNestedFog.equals(get(assets, "game/shaders/shared/nestedFog.ash"))) {
                throw new AssertionError("original nested fog include was not restored byte-for-byte");
            }
            if (!originalParticlesVertex.equals(get(assets, "game/shaders/particlesquad.vsh"))) {
                throw new AssertionError("original particlesquad.vsh was not restored byte-for-byte");
            }
            if (!originalParticlesFragment.equals(get(assets, "game/shaders/particlesquad.fsh"))) {
                throw new AssertionError("original particlesquad.fsh was not restored byte-for-byte");
            }
            int skyFilesPatched = CarlShaderPatcher.installSkyOnlyFix(game);
            if (skyFilesPatched != 6) {
                throw new AssertionError("expected exactly six sky-family files patched, got " + skyFilesPatched);
            }
            for (String shaderPath : new String[] {
                    "game/shaders/sky.vsh", "game/shaders/sky.fsh",
                    "game/shaders/nightsky.vsh", "game/shaders/nightsky.fsh",
                    "survival/shaders/celestialobject.vsh",
                    "survival/shaders/celestialobject.fsh"
            }) {
                contains(get(assets, shaderPath), "#undef SHADOWQUALITY",
                        shaderPath + " must opt out of terrain shadow varyings");
            }
            notContains(get(assets, "game/shaders/cloudmap.vsh"), "#undef SHADOWQUALITY",
                    "focused sky fix must not modify cloud-map shaders");
            notContains(get(assets, "survival/shaders/standard.vsh"), "#undef SHADOWQUALITY",
                    "focused sky fix must preserve native world shadow shaders");
            if (CarlShaderPatcher.installSkyOnlyFix(game) != 0) {
                throw new AssertionError("sky-only shader repair is not idempotent");
            }

            CarlShaderPatcher.remove(game);
            if (!originalSkyVertex.equals(get(assets, "game/shaders/sky.vsh"))
                    || !originalSkyFragment.equals(get(assets, "game/shaders/sky.fsh"))
                    || !originalNightSkyVertex.equals(get(assets, "game/shaders/nightsky.vsh"))
                    || !originalNightSkyFragment.equals(get(assets, "game/shaders/nightsky.fsh"))
                    || !originalCelestialVertex.equals(get(assets, "survival/shaders/celestialobject.vsh"))
                    || !originalCelestialFragment.equals(get(assets, "survival/shaders/celestialobject.fsh"))) {
                throw new AssertionError("sky-only shader repair did not restore every original shader byte-for-byte");
            }
            if (backup.exists()) {
                throw new AssertionError("sky-only shader backup was not removed after restoration");
            }

            int cloudFilesPatched = CarlShaderPatcher.installCloudsOnlyFix(game);
            if (cloudFilesPatched != 8) {
                throw new AssertionError("expected six cloud shaders plus two shared fog interfaces patched, got "
                        + cloudFilesPatched);
            }
            String cloudMapVertex = get(assets, "game/shaders/cloudmap.vsh");
            String cloudMapFragment = get(assets, "game/shaders/cloudmap.fsh");
            contains(cloudMapVertex, "#undef SHADOWQUALITY",
                    "cloud map vertex must not expose unused terrain shadow varyings");
            contains(cloudMapFragment, "#undef SHADOWQUALITY",
                    "cloud map fragment must not require missing terrain shadow varyings");
            contains(cloudMapFragment, "1.0 - smoothstep(0.9, 0.95, linearfade)",
                    "cloud map edge fade must use ordered smoothstep limits");
            for (String shaderPath : new String[] {
                    "game/shaders/cloudmap.vsh", "game/shaders/cloudmap.fsh",
                    "game/shaders/clouds.vsh", "game/shaders/clouds.fsh",
                    "game/shaders/cloudvolumetric.vsh", "game/shaders/cloudvolumetric.fsh"
            }) {
                contains(get(assets, shaderPath), "precision highp float;",
                        shaderPath + " must receive ESSL highp defaults");
                contains(get(assets, shaderPath), "precision highp int;",
                        shaderPath + " must receive ESSL integer precision");
            }
            String expandedCloudVertex = evaluateShaderGuards(
                    expandShaderIncludes(assets, "game/shaders/clouds.vsh"));
            String expandedCloudFragment = evaluateShaderGuards(
                    expandShaderIncludes(assets, "game/shaders/clouds.fsh"));
            assertOneFogDeclaration(expandedCloudVertex, "out", "vanilla clouds vertex");
            assertOneFogDeclaration(expandedCloudFragment, "in", "vanilla clouds fragment");
            contains(get(assets, "game/shaderincludes/fogandlight.vsh"),
                    "CARLBOOTSTRAP_RGBAFOG_OUT_DEFINED",
                    "focused cloud fix guards the shared vertex fog declaration");
            contains(get(assets, "game/shaderincludes/fogandlight.fsh"),
                    "CARLBOOTSTRAP_RGBAFOG_IN_DEFINED",
                    "focused cloud fix guards the shared fragment fog declaration");

            String focusedCloudVolumetric = get(assets, "game/shaders/cloudvolumetric.fsh");
            contains(focusedCloudVolumetric, "if (abs(d) < 0.0001)",
                    "volumetric clouds must guard horizontal ray integration");
            contains(focusedCloudVolumetric, "textureSize(cloudMap, 0)",
                    "volumetric clouds must query cloud-map dimensions");
            contains(focusedCloudVolumetric, "greaterThanEqual(p, cloudMapSize)",
                    "volumetric clouds must stop before out-of-range texelFetch");
            contains(focusedCloudVolumetric, "vec2(liquidSize) / vec2(depthSize)",
                    "volumetric clouds must scale depth samples to each texture");
            notContains(focusedCloudVolumetric, "gl_FragCoord / 4.0",
                    "volumetric clouds must not hardcode quarter-resolution water depth");
            notContains(get(assets, "game/shaders/clouds.vsh"), "#undef SHADOWQUALITY",
                    "regular cloud geometry must retain the engine shadow interface");
            notContains(get(assets, "game/shaders/clouds.fsh"), "#undef SHADOWQUALITY",
                    "regular cloud fragment must retain its engine lighting interface");
            notContains(get(assets, "survival/shaders/standard.vsh"), "#undef SHADOWQUALITY",
                    "cloud fix must preserve native world shadow shaders");

            if (CarlShaderPatcher.installCloudsOnlyFix(game) != 0) {
                throw new AssertionError("cloud-only shader repair is not idempotent");
            }

            CarlShaderPatcher.remove(game);
            if (!originalSkyVertex.equals(get(assets, "game/shaders/sky.vsh"))
                    || !originalSkyFragment.equals(get(assets, "game/shaders/sky.fsh"))
                    || !originalNightSkyVertex.equals(get(assets, "game/shaders/nightsky.vsh"))
                    || !originalNightSkyFragment.equals(get(assets, "game/shaders/nightsky.fsh"))
                    || !originalCelestialVertex.equals(get(assets, "survival/shaders/celestialobject.vsh"))
                    || !originalCelestialFragment.equals(get(assets, "survival/shaders/celestialobject.fsh"))
                    || !originalCloudMapVertex.equals(get(assets, "game/shaders/cloudmap.vsh"))
                    || !originalCloudMapFragment.equals(get(assets, "game/shaders/cloudmap.fsh"))
                    || !originalCloudsVertex.equals(get(assets, "game/shaders/clouds.vsh"))
                    || !originalCloudsFragment.equals(get(assets, "game/shaders/clouds.fsh"))
                    || !originalCloudVolumetricVertex.equals(get(assets, "game/shaders/cloudvolumetric.vsh"))
                    || !originalCloudVolumetricFragment.equals(get(assets, "game/shaders/cloudvolumetric.fsh"))) {
                throw new AssertionError("sky/cloud fixes did not restore all original shaders byte-for-byte");
            }
            if (backup.exists()) {
                throw new AssertionError("sky/cloud shader backup was not removed after restoration");
            }

            int particleFilesPatched = CarlShaderPatcher.installParticlesOnlyFix(game);
            if (particleFilesPatched != 6) {
                throw new AssertionError("expected four particle roots plus two shared fog includes patched, got "
                        + particleFilesPatched);
            }

            String focusedParticlesVertex = get(assets, "game/shaders/particlesquad.vsh");
            String focusedParticlesFragment = get(assets, "game/shaders/particlesquad.fsh");
            contains(focusedParticlesVertex, "out vec4 rgbaFog;",
                    "particlesquad must retain a root vertex fog varying fallback");
            contains(focusedParticlesFragment, "in vec4 rgbaFog;",
                    "particlesquad must retain a root fragment fog varying fallback");
            contains(focusedParticlesVertex, "CARLBOOTSTRAP_RGBAFOG_OUT_DEFINED",
                    "particlesquad root vertex fog declaration must share the include guard");
            contains(focusedParticlesFragment, "CARLBOOTSTRAP_RGBAFOG_IN_DEFINED",
                    "particlesquad root fragment fog declaration must share the include guard");
            contains(focusedParticlesVertex, "rgbaFog = rgbaFogIn;",
                    "particlesquad must preserve the original fog assignment");
            contains(focusedParticlesVertex, "precision highp float;",
                    "particlesquad vertex must receive ESSL precision");
            contains(focusedParticlesFragment, "precision highp float;",
                    "particlesquad fragment must receive ESSL precision");
            contains(focusedParticlesFragment, "precision highp int;",
                    "particlesquad fragment must receive integer precision");

            String expandedParticleVertex = evaluateShaderGuards(
                    expandShaderIncludes(assets, "game/shaders/particlesquad.vsh"));
            String expandedParticleFragment = evaluateShaderGuards(
                    expandShaderIncludes(assets, "game/shaders/particlesquad.fsh"));
            assertOneFogDeclaration(expandedParticleVertex, "out", "focused particlesquad vertex");
            assertOneFogDeclaration(expandedParticleFragment, "in", "focused particlesquad fragment");

            String focusedParticles2dVertex = get(assets, "game/shaders/particlesquad2d.vsh");
            String focusedParticles2dFragment = get(assets, "game/shaders/particlesquad2d.fsh");
            contains(focusedParticles2dVertex, "precision highp float;",
                    "particlesquad2d vertex must receive ESSL precision");
            contains(focusedParticles2dFragment, "precision highp float;",
                    "particlesquad2d fragment must receive ESSL precision");
            contains(focusedParticles2dFragment, "precision highp int;",
                    "particlesquad2d fragment must receive integer precision");
            contains(focusedParticles2dFragment, "#include oit.fsh",
                    "particlesquad2d must retain its OIT implementation");
            contains(focusedParticles2dFragment, "OIT(color * texture(particleTex, vec2(0.5)), 0.0)",
                    "particlesquad2d must preserve the textured particle draw");

            if (CarlShaderPatcher.installParticlesOnlyFix(game) != 0) {
                throw new AssertionError("particle-only shader repair is not idempotent");
            }

            CarlShaderPatcher.remove(game);
            if (!originalParticlesVertex.equals(get(assets, "game/shaders/particlesquad.vsh"))
                    || !originalParticlesFragment.equals(get(assets, "game/shaders/particlesquad.fsh"))
                    || !originalParticles2dVertex.equals(get(assets, "game/shaders/particlesquad2d.vsh"))
                    || !originalParticles2dFragment.equals(get(assets, "game/shaders/particlesquad2d.fsh"))
                    || !originalFogVertexInclude.equals(get(assets, "game/shaderincludes/fogandlight.vsh"))
                    || !originalFogFragmentInclude.equals(get(assets, "game/shaderincludes/fogandlight.fsh"))) {
                throw new AssertionError("particle-only fix did not restore original particle shaders and fog includes byte-for-byte");
            }
            if (backup.exists()) {
                throw new AssertionError("particle shader backup was not removed after restoration");
            }

            System.out.println("CARL Shader Patcher test: PASS");
        } finally {
            File root = temp.toFile();
            if (root.exists()) {
                try (java.util.stream.Stream<Path> walk = Files.walk(root.toPath())) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                        try { Files.deleteIfExists(path); } catch (Exception ignored) { }
                    });
                }
            }
        }
    }
}
