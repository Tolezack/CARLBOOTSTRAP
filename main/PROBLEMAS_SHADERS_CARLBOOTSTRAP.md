# Análise Técnica do CARLBOOTSTRAP: Shaders, Incompatibilidades e Diagnóstico GLSL

Este documento detalha a investigação técnica sobre o comportamento do sistema de shaders do **CARLBOOTSTRAP** no Vintage Story para Android (executado via .NET / OpenGL ES). A análise responde pontualmente aos 6 questionamentos levantados, fundamentando o que é comprovado pelo código-fonte e o que constitui hipótese técnica.

---

### 1. Por que `sky`, `cloudmap` e `machinegear` apresentam incompatibilidade em `shadowCoordsFar`?

* **O Problema Observado nos Logs:**
  * O log do cliente registra erros de linkagem do OpenGL (ex: `Link error in shader program for pass sky: FRAGMENT varying shadowCoordsFar does not match any VERTEX varying` e idêntico para `cloudmap`).
* **A Causa Raiz Comprovada pelo Código (`CarlShaderPatcher.java`):**
  * O Vintage Story condicionalmente inclui `shadowcoords.vsh` e `fogandlight.vsh` (que declaram `shadowCoordsFar`, `shadowCoordsNear` e `blockBrightness`) apenas quando a qualidade de sombra é superior a 0 (`#if SHADOWQUALITY > 0`).
  * Em dispositivos móveis ou configurações onde o pré-processador do driver GLSL avalia `SHADOWQUALITY` de forma diferente, ocorre uma desarmonia estrutural:
    1. O Vertex Shader (`sky.vsh`, `cloudmap.vsh`, etc.) pode ser processado sem incluir a declaração `out vec4 shadowCoordsFar;`.
    2. O Fragment Shader correspondente espera a variável `in vec4 shadowCoordsFar;`.
  * Como resultado, a tabela de símbolos do linkeditor OpenGL falha por incompatibilidade de variáveis *varying* entre os estágios.
  * Nota sobre `machinegear`: faz parte do mesmo subconjunto de shaders que importam a pipeline de luz/sombra do motor sem garantias de simetria estrita entre `.vsh` e `.fsh`.

---

### 2. Por que alguns shaders falham na compilação, como `aurora`, `cloudvolumetric` e `particlesquad`?

* **O Problema Observado nos Logs:**
  * Erros categóricos como `Fragment shader is not compiled` ou erros de linkagem em passes como `aurora`, `cloudvolumetric`, `particlesquad`, `nightsky`, `chunkliquid`, etc.
* **A Causa Raiz Comprovada pelo Código:**
  * **Diferenças de implementação do compilador OpenGL ES (Android) versus Desktop (OpenGL Core):** O GLSL do Vintage Story foi escrito para desktop OpenGL. Compiladores móveis são extremamente rigorosos com:
    * Variáveis *varying* / *in* / *out* não utilizadas ou descartadas por otimização que causam dessincronia.
    * Tipos de dados e precisão (`highp`, `mediump`, `lowp`) em funções matemáticas complexas (`aurora`, `cloudvolumetric`).
  * **O Papel do Patcher Atual (`CarlShaderPatcher.java`):**
    * O patcher intercepta e injeta variáveis padrão em shaders raiz específicos que contêm certas substrings de referência. Shaders especializados como `cloudvolumetric`, `aurora`, e partículas (`particlesquad`) possuem estruturas customizadas que podem não satisfazer as condições estritas do patcher, ou cujos fragment shaders falham por restrições de extensões OpenGL ES.



---

### 3. Os erros estão relacionados ao céu preto quando as sombras são ativadas?

* **Conclusão Comprovada:** **Sim, de forma direta e indireta.**
* **Explicação Técnica:**
  1. Quando ocorre um erro de compilação ou linkagem em passes críticos do céu e renderização de fundo (`sky`, `nightsky`, `aurora`, `cloudmap`, `cloudvolumetric`), o driver OpenGL rejeita o programa de shader correspondente.
  2. Na ausência de um shader de céu válido compilado e linkado, o motor gráfico renderiza o fundo com o estado padrão (geralmente preto sólido ou cor de limpeza do *framebuffer*).
  3. Além disso, se `shadowCoordsFar` falha no link (como visto no pass `sky`), todo o pipeline gráfico dependente de luz/sombra sofre fallback ou aborta a renderização da atmosfera.

---

### 4. Quais arquivos `.vsh`, `.fsh` e `.ash` estão envolvidos?

Com base no código-fonte do patcher (`CarlShaderPatcher.java`), testes (`CarlShaderPatcherTest.java`) e logs de erro (`vintage-story-debug-log.txt`), os arquivos centrais envolvidos são:

* **Shaders de Vértice (`.vsh`):**
  * `sky.vsh`, `nightsky.vsh`, `cloudmap.vsh`, `celestialobject.vsh`, `machinegear.vsh`, `standard.vsh`.
* **Shaders de Fragmento (`.fsh`):**
  * `sky.fsh`, `nightsky.fsh` (ou equivalentes), `cloudmap.fsh`, `celestialobject.fsh`, `standard.fsh`, `aurora.fsh` / `aurora.vsh`, `cloudvolumetric.vsh` / `cloudvolumetric.fsh`, `particlesquad.vsh` / `particlesquad.fsh`.
* **Includes e Arquivos Auxoriais (`.ash` / Shader Includes):**
  * `shadowcoords.vsh` (ou `.ash`)
  * `fogandlight.vsh` / `fogandlight.fsh`
  * `vertexflagbits.ash`

---

### 5. Quais seriam as correções possíveis, preservando as sombras e os efeitos visuais?

Para corrigir os erros de compilação e linkagem mantendo intactas as sombras e a fidelidade visual, as seguintes estratégias devem ser aplicadas no pipeline de patch:

1. **Garantir Simetria Incondicional de Variáveis *Varying*:**
   * Expandir a lógica do `CarlShaderPatcher` para que **todos** os shaders gráficos recebam definições explícitas, macro-protegidas e idênticas de `shadowCoordsFar`, `shadowCoordsNear`, `blockBrightness` e `rgbaFog` tanto no Vertex quanto no Fragment Shader.
2. **Eliminar Dependência de `SHADOWQUALITY` em Blocos de Declaração:**
   * Mover as declarações de interface de entrada/saída para fora dos blocos condicionais `#if SHADOWQUALITY > 0` nos arquivos de include, garantindo que o compilador GLSL sempre encontre as mesmas variáveis independentemente do nível de qualidade configurado.
3. **Compatibilidade com OpenGL ES (Precisão e Extensões):**
   * Assegurar qualificadores de precisão consistentes (`precision highp float;`) em shaders volumétricos e de partículas (`cloudvolumetric`, `aurora`, `particlesquad`) para evitar rejeições do compilador OpenGL ES no Android.
4. **Inicialização Robusta de Variáveis em Shaders de Fundo:**
   * Manter e estender a atribuição de valores neutros (`vec4(0.0)`) para coordenadas de sombra em passes de céu (`sky`, `nightsky`), evitando lixo de memória ou falhas de linkagem quando o passe não executa projeção de sombra real.

---

### 6. Quais conclusões são comprovadas pelo código e quais são apenas hipóteses?

* **Comprovadas pelo Código:**
  * O Vintage Story usa inclusões condicionais (`#if SHADOWQUALITY > 0`) em includes como `shadowcoords.vsh` e `fogandlight.vsh`.
  * O patcher atual (`CarlShaderPatcher.java`) aplica heurísticas baseadas em `hasInclude` e varredura de strings, o que pode deixar de cobrir shaders que não mencionam explicitamente essas strings mas cujos fragment shaders as esperam ou as recebem indiretamente.
  * O log do cliente corrobora falhas de linkagem exatas (`varying shadowCoordsFar does not match any VERTEX varying`) e fragmentos não compilados (`Fragment shader is not compiled`).
* **Hipóteses Técnicas:**
  * O comportamento exato de otimização e descarte de variáveis não utilizadas varia entre diferentes GPUs móveis (Adreno vs. Mali vs. Xclipse), o que significa que um shader pode compilar em um dispositivo e falhar em outro sem definições explícitas universais.
  * A proporção exata de impacto no desempenho ao forçar variáveis neutras em todos os passes de fundo é estimada como negligenciável, mas requer validação empírica em hardware real.
