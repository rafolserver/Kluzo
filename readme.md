> [!WARNING]
> **PT-BR — PROJETO 100% VIBECODED / SEM CONHECIMENTO DE PROGRAMAÇÃO:**
> Este repositório (**Kluzo**) é um fork pessoal do [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso), criado **inteiramente com IA (*100% vibecoded*)** por alguém que **não entende de código** e não faz revisão humana do que é gerado. Ele só está público porque o GitHub não permite criar forks privados de repositórios públicos. Não há garantias, auditoria humana nem suporte oficial — **use por sua conta e risco**.
>
> **EN — 100% VIBECODED PROJECT / NO CODING BACKGROUND:**
> This repository (**Kluzo**) is a personal fork of [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso), built **entirely with AI (100% vibecoded)** by someone who **does not understand or write code** and does not perform human code review. It is only public because GitHub does not allow private forks of public repositories. There are no warranties, no human audit, and no official support — **use at your own risk**.
>
> **[🇧🇷 Ler em Português (README.pt-BR.md)](README.pt-BR.md)** · **[🇺🇸 Reading in English](readme.md)**

---

# Kluzo

<img src="assets/icons/ic_launcher.png" width="128" alt="Kluzo icon">

**Kluzo** (Esperanto for *lock / sluice gate*) is a personal, lean, **100% offline**, and extensible fork of [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso) — a search-focused, free and open-source Android launcher.

> [!NOTE]
> **Current status (Phase 0 — Bootstrap):** Kluzo is already configured with its own package ID (`com.rafol.kluzo`), stripped network permissions (`INTERNET`, `ACCESS_LOCAL_NETWORK`, `ACCESS_NETWORK_STATE`), disabled online providers, and automated CI/Release gates. The planned `.kpack` extension engine, pure Shizuku client, and Termux bridge will be implemented phase by phase. See the full technical spec in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) (Portuguese).

## Key Goals

- **100% Offline enforced by Android:** `INTERNET`, `ACCESS_LOCAL_NETWORK`, and `ACCESS_NETWORK_STATE` are stripped from the merged manifest with `tools:node="remove"`, `android:usesCleartextTraffic` is set to `false`, and online providers (Wikipedia, Websites, OSM Locations, online currencies, Nextcloud/OwnCloud/WebDAV, and HTTP weather providers) are disabled and hidden.
- **Minimal diff against upstream:** Keeps `MM2-0/Kvaesitso`'s Kotlin namespace (`de.mm20.launcher2`) and Gradle modules intact so stable upstream tags can be synced via `git merge`.
- **Planned extensibility without rebuilding (`.kpack`):** Local ZIP packages (`manifest.json`, `main.js`, optional sanitized SVGs) executed inside a capability-gated QuickJS sandbox (`quickjs-kt-android`) with declarative Jetpack Compose UI + Canvas.
- **Planned local/privileged bridges:** Pure Shizuku/Sui client (`:services:shizuku`) and named Termux `RUN_COMMAND` script bridge (`:services:termux`).
- **Poetic release codenames:** Major GitHub Releases carry a free poetic codename inspired by the milestone's main feature (e.g., `<Codename> — v1.42.2-kluzo.N`), while keeping technical tags and APK `versionName` clean for Obtainium and Android upgrades.

## Identity & Coexistence

| Variant | App Name | `applicationId` | ABI |
| :--- | :--- | :--- | :--- |
| Release | `Kluzo` | `com.rafol.kluzo` | `arm64-v8a` |
| Debug | `Kluzo Debug` | `com.rafol.kluzo.debug` | `arm64-v8a`, `x86_64` |

Because Kluzo uses its own `applicationId`, it installs side-by-side with the original Kvaesitso launcher. The Kvaesitso icon is kept provisionally during Phase 0.

## Installation & Updates (GitHub Releases / Obtainium)

1. Go to the [Releases page](https://github.com/rafolserver/Kluzo/releases) (when keystore secrets are configured, signed releases are published directly and marked as Latest; otherwise builds are saved as drafts only).
2. Download `Kluzo-<tag>-arm64-v8a.apk` and `SHA256SUMS.txt`.
3. **Obtainium:** Add `https://github.com/rafolserver/Kluzo` and optionally filter APKs with `Kluzo-.*-arm64-v8a\.apk`.

### Verify Checksum & Zero Network Permissions

```bash
sha256sum -c SHA256SUMS.txt
aapt2 dump permissions Kluzo-<tag>-arm64-v8a.apk
```

Confirm that `android.permission.INTERNET`, `android.permission.ACCESS_LOCAL_NETWORK`, and `android.permission.ACCESS_NETWORK_STATE` do **not** appear in the output. Every CI run and Release workflow enforces this automatically.

## Architecture & Roadmap

- **Technical spec:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) (Portuguese) — design, security model, capability catalog, Compose DSL v1, Termux bridge, and extension builder skill draft.
- **Living phased plan:** [docs/ROADMAP.md](docs/ROADMAP.md) (Portuguese) — completed work, pending checklists (Phases 0–5), and permanent guidelines for future changes.

## Credits

Kluzo is a personal fork built on top of the amazing work of [`MM2-0/Kvaesitso`](https://github.com/MM2-0/Kvaesitso):

- [@MM2-0](https://github.com/MM2-0) and all [Kvaesitso contributors and translators](https://github.com/MM2-0/Kvaesitso/graphs/contributors)
- [@EliotAku](https://github.com/EliotAku) for the provisional app icon

For official support or upstream development, please use the original [Kvaesitso repository](https://github.com/MM2-0/Kvaesitso).

## License

This software is free software licensed under the GNU General Public License 3.0.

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

The plugin SDK modules (`plugins/sdk` and `core/shared`) are licensed under the Apache License 2.0.
