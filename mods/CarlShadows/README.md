# CARL Shadows 0.4.1

Mod independente de sombras simuladas para Vintage Story 1.22.8.

## O que muda

- Continua usando a direção real do sol e a oclusão de blocos calculada no CPU.
- Suaviza a máscara de sombra do terreno para reduzir bordas quadriculadas.
- Projeta sombras elípticas suaves para entidades próximas, usando suas caixas de colisão.
- Recria o shader próprio depois que o Vintage Story recarrega os shaders gráficos.
- Consulta entidades próximas pela API pública `GetEntitiesAround`, sem acessar o cache `LoadedEntities`.
- Não usa `shadowCoordsFar`, `shadowCoordsNear`, includes de shader do jogo ou o shadow map nativo.

## Limitações

Este é um efeito aproximado, não um shadow map físico. As sombras de blocos e entidades são desenhadas na superfície superior do terreno; não produzem silhuetas detalhadas nas paredes verticais. Entidades usam formas elípticas projetadas, não o contorno exato do modelo.

O cálculo de oclusão é feito em uma grade de baixa resolução para reduzir o custo no celular. A atualização da máscara é limitada por intervalo e deslocamento do jogador.

Para usar este modo, deixe **Sombras dinâmicas nativas = Desativadas (0)** nas configurações gráficas do Vintage Story/CARLBOOTSTRAP. SMAA e as outras opções gráficas são independentes.

## Atualizações pelo botão do launcher

Na aba **Mods instalados**, o botão **ATUALIZAR** consulta o manifesto privado da branch `carlshadows-updates`, baixa somente o ZIP do mod e confere tamanho, SHA-256, identidade, versão e conteúdo antes de substituir apenas a pasta `Mods/CarlShadows`. O APK não é baixado nem reinstalado.

A atualização usa o token privado já configurado no CARLBOOTSTRAP para envio de logs. Ele precisa ter acesso ao repositório `CARLBOOTSTRAP` com **Contents: Read and write**. O launcher não inclui nem armazena um token novo no APK. O launcher compara as versões e não instala uma versão mais antiga por cima de uma mais nova.

Para a primeira instalação ou em instalações não gerenciadas, continue usando **Arquivos → IMPORTAR PASTA MODIFICADA** ou o botão **CRIAR** da lista de mods.


## Correção 0.4.1

A versão 0.4.0 acessava `IClientWorldAccessor.LoadedEntities.Values`, cuja assinatura expõe `Dictionary<long, Entity>` e provocava CS0012 no compilador de mods do ambiente Android/.NET 10. A versão 0.4.1 usa `IWorldAccessor.GetEntitiesAround`, que retorna um array limitado à área próxima ao jogador.
