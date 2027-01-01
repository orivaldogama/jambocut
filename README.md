<p align="center">
  <img src="assets/jambocut/jambocut-logo-b-jambo-cortado.svg" alt="JamboCut" width="120" />
</p>

<h1 align="center">JamboCut 🟣</h1>
<h3 align="center">Editor de vídeo para Android, fork do Concat, feito para ser controlado por agentes de IA.</h3>

O **JamboCut** é um fork do [Concat](https://github.com/jub0t/Concat), o editor de vídeo
gratuito e de código aberto de [jub0t](https://github.com/jub0t). Ele usa o mesmo motor
de edição e o mesmo formato de projeto do Concat, com identidade própria (nome, ícone e
`applicationId` próprios) e uma camada fina de funcionalidades voltadas a agentes de IA,
mantida sincronizável com o upstream.

## O que o JamboCut adiciona

- **Controle remoto MCP**: servidor MCP (Streamable HTTP) dentro do app Android, desligado
  por padrão e ligado pelo usuário em Configurações. Um agente externo (Muse, Claude,
  Codex, OpenCode, Cursor e outros clientes MCP) edita o projeto no aparelho usando o
  mesmo catálogo de ferramentas do editor.
- **Pareamento por aprovação**: nada de copiar token. O cliente pede pareamento, o usuário
  aprova ou nega no aparelho, e cada cliente pareado pode ser revogado individualmente.
  No aparelho fica só o hash da credencial.
- **Agente interno BYOK**: chat dentro do editor, um por projeto, com streaming e uso das
  ferramentas reais de edição. Provedores: **Grok (xAI), OpenAI, OpenRouter, Gemini e
  NVIDIA**, com a chave do próprio usuário (BYOK), guardada criptografada no aparelho.
  Assinatura de ChatGPT, SuperGrok ou Gemini não é crédito de API; é preciso chave de API
  do provedor. Ações destrutivas e exportação pedem aprovação na tela.
- **Chaves de terceiros**: tela única para gerenciar as chaves dos provedores de IA e do
  Pixabay. Colar a chave valida no provedor e lista os modelos da conta, com busca;
  escolher o modelo salva. Chave inválida nunca é gravada.
- **Memória do agente**: instruções permanentes editáveis (soul) e um `MEMORIA.md` dentro
  de cada projeto. O histórico do chat persiste no projeto; limpar a conversa não apaga a
  memória.
- **Assets gratuitos**: painel de busca de áudios, imagens e vídeos do
  [Openverse](https://openverse.org) (sem chave, só licenças CC0/CC BY) e do
  [Pixabay](https://pixabay.com) (com chave gratuita do usuário). Cada asset baixado guarda
  fonte, autor e licença junto do projeto, com lista de créditos pronta para copiar.
- **Presets sociais**: formatos 9:16 (Reels/TikTok), 4:5 e 1:1 (feed) e 16:9, com guias de
  área segura, capa do projeto, legenda editável e compartilhamento pela folha do Android.
  Nada é publicado automaticamente; quem confirma a postagem é o usuário no app da rede.
- **Atualização OTA**: o app verifica as releases deste fork e instala a nova versão só com
  o toque do usuário. Nunca aponta para o APK oficial do Concat, cuja assinatura é outra.

## Como instalar

Baixe o APK mais recente em
[Releases](https://github.com/orivaldogama/jambocut/releases) deste repositório e instale
no Android (arm64). As versões do fork seguem o formato `v<versão-upstream>-agent.<n>`.
Depois de instalado, as atualizações chegam pelo próprio app, em
Configurações → Atualizações.

## Estado do projeto

Em desenvolvimento ativo, com testes antes de produção. Uma auditoria completa do código
do fork foi feita e o build de desenvolvimento correspondente aguarda aprovação no
aparelho; só depois disso ele vira pull request e release.

Planejado, ainda não entregue:

- **Relay carteiro**: conexão própria para o agente externo alcançar o aparelho fora da rede
  local, sem depender de VPN de terceiros. O desenho e o código do relay existem; falta a
  publicação do serviço e o cliente no app. Hoje o controle remoto funciona na rede local
  ou por VPN do próprio usuário (ex.: Tailscale).
- **Publicação direta nas redes sociais** pelas APIs oficiais (Instagram profissional,
  Página do Facebook, TikTok), sempre com revisão e aprovação. Hoje o caminho é preset +
  compartilhamento do Android.

## Sincronia com o upstream

O fork é uma camada fina sobre o Concat: namespace e código seguem `app.concat.editor`,
as funcionalidades novas vivem em módulos próprios e os pontos de integração são mínimos.
A branch `upstream-main` espelha o upstream sem commits nossos, e a sincronização é feita
em merges pequenos e frequentes, com CI verde antes de qualquer release.

## Licença e créditos

O JamboCut é distribuído sob a [AGPL-3.0-or-later](LICENSE), a mesma licença do Concat.

Crédito ao projeto original: **Concat**, de [jub0t](https://github.com/jub0t) e
contribuidores — <https://github.com/jub0t/Concat>. O nome e o logotipo do Concat
pertencem ao projeto original; o JamboCut tem identidade própria.
