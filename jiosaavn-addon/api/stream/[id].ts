import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getQueryValue, handleOptions, setCors } from "../../src/http.js";
import { decryptMediaUrl, getSongDetails } from "../../src/jiosaavn.js";

export default async function handler(request: VercelRequest, response: VercelResponse): Promise<void> {
  setCors(response);
  if (handleOptions(request, response)) return;
  if (request.method !== "GET") {
    response.setHeader("Allow", "GET, OPTIONS");
    response.status(405).json({ error: "Method not allowed" });
    return;
  }

  const token = getQueryValue(request.query.id);
  if (!/^[A-Za-z0-9,_=-]{4,128}$/.test(token)) {
    response.status(404).json({ error: "Unknown JioSaavn track" });
    return;
  }

  // Strictly high-tier only. Never step down to 96 kbps or claim lossless/Hi-Res.
  const quality = getQueryValue(request.query.quality).toLowerCase();
  if (quality !== "high" && quality !== "320" && quality !== "320kbps") {
    response.status(404).json({ error: "JioSaavn addon only supports 320 kbps AAC; continue with the next provider" });
    return;
  }

  try {
    const song = await getSongDetails(token);
    const encryptedMediaUrl = song?.more_info?.encrypted_media_url;
    if (!song || !encryptedMediaUrl) {
      response.status(404).json({ error: "JioSaavn track or audio source not found" });
      return;
    }
    const url = decryptMediaUrl(encryptedMediaUrl);
    response.setHeader("Cache-Control", "private, max-age=30");
    response.status(200).json({
      url, format: "progressive", codec: "mp4a.40.2", container: "mp4",
      bitrate: 320000, quality: "320 kbps AAC", encrypted: false
    });
  } catch (error) {
    console.error("JioSaavn stream resolution failed:", error instanceof Error ? error.message : "Unknown error");
    response.status(502).json({ error: "JioSaavn stream is temporarily unavailable" });
  }
}
