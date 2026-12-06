# ForkWave JioSaavn HTTP Addon

Standalone open-source HTTP addon for LastWave/ForkWave. Provider-specific JioSaavn search and stream resolution live here, not inside the Android player.

## Matching and quality policy

- Returns **320 kbps AAC only**. Requests for low/96 kbps, lossless, Hi-Res or Atmos are rejected so the app can continue to another provider rather than silently lower the quality.
- Search retrieves a wider candidate set and ranks results using normalized title, artist and album token overlap, title/artist phrase matches, and explicit variant intent.
- Penalizes unrequested live, remix, cover, karaoke, instrumental, slowed, nightcore, mashup and similar alternate versions.
- Requires a minimum lexical match. If no confident match remains, returns an empty track list rather than guessing.
- This is best-effort metadata matching; the source catalog can have incomplete or inconsistent credits. The app's existing requested-track validation remains an additional safeguard.

## HTTP contract

- GET /manifest.json
- GET /search?q=...&quality=...
- GET /stream/{id}?quality=high

A valid stream response is a direct JioSaavn CDN URL. The addon does not proxy, store, or re-encode audio.

## Why HTTP addon, not LWP

LastWave's LWP package is a declarative JSON configuration; it does not execute provider-side TypeScript. HTTP keeps provider logic external and modular, avoiding JioSaavn-specific dependencies in ForkWave's Android source.

## Deploy on Vercel

1. Sign in to Vercel and choose **Add New → Project**.
2. Import `legendjunior0/ForkWave` from GitHub and authorize repository access if prompted.
3. Select branch `exp/jiosaavn-http-addon-320-match`.
4. In project configuration set **Root Directory** to `jiosaavn-addon` (enable “Include files outside the root directory” only if Vercel prompts; this addon is self-contained).
5. Framework preset: **Other**. Build command: `npm run build`. Install command: `npm install`. Output directory: leave blank/default because this deploys serverless API routes, not a static site.
6. Set Node.js version to 20.x or newer compatible LTS.
7. Under **Settings → Functions → Function Regions**, select Mumbai `bom1`. The checked-in `vercel.json` also pins API functions to `bom1`.
8. Click **Deploy**. No environment variables, database, storage, or custom domain are required.
9. Open the generated deployment URL and test:
   - `/manifest.json` should return addon JSON.
   - `/search?q=Blinding%20Lights%20The%20Weeknd` should return ranked tracks or an empty list if confidence is insufficient.
   - `/stream/<song-token>?quality=high` should return `quality: "320 kbps AAC"` and a `.saavncdn.com` URL.
   - `/stream/<song-token>?quality=low` must return 404 (never a 96 kbps stream).

## Configure in LastWave/ForkWave

Settings → Provider Modules → Addon URL → paste the deployment root URL (do not append `/api`) → Test connection → enable addon. Keep YouTube enabled as fallback.

## Local checks

```sh
npm install
npm run build
npm test
npm run dev
```

Unofficial community integration; not affiliated with JioSaavn. JioSaavn API behavior and CDN URLs may change.
