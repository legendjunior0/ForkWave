import type { VercelRequest, VercelResponse } from "@vercel/node";
import { handleOptions, setCors } from "../src/http.js";

export default function handler(request: VercelRequest, response: VercelResponse): void {
  setCors(response);
  if (handleOptions(request, response)) return;

  if (request.method !== "GET") {
    response.setHeader("Allow", "GET, OPTIONS");
    response.status(405).json({ error: "Method not allowed" });
    return;
  }

  response.setHeader("Cache-Control", "public, max-age=600, s-maxage=600");
  response.status(200).json({
    id: "dev.forkwave.jiosaavn",
    name: "JioSaavn",
    version: "0.1.0",
    resources: ["search", "stream"]
  });
}