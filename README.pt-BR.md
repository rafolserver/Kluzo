> [!WARNING]
> **PT-BR — PROJETO 100% VIBECODED / SEM CONHECIMENTO DE PROGRAMAÇÃO:**
> Este repositório (**Kluzo**) é um fork pessoal do [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso), criado **inteiramente com IA (*100% vibecoded*)** por alguém que **não entende de código** e não faz revisão humana do que é gerado. Ele só está público porque o GitHub não permite criar forks privados de repositórios públicos. Não há garantias, auditoria humana nem suporte oficial — **use por sua conta e risco**.
>
> **EN — 100% VIBECODED PROJECT / NO CODING BACKGROUND:**
> This repository (**Kluzo**) is a personal fork of [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso), built **entirely with AI (100% vibecoded)** by someone who **does not understand or write code** and does not perform human code review. It is only public because GitHub does not allow private forks of public repositories. There are no warranties, no human audit, and no official support — **use at your own risk**.
>
> **[🇧🇷 Lendo em Português](README.pt-BR.md)** · **[🇺🇸 Read in English (readme.md)](readme.md)**

---

# Kluzo

<img src="assets/icons/ic_launcher.png" width="128" alt="Ícone do Kluzo">

O **Kluzo** (do Esperanto: *eclusa / comporta*) é um fork pessoal, enxuto, **100% offline** e extensível do [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso) — um launcher Android focado em busca, livre e de código aberto.

> [!NOTE]
> **Status atual (Fase 0 — Bootstrap):** o Kluzo já está configurado com `applicationId` próprio (`com.rafol.kluzo`), permissões de rede removidas (`INTERNET`, `ACCESS_LOCAL_NETWORK`, `ACCESS_NETWORK_STATE`), provedores online desativados/ocultos e pipelines de CI/Release com verificação automática. O motor de extensões `.kpack`, o cliente puro do Shizuku e a ponte com o Termux serão implementados fase por fase. Consulte a especificação técnica completa em [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Objetivos Principais

- **100% Offline garantido pelo Android:** as permissões `INTERNET`, `ACCESS_LOCAL_NETWORK` e `ACCESS_NETWORK_STATE` são removidas do manifest final com `tools:node="remove"`, `android:usesCleartextTraffic` está definido como `false`, e provedores online (Wikipedia, Websites, Locations OSM, conversão de moedas online, Nextcloud/OwnCloud/WebDAV e clima HTTP) ficam desativados e ocultos.
- **Diff mínimo em relação ao upstream:** mantém o `namespace` Kotlin (`de.mm20.launcher2`) e os módulos Gradle do `MM2-0/Kvaesitso` intactos para facilitar `git merge` com tags estáveis futuras.
- **Extensibilidade planejada sem recompilar (`.kpack`):** pacotes ZIP locais (`manifest.json`, `main.js`, SVGs sanitizados opcionais) executados em sandbox QuickJS (`quickjs-kt-android`) orientada a capacidades (*capability-based security*) com UI declarativa em Jetpack Compose + `canvas`.
- **Pontes locais/privilegiadas planejadas:** cliente puro Shizuku/Sui (`:services:shizuku`) e ponte nomeada `RUN_COMMAND` para scripts `~/.kluzo-scripts/` no Termux (`:services:termux`).
- **Codinomes poéticos nas Releases:** marcos grandes no GitHub recebem um codinome livre inspirado na principal novidade daquela versão (ex.: `<Codinome> — v1.42.2-kluzo.N`), mantendo tags Git e `versionName` técnico do APK limpos para o Obtainium e upgrades do Android.

## Identidade e Coexistência

| Variante | Nome do app | `applicationId` | ABI |
| :--- | :--- | :--- | :--- |
| Release | `Kluzo` | `com.rafol.kluzo` | `arm64-v8a` |
| Debug | `Kluzo Debug` | `com.rafol.kluzo.debug` | `arm64-v8a`, `x86_64` |

Por usar `applicationId` próprio, o Kluzo pode ficar instalado lado a lado com o Kvaesitso original. O ícone do Kvaesitso é mantido provisoriamente na Fase 0.

## Instalação e Atualizações (GitHub Releases / Obtainium)

1. Acesse a [página de Releases](https://github.com/rafolserver/Kluzo/releases) (quando os secrets da keystore estão configurados, as releases assinadas são publicadas diretamente como *Latest*; sem eles, ficam apenas como rascunho/*draft*).
2. Baixe `Kluzo-<tag>-arm64-v8a.apk` e `SHA256SUMS.txt`.
3. **Obtainium:** adicione `https://github.com/rafolserver/Kluzo` e, se quiser, use o filtro `Kluzo-.*-arm64-v8a\.apk`.

### Verificar Checksum e Ausência de Permissões de Rede

```bash
sha256sum -c SHA256SUMS.txt
aapt2 dump permissions Kluzo-<tag>-arm64-v8a.apk
```

Confirme que `android.permission.INTERNET`, `android.permission.ACCESS_LOCAL_NETWORK` e `android.permission.ACCESS_NETWORK_STATE` **não** aparecem na saída. Todo workflow de CI e Release valida isso automaticamente.

## Arquitetura e Roadmap

- **Especificação técnica:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — desenho completo, modelo de segurança, catálogo de capabilities, DSL Compose v1, ponte Termux e rascunho da Skill.
- **Plano vivo por fases:** [docs/ROADMAP.md](docs/ROADMAP.md) — o que já foi concluído, checklists pendentes (Fases 0–5) e regras permanentes para qualquer atualização futura.

## Créditos

O Kluzo é um fork pessoal construído em cima do excelente trabalho do [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso):

- [@MM2-0](https://github.com/MM2-0) e todos os [contribuidores e tradutores do Kvaesitso](https://github.com/MM2-0/Kvaesitso/graphs/contributors)
- [@EliotAku](https://github.com/EliotAku) pelo ícone provisório do aplicativo

Para suporte oficial ou desenvolvimento upstream, utilize o [repositório original do Kvaesitso](https://github.com/MM2-0/Kvaesitso).

## Licença

Este software é software livre licenciado sob a GNU General Public License 3.0.

```
Copyright (C) 2021–2026 MM2-0 and the Kvaesitso contributors
Fork modifications (C) 2027 rafolserver and contributors

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program.  If not, see <https://www.gnu.org/licenses/>.
```

Os módulos do SDK de plugins (`plugins/sdk` e `core/shared`) são licenciados sob a Apache License 2.0.
