import { describe, expect, it } from "vitest";
import { toLastWaveTrack } from "../src/jiosaavn.js";

describe("JioSaavn metadata adapter", () => {
  it("maps a song into the LastWave addon track shape", () => {
    const track = toLastWaveTrack({
      id: "source-id",
      title: "Blinding Lights",
      subtitle: "The Weeknd - After Hours",
      type: "song",
      perma_url: "https://www.jiosaavn.com/song/blinding-lights/Fj9GfAxDWUY",
      image: "https://c.saavncdn.com/cover.jpg",
      more_info: {
        album: "After Hours",
        duration: "204",
        artistMap: {
          primary_artists: [{ name: "The Weeknd" }]
        }
      }
    });

    expect(track).toEqual({
      id: "Fj9GfAxDWUY",
      title: "Blinding Lights",
      artist: "The Weeknd",
      album: "After Hours",
      duration: 204,
      format: "m4a",
      audioQuality: "320kbps",
      artworkURL: "https://c.saavncdn.com/cover.jpg"
    });
  });

  it("rejects entries without enough matching metadata", () => {
    expect(toLastWaveTrack({
      title: "Unknown",
      perma_url: "https://www.jiosaavn.com/song/unknown/abc123"
    })).toBeNull();
  });

  it("keeps featured artists without duplicating primary credits", () => {
    const track = toLastWaveTrack({
      title: "Song",
      perma_url: "https://www.jiosaavn.com/song/song/AbCd1234",
      more_info: {
        duration: "180",
        artistMap: {
          primary_artists: [{ name: "Artist A" }],
          featured_artists: [{ name: "Artist B" }, { name: "Artist A" }]
        }
      }
    });

    expect(track?.artist).toBe("Artist A, Artist B");
  });
});