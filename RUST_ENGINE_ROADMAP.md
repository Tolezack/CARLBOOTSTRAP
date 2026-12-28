# CARLBOOTSTRAP — roteiro do motor Rust experimental

## Estado implementado: etapa 1

A criação de uma instância oferece dois perfis isolados:

- **Padrão (.NET):** comportamento antigo. Instâncias antigas sem marcador também continuam neste perfil.
- **Rust experimental:** grava o marcador .engine=rust, inclui a biblioteca nativa Rust ARM64 no APK e libera o botão **ANALISAR ASSETS COM RUST**.

O scanner nativo visita a instalação do Vintage Story sem alterar arquivos, classifica imagens/texturas, modelos, áudio, shaders, definições, bibliotecas e arquivos compactados, conta tamanhos e gera recomendações iniciais. O relatório é salvo na raiz da instância como .carlrust-analysis.json.

O scanner impõe limites de profundidade e quantidade de arquivos e ignora links simbólicos. Ele não lê conteúdo executável, não carrega DLLs, não injeta código no jogo e não tenta converter arquivos desconhecidos.

## O que ainda não é Rust

O jogo continua iniciando o executável .NET original. O marcador Rust seleciona uma instância experimental do launcher e habilita o diagnóstico nativo; não substitui Vintagestory.dll, bibliotecas C# ou o renderer. Portanto, esta etapa não promete aumento de FPS.

## Próximas etapas técnicas

1. Coletar medições reais do jogo (CPU, tempo de carregamento, alocação de memória e FPS) e relacionar os gargalos com as categorias identificadas.
2. Escolher uma tarefa isolada e determinística que tenha custo comprovado, definir sua API e criar testes de equivalência com a implementação C#.
3. Implementar essa tarefa em Rust e integrar por uma fronteira nativa estável (JNI no lado Android e uma ponte compatível com o runtime .NET dentro do processo do jogo).
4. Ativar a substituição somente na instância Rust, manter fallback para C# e registrar erros sem corromper saves ou assets.
5. Comparar a mesma cena/carga com e sem o módulo Rust. Manter a substituição apenas se houver ganho mensurável sem regressões.

Uma conversão completa do motor exige reimplementar e manter uma grande parte das APIs, sistemas de mundo, entidades, renderização, áudio, física e mods do Vintage Story. Não é uma simples conversão automática de assets.
