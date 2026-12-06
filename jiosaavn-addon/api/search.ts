import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getQueryValue, handleOptions, setCors } from "../src/http.js";
import { searchSongs } from "../src/jiosaavn.js";

export default async function handler(request: VercelRequest, response: VercelResponse): Promise<void> {
  setCors(response);
  if (handleOptions(request, response)) return;

  if (request.method !== "GET") {
    response.setHeader("Allow", "GET, OPTIONS");
    response.status(405).json({ error: "Method not allowed", tracks: [] });
    return;
  }

  const query = getQueryValue(request.query.q).trim();
  if (!query || query.length > 200) {
    response.status(400).json({ error: "A search query of 1-200 characters is required", tracks: [] });
    return;
  }

  try {
    const tracks = await searchSongs(query);
    response.setHeader("Cache-Control", "public, max-age=20, s-maxage=60");
    response.status(200).json({ tracks });
  } catch (error) {
    console.error("JioSaavn search failed:", error instanceof Error ? error.message : "Unknown error");
    response.status(502).json({ error: "JioSaavn search is temporarily unavailable", tracks: [] });
  }
}