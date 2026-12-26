Atualização do CARLBOOTSTRAP.

- O launcher agora verifica automaticamente se existe uma versão mais recente.
- Uma janela apresenta a versão e as novidades antes de iniciar o download.
- O APK é validado por SHA-256, identificador do pacote, versão e certificado de assinatura.
- A instalação usa o instalador oficial do Android e preserva os dados do aplicativo quando a assinatura é compatível.
- O menu de gráficos controla a qualidade nativa de sombras dinâmicas do Vintage Story (desligada, baixa, média, alta e muito alta). A opção é independente do SMAA e preserva as demais configurações gráficas.
- A lista de mods mostra uma engrenagem apenas quando encontra um arquivo JSON/JSON5 de configuração associado ao modid. O editor oferece campos booleanos, texto, números, objetos e listas; faz backup do arquivo antes de salvar.
- O CARL Shadows 0.3.0 gera carlshadows.json com Enabled e ShadowOpacity. Ele continua sendo um overlay translúcido no topo do terreno; as sombras reais de criaturas e faces verticais são as sombras dinâmicas nativas do jogo.
- Corrigido o instalador automático: agora o fluxo do APK é sincronizado e fechado antes de confirmar a sessão do PackageInstaller, evitando o erro “File still open”. Sessões que falham na cópia são abandonadas.

Edite este arquivo antes de publicar uma versão para definir as novidades exibidas no launcher.
