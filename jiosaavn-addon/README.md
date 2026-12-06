# ForkWave JioSaavn HTTP Addon

A standalone, open-source HTTP addon that lets an unmodified LastWave/ForkWave installation try JioSaavn as an alternate playback source.

This directory is a separate deployable service. It is not an Android Gradle module, is not imported by the app, and does not add JioSaavn-specific code or dependencies to the player.

## Playback behavior

1. LastWave continues to use YouTube Music as its normal playback source.
2. When the addon resolver is asked for a track, this service searches JioSaavn and returns catalogue metadata.
3. LastWave checks the candidate against the requested track metadata, including title, artist and duration.
4. If a suitable JioSaavn candidate resolves, the player uses its AAC stream.
5. If the candidate is missing, ambiguous, unavailable or cannot be resolved, this addon returns a miss/error and LastWave follows its existing quality ladder back to YouTube Music.

The addon never labels AAC as lossless or Hi-Res. JioSaavn's public stream URLs are exposed as AAC renditions up to 320 kbps. A hi_res, lossless or atmos stream request returns HTTP 404 so LastWave can try the next tier; high resolves to 320 kbps AAC. low resolves to 96 kbps AAC.

## Why this is an HTTP addon, not an LWP package

LastWave's current .lwp format is a JSON configuration package. It does not execute third-party provider code: the provider logic remains in the app. Its current module crypto implementation also has no provisioned key, so encrypted packages cannot be installed in this public build.

The HTTP addon protocol is designed for this separation. The service implements only:

- GET /manifest.json
- GET /search?q=...&quality=...&atmos=...
- GET /stream/{id}?quality=...&atmos=...

No changes to ForkWave's Android app source are required. The standard Provider Modules → Addon URL screen is used to configure the service.

## Deploy to Vercel

The API functions are configured for the Mumbai (bom1) region because JioSaavn catalogue availability can be region-sensitive.

1. Create a Vercel project from this repository and select the exp/jiosaavn-http-addon-upstream branch.
2. Set **Root Directory** to jiosaavn-addon.
3. Use Node.js 20 or newer. No environment variables are required for the default implementation.
4. Deploy the project.

The Vercel rewrites expose the LastWave contract at the deployment root, so the addon URL is simply the deployment URL:

    https://<your-vercel-deployment>

Do not append /api.

## Add it to LastWave/ForkWave

Open **Settings → Provider Modules → Addon URL**, paste the deployment root, then select **Test connection**. Enable the addon and keep the normal YouTube playback path enabled.

LastWave's existing addon resolver handles fallback. A clean 404 means the requested rendition is unavailable; the resolver steps down through its quality ladder and eventually returns to YouTube when no supported JioSaavn rendition resolves.

## Local development

From this directory:

    npm install
    npm run dev

The Vercel local server exposes the same root routes:

    curl http://localhost:3000/manifest.json
    curl "http://localhost:3000/search?q=Blinding%20Lights%20The%20Weeknd&quality=high&atmos=none"

Run the static checks and tests:

    npm run build
    npm test

## Implementation notes

- Search calls JioSaavn's web search endpoint and maps results into the LastWave addon contract.
- The stream endpoint requests song metadata, decrypts the returned media URL using the public JioSaavn URL format, and selects the requested AAC bitrate.
- Only HTTPS *.saavncdn.com media URLs are accepted.
- Lossy streams intentionally omit bitDepth; the source does not provide a trustworthy bit-depth value.
- The stream is returned as a direct URL. The addon does not proxy or store audio bytes.
- Search and stream failures are isolated to the addon. They do not modify or interrupt the YouTube player.

## Status

Experimental. It is designed to be deployed and tested independently before anyone considers merging anything into the Android app. The repository branch contains this addon only; ForkWave core is unchanged. The branch CI runs the TypeScript check and addon unit tests.

## Disclaimer

This is an unofficial, community-developed integration and is not affiliated with or endorsed by JioSaavn. Names and trademarks belong to their respective owners.