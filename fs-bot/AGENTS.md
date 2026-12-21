# AGENTS.md

This file is the mandatory entry point for coding agents working in this repository.
It contains the always-on project map, commands, hard constraints, and a reading guide.
Detailed architecture and implementation contracts live in
[`docs/development-reference.md`](docs/development-reference.md) and should be loaded
only when the task touches the corresponding subsystem.

## Project Overview

`fs-bot` is an Electron desktop application built with Vue 3 and TypeScript from the
`electron-vite` template. It is an AI chat client with local tools, project-scoped
configuration, local SQLite storage, workspace permissions, and sub-agents.

## Commands

This project uses **pnpm** exclusively. Do not use npm or yarn.

| Command               | Purpose                              |
| --------------------- | ------------------------------------ |
| `pnpm install`        | Install dependencies                 |
| `pnpm dev`            | Start development with HMR           |
| `pnpm start`          | Preview the built app                |
| `pnpm build`          | Typecheck and build for production   |
| `pnpm format`         | Format with Prettier                 |
| `pnpm lint`           | Lint with ESLint                     |
| `pnpm typecheck`      | Run both node and web typechecks     |
| `pnpm typecheck:node` | Typecheck main and preload           |
| `pnpm typecheck:web`  | Typecheck the Vue renderer           |
| `pnpm build:win`      | Build the Windows installer          |
| `pnpm build:mac`      | Build the macOS app                  |
| `pnpm build:linux`    | Build Linux packages                 |
| `pnpm build:unpack`   | Build an unpacked application        |

## Architecture Map

```text
src/
  main/       Electron main process: windows, IPC, OS access, persistence
  preload/    Typed contextBridge API exposed to the renderer
  renderer/   Vue 3 application and chat runtime
```

- Main owns `BrowserWindow` lifecycle, IPC handlers, configuration, SQLite, local
  files, command execution, icons, and installed skills.
- Preload exposes the custom `api`; every new IPC channel must also update
  `src/preload/index.d.ts`.
- Renderer uses Vue Composition API, Pinia setup stores, hash routing, Axios API
  wrappers, and the local database bridge. `@renderer` resolves to
  `src/renderer/src/`.
- Chat orchestration, tool dispatch, project configuration, and sub-agent runtime
  are primarily under `src/renderer/src/core/` and `src/renderer/src/stores/`.
- System-level access decisions and execution are enforced in `src/main/`; renderer
  state is never the security boundary.

## Read Before Editing

Before modifying a subsystem, find its heading in
[`docs/development-reference.md`](docs/development-reference.md) and read that section
plus any directly referenced document.

| If the task changes...                                      | Read first                                                                                   |
| ----------------------------------------------------------- | -------------------------------------------------------------------------------------------- |
| UI layout, forms, dialogs, sidebar, project editor          | `### UI Conventions`                                                                         |
| Chat loop, tools, memory, workspaces, commands, permissions | `### 对话（一轮 = 模型 → 工具 → 模型）`, `### Multi-Agent Trial`                             |
| Data root, user DB, config, icons, schema                   | Renderer section (`src/renderer/src/`), data-layer bullets, `scripts/README.md`, SQL `README.md` |
| Main process, preload, IPC                                  | `### Main Process`, `### Preload`                                                            |
| Build, packaging, environment variables                     | `### Build & Config`, `### Environment Variables`                                            |
| Browser/project sub-agents                                  | `docs/multi-agent-trial.md`                                                                  |

## Non-Negotiable Constraints

- **Never write application data into the installation directory.** The runtime
  directory is computed once in main. Development uses the repository root;
  production uses the user's `.fs-bot` directory. Always go through the existing
  init/bridge modules instead of recomputing paths.
- **Keep OS access in the main process.** Workspace reads, writes, uploads, image
  access, and command execution must pass the central workspace policy. Do not add
  renderer-side bypasses.
- **Commands never bypass workspace policy.** `run_command` requires write access
  even when its working directory is inside a declared workspace. Crossing the
  boundary follows `workspacePolicy` (`ask`, `auto`, `deny`, `full`); the decision
  and execution belong to main.
- **SQL belongs behind the persistence bridge.** `renderer/src/db/` is reserved for
  SQL-backed domain accessors; do not put file-backed stores there. New user schema
  versions need both `schema-vN.sql` and `migrations-vN.sql`, registered in the
  schema and migration registries.
- **Long-term memory is opt-in and explicit.** It is inactive unless the project
  enables it. Models may write or replace project memory only when the user
  explicitly asks to remember, save, or update something.
- **Treat empty strings and missing values differently.** An empty string can be a
  meaningful write/replace value; `null` and `undefined` are missing arguments.
  Preserve this contract in tool schemas and runtime validation.
- **The server owns server catalogs.** Apps, skills, knowledge bases, tool methods,
  data topics, knowledge graphs, and model catalogs are managed server-side. The
  desktop client stores only project selections and local installation state.
- **Do not weaken rendering security.** Model output and skill packages are
  untrusted. Keep HTML sanitization, strict Mermaid settings, JSON-only ECharts
  parsing, local Vditor assets, path confinement, and renderer/main isolation.
- **Console and script output must remain ASCII.** Do not emit Chinese punctuation,
  arrows, em dashes, or Unicode escapes in logs. User-visible localized errors use
  `LocalizedError(code, chineseMessage, englishLogMessage)` so logs stay diagnostic
  and the renderer receives the Chinese message.

## Code Conventions

- Prettier: 100-column width, single quotes, no semicolons, no trailing commas.
- Vue SFC blocks use `<script lang="ts">`; shared styles use SCSS and `@use`.
- Composition API and `<script setup lang="ts">` are standard.
- Element Plus components and APIs such as `ElMessage` and `ElNotification` are
  auto-imported. Icons from `@element-plus/icons-vue` must be imported explicitly.
  Generated `auto-imports.d.ts` and `components.d.ts` are committed.
- Create/edit forms stay on the page: no data-entry dialogs, no tabs hiding fields,
  and no split list/form layout. The form replaces the list and uses a slim sticky
  internal bar instead of repeating the page title.
- Use `el-scrollbar` for scrollable areas instead of custom
  `::-webkit-scrollbar` styling.

## Verification

- For TypeScript or Vue changes, run `pnpm typecheck`; run focused lint or format
  checks when relevant.
- For persistence or schema changes, verify both fresh-database creation and
  incremental migration paths.
- For UI or runtime behavior, verify the real Electron flow affected by the change;
  a source-only inspection is not sufficient evidence for behavioral claims.
- Report checks actually run and any checks that could not run.

## Detailed Documentation

- [`docs/development-reference.md`](docs/development-reference.md) — complete
  architecture, data-layer contracts, UI conventions, chat/tool runtime, and
  subsystem invariants formerly kept in the oversized root instruction file.
- [`docs/README.md`](docs/README.md) — cross-module operational documents.
- [`scripts/README.md`](scripts/README.md) — schema operations and recovery runbooks.
- [`src/main/database/sql/README.md`](src/main/database/sql/README.md) — SQL file
  naming and authoring conventions.
