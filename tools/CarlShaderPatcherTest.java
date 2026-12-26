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
                "#version 330 core\n#include fogandlight.fsh\nvoid main() {}\n");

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
            String originalIndirectFog = get(assets, "game/shaderincludes/indirectfogcolor.ash");
            String originalDomainFog = get(assets, "survival/shaderincludes/domainfogcolor.ash");
            String originalNestedFog = get(assets, "game/shaders/shared/nestedFog.ash");
            String originalParticlesVertex = get(assets, "game/shaders/particlesquad.vsh");
            String originalParticlesFragment = get(assets, "game/shaders/particlesquad.fsh");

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
            contains(particlesVertex, "#ifndef CARLBOOTSTRAP_RGBAFOG_OUT_DEFINED",
                    "particlesquad root output uses the stage-wide guard");
            contains(particlesFragment, "#ifndef CARLBOOTSTRAP_RGBAFOG_IN_DEFINED",
                    "particlesquad root input uses the stage-wide guard");
            contains(particlesVertex, "// CARLBOOTSTRAP: root fog color output",
                    "particlesquad has an output fallback when its include is absent");
            contains(particlesFragment, "// CARLBOOTSTRAP: root fog color input",
                    "particlesquad has an input fallback when its include is absent");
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
            contains(standardFragment, "CARLBOOTSTRAP_RGBAFOG_IN_DEFINED",
                    "standard fragment receives a guarded fog input fallback");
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

            String sky = get(assets, "game/shaders/sky.vsh");
            contains(sky, "out vec4 shadowCoordsFar;", "sky root interface");
            contains(sky, "out float blockBrightness;", "sky root interface");
            contains(sky, "CARLBOOTSTRAP_RGBAFOG_OUT_DEFINED",
                    "sky root receives a guarded fog output fallback");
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
            contains(celestialFragment, "CARLBOOTSTRAP_RGBAFOG_IN_DEFINED",
                    "celestial fragment receives a guarded fog input fallback");
            contains(celestialFragment, "in vec4 fragPosition;", "celestial fragment");
            notContains(celestialFragment, "#if SSAOLEVEL > 0\nin vec4 fragPosition;", "celestial fragment");
            contains(celestialFragment, "SURVIVAL FRAGMENT MUST MATCH", "matching effective fragment source");
            notContains(celestialFragment, "CREATIVE FRAGMENT SHOULD LOSE", "matching effective fragment source");

            String cloud = get(assets, "game/shaders/cloudmap.vsh");
            contains(cloud, "#include shadowcoords.vsh", "cloud map shared shadow include");
            contains(cloud, "#include fogandlight.vsh", "cloud map shared fog include");
            contains(cloud, "CARLBOOTSTRAP_RGBAFOG_OUT_DEFINED",
                    "cloud map root receives a guarded fog output fallback");
            contains(cloud, "out vec4 shadowCoordsFar;", "cloud map root shadow output");
            contains(cloud, "out float blockBrightness;", "cloud map root block brightness");
            contains(cloud, "shadowCoordsFar = vec4(0.0);", "cloud map defaults");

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
