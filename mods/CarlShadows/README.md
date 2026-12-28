# CARL Shadows 0.6.36

## 0.6.36 — Adia a composição da GUI completa até o usuário abrir

- O log Android mais recente passou a mostrar SIGSEGV em `OggDecoder.OggToWav` / `MemoryStream.Write`, na thread de carregamento de áudio do Vintage Story. Esse stacktrace não identifica qual OGG está sendo decodificado e não aponta para uma função do CARL Shadows.
- Para reduzir trabalho e alocação simultâneos durante a inicialização, o mod agora registra apenas o botão compacto **SOMBRAS** e o atalho **F7**. A janela completa (590×650, com controles e superfícies Cairo) só é construída na primeira solicitação do usuário.
- A janela continua usando título estático e botão normal **FECHAR**; não reintroduz `AddDialogTitleBar` nem o caminho Cairo GaussianBlur que causou o crash anterior.
- Esta alteração reduz a composição da GUI durante a carga de assets/áudio, mas **não confirma nem garante a correção do decoder OGG**. A próxima execução é necessária para verificar se o SIGSEGV persiste.
- Mantém o renderizador Native 0.6.10, receiver GLES 3.0, visualização magenta, diagnóstico ao vivo e a opção SOMBRAS/F7. Não altera o APK.

## 0.6.35 — Corrige crash Android ao compor a GUI

- Remove `AddDialogTitleBar` do configurador. No Android, o `GuiElementDialogTitleBar.ComposeTextElements` acionava `Cairo.GaussianBlur` e causava SIGSEGV nativo durante `StartClientSide`, antes do primeiro frame do renderer.
- Substitui a barra por título estático e botão `FECHAR`, sem o caminho Cairo de blur que aparece no stacktrace. Os sliders, switches, botão SOMBRAS/F7 e o painel Native ao vivo são mantidos.
- Mantém o perfil de diagnóstico Native puro da 0.6.34 e todas as alterações do passe Native 0.6.10.
- Não altera APK nem a captura de sombras. A correção se limita à montagem da janela.


## 0.6.34 — Recupera o caminho Native da 0.6.10 e adiciona diagnóstico visual em tempo real

- Restaura o passe de anexos Native para o `Chunkshadowmap` original da 0.6.10, sem selecionar a variante `Chunkshadowmap_NoSSBOs`; a seleção de entidades volta a usar a posição do jogador como referência, como no caminho conhecido.
- Mantém o receiver em GLSL ES 3.0 (`#version 300 es`) para o OpenGL ES do Android. Não copia o `#version 330 core` desktop da implementação antiga.
- Na primeira inicialização desta versão, migra a configuração uma única vez para Native ligado, Voxel desligado, diagnóstico ligado, GUI ligada e visualização Native magenta ligada. O perfil é persistido; as opções podem ser alteradas normalmente depois.
- A tela F7 / botão tátil **SOMBRAS** agora mostra contagens em tempo real de capturas, desenhos do receptor, casters de entidades/blocos, validade da textura, estado de shader/malha e a última falha.
- O modo magenta mostra apenas pixels que passaram pela comparação de profundidade Native. Uma tela sem magenta, mesmo com capturas e desenhos bem-sucedidos, indica que a comparação não encontrou pixels de sombra.
- Desative **Visualização isolada Native em magenta** na própria GUI para voltar à composição escura normal. Salve a configuração para manter a escolha.
- Não altera o APK. A CI valida estrutura e testes estáticos; a confirmação visual continua sendo feita no dispositivo.
## 0.6.32 — Corrige a compilação dos callbacks da interface

## 0.6.32 — Corrige a compilação dos callbacks da interface

- Qualifica explicitamente `System.Func<CarlShadowsConfig, bool, bool>` nos callbacks do configurador, evitando a ambiguidade com `Vintagestory.API.Common.Func` no compilador Roslyn do jogo.
- Corrige os erros `CS0104`, `CS1503` e `CS1955` registrados no log; mantém o botão de toque `SOMBRAS`, o atalho F7 e os ajustes de renderização em tempo real.
- Não altera a lógica do renderer Native/Voxel nem os shaders.

## 0.6.31 — Botão de toque para Android

## 0.6.31 — Botão de toque para Android

- Adiciona um botão compacto `SOMBRAS` no canto superior direito do HUD para abrir o configurador por toque, sem depender de teclado físico.
- Mantém `F7` como atalho no PC, configurável no menu Controles. `EnableInGameGui` controla o painel, o botão de toque e o atalho.
- O botão do HUD não captura teclado nem cliques fora da própria área.


## 0.6.30 — Configurador dentro do Vintage Story

- Adiciona `EnableInGameGui` (padrão `true`). Quando ativo, registra uma janela do próprio Vintage Story para editar as configurações enquanto o mundo está aberto.
- A janela abre com `F7` por padrão (tecla alterável em Controles) e também por um pequeno botão `SOMBRAS` no canto superior direito, acessível por toque no Android. Desativar `EnableInGameGui` remove os dois acessos após reiniciar o jogo.
- Permite alterar em tempo real o intervalo do mapa Native (16–250 ms), a reconstrução das sombras de entidades Voxel (33–1000 ms) e a atualização da máscara de terreno/DDA (500–10000 ms).
- `SyncNativeShadowToCamera` faz a captura Native em cada callback de renderização `Opaque`, em vez de usar um temporizador em ms. Isso acompanha cada quadro da câmera, mas pode ser muito mais pesado, especialmente no Android.
- Inclui controles em tempo real para `EnableNativeDiagnostics` e `NativeDebugView`. As alterações são aplicadas imediatamente; `Salvar configurações` grava `Mods/CarlShadows/carlshadows.json` para os próximos inícios.
- `Restaurar padrões` retorna os temporizadores a 33/150/2500 ms, desativa a sincronização por quadro, mantém o diagnóstico ligado e a visualização magenta desligada.


## 0.6.29 — Entidades e blocos parciais no Voxel

- Reativa no caminho Voxel a projeção de sombras do jogador e de criaturas próximas, usando as partes da forma da entidade e uma malha própria com bordas suavizadas.
- Atualiza as sombras de entidades a cada 150 ms para limitar o custo de CPU no Android. Entidades próximas deixam de depender de `Entity.IsRendered`, que pode variar com o enquadramento da câmera.
- O DDA passa a testar o volume de colisão do bloco atingido pelo raio solar. Isso permite sombras em cercas, slabs, blocos JSON e outras formas parciais quando elas expõem caixas de colisão.
- Plantas em formato Cross usam um teste geométrico das duas diagonais; folhas e modelos sem caixas de colisão recebem um fallback conservador em volume Voxel, em vez de serem ignorados.
- Native continua independente. Quando Native desenha com sucesso, ele mantém as silhuetas reais do motor e o Voxel não desenha a segunda malha; quando Native está desligado ou falha, Voxel desenha terreno e entidades.
- O caminho Voxel continua sendo uma aproximação geométrica: recortes por textura e silhuetas exatas de modelos arbitrários ainda dependem do Native.


## 0.6.28 — Restaura o fallback Voxel quando Native não desenha

- Corrige uma falha de caminho: o Voxel era construído somente em modo Voxel-only. Com Native e Voxel selecionados, o código criava apenas o receptor combinado; se o mapa Native estivesse inválido ou o receptor falhasse, o método retornava antes de desenhar também a máscara Voxel.
- Agora a malha Voxel independente é construída sempre que `UseVoxelTerrainShadows=true`, e o shader Voxel é compilado mesmo com Native ligado.
- O receptor Native é tentado primeiro. Se não conseguir desenhar, a malha Voxel é exibida como reserva. Quando Native desenha normalmente, as duas máscaras continuam combinadas no mesmo receptor, sem duplicar o overlay.
- `NativeDebugView=true` continua isolando exclusivamente o Native em magenta e suprime o fallback Voxel durante esse teste. Para sombras normais, deixe `NativeDebugView=false`.
- Não altera a projeção, a frequência de captura, o PCF, o bias nem o APK.

## Configuração necessária para o fallback

No arquivo `Mods/CarlShadows/carlshadows.json`, use:

```json
{
  "Enabled": true,
  "UseNativeSilhouetteShadows": true,
  "UseVoxelTerrainShadows": true,
  "EnableNativeDiagnostics": true,
  "NativeDebugView": false
}
```

Para testar apenas o Voxel, defina `UseNativeSilhouetteShadows=false` e mantenha `UseVoxelTerrainShadows=true`.


## 0.6.27 — Diagnóstico do flicker Native

- Adiciona `EnableNativeDiagnostics`: registra a cada 1,5 s tentativas/sucessos/falhas de captura, tempo de captura, idade e intervalo do último mapa, IDs das texturas ativa/em construção/amostrada, verificação de que o receptor amostrou o framebuffer ativo, contagem de casters de entidades/blocos, falhas do receptor e motivo da última falha.
- Registra a variação entre capturas da matriz light-space, posição do jogador, CameraPos e direção solar, além do deslocamento atual da câmera desde a origem armazenada no mapa. Isso separa movimento real de câmera/jogador de mudanças inesperadas da projeção.
- Adiciona `NativeDebugView`: exibe somente a máscara Native em magenta, sem camada Voxel/DDA nem o overlay escuro normal. Se o magenta piscar, a oscilação está no mapa Native ou na comparação/projeção; se ficar estável enquanto o modo normal pisca, o problema está na composição/estado visual após a comparação.
- O diagnóstico não altera frequência de captura, matrizes, PCF ou bias. Não faz leitura de pixels da GPU e não cria APK novo.

**Como usar:** em Mods instalados, abra a engrenagem do CARL Shadows e deixe `EnableNativeDiagnostics=true`. Primeiro teste com `NativeDebugView=false`; depois ative `NativeDebugView=true` para o teste magenta. Reinicie o Vintage Story após salvar e reproduza o flicker por alguns segundos. Procure no log por `[CARL Shadows][NATIVE-DIAG]`.


## 0.6.26 — Usa GLSL ES 3.0 e adia a criação dos shaders

- Mantém a captura de silhuetas nos shaders nativos do Vintage Story presentes no repositório: `Chunkshadowmap` para blocos e `Shadowmapentityanimated` para jogador/mobs. O mod continua obtendo as variantes pelo `IRenderAPI`, sem duplicar os includes de vertex warp, UBO de animação ou seleção SSBO.
- Converte os quatro shaders próprios do CARL Shadows (receptor nativo e fallback voxel) de `#version 330 core` para `#version 300 es`, com `highp` explícito para float e int, compatível com o contexto OpenGL ES do Android/Mali.
- Não compila programas GLSL no construtor executado durante `StartClientSide`. A criação dos shaders e dos framebuffers ocorre no primeiro callback do estágio `Opaque`, quando o contexto de renderização está ativo; falhas continuam isoladas e podem ser retentadas sem derrubar o render loop.
- Mantém as máscaras Native/Voxel, PCF 3x3, captura dupla e resolução 1024×1024. Não altera o APK nem a estrutura de três arquivos usada pelo atualizador do mod.


## 0.6.25 — Estabiliza a grade Native e corrige acne de sombra

- A grade de texels da projeção Native agora é ancorada em `player.Pos`, enquanto `CameraPos` continua sendo usada como origem relativa do renderer. O balanço da câmera/cabeça não desloca mais a grade quando o jogador está parado.
- Adiciona `normal-offset shadow sampling` no receptor: a comparação de profundidade é deslocada alguns milímetros ao longo da normal do terreno, com intensidade adaptada à altura do sol.
- Ajusta o depth bias para um intervalo menor, evitando que a comparação descarte sombras pequenas ou próximas.
- Substitui o PCF 3x3 uniforme por uma filtragem 3x3 ponderada (kernel tent), mantendo o filtro compacto para preservar silhuetas de jogadores e mobs.
- Reduz o offset geométrico do receptor Native de 0,075 para 0,025 bloco; o offset de amostragem fica separado da altura visual do plano.
- Mantém as opções Native/Voxel independentes, a captura dupla e a versão do APK inalterada. A confirmação visual ainda depende do teste no aparelho.

## 0.6.24 — Corrige o descarte cruzado das camadas e mede os casters

- Corrige a composição Native + Voxel/DDA: uma coordenada nativa inválida ou fora do mapa de profundidade não descarta mais o fragmento inteiro. O shader calcula a sombra nativa somente quando a projeção é válida e mantém a máscara voxel independente.
- Adiciona o diagnóstico `Voxel receiver mask probe`, com a quantidade de células DDA efetivamente não nulas e a força máxima da máscara.
- Adiciona o diagnóstico `Native block raster probe`, separando a quantidade de casters em cache, as chamadas de desenho de meshes e os casters sem geometria.
- Mantém as configurações salvas sem alterar Native/Voxel, a projeção travada por texel, o framebuffer duplo e a recuperação do shader receptor.
- Não altera o APK.

## 0.6.23 — Recupera o shader descartado e estabiliza o receptor

- Corrige a falha vista no log da 0.6.22: o receptor capturava `Can't use a disposed shader!` dentro de um `catch` local, sem invalidar o programa antigo; agora agenda a reconstrução no próximo frame e preserva o último mapa válido.
- Mantém Native e Voxel/DDA combinados em uma única malha receptora quando ambas as opções estão marcadas. A 0.6.12 desenhava dois planos separados no mesmo offset, o que podia causar z-fighting/flicker; a composição evita essa sobreposição.
- Mantém a projeção camera-relative com grade de luz travada por texel. A mesma matriz e a compensação entre a `CameraPos` da captura e a atual são usadas para que o receptor permaneça no mesmo ponto do mundo enquanto a câmera se move.
- Não altera as opções salvas, mantém a captura dupla e o offset de 0,075 bloco. Não altera o APK.
- Se o renderer perder o programa do receptor após um reload do shader, o mod descarta a referência antiga e recria o programa sem apagar o último mapa de profundidade válido.

- Mantém a projeção estabilizada por texel da 0.6.21.
- Restaura o comportamento de textura do commit 0.6.10: o passe animado mantém o atlas que o renderer do Vintage Story já vinculou, sem substituir manualmente `entityTex` no meio da captura. O log informa se o atlas foi encontrado e seu ID.
- A busca de entidades volta a usar `CameraPos`, como no commit que exibia a sombra.
- Quando Native e Voxel/DDA estão ambos selecionados, o DDA é incorporado à máscara do receptor nativo e ambos são desenhados em uma única malha. Nenhuma opção é alterada ou desligada.
- Quando apenas Voxel está selecionado, o caminho antigo de malha DDA independente continua disponível.
- A limpeza do framebuffer volta a limpar color e depth, igual à versão 0.6.10. Não altera o APK.

## 0.6.21 — Trava a grade da projeção sem alterar as opções salvas

- Mantém a projeção camera-relative conhecida da 0.6.10, mas ajusta a translação do light view em frações de texel calculadas diretamente dos eixos da própria `Mat4f.LookAt`.
- O mapa de 1024×1024 cobre 62 blocos; o espaçamento de aproximadamente `0.060547` bloco por texel impede que pequenos movimentos da câmera façam a sombra deslizar continuamente entre texels.
- A matriz já estabilizada é compartilhada pela captura de entidades/blocos e pelo receptor, sem recalcular uma segunda base de luz.
- Remove a migração de configurações e a normalização que desligava Voxel quando as duas opções estavam marcadas. `UseNativeSilhouetteShadows` e `UseVoxelTerrainShadows` agora são lidas e respeitadas de forma independente; o mod não troca os valores salvos.
- Mantém captura nativa dupla e atualização dos casters animados em 30 Hz. Não altera o APK.

## 0.6.20 — Reativa a silhueta nativa por padrão para teste

- **Native silhouettes ligado por padrão**; **Voxel terrain fallback desligado por padrão**. Ao iniciar, o passe de silhueta nativa fica efetivamente habilitado para testar a sombra do jogador, mobs e blocos com os shaders do Vintage Story.
- Migra uma única vez configurações antigas da 0.6.19 que foram salvas como Voxel-only: grava `UseNativeSilhouetteShadows=true`, `UseVoxelTerrainShadows=false` e `LayerSelectionVersion=1`.
- Se as duas camadas forem ativadas ao mesmo tempo, o mod preserva a silhueta nativa e desliga/salva somente o Voxel, evitando sobreposição de planos receptores.
- O Voxel continua disponível: para testá-lo isoladamente, desligue Native silhouettes e ligue Voxel terrain fallback.
- Mantém a redução de reconstruções DDA e os offsets de receptor da 0.6.19. Não altera o APK.

## 0.6.18 — Restaura a projeção que exibia sombras

- Comparação do histórico: a 0.6.10 usava o light view camera-relative simples e gerava sombra, embora apresentasse jitter/flicker ao acompanhar o movimento da câmera. A 0.6.11 introduziu `CreateTexelSnappedLightCamera`; depois dessa mudança o passe continuava reportando captura de entidades, mas a sombra deixou de aparecer no aparelho.
- Restaura a matriz de luz da 0.6.10: olho em `sunDirection * 72`, alvo na origem e `CameraPos` como origem do mapa. Mantém a compensação do movimento entre a captura e o receptor e mantém o framebuffer duplo.
- Preserva a recuperação do atlas pela interface `ITextureAtlasAPI`, o shader de entidade, o clamp das amostras PCF e as correções de estado do framebuffer.
- Acrescenta logs de diagnóstico para distinguir: receptor não criado, receptor ignorado por estado inválido e submissão do mesh receptor à renderização.
- A reversão do texel snapping pode reintroduzir o jitter que existia na 0.6.10; a prioridade desta versão é recuperar a sombra visível antes de estabilizar o movimento sem deslocar a projeção.


## 0.6.17 — Corrige a origem da matriz da câmera

- Reverte a origem geométrica do receptor, da captura nativa e dos casters para `player.CameraPos`. A API define `CameraMatrixOriginf` com a câmera (dentro da cabeça do jogador) no ponto zero; usar `player.Pos` mistura a origem dos pés com a origem da câmera e desloca o receptor em relação ao framebuffer.
- Mantém `player.Pos` somente para centralizar a busca de terreno e de entidades no mundo; usa `CameraPos` nas transformações de malhas e no deslocamento de compensação do mapa.
- O log agora confirma explicitamente que o passe usa `CameraPos` como origem local.
- Mantém a correção da interface `ITextureAtlasAPI`, o framebuffer duplo e o clamp do PCF.


## 0.6.16 — Corrige atlas de entidades e origem da projeção

- Lê `AtlasTextures` pela interface pública `ITextureAtlasAPI`. Isso evita falha quando a implementação interna do jogo expõe a propriedade explicitamente, sem publicá-la em `GetType().GetProperty()`.
- Alinha a captura nativa, os casters de blocos e as malhas receptoras a `player.Pos`. `CameraMatrixOriginf` representa a câmera com o jogador na origem; subtrair `CameraPos` também aplicava novamente o deslocamento dos olhos/câmera e podia puxar a sombra para a câmera.
- Usa `ClampToEdge` nas texturas do framebuffer e limita cada amostra do filtro PCF à área válida do mapa. Coordenadas projetadas não finitas são descartadas, evitando riscos/artefatos causados por amostras inválidas.
- Mantém a captura em framebuffer duplo e só publica um mapa após a captura completa. A confirmação visual final ainda depende de executar o mod no Galaxy A16 com a instância 1.22.8.


## 0.6.15 — Mantém sombras de blocos sem o atlas de entidades

- A falha de leitura do atlas de entidades agora desativa somente os casters de entidades nessa atualização. Ela não cancela mais a captura nativa inteira.
- O mod continua a configurar o shader de chunks e rasterizar os blocos em cache; a sombra no terreno pode aparecer mesmo enquanto o atlas do jogador/mobs não está disponível.
- O log informa o motivo exato pelo qual a etapa de entidades foi ignorada e confirma quantos casters de blocos foram usados.
- Quando o atlas e o shader animado estiverem disponíveis, o passe de entidades é executado normalmente. O mapa alternado só é publicado após a captura concluída.
- Não altera o fallback voxel/DDA nem o APK.

## 0.6.14 — Corrige a compilação do atlas de entidades

- Remove o acesso estático a `ITextureAtlasAPI.AtlasTextures`, que expõe `List<LoadedTexture>` e causava `CS0012` no compilador interno do Vintage Story.
- Lê o atlas, o contador, o indexador e o `TextureId` via reflection, sem referenciar `System.Collections` genericamente.
- Mantém o shader `Chunkshadowmap_NoSSBOs` conforme `Render.UseSSBOs` e a vinculação explícita do sampler `entityTex`.
- Se o atlas não estiver pronto, rejeita a captura atual e preserva o último mapa de profundidade válido.

## 0.6.13 — Corrige a seleção de shaders do passe Native Silhouette

- O passe nativo agora respeita `IRenderAPI.UseSSBOs`: usa `Chunkshadowmap_NoSSBOs` quando a engine solicita essa variante, e `Chunkshadowmap` nos demais casos. Isso replica a troca feita pelo próprio Vintage Story no passe de sombras para anexos e objetos opacos.
- Vincula explicitamente `EntityTextureAtlas.AtlasTextures[0]` ao sampler `entityTex` antes da renderização das malhas animadas, seguindo a sequência do passe oficial de sombras.
- Registra no log o estado `UseSSBOs`, a variante do shader de anexos e a quantidade de páginas do atlas de entidades para permitir validar o caminho efetivo no Galaxy A16.
- Se o atlas de entidades ainda não estiver pronto, a captura não é publicada e o último mapa válido é preservado.
- Mantém o mapa duplo, texel snapping, limpeza de depth, captura completa e altura receptora atual. Não altera o fallback DDA nem o APK.

## 0.6.12 — Corrige compilação no loader de mods

- Remove o acesso direto ao tipo `Stack<T>` de `IRenderAPI.ScissorStack`, que causava `CS0012` por falta de referência a `System.Collections` no compilador de mods do jogo.
- Mantém a detecção opcional de scissor via reflection, sem referenciar o tipo genérico na compilação. Se a consulta não estiver disponível, não altera o scissor atual.
- Mantém as correções de texel snapping, limpeza de depth buffer e captura completa da 0.6.11.
- Não altera o fallback DDA nem o APK.

## 0.6.11 — Estabiliza a projeção Native Silhouette

- Alinha a origem da projeção ortográfica nativa à grade de texels no espaço da luz. A câmera pode se mover dentro do mesmo texel sem deslocar continuamente a grade do mapa de profundidade.
- Uma captura não é publicada quando a silhueta do jogador local falha ou quando algum caster de entidade falha; o último framebuffer válido continua ativo.
- O mapa continua sendo próprio do CARL Shadows: uma projeção ortográfica única, sem alterar as cascatas CSM internas do Vintage Story.
- Não altera a iluminação pré-calculada dos chunks, a configuração global de SSBO, o fallback voxel/DDA nem o APK.
- Antes de limpar o mapa, força escrita de profundidade e desativa o scissor; depois restaura o estado do scissor registrado pela API. A limpeza é somente do depth attachment, que é o único buffer amostrado pelo receptor.
- Reduz a altura do plano receptor nativo de `0.075` para `0.035` bloco para diminuir a aparência de sombra suspensa, preservando uma pequena folga contra z-fighting. O plano DDA continua em `0.045`.
- O log confirma a ativação com `Native shadow texel snapping active`.

## 0.6.10 — Corrige artefatos do Native Silhouette e evita flicker por falha de captura

- O passe não-batched do jogador local ainda prepara a matriz do renderer, mas não escreve profundidade para itens/anexos ligados à câmera; somente o corpo animado participa da profundidade da sombra.
- A renderização de entidades recebe o delta do frame atual, em vez do intervalo de 33 ms entre capturas, evitando avançar a interpolação de pose novamente no passe de sombra.
- O mapa nativo usa dois framebuffers alternados: a captura nova só é publicada depois que entidades e blocos terminam; uma captura com erro preserva o último mapa válido, sem apagar a sombra no meio da atualização.
- Ambos os framebuffers tentam `DepthComponent24` primeiro para OpenGL ES 3.x.
- O passe voxel/DDA e o APK permanecem inalterados. A validação estática não substitui o teste visual no Galaxy A16.

## 0.6.9 — Isola o passe nativo e corrige inconsistências de profundidade

- Quando `UseVoxelTerrainShadows` está desativado, o shader voxel não é criado/recriado nem ativado durante o passe nativo; o mod deixa de alterar blend/depth state sem desenhar uma malha voxel.
- O framebuffer tenta `DepthComponent24` primeiro, formato de profundidade obrigatório no OpenGL ES 3.x, mantendo DepthComponent32 e DepthComponent16 como fallbacks.
- O depth bias do receptor nativo passa a usar o `sunY` exato salvo com o mapa de profundidade, em vez do vetor solar da última reconstrução da grade de terreno.
- Reaplica todos os uniforms de `Chunkshadowmap` depois do passe de entidades e imediatamente antes de rasterizar os casters de blocos.
- O log registra a primeira contagem não nula de casters de bloco após a grade terminar a varredura.
- Não altera o algoritmo DDA nem afirma resolver sozinho o flicker; validação visual necessária no Galaxy A16.

# CARL Shadows 0.6.8

Mod client-side de sombras híbridas para Vintage Story 1.22.8.

## 0.6.8 — Isola as duas camadas de sombras para diagnóstico

- Adiciona `UseNativeSilhouetteShadows` e `UseVoxelTerrainShadows` à configuração. As duas opções aparecem como interruptores separados no editor de configuração de mods do CARLBOOTSTRAP.
- Desligar a camada nativa impede a criação/atualização do framebuffer de entidades e a composição da silhueta; desligar a camada voxel interrompe o DDA e a malha de sombras do terreno, sem afetar o mapa nativo.
- O log registra o estado de cada camada no início, permitindo descobrir qual delas gera as formas suspensas ou o piscar.
- As duas camadas permanecem ativadas por padrão; nenhuma funcionalidade é removida e o APK não é alterado.

## 0.6.7 — Corrige compilação das alturas fracionárias

- Corrige a variável usada pela suavização da grade: as alturas receptoras agora são fracionárias (`float[]`), e o valor central da filtragem também permanece como `float`. Isso elimina o erro Roslyn `CS0266` que impedia a compilação da 0.6.6 no cliente e no servidor.
- Mantém a busca de superfícies pelas caixas de colisão, o suporte a slabs, o tratamento DDA do bloco receptor e o diagnóstico de colunas corrigidas.
- Não altera o APK nem as opções GLSL.

## 0.6.6 — Corrige superfícies receptoras deslocadas

- Deixa de tratar o mapa de chuva como altura real do chão. Para cada coluna, procura a superfície superior da caixa de colisão que cruza o centro da célula, evitando que o receptor seja criado sobre blocos decorativos sem colisão ou sobre partes vazias de blocos parciais.
- Usa a altura fracionária da colisão para o receptor nativo e para a grade DDA; quando não encontra uma superfície válida no intervalo de busca, usa o mapa de altura do terreno gerado como fallback.
- A consulta DDA ignora somente o próprio bloco receptor quando o topo da colisão fica dentro da mesma célula, evitando que slabs e superfícies parciais sombreiem a si mesmas.
- Registra no log quantas colunas foram corrigidas em relação ao RainHeightMap e a maior diferença vertical observada.
- Mantém o suavizamento solar, o mapa 1024×1024, atualização das entidades em 30 Hz, PCF 3×3 e compatibilidade GLES. Não altera o APK nem as opções GLSL.

## 0.6.5 — Estabiliza as sombras conforme o sol se move

- Suaviza exponencialmente o vetor solar (resposta temporal aproximada de 0,2 s) antes de usá-lo tanto no mapa nativo quanto no fallback DDA.
- Reduz o limite que dispara uma reconstrução angular da grade DDA de `0.0008` para `0.00002` em diferença vetorial ao quadrado: o salto angular cai de aproximadamente 1,62° para 0,26°.
- Reduz o intervalo mínimo entre atualizações do fallback de 650 ms para 500 ms. A reconstrução continua distribuída por 36 frames e a malha anterior permanece visível até a nova estar pronta.
- Mantém o mapa de silhuetas 1024×1024, a atualização das entidades em 30 Hz e o PCF 3×3. Não altera o APK nem as opções de compatibilidade GLSL.

## 0.6.4 — Corrige a renderização da sombra do jogador e melhora a definição

- Corrige uma segunda transição incompleta confirmada pelo log: `Shadowmapentityanimated` permanecia ativo depois de receber seus uniforms, mas a rotina de entidades começava tentando ativar `Chunkshadowmap`. Agora o shader animado é encerrado antes da etapa de preparação de jogador/itens.
- A rotina passa a rasterizar o corpo animado sem conflito de shader; o log identifica a etapa exata caso algum renderer de entidade falhe novamente.
- Aumenta o mapa privado de profundidade de 512×512 para 1024×1024, dobrando a resolução linear da silhueta e reduzindo o aspecto pixelado sem aumentar o número de amostras PCF por pixel.
- Limita mensagens repetidas de falha de rasterização para evitar inundar o log no celular.
- Mantém a atualização de 30 Hz e não altera o APK nem as opções de compatibilidade GLSL.

## 0.6.3 — Corrige a transição entre shaders nativos

- Corrige a falha confirmada no Galaxy A16: depois de configurar os uniforms de `Chunkshadowmap`, o mod agora encerra esse shader antes de ativar `Shadowmapentityanimated`.
- O motor permite apenas um shader de engine ativo por vez; a sequência anterior tentava ativar o shader animado enquanto `chunkshadowmap` ainda estava ativo, lançando `InvalidOperationException` e interrompendo o mapa de silhuetas.
- Mantém a correção de uniforms inexistentes introduzida na 0.6.2 e acrescenta teste de regressão para a ordem `ConfigureChunkShadowProgram` → `blockProgram.Stop()` → `entityProgram.Use()`.
- Não altera o APK nem as opções de compatibilidade GLSL.

## 0.6.2 — Correção dos uniforms do passe nativo no OpenGL ES

- Corrige a falha que impedia a criação de sombras reais no Galaxy A16: o `Chunkshadowmap` recebia `addRenderFlags` e `dontWarpVertices`, uniforms que não existem nesse shader. O Vintage Story lançava `KeyNotFoundException` e interrompia o passe nativo antes de desenhar qualquer entidade ou bloco.
- Remove essas duas atribuições apenas do shader de blocos. `addRenderFlags` continua configurado no `Shadowmapentityanimated`, onde o uniform existe e é necessário.
- Acrescenta uma verificação automatizada para garantir que o shader de blocos não volte a receber uniforms de outros passes.
- Mantém as correções de projeção, preparação de entidades, seleção estável de casters e atualização de 30 Hz da versão 0.6.1.

## 0.6.1 — Correções de projeção e estabilidade

- Corrige o deslocamento das sombras quando o jogador/câmera se move entre atualizações do mapa. A posição da câmera usada na geração é armazenada e compensada na composição, mantendo os dois estágios no mesmo espaço de coordenadas.
- Corrige a ordem de shaders da entidade: `Chunkshadowmap` prepara a matriz do modelo e desenha itens/anexos; depois `Shadowmapentityanimated` rasteriza a malha corporal com o UBO de animação original.
- Remove a dependência de `Entity.IsRendered`, que segue o enquadramento da câmera principal e podia fazer a sombra de um mob desaparecer quando ele saía da tela. Os casters próximos são ordenados por distância e ID para evitar trocas aleatórias quando o limite é alcançado.
- Aumenta a atualização das silhuetas animadas para aproximadamente 30 Hz e usa o tempo decorrido real entre passes para atualizar as transformações do renderizador.
- Reduz e adapta o depth bias conforme a altura do sol para manter o contorno encostado na superfície receptora e reduzir o aspecto de sombra flutuando.
- Mantém o mapa de profundidade privado de 512×512, filtragem PCF 3×3, shader de alpha para blocos e fallback DDA para blocos cúbicos.
- Mantém diagnóstico de OpenGL/GLSL e fallback de formato de profundidade DepthComponent32/24/16 para drivers GLES.

## 0.6.0 — Silhuetas reais do motor

- Substitui a projeção de cubos individuais de jogadores e animais por uma renderização no mapa de profundidade privado, usando o shader nativo `Shadowmapentityanimated`.
- Usa `Chunkshadowmap` e as malhas de tesselação do bloco para folhas, plantas, grama cruzada, cercas e outras formas não cúbicas. Os shaders descartam pixels transparentes pelo alpha da textura.
- Junta as silhuetas de entidades e blocos em um mapa de profundidade privado e aplica filtragem PCF na malha de recepção do terreno.
- Mantém a amostragem DDA como fallback para blocos sólidos cúbicos comuns.
- Registra versões OpenGL/GLSL, fabricante, renderer e extensões selecionadas.

## Diagnóstico e teste

Procure no log por:

- `[CARL Shadows] GL runtime:` — versões OpenGL/GLSL reais do contexto.
- `[CARL Shadows] Animated entity silhouette casters rendered:` — quantos jogadores/mobs foram desenhados no mapa.
- `[CARL Shadows] Native silhouette pass active:` — confirma os passes de silhueta.
- `Native silhouette pass failed` ou `Could not composite` — indica em qual etapa o mapa falhou.

A CI valida estrutura, código e pacote; ela não substitui o teste visual no Galaxy A16. Na versão 0.6.8, o log deve mostrar `Layer isolation: native silhouettes=..., voxel terrain fallback=...`. Com a camada nativa ativada, também devem aparecer `Animated entity silhouette casters rendered` e `Native silhouette pass active`.

## Configuração

A partir da 0.6.23, as duas opções continuam independentes. Quando Native e Voxel/DDA estão marcados, as máscaras são combinadas em um único receptor; nenhuma opção é alterada ou desligada.

Mantenha **Sombras dinâmicas do Vintage Story = Desativadas (0)**. O CARL Shadows usa os shaders nativos de silhueta em um framebuffer próprio; não precisa habilitar o shadow map global.

A configuração `Mods/CarlShadows/carlshadows.json` continua aceitando:

```json
{
  "Enabled": true,
  "ShadowOpacity": 0.40,
  "UseNativeSilhouetteShadows": true,
  "UseVoxelTerrainShadows": false
}
```

## Atualização pelo launcher

Na aba **Mods instalados**, o botão **ATUALIZAR** consulta a branch privada `carlshadows-updates`, baixa somente o ZIP do mod e confere tamanho, SHA-256, identidade, versão e conteúdo antes de substituir apenas `Mods/CarlShadows`. O APK não é baixado nem reinstalado.

Para a primeira instalação ou instalações não gerenciadas, use **Arquivos → IMPORTAR PASTA MODIFICADA**.
