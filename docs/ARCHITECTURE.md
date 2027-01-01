# Arquitetura e Especificação Técnica — **Kluzo**

> [!WARNING]
> **PT-BR:** Este repositório (**Kluzo**) é um fork pessoal do [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso), **100% vibecoded com IA** por alguém que não sabe programar nem revisa código manualmente. Ele só é público porque o GitHub não permite forks privados de repositórios públicos. Sem garantias, sem suporte oficial — use por sua conta e risco.
>
> **EN:** This repository (**Kluzo**) is a personal fork of [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso), **100% vibecoded with AI** by someone who does not read or write code. It is only public because GitHub does not allow private forks of public repositories. No warranties, no official support — use at your own risk.

> **Propósito deste documento:** especificação única, autoritativa e já alinhada (após entrevista `/grill-me`) para evoluir o **Kluzo** (do Esperanto: *eclusa/comporta*), um fork pessoal, enxuto, **100% offline** e extensível do [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso).

---

## 0. Decisões Consolidadas (Pós-`/grill-me`)

| Tema | Decisão fechada |
| :--- | :--- |
| **Base upstream e sincronização** | Baseado em `main` do fork (`b808b02` = `MM2-0/Kvaesitso` `v1.42.2` + 333 commits apenas de traduções; zero diff de código frente à tag `v1.42.2`). Sincronizações futuras em tags estáveis do upstream via `git merge` (sem reescrever histórico). `namespace` Kotlin (`de.mm20.launcher2`) e módulos Gradle do upstream permanecem intactos para minimizar conflitos. |
| **Identidade e branding** | Release: `applicationId = "com.rafol.kluzo"` (sem sufixo `.release`, nome `Kluzo`). Debug: `applicationId = "com.rafol.kluzo.debug"` (nome `Kluzo Debug`). Ícone do Kvaesitso mantido provisoriamente. |
| **Keystore e `SIGNATURE_MATCH`** | Keystore pessoal única compartilhada entre o Kluzo e outros apps do próprio usuário (garantindo `PackageManager.SIGNATURE_MATCH` para `app_provider:*`). No GitHub Actions via secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS` e `SIGNING_KEY_PASSWORD` (ou `keystore.properties` local, no `.gitignore`). Sem os secrets, builds locais/CI caem para assinatura `debug`, e `release.yml` **nunca** publica APK debug-signed como Release não-draft/*Latest* (protegendo o Obtainium). |
| **Formato de extensão** | `.kpack` (ZIP contendo `manifest.json`, `main.js` e `assets/*.svg` opcionais sanitizados). |
| **Estratégia 100% offline** | Manter os módulos Gradle do upstream (diff mínimo para `git merge`). Remover `INTERNET`, `ACCESS_LOCAL_NETWORK` e `ACCESS_NETWORK_STATE` via `tools:node="remove"` em `app/app/src/main/AndroidManifest.xml`, definir `android:usesCleartextTraffic="false"`, desativar/ocultar provedores online nos defaults e na UI (Wikipedia, Websites, Locations OSM, conversão de moedas / `ExchangeRateWorker`, Nextcloud/OwnCloud/WebDAV e clima HTTP). Preservar recursos locais e IPC (ações que abrem busca no navegador, Breezy Weather e plugins locais do Kvaesitso). Gate automatizado `aapt2 dump permissions` no CI e no Release. |
| **Runtime QuickJS e ABI** | `io.github.dokar3:quickjs-kt-android` (`1.1.5`): API Kotlin/Coroutines nativa, ES Modules, `kotlinx.serialization`, interrupção/timeout (`250 ms`), limite de heap (`8 MB`) e compilado com alinhamento de página de 16 KB (`-Wl,-z,max-page-size=16384`, compatível com Android 15/16). Filtro ABI `arm64-v8a` no release (~1,2 MB de overhead); `arm64-v8a` + `x86_64` no debug/emulador. |
| **DSL Compose v1 (`engineApiVersion: 1`)** | Catálogo completo dos 24 nós v1 + 10 capabilities, com ajustes de ergonomia: `ctx.localDate()` / `ctx.timezoneOffsetMin` (evita virada de dia UTC às 21h em UTC-3), `ctx.ui.toast(message)` sem capability extra, suporte explícito a `clip` SVG em comandos de `canvas` e propriedade `weight` em `button` / `tonal_button`. |
| **Retorno Termux (`~/.kluzo-scripts/`)** | `PendingIntent.getBroadcast(..., FLAG_MUTABLE \| FLAG_UPDATE_CURRENT)` explícito apontando para `BroadcastReceiver` não exportado (`android:exported="false"`) + token aleatório *one-shot* por execução (`executionToken`) + timeout + teto de `64 KB` para `stdout`/`stderr`, entregando o resultado via `onTermuxResult(requestId, result, state, ctx)` no QuickJS (zero arquivos em armazenamento compartilhado). |
| **CI, Releases e Obtainium** | Workflows antigos do upstream removidos e substituídos por `.github/workflows/ci.yml` e `.github/workflows/release.yml` (JDK 21, gate `aapt2`). Versionamento técnico `1.42.2-kluzo.1` (tags `v1.42.2-kluzo.1`, `versionCode` `YYYYMMDDNN`), assets `Kluzo-<tag>-arm64-v8a.apk` + `SHA256SUMS.txt` compatíveis com Obtainium. |
| **Codinomes poéticos de Release** | Marcos grandes recebem um **codinome livre inspirado na novidade principal** (sem ordem alfabética fixa). O codinome aparece **somente no título das Releases no GitHub e na documentação** (ex.: `<Codinome> — v1.42.2-kluzo.N`), mantendo `versionName` técnico e tags Git limpos para o Obtainium e upgrades do Android. |
| **Transparência *vibecoded*** | Aviso bilíngue PT-BR + EN obrigatório no topo do `readme.md`, arquivo dedicado `README.pt-BR.md` e aviso bilíngue inserido automaticamente no topo de toda GitHub Release. |
| **Fluxo de entrega** | Uma fase por vez em branches/PRs separados (`phase-0-bootstrap`, `phase-1-...`, etc.), validando build, testes unitários e merged manifest antes de avançar. |

---

## 1. Manifesto e Princípios Inegociáveis do Fork

1. **Upstream limpo e diff mínimo:**
   - Basear diretamente no `MM2-0/Kvaesitso` (evitar forks monolíticos).
   - Manter `namespace = "de.mm20.launcher2"` e os módulos Gradle existentes do upstream intactos, sincronizando tags estáveis futuras via `git merge`.
   - Concentrar código próprio em módulos dedicados para facilitar merges com o upstream:
     - `:core:extensions` — motor QuickJS (`quickjs-kt-android`), parser/validador de `.kpack`, `CapabilityGate`, verificação SHA-256, `settingsSchema` e storage isolado.
     - `:services:extensions` — registro de extensões instaladas, `ExtensionCommandRepository`, agendador local de lembretes e importador SAF.
     - `:services:shizuku` — **cliente puro** do Shizuku/Sui (sem servidor embutido).
     - `:services:termux` — ponte nomeada via `com.termux.permission.RUN_COMMAND` com retorno seguro via `BroadcastReceiver` não exportado.

2. **100% Offline por garantia do kernel do Android:**
   - Remover `<uses-permission android:name="android.permission.INTERNET" />`, `ACCESS_LOCAL_NETWORK` e `ACCESS_NETWORK_STATE` do `AndroidManifest.xml` final usando `tools:node="remove"`, e manter `android:usesCleartextTraffic="false"`, garantindo que nenhuma biblioteca transitiva consiga abrir sockets de rede dentro do launcher.
   - Desativar e ocultar provedores de busca/serviços online do upstream (Wikipedia, Websites, Locations OSM, conversão de moedas / `ExchangeRateWorker`, Nextcloud/OwnCloud/WebDAV, clima HTTP). Preservar recursos locais/IPC (ações que abrem busca no navegador, Breezy Weather e plugins locais do Kvaesitso).
   - Gate obrigatório no CI/Release: `aapt2 dump permissions` falha o build caso qualquer permissão de rede apareça no APK.
   - Se no futuro **algum** fluxo específico precisar acessar a internet, a rede fica **fora** do launcher (em um script nomeado no Termux ou em um app separado do próprio usuário).

3. **Extensibilidade sem recompilar o APK (`.kpack`):**
   - Novos widgets na tela inicial e novas sintaxes de comandos na barra de busca são instalados como pacotes locais `.kpack` — um arquivo ZIP com `manifest.json` + `main.js` + ícones SVG opcionais.
   - Criar um widget novo (ex.: controle de água) ou uma sintaxe nova (ex.: `@apelido: mensagem` no WhatsApp) **nunca** exige novo build Gradle nem nova release no GitHub Actions.

4. **Segurança orientada a capacidades (*Capability-Based Security*) e autoria exclusiva:**
   - **Somente extensões importadas explicitamente pelo dono existem no sistema.** Não há loja pública, feed remoto nem descoberta automática de extensões de terceiros.
   - **Armazenamento privado obrigatório:** ao instalar um `.kpack`, o launcher valida o manifesto e copia o conteúdo para `context.filesDir/extensions/<id>/` (inacessível a outros apps). O launcher **nunca** carrega ou executa extensões ou scripts diretamente de `/sdcard` compartilhado.
   - **Integridade por SHA-256:** o hash SHA-256 de todos os arquivos da extensão é calculado na instalação e armazenado em banco privado. Antes de carregar `main.js`, o motor confere o hash; qualquer alteração de byte bloqueia a execução e exige reaprovação explícita.
   - **Consentimento explícito e granular antes de instalar:** todo `manifest.json` declara cada capability utilizada e o campo obrigatório `reason` explicando em linguagem humana o motivo. Uma tela de auditoria exibe nome, ID, versão, SHA-256 e lista completa de capabilities + motivos antes do usuário confirmar a instalação (e novamente em qualquer atualização que mude o hash ou peça capability nova).
   - **Fail-closed em runtime:** qualquer tentativa da extensão de invocar uma bridge não aprovada no manifesto daquele `id` lança `SecurityException` e é bloqueada imediatamente.

5. **Shizuku somente como cliente puro:**
   - Depender exclusivamente de `dev.rikka.shizuku:api` e `dev.rikka.shizuku:provider`, conectando ao app oficial do Shizuku standalone (ou Sui).
   - **Proibido no fork:**
     - embutir servidor/gerenciador ou pareamento sem fio do Shizuku;
     - registrar `AccessibilityService` para ler código de pareamento;
     - exportar `Activity`, `Service` ou `BroadcastReceiver` privilegiado sem permissão `signature`/`privileged`;
     - executar comandos privilegiados automaticamente no `Application.onCreate()` ou em `BOOT_COMPLETED`.

---

## 2. Arquitetura dos Novos Módulos e Pontos de Encaixe no Kvaesitso

```mermaid
flowchart TD
    UI["Kvaesitso UI (Compose)"]
    WI["WidgetItem + LauncherCard"]
    SS["SearchService (busca instantânea)"]
    DEW["DynamicExtensionWidget"]
    ECR["ExtensionCommandRepository"]
    ENG["ExtensionEngine (QuickJS Sandbox)"]
    GATE["CapabilityGate (fail-closed + SHA-256)"]
    REN["Compose Declarative Renderer + Canvas"]

    UI --> WI
    UI --> SS
    WI --> DEW
    SS --> ECR
    DEW --> REN
    DEW --> ENG
    ECR --> ENG
    ENG --> GATE

    GATE --> B_ST["Bridge: Storage Privado (por id)"]
    GATE --> B_NT["Bridge: Notificações e Alarmes Locais"]
    GATE --> B_CT["Bridge: Contatos / Calendário (read-only)"]
    GATE --> B_IN["Bridge: Intents (allowlist packages/schemes)"]
    GATE --> B_TX["Bridge: Termux RUN_COMMAND (scripts nomeados)"]
    GATE --> B_SZ["Bridge: Shizuku Client (allowlist components/pkgs)"]
    GATE --> B_AP["Bridge: App Provider (SIGNATURE_MATCH)"]
```

### Mapa exato de encaixe no upstream `MM2-0/Kvaesitso`

> Manter os diffs nos arquivos abaixo os menores possíveis, delegando toda a lógica para `:core:extensions`, `:services:extensions`, `:services:shizuku` e `:services:termux`.

| Arquivo do upstream | Modificação mínima necessária |
| :--- | :--- |
| `app/app/src/main/AndroidManifest.xml` | Já na Fase 0: remover `INTERNET`, `ACCESS_LOCAL_NETWORK` e `ACCESS_NETWORK_STATE` com `tools:node="remove"`, `android:usesCleartextTraffic="false"`. Nas fases seguintes: declarar `moe.shizuku.manager.permission.API_V23`, `com.termux.permission.RUN_COMMAND` e `<queries>` explícitas (ex.: `com.termux`, `com.whatsapp`). |
| `data/widgets/.../Widget.kt` | Adicionar `data class DynamicExtensionWidget(override val id: UUID, override val stackId: UUID? = null, val config: DynamicExtensionWidgetConfig)` e incluí-la em `fromDatabaseEntity`, `withStackId`, `height` e `withHeight`. |
| `services/widgets/.../WidgetsService.kt` | Em `getAvailableBuiltInWidgets()`, combinar a lista fixa de widgets nativos com as extensões instaladas/aprovadas que declaram o bloco `widget` no `manifest.json`, para aparecerem imediatamente em **Adicionar widget**. |
| `app/ui/.../widgets/WidgetItem.kt` | Adicionar o ramo `is DynamicExtensionWidget -> ExtensionWidgetHost(widget)` dentro do `LauncherCard` nativo (herdando cantos, opacidade, blur/glass e tema Material You). Adicionar `widget is DynamicExtensionWidget` em `hasOptions` quando a extensão possuir `settingsSchema`. |
| `services/search/.../SearchService.kt` | (1) Já na Fase 0: travar `allowNetwork = false` e curto-circuitar `articleRepository` e `websiteRepository`. (2) Fase 1: fix de latência na busca de apps (Seção 6.1). (3) Fase 3: injetar `ExtensionCommandRepository` para avaliar `commands[]` das extensões aprovadas. |
| `settings.gradle.kts` | Nas Fases 1–2: incluir `:services:shizuku`, `:services:termux`, `:core:extensions`, `:services:extensions`. |

---

## 3. Motor de Widgets — Opção B: Jetpack Compose Declarativo + QuickJS Sandboxed

### Por que Opção B

- **Performance nativa 120Hz e RAM mínima:** sem instanciar múltiplos processos/WebViews (economia de dezenas de MB por widget e zero *flicker* ao acordar o launcher).
- **Coesão visual absoluta:** todos os widgets são desenhados com componentes Material 3 e tokens do próprio tema do Kvaesitso dentro do `LauncherCard` nativo.
- **Imaginação sem limites:** além dos componentes estruturais e de dados, o primitivo **`canvas` vetorial** (com comandos de desenho, `clip` e `path` SVG) permite criar gráficos customizados, gotas/medidores líquidos, relógios analógicos, indicadores circulares e layouts livres sem recompilar o APK.

### Sandbox QuickJS e Limites de Execução

- Runtime escolhido: **`io.github.dokar3:quickjs-kt-android` (`1.1.5`)** — 100% offline, API Kotlin/Coroutines nativa, ES Modules, `kotlinx.serialization`, e já compilado com alinhamento de página 16 KB (`-Wl,-z,max-page-size=16384`) para Android 15/16.
- Empacotamento ABI: `arm64-v8a` no release (~1,2 MB de overhead); `arm64-v8a` e `x86_64` no debug/emulador.
- Isolamento estrito:
  - **Um contexto QuickJS por `extensionId`**, reciclado após ociosidade.
  - **Zero** globals de rede (`fetch`, `XMLHttpRequest`, `WebSocket`), filesystem arbitrário, `eval` remoto ou reflexão JVM.
  - **Timeout de execução:** `250 ms` por chamada de `render`, `onEvent`, `onQuery`, `onCommandAction` ou `onTermuxResult`. Excedeu o limite → interrompe via interrupt handler e exibe fallback seguro de erro no card.
  - **Limite de memória heap:** `8 MB` por extensão (configurável até `16 MB` se estritamente necessário).
  - **Validação da árvore de UI:** profundidade máxima (`12`), contagem máxima de nós (`250`) e validação de tipos antes de renderizar em Compose.

### Contexto Padrão (`ctx`) e Ergonomia v1

Além das bridges condicionadas por capability (`ctx.storage`, `ctx.notifications`, `ctx.contacts`, `ctx.calendar`, `ctx.intent`, `ctx.termux`, `ctx.shizuku`, `ctx.appProvider`), toda extensão recebe sem capability extra:
- `ctx.now()` — timestamp ISO-8601 UTC atual (compatibilidade).
- `ctx.localDate()` — data local no fuso do dispositivo no formato `YYYY-MM-DD` (evita bug de virada de dia em UTC-3 às 21h!).
- `ctx.timezoneOffsetMin` — deslocamento atual do fuso local em minutos (ex.: `-180` para BRT).
- `ctx.settings` — valores atuais definidos pelo `settingsSchema`.
- `ctx.ui.toast(message)` — exibe feedback leve via `Toast` curto no Android (sem capability extra, com rate-limit/sanitização de tamanho).

### Catálogo de Componentes UI v1 (`engineApiVersion: 1`)

#### 1. Layout
- `column` — props: `spacing`, `padding`, `horizontalAlignment` (`start` | `center` | `end`), `weight`, `children[]`
- `row` — props: `spacing`, `padding`, `verticalAlignment` (`top` | `center` | `bottom`), `horizontalArrangement` (`start` | `center` | `end` | `spaceBetween` | `spaceEvenly`), `weight`, `children[]`
- `box` — props: `padding`, `contentAlignment`, `width`, `height`, `background`, `cornerRadius`, `children[]`
- `grid` — props: `columns`, `spacing`, `children[]`
- `scroll_row` — props: `spacing`, `children[]` (rolagem horizontal nativa)
- `spacer` — props: `width`, `height`, `weight`
- `divider` — props: `thickness`, `color`

#### 2. Exibição de Dados
- `text` — props: `value`, `style` (`titleLarge` | `titleMedium` | `titleSmall` | `bodyMedium` | `bodySmall` | `labelSmall` | `mono`), `color`, `maxLines`, `align`, `weight`
- `icon` — props: `name` (ícone Material local embutido ou `asset:<arquivo.svg>` validado dentro do `.kpack`), `size`, `tint`
- `badge` — props: `label`, `containerColor`, `contentColor`
- `chip` — props: `label`, `selected`, `icon`, `onClick`
- `progress_bar` — props: `value` (`0.0..1.0`), `color`, `trackColor`, `height`, `cornerRadius`
- `progress_ring` — props: `value` (`0.0..1.0`), `size`, `strokeWidth`, `color`, `trackColor`, `label`
- `sparkline` — props: `values[]`, `color`, `fillAlpha`, `height`, `showDots`
- `heatmap` — props: `values[]` (`0.0..1.0`), `columns`, `cellSize`, `gap`, `color`

#### 3. Desenho Livre (`canvas`)
- `canvas` — props: `width`, `height`, `viewBox` (ex.: `"0 0 100 100"`), `commands[]`.
- Comandos suportados em `commands[]` (todos aceitam `clip?: "<SVG path d>"` opcional):
  - `rect`: `{ op: "rect", x, y, w, h, fill?, stroke?, strokeWidth?, clip? }`
  - `round_rect`: `{ op: "round_rect", x, y, w, h, rx, ry?, fill?, stroke?, strokeWidth?, clip? }`
  - `circle`: `{ op: "circle", cx, cy, r, fill?, stroke?, strokeWidth?, clip? }`
  - `arc`: `{ op: "arc", x, y, w, h, startAngle, sweepAngle, stroke, strokeWidth, cap?, clip? }`
  - `line`: `{ op: "line", x1, y1, x2, y2, stroke, strokeWidth, cap?, clip? }`
  - `path`: `{ op: "path", d: "M... C... Z", fill?, stroke?, strokeWidth?, clip? }` (suporte a SVG path data padrão, permitindo formas orgânicas como gota d'água, ondas, gráficos radiais e ícones personalizados)
  - `text`: `{ op: "text", x, y, value, size, color, align?, clip? }`
- Cores dentro do `canvas` aceitam tokens semânticos do tema (ex.: `"primary"`, `"primaryContainer"`, `"onSurfaceVariant"`) e opacidade opcional (`alpha: 0.25`).

#### 4. Interação
- `button` — props: `label`, `icon?`, `enabled?`, `weight?`, `onClick`
- `tonal_button` — props: `label`, `icon?`, `enabled?`, `weight?`, `onClick`
- `icon_button` — props: `icon`, `contentDescription`, `enabled?`, `onClick`
- `checkbox` — props: `checked`, `label?`, `onToggle`
- `switch` — props: `checked`, `label?`, `onToggle`
- `slider` — props: `value`, `min`, `max`, `steps?`, `onChange`
- `text_input` — props: `value`, `placeholder`, `imeAction?`, `onSubmit`
- `clickable` — wrapper genérico: `{ type: "clickable", onClick, onLongClick?, child }`

#### 5. Animações Declarativas Leves
- Qualquer nó numérico (`progress_bar.value`, `progress_ring.value`, `canvas` com `animate: true`) aceita `transition: { durationMs: 250, easing: "standard" }`, mapeado para `animateFloatAsState` no Compose.

#### 6. Tokens Semânticos de Cor (Material You / Tema Kvaesitso)
Usar sempre nomes semânticos em vez de cores hex fixas (hex só como fallback opcional quando realmente necessário, ex.: categorias semânticas):
`primary`, `onPrimary`, `primaryContainer`, `onPrimaryContainer`, `secondary`, `onSecondary`, `secondaryContainer`, `tertiary`, `surface`, `surfaceVariant`, `onSurface`, `onSurfaceVariant`, `outline`, `outlineVariant`, `error`, `onError`.

### Contrato de Evolução do Motor (*Self-Evolving Engine*)

- Todo `manifest.json` declara `"engineApiVersion": 1`.
- O launcher recusa (ou avisa antes de instalar) extensões que exijam `engineApiVersion` maior que a suportada pelo APK instalado.
- Quando o usuário pedir um widget ou comando que precise de um primitivo novo (ex.: `radial_picker` ou nova capability como `sensors:step_counter`), a Skill `kluzo-ext-builder` deve:
  1. Dizer claramente qual nó ou capability falta no `engineApiVersion` atual;
  2. Especificar a alteração mínima em `:core:extensions` / renderizador Compose (incrementando `engineApiVersion`);
  3. Gerar o `.kpack` pronto para a nova versão (e, se possível, oferecer fallback compatível com a versão atual).

---

## 4. Sistema de Comandos de Busca + Apelidos Customizáveis Vinculados a Contatos

### Funcionamento dos Triggers (`commands[]`)

Cada extensão pode registrar zero, um ou vários comandos no `manifest.json`:

```json
"commands": [
  {
    "id": "whatsapp_send",
    "prefix": "@",
    "pattern": "^@([^:\\s][^:]{0,40}):\\s*(.+)$",
    "description": "Abrir conversa do WhatsApp com mensagem já digitada"
  }
]
```

- **Segurança contra ReDoS:** regex avaliadas com timeout estrito (ou motor linear estilo RE2) e tamanho máximo de entrada (`512` chars).
- **Ciclo de execução:** ao digitar na barra de busca do Kvaesitso, se `prefix` (ou `pattern`) casar, `ExtensionCommandRepository` chama:
  ```js
  onQuery(query, match, state, ctx) // -> array de cards de resultado
  ```
  Cada resultado retorna:
  ```json
  [
    {
      "id": "res-1",
      "title": "WhatsApp → Ana Silva",
      "subtitle": "lembra de trazer a chave (+55 11 99999-0000)",
      "icon": "asset:whatsapp.svg",
      "action": { "event": "open_chat", "payload": { "phone": "5511999990000", "text": "lembra de trazer a chave" } }
    }
  ]
  ```
- Ao pressionar **Enter** ou tocar no card, o motor chama `onCommandAction(event, payload, state, ctx)`.

### `settingsSchema` Nativo + Tipo Especial `contact_alias_map`

Para permitir abreviações curtas e inequívocas (ex.: `m` → Mãe, `j` → João, `tr` → Trabalho) **sem mexer em código JS**, o motor oferece uma tela de configuração automática gerada a partir de `settingsSchema` no `manifest.json`.

Tipos suportados no `settingsSchema`:
- `string`, `integer`, `number`, `boolean`, `enum`, `time` (`HH:mm`), `string_list`, e **`contact_alias_map`**.

Comportamento do tipo `contact_alias_map`:
- Renderizado nativamente em Compose dentro das configurações da extensão.
- O usuário toca em **+ Adicionar apelido**, escolhe o contato real via picker nativo do Android (com escolha do número exato caso o contato tenha mais de um telefone) e define o apelido curto (ex.: `m`, `ana`, `casa`).
- Salvo no storage privado da extensão como:
  ```json
  {
    "m": {
      "contactId": "412",
      "lookupKey": "0r412-...",
      "displayName": "Maria Silva (Mãe)",
      "phone": "5511988887777"
    }
  }
  ```
- **Resolução no comando `@apelido: mensagem`:**
  1. Primeiro verifica correspondência exata (case-insensitive) no `contact_alias_map` → resultado instantâneo no topo, zero ambiguidade.
  2. Se não houver apelido exato, verifica prefixo no mapa de apelidos e faz busca fuzzy nos contatos locais via `ctx.contacts.search(termo)` (exigindo capability `contacts:read`), retornando sugestões em tempo real.
  3. Ao pressionar Enter, dispara `ctx.intent.open` para `com.whatsapp` com a mensagem já preenchida no campo de texto (falta apenas 1 toque em Enviar — respeitando a política do próprio WhatsApp, sem Accessibility Service e sem gambiarra).

---

## 5. Especificação do Pacote `.kpack`, `manifest.json` e Capabilities

### Estrutura do arquivo `.kpack` (arquivo ZIP)

```text
minha-extensao.kpack
├── manifest.json       # Obrigatório: metadados, engineApiVersion, capabilities, widget, commands, settingsSchema
├── main.js             # Obrigatório: lógica sandboxed (QuickJS) exportando render/onEvent/onQuery/onCommandAction/onTermuxResult
└── assets/             # Opcional: apenas SVGs estáticos sanitizados (sem <script>, sem entidades externas, <= 64 KB cada)
    └── icon.svg
```

### Catálogo Completo de Capabilities (v1)

| Capability | Parâmetros obrigatórios na declaração | O que permite em runtime (fail-closed) |
| :--- | :--- | :--- |
| `storage:self` | `reason` | Ler/gravar JSON privado (chave-valor) em `filesDir/extensions/<id>/state.json` (limite padrão: 5 MB). Compartilhado entre widget e comandos da mesma extensão. |
| `notifications:local` | `reason` | Exibir notificações locais e agendar lembretes locais via `WorkManager`/`AlarmManager` (sem rede). |
| `contacts:read` | `reason` | Consultar contatos locais sob demanda (`search(query, limit)` e `getByLookupKey(key)`). Retorna somente `{ id, lookupKey, displayName, phones[] }`. |
| `calendar:read` | `reason` | Ler eventos locais do calendário em uma janela de tempo informada. |
| `intent:open` | `packages[]`, `schemes[]`, `reason` | Abrir `Intent` (`ACTION_VIEW` ou `ACTION_MAIN`) **exclusivamente** para os pacotes e esquemas URI listados. Bloqueia qualquer outro pacote/URI. |
| `termux:run` | `scripts[]`, `allowBackground?`, `reason` | Executar **apenas** os scripts nomeados em `~/.kluzo-scripts/<script>` via Termux `RUN_COMMAND` (com `args[]` sanitizados, sem shell livre). Resultado opcional retornado via `onTermuxResult(requestId, result, state, ctx)`. |
| `shizuku:activity` | `components[]`, `reason` | Iniciar Activities não exportadas (`exported="false"`) via cliente Shizuku (`IActivityTaskManager`), restrito exatamente aos `ComponentName` listados. |
| `shizuku:package_control` | `actions[]`, `packages[]`, `reason` | Executar ações tipadas (`suspend`, `unsuspend`, `force_stop`) via `ShizukuBinderWrapper` apenas nos pacotes declarados. |
| `app_provider:read` | `authorities[]`, `reason` | Consultar `ContentProvider` de outros apps **do próprio usuário**, exigindo obrigatoriamente `checkSignatures(launcherPkg, targetPkg) == SIGNATURE_MATCH`. |
| `app_provider:action` | `authorities[]`, `reason` | Invocar método `call()` em `ContentProvider` de outros apps do próprio usuário com verificação obrigatória `SIGNATURE_MATCH`. |

### Fluxo Obrigatório de Instalação e Atualização

1. Usuário seleciona o `.kpack` via **SAF (Storage Access Framework)** — o launcher nunca precisa de `MANAGE_EXTERNAL_STORAGE`.
2. Validador verifica estrutura do ZIP (bloqueio contra *Zip Slip*, limite de tamanho total `<= 5 MB`, apenas arquivos permitidos).
3. Parser valida `manifest.json` (schema estrito, `engineApiVersion <= versão suportada`, todas as capabilities possuem `reason` não vazio).
4. Calcula `SHA-256` determinístico de todos os arquivos ordenados por caminho.
5. Exibe a **Tela de Auditoria e Confirmação**:
   - Nome, `id`, versão, se é instalação nova ou atualização (com diff de capabilities);
   - Hash SHA-256 resumido + expansível completo;
   - Cada capability listada com ícone de risco, escopo exato (ex.: pacotes/scripts/components permitidos) e o `reason` declarado;
   - Aviso de integridade: *"Offline: esta extensão não tem acesso à internet."*
6. Somente após toque explícito em **Instalar / Aprovar**, os arquivos são copiados para `context.filesDir/extensions/<id>/` e o hash aprovado é salvo no banco privado.
7. Qualquer divergência de hash em tempo de carga desativa imediatamente a extensão e solicita nova aprovação.

---

### Exemplo Completo 1 — `com.rafol.kluzo.agua` (Widget + Comando + `canvas` + Lembrete)

#### `manifest.json`
```json
{
  "schemaVersion": 1,
  "engineApiVersion": 1,
  "id": "com.rafol.kluzo.agua",
  "name": "Água",
  "version": "1.0.0",
  "description": "Controle diário de hidratação com meta, histórico de 7 dias e lembretes locais.",
  "capabilities": [
    {
      "type": "storage:self",
      "reason": "Salvar localmente os copos registrados por dia e o histórico da semana."
    },
    {
      "type": "notifications:local",
      "reason": "Enviar lembretes locais no intervalo configurado quando a meta ainda não foi atingida."
    }
  ],
  "settingsSchema": {
    "dailyGoalMl": { "type": "integer", "label": "Meta diária (ml)", "default": 2500, "min": 500, "max": 8000 },
    "reminderEnabled": { "type": "boolean", "label": "Lembretes locais", "default": true },
    "reminderIntervalMin": { "type": "integer", "label": "Intervalo (min)", "default": 90, "min": 15, "max": 360 }
  },
  "widget": {
    "label": "Água",
    "defaultHeightDp": 168,
    "refreshOnResume": true
  },
  "commands": [
    {
      "id": "agua_add",
      "prefix": "agua",
      "pattern": "^agua\\s+(\\d{1,4})$",
      "description": "Registrar ingestão rápida (ex.: agua 300)"
    }
  ]
}
```

#### `main.js`
```js
function parseLocalDate(dateStr) {
  const [y, m, d] = dateStr.split("-").map(Number);
  return new Date(y, m - 1, d);
}

function formatLocalDate(date) {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, "0");
  const d = String(date.getDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}

function getLast7Days(state, ctx) {
  const days = [];
  const base = parseLocalDate(ctx.localDate());
  for (let i = 6; i >= 0; i--) {
    const d = new Date(base);
    d.setDate(base.getDate() - i);
    const key = formatLocalDate(d);
    days.push((state.history && state.history[key]) || 0);
  }
  return days;
}

function addWater(amountMl, state, ctx) {
  const key = ctx.localDate();
  const history = Object.assign({}, state.history || {});
  const next = Math.max(0, (history[key] || 0) + amountMl);
  history[key] = next;
  const newState = Object.assign({}, state, { history });
  ctx.storage.set("state", newState);

  const goal = ctx.settings.dailyGoalMl || 2500;
  if (ctx.settings.reminderEnabled) {
    if (next >= goal) {
      ctx.notifications.cancel("agua-lembrete");
    } else {
      ctx.notifications.schedule({
        id: "agua-lembrete",
        delayMinutes: ctx.settings.reminderIntervalMin || 90,
        title: "Hora de beber água",
        body: `Você está em ${next} / ${goal} ml hoje.`
      });
    }
  }
  if (amountMl > 0) {
    ctx.ui.toast(`+${amountMl} ml registrados`);
  }
  return newState;
}

export function render(state, ctx) {
  const goal = ctx.settings.dailyGoalMl || 2500;
  const today = (state.history && state.history[ctx.localDate()]) || 0;
  const ratio = Math.min(1, today / goal);
  const week = getLast7Days(state, ctx);
  const waveY = Math.round(78 - ratio * 52);

  return {
    type: "column",
    padding: 16,
    spacing: 12,
    children: [
      {
        type: "row",
        verticalAlignment: "center",
        spacing: 12,
        children: [
          {
            type: "canvas",
            width: 48,
            height: 48,
            viewBox: "0 0 100 100",
            commands: [
              { op: "path", d: "M50 8 C50 8 18 46 18 68 C18 85 32 96 50 96 C68 96 82 85 82 68 C82 46 50 8 50 8 Z", fill: "surfaceVariant" },
              { op: "rect", x: 14, y: waveY, w: 72, h: 100 - waveY, fill: "primary", clip: "M50 8 C50 8 18 46 18 68 C18 85 32 96 50 96 C68 96 82 85 82 68 C82 46 50 8 50 8 Z" },
              { op: "path", d: "M50 8 C50 8 18 46 18 68 C18 85 32 96 50 96 C68 96 82 85 82 68 C82 46 50 8 50 8 Z", stroke: "primary", strokeWidth: 4 }
            ]
          },
          {
            type: "column",
            weight: 1,
            spacing: 2,
            children: [
              { type: "text", value: `${today} ml`, style: "titleLarge", color: "onSurface" },
              { type: "text", value: `Meta: ${goal} ml (${Math.round(ratio * 100)}%)`, style: "bodySmall", color: "onSurfaceVariant" }
            ]
          },
          { type: "icon_button", icon: "undo", contentDescription: "Desfazer 250 ml", onClick: { event: "add", payload: { ml: -250 } } }
        ]
      },
      { type: "sparkline", values: week, color: "primary", fillAlpha: 0.18, height: 28, showDots: true },
      {
        type: "row",
        spacing: 8,
        children: [
          { type: "tonal_button", label: "+250 ml", weight: 1, onClick: { event: "add", payload: { ml: 250 } } },
          { type: "button", label: "+500 ml", weight: 1, onClick: { event: "add", payload: { ml: 500 } } }
        ]
      }
    ]
  };
}

export function onEvent(event, payload, state, ctx) {
  if (event === "add" && typeof payload.ml === "number") {
    return addWater(payload.ml, state, ctx);
  }
  return state;
}

export function onQuery(query, match, state, ctx) {
  const ml = parseInt(match[1], 10);
  if (!ml || ml <= 0 || ml > 3000) return [];
  const today = (state.history && state.history[ctx.localDate()]) || 0;
  return [
    {
      id: "agua-add-" + ml,
      title: `Registrar +${ml} ml de água`,
      subtitle: `Hoje: ${today} → ${today + ml} ml`,
      icon: "water_drop",
      action: { event: "add_and_notify", payload: { ml } }
    }
  ];
}

export function onCommandAction(event, payload, state, ctx) {
  if (event === "add_and_notify") {
    return addWater(payload.ml, state, ctx);
  }
  return state;
}
```

---

### Exemplo Completo 2 — `com.rafol.kluzo.whatsapp_quick` (`@apelido: mensagem`)

#### `manifest.json`
```json
{
  "schemaVersion": 1,
  "engineApiVersion": 1,
  "id": "com.rafol.kluzo.whatsapp_quick",
  "name": "WhatsApp Rápido",
  "version": "1.0.0",
  "description": "Digitar @apelido: mensagem na busca abre a conversa exata no WhatsApp com o texto preenchido.",
  "capabilities": [
    {
      "type": "storage:self",
      "reason": "Armazenar seus apelidos curtos vinculados aos contatos escolhidos."
    },
    {
      "type": "contacts:read",
      "reason": "Buscar contatos locais quando o nome após @ não estiver cadastrado nos apelidos."
    },
    {
      "type": "intent:open",
      "packages": ["com.whatsapp", "com.whatsapp.w4b"],
      "schemes": ["https", "whatsapp"],
      "reason": "Abrir a conversa do contato diretamente no WhatsApp com a mensagem preenchida."
    }
  ],
  "settingsSchema": {
    "aliases": {
      "type": "contact_alias_map",
      "label": "Apelidos rápidos",
      "description": "Associe abreviações curtas (ex.: m, ana, tr) a um contato e número específico."
    },
    "targetPackage": {
      "type": "enum",
      "label": "App alvo",
      "default": "com.whatsapp",
      "options": [
        { "value": "com.whatsapp", "label": "WhatsApp" },
        { "value": "com.whatsapp.w4b", "label": "WhatsApp Business" }
      ]
    }
  },
  "commands": [
    {
      "id": "wa_quick",
      "prefix": "@",
      "pattern": "^@([^:]{1,40}):\\s*(.+)$",
      "description": "Abrir conversa no WhatsApp (@apelido: mensagem)"
    }
  ]
}
```

#### `main.js`
```js
function digitsOnly(phone) {
  return String(phone || "").replace(/[^\d]/g, "");
}

export function onQuery(query, match, state, ctx) {
  const rawTarget = match[1].trim();
  const targetKey = rawTarget.toLowerCase();
  const message = match[2].trim();
  if (!targetKey || !message) return [];

  const aliases = ctx.settings.aliases || {};
  const results = [];
  const seenPhones = {};

  for (const alias of Object.keys(aliases)) {
    const entry = aliases[alias];
    if (alias.toLowerCase() === targetKey) {
      const phone = digitsOnly(entry.phone);
      if (phone) {
        seenPhones[phone] = true;
        results.push({
          id: "alias-" + alias,
          title: `WhatsApp → ${entry.displayName} (@${alias})`,
          subtitle: message,
          icon: "send",
          action: { event: "open_whatsapp", payload: { phone, text: message } }
        });
      }
    }
  }

  for (const alias of Object.keys(aliases)) {
    const entry = aliases[alias];
    if (alias.toLowerCase() !== targetKey &&
        (alias.toLowerCase().startsWith(targetKey) || entry.displayName.toLowerCase().includes(targetKey))) {
      const phone = digitsOnly(entry.phone);
      if (phone && !seenPhones[phone]) {
        seenPhones[phone] = true;
        results.push({
          id: "alias-prefix-" + alias,
          title: `WhatsApp → ${entry.displayName} (@${alias})`,
          subtitle: message,
          icon: "send",
          action: { event: "open_whatsapp", payload: { phone, text: message } }
        });
      }
    }
  }

  const contacts = ctx.contacts.search(rawTarget, 5) || [];
  for (const c of contacts) {
    for (const p of (c.phones || [])) {
      const phone = digitsOnly(p);
      if (phone && !seenPhones[phone]) {
        seenPhones[phone] = true;
        results.push({
          id: `contact-${c.id}-${phone}`,
          title: `WhatsApp → ${c.displayName}`,
          subtitle: `${message} · ${p}`,
          icon: "send",
          action: { event: "open_whatsapp", payload: { phone, text: message } }
        });
      }
    }
  }

  return results.slice(0, 6);
}

export function onCommandAction(event, payload, state, ctx) {
  if (event === "open_whatsapp" && payload.phone && payload.text) {
    const pkg = ctx.settings.targetPackage || "com.whatsapp";
    const uri = `whatsapp://send?phone=${encodeURIComponent(payload.phone)}&text=${encodeURIComponent(payload.text)}`;
    ctx.intent.open({
      package: pkg,
      action: "android.intent.action.VIEW",
      uri
    });
  }
  return state;
}
```

---

## 6. Melhorias Core do Fork (Performance, Shizuku, Termux e Apps Próprios)

### 6.1 Fix de Latência na Busca de Apps do Kvaesitso

**Gargalo real identificado em `services/search/src/main/java/de/mm20/launcher2/search/SearchService.kt`:**
Mesmo com a lista de apps instalados já carregada em memória (`AppRepository`), o fluxo faz:

```kotlin
appRepository.search(query, false)
    .combine(customAttrResults) { apps, customAttrs -> ... }
    .withCustomLabels(customAttributesRepository)
```

Como `combine` espera **ambos** os fluxos emitirem pelo menos um valor, a exibição dos apps fica presa esperando consultas SQLite do Room (`customAttributesRepository`) — causando atrasos perceptíveis logo após o launcher acordar ou durante I/O intenso.

**Correção planejada para a Fase 1:**
1. Manter um `StateFlow` em memória com o mapa de labels/tags customizados dentro do repositório (carregado uma única vez e atualizado em escrita).
2. Emitir os resultados de `appRepository.search(query, false)` **imediatamente** (ex.: usando `.onStart { emit(SearchResults()) }` em `customAttrResults` ou combinando direto contra o snapshot em RAM).
3. Pré-normalizar `label`, `aliases` e `keywords` no momento em que `AppRepository` carrega a lista de pacotes (nunca re-normalizar strings em cada tecla digitada).

### 6.2 Módulo `:services:shizuku` (Cliente Puro)

Checklist de segurança:
- Dependências: apenas `dev.rikka.shizuku:api` e `dev.rikka.shizuku:provider`.
- Permissão no manifest: apenas `moe.shizuku.manager.permission.API_V23`.
- **Nenhuma** Activity de confirmação de permissão própria, nenhum `ShizukuService` embutido, nenhum `AccessibilityService` de pareamento, nenhum `BroadcastReceiver` exportado para start/stop.
- **Superfície tipada (sem shell genérico aberto):**
  - `startHiddenActivity(component: ComponentName, extras: Bundle?)` via `ShizukuBinderWrapper(SystemServiceHelper.getSystemService("activity_task"))` (fallback `activity`) — checa se `component.flattenToShortString()` está na allowlist aprovada no `CapabilityGate`.
  - `setPackageSuspended(packageName: String, suspended: Boolean)` e `forceStopPackage(packageName: String)` via `ShizukuBinderWrapper` em `IPackageManager` / `IActivityManager` com regex estrita de `packageName`.
- **Nota honesta de limite:** Activities protegidas por permissão `signature` que nem o `com.android.shell` (UID 2000) possui continuam bloqueadas sem root, e Activities internas que exigem `Parcelable` privado podem não abrir corretamente.

### 6.3 Módulo `:services:termux` (Ponte `RUN_COMMAND` + Retorno via `BroadcastReceiver` não exportado)

Configuração única no Termux do usuário (`~/.termux/termux.properties`):
```properties
allow-external-apps = true
```

Estrutura segura no Termux:
```bash
mkdir -p ~/.kluzo-scripts
chmod 700 ~/.kluzo-scripts
```

Regras da ponte no launcher:
- Nunca enviar strings arbitrárias de shell para o Termux.
- Invocar exclusivamente `com.termux.RUN_COMMAND` apontando para `/data/data/com.termux/files/home/.kluzo-scripts/<scriptName>` (validando `^[a-zA-Z0-9._-]+\.(sh|py)$`, sem `/`, sem `..`).
- Passar argumentos em `EXTRA_ARGUMENTS` (`String[]`), **nunca** interpolados em string de comando.
- **Entrega segura do retorno (compatível com Android 12+ / `targetSdk 37`):**
  - Em vez de `IntentService` em background (que pode lançar `BackgroundServiceStartNotAllowedException`), usar `PendingIntent.getBroadcast(..., PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)` explícito apontando para um `BroadcastReceiver` **não exportado** (`android:exported="false"`) do próprio Kluzo.
  - Cada execução gera um `executionToken` aleatório criptográfico (*one-shot*), associado ao `(extensionId, requestId)` e expirado automaticamente após timeout.
  - `stdout` e `stderr` são truncados em no máximo **64 KB** cada (evitando `TransactionTooLargeException` e pressão de memória).
  - Nenhum arquivo é gravado em armazenamento compartilhado (`/sdcard`).
  - O resultado validado (`{ exitCode, stdout, stderr, errCode, errmsg, timedOut }`) é entregue ao QuickJS via `onTermuxResult(requestId, result, state, ctx)` para atualizar o estado e re-renderizar o widget.
- Para tarefas privilegiadas (ex.: reiniciar serviços, consultar props ou rodar comandos `adb`/`shell`), o próprio script privado no Termux invoca `rish` — mantendo o APK do launcher simples, enxuto e auditável.

### 6.4 Contrato para Integrar Outros Apps Próprios

Qualquer outro app pessoal do usuário pode fornecer **dados ou árvores DSL declarativas nativas** para os widgets do Kluzo sem acoplar código dentro do launcher:
- O app próprio expõe um `ContentProvider` (read-only e/ou `call()`).
- Antes de qualquer consulta, `:core:extensions` verifica obrigatoriamente:
  ```kotlin
  context.packageManager.checkSignatures(context.packageName, providerPackageName) == PackageManager.SIGNATURE_MATCH
  ```
- Como ambos os apps são assinados com a **mesma keystore pessoal** (e a authority estiver listada em `app_provider:read` / `app_provider:action` no `manifest.json`), a extensão recebe os dados ou renderiza o cartão retornado diretamente em Compose.

---

## 7. Versionamento, Codinomes Poéticos, CI/CD e Obtainium

### Versionamento técnico e compatibilidade com Obtainium
- `applicationId`: `com.rafol.kluzo` (release) e `com.rafol.kluzo.debug` (debug).
- `versionName`: `<upstream>-kluzo.<n>` (ex.: `1.42.2-kluzo.1`).
- Tags Git: `v1.42.2-kluzo.1`.
- `versionCode`: `YYYYMMDDNN` crescente (sobrescrito no CI via `VERSION_CODE_OVERRIDE`).
- Assets da GitHub Release:
  - `Kluzo-<tag>-arm64-v8a.apk` (ABI `arm64-v8a`, assinado com a keystore pessoal);
  - `SHA256SUMS.txt` (checksum SHA-256 do APK).

### Codinomes poéticos de Release
- Grandes marcos recebem um **codinome livre inspirado na novidade principal** daquela versão (sem ordem alfabética fixa).
- O codinome aparece **somente no título das GitHub Releases e na documentação** (ex.: `Comporta — v1.42.2-kluzo.1`), sem alterar `versionName` técnico nem a tag Git, garantindo upgrades limpos no Android e no Obtainium.

### Workflows do GitHub Actions
- `.github/workflows/ci.yml` (push/PR em `main`, `workflow_dispatch`): JDK 21, SDK `android-37.2` + `build-tools;37.0.0`, testes unitários, builds `assembleDefaultDebug` e `assembleDefaultRelease`, e **gate `aapt2 dump permissions`** garantindo zero `INTERNET`, `ACCESS_LOCAL_NETWORK` e `ACCESS_NETWORK_STATE`, além de conferir `com.rafol.kluzo` / `com.rafol.kluzo.debug`.
- `.github/workflows/release.yml` (tag `v*` ou `workflow_dispatch` com `version_tag` e `codename` opcionais): assina com os secrets da keystore se presentes, valida `aapt2` e `apksigner`, gera `SHA256SUMS.txt` e publica a Release com o aviso bilíngue PT-BR / EN *vibecoded* automaticamente no topo. Se faltarem secrets da keystore, publica apenas como **draft** (`Kluzo-<tag>-arm64-v8a-debugsigned.apk`) para nunca expor APK debug-signed como *Latest* no Obtainium.

---

## 8. Roadmap de Implementação em Fases

Execute uma fase por vez em branches/PRs separados, validando build e testes unitários antes de avançar:

- **Fase 0 — Bootstrap do fork (`phase-0-bootstrap`):**
  - Salvar `docs/ARCHITECTURE.md`, atualizar `readme.md` (com banner bilíngue *vibecoded*) e criar `README.pt-BR.md`.
  - Configurar `applicationId` (`com.rafol.kluzo` / `.debug`), nome (`Kluzo` / `Kluzo Debug`), filtro ABI (`arm64-v8a` release / `arm64-v8a` + `x86_64` debug), assinatura via Secrets/local `keystore.properties` com fallback seguro.
  - Remover `INTERNET`, `ACCESS_LOCAL_NETWORK` e `ACCESS_NETWORK_STATE` (`tools:node="remove"`), definir `usesCleartextTraffic="false"` e desativar/ocultar provedores online nos defaults e na UI.
  - Substituir workflows do upstream por `ci.yml` e `release.yml` com gate `aapt2`, `SHA256SUMS.txt`, suporte a codinomes e aviso bilíngue *vibecoded*.
  - Confirmar no merged manifest e via `aapt2 dump permissions` que nenhuma permissão de rede existe.
- **Fase 1 — Busca rápida + Shizuku + Termux:**
  - Aplicar fix de latência na busca de apps (`SearchService.kt` + cache em memória de custom labels/tags).
  - Criar `:services:shizuku` (cliente puro, tipado, sem shell aberto).
  - Criar `:services:termux` (ponte `RUN_COMMAND` para `~/.kluzo-scripts/` + `BroadcastReceiver` não exportado com token one-shot e limite 64 KB).
- **Fase 2 — Núcleo `:core:extensions` e Segurança:**
  - Parser seguro de `.kpack` (proteção contra Zip Slip, limite de tamanho, validação de SVGs).
  - Validador estrito de `manifest.json` + verificador `SHA-256`.
  - Sandbox QuickJS via `io.github.dokar3:quickjs-kt-android:1.1.5` (timeout `250 ms`, limite de heap `8 MB`, sem rede/FS, `ctx.localDate()`, `ctx.ui.toast()`).
  - `CapabilityGate` cobrindo todas as 10 capabilities da Seção 5.
  - Tela de auditoria/instalação via SAF + gerenciador de extensões (ativar/desativar/reaprovar/remover).
- **Fase 3 — UI Compose Declarativa + Comandos + `settingsSchema`:**
  - Renderizador Compose para todos os nós v1 (layout, exibição, `sparkline`, `heatmap`, `canvas` vetorial com `clip`, interação com `weight` em botões e animações).
  - Encaixar `DynamicExtensionWidget` em `Widget.kt`, `WidgetsService.kt` e `WidgetItem.kt`.
  - Encaixar `ExtensionCommandRepository` em `SearchService.kt`.
  - Gerador de UI para `settingsSchema`, incluindo o seletor nativo `contact_alias_map`.
- **Fase 4 — Extensões de Referência:**
  - Empacotar e testar ponta a ponta `com.rafol.kluzo.agua.kpack` e `com.rafol.kluzo.whatsapp_quick.kpack`.
- **Fase 5 — Instalar a Skill do Fork:**
  - Salvar a Skill abaixo em `.agents/skills/kluzo-ext-builder/SKILL.md` dentro do repositório do fork.

---

## 9. Rascunho Pronto da Skill (`SKILL.md` — `kluzo-ext-builder`)

Salve o bloco abaixo em `.agents/skills/kluzo-ext-builder/SKILL.md` na Fase 5:

````markdown
---
name: kluzo-ext-builder
description: Projeta, valida e gera extensões locais .kpack (widgets Compose declarativos + comandos de busca) para o Kluzo (fork pessoal 100% offline do Kvaesitso), respeitando capability-based security e propondo evoluções mínimas no motor quando um pedido exigir novos primitivos ou capabilities.
---

# kluzo-ext-builder

Você constrói extensões locais `.kpack` para o **Kluzo**, fork pessoal 100% offline do Kvaesitso (`engineApiVersion: 1`, especificação em `docs/ARCHITECTURE.md`).

## Regras obrigatórias

1. **100% offline e privilégio mínimo:** nunca gere código com acesso à rede (`fetch`, URLs externas) nem peça capabilities que a extensão não usa. Se um caso realmente precisar de rede, delegue para um script nomeado em `termux:run` e explique claramente no `reason`.
2. **Explicação clara (`reason`) em toda capability:** toda entrada em `capabilities[]` deve incluir `reason` em português claro explicando exatamente qual dado ou ação será usada e por quê.
3. **Sem hardcode de cores:** use apenas tokens semânticos do Material You (`primary`, `onPrimary`, `primaryContainer`, `surfaceVariant`, `onSurface`, `onSurfaceVariant`, `error`, `outline`).
4. **Datas locais:** use sempre `ctx.localDate()` em vez de `new Date().toISOString().slice(0, 10)` para evitar bug de virada de dia em UTC-3.
5. **Sem dados pessoais chumbados:** apelidos, metas, horários e listas devem ir em `settingsSchema` (use `contact_alias_map` para vincular abreviações a contatos reais).
6. **Restrição estrita nas bridges privilegiadas:**
   - `intent:open`: sempre listar `packages[]` e `schemes[]` exatos.
   - `termux:run`: sempre listar `scripts[]` exatos dentro de `~/.kluzo-scripts/`, nunca shell livre; tratar retornos via `onTermuxResult(requestId, result, state, ctx)`.
   - `shizuku:activity`: sempre listar `components[]` exatos.
   - `shizuku:package_control`: sempre listar `actions[]` e `packages[]` exatos.
   - `app_provider:*`: sempre lembrar que o app alvo precisa ser assinado com a mesma keystore (`SIGNATURE_MATCH`).
7. **Segurança de runtime:** `render`, `onEvent`, `onQuery`, `onCommandAction` e `onTermuxResult` devem ser determinísticos, rápidos (< 50 ms) e respeitar timeout de 250 ms e limite de 8 MB de heap.

## Fluxo de entrega

1. **Verificar compatibilidade com o motor atual (`engineApiVersion: 1`):**
   - Checar se todos os nós de UI (`column`, `row`, `box`, `grid`, `scroll_row`, `spacer`, `divider`, `text`, `icon`, `badge`, `chip`, `progress_bar`, `progress_ring`, `sparkline`, `heatmap`, `canvas` com `clip`, `button`/`tonal_button` com `weight`, `icon_button`, `checkbox`, `switch`, `slider`, `text_input`, `clickable`) e capabilities atendem ao pedido.
2. **Se faltar algum primitivo ou capability (Evolução do Motor):**
   - Não faça gambiarras. Informe explicitamente qual nó Compose ou capability falta no `engineApiVersion` atual.
   - Proponha a alteração mínima em `:core:extensions` / renderizador Compose (novo `engineApiVersion`) com schema, validação no `CapabilityGate` e testes unitários.
   - Entregue o `.kpack` pronto para a nova versão (e um fallback funcional em v1 se fizer sentido).
3. **Gerar os arquivos da extensão:**
   - `manifest.json` válido (incluindo `settingsSchema` e `commands[]` se aplicável).
   - `main.js` limpo e comentado.
   - Se usar `termux:run`, entregar também o script correspondente para `~/.kluzo-scripts/<script>` (com `set -euo pipefail`, validação de argumentos e uso opcional de `rish`).
   - Se usar `assets/*.svg`, garantir SVGs estáticos simples sem `<script>` ou referências externas.
4. **Resumo de auditoria ao usuário:**
   - Listar em uma tabela compacta todas as capabilities pedidas, o escopo (allowlist) e o que o usuário deve conferir na tela de instalação do Kluzo.
````
