# CARL Shadows 0.5.2

Mod independente de sombras simuladas para Vintage Story 1.22.8.

## Correções da versão 0.5.2

- Corrige a projeção animada: as matrizes já incluem o deslocamento `From` e os pais do elemento; agora os vértices entram em coordenadas locais e o modelo inteiro é centralizado na origem da entidade.
- Prioriza a sombra do jogador local, mesmo em primeira pessoa quando o modelo do jogador não está marcado como renderizado.
- A malha do terreno passou a usar um quad por coluna de bloco, cada um na altura real daquela coluna. A interpolação entre alturas diferentes não descarta mais regiões inteiras nem cria faixas atravessando desníveis.
- A leitura dos raios DDA é processada em uma linha por frame, em vez de calcular toda a grade em um único frame.
- A atualização das sombras de entidades foi reduzida de 30 Hz para aproximadamente 15 Hz e os limites de entidades/partes foram ajustados para diminuir a carga e os picos de upload.

## Correções da versão 0.5.1

- Corrige a compilação no Vintage Story 1.22.8: as coordenadas locais da malha de criaturas são convertidas explicitamente para `float` antes de chamar `MeshData.AddVertex`.
- Os triângulos de preenchimento usam três chamadas `AddIndex`; `AddIndices` fica reservado aos pares de triângulos de seis índices.
- Mantém intactos o cálculo das silhuetas, as poses animadas e a oclusão por voxels da versão 0.5.0.

## Melhorias da versão 0.5.0

- A amostragem do terreno passou a usar uma grade alinhada às colunas de blocos, com um quad independente por célula.
- A oclusão agora percorre os voxels atravessados pelo raio do sol (DDA), em vez de saltos fixos que podiam pular blocos estreitos.
- A malha do terreno fica presa a uma grade estável no mundo e só muda de origem depois de deslocamento maior do jogador. O recálculo é distribuído em vários frames e o mesh anterior permanece visível até o novo ficar pronto.
- Cada bloco recebe uma superfície independente na sua própria altura; a transição entre colunas não apaga áreas vizinhas.
- As sombras de criaturas deixaram de ser elipses genéricas: são projetadas a partir dos volumes de cada elemento do modelo carregado.
- Quando o animador disponibiliza uma pose, o mod usa a matriz de transformação atual do elemento e de seus pais. Assim, braços, pernas, cabeça e outras partes acompanham melhor as animações.
- A malha das criaturas é atualizada a cada 66 ms. Quando não há criaturas próximas, a consulta continua limitada a esse intervalo em vez de reconstruir a malha em todos os frames.
- Os meshes novos são enviados para a GPU antes de apagar os anteriores, evitando um frame sem sombra durante a substituição.

## Como funciona e limitações

O efeito é uma simulação independente, não um shadow map físico.

A sombra do terreno usa ocupação de voxels para decidir se cada ponto recebe luz. Ela projeta a silhueta dos blocos cúbicos com muito mais resolução que a versão anterior, mas ainda não reproduz a geometria interna exata de blocos parciais, cercas ou microblocos. A superfície que recebe a sombra continua sendo o topo do terreno/coluna bloqueadora de chuva; as paredes verticais não recebem uma sombra detalhada.

Para criaturas, o mod projeta os volumes dos elementos do modelo e aplica a pose animada atual quando a API fornece essa matriz. É uma aproximação por volumes do modelo, não uma rasterização do contorno exato de cada triângulo da malha.

## Configuração recomendada

Deixe **Sombras dinâmicas nativas = Desativadas (0)** nas configurações gráficas do Vintage Story/CARLBOOTSTRAP. O CARL Shadows não usa os shadow maps nativos. SMAA e as outras opções gráficas são independentes.

## Atualização pelo launcher

Na aba **Mods instalados**, o botão **ATUALIZAR** consulta o manifesto privado da branch `carlshadows-updates`, baixa somente o ZIP do mod e confere tamanho, SHA-256, identidade, versão e conteúdo antes de substituir apenas a pasta `Mods/CarlShadows`. O APK não é baixado nem reinstalado.

A atualização usa o token privado já configurado no CARLBOOTSTRAP para envio de logs. Ele precisa ter acesso ao repositório `CARLBOOTSTRAP` com **Contents: Read and write**. O launcher compara versões e não instala uma versão mais antiga por cima de uma mais nova.

Para a primeira instalação ou em instalações não gerenciadas, use **Arquivos → IMPORTAR PASTA MODIFICADA** ou o botão **CRIAR** na lista de mods.
