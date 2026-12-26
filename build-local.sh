#!/usr/bin/env bash
# Build the CARLBOOTSTRAP ARM64 Android APK locally on CachyOS/Arch Linux.
# Run from a CARLBOOTSTRAP checkout: bash ./build-local.sh
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
BUILD_ROOT="${CARLBOOTSTRAP_BUILD_DIR:-$HOME/CARLBOOTSTRAP-local-build}"
WORK_DIR="$BUILD_ROOT/work"
OUTPUT_DIR="$BUILD_ROOT/output"
LOG_DIR="$BUILD_ROOT/logs"
LTW_REVISION="abd4672c6aadcbef7271148943f5d119c17a096b"
UPSTREAM_URL="https://github.com/Temder/dnbootstrap.git"
LTW_URL="https://github.com/MojoLauncher/LTW.git"
INSTALL_HOST_DEPS=0
CLEAN_WORK=0
BUILD_NUMBER="${BUILD_NUMBER:-}"

usage() {
    cat <<'EOF'
Uso:
  bash ./build-local.sh [opções]

Opções:
  --install-host-deps  Instala dependências básicas com pacman (usa sudo).
  --clean              Remove somente as sources de trabalho geradas pelo script.
  --help               Mostra esta ajuda.

Variáveis:
  CARLBOOTSTRAP_BUILD_DIR  Pasta de trabalho (padrão: ~/CARLBOOTSTRAP-local-build).
  BUILD_NUMBER             Número da build Android (padrão: contador local iniciado em 250).

O APK final será salvo em output/latest/CARLBOOTSTRAP-ARM64-piloto.apk.
O script não instala o APK automaticamente e não altera a instalação do jogo.
EOF
}

while (($#)); do
    case "$1" in
        --install-host-deps) INSTALL_HOST_DEPS=1 ;;
        --clean) CLEAN_WORK=1 ;;
        --help|-h) usage; exit 0 ;;
        *) echo "Opção desconhecida: $1" >&2; usage >&2; exit 2 ;;
    esac
    shift
done

mkdir -p "$BUILD_ROOT" "$LOG_DIR" "$OUTPUT_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG_FILE="$LOG_DIR/build-$STAMP.log"
exec > >(tee -a "$LOG_FILE") 2>&1

die() {
    echo
    echo "ERRO: $*" >&2
    echo "Log completo: $LOG_FILE" >&2
    exit 1
}

trap 'status=$?; if ((status != 0)); then echo; echo "Build interrompida (código $status). Veja: $LOG_FILE"; fi' EXIT

echo "============================================================"
echo " CARLBOOTSTRAP • BUILD LOCAL ARM64"
echo "============================================================"
echo "Checkout:   $SCRIPT_DIR"
echo "Workspace:  $WORK_DIR"
echo "Saída:      $OUTPUT_DIR"
echo "Log:        $LOG_FILE"
echo

[[ "$(uname -m)" == "x86_64" ]] || die "Este script espera CachyOS/Arch Linux x86_64 para compilar o APK Android ARM64."
[[ -f "$SCRIPT_DIR/tools/prepare_upstream.py" ]] || die "Execute este script dentro da raiz do repositório CARLBOOTSTRAP."
[[ -f "$SCRIPT_DIR/mods/CarlBoost.zip" ]] || die "Arquivo mods/CarlBoost.zip não encontrado no checkout."
[[ -f "$SCRIPT_DIR/DISCLAIMER.txt" ]] || die "DISCLAIMER.txt não encontrado."

if ((INSTALL_HOST_DEPS)); then
    command -v pacman >/dev/null 2>&1 || die "--install-host-deps só funciona em CachyOS/Arch com pacman."
    command -v sudo >/dev/null 2>&1 || die "sudo não encontrado."
    echo "[1/7] Instalando dependências básicas do sistema..."
    sudo pacman -S --needed git python curl wget unzip zip base-devel cmake ninja jdk17-openjdk
fi

for tool in git python3 curl unzip zip; do
    command -v "$tool" >/dev/null 2>&1 || die "Dependência ausente: $tool. Instale-a com pacman."
done

# Prefer Java 17 even if another Java version is the system default.
if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/javac" ]]; then
    JAVA_VERSION="$("$JAVA_HOME/bin/javac" -version 2>&1 | awk '{print $2}')"
else
    JAVA_VERSION=""
fi

if [[ "$JAVA_VERSION" != 17* ]]; then
    for candidate in /usr/lib/jvm/java-17-openjdk /usr/lib/jvm/jdk-17 \
                     /usr/lib/jvm/ms-openjdk-17; do
        if [[ -x "$candidate/bin/javac" ]]; then
            JAVA_HOME="$candidate"
            JAVA_VERSION="$("$JAVA_HOME/bin/javac" -version 2>&1 | awk '{print $2}')"
            break
        fi
    done
fi

if [[ "$JAVA_VERSION" != 17* ]]; then
    if command -v javac >/dev/null 2>&1; then
        DETECTED_JAVAC="$(readlink -f "$(command -v javac)")"
        DETECTED_HOME="$(cd -- "$(dirname -- "$DETECTED_JAVAC")/.." && pwd)"
        DETECTED_VERSION="$("$DETECTED_HOME/bin/javac" -version 2>&1 | awk '{print $2}')"
        if [[ "$DETECTED_VERSION" == 17* ]]; then
            JAVA_HOME="$DETECTED_HOME"
            JAVA_VERSION="$DETECTED_VERSION"
        fi
    fi
fi
[[ "$JAVA_VERSION" == 17* ]] || die "JDK 17 não encontrado. Instale com: sudo pacman -S jdk17-openjdk"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
echo "Java:       $("$JAVA_HOME/bin/java" -version 2>&1 | head -n 1)"
echo

# Locate Android SDK and sdkmanager.
SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
SDK_CANDIDATES=()
[[ -n "$SDK_ROOT" ]] && SDK_CANDIDATES+=("$SDK_ROOT")
SDK_CANDIDATES+=("$HOME/Android/Sdk" "$HOME/Android/sdk" "$HOME/.android/sdk" "/opt/android-sdk" "/usr/lib/android-sdk")

SDKMANAGER=""
for candidate in "${SDK_CANDIDATES[@]}"; do
    [[ -d "$candidate" ]] || continue
    for manager in "$candidate/cmdline-tools/latest/bin/sdkmanager" \
                   "$candidate/cmdline-tools/bin/sdkmanager" \
                   "$candidate/tools/bin/sdkmanager"; do
        if [[ -x "$manager" ]]; then
            SDK_ROOT="$candidate"
            SDKMANAGER="$manager"
            break 2
        fi
    done
done

if [[ -z "$SDKMANAGER" ]] && command -v sdkmanager >/dev/null 2>&1; then
    SDKMANAGER="$(readlink -f "$(command -v sdkmanager)")"
    if [[ -z "$SDK_ROOT" ]]; then
        SDK_ROOT="$(cd -- "$(dirname -- "$SDKMANAGER")/../../.." && pwd)"
    fi
fi

[[ -n "$SDKMANAGER" && -x "$SDKMANAGER" ]] || die "Android sdkmanager não encontrado. Instale Android SDK Command-line Tools (ou Android Studio), defina ANDROID_SDK_ROOT e rode novamente."
export ANDROID_HOME="$SDK_ROOT"
export ANDROID_SDK_ROOT="$SDK_ROOT"
export ANDROID_NDK_HOME="$SDK_ROOT/ndk/27.2.12479018"
export ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"
export PATH="$SDK_ROOT/platform-tools:$PATH"
echo "Android SDK: $ANDROID_SDK_ROOT"
echo "SDK Manager: $SDKMANAGER"
echo

if ((CLEAN_WORK)); then
    echo "Limpando apenas as sources geradas dentro de $WORK_DIR ..."
    rm -rf -- "$WORK_DIR"
fi
mkdir -p "$WORK_DIR"

# Reserve a monotonically increasing local versionCode, starting above CI pilot #249.
if [[ -z "$BUILD_NUMBER" ]]; then
    COUNTER_FILE="$BUILD_ROOT/.local-build-number"
    PREVIOUS=249
    if [[ -s "$COUNTER_FILE" ]]; then
        read -r PREVIOUS < "$COUNTER_FILE"
        [[ "$PREVIOUS" =~ ^[0-9]+$ ]] || PREVIOUS=249
        ((PREVIOUS < 249)) && PREVIOUS=249
    fi
    BUILD_NUMBER=$((PREVIOUS + 1))
    printf '%s\n' "$BUILD_NUMBER" > "$COUNTER_FILE"
fi
[[ "$BUILD_NUMBER" =~ ^[0-9]+$ ]] || die "BUILD_NUMBER precisa ser numérico."
((BUILD_NUMBER >= 1 && BUILD_NUMBER <= 2000000000)) || die "BUILD_NUMBER fora do limite Android."
export GITHUB_RUN_NUMBER="$BUILD_NUMBER"
GITHUB_SHA="$(git -C "$SCRIPT_DIR" rev-parse HEAD 2>/dev/null || echo local)"
export GITHUB_SHA
VERSION="2.0.$BUILD_NUMBER"
echo "Versão local: $VERSION (versionCode $((1000 + BUILD_NUMBER)))"
echo

echo "[2/7] Aceitando licenças e instalando plataformas/NDKs necessários..."
yes | "$SDKMANAGER" --sdk_root="$ANDROID_SDK_ROOT" --licenses >/dev/null || true
"$SDKMANAGER" --sdk_root="$ANDROID_SDK_ROOT" --install \
    "platform-tools" \
    "platforms;android-34" \
    "platforms;android-36" \
    "build-tools;36.0.0" \
    "ndk;27.2.12479018" \
    "ndk;28.2.13676358" \
    "cmake;3.22.1"

clone_or_update_upstream() {
    local destination="$WORK_DIR/upstream"
    if [[ -d "$destination/.git" ]]; then
        echo "Atualizando checkout local do dnbootstrap..."
        git -C "$destination" remote set-url origin "$UPSTREAM_URL"
        git -C "$destination" fetch --depth 1 origin master
        git -C "$destination" reset --hard FETCH_HEAD
        git -C "$destination" clean -ffd
        git -C "$destination" submodule sync --recursive
        git -C "$destination" submodule update --init --recursive --depth 1
    else
        [[ ! -e "$destination" ]] || die "$destination existe, mas não é um checkout Git. Use --clean."
        git clone --depth 1 --recurse-submodules --shallow-submodules --branch master \
            "$UPSTREAM_URL" "$destination"
    fi
    git -C "$destination" rev-parse HEAD > "$WORK_DIR/UPSTREAM_COMMIT.txt"
}

clone_or_update_ltw() {
    local destination="$WORK_DIR/ltw-capture"
    if [[ -d "$destination/.git" ]]; then
        git -C "$destination" remote set-url origin "$LTW_URL"
        git -C "$destination" reset --hard
        git -C "$destination" fetch --depth 1 origin "$LTW_REVISION"
        git -C "$destination" checkout --detach FETCH_HEAD
        git -C "$destination" clean -ffd
    else
        [[ ! -e "$destination" ]] || die "$destination existe, mas não é um checkout Git. Use --clean."
        git clone --filter=blob:none --no-checkout "$LTW_URL" "$destination"
        git -C "$destination" fetch --depth 1 origin "$LTW_REVISION"
        git -C "$destination" checkout --detach FETCH_HEAD
    fi
    [[ "$(git -C "$destination" rev-parse HEAD)" == "$LTW_REVISION" ]] \
        || die "A revisão do LTW não corresponde à versão fixada no workflow."
}

echo "[3/7] Baixando/atualizando as sources oficiais..."
clone_or_update_upstream
clone_or_update_ltw
echo "dnbootstrap: $(cat "$WORK_DIR/UPSTREAM_COMMIT.txt")"
echo "LTW:         $LTW_REVISION"
echo

echo "[4/7] Testando e compilando o LTW instrumentado (captura GLSL/ESSL)..."
python3 "$SCRIPT_DIR/tools/test_ltw_shader_capture.py"
python3 "$SCRIPT_DIR/tools/patch_ltw_shader_capture.py" \
    "$WORK_DIR/ltw-capture" "$WORK_DIR/upstream"

(
    cd "$WORK_DIR/ltw-capture"
    bash ./gradlew :ltw:assembleRelease --no-daemon --stacktrace
)

AAR="$WORK_DIR/ltw-capture/ltw/build/outputs/aar/ltw-release.aar"
[[ -s "$AAR" ]] || die "LTW instrumentado não gerou ltw-release.aar."
mkdir -p "$WORK_DIR/upstream/app/libs"
cp "$AAR" "$WORK_DIR/upstream/app/libs/ltw-capture.aar"

python3 - "$WORK_DIR/upstream/app/libs/ltw-capture.aar" <<'PY'
from pathlib import Path
from zipfile import ZipFile
import sys

aar = Path(sys.argv[1])
if not aar.is_file() or aar.stat().st_size < 1024:
    raise SystemExit("LTW AAR ausente ou pequeno demais.")
with ZipFile(aar) as archive:
    native = [name for name in archive.namelist()
              if name.endswith("arm64-v8a/libltw.so")]
if not native:
    raise SystemExit("O AAR instrumentado não contém arm64-v8a/libltw.so.")
print("LTW ARM64 instrumentado validado:", aar.stat().st_size, "bytes")
for name in native:
    print("  ", name)
PY

UPSTREAM="$WORK_DIR/upstream"
TOOLS="$SCRIPT_DIR/tools"

echo "[5/7] Aplicando patches CARLBOOTSTRAP e executando testes..."
python3 "$TOOLS/test_prepare_upstream_version.py"
python3 "$TOOLS/prepare_upstream.py" "$UPSTREAM"
python3 "$TOOLS/patch_folder_menu.py" "$UPSTREAM"
python3 "$TOOLS/patch_performance.py" "$UPSTREAM"
python3 "$TOOLS/patch_settings.py" "$UPSTREAM"
python3 "$TOOLS/test_runtime_manager.py"
python3 "$TOOLS/patch_instances.py" "$UPSTREAM"
python3 "$TOOLS/test_tar_paths.py"
python3 "$TOOLS/patch_resolution_custom.py" "$UPSTREAM"
python3 "$TOOLS/patch_graphics_installer.py" "$UPSTREAM"
python3 "$TOOLS/patch_telemetry.py" "$UPSTREAM"
python3 "$TOOLS/patch_instance_install_fix.py" "$UPSTREAM"
python3 "$TOOLS/patch_dotnet10_crash.py" "$UPSTREAM"
python3 "$TOOLS/patch_skiasharp119.py" "$UPSTREAM"
python3 "$TOOLS/patch_android_gc_world.py" "$UPSTREAM"
python3 "$TOOLS/test_world_compat.py"
python3 "$TOOLS/test_optimization_v1.py"
python3 "$TOOLS/patch_optimization_v1.py" "$UPSTREAM"
python3 "$TOOLS/patch_smart_performance.py" "$UPSTREAM"
python3 "$TOOLS/test_smart_performance.py"
python3 "$TOOLS/test_gui_patch_compat.py"
python3 "$TOOLS/patch_keyboard_mouse_overlay.py" "$UPSTREAM"
python3 "$TOOLS/test_keyboard_mouse_overlay.py"
python3 "$TOOLS/patch_overlay_options.py" "$UPSTREAM"
python3 "$TOOLS/patch_physical_gamepad.py" "$UPSTREAM"
python3 "$TOOLS/test_physical_gamepad.py"
python3 "$TOOLS/patch_shader_guard.py" "$UPSTREAM"
python3 "$TOOLS/test_carlboost_patch.py"
python3 "$TOOLS/test_launcher_gui.py"
python3 "$TOOLS/test_catalog_manager.py"
python3 "$TOOLS/test_json5.py"
python3 "$TOOLS/test_player_profile.py"
python3 "$TOOLS/test_diagnostics.py"

echo "[6/7] Compilando APK Android ARM64..."
(
    cd "$UPSTREAM"
    [[ -f gradlew ]] || die "gradlew ausente no dnbootstrap."
    [[ -f gradle/wrapper/gradle-wrapper.jar ]] || die "gradle-wrapper.jar ausente."
    python3 - <<'PY'
from pathlib import Path
path = Path("gradlew")
raw = path.read_bytes()
path.write_bytes(raw.replace(b"\r\n", b"\n"))
PY
    bash ./gradlew :app:assembleDebug --no-daemon --stacktrace
)

APK="$UPSTREAM/app/build/outputs/apk/debug/app-debug.apk"
python3 "$TOOLS/verify_gc_world_apk.py" "$APK"
python3 "$TOOLS/verify_apk.py" "$APK"
[[ -s "$APK" ]] || die "APK final ausente."

echo "[7/7] Organizando resultado..."
VERSION_DIR="$OUTPUT_DIR/$VERSION"
LATEST_DIR="$OUTPUT_DIR/latest"
STAGE_DIR="$(mktemp -d "$OUTPUT_DIR/.stage.XXXXXX")"
cleanup_stage() { rm -rf -- "$STAGE_DIR"; }
trap 'status=$?; cleanup_stage; if ((status != 0)); then echo "Build interrompida (código $status). Veja: $LOG_FILE"; fi' EXIT

cp "$APK" "$STAGE_DIR/CARLBOOTSTRAP-ARM64-piloto.apk"
cp "$SCRIPT_DIR/mods/CarlBoost.zip" "$STAGE_DIR/CarlBoost.zip"
cp "$SCRIPT_DIR/DISCLAIMER.txt" "$STAGE_DIR/DISCLAIMER.txt"
cp "$WORK_DIR/UPSTREAM_COMMIT.txt" "$STAGE_DIR/UPSTREAM_COMMIT.txt"

cat > "$STAGE_DIR/BUILD_INFO.txt" <<EOF
CARLBOOTSTRAP local build
Version: $VERSION
Android versionCode: $((1000 + BUILD_NUMBER))
Build number: $BUILD_NUMBER
CARLBOOTSTRAP commit: $GITHUB_SHA
dnbootstrap commit: $(cat "$WORK_DIR/UPSTREAM_COMMIT.txt")
LTW commit: $LTW_REVISION (instrumented)
Workspace: $WORK_DIR
EOF

(
    cd "$STAGE_DIR"
    sha256sum CARLBOOTSTRAP-ARM64-piloto.apk CarlBoost.zip > SHA256SUMS.txt
)

mkdir -p "$VERSION_DIR"
cp -a "$STAGE_DIR/." "$VERSION_DIR/"
rm -rf -- "$LATEST_DIR"
mv "$STAGE_DIR" "$LATEST_DIR"
trap - EXIT

echo
echo "============================================================"
echo " BUILD LOCAL CONCLUÍDA"
echo "============================================================"
echo "Versão:  $VERSION"
echo "APK:     $LATEST_DIR/CARLBOOTSTRAP-ARM64-piloto.apk"
echo "SHA256:  $LATEST_DIR/SHA256SUMS.txt"
echo "Log:     $LOG_FILE"
echo
echo "Instalação opcional por ADB:"
echo "  adb install -r \"$LATEST_DIR/CARLBOOTSTRAP-ARM64-piloto.apk\""
echo
echo "Sources e cache de build permanecem em: $WORK_DIR"
