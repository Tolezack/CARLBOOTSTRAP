# CARL Shadows 0.5.4

Mod independente de sombras simuladas para Vintage Story 1.22.8.

## Correções da versão 0.5.4

- Corrige o erro Android `CS0012` que aparecia três vezes ao compilar o mod: o compilador dinâmico não disponibilizava a referência `System.Collections, Version=10.0.0.0` exigida pelas propriedades de coleção expostas pela API.
- A busca pelas poses animadas continua usando identidade exata de `ShapeElement`, mas acessa `RootPoses` e `ChildElementPoses` por reflexão para não exigir que a assinatura genérica `List<T>` seja resolvida durante a compilação do mod.
- O fallback das transformações ancestrais também consulta `GetParentPath` por reflexão, preservando a hierarquia sem expor o tipo de coleção da API ao compilador.
- Mantém a atualização limitada a 10 Hz e as medições de custo já adicionadas na versão anterior.


## Correções da versão 0.5.3

- Corrige a seleção de poses de animação: cada cubo usa a pose do próprio objeto `ShapeElement`, não apenas o primeiro elemento que tenha o mesmo nome. Isso evita que partes diferentes do corpo reutilizem a mesma matriz.
- O fallback sem pose compõe as transformações de todos os elementos ancestrais, incluindo rotação, escala e ponto de pivô.
- O centro do modelo é calculado depois de aplicar a hierarquia estática da forma, em vez de usar somente os valores brutos de `From/To`.
- A projeção usa os cantos locais de cada cubo (`0..size`), porque as matrizes do Vintage Story já contêm o deslocamento `From`.
- Aumenta o limite de partes por entidade para evitar silhuetas incompletas em jogadores e criaturas com modelos detalhados.
- Reduz a atualização de sombras de entidades para aproximadamente 10 Hz e registra avisos quando o cálculo ou upload ultrapassa 25 ms.
- Registra separadamente o custo da amostragem DDA do terreno e o upload da malha, para identificar travadas causadas pelo renderizador.

## Correções da versão 0.5.2

- A malha do terreno usa um quad independente por coluna de bloco, na altura real daquela coluna.
- A leitura dos raios DDA é processada em etapas ao longo de vários frames.
- A sombra do jogador local é priorizada mesmo em primeira pessoa, quando o modelo não está marcado como renderizado.

## Correções da versão 0.5.1

- Corrige a compilação no Vintage Story 1.22.8: converte explicitamente coordenadas locais para `float` antes de chamar `MeshData.AddVertex`.
- Os triângulos de preenchimento usam três chamadas `AddIndex`; `AddIndices` fica reservado aos pares de triângulos de seis índices.

## Como funciona e limitações

O efeito é uma simulação independente, não um shadow map físico.

A sombra do terreno usa ocupação de voxels para decidir se cada ponto recebe luz. A amostragem é alinhada às colunas do mundo e cada quad fica na altura da própria coluna, evitando que desníveis eliminem células inteiras. Ainda não reproduz a geometria interna exata de blocos parciais, cercas ou microblocos, nem projeta sombras detalhadas nas paredes verticais.

Para criaturas, o mod projeta os volumes dos elementos do modelo com as matrizes hierárquicas e poses animadas do Vintage Story. É uma aproximação pelos volumes dos cubos do modelo, não uma rasterização do contorno de cada triângulo da malha.

As pausas curtas são medidas no próprio renderizador: quando o cálculo de sombras ultrapassa o limite definido, o log registra o tempo e a quantidade de partes processadas. Avisos de sobrecarga do servidor são separados e não provam, por si só, que o mod de sombras causou a pausa.

## Configuração recomendada

Deixe **Sombras dinâmicas nativas = Desativadas (0)** nas configurações gráficas do Vintage Story/CARLBOOTSTRAP. O CARL Shadows não usa os shadow maps nativos. SMAA e as outras opções gráficas são independentes.

## Atualização pelo launcher

Na aba **Mods instalados**, o botão **ATUALIZAR** consulta o manifesto privado da branch `carlshadows-updates`, baixa somente o ZIP do mod e confere tamanho, SHA-256, identidade, versão e conteúdo antes de substituir apenas a pasta `Mods/CarlShadows`. O APK não é baixado nem reinstalado.

A atualização usa o token privado já configurado no CARLBOOTSTRAP para envio de logs. Ele precisa ter acesso ao repositório `CARLBOOTSTRAP` com **Contents: Read and write**. O launcher compara versões e não instala uma versão mais antiga por cima de uma mais nova.

Para a primeira instalação ou em instalações não gerenciadas, use **Arquivos → IMPORTAR PASTA MODIFICADA** ou o botão **CRIAR** na lista de mods.
