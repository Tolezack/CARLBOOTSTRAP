# Investigação Técnica: Runtime GLSL e Comportamento de Shaders no Vintage Story (CARLBOOTSTRAP)

Este documento apresenta a segunda investigação técnica aprofundada sobre o subsistema gráfico e de shaders do Vintage Story em execução no ambiente Android ARM64 via CARLBOOTSTRAP (com ANGLE/OpenGL ES 3.2 sobre Mali-G68 no Samsung Galaxy A16). 

Nenhum código foi modificado ou aplicado; esta análise baseia-se estritamente na arquitetura do motor, nos logs de execução (`vintage-story-debug-log.txt`) e na estrutura dos utilitários de patch (`tools/CarlShaderPatcher.java` e `tools/CarlShaderSafe.java`).

---

## 1. Origem e Precedência dos Shaders no Vintage Story

O Vintage Story organiza seus ativos gráficos em domínios de ativos lógicos (`game`, `creative`, `survival`), resolvidos em ordem de precedência (`game` -> `creative` -> `survival`). No sistema de arquivos da instalação do usuário, estes ativos residem em pastas como `assets/game/shaders/`, `assets/game/shaderincludes/`, etc.

### Arquivos Envolvidos na Investigação:
* **Shaders de Céu e Atmosfera:** `sky.vsh`/`.fsh`, `nightsky.vsh`/`.fsh`, `cloudmap.vsh`/`.fsh`, `cloudvolumetric.vsh`/`.fsh`, `aurora.vsh`/`.fsh`.
* **Shaders de Objetos Celestes e Máquinas:** `celestialobject.vsh`/`.fsh`, `machinegear.vsh`/`.fsh`.
* **Shaders de Partículas e Renderização Geral:** `particlesquad.vsh`/`.fsh`, `particlesquad2d.vsh`/`.fsh`, `chunkliquid.vsh`/`.fsh`, `chunktransparent.vsh`/`.fsh`, `blockhighlights.vsh`/`.fsh`, `entityanimated.vsh`/`.fsh`.
* **Includes Cruciais:** `shadowcoords.vsh`, `fogandlight.vsh`/`.fsh`, `vertexflagbits.ash`.

---

## 2. Pré-processamento GLSL e Inclusões Condicionais

### Como o Motor Resolve Includes e Macros:
1. O Vintage Story lê os arquivos `.vsh` e `.fsh`, resolve diretivas `#include` e injeta macros de pré-processador antes de submeter o código fonte para a API OpenGL (`glShaderSource`).
2. **Definição de `SHADOWQUALITY` e `SSAOLEVEL`:** Definidas pelo motor com base nas configurações gráficas do usuário.
3. **O Gatilho da Incompatibilidade:**
   * Includes como `shadowcoords.vsh` e `fogandlight.vsh` utilizam `#if SHADOWQUALITY > 0`.
   * Quando a qualidade de sombra está ativa (`> 0`), o include injeta `out vec4 shadowCoordsFar;` no vértice e `in vec4 shadowCoordsFar;` no fragmento.
   * **Diferença Desktop vs. Android / OpenGL ES:** Em drivers desktop (OpenGL Core), pequenos desvios na expansão de macros entre estágios são tolerados. No entanto, em drivers OpenGL ES via ANGLE em GPUs ARM Mali, o compilador GLSL é estrito: se o vértice não declara exatamente a mesma variável *varying* que o fragmento espera, ocorre um **erro de linkagem** (*Link Error: FRAGMENT varying X does not match any VERTEX varying*).
   * Shaders como `sky`, `cloudmap` e `machinegear` importam esses blocos, mas o vértice pode omitir a saída enquanto o fragmento exige a entrada.

---

## 3. Fluxo de Captura de Shader e Runtime OpenGL ES

### Fluxo de Chamadas (Vintage Story -> OpenTK -> GLFW -> ANGLE -> GLES):
1. O código gerenciado do Vintage Story chama os métodos de compilação da biblioteca OpenTK (`OpenTK.Graphics.OpenGL.GL.ShaderSource`, `CompileShader`, `LinkProgram`).
2. O OpenTK despacha essas chamadas para as funções nativas de OpenGL ES expostas pelo ANGLE/GLFW no Android.
3. **Diagnóstico Atual sem Modificação de Código:** O log atual (`vintage-story-debug-log.txt`) captura falhas através de `CarlShaderSafe.java` varrendo o log (`Link error in shader program for pass ...`). O código fonte GLSL pré-processado exato enviado ao driver não é impresso por padrão pelo motor nos logs de produção.


---

## 4. Análise dos Erros de Compilação nos Fragment Shaders

Erros como `Fragment shader is not compiled` em passes como `aurora`, `cloudvolumetric`, e `particlesquad` indicam que o driver OpenGL ES rejeitou o código fonte do fragment shader.

### Fatores Comprovados e Hipóteses:
1. **Versão do ESSL (OpenGL ES Shading Language):** Shaders do Vintage Story declaram `#version 330 core`. O ANGLE traduz para ESSL, mas certas construções de GLSL desktop (funções nativas, extensões de textura, loops complexos em `cloudvolumetric` e `aurora`) não possuem equivalentes diretos automáticos no ESSL gerado pelo tradutor do ANGLE.
2. **Qualificadores de Precisão:** Shaders volumétricos e de partículas exigem precisão explícita (`highp`, `mediump`) em variáveis de ponto flutuante em fragment shaders ESSL. A ausência de qualificadores causa falha imediata no compilador da GPU Mali.

---

## 5. A Relação com o Céu Preto quando as Sombras são Ativadas

* **Causa Raiz:** Quando as sombras estão ativadas, `SHADOWQUALITY` torna-se `> 0`, forçando a inclusão de lógicas de sombra nos shaders atmosféricos (`sky`, `nightsky`, `cloudmap`).
* Como esses shaders falham na linkagem (`varying shadowCoordsFar does not match any VERTEX varying`), o OpenGL descarta o programa gráfico.
* Sem os shaders de céu, o motor renderiza a cor de fundo padrão do *framebuffer* (preto sólido).
* **Desativar o `GLSL_COMPAT`:** Desativar a compatibilidade permite que o motor inicialize com os shaders originais, evitando o crash de *SIGSEGV* / *TypeInitializationException* causado por conflitos na reescrita de `rgbaFog`, embora os erros de linkagem nativos do motor permaneçam visíveis no log.

---

## 6. Revisão Crítica do Patcher Atual (`CarlShaderPatcher.java`)

1. **O Problema do Patcher Anterior:**
   * O patcher tentava injetar `rgbaFog`, `shadowCoordsFar`, `shadowCoordsNear` e `blockBrightness` com base em heurísticas de string.
   * Conflitos de macro-guardas e reescrita de `rgbaFog` geravam redeclarações e falhas fatais (`SIGSEGV`).
2. **Conclusão sobre Abordagens Futuras:**
   * Intervenções futuras nos shaders não devem tentar reescrever o código fonte via substituições textuais genéricas em tempo de execução sem validação sintática estrita.

---

## 7. Conclusão da Investigação

Esta segunda investigação confirma que **os erros de linkagem e compilação de shaders são inerentes à disparidade entre o GLSL de desktop esperado pelo Vintage Story e o ambiente OpenGL ES 3.2 / ANGLE em GPUs ARM Mali no Android**. Desativar o patcher (`GLSL_COMPAT`) restaura a estabilidade de inicialização, mas expõe as limitações nativas do motor em passes específicos que exigem tratamento cirúrgico futuro.
