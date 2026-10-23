# CARLBOOTSTRAP — piloto .NET ARM64 sem Box64

**Este é um construtor de APK experimental, não um APK pronto**. Mantém intacto o seu CARLBOOTSTRAP Godot. Usa código-fonte de terceiros apenas durante a compilação no GitHub Actions; NÃO contém os arquivos do projeto dnbootstrap nem o Vintage Story.

## Como testar no Galaxy A16 5G com pouca internet

1. Faça um repositório GitHub **privado** com o conteúdo desta pasta `CARLBOOTSTRAP_ARM64_BUILD` (incluindo a pasta `.github`).
2. Abra **Actions** → **Build CARLBOOTSTRAP ARM64 (dnbootstrap pilot)** → **Run workflow**.
3. O servidor do GitHub vai baixar dependências e compilar; o celular só baixa o APK final.
4. Se a compilação terminar com sucesso, baixe o artefato **CARLBOOTSTRAP-ARM64-APK** e extraia o `CARLBOOTSTRAP-ARM64-piloto.apk`.
5. Instale no celular. É um **aplicativo separado** (`org.carlbootstrap.arm64test`), apesar de se chamar CARLBOOTSTRAP na tela.
6. Importe seu Vintage Story **1.21.6 Linux tar.gz completo**, com `assets`; teste a abertura. O primeiro boot pode ser lento.
7. Se travar, procure o log interno do APK piloto pelo gerenciador de arquivos integrado ou `adb logcat`; veja `UPSTREAM_COMMIT.txt` para saber a versão compilada.

**Sem promessa de FPS ou funcionamento.** O fork do dnbootstrap usa uma Activity/SurfaceView própria, GLFW Android, OpenAL e um runtime .NET ARM64 adaptado. Ele **não** pode simplesmente ser colado dentro do antigo `.aar` do Godot. O objetivo do piloto é provar o motor sem Box64 primeiro.

## Arquivos

- `.github/workflows/android-arm64.yml`: compila no GitHub (NDK/Gradle remotos).
- `tools/prepare_upstream.py`: altera identificador, rótulo e robustez do carregador, após clonar o código externo.
- `tools/verify_apk.py`: confirma binários ARM64 e arquivos do runtime no APK.
- `DISCLAIMER.txt`: direitos, limites e identificação separada do aplicativo.

## Direito autoral e licença

O código original do **CARLBOOTSTRAP Godot** continua sob MIT. O dnbootstrap de terceiros não exibiu licença explícita nos repositórios consultados; logo, **este pacote não declara o código dele como MIT** nem o redistribui. Para lançar publicamente uma versão conjunta open source, é preciso autorização/licença dos autores e revisão das licenças do GLFW modificado, runtime .NET e bibliotecas.

Fontes: https://github.com/Temder/dnbootstrap e https://github.com/VSMobile/dnbootstrap

## Diferença importante

Esse pacote ainda não integra a Activity nativa dentro do APK Godot. O botão experimental no Godot **tenta abrir o APK piloto**, se estiver instalado, por deep link `carlbootstrap-arm64://launch`. Assim podemos preservar sua instalação do jogo no launcher Godot enquanto validamos o motor nativo. O APK piloto precisará importar o arquivo `.tar.gz` de novo.

O projeto fonte upstream pode mudar e causar falhas de compilação: o script para com erro claro caso as partes esperadas mudem. Nenhum APK foi compilado nem executado aqui.
