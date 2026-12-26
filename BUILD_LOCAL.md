# Compilar o CARLBOOTSTRAP localmente no CachyOS

O script `build-local.sh` prepara uma área de trabalho separada e compila o APK ARM64 do launcher usando a mesma sequência de patches, LTW instrumentado, SDK, NDK e testes do GitHub Actions.

## Pré-requisitos

- CachyOS/Arch Linux x86_64.
- JDK 17.
- Android SDK Command-line Tools (ou Android Studio) com `sdkmanager`.
- Git, Python 3, unzip, zip e curl.

O script pode instalar dependências básicas com `--install-host-deps`, mas não instala Android Studio nem as Command-line Tools. Caso o SDK esteja em uma pasta personalizada, defina `ANDROID_SDK_ROOT` antes de executar.

## Executar

Na raiz do checkout CARLBOOTSTRAP:

```bash
bash ./build-local.sh --install-host-deps
```

Na primeira execução, o SDK Manager instala Android 34/36, Build Tools 36, NDK 27.2 e 28.2 e CMake 3.22.1. Depois o script baixa o dnbootstrap e o LTW fixado, constrói o AAR ARM64 instrumentado e gera o APK.

## Onde ficam os arquivos

A pasta padrão é:

```text
~/CARLBOOTSTRAP-local-build/
├── work/
│   ├── upstream/
│   ├── ltw-capture/
│   └── UPSTREAM_COMMIT.txt
├── output/
│   ├── latest/
│   └── 2.0.<build>/
└── logs/
```

O APK fica em `output/latest/CARLBOOTSTRAP-ARM64-piloto.apk`. O script não instala o APK automaticamente.

Para instalar manualmente com ADB:

```bash
adb install -r ~/CARLBOOTSTRAP-local-build/output/latest/CARLBOOTSTRAP-ARM64-piloto.apk
```

## Opções

- `--clean`: apaga somente as sources de trabalho em `work/`; mantém APKs de saída e logs.
- `BUILD_NUMBER=300 bash ./build-local.sh`: define manualmente o número da versão.
- `CARLBOOTSTRAP_BUILD_DIR=/outra/pasta bash ./build-local.sh`: muda o diretório de trabalho.

Este script compila o APK do launcher CARLBOOTSTRAP Android ARM64, não recompila os binários proprietários do Vintage Story. O dnbootstrap e o LTW são obtidos de seus repositórios de origem.
