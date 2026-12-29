# JamboCut — Fase 0

Fork do Concat mantido como produto próprio, acompanhando o upstream sem
reescrever o núcleo do editor.

## Decisões

- Nome: **JamboCut** 🟣
- Logo principal: **B · Jambo cortado**
  (`assets/jambocut/jambocut-logo-b-jambo-cortado.svg`)
- Primary: `#7C3AED`
- UI: dashboard escuro com cards, roxo em navegação ativa/seleção/ação
  principal e âmbar só como destaque quente.
- `applicationId` provisório: `app.jambocut.editor` — confirmar antes do
  primeiro release; trocar depois quebra atualização e dados.

## Branches

- `upstream-main`: espelho do upstream, sem commits do JamboCut.
- `main`: produto JamboCut.
- `fase0/*`, `agent/*`: features em PRs pequenos.

## Sincronização

`.github/workflows/upstream-sync.yml` verifica `jub0t/concat` diariamente,
tenta o merge numa branch `sync/upstream-*`, abre PR se passar e issue se
houver conflito. Nenhum merge entra sem CI verde e smoke test Android/MCP.

## Próximas fases

1. MCP remoto no Android + presets/compartilhamento social.
2. Agente interno BYOK: OpenAI, Grok/xAI, OpenRouter e Gemini.
3. Cliente MCP remoto + configs para Claude, Codex, OpenCode e Cursor.
4. Publicação direta oficial em Instagram/Facebook/TikTok, sempre com
   revisão e aprovação.
