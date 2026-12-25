# CARLBOOTSTRAP 2.0 — launcher landscape

A interface inicial agora abre em **modo paisagem**, com a imagem Reference/10.jpg
como fundo, camada escura translúcida, navegação lateral e superfícies quadradas
sem o estilo de botões arredondados da versão anterior.

- **Versões:** abre o arquivo externo VSVersions dentro do launcher e encaminha
  downloads HTTPS para o gerenciador de downloads do Android. O catálogo oferece
  clientes Windows/macOS/Linux; pacotes Linux x64/glibc não são runtime Android ARM64/Bionic.
- **Mods:** abre o Mod DB oficial no app. Ao tocar em Download, o launcher valida
  domínio HTTPS, limite de tamanho e o modinfo.json na raiz do ZIP antes de
  instalar na pasta Mods da instância ativa. A guia Instalados permite apagar ZIPs.
- **Arquivos e instâncias:** continuam separados por instalação. O gerenciador de
  mods usa a pasta de dados da instância atual para não misturar saves ou Mods.

O workflow copia Reference/10.jpg para os assets do APK, instala as telas de
catálogo, testa a integração e só então compila. O uso do WebView exige Internet.
O catálogo de mods é um serviço externo e depende da disponibilidade do Mod DB.

---
# CARLBOOTSTRAP — teclado, mouse e botão de ocultar controles

Esta atualização retira **completamente do APK** a tentativa de reconhecer/remapear
controles físicos PS2/Xbox/PlayStation. Mantém **teclado, mouse e os botões virtuais
originais** do dnbootstrap, além de OpenGL, Desempenho Inteligente e Turbo Agressivo.

Durante o jogo, use **OCULTAR** no canto superior direito para esconder os
botões virtuais; toque em **MOSTRAR** para recuperá-los. O toque normal de
câmera/cursor permanece funcionando e a escolha fica salva.

O workflow usa `tools/patch_keyboard_mouse_overlay.py` em vez do antigo patch
de controle físico. Leia `NOTAS_TECLADO_MOUSE_OCULTAR.txt` para instruções e
limitações.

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


---

## CARLBOOTSTRAP 2.0.0 — runtime .NET automático (24/12/2026)

Esta revisão substitui o antigo fluxo de importar manualmente um runtime .NET 10.
Ao selecionar/instalar uma versão do Vintage Story, o launcher lê
`Vintagestory.runtimeconfig.json`, identifica o framework `Microsoft.NETCore.App`
e prepara a linha de runtime correspondente.

- **.NET 8:** preserva o runtime Android/Bionic já incluído e usado nas
  instalações 1.21.x. Se estiver ausente ou incompatível, não há pacote Bionic
  estável oficial no manifesto atual; use a importação local de um runtime
  confiável da mesma linha .NET.
- **.NET 10:** a Microsoft ainda publica um runtime estável
  `linux-bionic-arm64`; o gerenciador seleciona o patch Bionic mais recente
  disponível no manifesto (atualmente 10.0.15), em uma pasta independente
  `dotnet-runtime10`.
- **.NET 6, 7, 8, 9 e 11:** mantém qualquer runtime Bionic local compatível.
  Se estiver ausente, a tela permite importar um pacote Bionic ARM64 confiável
  da mesma linha .NET. Os canais sem asset estável oficial não usam Linux
  ARM64/glibc como substituto.
- As versões .NET 6–9 usam o caminho legado do hostfxr; .NET 10+ usa a API
  moderna do hostfxr.
- O gerenciador consulta os metadados oficiais da Microsoft para o canal
  `major.minor`, escolhe o pacote `linux-bionic-arm64` quando publicado,
  baixa em arquivo temporário e confere o SHA-512 antes de extrair. Para linhas
  sem esse asset, há importação local com validação da versão e arquitetura.
- A extração rejeita caminhos fora da pasta temporária, links e tipos especiais,
  limita tamanho/quantidade de arquivos e valida `hostfxr`, `hostpolicy` e
  `coreclr` ARM64 antes de trocar a instalação. O runtime anterior é restaurado
  se a validação falhar.
- A tela de configurações permite verificar/preparar o runtime manualmente; o
  mesmo processo acontece automaticamente antes de iniciar o jogo.
- A compilação passa a usar `versionCode 2` / `versionName 2.0.0` e o workflow
  também roda em Pull Requests para compilar o APK e validar as correções.

**Compatibilidade não é a mesma coisa que inicialização garantida.** O RID
`linux-bionic-arm64` é diferente de `linux-arm64` (glibc) e foi escolhido por
ser o pacote Bionic apropriado para esse ambiente Android/Termux. Um ELF ARM64
válido ainda não prova que todas as dependências nativas, GLFW, ANGLE, SkiaSharp
ou o próprio Vintage Story funcionarão nessa versão de Android. A linha 1.21.x
com o runtime .NET 8 já incluído é o caminho previamente testado; o download
automático .NET 10 e os runtimes locais importados precisam de teste real no
aparelho e com os arquivos do jogo correspondentes. Os metadados estáveis
consultados não oferecem runtime Bionic para .NET 8/9/11 nem .NET 6/7.

Faça backup dos mundos/saves antes de atualizar. O APK Debug pode não manter a
mesma assinatura entre builds do GitHub Actions; evite desinstalar o app sem
exportar seus dados. O workflow não inclui arquivos comerciais do Vintage Story.



## Interface mobile inspirada no VS Launcher

A nova tela inicial foi reorganizada para celular com quatro áreas: Início,
Instalações, Arquivos e Ajustes. Ela usa cartões em verde escuro/translúcido,
realces âmbar/verde e um rodapé fixo com a instância ativa e o botão Jogar,
seguindo a referência visual da pasta `Reference/`.

Os controles existentes foram preservados: selecionar/criar/apagar instâncias,
importar `.tar.gz`, copiar pastas modificadas, importar DLLs/texturas, abrir
arquivos do jogo e abrir Mods/Saves. O menu de Ajustes leva à configuração de
tela/gráficos/.NET. A loja de mods e a navegação de versões do launcher desktop
não foram simuladas, pois ainda não existem esses serviços no app Android.


## Compilar no PC CachyOS com runner local

O workflow ARM64 agora seleciona um runner com as etiquetas
`self-hosted`, `linux`, `x64`, `cachyos` e `carlbootstrap`.
Ele executa no mesmo computador CachyOS usado pelo SkyTears, sem consumir
minutos de runner hospedado pelo GitHub.

**Atenção:** o runner atualmente registrado no SkyTears pertence somente ao
repositório SkyTears; o GitHub não compartilha runners de repositório entre
projetos. Para manter os dois projetos funcionando, registre uma segunda
instância no mesmo PC, em uma pasta e serviço separados. Não remova nem
reconfigure `~/actions-runner`, que continua sendo do SkyTears.

### Registrar a segunda instância

1. No GitHub, abra `Tolezack/CARLBOOTSTRAP → Settings → Actions → Runners`.
2. Clique em **New self-hosted runner**, selecione **Linux** e **x64**. O GitHub
   exibirá os comandos e um token temporário de registro.
3. Crie uma pasta separada (por exemplo, `~/actions-runner-carlbootstrap`),
   baixe e extraia nela o pacote indicado pelo GitHub.
4. No comando de configuração exibido pelo GitHub, use a URL do CARLBOOTSTRAP,
   o token temporário, um nome como `CachyOS-CARLBOOTSTRAP` e as etiquetas
   adicionais `cachyos,carlbootstrap`. Exemplo do formato do comando:

   ```bash
   ./config.sh --url https://github.com/Tolezack/CARLBOOTSTRAP --token TOKEN_TEMPORARIO --name CachyOS-CARLBOOTSTRAP --labels cachyos,carlbootstrap
   ```

   Substitua `TOKEN_TEMPORARIO` pelo token mostrado pelo GitHub. Não compartilhe
   esse token nem o salve no repositório.
5. Instale e inicie o serviço dessa nova pasta:

   ```bash
   sudo ./svc.sh install
   sudo ./svc.sh start
   sudo ./svc.sh status
   ```

Quando o runner aparecer como **Idle/Online** em Settings → Actions → Runners,
o job da branch `update/automatic-dotnet-runtime` poderá ser executado no PC.
A compilação instala/configura Java e Android SDK dentro do workflow; os arquivos
de trabalho ficam separados dos arquivos do SkyTears.

Por segurança, PRs vindos de forks continuam usando `ubuntu-24.04`; somente
branches do próprio CARLBOOTSTRAP podem executar no runner local. Isso evita
que código enviado por terceiros em um fork seja executado diretamente no PC.
