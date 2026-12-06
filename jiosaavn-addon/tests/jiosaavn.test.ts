import forge from "node-forge";
import { describe, expect, it } from "vitest";
import { decryptMediaUrl, rankSearchResults, toLastWaveTrack } from "../src/jiosaavn.js";

const track = (id: string, title: string, artist: string, album = "", duration = 200) => ({
  id, title, artist, album, duration, format: "m4a", audioQuality: "320kbps"
});

describe("JioSaavn metadata adapter", () => {
  it("maps a song into LastWave format and advertises only 320 kbps", () => {
    const result = toLastWaveTrack({
      title: "Blinding Lights", subtitle: "The Weeknd - After Hours", type: "song",
      perma_url: "https://www.jiosaavn.com/song/blinding-lights/Fj9GfAxDWUY",
      image: "https://c.saavncdn.com/cover.jpg",
      more_info: { album: "After Hours", duration: "204", artistMap: { primary_artists: [{ name: "The Weeknd" }] } }
    });
    expect(result?.audioQuality).toBe("320kbps");
    expect(result?.artist).toBe("The Weeknd");
    expect(result?.duration).toBe(204);
  });

  it("rejects entries without adequate metadata", () => {
    expect(toLastWaveTrack({ title: "Unknown", perma_url: "https://www.jiosaavn.com/song/unknown/abc123" })).toBeNull();
  });

  it("decrypts and selects the 320 kbps AAC path only", () => {
    const cipher = forge.cipher.createCipher("DES-ECB", forge.util.createBuffer("38346591"));
    cipher.start({ iv: forge.util.createBuffer("00000000") });
    cipher.update(forge.util.createBuffer("https://aac.saavncdn.com/test_96.mp4"));
    expect(cipher.finish()).toBe(true);
    const encrypted = forge.util.encode64(cipher.output.getBytes());
    expect(decryptMediaUrl(encrypted)).toBe("https://aac.saavncdn.com/test_320.mp4");
  });

  it("ranks the exact requested title and artist above similarly named variants", () => {
    const ranked = rankSearchResults("Blinding Lights The Weeknd", [
      track("live", "Blinding Lights Live", "The Weeknd"),
      track("wrong", "Blinding Light", "The Weeknd"),
      track("exact", "Blinding Lights", "The Weeknd", "After Hours")
    ]);
    expect(ranked[0]?.id).toBe("exact");
    expect(ranked.some((item) => item.id === "live")).toBe(false);
  });

  it("rejects unrelated search results instead of returning a false match", () => {
    expect(rankSearchResults("A very specific unheard song by Artist X", [
      track("unrelated", "Popular Song", "Famous Artist")
    ])).toEqual([]);
  });

  it("does not penalize a requested remix/live version", () => {
    const ranked = rankSearchResults("Song Name Artist Live", [
      track("live", "Song Name Live", "Artist"),
      track("studio", "Song Name", "Artist")
    ]);
    expect(ranked[0]?.id).toBe("live");
  });
});
