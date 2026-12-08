# Tokenized Deposits Console (Vue 3)

Vue 3.5 + Vite 8 + TypeScript port of `../tokenized-cash/web-ui` (React),
talking to the Spring Boot backend in `../java`.

Pages: Dashboard, Mint, Redeem, History, FX, On-chain, Settings. Every page has a
chain selector (Besu or Canton). Data fetching uses `@tanstack/vue-query`;
styles use Tailwind 4 with no inline scripts, so the strict CSP in
`nginx/default.conf.template` applies unchanged.

```bash
npm ci
npm run dev        # http://localhost:5173, /api proxied to VITE_BACKEND_URL (default http://localhost:8080)
npm run typecheck  # vue-tsc
npm test           # vitest
npm run build
```

With the backend's demo profile, open Settings, choose HTTP Basic and enter
`maker:maker-demo-pw`. The credential is kept in `sessionStorage` only.
In production use bearer tokens from the bank's OAuth2 / OIDC provider.

Image: `docker buildx build --platform linux/amd64,linux/arm64 -t tokenized-cash-console vue/`
(unprivileged nginx on port 8080; set `BACKEND_URL` to the backend service).

Fixed relative to the React UI: the Redeem page sent the FX conversion amount
in display units; it now sends smallest units like every other call.
