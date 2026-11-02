# Nyravio Frontend

The web frontend for [Nyravio](../README.md), built with **TypeScript**, **Svelte 5**, and **SvelteKit**.

## Prerequisites

- **Node.js 22** (LTS)
- **npm** (ships with Node)

## Development

```bash
npm install
npm run dev
```

Open **http://localhost:5173** in your browser.

The dev server proxies API requests to the backend at `http://localhost:8080` by default (configured in `vite.config.ts`).

## Scripts

| Command                | Description                          |
| ---------------------- | ------------------------------------ |
| `npm run dev`          | Start dev server with HMR            |
| `npm run build`        | Production build (static adapter)    |
| `npm run preview`      | Preview the production build locally |
| `npm run check`        | Run `svelte-check` for type errors   |
| `npm run lint`         | Lint with ESLint                     |
| `npm run format`       | Format with Prettier                 |
| `npm run format:check` | Check formatting without writing     |
| `npm run test:unit`    | Run unit tests with Vitest           |

## Project structure

```
src/
├── lib/
│   ├── api/          # HTTP client, types, error handling
│   ├── auth/         # Authentication store and guards
│   ├── chat/         # Chat store, streaming, search, types
│   ├── corpus/       # Knowledge base store and API
│   ├── model/        # Model registry store
│   ├── projects/     # Project store and types
│   ├── components/   # Shared UI components (~90 components)
│   ├── stores/       # Cross-cutting stores (theme, motion, breakpoints)
│   └── ...
├── routes/
│   ├── (app)/        # Authenticated app routes
│   │   ├── chat/     # Chat pages
│   │   ├── projects/ # Project workspaces
│   │   ├── collections/ # Knowledge base management
│   │   ├── memory/   # Personal memory
│   │   ├── admin/    # Admin panel
│   │   └── settings/ # User settings
│   └── (auth)/       # Login, register, password reset
└── app.html
```

## Testing

Tests use **Vitest** with **jsdom** environment and **@testing-library/svelte**:

```bash
npm run test:unit
```

## License

[Apache License 2.0](../LICENSE) — see the project root for full licensing details.
