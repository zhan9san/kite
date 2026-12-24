import type { Picture } from "./protocol.ts";

/** The largest picture the phone can fetch; a larger one stays "[image]". */
export const MAX_PICTURE = 10 * 1024 * 1024;
/** Pictures are sent in pieces this large, so replies and pings get through in between. */
export const PICTURE_CHUNK = 128 * 1024;
/** How many bytes of pictures are kept in memory, over all sessions. */
const KEPT_BYTES = 64 * 1024 * 1024;

/** What Android can draw. SVG and anything else is left as "[image]". */
const TYPES = new Set(["image/png", "image/jpeg", "image/gif", "image/webp"]);

/** Reads an image block, or returns undefined when the phone cannot show it. */
export function pictureOf(block: Record<string, unknown>, id: string): { picture: Picture; data: Buffer } | undefined {
  if (block.type !== "image") return undefined;
  const source = block.source as Record<string, unknown> | undefined;
  if (source?.type !== "base64" || typeof source.data !== "string" || typeof source.media_type !== "string") return undefined;
  if (!TYPES.has(source.media_type) || source.data.length > (MAX_PICTURE * 4) / 3 + 4) return undefined;
  const data = Buffer.from(source.data, "base64");
  if (data.length === 0 || data.length > MAX_PICTURE) return undefined;
  return { picture: { id, type: source.media_type, size: data.length }, data };
}

/** The pictures used last, by session and picture ID. One dropped from here is read from the transcript again. */
export class Pictures {
  private readonly kept = new Map<string, Buffer>();
  private bytes = 0;
  private readonly limit: number;

  constructor(limit = KEPT_BYTES) {
    this.limit = limit;
  }

  put(session: string, id: string, data: Buffer): void {
    const key = `${session}/${id}`;
    this.bytes += data.length - (this.kept.get(key)?.length ?? 0);
    this.kept.delete(key);
    this.kept.set(key, data);
    for (const [oldest, old] of this.kept) {
      if (this.bytes <= this.limit || oldest === key) break;
      this.kept.delete(oldest);
      this.bytes -= old.length;
    }
  }

  get(session: string, id: string): Buffer | undefined {
    const key = `${session}/${id}`;
    const data = this.kept.get(key);
    if (data) {
      this.kept.delete(key);
      this.kept.set(key, data);
    }
    return data;
  }
}
