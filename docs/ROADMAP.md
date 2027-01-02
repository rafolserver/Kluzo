# Roadmap de Implementação — **Kluzo**

> [!WARNING]
> **PT-BR:** Este repositório (**Kluzo**) é um fork pessoal do [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso), **100% vibecoded com IA** por alguém que não sabe programar nem revisa código manualmente. Ele só é público porque o GitHub não permite forks privados de repositórios públicos. Sem garantias, sem suporte oficial — use por sua conta e risco.
>
> **EN:** This repository (**Kluzo**) is a personal fork of [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso), **100% vibecoded with AI** by someone who does not read or write code. It is only public because GitHub does not allow private forks of public repositories. No warranties, no official support — use at your own risk.

Este arquivo é o **plano vivo** do Kluzo no GitHub. A especificação técnica completa está em [`docs/ARCHITECTURE.md`](ARCHITECTURE.md).

---

## Status Geral das Fases

| Fase | Escopo | Branch / PR | Status |
| :--- | :--- | :--- | :--- |
| **Fase 0** | Bootstrap do fork, 100% offline, identidade, READMEs bilíngues e CI/Release | `phase-0-bootstrap` ([PR #1](https://github.com/rafolserver/Kluzo/pull/1)) | ✅ Concluída |
| **Fase 1** | Busca instantânea + `:services:shizuku` + `:services:termux` | `phase-1-core-bridges` ([PR #2](https://github.com/rafolserver/Kluzo/pull/2)) | ✅ Concluída |
| **Fase 2** | Núcleo `:core:extensions`, QuickJS, segurança `.kpack` e auditoria SAF | `phase-2-extensions-core` ([PR #3](https://github.com/rafolserver/Kluzo/pull/3)) | ✅ Concluída |
| **Fase 3** | Renderizador Compose v1 + comandos de busca + `settingsSchema` | `phase-3-dsl-and-commands` ([PR #4](https://github.com/rafolserver/Kluzo/pull/4)) | ✅ Concluída |
| **Fase 3.5** | Sintaxe natural nativa de alarme e temporizador com etiqueta | `phase-3-5-natural-alarm-syntax` ([PR #5](https://github.com/rafolserver/Kluzo/pull/5)) | ✅ Concluída |
| **Fase 3.6** | Pasta do Kluzo ("Nada se perde"): auto-backup SAF, extensões, papel de parede e restauração no 1º acesso | `phase-3-6-kluzo-folder-sync` | ✅ Concluída (aguardando merge) |
| **Fase 4** | Extensões de referência (`agua.kpack` e `whatsapp_quick.kpack`) | `phase-4-reference-kpacks` | ⏳ Pendente |
| **Fase 5** | Skill do fork (`.agents/skills/kluzo-ext-builder/SKILL.md`) | `phase-5-ext-builder-skill` | ⏳ Pendente |

---

## Regras Permanentes para Qualquer Agente / Nova Conversa

1. **Ler antes de mexer:** sempre consulte [`docs/ARCHITECTURE.md`](ARCHITECTURE.md) e este `docs/ROADMAP.md` antes de planejar ou editar código.
2. **Uma fase por vez:** trabalhe sempre em uma branch/PR dedicada a partir da `main` atualizada (ex.: `phase-1-core-bridges`). Dentro do PR da própria fase, marque `[x]` nos itens concluídos abaixo e atualize a tabela de status acima.
3. **Invariante 100% offline:** nunca reintroduza `android.permission.INTERNET`, `android.permission.ACCESS_LOCAL_NETWORK` ou `android.permission.ACCESS_NETWORK_STATE`. Todo PR precisa passar nos testes unitários, compilar os APKs e passar no gate `aapt2 dump permissions`.
4. **Diff mínimo no upstream:** mantenha `namespace = "de.mm20.launcher2"` e os módulos Gradle do `MM2-0/Kvaesitso` intactos (sincronização futura em tags estáveis via `git merge`, sem reescrever histórico). Isole o código novo em `:services:shizuku`, `:services:termux`, `:core:extensions` e `:services:extensions`.
5. **Transparência *vibecoded*:** preserve o aviso bilíngue **PT-BR + EN** bem visível no topo de [`readme.md`](../readme.md), [`README.pt-BR.md`](../README.pt-BR.md) e nas notas de toda GitHub Release.
6. **Codinomes poéticos:** grandes Releases no GitHub podem usar um codinome livre inspirado na principal novidade (somente no título da Release e na documentação, ex.: `<Codinome> — v1.42.2-kluzo.N`), mantendo `versionName` técnico (`1.42.2-kluzo.N`) e tags Git limpos para o Obtainium e upgrades do Android.
7. **Nota prática para VMs/CI com rate limit no Maven Central:** se `repo.maven.apache.org` retornar HTTP 429 em ambientes compartilhados, use um init-script temporário *fora* do repositório redirecionando o Maven Central para `https://maven-central.storage-download.googleapis.com/maven2/` — **sem** alterar `settings.gradle.kts`.

---

## Checklist Detalhado por Fase

### Fase 0 — Bootstrap do Fork (`phase-0-bootstrap`, [PR #1](https://github.com/rafolserver/Kluzo/pull/1))
- [x] Salvar especificação consolidada em `docs/ARCHITECTURE.md` (todas as decisões pós-`/grill-me` + codinomes poéticos).
- [x] Atualizar `readme.md` (EN) e criar `README.pt-BR.md` (PT-BR) com banner bilíngue *100% vibecoded* no topo.
- [x] Configurar `applicationId` próprio (`com.rafol.kluzo` / `com.rafol.kluzo.debug`), nomes `Kluzo` / `Kluzo Debug` / `Kluzo Nightly`, shortcuts (`shortcuts.xml`) e `CrashReporter.getChannel()`.
- [x] Configurar filtro ABI (`arm64-v8a` no release; `arm64-v8a` + `x86_64` no debug), assinatura configuration-cache-safe via secrets/local `keystore.properties` (com fallback `debug`) e `.gitignore`.
- [x] Remover `INTERNET`, `ACCESS_LOCAL_NETWORK` e `ACCESS_NETWORK_STATE` com `tools:node="remove"`, definir `android:usesCleartextTraffic="false"` e remover App Link `autoVerify="true"` de `kvaesitso.mm20.de`.
- [x] Desativar e ocultar provedores online nos defaults, workers e UI (Wikipedia, Websites, Locations OSM, moedas / `ExchangeRateWorker`, Nextcloud/OwnCloud e clima HTTP), preservando recursos locais/IPC (Breezy Weather e plugins locais).
- [x] Substituir os 3 workflows do upstream por `.github/workflows/ci.yml` e `.github/workflows/release.yml` (JDK 21, SDK `android-37.2`, gate `aapt2`, `SHA256SUMS.txt`, input `codename`, Obtainium, aviso bilíngue e rascunho automático quando faltam secrets da keystore).
- [x] Validar testes unitários (`SearchFiltersTest` + suites existentes), build Debug/Release, merged manifest e `aapt2 dump permissions` / `badging`.
- [ ] **Ação do dono (quando quiser releases oficiais no Obtainium):** cadastrar os 4 secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS` e `SIGNING_KEY_PASSWORD` em `Settings → Secrets and variables → Actions`.

### Fase 1 — Busca Rápida + Shizuku + Termux (`phase-1-core-bridges`, [PR #2](https://github.com/rafolserver/Kluzo/pull/2))
- [x] Aplicar fix de latência na busca de apps (`services/search/.../SearchService.kt`): cache em memória (`StateFlow`) de custom labels/tags, emissão imediata de `appRepository.search(query, false)` sem travar no Room, e pré-normalização de `label`, `aliases` e `keywords` no `AppRepository`.
- [x] Criar módulo `:services:shizuku` e registrar em `settings.gradle.kts`:
  - Dependências apenas `dev.rikka.shizuku:api` e `dev.rikka.shizuku:provider`.
  - Permissão `moe.shizuku.manager.permission.API_V23` (sem servidor embutido, sem `AccessibilityService`, sem receiver exportado).
  - Superfície tipada (sem shell aberto): `startHiddenActivity(component, extras)`, `setPackageSuspended(packageName, suspended)` e `forceStopPackage(packageName)` com validação estrita e allowlist.
- [x] Criar módulo `:services:termux` e registrar em `settings.gradle.kts`:
  - Permissão `com.termux.permission.RUN_COMMAND` e `<queries>` explícita para `com.termux`.
  - Execução exclusiva de scripts nomeados em `/data/data/com.termux/files/home/.kluzo-scripts/<scriptName>` (regex `^[a-zA-Z0-9._-]+\.(sh|py)$`, sem `/`, sem `..`, argumentos em `EXTRA_ARGUMENTS`).
  - Retorno seguro via `PendingIntent.getBroadcast(..., FLAG_MUTABLE | FLAG_UPDATE_CURRENT)` explícito para `BroadcastReceiver` não exportado (`android:exported="false"`) + token aleatório *one-shot* (`executionToken`) + timeout + truncamento de `64 KB` em `stdout`/`stderr`.
- [x] Adicionar testes unitários (validação de nome de script, token one-shot/expiração, regex de `packageName`, busca sem bloqueio) e validar build + gate `aapt2` zero permissões de rede.

### Fase 2 — Núcleo `:core:extensions` e Segurança (`phase-2-extensions-core`, [PR #3](https://github.com/rafolserver/Kluzo/pull/3))
- [x] Criar módulo `:core:extensions` e registrar em `settings.gradle.kts`.
- [x] Parser seguro de `.kpack` (proteção contra Zip Slip, limite total `<= 5 MB`, allowlist de arquivos e sanitização de `assets/*.svg` `<= 64 KB` sem `<script>` ou entidades externas).
- [x] Validador estrito de `manifest.json` (`schemaVersion: 1`, `engineApiVersion: 1`, `reason` obrigatório em toda capability) + cálculo e verificação determinística de `SHA-256` na instalação e antes de carregar `main.js`.
- [x] Sandbox QuickJS com `io.github.dokar3:quickjs-kt-android:1.1.5`:
  - Um contexto isolado por `extensionId` reciclado após ociosidade.
  - Zero globals de rede/FS/reflexão JVM.
  - Timeout `250 ms` (interrupt handler) e limite de heap `8 MB`.
  - Helpers padrão sem capability extra: `ctx.now()`, `ctx.localDate()`, `ctx.timezoneOffsetMin`, `ctx.settings` e `ctx.ui.toast(message)`.
- [x] `CapabilityGate` *fail-closed* cobrindo todas as 10 capabilities (`storage:self`, `notifications:local`, `contacts:read`, `calendar:read`, `intent:open`, `termux:run`, `shizuku:activity`, `shizuku:package_control`, `app_provider:read`, `app_provider:action` com verificação obrigatória `SIGNATURE_MATCH`).
- [x] Importador via SAF para `context.filesDir/extensions/<id>/` (sem ler de `/sdcard` em runtime), **Tela de Auditoria e Confirmação** (nome, id, versão, SHA-256, capabilities + `reason`, diff em atualizações e aviso offline) e gerenciador de extensões (ativar/desativar/reaprovar/remover).
- [x] Testes unitários completos para parser, sanitizador SVG, `SHA-256`, timeout/heap do QuickJS e `CapabilityGate` fail-closed + validação `aapt2`.

### Fase 3 — UI Compose Declarativa + Comandos + `settingsSchema` (`phase-3-dsl-and-commands`, [PR #4](https://github.com/rafolserver/Kluzo/pull/4))
- [x] Renderizador Compose v1 (`engineApiVersion: 1`) cobrindo todos os 24 nós:
  - Layout: `column`, `row`, `box`, `grid`, `scroll_row`, `spacer`, `divider`.
  - Exibição: `text`, `icon`, `badge`, `chip`, `progress_bar`, `progress_ring`, `sparkline`, `heatmap`.
  - Desenho livre: `canvas` vetorial (`rect`, `round_rect`, `circle`, `arc`, `line`, `path` SVG, `text`, com suporte explícito a `clip` SVG).
  - Interação: `button` e `tonal_button` (com `weight`), `icon_button`, `checkbox`, `switch`, `slider`, `text_input`, `clickable`.
  - Animações leves (`transition` → `animateFloatAsState`), tokens semânticos Material You e validação de árvore (profundidade máxima 12, máximo 250 nós).
- [x] Encaixar `DynamicExtensionWidget` com diff mínimo em `Widget.kt`, `WidgetsService.kt` e `WidgetItem.kt`.
- [x] Criar módulo `:services:extensions` (registro, `ExtensionCommandRepository`, agendador local de lembretes, importador SAF) e encaixar `ExtensionCommandRepository` em `SearchService.kt` (proteção contra ReDoS, limite de entrada `512` chars).
- [x] Gerador nativo de tela Compose para `settingsSchema` (`string`, `integer`, `number`, `boolean`, `enum`, `time`, `string_list` e **`contact_alias_map`** com picker nativo de contatos e escolha do número exato).
- [x] Testes unitários do validador da árvore UI, matcher de comandos e `settingsSchema` + validação `aapt2`.

### Fase 3.5 — Sintaxe Natural Nativa de Alarme e Temporizador (`phase-3-5-natural-alarm-syntax`, [PR #5](https://github.com/rafolserver/Kluzo/pull/5))
- [x] Criar `NaturalTimeParser.kt` (Kotlin puro, offline) reconhecendo horários brasileiros e naturais com ou sem etiqueta (ex.: `desligar a máquina 18h30`, `desligar a máquina às 18h`, `18h30 desligar a máquina`, `reunião 6:30 pm`, `18h30`, `às 18h`, `18hs`, `macarrão 15 min`, preservando `2h`/`2 horas` como temporizador).
- [x] Enviar `AlarmClock.EXTRA_MESSAGE` em `SetAlarmAction` e `TimerAction`, exibir o horário formatado (`HH:mm`) no chip do alarme e exigir duração positiva (`1..86400s`) no temporizador.
- [x] Adicionar testes unitários em `data/search-actions` (`NaturalTimeParserTest`), incluir `:data:search-actions:testDebugUnitTest` no `.github/workflows/ci.yml` e validar builds + gate `aapt2` zero permissões de rede.

### Fase 3.6 — Pasta do Kluzo ("Nada se perde") (`phase-3-6-kluzo-folder-sync`)
- [x] Estender `BackupManager` (mutex de concorrência, helpers `backupToFile` / `restoreFromFile` / `readBackupMetaFromFile` e proteção Zip Slip) e expor `LauncherSettingsObserver` + fluxos de alteração/exportação verificada em `:core:extensions`.
- [x] Implementar `ExtensionBackupComponent` (`Backupable` gravando `kluzo_extensions.zip` com pacotes `.kpack` verificados por `SHA-256`, `enabled`, `state.json` e `settings.json`, com rejeição *fail-closed* de pacotes adulterados).
- [x] Implementar `KluzoFolderSyncManager` + `SafKluzoFolderStorage` + `KluzoWallpaperBridge` + `KluzoFolderSyncWorker` (100% offline, rotação `kluzo-backup.prev.kvaesitso`, espelho `extensions/<id>.kpack`, `kluzo-meta.json`, captura/restauração/seleção de papel de parede, debounce automático e flush em `onStop()`).
- [x] Diálogo **Pasta do Kluzo** no primeiro acesso do launcher (`KluzoFolderOnboardingDialog`) para restaurar ou conectar pasta logo ao abrir, além da nova seção **Pasta do Kluzo (Nada se perde)** em **Configurações → Backup**.
- [x] Testes unitários completos (`ExtensionBackupAndFolderSyncTest`) + validação `aapt2` zero permissões de rede.

### Fase 4 — Extensões de Referência (`phase-4-reference-kpacks`)
- [ ] Empacotar e testar ponta a ponta `com.rafol.kluzo.agua.kpack` (usando `ctx.localDate()`, `canvas` de gota com `clip`, `sparkline` 7 dias, `ctx.ui.toast()`, lembretes locais e comando `agua <ml>`).
- [ ] Empacotar e testar ponta a ponta `com.rafol.kluzo.whatsapp_quick.kpack` (`@apelido: mensagem`, `contact_alias_map`, fallback fuzzy via `contacts:read` e `intent:open` restrito a `com.whatsapp` / `com.whatsapp.w4b`).
- [ ] Publicar os `.kpack` de exemplo (com instruções e resumo de auditoria de capabilities).

### Fase 5 — Skill do Fork (`phase-5-ext-builder-skill`)
- [ ] Instalar `.agents/skills/kluzo-ext-builder/SKILL.md` usando a Seção 9 de [`docs/ARCHITECTURE.md`](ARCHITECTURE.md).
- [ ] Conferir que a lista de nós, helpers (`ctx.localDate()`, `ctx.ui.toast()`, `onTermuxResult`) e capabilities bate 100% com o código implementado.
