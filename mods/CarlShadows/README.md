# CARL Shadows 0.6.0

Mod client-side de sombras híbridas para Vintage Story 1.22.8.

## 0.6.0 — Silhuetas reais do motor

- Substitui a projeção de cubos individuais de jogadores e animais por uma renderização no mapa de profundidade privado, usando o shader nativo `Shadowmapentityanimated`.
- Chama o renderizador real da entidade (`DoRender3DOpaque` e `DoRender3DOpaqueBatched`). Isso reutiliza a matriz de modelo do Vintage Story, os pivôs, escala, rotação, a malha usada no passe de sombra e o UBO de animação.
- Usa `Chunkshadowmap` e a malha de tesselação do bloco para folhas, plantas, grama cruzada, cercas e outras formas não cúbicas. Os shaders descartam pixels transparentes pelo alpha da textura, então a sombra segue o desenho da planta em vez de preencher o cubo inteiro.
- Junta as silhuetas de entidades e blocos em um mapa de profundidade privado de 512×512 e aplica filtragem PCF 3×3 na malha de recepção do terreno.
- Mantém a amostragem DDA como fallback para blocos sólidos cúbicos comuns. Blocos com geometria própria são removidos desse teste de ocupação para não serem tratados como cubos.
- Registra no log `GL_VERSION`, `GL_SHADING_LANGUAGE_VERSION`, vendor, renderer e extensões selecionadas, consultando o contexto OpenGL durante a etapa de renderização.
- O framebuffer é criado somente quando o contexto gráfico já está ativo. O formato de profundidade tenta DepthComponent32, depois DepthComponent24 e DepthComponent16 para acomodar drivers GLES; se nenhum funcionar, o fallback de terreno continua disponível.
- Não altera `shadowMapQuality`, não força uma versão OpenGL falsa e não exige ativar as sombras globais do Vintage Story. O APK do CARLBOOTSTRAP não é reconstruído por esta atualização.

## Limites e comportamento

O mapa de silhuetas é atualizado aproximadamente a cada 66 ms. Para manter o custo adequado ao Android, são rasterizadas no máximo 8 entidades próximas e 144 posições de blocos não cúbicos próximas ao jogador. A lista de blocos é refeita junto com a malha de terreno.

O mapa privado não depende dos shadow maps globais do jogo. O passe usa os programas nativos do Vintage Story, mas mantém seu próprio framebuffer e composição no terreno. A compatibilidade final depende de o driver/wrapper oferecer suporte funcional aos formatos de framebuffer, depth texture e shaders exigidos. A CI valida estrutura, referências e testes estáticos; ela não substitui o teste visual no Galaxy A16.

## Diagnóstico gráfico

Procure no log do cliente por:

- `[CARL Shadows] GL runtime:` — versões OpenGL/GLSL realmente retornadas pelo contexto ativo.
- `desktop-OpenGL-4.3-or-newer=true/false` — informa se a versão reportada é OpenGL desktop 4.3 ou superior. OpenGL ES é identificado separadamente e não é contado como OpenGL desktop 4.3.
- `[CARL Shadows] Native silhouette pass active:` — confirma que o mod conseguiu executar os passes de malha nativos.
- `Private silhouette framebuffer could not be created` — indica falha na criação do framebuffer/depth texture; nesse caso o mod mantém o fallback DDA.

## Configuração

Mantenha **Sombras dinâmicas nativas = Desativadas (0)**. O CARL Shadows usa os shaders nativos de silhueta em um framebuffer próprio; não precisa habilitar o shadow map global, que pode causar problemas no céu em alguns wrappers Android.

A configuração `Mods/CarlShadows/carlshadows.json` continua aceitando:

```json
{
  "Enabled": true,
  "ShadowOpacity": 0.40
}
```

## Atualização pelo launcher

Na aba **Mods instalados**, o botão **ATUALIZAR** consulta a branch privada `carlshadows-updates`, baixa somente o ZIP do mod e confere tamanho, SHA-256, identidade, versão e conteúdo antes de substituir apenas `Mods/CarlShadows`. O APK não é baixado nem reinstalado.

Para a primeira instalação ou instalações não gerenciadas, use **Arquivos → IMPORTAR PASTA MODIFICADA**.
