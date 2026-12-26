# Investigação Técnica: Erros de Linkagem de Shaders GLSL (Runtime OpenGL ES / ANGLE)

Este documento apresenta uma análise técnica detalhada dos erros de compilação e linkagem de shaders ocorridos durante o carregamento do Vintage Story no ambiente Android sob o wrapper **CARLBOOTSTRAP** (utilizando ANGLE / OpenGL ES 3.2 em dispositivos ARM).

---

## 1. Contexto e Ambiente de Execução
- **Dispositivo:** Samsung Galaxy A16 5G (`SM-A166M`)
- **Android:** 16 (API 36)
- **Runtime Gráfico:** ANGLE (ARM, Vulkan 1.3.219, Mali-G68) com LTW (OpenLTW 3.3 OpenGL ES 3.2 ESSL 320)
- **Versão do Jogo:** Vintage Story v1.22.8 (Stable) com .NET 10.0.16

---

## 2. Resumo dos Erros Extraídos do Log de Debug

Durante a fase `Begin loading shaders` (`Load shaders now`), múltiplos programas de renderização falharam na compilação do fragment shader ou na validação de interfaces de varying entre o Vertex Shader e o Fragment Shader.

### A. Falhas de Compilação de Fragment Shaders
Os seguintes passes falharam porque o **Fragment Shader não foi compilado** com sucesso pelo driver OpenGL ES / ANGLE:
1. `particlesquad` (Passo de partículas quadradas)
2. `nightsky` (Passo de céu noturno)
3. `woittest` (Passo de teste de renderização)
4. `chunkliquid` (Passo de renderização de líquidos em blocos)
5. `chunktransparent` (Passo de renderização de blocos transparentes)
6. `blockhighlights` (Passo de destaque de blocos selecionados)
7. `particlesquad2d` (Passo de partículas 2D na interface/GUI)
8. `aurora` (Passo de efeito de aurora boreal)
9. `cloudvolumetric` (Passo de nuvens volumétricas)
10. `entityanimated` (Passo de animação de entidades)

### B. Incompatibilidades de Interface Varying (Vertex vs Fragment)
Ocorreram erros de linkagem estrita do GLSL onde variáveis `varying` declaradas no Fragment Shader não encontram correspondência exata no Vertex Shader (ou possuem divergência de qualificação de precisão / layout):

1. **Passo `sky`:**
   - **Erro:** `FRAGMENT varying shadowCoordsFar does not match any VERTEX varying`
   - **Causa:** A variável `shadowCoordsFar` é consumida no fragment shader do céu, mas o vertex shader correspondente não a emite (ou ela foi removida por otimização / ausência de suporte a sombras em certas configurações de céu).

2. **Passo `celestialobject`:**
   - **Erro:** `FRAGMENT varying fragPosition does not match any VERTEX varying`
   - **Causa:** Desalinhamento da variável `fragPosition` entre o pipeline de vértices e fragmentos do objeto celeste (sol/lua).

3. **Passo `cloudmap`:**
   - **Erro:** `FRAGMENT varying shadowCoordsFar does not match any VERTEX varying`
   - **Causa:** Semelhante ao passe `sky`, o mapa de nuvens tenta ler `shadowCoordsFar` sem a devida transmissão pelo vertex shader.

---

## 3. Análise de Causas Raiz

1. **Rigor do ESSL 320 / ANGLE:**
   O compilador GLSL do ANGLE/Vulkan é estrito quanto ao empacotamento de varyings e diretivas `#version 300 es` / `#version 320 es`. Variáveis declaradas em um estágio e não utilizadas ou não declaradas exatamente com o mesmo tipo no outro estágio geram falha de linkagem imediata.
2. **Inclusões Compartilhadas (`shaderincludes`):**
   Muitos shaders de blocos (`chunkliquid`, `chunktransparent`) e entidades (`entityanimated`) dependem de includes globais de nevoeiro e sombras (`rgbaFog.glsl`, `shadows.glsl`). Modificações recentes nos matchers de fog/shadows podem ter deixado varyings órfãos em passes específicos que não utilizam sombras distantes (`shadowCoordsFar`).
3. **Tratamento de Erros no Wrapper LTW:**
   Embora o jogo continue executando após os erros de linkagem (comportamento de fallback do motor gráfico ou ausência de aborto fatal imediato), a ausência desses shaders causa falhas visuais críticas, travamentos de renderização (crashes de GPU/Context loss) ou buracos gráficos.

---

## 4. O Que Precisa Ser Arrumado (Ações e Caminhos)

### Caminhos Críticos dos Shaders no Repositório:
- Shaders principais: `assets/game/shaders/` (ou diretório correspondente nos assets do cliente/servidor injetados pelo bootstrap)
- Includes compartilhados: `assets/game/shaderincludes/`

### Correções Necessárias:

1. **Ajustar Varyings Órfãos (`shadowCoordsFar` e `fragPosition`):**
   - Nos vertex shaders dos passes `sky`, `cloudmap` e `celestialobject`, garantir que `shadowCoordsFar` e `fragPosition` sejam declarados e repassados corretamente quando o suporte a sombras/iluminação estiver ativo, ou isolar o código com diretivas condicionais de pré-processador (`#ifdef SHADOWS`).

2. **Corrigir Erros de Compilação em Fragment Shaders:**
   - Inspecionar os logs detalhados do driver ANGLE para cada passe (`particlesquad`, `nightsky`, `chunkliquid`, `chunktransparent`, `blockhighlights`, `aurora`, `cloudvolumetric`, `entityanimated`).
   - Verificar incompatibilidades de sintaxe ESSL 320 (ex: uso incorreto de funções embutidas obsoletas, falta de precisão `precision highp float;`, ou conflitos em blocos `layout`).

3. **Validação do Pipeline de Inclusão de Shaders:**
   - Revisar os scripts de patch (`tools/patch_dotnet10_crash.py` e rotinas de sanitização de includes em `rgbaFog.glsl`) para garantir que nenhuma inclusão injete código incompatível com fragment shaders específicos de partículas e líquidos.
