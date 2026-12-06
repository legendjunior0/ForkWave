import forge from "node-forge";

const JIOSAAVN_API = "https://www.jiosaavn.com/api.php";
const MEDIA_KEY = "38346591";

export interface SaavnArtist { name?: string; }
export interface SaavnSong {
  id?: string; token?: string; title?: string; subtitle?: string; type?: string;
  perma_url?: string; image?: string;
  more_info?: {
    album?: string; duration?: string | number; encrypted_media_url?: string;
    singers?: string; primary_artists?: string;
    artistMap?: { primary_artists?: SaavnArtist[]; featured_artists?: SaavnArtist[] };
  };
}
interface SaavnSearchResponse { results?: SaavnSong[]; }
interface SaavnSongDetailsResponse { songs?: SaavnSong[]; }

export interface LastWaveTrack {
  id: string; title: string; artist: string; album: string; duration: number;
  format: string; audioQuality: string; artworkURL?: string;
}

const requestHeaders: Record<string, string> = {
  accept: "application/json, text/plain, */*",
  "accept-language": "en-IN,en;q=0.9",
  "x-requested-with": "XMLHttpRequest",
  referer: "https://www.jiosaavn.com/",
  origin: "https://www.jiosaavn.com",
  "user-agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36",
  cookie: "DL=english; L=english; mm_latlong=19.0760%2C72.8777; geo=19.0760%2C72.8777%2CIN%2CMaharashtra%2CMumbai%2C400001"
};

function decodeHtml(value: string | undefined): string {
  return (value ?? "").replace(/&amp;/gi, "&").replace(/&#0*39;/gi, "'")
    .replace(/&apos;/gi, "'").replace(/&quot;/gi, '"')
    .replace(/&lt;/gi, "<").replace(/&gt;/gi, ">");
}

function normalize(value: string): string {
  return decodeHtml(value).normalize("NFKD").replace(/[\u0300-\u036f]/g, "")
    .toLowerCase().replace(/&/g, " and ").replace(/[^a-z0-9]+/g, " ").trim();
}
function words(value: string): string[] {
  return normalize(value).split(/\s+/).filter((word) => word.length > 1);
}
function extractToken(song: SaavnSong): string {
  const fromUrl = song.perma_url?.split("/").filter(Boolean).pop();
  const token = fromUrl || song.token || "";
  return /^[A-Za-z0-9,_=-]{4,128}$/.test(token) ? token : "";
}
function artistNames(song: SaavnSong): string {
  const primary = song.more_info?.artistMap?.primary_artists ?? [];
  const featured = song.more_info?.artistMap?.featured_artists ?? [];
  const mapped = [...primary, ...featured].map((artist) => decodeHtml(artist.name)).filter(Boolean);
  if (mapped.length) return [...new Set(mapped)].join(", ");
  return decodeHtml(song.more_info?.singers) || decodeHtml(song.more_info?.primary_artists)
    || decodeHtml(song.subtitle?.split(" - ")[0]);
}

export function toLastWaveTrack(song: SaavnSong): LastWaveTrack | null {
  const id = extractToken(song), title = decodeHtml(song.title).trim(), artist = artistNames(song).trim();
  const album = decodeHtml(song.more_info?.album).trim(), duration = Number(song.more_info?.duration ?? 0);
  if (!id || !title || !artist || !Number.isFinite(duration) || duration <= 0) return null;
  return { id, title, artist, album, duration, format: "m4a", audioQuality: "320kbps", artworkURL: song.image };
}

const variantTerms = [
  "live", "remix", "cover", "karaoke", "instrumental", "slowed", "reverb", "sped", "nightcore",
  "8d", "lofi", "lo fi", "tribute", "version", " mashup", "acoustic", "remastered"
];
function requestedVariant(query: string, term: string): boolean {
  return normalize(query).includes(normalize(term));
}

/** Conservative query-aware ranking: avoid selecting a similarly named but wrong recording. */
export function rankSearchResults(query: string, tracks: LastWaveTrack[]): LastWaveTrack[] {
  const q = normalize(query);
  const queryWords = [...new Set(words(query))];
  if (!q || !queryWords.length) return [];

  const ranked = tracks.map((track) => {
    const title = normalize(track.title), artist = normalize(track.artist), album = normalize(track.album);
    const combined = [title, artist, album].filter(Boolean).join(" ");
    const titleWords = new Set(words(track.title)), artistWords = new Set(words(track.artist));
    const matched = queryWords.filter((word) => combined.includes(word));
    const coverage = matched.length / queryWords.length;
    const titleCoverage = queryWords.filter((word) => titleWords.has(word)).length / queryWords.length;
    const artistCoverage = queryWords.filter((word) => artistWords.has(word)).length / queryWords.length;
    let score = coverage * 45 + titleCoverage * 28 + artistCoverage * 22;
    if (title === q) score += 45;
    if (combined.includes(q)) score += 28;
    if (q.includes(title) && title.length >= 4) score += 16;
    if (artist && q.includes(artist)) score += 20;

    const queryHasVariant = variantTerms.some((term) => requestedVariant(query, term.trim()));
    for (const term of variantTerms) {
      if (normalize(title + " " + album).includes(normalize(term.trim())) && !requestedVariant(query, term.trim())) {
        score -= 35;
      }
    }
    if (!queryHasVariant && /\b(live|remix|cover|karaoke|instrumental|slowed|nightcore|mashup)\b/i.test(title)) score -= 20;

    const exactArtistMention = queryWords.some((word) => artistWords.has(word));
    if (queryWords.length >= 3 && !exactArtistMention && artistCoverage === 0) score -= 18;
    return { track, score, coverage };
  });

  // Require strong lexical overlap; don't return arbitrary JioSaavn hits as a match.
  return ranked.filter((item) => item.coverage >= 0.60 && item.score >= 52)
    .sort((a, b) => b.score - a.score)
    .slice(0, 10).map((item) => item.track);
}

async function fetchSaavnJson<T>(url: URL): Promise<T> {
  const response = await fetch(url, { method: "GET", headers: requestHeaders, signal: AbortSignal.timeout(8_500) });
  if (!response.ok) throw new Error("JioSaavn returned HTTP " + response.status);
  return await response.json() as T;
}

export async function searchSongs(query: string): Promise<LastWaveTrack[]> {
  const url = new URL(JIOSAAVN_API);
  url.searchParams.set("p", "1"); url.searchParams.set("q", query);
  url.searchParams.set("_format", "json"); url.searchParams.set("_marker", "0");
  url.searchParams.set("api_version", "4"); url.searchParams.set("ctx", "wap6dot0");
  url.searchParams.set("n", "40"); url.searchParams.set("__call", "search.getResults");
  const data = await fetchSaavnJson<SaavnSearchResponse>(url);
  const candidates = (Array.isArray(data.results) ? data.results : [])
    .filter((song) => !song.type || song.type.toLowerCase() === "song")
    .map(toLastWaveTrack).filter((track): track is LastWaveTrack => track !== null);
  return rankSearchResults(query, candidates);
}

export async function getSongDetails(token: string): Promise<SaavnSong | null> {
  if (!/^[A-Za-z0-9,_=-]{4,128}$/.test(token)) return null;
  const url = new URL(JIOSAAVN_API);
  url.searchParams.set("__call", "webapi.get"); url.searchParams.set("token", token);
  url.searchParams.set("type", "song"); url.searchParams.set("includeMetaTags", "0");
  url.searchParams.set("ctx", "web6dot0"); url.searchParams.set("api_version", "4");
  url.searchParams.set("_format", "json"); url.searchParams.set("_marker", "0");
  const data = await fetchSaavnJson<SaavnSongDetailsResponse>(url);
  return data.songs?.[0] ?? null;
}

/** This addon intentionally exposes one stream tier only: 320 kbps AAC. */
export function decryptMediaUrl(encryptedMediaUrl: string): string {
  if (!encryptedMediaUrl) throw new Error("Missing encrypted media URL");
  const encrypted = forge.util.decode64(encryptedMediaUrl);
  const decipher = forge.cipher.createDecipher("DES-ECB", forge.util.createBuffer(MEDIA_KEY));
  decipher.start({ iv: forge.util.createBuffer("00000000") });
  decipher.update(forge.util.createBuffer(encrypted));
  if (!decipher.finish()) throw new Error("Could not decrypt the JioSaavn media URL");
  const decrypted = decipher.output.getBytes();
  const resolved = decrypted.replace(/_96(?=\.|\?|$)/, "_320");
  const parsed = new URL(resolved);
  if (parsed.protocol !== "https:" || !parsed.hostname.toLowerCase().endsWith(".saavncdn.com")) {
    throw new Error("JioSaavn returned an unexpected media host");
  }
  if (!/_320(?=\.|\?|$)/.test(parsed.pathname)) throw new Error("JioSaavn did not provide a 320 kbps rendition");
  return parsed.toString();
}
