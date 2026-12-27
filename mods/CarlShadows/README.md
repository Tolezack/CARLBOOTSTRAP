# CARL Shadows 0.4.0

Mod independente de sombras simuladas para Vintage Story 1.22.8.

## O que muda

- Continua usando a direção real do sol e a oclusão de blocos calculada no CPU.
- Suaviza a máscara de sombra do terreno para reduzir bordas quadriculadas.
- Projeta sombras elípticas suaves para entidades próximas, usando suas caixas de colisão.
- Recria o shader próprio depois que o Vintage Story recarrega os shaders gráficos.
- Não usa `shadowCoordsFar`, `shadowCoordsNear`, includes de shader do jogo ou o shadow map nativo.

## Limitações

Este é um efeito aproximado, não um shadow map físico. As sombras de blocos e entidades são desenhadas na superfície superior do terreno; não produzem silhuetas detalhadas nas paredes verticais. Entidades usam formas elípticas projetadas, não o contorno exato do modelo.

O cálculo de oclusão é feito em uma grade de baixa resolução para reduzir o custo no celular. A atualização da máscara é limitada por intervalo e deslocamento do jogador.

Para usar este modo, deixe **Sombras dinâmicas nativas = Desativadas (0)** nas configurações gráficas do Vintage Story/CARLBOOTSTRAP. Isso evita que os passes nativos defeituosos continuem sendo usados. SMAA e as outras opções gráficas são independentes.

## Atualizar sem atualizar o aplicativo

O pacote contém a estrutura:

```
Mods/
└── CarlShadows/
    ├── modinfo.json
    ├── README.md
    └── src/
        └── CarlShadowsModSystem.cs
```

1. Extraia o ZIP no armazenamento do Android.
2. No CARLBOOTSTRAP, abra **Arquivos → IMPORTAR PASTA MODIFICADA**.
3. No seletor do Android, escolha a pasta **Mods** extraída do pacote (a que contém `CarlShadows`).
4. Aguarde a cópia terminar e reinicie o Vintage Story.

A importação copia os arquivos para a pasta Mods da instância ativa e substitui os arquivos de mesmo nome. Não substitui o APK, não apaga outros mods e não altera os mundos/saves.

**Importante:** o botão interno **CRIAR/ATUALIZAR CARL SHADOWS** copia a versão incluída no APK instalado. Para instalar esta versão 0.4.0 sem atualizar o aplicativo, use o procedimento de importação de pasta acima.
