# CARL Shadows 0.6.54 — nuvens clássicas CARL ou nuvens nativas Vintage Story

## Duas opções de nuvens

- No configurador **F7 / SOMBRAS**, a seção **MODO DE NUVENS** tem somente duas escolhas: **CARL — NUVENS CLÁSSICAS PROCEDURAIS 2D** ou **VINTAGE STORY — NUVENS NATIVAS**.
- O botão **ALTERNAR NUVENS** alterna diretamente entre a camada procedural 2D do CARL e o renderizador original do Vintage Story.
- **CARL clássico** usa ruído procedural 2D com quatro oitavas, animação de vento, cobertura variável e iluminação baseada na direção do sol. É mais simples e leve que o ray marching volumétrico.
- **VINTAGE STORY** desativa o passe de nuvens do CARL e deixa os passes originais do jogo/mods livres para desenhar. Não tenta substituir nem corrigir os shaders nativos.
- **Volumétricas foram retiradas temporariamente:** o ray marching 3D já havia sido implementado, mas não funcionou no teste do dispositivo. Ele não é apresentado como funcional nesta versão; será recolocado somente depois de corrigido e testado.
- O renderizador CARL é independente dos passes cloudmap, clouds e cloudvolumetric do Vintage Story. Ele desenha depois do céu/sol/lua e antes do terreno opaco; não usa as texturas de profundidade do motor e não modifica o sistema de sombras Native/DDA.

**Teste no aparelho:** abra F7, alterne entre CARL clássico e Vintage Story e procure no log as mensagens `[CARL Shadows][CLOUDS] Mode changed to carl-classic` ou `vintage-native`. O resultado visual das nuvens CARL e o funcionamento dos shaders nativos ainda precisam ser confirmados no dispositivo.

Não altera o APK nem os saves do mundo.
---

# CARL Shadows 0.6.52 — correção da interface IRenderer

- Corrige o erro Android `CS0535`: `CarlShadowsNativeSkyRecoveryRenderer` agora implementa explicitamente `IDisposable.Dispose()`, exigido por `IRenderer` na API do Vintage Story.
- O método é seguro e não libera recursos gráficos porque o renderizador auxiliar não cria buffers, shaders ou meshes próprios.
- Mantém a recuperação opcional do céu nativo da 0.6.51, condicionada a `shadowMapQuality > 0`, independente do Native privado do CARL Shadows.

## Teste

Atualize para 0.6.52, entre no mundo e confirme que não aparece mais `CS0535` para `CarlShadowsNativeSkyRecoveryRenderer`. Com a opção ligada e as sombras nativas do Vintage Story ativadas, procure `[CARL Shadows][SKY RECOVERY]` no log.

O erro `System.PlatformNotSupportedException` do caminho de encerramento/crash reporter Android é separado deste erro de compilação e não é alterado por esta correção. A validação do Actions não substitui a confirmação no dispositivo.

Não altera o APK nem os saves do mundo.

---

# CARL Shadows 0.6.51 — recuperação opcional do céu nativo

## Nova opção no F7 / SOMBRAS

- Adiciona **Tentar recuperar o céu com as sombras nativas do Vintage Story**. A opção começa desativada e pode ser ligada no configurador.
- Ela só executa quando a configuração original do jogo `shadowMapQuality` está acima de zero. Não depende de **Native Silhouette** do CARL e não liga essa opção automaticamente.
- O recuperador é executado imediatamente antes do renderizador de céu do jogo. Ele tenta restaurar o framebuffer principal, viewport, máscara de cor, scissor e estado de profundidade/stencil para que o céu original possa ser desenhado.
- Não substitui o shader de céu, não limpa nem amostra buffers e não altera o framebuffer privado de silhuetas do CARL Shadows. Se as sombras nativas do Vintage Story estiverem desligadas, o recuperador não faz nada.
- **Como testar:** abra F7 / SOMBRAS, ligue a opção nova, ative as sombras nativas do Vintage Story (qualidade diferente de Desativado) e entre no mundo. Procure `[CARL Shadows][SKY RECOVERY]` no log.
- A opção continua desligada por padrão. A validação automatizada verifica código e pacote; o resultado visual ainda precisa ser confirmado no Galaxy A16.

Não altera o APK nem os saves do mundo.

---

# CARL Shadows 0.6.50 — correção CS0012 no diagnóstico das cascatas

## O que foi corrigido

- O acesso direto a `IRenderAPI.FrameBuffers` usava o tipo genérico `List<FrameBufferRef>`. No compilador de mods Android, isso provocava `CS0012` porque a referência a `System.Collections, Version=10.0.0.0` não era resolvida.
- A inspeção de `ShadowmapFar` e `ShadowmapNear` agora resolve a propriedade, a coleção, os índices e os campos dos framebuffers por reflexão, sem declarar nem acessar diretamente `List<FrameBufferRef>`.
- Falhas de inspeção são registradas apenas uma vez, evitando inundar o log do celular.

## O que permanece igual

O diagnóstico continua somente de leitura. Não altera, limpa, redimensiona nem amostra os framebuffers nativos. O passe Native privado, o receptor, o fallback DDA, a GUI, F6 e a configuração de intervalo de 16–500 ms permanecem preservados.

## Como testar

1. Atualize o mod para 0.6.50.
2. Entre no mundo e confirme que não aparece mais o erro `CS0012` associado a `carlshadows`.
3. Procure por `[CARL Shadows][NATIVE CASCADES]` no log e envie o arquivo atualizado.

A validação do Actions verifica os testes estáticos e a estrutura do pacote; a compilação pelo carregador de mods Android e o teste visual no Galaxy A16 ainda precisam ser confirmados no aparelho.

Não altera o APK nem os saves do mundo.

---


## O que mudou

- Adiciona diagnóstico somente de leitura para `EnumFrameBuffer.ShadowmapFar` e `EnumFrameBuffer.ShadowmapNear`.
- O log registra a etapa atual, quantidade de framebuffers, índice de cada cascata, existência do slot, ID do framebuffer, ID da textura de profundidade, dimensões e estado de descarte.
- Registra também `ShaderUniforms.ToShadowMapSpaceMatrixFar` e `ToShadowMapSpaceMatrixNear`, incluindo validade numérica e os 16 valores de cada matriz.
- O diagnóstico roda na etapa `Opaque`, depois dos passes de sombra do motor, e informa mudanças de estado imediatamente. Quando nada muda, repete a amostra a cada 5 segundos para acompanhar a matriz sem inundar o log.

## O que não mudou

Esta versão **não utiliza ainda as texturas nativas para desenhar as sombras do CARL**. Não altera, liga, limpa, redimensiona ou amostra os framebuffers do Vintage Story. O passe Native privado, o receptor, o fallback DDA, a GUI, F6, a configuração de 16–500 ms e o APK permanecem inalterados.

## Como testar no Galaxy A16

1. Atualize somente o mod CARL Shadows.
2. Entre no mundo e procure por `[CARL Shadows][NATIVE CASCADES]` no log.
3. Faça uma primeira leitura com as sombras nativas do Vintage Story ativadas (qualidade diferente de desativada) e outra com elas desativadas.
4. Envie o log completo. Compare principalmente `usable`, `depthTexture`, `size`, `disposed` e as matrizes Near/Far.

Uma textura com ID válido comprova a alocação, não que o conteúdo esteja atualizado ou que a cascata cubra toda a área. A próxima etapa será validar o conteúdo visual e o espaço de coordenadas antes de substituir o mapa privado.

Não altera o APK nem os saves do mundo.

---


## O que mudou

- O intervalo do mapa Native agora pode ser configurado de **16 a 500 ms** no F7 / botão SOMBRAS.
- O padrão continua em **100 ms**, então a carga de GPU não aumenta automaticamente.
- O limite rígido de captura e o limite da recaptura antecipada por movimento também caíram para 16 ms. Escolher 16 ms permite atualizar em praticamente todo frame a 60 FPS.
- O slider usa passos de 1 ms para permitir selecionar exatamente 16 ms.

**Atenção:** 16 ms pode solicitar até 62,5 capturas Native por segundo. Cada captura rasteriza jogadores/mobs e blocos para a textura de profundidade; em celular isso pode reduzir bastante o FPS e aumentar consumo/temperatura. Comece testando 50 ms e depois 16 ms apenas para comparar.

## Por que este teste existe

A hipótese é que o Native rasteriza a pose do jogador local no mapa, mas esse mapa só é atualizado a cada 100 ms. Enquanto isso, o personagem continua andando ou pulando, então a sombra pode ficar temporariamente na posição anterior e saltar para a nova posição na captura seguinte.

Esta versão **não cria ainda um segundo mapa só para o jogador local**. Ela permite testar primeiro se reduzir o intervalo diminui o atraso/flicker. Se a sombra continuar deslocada mesmo a 16 ms, o passo seguinte é separar o caster local em uma captura própria, mantendo mobs, outros jogadores e blocos no mapa mundial.

## Como testar

1. Abra F7 / SOMBRAS e mantenha Native Silhouette ativo.
2. Deixe **Incluir a minha sombra no Native** ligado.
3. Teste primeiro em 100 ms (padrão), depois 50 ms e por último 16 ms.
4. Caminhe e pule em área aberta, comparando se a sombra fica menos atrasada.
5. Não altere opacidade nem outras opções durante essa comparação.

A compensação `receiverShadowOrigin` da 0.6.47 continua ativa; esta atualização altera somente a frequência de captura e as faixas de configuração. F6 e o restante do sistema permanecem disponíveis.

Não altera o APK nem os saves do mundo.
# CARL Shadows 0.6.45 — isolamento da sombra do jogador

## Teste principal: desligar somente a sombra do seu personagem

1. Abra o configurador com **F7** ou pelo botão tátil **SOMBRAS**.
2. Na seção CAMADAS DE SOMBRA, desligue **Incluir a minha sombra no Native**.
3. Deixe Native Silhouette ativo. Não desligue as sombras dos mobs nem os casters de blocos.
4. Fique parado e gire apenas a câmera por alguns segundos.
5. Compare com a opção ligada novamente.

A opção remove apenas o jogador local da lista de entidades rasterizadas no mapa Native. Outros jogadores, mobs e blocos continuam sendo capturados. A alteração força a próxima captura Native para aplicar a mudança rapidamente. O padrão continua ligado, preservando o comportamento anterior.

**Interpretação:** se o flicker desaparecer com a sombra do jogador desligada, a pose/renderização do personagem local está envolvida. Se continuar, a causa permanece em outra parte do ciclo de captura Native.

A configuração fica em `Mods/CarlShadows/carlshadows.json`, no campo `IncludeLocalPlayerShadow`. Use **SALVAR CONFIGURAÇÕES** para persistir a escolha. Nenhum APK ou save do mundo é alterado.

## Diagnóstico F6 mantido

O F6 continua avançando entre LIVE, CAPTURE FROZEN, RECEIVER FROZEN e BOTH FROZEN. A opção nova é independente do F6 e pode ser combinada com qualquer modo.

# CARL Shadows 0.6.44 — diagnóstico separado de captura e receptor

## Teste F6 com quatro modos

O F6 agora avança entre quatro estados e possui debounce de 450 ms para evitar que a repetição automática da tecla pule estados:

1. **LIVE:** captura Native e malha receptora atualizam normalmente.
2. **CAPTURE FROZEN:** congela somente o mapa de profundidade Native; a malha receptora continua atualizando.
3. **RECEIVER FROZEN:** captura Native continua atualizando; congela somente a malha receptora.
4. **BOTH FROZEN:** congela os dois processos.

Pressione F6 novamente para avançar ao próximo estado. Depois de BOTH FROZEN, a próxima pressão retorna a LIVE. As notificações identificam o modo atual.

O log registra mode, captureFrozen, receiverFrozen, ID/idade do mapa e origens da câmera e da malha. Compare o flick nos modos 1 e 2: no modo 1 apenas o mapa de profundidade fica congelado; no modo 2 apenas a malha receptora fica congelada.

O teste não altera o APK nem os saves.

# CARL Shadows 0.6.43 — teste isolado da câmera

## 0.6.43 — Congela captura e malha para diagnosticar o flick

- Adiciona **F6 — teste de câmera**. Depois que a sombra Native aparecer, pressione F6 para congelar o mapa de profundidade atual e a malha receptora do terreno. A câmera continua sendo atualizada normalmente.
- Com F6 ativo, fique parado e gire a câmera. Se o flick continuar, ele está na composição/projeção da câmera; se parar, ele é provocado pela atualização do mapa ou da malha receptora.
- O log registra uma vez por segundo o ID e a idade do mapa, posição da câmera salva na captura, posição atual, diferença entre elas, origem da malha e base de rotação da câmera.
- Pressione F6 novamente para liberar o sistema; a captura Native e a malha do terreno são forçadas a atualizar novamente.
- O teste não aumenta a frequência de captura, não abre o menu de configurações e não altera APK nem saves.

# CARL Shadows 0.6.42 — projeção independente da câmera atual

## 0.6.42 — Usa a origem exata da captura no shader receptor

- O receptor do terreno não calcula mais a projeção usando player.CameraPos atual nem um deslocamento por quadro. Agora reconstrói cada ponto relativo à posição exata da câmera salva junto com o mapa de profundidade ativo.
- A subtração entre a origem mundial da malha e a origem da captura é feita em double no CPU e só depois convertida para float. Isso mantém precisão local e impede que movimentos/interpolação da câmera alterem a posição consultada na textura.
- A matriz e o framebuffer continuam sendo publicados juntos somente após uma captura concluída. A câmera atual continua sendo usada normalmente para desenhar o terreno na tela.
- Mantém a âncora texel persistente, o limite mínimo de 100 ms, o buffer de entidades reutilizável, o menu simplificado e as duas camadas de sombras. Nenhuma alteração no APK ou nos saves.

## CARL Shadows 0.6.41 — grade mundial fixa e captura mobile segura

## 0.6.41 — Corrige a âncora móvel, reduz pressão de memória e simplifica o menu

- A grade de texels agora usa uma âncora persistente no mundo. Ela não acompanha cada passo do jogador; só é recalibrada quando ele se desloca 24 blocos da âncora anterior. Isso evita que o arredondamento da projeção acompanhe continuamente o movimento e provoque saltos.
- A captura Native passa de 30 Hz para 10 Hz por padrão (100 ms) e o intervalo configurável passa a 100–500 ms. A sincronização da câmera nunca ultrapassa o limite mínimo de 100 ms.
- Reutiliza a lista de entidades em vez de criar uma nova lista a cada captura, reduzindo alocações e pressão no coletor de lixo.
- O configurador usa fundo simples em vez do fundo sombreado/Cairo e registra separadamente a composição e a abertura. O crash anterior, porém, apontou para CreativeTab.CreateSearchCache, não para uma chamada da GUI CARL Shadows.
- Mantém as sombras nativas animadas, silhuetas de blocos com alpha, mapa 1024×1024 e fallback DDA. Nenhuma alteração no APK ou nos saves.

## CARL Shadows 0.6.40 — projeção estável e sombras presas ao terreno

## 0.6.40 — Estabiliza a projeção e reduz sombras descoladas

- Recupera o **texel snapping no espaço da luz**, removido ao restaurar o passe Native. O centro da projeção é arredondado para a grade de texels de 1024×1024, evitando que o mapa deslize por frações de pixel quando a câmera se move.
- A grade de sombras usa **player.Pos como âncora estável**, enquanto CameraPos continua sendo a origem dos vértices relativos do renderizador. O balanço da câmera e a interpolação da altura dos olhos deixam de deslocar a sombra de um jogador parado.
- Reduz o deslocamento do receptor de 0,075 para 0,025 bloco e troca parte do depth bias por um pequeno normal bias. Isso reduz o efeito de sombras que parecem se soltar da base dos objetos (peter-panning), sem remover a proteção contra acne.
- A sincronização com a câmera só antecipa o reposicionamento após 4 blocos, em vez de 0,5. Alterar a opção não força uma captura extra no mesmo frame; o intervalo configurado continua funcionando.
- Registra no log o tamanho de texel, a âncora da projeção e os valores de bias para facilitar a comparação dos próximos testes.
- Mantém os passes Native atuais, os dois framebuffers alternados, as camadas Native e Voxel/DDA independentes, F7 e o botão SOMBRAS. Nenhuma alteração no APK ou nos saves.

## CARL Shadows 0.6.39 — GUI de ajustes F7 / SOMBRAS

## 0.6.39 — Sincronização de câmera sem captura por quadro

- Corrige o modo **Sincronizar com a câmera**: ele não força mais a rasterização de entidades em todos os quadros do renderizador.
- O mapa Native continua respeitando o intervalo configurado (16–250 ms). Com a sincronização ativa, um deslocamento de pelo menos **0,5 bloco** em relação à origem da última captura solicita uma atualização antecipada.
- O slider de intervalo permanece habilitado com a sincronização ativa, permitindo equilibrar fluidez e custo. O shader receptor continua compensando pequenos deslocamentos entre capturas.
- Mantém Native Silhouette e fallback DDA independentes, salvamento em `Mods/CarlShadows/carlshadows.json`, F7 e botão tátil SOMBRAS.
- A alteração evita chamar `DoRender3DOpaque` / `DoRender3DOpaqueBatched` dezenas de vezes por segundo em aparelhos que renderizam acima de 30 FPS. O teste visual no Galaxy A16 ainda é necessário.

# CARL Shadows 0.6.38 — GUI de ajustes em tempo real

- Adiciona janela de configurações dentro do Vintage Story, aberta com **F7** no teclado ou pelo botão tátil **SOMBRAS** no canto superior direito.
- Permite ativar/desativar separadamente Native Silhouette e fallback de terreno DDA.
- Permite ajustar opacidade (5–80%), intervalo de captura Native (16–250 ms), intervalo de reconstrução do terreno (250–5000 ms) e sincronização da captura com cada quadro.
- As alterações entram em vigor imediatamente. **SALVAR CONFIGURAÇÕES** persiste em `Mods/CarlShadows/carlshadows.json`; **RESTAURAR PADRÕES** retorna Native + DDA ligados, opacidade 40%, Native 33 ms e terreno 500 ms.
- O modo por quadro fica desligado por padrão: pode aumentar bastante o uso de CPU/GPU e reduzir o FPS no Android.
- Reaproveita o código de captura Native da 0.6.37 sem alterar o passe de silhuetas, os shaders do Vintage Story, a compatibilidade GLSL, o APK ou os saves.
- A janela é montada apenas quando aberta e usa título estático com botão FECHAR; não utiliza o componente de título com Cairo GaussianBlur que causou o crash Android anterior.

# CARL Shadows 0.6.37 — implementação restaurada de 0.6.10

## 0.6.37 — Restaura o Native Silhouette da implementação 0.6.10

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

Mantenha **Sombras dinâmicas nativas = Desativadas (0)**. O CARL Shadows usa os shaders nativos de silhueta em um framebuffer próprio; não precisa habilitar o shadow map global.

A configuração `Mods/CarlShadows/carlshadows.json` continua aceitando:

```json
{
  "Enabled": true,
  "ShadowOpacity": 0.40,
  "UseNativeSilhouetteShadows": true,
  "UseVoxelTerrainShadows": true
}
```

## Atualização pelo launcher

Na aba **Mods instalados**, o botão **ATUALIZAR** consulta a branch privada `carlshadows-updates`, baixa somente o ZIP do mod e confere tamanho, SHA-256, identidade, versão e conteúdo antes de substituir apenas `Mods/CarlShadows`. O APK não é baixado nem reinstalado.

Para a primeira instalação ou instalações não gerenciadas, use **Arquivos → IMPORTAR PASTA MODIFICADA**.
