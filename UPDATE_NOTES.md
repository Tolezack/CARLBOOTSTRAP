Atualização CARLBOOTSTRAP — correções de diagnóstico e mods.
- A instalação atualiza o APK pelo instalador do Android e preserva os dados existentes do launcher e da instância ativa.\n
- Quarentena automática e reversível do arquivo legado CARLBOOTSTRAP_Shader_Profiler_Update.zip, identificado no log como inválido. O ZIP original é preservado fora das pastas pesquisadas pelo Vintage Story; nenhum outro mod ou save é removido.
- O instalador agora valida o JSON/JSON5 de modinfo.json e exige um modid antes de aceitar um pacote ZIP.
- A lista de mods identifica arquivos ZIP cujo modinfo.json está ausente ou inválido.
- A opção CORREÇÃO GLSL continua manual e preserva a escolha atual. Ela não é ativada automaticamente nesta versão, pois os erros de compilação dos shaders do jogo ainda precisam ser testados com o patch ativado no aparelho.
- Correção localizada dos shaders de partículas: mantém rgbaFog declarado no próprio particlesquad e protege a declaração contra duplicação no include; aplica precisão ESSL em particlesquad/particlesquad2d. Isso não ativa nem altera a opção ampla CORREÇÃO GLSL.
- CARL Shadows e os arquivos de mundo não são alterados por esta atualização.
