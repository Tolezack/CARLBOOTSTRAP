# CARLBOOTSTRAP — otimização experimental (A16 5G)

Este ZIP é um **patch do projeto GitHub Actions**, não um APK pronto e não contém os arquivos comerciais do Vintage Story nem fontes do dnbootstrap. Mantém o nome CARLBOOTSTRAP.

## Mudanças

- Compila o **iniciador nativo** e a biblioteca GLFW usando `-O2`, ainda dentro do APK debug-assinado, com os logs disponíveis. O jogo em C#/.NET **não é recompilado** pelo Gradle.
- Botão **Resolução interna** no menu CARLBOOTSTRAP, com **100% (padrão)**, 85% e 75%. Só muda o tamanho do buffer de renderização do `SurfaceView`; os controles ocupam a tela inteira. Reinicie o jogo depois de escolher.
- 85% significa cerca de 72% dos pixels; 75% significa cerca de 56% dos pixels de 100%, se a mudança for aplicada. Os ganhos reais de FPS dependem da GPU, driver, shaders, CPU e resolução.
- As pastas de importação `vs/` e de mods/saves do patch anterior continuam disponíveis.

## Instalação

Envie os arquivos do ZIP para a **raiz** do repositório CARLBOOTSTRAP, mantendo `.github/workflows/android-arm64.yml` e `tools/`. Faça commit e execute **Actions > Build CARLBOOTSTRAP ARM64 > Run workflow**. Baixe o APK em Artifacts se o job concluir. Recomenda-se manter backup dos saves e da pasta de mods.

**Não é garantido que a nova versão do APK possa atualizar a instalada:** a assinatura debug do GitHub pode mudar. Evite desinstalar sem backup.

## Testes sugeridos

1. Abra um mesmo mundo em 100%, anote FPS por 1 minuto, teste os botões/toque/GUI e veja o céu.
2. Feche completamente o jogo. Altere para 85%; repita no mesmo lugar.
3. Se estiver estável, teste 75%. Compare suavidade, travamentos, nitidez e bugs de interface.
4. Caso apareçam telas pretas, travamentos ou toque deslocado, volte para 100% e envie `logcat`/log do jogo.

Para a GPU Mali-G68 do Galaxy A16, também teste desligar God Rays, SSAO e nuvens volumétricas e reduzir distância de visão. **Não há números de FPS prometidos**.

## Limitações

- Build e interface foram revisados estaticamente; não houve compilação Android nem teste em aparelho.
- O benefício do `-O2` para o host e GLFW pode ser pequeno. O maior potencial vem de reduzir os pixels gráficos, sem garantia.
- A escala de `SurfaceView` é experimental e pode afetar interface ou mouse: por isso o valor padrão permanece em 100%.
- O projeto upstream não expôs uma licença explícita na última inspeção. Confira permissões antes de redistribuir a implementação de terceiros.
