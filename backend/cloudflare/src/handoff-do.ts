/**
 * HandoffDO — relay pairing Auva Web <-> aplikasi Android (QR 6 karakter).
 *
 * Kontrak (sama persis dengan relay lama di Vercel):
 *   POST {code, payload}   -> simpan payload, balasan {ok:true, code, pending:false, expiresMin:15}
 *   POST {code, reserve}   -> buat entri kosong, balasan {ok:true, code, pending:true, expiresMin:15}
 *   GET  ?code=XXXXXX      -> {code, payload, pending, createdAt} atau 404 bila tidak ada/kedaluwarsa
 *
 * Satu DO per kode pairing (idFromName). Payload disimpan mentah sebagai
 * string JSON di storage SQLite; entri kedaluwarsa dibersihkan oleh alarm.
 * TTL 15 menit — sama seperti relay lama, agar tidak menumpuk data.
 */
import type { Env } from "./env";

const TTL_MS = 15 * 60 * 1000;
const MAX_BODY = 2_000_000;

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}

function cleanCode(raw: string | null | undefined): string | null {
  const code = String(raw ?? "").trim().toUpperCase();
  return /^[A-Z0-9]{6}$/.test(code) ? code : null;
}

export class HandoffDO {
  constructor(private state: DurableObjectState, private env: Env) {}

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const now = Date.now();

    if (request.method === "POST") {
      let body: { code?: unknown; payload?: unknown; reserve?: unknown } | null = null;
      try {
        const text = await request.text();
        if (text.length > MAX_BODY + 4096) return jsonResponse(413, { error: "Payload terlalu besar." });
        body = JSON.parse(text);
      } catch {
        return jsonResponse(400, { error: "JSON tidak valid." });
      }
      const code = cleanCode(typeof body?.code === "string" ? body.code : null);
      if (!code) return jsonResponse(400, { error: "Kode harus 6 karakter (huruf/angka)." });

      if (body?.reserve === true) {
        await this.state.storage.put("entry", { payload: null, at: now });
        await this.state.storage.setAlarm(now + TTL_MS);
        return jsonResponse(200, { ok: true, code, pending: true, expiresMin: 15 });
      }
      const payload = body?.payload;
      if (!payload || typeof payload !== "object" || !Array.isArray((payload as { tracks?: unknown }).tracks)) {
        return jsonResponse(400, { error: "Payload tidak valid." });
      }
      const serialized = JSON.stringify(payload);
      if (serialized.length > MAX_BODY) return jsonResponse(413, { error: "Payload terlalu besar." });
      await this.state.storage.put("entry", { payload: serialized, at: now });
      await this.state.storage.setAlarm(now + TTL_MS);
      return jsonResponse(200, { ok: true, code, pending: false, expiresMin: 15 });
    }

    if (request.method === "GET") {
      const code = cleanCode(url.searchParams.get("code"));
      if (!code) return jsonResponse(400, { error: "Kode tidak valid." });
      const entry = await this.state.storage.get<{ payload: string | null; at: number }>("entry");
      if (!entry || now - entry.at > TTL_MS) {
        return jsonResponse(404, { error: "Kode tidak ditemukan atau kedaluwarsa. Kirim ulang dari aplikasi." });
      }
      let payload: unknown = null;
      if (entry.payload) {
        try { payload = JSON.parse(entry.payload); } catch { payload = null; }
      }
      return jsonResponse(200, { code, payload, pending: !entry.payload, createdAt: entry.at });
    }

    return jsonResponse(405, { error: "Method not allowed" });
  }

  async alarm(): Promise<void> {
    await this.state.storage.deleteAll();
  }
}
