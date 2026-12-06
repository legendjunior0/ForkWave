import type { VercelRequest, VercelResponse } from "@vercel/node";

export function setCors(response: VercelResponse): void {
  response.setHeader("Access-Control-Allow-Origin", "*");
  response.setHeader("Access-Control-Allow-Methods", "GET, OPTIONS");
  response.setHeader("Access-Control-Allow-Headers", "Content-Type, User-Agent");
  response.setHeader("Cache-Control", "no-store");
}

export function handleOptions(request: VercelRequest, response: VercelResponse): boolean {
  if (request.method !== "OPTIONS") return false;
  response.status(204).end();
  return true;
}

export function getQueryValue(value: string | string[] | undefined): string {
  return Array.isArray(value) ? value[0] ?? "" : value ?? "";
}