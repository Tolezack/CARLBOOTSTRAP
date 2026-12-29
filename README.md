# CARLBOOTSTRAP — controles USB/OTG, teclado, mouse e toque

O launcher inclui uma camada de compatibilidade para controles físicos USB e
Bluetooth, incluindo adaptadores PS2→USB conectados por USB-C OTG. Controles
publicados pelo Android são tratados pelo InputManager. Para o adaptador
**Microntek USB Joystick (VID 0079 / PID 0006)**, também existe uma segunda via:
leitura USB HID direta da interface interrupt-IN, quando o Android enumera o
dispositivo no barramento USB mas não cria um dispositivo de entrada.

Em **Ajustes → Teclado, mouse e controle**, abra **CONFIGURAR CONTROLE FÍSICO**.
A tela mostra VID/PID, interfaces HID e os dispositivos de entrada Android. Para
o Microntek 0079:0006, há um mapeamento próprio dos 12 botões e do direcional. Ao
retomar o jogo, o Android pode solicitar autorização USB para o CARLBOOTSTRAP;
conceda-a para liberar a leitura direta. Isso não instala driver de kernel, não
altera o sistema e não exige root. Se o Microntek não aparecer nem no barramento
USB de `UsbManager`, o Android não o enumerou e o app não consegue acessar seus
relatórios HID.

Durante o jogo, use **OCULTAR** no canto superior direito para esconder os
botões virtuais; toque em **MOSTRAR** para recuperá-los. Teclado, mouse e camada
de toque original permanecem disponíveis.

## Inventário com toque direto

Ao abrir o inventário ou outro painel com cursor liberado, toque diretamente no
slot e arraste o dedo para mover itens. O toque posiciona o ponto de interação na
posição real do dedo e mantém o clique durante o arrasto; o cursor gráfico do
mouse fica oculto enquanto o controle é feito pelo dedo. Movimentos de um mouse
físico reativam o cursor normal.

O botão flutuante **CTRL** ativa/desativa Ctrl para ações modificadas em
inventários e cestos. Ele volta a desligar automaticamente quando o cursor do
jogo é capturado ao retornar ao mundo ou quando o aplicativo perde o foco.

O Vintage Story continua recebendo os eventos de clique pelo caminho de entrada
GLFW do jogo; o launcher transforma a posição e o gesto da tela sensível ao toque
em esses eventos. Isso evita depender de mover o cursor virtual separadamente.

---

## Correção de inicialização .NET 10 — 25/10/2026

Esta revisão endereça o logcat de 12:56:43 (`SIGSEGV` em `libcoreclr.so`) após
importar o runtime Bionic ARM64 10.0.13. O log mostra que o carregamento de
`hostfxr` avançou em relação ao erro anterior (`libdl.so.2` ausente), mas o
CoreCLR caiu durante a inicialização. **Não é possível provar a causa final do
SIGSEGV apenas pelo backtrace não simbolizado.**

Alterações tentadas sem criar programa .NET de teste separado:

- .NET 10 usa a API documentada `hostfxr_initialize_for_dotnet_command_line`
  com caminho absoluto de `Vintagestory.dll`, `hostfxr_run_app` e `hostfxr_close`.
  Não passa mais `<runtime>/dotnet.dll` como caminho fictício de aplicativo.
- A inicialização antiga do .NET 8 é mantida para a versão 1.21.6.
- O `MainActivity` do jogo usa o processo Android `:game`, protegendo o menu
  de um possível novo SIGSEGV. Há retorno numérico da hospedagem, logcat e
  `carl_host_trace.txt` em `files/` para erros não fatais.
- Importação de runtime .NET 10 exige hostfxr, hostpolicy e coreclr ARM64 na
  **mesma versão**, rejeitando sinais claros de dependências de glibc.
- A importação de instâncias, arquivos e os controles do menu são preservados.

Este é um **patch experimental para tentar iniciar a versão 1.22.7**. Não é
APK compilado, não inclui os dados comerciais do jogo e não comprova que o
runtime Bionic da Microsoft ou o Vintage Story 1.22.7 funcione integralmente
no Android. O backtrace do aparelho aponta para CoreCLR; se ele continuar
falhando, será preciso simbolizar a falha de runtime (`libcoreclr.so`,
BuildId, símbolos .NET) e possivelmente corrigir a implementação Bionic.

Para usar: substitua no repositório GitHub os arquivos do ZIP (inclusive a
pasta `tools` e o workflow) e execute o GitHub Actions. **Faça backup dos saves
antes de instalar** e evite desinstalar o aplicativo: a assinatura de APK Debug
pode mudar entre builds do GitHub Actions. Se voltar a cair, o `logcat_crash`
terá um novo backtrace que permitirá comparar a função que falha.

---

# CARLBOOTSTRAP — configurações e teste .NET 10

Patch do CARLBOOTSTRAP Android baseado no `Temder/dnbootstrap`, destinado à compilação pelo GitHub Actions. **Este ZIP não contém APK, Vintage Story, nem runtime .NET 10 portado.** Mantém o identificador de pacote que já estava definido pelo `tools/prepare_upstream.py` e os recursos anteriores de importação de pasta.

## Menu incluído

- **Configurações: tela / gráficos / .NET** aparece no menu do CARLBOOTSTRAP.
- **Janela/tela:** alternar barras do Android (tela cheia) e área do recorte da câmera. Efeito na próxima abertura do jogo.
- **Qualidade/resolução interna:** 100%, 85% ou 75%. O launcher altera o tamanho do buffer `SurfaceView` (patch de desempenho anterior). Redução de pixels pode melhorar FPS ou alterar a nitidez; não conserta shaders incompatíveis.
- **Motor gráfico:** o único backend efetivamente presente nesta compilação é **OpenGL via ANGLE**. Vulkan via ANGLE e Zink aparecem como **não integrados** e não podem ser selecionados. Exigiriam compilação nativa dos backends e mudanças no host EGL/GLFW. Não são "opções falsas" que mudam só uma preferência.
- **Runtime:** lê `vs/vintagestory/Vintagestory.runtimeconfig.json`, exibe .NET 8 vs .NET 10, identifica `libhostfxr.so`/`libcoreclr.so` com cabeçalho ELF ARM64. A verificação ELF **não comprova** que o runtime seja compatível com Android/Bionic.
- **.NET 10 experimental:** aceita escolher um `.tgz` **somente se o usuário já tiver um port Android ARM64/Bionic confiável**. Extrai com limites de tamanho, rejeita links e caminhos inseguros, guarda separado em `files/dotnet-runtime10` e preserva .NET 8 em `files/dotnet-runtime`. Se um jogo exige .NET 10 e esse runtime não existe, o menu impede um lançamento que certamente falharia. Caso exista, o host tenta usar esse diretório no lugar do antigo; sem garantias de inicialização ou renderização.

**Não use pacotes `linux-arm64`, `linux-x64` nem o .NET 10 Debian/Ubuntu**: Android usa libc Bionic, e o dnbootstrap depende de bibliotecas nativas próprias. A versão 1.22.7 também pode exigir alterações adicionais de GLFW, ANGLE, assets e dependências C# além do runtime. A atualização **não constitui suporte completo nem testado** à versão 1.22.7.

## Compilar via GitHub

1. Extraia o ZIP e copie `.github/workflows/android-arm64.yml` e os arquivos de `tools/` para a raiz do repositório CARLBOOTSTRAP. Não envie o ZIP fechado.
2. Faça commit na branch principal e execute `Actions → Build CARLBOOTSTRAP ARM64 (dnbootstrap pilot) → Run workflow`.
3. Se a compilação ficar verde, baixe o artefato gerado em *Artifacts* e instale o APK no Galaxy A16 5G.
4. Entre em **Configurações: tela / gráficos / .NET**. Primeiro teste **100%** e depois **85%** no mesmo mundo. Para 1.22.7, o menu fará o diagnóstico de .NET 10 e avisará caso falte runtime Android.

**Cuidado com os saves:** compile com o mesmo identificador e assinatura caso queira atualizar preservando os arquivos. Não desinstale o aplicativo antes de salvar os dados. O GitHub pode usar certificados de depuração diferentes.

## Testes feitos

- Sintaxe Python do patch e parse YAML.
- Aplicação das substituições em fixture dos arquivos Java do dnbootstrap já modificados pelos patches anteriores.
- Integridade do ZIP.

Ainda **não compilado no Android e não testado no seu Galaxy A16 5G**. A versão 1.21.6 continua sendo o caminho validado pelo usuário; .NET 10 é experimental.

Código original escrito para o CARLBOOTSTRAP; componentes upstream mantêm suas próprias condições de licença. Código do dnbootstrap é obtido pelo workflow e não vem incluído neste ZIP.


## Correção de compilação — 25/10/2026

Foi corrigida a geração de uma string Java em `tools/patch_dotnet10_crash.py`:
`MainActivity.java` recebia uma quebra de linha literal em `setMessage`, causando
`error: unclosed string literal` na etapa `:app:compileDebugJavaWithJavac`.
O patch agora escreve `\n\n` corretamente no código Java e valida o trecho gerado.

Para quem já usou o pacote anterior, basta substituir
`tools/patch_dotnet10_crash.py` no repositório e executar o workflow novamente.
A compilação final e a execução no Galaxy A16 5G ainda precisam de validação.


## 25/10/2026 — correção experimental do novo SIGSEGV

O `logcat_crash` mais recente mostrou que o processo `:game` cai no
`libcoreclr.so` .NET 10.0.13 em `pc=0x197e78`, exatamente igual ao crash
anterior. O carregamento hostfxr foi concluído e agora a falha parece
ocorrer durante `hostfxr_run_app`, *antes de confirmar o menu do jogo*.

Este pacote adiciona `android:allowNativeHeapPointerTagging="false"` no
`<application>` do Manifest durante a compilação, como tentativa específica
de compatibilidade do CoreCLR/Bionic ARM64 com tagged pointers em Android 16.

**Não é uma correção comprovada.** O atributo desativa uma proteção de
segurança contra uso indevido de ponteiros e é uma compatibilidade transitória
que o Android pretende remover no futuro. Destinado somente a um build de
teste privado; não recomendamos distribuir publicamente o aplicativo com
esta opção. Se persistir o mesmo `pc=0x197e78`, será necessário simbolizar
`libcoreclr.so` 10.0.13 e identificar uma correção nativa no runtime.

Mantém a instância, o runtime Bionic, a API hostfxr e o processo separado.
Não inclui binários do .NET nem do Vintage Story. Não há confirmação de
execução do jogo em dispositivo físico nesta alteração.


### CARLBOOTSTRAP: SkiaSharp 119 Android ARM64 (Vintage Story 1.22.7)

The previous APK carried a native SkiaSharp 116 library. Logs show that VS 1.22.7
requires native SkiaSharp 119.x; without it, `SkiaSharp.SKObject` throws a fatal
`System.TypeInitializationException` before the menu.

`tools/patch_skiasharp119.py` now fetches the official `SkiaSharp.NativeAssets.Android`
3.119.1 NuGet archive during GitHub Actions, checks its NuGet SHA-512 digest, extracts
only the Android ARM64 ELF and bundles it at `lib/arm64-v8a/libSkiaSharp.so` in the
APK. For .NET 10 runs, the launcher preloads it before entering managed code.
This is not a proof of successful launch; graphics/rendering may have further issues.
**Compatibility caveat:** native SkiaSharp 119 can conflict with the older managed
SkiaSharp used by Vintage Story 1.21.x. Do not treat this APK as a guaranteed fix
for the older version until separate version-aware native loading is implemented.
Do not extract a Linux ARM64 `libSkiaSharp.so` or use a glibc build.


## Desempenho inteligente (OpenGL)

Um único modo automático fica habilitado por padrão. Nas Configurações é possível
desativá-lo. O modo monitora RAM/FPS/temperatura e aprende a resolução do buffer
para a **próxima abertura do jogo**; o .NET 10 recebe ajuste moderado do GC.
Não existe troca de renderizador durante o jogo, nem Vulkan/Zink, nem encerramento
de processos do Android. Veja `NOTAS_DESEMPENHO_INTELIGENTE.txt`.


## Correção GLSL Android — compatibilidade experimental

A opção **Correção GLSL** prepara, antes de iniciar o Vintage Story, um content mod local em
`vintagestory/Mods/CarlShaderCompat`. O patcher lê os assets da própria instalação do usuário
e escreve somente os shaders alterados no mod; não substitui os arquivos originais do jogo.

A correção de interface faz com que `shadowCoordsFar`, `shadowCoordsNear` e
`blockBrightness` tenham declarações compatíveis entre vertex e fragment shaders, sem depender
de `SHADOWQUALITY` ter a mesma expansão nos dois estágios. Os shaders de fundo recebem valores
neutros; cálculos de sombra/iluminação posteriores em shaders que realmente os executam continuam
podendo sobrescrever esses valores. Também corrige a interface SSAO de `celestialobject` e fornece
`worldPosY` em `nightsky`.

**A opção não força `shadowMapQuality` nem `ssaoQuality` para zero.** Builds antigos do launcher
podiam guardar os valores originais antes de zerá-los; a nova inicialização restaura esse backup
somente quando a configuração atual ainda está em zero. Desativar a opção remove apenas a pasta
de mod que o próprio CARLBOOTSTRAP gerou.

O GitHub Actions executa um teste JVM com shaders de fixture para verificar as transformações,
a reconstrução idempotente e a remoção do mod. Isso valida o patcher, mas não substitui o teste
no Galaxy A16 com Vintage Story 1.22.8. Após instalar o APK, testar sombras em qualidade 0, 1 e 2
e SSAO ligado/desligado continua necessário. Os erros de compilação de outros passes
(`particlesquad`, `chunkliquid`, `entityanimated`, entre outros) devem ser reavaliados no novo
log; esta correção não afirma resolver todos os erros GLSL do renderer.
