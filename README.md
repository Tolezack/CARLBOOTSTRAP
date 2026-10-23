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
