Atualização CARLBOOTSTRAP — correções de diagnóstico e mods.
- A instalação atualiza o APK pelo instalador do Android e preserva os dados existentes do launcher e da instância ativa.\n
- Quarentena automática e reversível do arquivo legado CARLBOOTSTRAP_Shader_Profiler_Update.zip, identificado no log como inválido. O ZIP original é preservado fora das pastas pesquisadas pelo Vintage Story; nenhum outro mod ou save é removido.
- O instalador agora valida o JSON/JSON5 de modinfo.json e exige um modid antes de aceitar um pacote ZIP.
- A lista de mods identifica arquivos ZIP cujo modinfo.json está ausente ou inválido.
- A opção CORREÇÃO GLSL continua manual e preserva a escolha atual. Ela não é ativada automaticamente nesta versão, pois os erros de compilação dos shaders do jogo ainda precisam ser testados com o patch ativado no aparelho.
- Correção localizada dos shaders de partículas: mantém rgbaFog declarado no próprio particlesquad e protege a declaração contra duplicação no include; aplica precisão ESSL em particlesquad/particlesquad2d. Isso não ativa nem altera a opção ampla CORREÇÃO GLSL.
- CARL Shadows e os arquivos de mundo não são alterados por esta atualização.


### Instância Rust experimental — análise nativa ARM64
- A criação de instâncias agora permite escolher o perfil padrão (.NET) ou Rust experimental, com marcador independente por instância. Instâncias antigas continuam sendo tratadas como .NET.
- O APK inclui uma biblioteca Rust nativa ARM64 via JNI. O botão **ANALISAR ASSETS COM RUST** examina a instalação, classifica arquivos, mede volumes e sugere áreas que merecem profiling.
- O scanner tem limites de profundidade/quantidade e não segue links simbólicos. O relatório fica salvo como .carlrust-analysis.json na pasta da instância.
- **Limitação importante:** esta primeira etapa é um analisador nativo, não uma conversão do motor do Vintage Story. O jogo continua executando o motor .NET original e nenhum asset é regravado. Ganho de FPS só poderá ser avaliado após portar um componente real, integrá-lo ao motor e comparar medições no aparelho.


### Controle PS2 USB Microntek (0079:0006)
- Adiciona leitura USB HID direta para o Microntek USB Joystick / DragonRise PC TWIN SHOCK quando o Android lista o adaptador no barramento USB, mas não o publica pelo InputManager.
- Lê o endpoint HID interrupt-IN de 8 bytes e interpreta os quatro eixos, o hat switch e os 12 botões, com mapeamento configurável no editor de controles.
- O launcher solicita a autorização USB padrão do Android. Não instala driver de kernel, não exige root e mantém o caminho InputManager para outros controles.
- A compatibilidade depende de o Android enumerar o dispositivo USB 0079:0006 e permitir que o app assuma a interface HID; precisa de teste físico no adaptador do usuário.


### Inventário e combate por toque direto
- Nos menus e inventários com cursor liberado, o dedo posiciona diretamente o ponto de clique; pressionar e arrastar mantém o clique esquerdo ativo para mover itens entre slots.
- O cursor gráfico virtual fica oculto durante a interação por toque e reaparece ao detectar movimento de mouse físico.
- No mundo 3D, toque rápido gera clique esquerdo curto para atacar; manter pressionado mantém o clique esquerdo ativo para quebrar blocos. O clique é sempre liberado ao soltar ou cancelar o toque.
- O movimento do dedo continua controlando a câmera; botões virtuais já existentes continuam para uso/colocação.
- Não é criado botão CTRL extra: o launcher preserva o controle Ctrl que já existe no layout do jogo.
