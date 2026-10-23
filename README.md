# CARLBOOTSTRAP — acesso aos arquivos do Vintage Story (Android)

Esta correção é para **o APK piloto do GitHub Actions**, não para o projeto Godot.
Ela utiliza o `FolderProvider` já existente no dnbootstrap, que apresenta os
arquivos privados do app por meio do Storage Access Framework (SAF) do Android.

## Instalação no GitHub

1. Abra seu repositório `CARLBOOTSTRAP`.
2. Atualize `.github/workflows/android-arm64.yml` com este arquivo.
3. Envie `tools/enable_file_access.py` para `tools/` no mesmo repositório.
4. **Não apague** `tools/prepare_upstream.py` nem `tools/verify_apk.py`.
5. Faça commit e execute **Actions → Build CARLBOOTSTRAP ARM64 → Run workflow**.
6. Instale o novo APK **como atualização do APK piloto**, sem desinstalar o anterior. A atualização requer a mesma assinatura. Se o Android exigir desinstalação, não faça isso sem salvar seus dados.

## Como usar no celular

O Android terá um segundo atalho chamado **CARLBOOTSTRAP Arquivos**. Ao abrir,
toque em **Abrir jogo / assets / DLLs** ou **Abrir dados / Mods / saves**.
Os arquivos são os mesmos usados pela versão do jogo que já está instalada.

Pastas reais (privadas ao APK):
- `<getFilesDir()>/vs/vintagestory/` — jogo, pasta `assets` e DLLs.
- `<getFilesDir()>/home/.config/VintagestoryData/` — dados, mods, saves.

Como esses arquivos são expostos via SAF, eles **não** viram uma pasta pública
`Documents/CARLBOOTSTRAP` ou `Download`. Se o gerenciador Samsung não abrir,
use um gerenciador que suporte SAF, ou escolha CARLBOOTSTRAP no menu lateral do
seletor de arquivos do Android. Nem todo gerenciador permite escrita via SAF.

**Faça backup antes de editar e feche o jogo durante as alterações**. DLLs x86-64
nativas e mods compilados para PC podem não ser compatíveis com o motor ARM64.

## Compatibilidade

Patch de código-fonte não contém o jogo comercial nem o código externo de
dnbootstrap. Somente testes estáticos foram executados; não foi gerado um APK
neste ambiente. Conserva `applicationId=org.carlbootstrap.arm64test` definido
no construtor anterior. Altera somente a autoridade SAF para um nome único.
