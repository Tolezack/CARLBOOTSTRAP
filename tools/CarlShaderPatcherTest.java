package git.artdeell.dnbootstrap;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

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
        put(assets, "game/shaderincludes/fogandlight.vsh",
                "#if SHADOWQUALITY > 0\n"
                + "out float blockBrightness;\n"
                + "#endif\n"
                + "out float glowLevel;\n"
                + "out vec3 blockLight;\n"
                + "void applyTestLight() { blockBrightness = 0.5; }\n");
        put(assets, "game/shaderincludes/fogandlight.fsh",
                "#if SHADOWQUALITY > 0\n"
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
                + "float testShadow() { return shadowCoordsFar.w + shadowCoordsNear.w + blockBrightness; }\n");

        put(assets, "game/shaders/sky.vsh",
                "#version 330 core\n"
                + "out vec3 vertexPosition;\n"
                + "out vec4 rgbaFog;\n"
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
                + "void main(){ gl_Position = vec4(0.0); uv = vec2(0.0); ndc = vec2(0.0); }\n");
        put(assets, "game/shaders/cloudmap.fsh",
                "#version 330 core\n#include fogandlight.fsh\nvoid main() {}\n");

        put(assets, "survival/shaders/machinegear.vsh",
                "#version 330 core\n"
                + "out vec2 uv;\n"
                + "out vec4 rgbaFog;\n"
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
        return game;
    }

    public static void main(String[] args) throws Exception {
        Path temp = Files.createTempDirectory("carl-shader-compat-test");
        try {
            File game = fixture(temp.resolve("game"));
            int patched = CarlShaderPatcher.install(game);
            if (patched < 8) throw new AssertionError("expected core shaders to be patched, got " + patched);

            File mod = new File(game, "Mods/CarlShaderCompat");
            String standardVertex = get(mod, "assets/game/shaders/standard.vsh");
            contains(standardVertex, "SURVIVAL STANDARD MUST WIN", "SurvivalCoreSystem standard source priority");
            contains(standardVertex, "#include shadowcoords.vsh", "standard vertex shadow include");
            contains(standardVertex, "#include fogandlight.vsh", "standard vertex fog include");
            contains(standardVertex, "#include vertexflagbits.ash", "standard vertex flag include");
            if (standardVertex.indexOf("#include shadowcoords.vsh")
                    > standardVertex.indexOf("#if SHADOWQUALITY > 1")) {
                throw new AssertionError("standard shadow include remained inside the shadow quality condition");
            }
            if (standardVertex.indexOf("#include vertexflagbits.ash")
                    > standardVertex.indexOf("#include fogandlight.vsh")) {
                throw new AssertionError("vertexflagbits.ash must load before fogandlight.vsh");
            }
            contains(standardVertex, "#ifndef CARLBOOTSTRAP_SHADOW_OUTPUTS_DEFINED",
                    "standard root shadow output guard");
            contains(standardVertex, "out vec4 shadowCoordsNear;", "standard root shadow output");
            contains(standardVertex, "#ifndef CARLBOOTSTRAP_BRIGHTNESS_OUTPUT_DEFINED",
                    "standard root brightness output guard");
            contains(standardVertex, "out float blockBrightness;", "standard root brightness output");
            if (standardVertex.split("out vec4 shadowCoordsNear;", -1).length - 1 != 1) {
                throw new AssertionError("standard root must declare shadowCoordsNear exactly once");
            }
            notContains(standardVertex, "GAME STANDARD MUST LOSE", "SurvivalCoreSystem standard source priority");
            String standardFragment = get(mod, "assets/game/shaders/standard.fsh");
            contains(standardFragment, "#include fogandlight.fsh", "standard fragment fog include");
            if (standardFragment.indexOf("#include fogandlight.fsh")
                    > standardFragment.indexOf("#if SHADOWQUALITY > 1")) {
                throw new AssertionError("standard fragment include remained conditional");
            }
            contains(standardFragment, "#ifndef CARLBOOTSTRAP_SHADOW_INPUTS_DEFINED",
                    "standard root shadow input guard");
            contains(standardFragment, "in vec4 shadowCoordsNear;", "standard root shadow input");
            if (standardFragment.split("in vec4 shadowCoordsNear;", -1).length - 1 != 1) {
                throw new AssertionError("standard root must declare shadowCoordsNear input exactly once");
            }

            String shadow = get(mod, "assets/game/shaderincludes/shadowcoords.vsh");
            contains(shadow, "#define CARLBOOTSTRAP_SHADOW_OUTPUTS_DEFINED", "shadow include guard");
            contains(shadow, "out vec4 shadowCoordsFar;", "shadow include");
            contains(shadow, "out vec4 shadowCoordsNear;", "shadow include");

            String fogFragment = get(mod, "assets/game/shaderincludes/fogandlight.fsh");
            contains(fogFragment, "// CARLBOOTSTRAP: unconditional shadow inputs", "fog fragment");
            contains(fogFragment, "#define CARLBOOTSTRAP_SHADOW_INPUTS_DEFINED", "fog fragment input guard");
            contains(fogFragment, "in vec4 shadowCoordsFar;", "fog fragment");
            contains(fogFragment, "in vec4 shadowCoordsNear;", "fog fragment");

            String sky = get(mod, "assets/game/shaders/sky.vsh");
            contains(sky, "shadowCoordsFar = vec4(0.0);", "sky neutral defaults");
            contains(sky, "blockBrightness = 0.0;", "sky neutral defaults");

            String night = get(mod, "assets/game/shaders/nightsky.vsh");
            contains(night, "out float worldPosY;", "night sky");
            contains(night, "worldPosY = worldPos.y;", "night sky");
            contains(night, "shadowCoordsNear = vec4(0.0);", "night sky neutral defaults");

            String celestialVertex = get(mod, "assets/game/shaders/celestialobject.vsh");
            contains(celestialVertex, "out vec4 fragPosition;", "celestial vertex");
            contains(celestialVertex, "fragPosition = cameraPos;", "celestial vertex");
            contains(celestialVertex, "gnormal = vec4(0.0);", "celestial vertex");
            notContains(celestialVertex, "#if SSAOLEVEL > 0\nout vec4 fragPosition;", "celestial vertex");

            contains(celestialVertex, "SURVIVAL SOURCE MUST WIN", "effective shader source priority");
            notContains(celestialVertex, "CREATIVE SOURCE SHOULD LOSE", "effective shader source priority");

            String celestialFragment = get(mod, "assets/game/shaders/celestialobject.fsh");
            contains(celestialFragment, "in vec4 fragPosition;", "celestial fragment");
            notContains(celestialFragment, "#if SSAOLEVEL > 0\nin vec4 fragPosition;", "celestial fragment");
            contains(celestialFragment, "SURVIVAL FRAGMENT MUST MATCH", "matching effective fragment source");
            notContains(celestialFragment, "CREATIVE FRAGMENT SHOULD LOSE", "matching effective fragment source");

            String cloud = get(mod, "assets/game/shaders/cloudmap.vsh");
            contains(cloud, "#include shadowcoords.vsh", "cloud map shared shadow include");
            contains(cloud, "#ifndef CARLBOOTSTRAP_SHADOW_OUTPUTS_DEFINED", "cloud map root shadow guard");
            contains(cloud, "out vec4 shadowCoordsFar;", "cloud map root shadow output");
            contains(cloud, "out float blockBrightness;", "cloud map block brightness");
            contains(cloud, "shadowCoordsFar = vec4(0.0);", "cloud map defaults");

            // Survival source files must override the shared vanilla "game" domain.
            String fogVertexOnly = get(mod, "assets/game/shaders/fogvertexonly.vsh");
            contains(fogVertexOnly, "#include shadowcoords.vsh", "survival fog-only shared shadow include");
            contains(fogVertexOnly, "#include fogandlight.vsh", "survival fog-only fog include");
            contains(fogVertexOnly, "#ifndef CARLBOOTSTRAP_SHADOW_OUTPUTS_DEFINED",
                    "survival fog-only root shadow guard");
            contains(fogVertexOnly, "out vec4 shadowCoordsNear;", "survival fog-only root shadow output");
            contains(fogVertexOnly, "shadowCoordsNear = vec4(0.0);", "survival fog-only vertex shader default");
            if (new File(mod, "assets/survival/shaders/fogvertexonly.vsh").exists()) {
                throw new AssertionError("survival fog-only shader was incorrectly written into the survival domain");
            }

            String gear = get(mod, "assets/game/shaders/machinegear.vsh");
            contains(gear, "#include shadowcoords.vsh", "survival machinegear shared shadow include");
            contains(gear, "#ifndef CARLBOOTSTRAP_SHADOW_OUTPUTS_DEFINED",
                    "survival machinegear root shadow guard");
            contains(gear, "out vec4 shadowCoordsFar;", "survival machinegear root shadow output");
            contains(gear, "shadowCoordsNear = vec4(0.0);", "survival machinegear defaults");
            notContains(gear, "#if SHADOWQUALITY > 0\nout vec4 shadowCoordsFar;", "survival machinegear");
            if (new File(mod, "assets/survival/shaders/machinegear.vsh").exists()) {
                throw new AssertionError("survival machinegear shader was incorrectly written into the survival domain");
            }

            String modInfo = get(mod, "modinfo.json");
            contains(modInfo, "\"type\": \"content\"", "modinfo");
            contains(modInfo, "\"modid\": \"carlshadercompat\"", "modinfo");

            CarlShaderPatcher.install(game); // Rebuild is idempotent and replaces only our own mod.
            CarlShaderPatcher.remove(game);
            if (mod.exists()) throw new AssertionError("compat mod was not removed");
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
