// v1.4.5: surat perintah { set_level: N } (Edit Level Pemain dari admin) ikut diklaim otomatis seperti clear_gear; APK 1.4.5 yang menjalankannya. Tanpa perubahan SQL.
// v1.4.4: aksi wb_public (Bos Dunia baca-saja TANPA login: bos pilihan admin tampil walau belum masuk). v1.4.3: SALDO MENGIKUTI GAME. sync_native_wallet kini menerima event_eyes + seq (nomor urut pengamatan); laporan basi dibuang server sehingga saldo tidak "kembali" ke angka lama. Wajib jalankan SQL GABUNGAN v1_4_3 lebih dulu.
// v1.4.1: report_mail_delivery kini menyiarkan resource "mail_delivery" ke admin (Riwayat Surat berubah otomatis). Tanpa perubahan SQL.
// v1.3.9: aksi BARU report_mail_delivery (APK melaporkan nasib item surat di panel Pesan game; dibaca admin di Riwayat Surat). Tanpa perubahan SQL.
// v1.3.8: tidak ada perubahan logika. Surat berisi item peralatan tetap diklaim server otomatis (atomik, sekali); APK 1.3.8 menaruh item di panel Pesan game dan pemain menekan Klaim sendiri (tidak langsung ke tas).
// v1.3.1: tidak ada perubahan logika (hanya nomor versi cek kesehatan; selaras dengan game-admin v1.3.1 dan SQL GABUNGAN v1_3_1).
// v1.3.3: DAFTAR & MASUK kembali memakai NAMA PENGGUNA + KATA SANDI (aksi register & login). Email + OTP dihapus; tidak perlu secret email. Selebihnya sama dengan v1.3.2.
// v1.2.3: BOS DUNIA damage langsung dari karakter. Aksi baru wb_hit (APK mengirim damage tiap ~1 detik -> HP bos turun seketika; balasan memuat hit_ended/hit_match_id agar bos di game mati bila HP server 0 atau admin mengganti pertarungan). Skor (wb_state) kini hanya Poin peringkat. Wajib jalankan SQL GABUNGAN v1_2_3.
// v1.2.2: wb_realtime kini ikut mengirim matchid (klien memakainya agar HP bos tidak pernah tampak naik). Logika lain sama dengan v1.1.9; wajib jalankan SQL GABUNGAN v1_2_2.
// v1.1.9: Bos Dunia: HP boss regenerasi, statistik/damage per boss dari admin (Centaur, Alchemist, Beholder). Logika JSON tidak berubah; ping kini ikut memeriksa SQL v1_1_9. Wajib jalankan SQL GABUNGAN v1_1_9 lebih dulu.
// v1.1.7: ARENA / Pertandingan Peringkat online (pemain asli + bot). Menambah aksi pv_up, pv_opp, pv_start, pv_top, pv_rec, pv_find. Wajib jalankan SQL GABUNGAN v1_1_7 (BAGIAN 6d) lebih dulu.
// v1.1.4: LOG ERROR otomatis ke tabel game_error_logs (kategori edge_player/auth/database) + aksi report_client_error (laporan crash/error dari APK). Wajib jalankan SQL GABUNGAN v1_1_4 lebih dulu.
// v1.1.3: SALDO INSTAN ke admin. sync_native_wallet = 1 RPC + 1 siaran REST berisi saldo baru. Wajib jalankan SQL GABUNGAN v1_1_3 lebih dulu.
// v1.1.1: batas nama pengguna 3–25 karakter dan kata sandi 4–30 karakter (daftar + masuk).
// v1.1.0: BOS DUNIA. Menambah aksi wb_info, wb_state, wb_start, wb_rank_info, wb_realtime, wb_time, wb_ranks (selebihnya sama dengan v1.0.9,
// termasuk kode hadiah tamu). Wajib jalankan kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_0.sql (BAGIAN 6) lebih dulu.
// v1.0.9: aksi "ping" (cek server) + Kode Hadiah TANPA LOGIN (aksi redeem_code_guest, per device_id) + klaim tamu dipindah ke akun saat Masuk/Daftar,
// sehingga tercatat permanen dan admin bisa melihat siapa yang sudah klaim. Selain itu sama dengan v1.0.7.
// v1.0.7: LOGIN GOOGLE DIHAPUS TOTAL. Pemain masuk dengan Nama Pengguna + Kata Sandi (hash PBKDF2 di tabel
// game_google_player_credentials). Setelah register/login server memberi token sesi bertanda tangan HMAC-SHA256
// yang dikirim game sebagai "Authorization: Bearer <token>". Nama function tetap `google-player` agar URL di APK sama.
// Rahasia penanda tangan token: secret function PLAYER_SESSION_SECRET (opsional); bila kosong dipakai turunan dari SUPABASE_SERVICE_ROLE_KEY.
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SUPABASE_SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const SESSION_SECRET = Deno.env.get("PLAYER_SESSION_SECRET") ?? SUPABASE_SERVICE_ROLE_KEY;
const SESSION_TTL_SECONDS = 180 * 24 * 60 * 60; // 180 hari
const MAX_FAILED_LOGINS = 5;
const LOCK_MINUTES = 5;
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json; charset=utf-8",
};

function json(data: unknown, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: corsHeaders });
}
function fail(message: string, status = 400) { return json({ ok: false, error: message }, status); }
function isObject(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === "object" && !Array.isArray(value);
}

const service = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, {
  auth: { autoRefreshToken: false, persistSession: false },
});


// ---------------- v1.1.4: log error untuk panel admin ----------------
// Tidak pernah menggagalkan permintaan: bila pencatatan gagal (mis. SQL v1_1_4 belum dijalankan) cukup console.error.
async function logError(
  category: string, action: string, message: string, status: number | null,
  extra: { severity?: string; detail?: string; player?: Identity | null; device?: string; version?: string; source?: string } = {},
) {
  try {
    const { error } = await service.rpc("game_log_error", {
      p_category: category,
      p_severity: extra.severity ?? "error",
      p_source: extra.source ?? "google-player",
      p_action: action,
      p_status: status,
      p_message: message,
      p_detail: extra.detail ?? "",
      p_player: extra.player?.player_uuid ?? null,
      p_player_name: extra.player?.name ?? "",
      p_device: extra.device ?? "",
      p_version: extra.version ?? "",
    });
    if (error) console.error("logError gagal:", error.message);
  } catch (e) {
    console.error("logError gagal:", (e as Error).message);
  }
}

function classifyServerError(e: Error & { status?: number }): { category: string; severity: string } | null {
  const status = e.status ?? 400;
  const msg = String(e.message ?? "");
  if (status === 401 || status === 403) return { category: "auth", severity: "warning" };
  if (status >= 500) {
    const db = /database|sql|rpc|relation|column|schema|violates|permission denied|does not exist|pemeriksaan akun/i.test(msg);
    return { category: db ? "database" : "edge_player", severity: "error" };
  }
  if (status === 404) return { category: "edge_player", severity: "warning" };
  // Error tak terduga (bug kode) tidak membawa status; kesalahan input pemain (400) tidak dicatat.
  if (e instanceof TypeError || e instanceof ReferenceError || e instanceof SyntaxError || e instanceof RangeError) {
    return { category: "edge_player", severity: "error" };
  }
  return null;
}

// Laporan dari APK (crash / error game). Hanya untuk pemain yang sudah masuk (sesi valid) agar tabel tidak bisa dibanjiri orang asing.
async function reportClientError(identity: Identity, body: Record<string, unknown>) {
  const kind = body.kind === "crash" ? "crash" : "error";
  const message = typeof body.message === "string" ? body.message.trim().slice(0, 600) : "";
  const detail = typeof body.detail === "string" ? body.detail.slice(0, 40000) : "";
  if (!message && !detail) throw new Error("Laporan kosong.");
  const device = typeof body.device_id === "string" && /^[A-Za-z0-9-]{16,64}$/.test(body.device_id) ? body.device_id : "";
  const version = typeof body.app_version === "string" ? body.app_version.slice(0, 40) : "";
  await logError(kind === "crash" ? "game_crash" : "game_error", String(body.client_action ?? kind).slice(0, 60),
    message || (kind === "crash" ? "Game keluar sendiri" : "Error game"), null,
    { source: "apk", detail, player: identity, device, version, severity: kind === "crash" ? "error" : "warning" });
  return { logged: true };
}

// v1.3.9: APK melaporkan nasib item surat di panel Pesan game (delivered / item_rejected / deferred).
// Hanya mencatat satu baris aktivitas (game_google_activity, action "mail_delivery") - tidak ada perubahan skema SQL.
// Surat harus milik pemain yang login. Admin membaca laporan terbaru per surat di Riwayat Surat.
async function reportMailDelivery(identity: Identity, body: Record<string, unknown>) {
  const mailId = typeof body.mail_id === "string" ? body.mail_id.trim().toLowerCase() : "";
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(mailId)) throw new Error("ID surat tidak valid.");
  const status = typeof body.status === "string" ? body.status : "";
  if (!["delivered", "item_rejected", "deferred"].includes(status)) throw new Error("Status pengiriman tidak valid.");
  const player = await requireData<any>(service.from("game_google_players")
    .select("player_uuid").eq("google_sub", identity.sub).single());
  const mail = await requireData<any>(service.from("game_google_player_mail")
    .select("mail_id").eq("mail_id", mailId).eq("player_uuid", player.player_uuid).maybeSingle());
  if (!mail) throw new Error("Surat tidak ditemukan untuk akun ini.");
  const count = (key: string) => { const n = Number(body[key]); return Number.isInteger(n) && n >= 0 && n <= 9999 ? n : 0; };
  const { error } = await service.from("game_google_activity").insert({
    actor_type: "player", player_uuid: player.player_uuid, actor_email: identity.email, action: "mail_delivery",
    details: {
      mail_id: mailId, status, code: String(body.code ?? "").slice(0, 160),
      done: count("done"), total: count("total"), apk: String(body.apk ?? "").slice(0, 20),
    },
  });
  if (error) throw new Error("Gagal mencatat laporan pengiriman: " + error.message);
  // v1.4.1: siarkan ke dashboard admin supaya kolom Status Riwayat Surat berubah sendiri ("✓ Masuk Pesan game") tanpa Muat ulang.
  // Gagal siaran tidak membatalkan laporan (admin tetap bisa menekan Muat ulang Surat).
  try {
    await broadcastToAdmin("google_player_changed", {
      player_uuid: player.player_uuid, resource: "mail_delivery", mail_id: mailId, status, updated_at: new Date().toISOString(),
    });
  } catch (e) { console.warn("Siaran status surat gagal:", (e as Error).message); }
  return { logged: true };
}

// Identitas pemain yang dipakai semua aksi. `sub` hanyalah kunci internal tabel (akun baru: "local:<uuid>").
type Identity = { sub: string; email: string; email_verified: boolean; name: string; picture: string; player_uuid: string };

function identityFromPlayer(p: Record<string, any>): Identity {
  return {
    sub: String(p.google_sub),
    email: String(p.email),
    email_verified: true,
    name: String(p.nickname ?? p.google_name ?? "Pemain"),
    picture: String(p.avatar_url ?? ""),
    player_uuid: String(p.player_uuid),
  };
}

// ---------------- token sesi (HMAC-SHA256) ----------------
const encoder = new TextEncoder();
function b64url(bytes: Uint8Array): string {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}
function b64urlDecode(text: string): Uint8Array {
  const padded = text.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((text.length + 3) % 4);
  const raw = atob(padded);
  const out = new Uint8Array(raw.length);
  for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
  return out;
}
async function hmacSign(data: string): Promise<string> {
  const key = await crypto.subtle.importKey("raw", encoder.encode("kic-player-session:" + SESSION_SECRET),
    { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return b64url(new Uint8Array(await crypto.subtle.sign("HMAC", key, encoder.encode(data))));
}
function safeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}
async function issueSessionToken(playerUuid: string): Promise<string> {
  const payload = b64url(encoder.encode(JSON.stringify({
    u: playerUuid, e: Math.floor(Date.now() / 1000) + SESSION_TTL_SECONDS, v: 1,
  })));
  return `kic1.${payload}.${await hmacSign("kic1." + payload)}`;
}

async function verifySession(request: Request): Promise<Identity> {
  const header = request.headers.get("Authorization") ?? "";
  const match = header.match(/^Bearer\s+(.+)$/i);
  if (!match) throw Object.assign(new Error("Silakan masuk terlebih dahulu."), { status: 401 });
  const parts = match[1].trim().split(".");
  if (parts.length !== 3 || parts[0] !== "kic1" || parts[1].length > 512) {
    throw Object.assign(new Error("Sesi tidak valid. Silakan masuk kembali."), { status: 401 });
  }
  const expected = await hmacSign("kic1." + parts[1]);
  if (!safeEqual(expected, parts[2])) throw Object.assign(new Error("Sesi tidak valid. Silakan masuk kembali."), { status: 401 });
  let claims: { u?: unknown; e?: unknown };
  try { claims = JSON.parse(new TextDecoder().decode(b64urlDecode(parts[1]))); }
  catch (_) { throw Object.assign(new Error("Sesi tidak valid. Silakan masuk kembali."), { status: 401 }); }
  if (typeof claims.u !== "string" || typeof claims.e !== "number" || claims.e <= Math.floor(Date.now() / 1000)) {
    throw Object.assign(new Error("Sesi sudah berakhir. Silakan masuk kembali."), { status: 401 });
  }
  const { data, error } = await service.from("game_google_players")
    .select("player_uuid,google_sub,email,nickname,google_name,avatar_url,profile_completed")
    .eq("player_uuid", claims.u).maybeSingle();
  if (error) throw new Error("Pemeriksaan akun pemain gagal.");
  if (!data || !(data as any).profile_completed) {
    throw Object.assign(new Error("Akun tidak ditemukan. Silakan masuk kembali."), { status: 401 });
  }
  return identityFromPlayer(data as Record<string, any>);
}

async function requireData<T = unknown>(query: PromiseLike<{ data: T | null; error: { message: string } | null }>): Promise<T> {
  const { data, error } = await query;
  if (error) throw Object.assign(new Error(error.message), { status: 500 });
  return data as T;
}

async function loadWallet(playerUuid: string) {
  const economy = await requireData<any>(service.from("game_google_player_economy").upsert({
    player_uuid: playerUuid,
  }, { onConflict: "player_uuid", ignoreDuplicates: true }).select("*").maybeSingle());
  return economy || await requireData<any>(service.from("game_google_player_economy").select("*").eq("player_uuid", playerUuid).single());
}

// Profil + saldo akun yang sedang masuk (token sesi sudah diverifikasi).
async function bootstrap(identity: Identity) {
  const profile = await requireData<any>(service.from("game_google_players")
    .update({ last_seen_at: new Date().toISOString(), updated_at: new Date().toISOString() })
    .eq("player_uuid", identity.player_uuid).select("*").single());
  return { profile, economy: await loadWallet(identity.player_uuid) };
}

const PASSWORD_ITERATIONS = 100_000;
function toHex(bytes: Uint8Array) { return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join(""); }
function fromHex(hex: string) {
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  return out;
}
async function hashPassword(password: string, salt: Uint8Array, iterations = PASSWORD_ITERATIONS) {
  const key = await crypto.subtle.importKey("raw", encoder.encode(password), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt, iterations }, key, 256);
  return toHex(new Uint8Array(bits));
}

function readCredentials(body: Record<string, unknown>) {
  const nickname = typeof body.nickname === "string" ? body.nickname.trim() : "";
  if (nickname.length < 3 || nickname.length > 25) throw new Error("Nama pengguna harus terdiri dari 3–25 karakter.");
  if (!/^[\p{L}\p{N} _.-]+$/u.test(nickname)) throw new Error("Nama pengguna hanya boleh memakai huruf, angka, spasi, titik, garis bawah, atau tanda hubung.");
  const password = typeof body.password === "string" ? body.password : "";
  if (password.length < 4 || password.length > 30) throw new Error("Kata sandi harus 4–30 karakter.");
  return { nickname, password };
}
const escapeLike = (text: string) => text.replace(/[\\%_]/g, "\\$&");

// Daftar akun baru: nama pengguna unik (tanpa membedakan huruf besar/kecil) + kata sandi.
async function registerPlayer(body: Record<string, unknown>) {
  const { nickname, password } = readCredentials(body);
  const taken = await requireData<any>(service.from("game_google_players").select("player_uuid")
    .ilike("nickname", escapeLike(nickname)).maybeSingle());
  if (taken) throw new Error("Nama pengguna sudah dipakai. Pilih nama lain.");

  const uid = crypto.randomUUID();
  let player: any;
  try {
    player = await requireData<any>(service.from("game_google_players").insert({
      google_sub: `local:${uid}`,
      email: `pemain-${uid}@akun.dtp.local`,
      email_verified: true,
      google_name: nickname,
      avatar_url: "",
      nickname,
      profile_completed: true,
      last_seen_at: new Date().toISOString(),
    }).select("*").single());
  } catch (e) {
    if (/duplicate key|nickname_ci_uq/i.test((e as Error).message)) throw new Error("Nama pengguna sudah dipakai. Pilih nama lain.");
    throw e;
  }
  try {
    // Kata sandi tidak pernah disimpan polos: hanya hash PBKDF2-SHA256 + salt acak, di tabel khusus service_role.
    const salt = crypto.getRandomValues(new Uint8Array(16));
    await requireData<any>(service.from("game_google_player_credentials").insert({
      player_uuid: player.player_uuid,
      password_hash: await hashPassword(password, salt),
      password_salt: toHex(salt),
      password_iterations: PASSWORD_ITERATIONS,
    }).select("player_uuid").single());
  } catch (e) {
    await service.from("game_google_players").delete().eq("player_uuid", player.player_uuid);
    throw e;
  }
  const economy = await loadWallet(player.player_uuid);
  return { player, result: { token: await issueSessionToken(player.player_uuid), profile: player, economy } };
}

// Masuk: nama pengguna + kata sandi. Pesan salah dibuat sama agar nama pengguna tidak bisa ditebak.
async function loginPlayer(body: Record<string, unknown>) {
  if (typeof body.nickname === "string" && body.nickname.includes("@")) return await loginWithDeviceSecret(body); // v1.3.0
  const nickname = typeof body.nickname === "string" ? body.nickname.trim() : "";
  const password = typeof body.password === "string" ? body.password : "";
  if (nickname.length < 3 || nickname.length > 25 || password.length < 4 || password.length > 30) {
    throw Object.assign(new Error("Nama pengguna atau kata sandi salah."), { status: 401 });
  }
  const wrong = () => Object.assign(new Error("Nama pengguna atau kata sandi salah."), { status: 401 });
  const player = await requireData<any>(service.from("game_google_players").select("*")
    .ilike("nickname", escapeLike(nickname)).eq("profile_completed", true).maybeSingle());
  if (!player) {
    await hashPassword(password, new Uint8Array(16)); // samakan waktu respons
    throw wrong();
  }
  const cred = await requireData<any>(service.from("game_google_player_credentials").select("*")
    .eq("player_uuid", player.player_uuid).maybeSingle());
  if (!cred) throw wrong();
  if (cred.locked_until && Date.parse(cred.locked_until) > Date.now()) {
    throw Object.assign(new Error(`Terlalu banyak percobaan salah. Coba lagi dalam ${LOCK_MINUTES} menit.`), { status: 429 });
  }
  const hash = await hashPassword(password, fromHex(String(cred.password_salt)), Number(cred.password_iterations) || PASSWORD_ITERATIONS);
  if (!safeEqual(hash, String(cred.password_hash))) {
    const failed = Number(cred.failed_attempts ?? 0) + 1;
    const lock = failed >= MAX_FAILED_LOGINS;
    await service.from("game_google_player_credentials").update({
      failed_attempts: lock ? 0 : failed,
      locked_until: lock ? new Date(Date.now() + LOCK_MINUTES * 60_000).toISOString() : null,
    }).eq("player_uuid", player.player_uuid);
    throw wrong();
  }
  if (cred.failed_attempts || cred.locked_until) {
    await service.from("game_google_player_credentials").update({ failed_attempts: 0, locked_until: null })
      .eq("player_uuid", player.player_uuid);
  }
  const economy = await loadWallet(player.player_uuid);
  return { player, result: { token: await issueSessionToken(player.player_uuid), profile: player, economy } };
}


// =====================================================================
// v1.3.0: DAFTAR & MASUK dengan EMAIL + KODE OTP (menggantikan Nama Pengguna + Kata Sandi untuk akun baru).
// Alur: otp_request(email) -> kode 6 digit dikirim ke email -> email_verify(email, code[, nickname]).
//  - Email belum terdaftar  -> akun dibuat (nickname wajib, unik). Email sudah terdaftar -> masuk.
//  - OTP: hash HMAC (tidak disimpan polos), berlaku 10 menit, sekali pakai, maks 5 salah, jeda kirim ulang 60 detik,
//    maks 5 kiriman/jam/email (diatur fungsi SQL game_email_otp_issue / game_email_otp_verify, atomik).
//  - Setelah verifikasi server memberi device_secret acak (hanya hash SHA-256 disimpan). APK menyimpannya terenkripsi
//    dan memakainya untuk masuk ulang otomatis lewat aksi `login` (nickname=email, password=device_secret) tanpa OTP baru.
//  - Akun lama (Nama Pengguna + Kata Sandi) tetap bisa masuk; daftar akun baru dengan sandi dinonaktifkan.
// Rahasia function (Supabase -> Edge Functions -> Secrets):
//   BREVO_API_KEY   (atau RESEND_API_KEY)   MAIL_FROM_EMAIL   MAIL_FROM_NAME (opsional)   MAIL_PROVIDER (opsional: brevo|resend)
// =====================================================================
const OTP_TTL_SECONDS = 600;
const MAX_DEVICE_SECRETS = 10;
const BREVO_API_KEY = Deno.env.get("BREVO_API_KEY") ?? "";
const RESEND_API_KEY = Deno.env.get("RESEND_API_KEY") ?? "";
const MAIL_FROM_EMAIL = Deno.env.get("MAIL_FROM_EMAIL") ?? "";
const MAIL_FROM_NAME = Deno.env.get("MAIL_FROM_NAME") ?? "Kingdom In Chaos DTP";
const MAIL_PROVIDER = (Deno.env.get("MAIL_PROVIDER") ?? (BREVO_API_KEY ? "brevo" : RESEND_API_KEY ? "resend" : "")).toLowerCase();

function normalizeEmail(value: unknown): string {
  const email = typeof value === "string" ? value.trim().toLowerCase() : "";
  if (email.length < 5 || email.length > 254 || !/^[a-z0-9._%+'-]+@[a-z0-9-]+(\.[a-z0-9-]+)*\.[a-z]{2,}$/.test(email)) {
    throw new Error("Masukkan alamat email yang valid.");
  }
  return email;
}
function readNickname(value: unknown): string {
  const nickname = typeof value === "string" ? value.trim() : "";
  if (nickname.length < 3 || nickname.length > 25) throw new Error("Nama panggilan harus terdiri dari 3–25 karakter.");
  if (!/^[\p{L}\p{N} _.-]+$/u.test(nickname)) throw new Error("Nama panggilan hanya boleh memakai huruf, angka, spasi, titik, garis bawah, atau tanda hubung.");
  return nickname;
}
function randomOtp(): string {
  const buf = new Uint32Array(1);
  const limit = Math.floor(0x100000000 / 1_000_000) * 1_000_000; // buang bias modulo
  do { crypto.getRandomValues(buf); } while (buf[0] >= limit);
  return String(buf[0] % 1_000_000).padStart(6, "0");
}
async function otpHash(email: string, code: string): Promise<string> {
  const key = await crypto.subtle.importKey("raw", encoder.encode("kic-email-otp:" + SESSION_SECRET),
    { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return toHex(new Uint8Array(await crypto.subtle.sign("HMAC", key, encoder.encode(`${email}|${code}`))));
}
async function sha256Hex(text: string): Promise<string> {
  return toHex(new Uint8Array(await crypto.subtle.digest("SHA-256", encoder.encode(text))));
}

async function sendOtpEmail(email: string, code: string) {
  if (!MAIL_PROVIDER || !MAIL_FROM_EMAIL) {
    throw Object.assign(new Error("Pengiriman email belum dikonfigurasi di server. Hubungi admin."), { status: 503 });
  }
  const subject = `Kode masuk ${code} — Kingdom In Chaos DTP`;
  const html = `<div style="font-family:Arial,sans-serif;max-width:420px;margin:auto;padding:20px;border:1px solid #e0c9a0;border-radius:12px;background:#fff8ea">`
    + `<h2 style="margin:0 0 8px;color:#7a1f2e">Kingdom In Chaos DTP</h2>`
    + `<p style="margin:0 0 12px;color:#333">Kode OTP kamu:</p>`
    + `<p style="font-size:34px;letter-spacing:8px;font-weight:700;margin:0 0 12px;color:#222">${code}</p>`
    + `<p style="margin:0;color:#555;font-size:13px">Berlaku ${OTP_TTL_SECONDS / 60} menit dan hanya sekali pakai. Jangan bagikan kode ini kepada siapa pun, termasuk admin. Abaikan email ini bila kamu tidak memintanya.</p></div>`;
  const text = `Kode OTP Kingdom In Chaos DTP: ${code}\nBerlaku ${OTP_TTL_SECONDS / 60} menit, sekali pakai. Jangan bagikan kode ini kepada siapa pun.`;
  let response: Response;
  if (MAIL_PROVIDER === "brevo") {
    response = await fetch("https://api.brevo.com/v3/smtp/email", {
      method: "POST",
      headers: { "api-key": BREVO_API_KEY, "content-type": "application/json", accept: "application/json" },
      body: JSON.stringify({ sender: { name: MAIL_FROM_NAME, email: MAIL_FROM_EMAIL }, to: [{ email }], subject, htmlContent: html, textContent: text }),
    });
  } else if (MAIL_PROVIDER === "resend") {
    response = await fetch("https://api.resend.com/emails", {
      method: "POST",
      headers: { authorization: `Bearer ${RESEND_API_KEY}`, "content-type": "application/json" },
      body: JSON.stringify({ from: `${MAIL_FROM_NAME} <${MAIL_FROM_EMAIL}>`, to: [email], subject, html, text }),
    });
  } else {
    throw Object.assign(new Error("MAIL_PROVIDER tidak dikenal (pakai brevo atau resend)."), { status: 503 });
  }
  if (!response.ok) {
    const detail = (await response.text().catch(() => "")).slice(0, 400);
    console.error(`Kirim email OTP gagal (${MAIL_PROVIDER} HTTP ${response.status}):`, detail);
    throw Object.assign(new Error("Email kode OTP gagal dikirim. Coba lagi beberapa saat lagi."), { status: 502, detail: `${MAIL_PROVIDER} HTTP ${response.status}: ${detail}` });
  }
}

async function findEmailPlayer(email: string) {
  return await requireData<any>(service.from("game_google_players").select("*").eq("google_sub", `email:${email}`).maybeSingle());
}

// Langkah 1: kirim kode OTP ke email. Balasan memberi tahu apakah email baru (UI perlu meminta nama panggilan).
async function otpRequest(body: Record<string, unknown>) {
  const email = normalizeEmail(body.email);
  const player = await findEmailPlayer(email);
  const code = randomOtp();
  const issued = await requireData<string>(service.rpc("game_email_otp_issue", {
    p_email: email, p_code_hash: await otpHash(email, code), p_ttl_seconds: OTP_TTL_SECONDS,
  }));
  if (issued === "cooldown") throw Object.assign(new Error("Tunggu 60 detik sebelum meminta kode baru."), { status: 429 });
  if (issued === "hourly") throw Object.assign(new Error("Terlalu banyak permintaan kode untuk email ini. Coba lagi dalam 1 jam."), { status: 429 });
  try {
    await sendOtpEmail(email, code);
  } catch (e) {
    await service.rpc("game_email_otp_revoke", { p_email: email }); // gagal kirim: jangan kunci jeda 60 detik
    throw e;
  }
  return { sent: true, is_new: !player, cooldown_seconds: 60, expires_in: OTP_TTL_SECONDS };
}

async function issueDeviceSecret(playerUuid: string, deviceId: string): Promise<string> {
  const secret = toHex(crypto.getRandomValues(new Uint8Array(32)));
  await requireData<any>(service.from("game_player_device_secrets").insert({
    secret_hash: await sha256Hex(secret), player_uuid: playerUuid, device_id: deviceId,
  }).select("secret_hash").single());
  // simpan hanya perangkat terbaru
  const { data: rows } = await service.from("game_player_device_secrets").select("secret_hash")
    .eq("player_uuid", playerUuid).order("last_used_at", { ascending: false });
  const extra = (rows ?? []).slice(MAX_DEVICE_SECRETS).map((r: any) => r.secret_hash);
  if (extra.length) await service.from("game_player_device_secrets").delete().in("secret_hash", extra);
  return secret;
}

// Langkah 2: verifikasi OTP -> masuk (email sudah terdaftar) atau daftar (email baru, nickname wajib).
async function emailVerify(body: Record<string, unknown>) {
  const email = normalizeEmail(body.email);
  const code = typeof body.code === "string" ? body.code.trim() : "";
  if (!/^\d{6}$/.test(code)) throw new Error("Kode OTP harus 6 digit angka.");
  const deviceId = typeof body.device_id === "string" && /^[A-Za-z0-9-]{16,64}$/.test(body.device_id) ? body.device_id : "";
  let player = await findEmailPlayer(email);
  const isNew = !player;
  let nickname = "";
  if (isNew) {
    nickname = readNickname(body.nickname); // diperiksa SEBELUM OTP dipakai, agar kode tidak hangus karena nama salah/terpakai
    const taken = await requireData<any>(service.from("game_google_players").select("player_uuid")
      .ilike("nickname", escapeLike(nickname)).maybeSingle());
    if (taken) throw new Error("Nama panggilan sudah dipakai. Pilih nama lain.");
  }
  const verdict = await requireData<string>(service.rpc("game_email_otp_verify", { p_email: email, p_code_hash: await otpHash(email, code) }));
  if (verdict === "none") throw Object.assign(new Error("Belum ada kode untuk email ini. Minta kode terlebih dahulu."), { status: 401 });
  if (verdict === "expired") throw Object.assign(new Error("Kode OTP sudah kedaluwarsa. Minta kode baru."), { status: 401 });
  if (verdict === "locked") throw Object.assign(new Error("Terlalu banyak kode salah. Minta kode baru."), { status: 429 });
  if (verdict !== "ok") throw Object.assign(new Error("Kode OTP salah."), { status: 401 });

  if (isNew) {
    try {
      player = await requireData<any>(service.from("game_google_players").insert({
        google_sub: `email:${email}`, email, email_verified: true, google_name: nickname, avatar_url: "",
        nickname, profile_completed: true, last_seen_at: new Date().toISOString(),
      }).select("*").single());
    } catch (e) {
      const dbMessage = String((e as { dbDetail?: string }).dbDetail ?? (e as Error).message);
      if (/duplicate key|nickname_ci_uq/i.test(dbMessage)) throw new Error("Nama panggilan sudah dipakai. Minta kode baru lalu pilih nama lain.");
      throw e;
    }
  } else {
    await service.from("game_google_players").update({ last_seen_at: new Date().toISOString(), email_verified: true })
      .eq("player_uuid", player.player_uuid);
  }
  const deviceSecret = await issueDeviceSecret(String(player.player_uuid), deviceId);
  const economy = await loadWallet(player.player_uuid);
  return { player, result: { token: await issueSessionToken(player.player_uuid), profile: player, economy, device_secret: deviceSecret, is_new: isNew } };
}

// Masuk ulang otomatis oleh APK: nickname = email, password = device_secret hasil email_verify.
async function loginWithDeviceSecret(body: Record<string, unknown>) {
  const wrong = () => Object.assign(new Error("Sesi perangkat tidak berlaku. Masuk ulang dengan email dan kode OTP."), { status: 401 });
  let email: string;
  try { email = normalizeEmail(body.nickname); } catch { throw wrong(); }
  const secret = typeof body.password === "string" ? body.password : "";
  if (!/^[0-9a-f]{64}$/.test(secret)) throw wrong();
  const player = await findEmailPlayer(email);
  if (!player) throw wrong();
  const hash = await sha256Hex(secret);
  const row = await requireData<any>(service.from("game_player_device_secrets").select("secret_hash,player_uuid")
    .eq("secret_hash", hash).eq("player_uuid", player.player_uuid).maybeSingle());
  if (!row) throw wrong();
  await service.from("game_player_device_secrets").update({ last_used_at: new Date().toISOString() }).eq("secret_hash", hash);
  const economy = await loadWallet(player.player_uuid);
  return { player, result: { token: await issueSessionToken(player.player_uuid), profile: player, economy } };
}

// Ubah nama panggilan dari popup nama panggilan game (hanya pemain yang sudah masuk).
async function setNickname(identity: Identity, body: Record<string, unknown>) {
  const nickname = readNickname(body.nickname);
  const taken = await requireData<any>(service.from("game_google_players").select("player_uuid")
    .ilike("nickname", escapeLike(nickname)).neq("player_uuid", identity.player_uuid).maybeSingle());
  if (taken) throw new Error("Nama panggilan sudah dipakai. Pilih nama lain.");
  const row = await requireData<any>(service.from("game_google_players")
    .update({ nickname, google_name: nickname, updated_at: new Date().toISOString() })
    .eq("player_uuid", identity.player_uuid).select("*").single());
  await notifyAdminDashboard(identityFromPlayer(row), "bootstrap");
  return { profile: row };
}

async function getPlayerInbox(identity: Identity) {
  const player = await requireData<any>(service.from("game_google_players")
    .select("player_uuid,email").eq("google_sub", identity.sub).single());
  const messages = await requireData<any[]>(service.from("game_google_player_mail")
    .select("mail_id,subject,message,reward_config,created_at,expires_at,claimed_at,claim_result,admin_name")
    .eq("player_uuid", player.player_uuid)
    .order("created_at", { ascending: false }).limit(100));
  return { messages };
}

async function claimPlayerMail(identity: Identity, body: Record<string, unknown>) {
  const mailId = typeof body.mail_id === "string" ? body.mail_id.trim() : "";
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(mailId)) {
    throw new Error("ID surat tidak valid.");
  }
  return await requireData<any>(service.rpc("game_google_claim_player_mail", {
    p_google_sub: identity.sub,
    p_mail_id: mailId,
  }));
}

// v1.1.3: SALDO INSTAN. Satu panggilan RPC (game_google_sync_wallet) mengerjakan semuanya, lalu saldo baru
// langsung disiarkan ke admin lewat REST broadcast (1 permintaan HTTP) beserta angkanya, sehingga admin cukup
// menempelkan saldo ke barisnya tanpa mengambil ulang seluruh daftar pemain. Hanya pemain yang sudah login
// (sesi valid + akun terdaftar) yang diikuti; tamu tidak pernah sampai ke sini.
async function broadcastToAdmin(event: string, payload: Record<string, unknown>): Promise<boolean> {
  try {
    const res = await fetch(`${SUPABASE_URL}/realtime/v1/api/broadcast`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        apikey: SUPABASE_SERVICE_ROLE_KEY,
        Authorization: `Bearer ${SUPABASE_SERVICE_ROLE_KEY}`,
      },
      body: JSON.stringify({ messages: [{ topic: "google-admin-dashboard", event, payload, private: false }] }),
    });
    if (res.ok) { await res.arrayBuffer().catch(() => null); return true; }
    console.warn("REST broadcast ditolak:", res.status, await res.text().catch(() => ""));
  } catch (error) {
    console.warn("REST broadcast gagal:", error);
  }
  // Cadangan: jalur channel lama (lebih lambat, tetapi tetap sampai).
  const channel = service.channel("google-admin-dashboard");
  try {
    return (await channel.send({ type: "broadcast", event, payload })) === "ok";
  } catch (error) {
    console.warn("Broadcast cadangan gagal:", error);
    return false;
  } finally {
    try { await service.removeChannel(channel); } catch (_) { }
  }
}

async function syncNativeWallet(identity: Identity, body: Record<string, unknown>) {
  const integer = (key: string, max = 2147483647) => {
    const value = Number(body[key]);
    if (!Number.isSafeInteger(value) || value < 0 || value > max) throw new Error(`Saldo native ${key} tidak valid.`);
    return value;
  };
  const coins = integer("coins");
  const crystals = integer("crystals");
  const goblinCoins = integer("goblin_coins");
  const meat = integer("meat", 24);
  // v1.4.3: Mata Event (opsional untuk APK lama) + nomor urut pengamatan (server membuang laporan yang lebih tua).
  const eyes = body.event_eyes === undefined || body.event_eyes === null ? null : integer("event_eyes");
  const seqRaw = Number(body.seq);
  const seq = Number.isSafeInteger(seqRaw) && seqRaw > 0 ? seqRaw : null;

  const rpc = await service.rpc("game_google_sync_wallet", {
    p_google_sub: identity.sub, p_coins: coins, p_crystals: crystals, p_goblin: goblinCoins, p_meat: meat,
    p_eyes: eyes, p_seq: seq,
  });
  if (rpc.error) {
    if (/does not exist|Could not find the function|schema cache/i.test(rpc.error.message)) {
      throw new Error("SQL v1.4.3 belum dijalankan di Supabase (fungsi game_google_sync_wallet tidak ada).");
    }
    throw Object.assign(new Error(rpc.error.message), { status: /belum terdaftar/i.test(rpc.error.message) ? 403 : 400 });
  }
  const r = rpc.data as { player_uuid: string; changed: boolean; notify: boolean; last_seen_at: string; wallet: Record<string, unknown>; stale?: boolean };
  let broadcast = false;
  if (r.notify) {
    broadcast = await broadcastToAdmin("google_player_changed", {
      player_uuid: r.player_uuid, resource: "wallet", wallet: r.wallet, last_seen_at: r.last_seen_at,
      changed: r.changed, updated_at: r.last_seen_at,
    });
  }
  return { native_wallet: r.wallet, authoritative: false, changed: r.changed, notify: r.notify, stale: r.stale === true, broadcast };
}

// v17.14.20: hadiah admin masuk otomatis. Layar Surat dihapus di v17.14.19, jadi server sendiri mengklaim
// surat berhadiah milik pemain (kredit ke saldo server lewat RPC yang sama), lalu mengembalikan SEMUA klaim
// (surat + kode hadiah) agar APK memasukkannya ke saldo native game. APK menjaga anti-ganda lewat claim_id.
async function pullRewards(identity: Identity) {
  const player = await requireData<any>(service.from("game_google_players")
    .select("player_uuid,email").eq("google_sub", identity.sub).single());

  const pending = await requireData<any[]>(service.from("game_google_player_mail")
    .select("mail_id,reward_config,expires_at").eq("player_uuid", player.player_uuid)
    .is("claimed_at", null).order("created_at", { ascending: true }).limit(25));
  let autoClaimed = 0;
  const failed: string[] = [];
  // v1.2.4: surat admin TIDAK lagi diklaim otomatis; pemain menekan Klaim di kotak Pesan (action claim_mail).
  const AUTO_CLAIM_MAIL = false;
  // v1.2.6: KHUSUS surat berisi item peralatan (Cincin/Kalung/Jubah Universal dll.) diklaim server otomatis (atomik, sekali).
  // Alasan bug: sebelumnya item baru masuk setelah pemain membuka kotak Surat buatan dan menekan Klaim, sehingga panel
  // "Pesan" bawaan game tetap kosong. Sekarang APK menerima klaimnya tiap ~1 detik dan menaruh item di panel Pesan game.
  const AUTO_CLAIM_GEAR_MAIL = true;
  for (const mail of pending) {
    if (mail.expires_at && Date.parse(mail.expires_at) <= Date.now()) continue;
    const reward = isObject(mail.reward_config) ? mail.reward_config : {};
    // v1.1.2: surat berisi item peralatan (gear) juga harus diklaim, bukan hanya yang bernilai angka > 0.
    const hasGear = (Array.isArray((reward as Record<string, unknown>).gear) && ((reward as Record<string, unknown>).gear as unknown[]).length > 0)
      || Number((reward as Record<string, unknown>).clear_gear) === 1 // v1.3.2: perintah hapus perlengkapan juga diklaim otomatis
      || Number((reward as Record<string, unknown>).set_level) >= 1; // v1.4.5: perintah ubah level hero juga diklaim otomatis
    if (!hasGear && !Object.entries(reward).some(([k, v]) => k !== "gear" && Number(v) > 0)) continue; // surat tanpa hadiah: tidak perlu klaim
    // v1.2.6: surat tanpa item peralatan tetap manual (tombol Klaim) selama AUTO_CLAIM_MAIL=false.
    if (!hasGear && !AUTO_CLAIM_MAIL) continue;
    if (hasGear && !AUTO_CLAIM_GEAR_MAIL && !AUTO_CLAIM_MAIL) continue;
    try {
      await requireData<any>(service.rpc("game_google_claim_player_mail", {
        p_google_sub: identity.sub, p_mail_id: mail.mail_id,
      }));
      autoClaimed++;
      const { error } = await service.from("game_google_activity").insert({
        actor_type: "player", player_uuid: player.player_uuid, actor_email: identity.email,
        action: "mail_claimed", details: { mail_id: mail.mail_id, reward_config: reward, auto: true },
      });
      if (error) console.warn("Auto-claim activity log failed:", error.message);
    } catch (error) {
      failed.push(`${mail.mail_id}: ${(error as Error).message}`);
    }
  }

  const mails = await requireData<any[]>(service.from("game_google_player_mail")
    .select("mail_id,reward_config,claim_result,claimed_at").eq("player_uuid", player.player_uuid)
    .not("claimed_at", "is", null).order("claimed_at", { ascending: false }).limit(100));
  const codes = await requireData<any[]>(service.from("game_reward_code_claims")
    .select("claim_id,reward_applied,claimed_at").eq("player_uuid", player.player_uuid)
    .eq("native_credit", true).order("claimed_at", { ascending: false }).limit(100));
  const claims = [
    ...mails.map((m) => ({ claim_id: m.mail_id, source: "mail", rewards: m.claim_result ?? m.reward_config, claimed_at: m.claimed_at })),
    ...codes.map((c) => ({ claim_id: c.claim_id, source: "code", rewards: c.reward_applied, claimed_at: c.claimed_at })),
  ];
  return { claims, auto_claimed: autoClaimed, failed };
}

// v17.14.21: pastikan jawaban redeem_code SELALU membawa { claim: { claim_id, code, rewards } }.
async function ensureClaimPayload(identity: Identity, code: string, redeemed: any) {
  const base = isObject(redeemed) ? redeemed : {};
  const existing = (base as any).claim;
  if (isObject(existing) && isObject((existing as any).rewards) && (existing as any).claim_id) return base;
  const { data: player } = await service.from("game_google_players")
    .select("player_uuid").eq("google_sub", identity.sub).maybeSingle();
  const { data: codeRow } = await service.from("game_reward_codes")
    .select("code_id,reward_config").eq("code", code).maybeSingle();
  if (!player || !codeRow) return base;
  const { data: claimRow } = await service.from("game_reward_code_claims")
    .select("claim_id,reward_applied").eq("player_uuid", (player as any).player_uuid)
    .eq("code_id", (codeRow as any).code_id).maybeSingle();
  if (!claimRow) return base;
  const rewards = isObject((claimRow as any).reward_applied) && Object.keys((claimRow as any).reward_applied).length > 0
    ? (claimRow as any).reward_applied : (codeRow as any).reward_config;
  return { ...(base as Record<string, unknown>), claim: { claim_id: (claimRow as any).claim_id, code, rewards } };
}

// ---------------- v1.0.9: Kode Hadiah tamu (tanpa login) ----------------
const DEVICE_ID_RE = /^[A-Za-z0-9-]{16,64}$/;
function readDeviceId(body: Record<string, unknown>): string | null {
  const id = typeof body.device_id === "string" ? body.device_id.trim() : "";
  return DEVICE_ID_RE.test(id) ? id : null;
}

// Tukar kode tanpa akun. Server hanya memvalidasi kode & mencatat klaim per perangkat; APK memasukkan hadiah ke game.
async function redeemCodeGuest(body: Record<string, unknown>) {
  const deviceId = readDeviceId(body);
  if (!deviceId) throw new Error("ID perangkat tidak valid. Perbarui aplikasi lalu coba lagi.");
  const code = typeof body.code === "string" ? body.code.trim().toUpperCase() : "";
  if (!/^[A-Z0-9-]{4,40}$/.test(code)) throw new Error("Format kode hadiah tidak valid.");
  const redeemed = await requireData<any>(service.rpc("game_guest_redeem_reward_code", { p_device_id: deviceId, p_code: code }));
  // Catatan: klaim tamu dicatat di tabel game_reward_code_claims (bukan game_google_activity, yang wajib punya player_uuid).
  return redeemed;
}

// Setelah Masuk/Daftar: pindahkan klaim tamu perangkat ini ke akun. Kegagalan di sini tidak boleh menggagalkan login.
async function attachGuestClaims(playerUuid: string, body: Record<string, unknown>) {
  const deviceId = readDeviceId(body);
  if (!deviceId) return null;
  try {
    const { data, error } = await service.rpc("game_attach_guest_claims", { p_player_uuid: playerUuid, p_device_id: deviceId });
    if (error) { console.warn("attach guest claims failed:", error.message); return null; }
    return data;
  } catch (e) {
    console.warn("attach guest claims failed:", (e as Error).message);
    return null;
  }
}

// Catat device_id pada klaim akun (agar perangkat yang sama tidak bisa menukar ulang kode itu sebagai tamu).
async function stampClaimDevice(claimId: unknown, body: Record<string, unknown>) {
  const deviceId = readDeviceId(body);
  if (!deviceId || typeof claimId !== "string") return;
  const { error } = await service.from("game_reward_code_claims").update({ device_id: deviceId })
    .eq("claim_id", claimId).is("device_id", null);
  if (error) console.warn("stamp claim device failed:", error.message);
}

async function notifyAdminDashboard(identity: Identity, resource: string) {
  const { data: player, error } = await service.from("game_google_players")
    .select("player_uuid,email").eq("google_sub", identity.sub).maybeSingle();
  if (error || !player) return false;
  const now = new Date().toISOString();
  // Perbarui last_seen pada setiap permintaan bersesi. Detak jantung saldo native tiap 10 detik
  // membuat dashboard admin selalu melihat status pemain terbaru.
  const { error: profileRefreshError } = await service.from("game_google_players").update({
    email: identity.email,
    email_verified: identity.email_verified,
    google_name: identity.name,
    avatar_url: identity.picture,
    last_seen_at: now,
    updated_at: now,
  }).eq("player_uuid", player.player_uuid);
  if (profileRefreshError) console.warn("Player profile refresh failed:", profileRefreshError.message);
  const activityActions: Record<string, string> = {
    bootstrap: "google_login", complete_profile: "profile_completed",
    buy_meat: "meat_purchased", consume_meat: "meat_consumed",
    redeem_code: "reward_code_claimed", claim_mail: "mail_claimed",
  };
  const activity = activityActions[resource];
  if (activity) {
    const { error: activityError } = await service.from("game_google_activity").insert({
      actor_type: "player", player_uuid: player.player_uuid, actor_email: identity.email,
      action: activity, details: { source_action: resource },
    });
    if (activityError) console.warn("Player activity log failed:", activityError.message);
  }
  const channel = service.channel("google-admin-dashboard");
  try {
    return (await channel.send({
      type: "broadcast",
      event: "google_player_changed",
      payload: { player_uuid: player.player_uuid, resource, updated_at: now },
    })) === "ok";
  } catch (error) {
    console.warn("Player admin broadcast failed:", error);
    return false;
  } finally {
    try { await service.removeChannel(channel); } catch (_) { }
  }
}

// ---------------- v17.14.17: jalur baca Boss Gua & Event Shop untuk pemain ----------------
// Sebelumnya game memanggil RPC lewat sesi Supabase Auth lama. Sesi itu tidak ada lagi setelah
// sesi Supabase Auth, sehingga perintah admin tidak pernah terbaca game. Aksi di bawah hanya
// BACA (tidak mengubah apa pun) dan sengaja tidak memicu notifyAdminDashboard supaya polling
// berkala dari game tidak membanjiri tabel aktivitas / broadcast admin.
async function requireKnownPlayer(identity: Identity) {
  const { data, error } = await service.from("game_google_players")
    .select("player_uuid").eq("google_sub", identity.sub).maybeSingle();
  if (error) throw new Error("Pemeriksaan akun pemain gagal.");
  if (!data) throw Object.assign(new Error("Akun belum terdaftar sebagai pemain. Masuk ulang lewat tombol LOGIN di game."), { status: 403 });
  return data as { player_uuid: string };
}

async function getCaveBossForPlayer(identity: Identity) {
  await requireKnownPlayer(identity);
  // get_active_cave_boss() tidak bergantung pada auth.uid() dan sudah di-grant ke service_role.
  const { data, error } = await service.rpc("get_active_cave_boss");
  if (error) {
    console.error("get_active_cave_boss failed:", error.message);
    throw new Error("Data Boss Gua belum tersedia di server. Jalankan SQL v16 di Supabase.");
  }
  return data ?? { active: false };
}

async function getEventStoreForPlayer(identity: Identity) {
  const player = await requireKnownPlayer(identity);
  const { data, error } = await service.rpc("game_google_active_event_store", { p_player_uuid: player.player_uuid });
  if (error) {
    console.error("game_google_active_event_store failed:", error.message);
    throw new Error("Data Event Shop belum tersedia di server. Jalankan SQL v17.14.17 di Supabase.");
  }
  return data ?? { active: false, items: [] };
}

// ---------------- v1.1.0: BOS DUNIA (World Boss) ----------------
// Game memanggil 7 alamat /ph/boss/*.php milik pengembang asli (sudah mati). Sejak APK v1.1.0 alamat itu dialihkan ke
// server lokal di dalam APK, yang meneruskan ke aksi wb_* di bawah. Setiap aksi mengembalikan JSON PERSIS seperti yang
// dibaca game (kunci, tipe angka, dan batas nilai diambil dari bongkaran libgame.so: NetworkManager::onGetWorldBoss*).
// <<WB-JSON-BEGIN>>
const INT32_MAX = 2147483647;
function wbInt(value: unknown, min = 0): number {
  const n = Math.floor(Number(value));
  if (!Number.isFinite(n)) return min;
  return Math.max(min, Math.min(INT32_MAX, n));
}
function wbStr(value: unknown, fallback: string): string {
  const text = typeof value === "string" ? value.trim() : "";
  return text.length > 0 ? text : fallback;
}
type WbBonus = { start: number; end: number; type: number; count: number };
function wbBonuses(raw: unknown): WbBonus[] {
  if (!Array.isArray(raw)) return [];
  const out: WbBonus[] = [];
  for (const item of raw.slice(0, 20)) {
    if (!item || typeof item !== "object") continue;
    const r = item as Record<string, unknown>;
    const type = wbInt(r.type, 1);
    if (type < 1 || type > 4) continue; // game hanya mengenal tipe hadiah 1..4
    out.push({ start: wbInt(r.start, 0), end: wbInt(r.end, 0), type, count: wbInt(r.count, 0) });
  }
  return out;
}
function wbPutBonuses(out: Record<string, unknown>, settings: Record<string, unknown>) {
  const bonuses = wbBonuses(settings.rank_bonus);
  out.lastblood = { type: wbInt(settings.lastblood_type, 1), count: wbInt(settings.lastblood_count, 0) };
  out.bonus_size = bonuses.length;
  bonuses.forEach((b, i) => { out[`bonus${i}`] = b; });
}
// Daftar peringkat -> kunci prefix0, prefix1, ... {name,region,score,rank}. Game menolak name kosong, score<0, rank<=0.
function wbPutRankList(out: Record<string, unknown>, sizeKey: string, prefix: string, rows: unknown) {
  const list = Array.isArray(rows) ? rows : [];
  const clean: Record<string, unknown>[] = [];
  for (const row of list.slice(0, 20)) {
    if (!row || typeof row !== "object") continue;
    const r = row as Record<string, unknown>;
    const rank = wbInt(r.rank, 0);
    if (rank <= 0) continue;
    clean.push({ name: wbStr(r.name, "Pemain"), region: wbStr(r.region, "ID"), score: wbInt(r.score, 0), rank });
  }
  out[sizeKey] = clean.length;
  clean.forEach((c, i) => { out[`${prefix}${i}`] = c; });
}
function wbState(v: Record<string, any>): number {
  // Catatan bug yang sudah diperbaiki: wbInt(x, 2) berarti "batas bawah 2", sehingga status 1 selalu menjadi 2.
  const s = Math.floor(Number(v.state));
  return s >= 1 && s <= 3 ? s : 2; // game hanya memproses status 1, 2, 3
}
function wbBossTime(v: Record<string, any>): number {
  return wbState(v) === 1 ? wbInt(v.time, 0) : 0;
}
// world_boss_info_v16.php
function wbInfoJson(v: Record<string, any>) {
  const out: Record<string, unknown> = {
    status: wbState(v), boss_name: wbStr(v.boss_name, "alchemist"), require_version: 0, time: wbInt(v.time, 1),
  };
  wbPutBonuses(out, v.settings ?? {});
  return out;
}
// world_boss_state_info_v16.php (juga dipakai untuk mengirim skor)
function wbStateJson(v: Record<string, any>) {
  const st = (v.settings ?? {}) as Record<string, unknown>;
  const out: Record<string, unknown> = {
    status: wbState(v),
    total_hp: wbInt(v.total_hp, 1), cur_hp: wbInt(v.cur_hp, 0),
    attack: wbInt(v.attack, 1), armor: wbInt(v.armor, 0),
    matchid: wbInt(v.match_id, 0),
    get_rt_data_interval: String(wbInt(st.rt_interval_seconds, 1)),
    damage_factor: String(Number(st.damage_factor) > 0 ? Number(st.damage_factor) : 1),
    boss_time: wbBossTime(v), wait_time: 0, total_wait_time: wbInt(st.attack_cooldown_seconds, 0),
    myrank: wbInt(v.my_rank, 0), myscore: wbInt(v.my_score, 0),
  };
  const lb = v.last_blood as Record<string, unknown> | null;
  if (lb && typeof lb === "object") {
    out.lb_name = wbStr(lb.name, "Pemain"); out.lb_region = wbStr(lb.region, "ID"); out.lb_uid = wbInt(lb.uid, 0);
  }
  wbPutRankList(out, "related_rank_size", "rrank", v.related);
  wbPutRankList(out, "top_rank_size", "trank", v.top);
  return out;
}
// start_world_boss_battle.php
function wbStartJson(v: Record<string, any>) {
  return {
    status: wbState(v), wait_time: wbInt(v.wait_time, 0), total_wait_time: wbInt(v.total_wait_time, 0),
    boss_time: wbBossTime(v), cur_hp: wbInt(v.cur_hp, 0),
    uvryid: typeof v.ticket === "string" ? v.ticket : "",
  };
}
// world_boss_rank_info.php  (status 0 = peringkat terkunci, >0 = id pertarungan)
function wbRankInfoJson(v: Record<string, any>) {
  const matchId = wbInt(v.match_id, 0);
  const out: Record<string, unknown> = {
    status: matchId > 0 ? matchId : 0, myrank: wbInt(v.my_rank, 0), myscore: wbInt(v.my_score, 0),
  };
  const lb = v.last_blood as Record<string, unknown> | null;
  if (lb && typeof lb === "object") {
    out.lb_name = wbStr(lb.name, "Pemain"); out.lb_region = wbStr(lb.region, "ID"); out.lb_uid = wbInt(lb.uid, 0);
  }
  wbPutRankList(out, "top_rank_size", "trank", v.top);
  return out;
}
// realtime_data.php (HP + peringkat langsung; juga dibaca sebagai "cur hp" saja)
function wbRealtimeJson(v: Record<string, any>) {
  const out: Record<string, unknown> = {
    status: wbState(v), cur_hp: wbInt(v.cur_hp, 0), boss_time: wbBossTime(v), myrank: wbInt(v.my_rank, 0),
    matchid: wbInt(v.match_id, 0),
  };
  wbPutRankList(out, "related_rank_size", "rrank", v.related);
  wbPutRankList(out, "top_rank_size", "trank", v.top);
  return out;
}
// realtime_bosstime.php : status 1 = bertarung (time = sisa waktu), 2/3 = istirahat (time = menuju pertarungan berikut)
function wbTimeJson(v: Record<string, any>) {
  return { status: wbState(v), time: wbInt(v.time, 1) };
}
// world_boss_ranks.php : status 0 = sukses; result = "idPertarungan_peringkat_skor" (kelipatan 3, dipisah "_")
function wbRanksJson(past: unknown, settings: Record<string, unknown>) {
  const parts: string[] = [];
  for (const row of (Array.isArray(past) ? past : []).slice(0, 20)) {
    const r = row as Record<string, unknown>;
    const id = wbInt(r.match_id, 0), rank = wbInt(r.rank, 0);
    if (id <= 0 || rank <= 0) continue;
    parts.push(String(id), String(rank), String(wbInt(r.score, 0)));
  }
  const out: Record<string, unknown> = { status: 0, result: parts.join("_") };
  wbPutBonuses(out, settings);
  return out;
}
function wbParseMatchIds(raw: unknown): number[] {
  if (typeof raw !== "string") return [];
  const ids = raw.split(/[,;|_]/).map((t) => parseInt(t.split(":")[0], 10)).filter((n) => Number.isFinite(n) && n > 0);
  return Array.from(new Set(ids)).slice(0, 30);
}
// <<WB-JSON-END>>

async function wbCall(fn: string, args: Record<string, unknown>) {
  const { data, error } = await service.rpc(fn, args);
  if (error) {
    console.error(`${fn} failed:`, error.message);
    throw new Error("Data Bos Dunia belum tersedia di server. Jalankan SQL v1.1.0 (BAGIAN 4B) di Supabase.");
  }
  return (data ?? {}) as Record<string, any>;
}

async function worldBossAction(identity: Identity, action: string, body: Record<string, unknown>) {
  const player = await requireKnownPlayer(identity);
  const me = { p_player: player.player_uuid };
  if (action === "wb_info") return wbInfoJson(await wbCall("game_wb_view", me));
  if (action === "wb_time") return wbTimeJson(await wbCall("game_wb_view", me));
  if (action === "wb_realtime") return wbRealtimeJson(await wbCall("game_wb_view", me));
  if (action === "wb_rank_info") return wbRankInfoJson(await wbCall("game_wb_view", me));
  if (action === "wb_start") return wbStartJson(await wbCall("game_wb_start", me));
  if (action === "wb_state") {
    // score >= 1 + uvryid sah = kirim skor pertarungan; selain itu hanya membaca keadaan boss.
    const score = Math.floor(Number(body.score));
    const ticket = typeof body.uvryid === "string" ? body.uvryid.trim().slice(0, 64) : "";
    if (Number.isFinite(score) && score > 0 && /^[0-9a-f]{32}$/.test(ticket)) {
      return wbStateJson(await wbCall("game_wb_submit", { ...me, p_ticket: ticket, p_score: Math.min(score, INT32_MAX) }));
    }
    return wbStateJson(await wbCall("game_wb_view", me));
  }
  if (action === "wb_hit") {
    // v1.2.3: damage langsung dari karakter. damage = jumlah sejak kiriman terakhir (0 = hanya membaca keadaan).
    const ticket = typeof body.uvryid === "string" ? body.uvryid.trim().slice(0, 64) : "";
    const raw = Math.floor(Number(body.damage));
    const damage = Number.isFinite(raw) && raw > 0 ? Math.min(raw, 2000000000) : 0;
    if (!/^[0-9a-f]{32}$/.test(ticket)) throw Object.assign(new Error("Tiket pertarungan tidak valid."), { status: 400 });
    const isFinal = body.final === true || body.final === "true" || body.final === 1 || body.final === "1";
    const v = await wbCall("game_wb_hit", { ...me, p_ticket: ticket, p_damage: damage, p_final: isFinal });
    const curHp = wbInt(v.cur_hp, 0), totalHp = wbInt(v.total_hp, 1);
    return {
      // final_pct = sisa HP bos dalam persen setelah damage terakhir (bos mati langsung = 0; tersisa 67% = 67).
      final_pct: curHp <= 0 ? 0 : Math.min(100, Math.round((curHp / Math.max(1, totalHp)) * 10000) / 100), final: isFinal,
      status: wbState(v), cur_hp: curHp, total_hp: totalHp, matchid: wbInt(v.match_id, 0),
      hit_match_id: wbInt(v.hit_match_id, 0), hit_applied: wbInt(v.hit_applied, 0), hit_ended: v.hit_ended === true,
    };
  }
  if (action === "wb_ranks") {
    const ids = wbParseMatchIds(body.matchids);
    const view = await wbCall("game_wb_view", me);
    const past = ids.length ? await wbCall("game_wb_past_ranks", { ...me, p_match_ids: ids }) : [];
    return wbRanksJson(past, (view.settings ?? {}) as Record<string, unknown>);
  }
  throw Object.assign(new Error("Aksi Bos Dunia tidak dikenal."), { status: 404 });
}

// ---------------- v1.1.7: ARENA (Pertandingan Peringkat online: pemain asli + bot) ----------------
// Game memanggil 7 alamat /ph/boss/pvp/*.php milik pengembang asli (sudah mati). Sejak APK v1.1.7 alamat itu dialihkan ke
// server lokal di APK, yang meneruskan ke aksi pv_* di bawah (badan POST multipart diteruskan apa adanya sebagai base64).
// Format JSON diambil dari bongkaran libgame.so (NetworkManager::onGetOpponentInfoHttpResponse, onStartPvpHttpResponse,
// onGetPvpTopRankHttpResponse, onGetPvpPkUserInfoHttpResponse, onGetBattleRecordsHttpResponse).
// <<PV-JSON-BEGIN>>
const PV_INT_MAX = 2147483647;

function pvInt(value: unknown, min = 0): number {
  const n = Math.floor(Number(value));
  if (!Number.isFinite(n)) return min;
  return Math.max(min, Math.min(PV_INT_MAX, n));
}

// MD5 murni TypeScript (WebCrypto tidak menyediakan MD5 di semua runtime). Hasil = hex huruf kecil, sama dengan MD5String game.
function pvMd5(data: Uint8Array): string {
  const S = [7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
    4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21];
  const K: number[] = [];
  for (let i = 0; i < 64; i++) K.push(Math.floor(Math.abs(Math.sin(i + 1)) * 4294967296) >>> 0);
  const len = data.length;
  const blocks = ((len + 8) >>> 6) + 1;
  const buf = new Uint8Array(blocks * 64);
  buf.set(data);
  buf[len] = 0x80;
  const bitsLow = (len << 3) >>> 0;
  const bitsHigh = Math.floor(len / 0x20000000) >>> 0;
  const end = blocks * 64 - 8;
  for (let i = 0; i < 4; i++) {
    buf[end + i] = (bitsLow >>> (8 * i)) & 0xff;
    buf[end + 4 + i] = (bitsHigh >>> (8 * i)) & 0xff;
  }
  let a0 = 0x67452301, b0 = 0xefcdab89, c0 = 0x98badcfe, d0 = 0x10325476;
  const M = new Array<number>(16);
  for (let blk = 0; blk < blocks; blk++) {
    const off = blk * 64;
    for (let j = 0; j < 16; j++) {
      const p = off + j * 4;
      M[j] = (buf[p] | (buf[p + 1] << 8) | (buf[p + 2] << 16) | (buf[p + 3] << 24)) >>> 0;
    }
    let A = a0, B = b0, C = c0, D = d0;
    for (let i = 0; i < 64; i++) {
      let F: number, g: number;
      if (i < 16) { F = (B & C) | (~B & D); g = i; }
      else if (i < 32) { F = (D & B) | (~D & C); g = (5 * i + 1) % 16; }
      else if (i < 48) { F = B ^ C ^ D; g = (3 * i + 5) % 16; }
      else { F = C ^ (B | ~D); g = (7 * i) % 16; }
      F = (F + A + K[i] + M[g]) >>> 0;
      A = D; D = C; C = B;
      B = (B + (((F << S[i]) | (F >>> (32 - S[i]))) >>> 0)) >>> 0;
    }
    a0 = (a0 + A) >>> 0; b0 = (b0 + B) >>> 0; c0 = (c0 + C) >>> 0; d0 = (d0 + D) >>> 0;
  }
  let hex = "";
  for (const word of [a0, b0, c0, d0]) {
    for (let i = 0; i < 4; i++) hex += ((word >>> (8 * i)) & 0xff).toString(16).padStart(2, "0");
  }
  return hex;
}

function pvB64Encode(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i += 0x8000) binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(binary);
}

function pvB64Decode(text: string): Uint8Array {
  const binary = atob(text);
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) out[i] = binary.charCodeAt(i);
  return out;
}

type PvPart = { name: string; filename: string | null; data: Uint8Array };

function pvIndexOf(hay: Uint8Array, needle: Uint8Array, from: number, to = hay.length): number {
  const last = to - needle.length;
  outer: for (let i = Math.max(from, 0); i <= last; i++) {
    for (let j = 0; j < needle.length; j++) if (hay[i + j] !== needle[j]) continue outer;
    return i;
  }
  return -1;
}

// Parser multipart/form-data per byte (data biner tidak boleh dilewatkan lewat string UTF-8).
function pvParseMultipart(contentType: string, body: Uint8Array): PvPart[] {
  const m = /boundary=(?:"([^"]+)"|([^;\s]+))/i.exec(contentType || "");
  if (!m) return [];
  const enc = new TextEncoder();
  const delim = enc.encode("--" + (m[1] ?? m[2]));
  const crlf2 = enc.encode("\r\n\r\n");
  const lf2 = enc.encode("\n\n");
  const parts: PvPart[] = [];
  let pos = pvIndexOf(body, delim, 0);
  while (pos >= 0) {
    let start = pos + delim.length;
    if (body[start] === 45 && body[start + 1] === 45) break; // penutup "--"
    if (body[start] === 13 && body[start + 1] === 10) start += 2;
    else if (body[start] === 10) start += 1;
    const next = pvIndexOf(body, delim, start);
    if (next < 0) break;
    let end = next;
    if (end - 2 >= start && body[end - 2] === 13 && body[end - 1] === 10) end -= 2;
    else if (end - 1 >= start && body[end - 1] === 10) end -= 1;
    let sep = pvIndexOf(body, crlf2, start, end);
    let sepLen = 4;
    if (sep < 0) { sep = pvIndexOf(body, lf2, start, end); sepLen = 2; }
    if (sep >= 0) {
      const head = new TextDecoder().decode(body.subarray(start, sep));
      const nameMatch = /[; ]name="([^"]*)"/i.exec(head);
      const fileMatch = /filename="([^"]*)"/i.exec(head);
      parts.push({ name: nameMatch ? nameMatch[1] : "", filename: fileMatch ? fileMatch[1] : null, data: body.slice(sep + sepLen, end) });
    }
    pos = next;
  }
  return parts;
}

// Kolom form: parameter query + bagian multipart berupa teks pendek (bukan berkas).
function pvForm(parts: PvPart[], query: Record<string, unknown>): Record<string, string> {
  const fields: Record<string, string> = {};
  for (const [key, value] of Object.entries(query)) {
    if (key === "body_b64" || key === "content_type") continue;
    if (typeof value === "string" || typeof value === "number") fields[key] = String(value);
  }
  for (const part of parts) {
    if (part.filename === null && part.data.length <= 4096 && part.name) fields[part.name] = new TextDecoder().decode(part.data);
  }
  return fields;
}

// Buffer tim = bagian yang MD5-nya sama dengan kolom md5 (kunci nama bagian tidak perlu diketahui). Cadangan: bagian berkas terbesar.
function pvPickTeam(parts: PvPart[], md5Field: string): Uint8Array | null {
  const want = (md5Field || "").trim().toLowerCase();
  if (want) {
    for (const part of parts) if (part.data.length > 0 && pvMd5(part.data) === want) return part.data;
  }
  let best: Uint8Array | null = null;
  for (const part of parts) {
    if (part.filename !== null || part.data.length > 64) {
      if (!best || part.data.length > best.length) best = part.data;
    }
  }
  return best;
}

function pvStr(value: unknown, fallback: string): string {
  const text = typeof value === "string" ? value.trim() : "";
  return text.length > 0 ? text : fallback;
}

// get_opponent_info_2: persis kunci yang dibaca game. Game selalu menampilkan 3 lawan (info0..info2).
function pvOpponentsJson(ov: Record<string, any>, awardTs: number): Record<string, unknown> {
  const opps: Array<Record<string, any>> = Array.isArray(ov.opponents) ? ov.opponents.slice(0, 3) : [];
  if (opps.length < 3) throw new Error("Daftar lawan Arena kurang dari 3 (cek tabel game_arena_bots di SQL v1.1.7).");
  const out: Record<string, unknown> = {
    status: 0,
    size: opps.length,
    myinfo: { honor: pvInt(ov.honor), rank: pvInt(ov.rank, 1), count: pvInt(ov.count), win: pvInt(ov.win) },
    ts: pvInt(ov.ts), battle_count: pvInt(ov.battle_count), score: pvInt(ov.score), time: pvInt(ov.time),
    daily_total_count: pvInt(ov.daily_total), daily_remain_count: pvInt(ov.daily_remain), ticket: pvInt(ov.ticket),
    chanceToBuyTickets: 0, require_version: pvInt(ov.require_version),
    ctime: Math.floor(Date.now() / 1000),
    award: { ts: awardTs, rank: 0, type: 1, count: 0 },
  };
  opps.forEach((o, i) => {
    out["info" + i] = { honor: pvInt(o.honor), rank: pvInt(o.rank, 1), uid: pvInt(o.uid, 1), img: pvInt(o.img, 1), name: pvStr(o.name, "Pemain") };
  });
  return out;
}

// start_pvp_battle: game memotong [panjang JSON][JSON][buffer tim lawan] dan membandingkan md5 buffer. Java menyusun bingkainya
// (framed=true). status: 0 = berhasil, 1 = jatah habis (time), selain itu galat.
function pvStartPayload(r: Record<string, any>): Record<string, unknown> {
  const status = Math.floor(Number(r.status));
  if (status === 0) {
    const b64 = typeof r.team_b64 === "string" ? r.team_b64 : "";
    const team = b64 ? pvB64Decode(b64) : new Uint8Array(0);
    if (team.length === 0) return { json: { status: -1 }, framed: true };
    return {
      json: {
        status: 0, btime: pvInt(r.battle_seconds, 10), time: 0, rank: pvInt(r.opp_rank, 1), honor: pvInt(r.opp_honor),
        bofct: "1", bamfct: "1", bl_factor: "1", skopfct: "1", verifyid: String(r.verify_id ?? ""), md5: pvMd5(team),
      },
      buffer_b64: b64,
      framed: true,
    };
  }
  if (status === 1) return { json: { status: 1, time: pvInt(r.time) }, framed: true };
  return { json: { status: -1 }, framed: true };
}

function pvTopJson(list: unknown): Record<string, unknown> {
  const rows: Array<Record<string, any>> = Array.isArray(list) ? list.slice(0, 100) : [];
  const out: Record<string, unknown> = { count: rows.length };
  rows.forEach((o, i) => {
    out["r" + i] = { uid: pvInt(o.uid, 1), honor: pvInt(o.honor), win: pvInt(o.win), img: pvInt(o.img, 1), name: pvStr(o.name, "Pemain") };
  });
  return out;
}

// search_user: status 0 = ditemukan, 1 = tidak ditemukan.
function pvFindJson(r: Record<string, any>): Record<string, unknown> {
  if (!r || r.found !== true) return { status: 1 };
  return { status: 0, uid: pvInt(r.uid, 1), name: pvStr(r.name, "Pemain"), image: pvInt(r.img, 1) };
}
// <<PV-JSON-END>>

async function pvCall(fn: string, args: Record<string, unknown>) {
  const { data, error } = await service.rpc(fn, args);
  if (error) {
    console.error(`${fn} failed:`, error.message);
    throw new Error("Data Arena belum tersedia di server. Jalankan SQL v1.1.7 (BAGIAN 6d) di Supabase.");
  }
  return (data ?? {}) as any;
}

async function arenaAction(identity: Identity, action: string, body: Record<string, unknown>) {
  const player = await requireKnownPlayer(identity);
  const me = player.player_uuid;
  const b64 = typeof body.body_b64 === "string" ? body.body_b64 : "";
  const contentType = typeof body.content_type === "string" ? body.content_type : "";
  const raw = b64 ? pvB64Decode(b64) : new Uint8Array(0);
  const parts = raw.length ? pvParseMultipart(contentType, raw) : [];
  const fields = pvForm(parts, body);

  if (action === "pv_up" || action === "pv_opp") {
    // Tim pemain (bila dikirim): bagian multipart ber-MD5 sama dengan kolom md5; bila bukan multipart, seluruh badan.
    let team: Uint8Array | null = parts.length ? pvPickTeam(parts, fields.md5 ?? "") : null;
    if (!team && raw.length && (fields.md5 ?? "").toLowerCase() === pvMd5(raw)) team = raw;
    // Laporan hasil duel: hanya bila game menyertakan tiket (vid) DAN hasil jelas (iw = 1 menang / 0 kalah).
    const vid = (fields.vid ?? "").trim().toLowerCase();
    const iw = fields.iw === undefined || fields.iw === "" ? NaN : Number(fields.iw);
    if (/^[0-9a-f]{32}$/.test(vid) && (iw === 0 || iw === 1)) {
      await pvCall("game_arena_finish", { p_player: me, p_verify: vid, p_won: iw === 1, p_seconds: pvInt(fields.bts) });
    }
    const ov = await pvCall("game_arena_overview", {
      p_player: me, p_team_b64: team ? pvB64Encode(team) : null, p_team_md5: team ? pvMd5(team) : null,
      p_pass_level: pvInt(fields.passLevel), p_score: 0,
    });
    if (action === "pv_up") return { status: 0 };
    return pvOpponentsJson(ov, pvInt(fields.awardts));
  }
  if (action === "pv_start") {
    const r = await pvCall("game_arena_start", { p_player: me, p_opp_uid: pvInt(fields.oppoUid), p_opp_honor: null });
    return pvStartPayload(r);
  }
  if (action === "pv_top") return pvTopJson(await pvCall("game_arena_top", { p_limit: 20 }));
  if (action === "pv_find") return pvFindJson(await pvCall("game_arena_find", { p_uid: pvInt(fields.uid) }));
  if (action === "pv_rec") return { count: 0 }; // riwayat belum diisi: format kolom "br%d" belum terbukti dari bongkaran
  throw Object.assign(new Error("Aksi Arena tidak dikenal."), { status: 404 });
}

Deno.serve(async (request: Request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return fail("Method not allowed", 405);
  let who: Identity | null = null;
  let actionName = "";
  try {
    if (!SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) throw new Error("Konfigurasi server database belum lengkap.");
    const body = await request.json().catch(() => ({}));
    if (!isObject(body)) return fail("Request body tidak valid.");
    const action = String(body.action ?? "");
    actionName = action;

    // Aksi tanpa sesi: daftar & masuk. Hasilnya berisi token sesi untuk permintaan berikutnya.
    if (action === "register" || action === "login") {
      const done = action === "register" ? await registerPlayer(body) : await loginPlayer(body);
      // v1.0.9: klaim kode hadiah yang dibuat saat belum masuk dipindahkan ke akun ini (tersimpan permanen).
      const attached = await attachGuestClaims(String(done.player.player_uuid), body);
      await notifyAdminDashboard(identityFromPlayer(done.player), action === "register" ? "complete_profile" : "bootstrap");
      return json({ ok: true, data: { ...done.result, guest_claims: attached } });
    }
    // v1.0.9: cek kesehatan server tanpa sesi. Buka lewat tombol "Test" di Supabase atau curl; harus ok:true.
    if (action === "ping") {
      const checks: Record<string, string> = {};
      for (const table of ["game_google_players", "game_google_player_credentials", "game_google_player_economy", "game_google_player_mail", "game_reward_codes", "game_reward_code_claims", "game_wb_settings", "game_wb_matches", "game_wb_scores", "game_wb_tickets", "game_error_logs", "game_arena_settings", "game_arena_players", "game_arena_bots", "game_arena_battles"]) {
        const { error } = await service.from(table).select("*", { head: true, count: "exact" }).limit(1);
        checks[table] = error ? `GAGAL: ${error.message}` : "ok";
      }
      const { error: colError } = await service.from("game_google_player_credentials").select("failed_attempts,locked_until").limit(1);
      checks["credentials.failed_attempts/locked_until"] = colError ? `GAGAL: ${colError.message}` : "ok";
      const { error: guestColError } = await service.from("game_reward_code_claims").select("device_id,guest,attached_at").limit(1);
      checks["claims.device_id/guest/attached_at"] = guestColError ? `GAGAL: ${guestColError.message}` : "ok";
      // v1.1.0: pastikan fungsi Bos Dunia ada (uuid nol tidak punya data, tetapi fungsi harus bisa dipanggil).
      const { error: wbError } = await service.rpc("game_wb_view", { p_player: "00000000-0000-0000-0000-000000000000" });
      checks["fungsi game_wb_view"] = wbError ? `GAGAL: ${wbError.message}` : "ok";
      // v1.1.9: kolom regenerasi boss + fungsi pemulihan HP (SQL v1_1_9, BAGIAN 6g).
      const { error: regenColError } = await service.from("game_wb_boss_stats").select("boss_name,regen_per_sec,damage_factor").limit(1);
      checks["boss_stats.regen_per_sec/damage_factor"] = regenColError ? `GAGAL: ${regenColError.message}` : "ok";
      const { error: regenFnError } = await service.rpc("game_wb_apply_regen");
      checks["fungsi game_wb_apply_regen"] = regenFnError ? `GAGAL: ${regenFnError.message}` : "ok";
      // v1.2.3: damage langsung Bos Dunia (SQL v1_2_3, BAGIAN 6k). Tiket kosong = hanya membaca, tidak mengubah apa pun.
      const { error: wbHitError } = await service.rpc("game_wb_hit", { p_player: "00000000-0000-0000-0000-000000000000", p_ticket: "", p_damage: 0 });
      checks["fungsi game_wb_hit"] = wbHitError ? `GAGAL: ${wbHitError.message}` : "ok";
      // v1.1.7: pastikan fungsi Arena ada (hanya membaca papan peringkat).
      const { error: pvError } = await service.rpc("game_arena_top", { p_limit: 1 });
      checks["fungsi game_arena_top"] = pvError ? `GAGAL: ${pvError.message}` : "ok";
      const allOk = Object.values(checks).every((v) => v === "ok");
      return json({ ok: allOk, data: { version: "1.3.9-lapor-pengiriman+1.3.8-pesan-klaim+1.3.3-login-password+1.2.3-bos+1.1.7-arena", login: "nama pengguna + kata sandi", guest_code: true, bos_dunia: "wb_*", arena: "pv_*", checks } }, allOk ? 200 : 500);
    }
    // v1.0.9: Kode Hadiah boleh dipakai TANPA login.
    if (action === "redeem_code_guest") {
      return json({ ok: true, data: await redeemCodeGuest(body) });
    }

    // v1.4.4: Bos Dunia BACA-SAJA tanpa login. Layar Tantangan Bos kini menampilkan bos yang dipilih admin walau pemain belum masuk
    // (dulu tanpa login selalu "Alchemist"). Hanya info/waktu/keadaan; tidak mengubah apa pun, tidak butuh akun.
    if (action === "wb_public") {
      const sub = String(body.wb ?? "");
      const nobody = { p_player: "00000000-0000-0000-0000-000000000000" };
      const view = async () => await wbCall("game_wb_view", nobody);
      let data: unknown;
      if (sub === "wb_info") data = wbInfoJson(await view());
      else if (sub === "wb_time") data = wbTimeJson(await view());
      else if (sub === "wb_realtime") data = wbRealtimeJson(await view());
      else if (sub === "wb_rank_info") data = wbRankInfoJson(await view());
      else if (sub === "wb_state") data = wbStateJson(await view());
      else return fail("Aksi Bos Dunia publik tidak dikenal.", 404);
      return json({ ok: true, data });
    }

    const identity = await verifySession(request);
    who = identity;
    let data: unknown;
    // v17.14.17: aksi baca-saja tidak memperbarui last_seen / tidak membroadcast ke dashboard.
    let readOnlyPoll = false;

    if (action === "bootstrap") {
      data = await bootstrap(identity);
    } else if (action === "get_state") {
      data = await requireData<any>(service.rpc("game_google_player_state", { p_google_sub: identity.sub }));
    } else if (action === "buy_meat") {
      const amount = Number(body.amount);
      if (!Number.isInteger(amount) || amount < 1 || amount > 24) throw new Error("Jumlah daging harus 1–24.");
      data = await requireData<any>(service.rpc("game_google_buy_meat", { p_google_sub: identity.sub, p_amount: amount }));
    } else if (action === "consume_meat") {
      data = await requireData<any>(service.rpc("game_google_consume_meat", { p_google_sub: identity.sub }));
    } else if (action === "redeem_code") {
      const code = typeof body.code === "string" ? body.code.trim().toUpperCase() : "";
      if (!/^[A-Z0-9-]{4,40}$/.test(code)) throw new Error("Format kode hadiah tidak valid.");
      const redeemed = await requireData<any>(service.rpc("game_google_redeem_reward_code", { p_google_sub: identity.sub, p_code: code }));
      // v17.14.21: APK memasukkan hadiah ke saldo game dari objek `claim`. Bila SQL di Supabase masih versi lama
      // (RPC tidak mengembalikan `claim`), ambil klaim yang baru saja dibuat agar hadiah tetap masuk ke game.
      data = await ensureClaimPayload(identity, code, redeemed);
      await stampClaimDevice((data as any)?.claim?.claim_id, body);
    } else if (action === "get_code_claims") {
      // v17.14.19: klaim kode hadiah terbaru yang hadiahnya harus masuk ke saldo native (pemulihan).
      const player = await requireData<any>(service.from("game_google_players")
        .select("player_uuid").eq("google_sub", identity.sub).single());
      const claims = await requireData<any[]>(service.from("game_reward_code_claims")
        .select("claim_id, reward_applied, claimed_at").eq("player_uuid", player.player_uuid)
        .eq("native_credit", true).order("claimed_at", { ascending: false }).limit(100));
      data = { claims };
      readOnlyPoll = true;
    } else if (action === "pull_rewards") {
      const pulled = await pullRewards(identity);
      data = pulled;
      // Hanya memicu dashboard admin bila ada surat yang baru diklaim; polling kosong tetap senyap.
      readOnlyPoll = pulled.auto_claimed === 0;
    } else if (action === "report_mail_delivery") {
      data = await reportMailDelivery(identity, body);
      readOnlyPoll = true; // laporan status bukan aktivitas pemain (tidak memicu siaran ke dashboard)
    } else if (action === "get_mail") {
      data = await getPlayerInbox(identity);
    } else if (action === "claim_mail") {
      data = await claimPlayerMail(identity, body);
    } else if (action === "sync_native_wallet") {
      data = await syncNativeWallet(identity, body);
      readOnlyPoll = true; // v1.1.3: siaran admin sudah dikirim di dalam syncNativeWallet (tanpa query tambahan).
    } else if (action === "report_client_error") {
      data = await reportClientError(identity, body);
      readOnlyPoll = true; // laporan error tidak dianggap aktivitas pemain
    } else if (action === "get_cave_boss") {
      data = await getCaveBossForPlayer(identity);
      readOnlyPoll = true;
    } else if (action === "get_event_store") {
      data = await getEventStoreForPlayer(identity);
      readOnlyPoll = true;
    } else if (action.startsWith("wb_")) {
      // v1.1.0: Bos Dunia. Hanya mulai bertarung & kirim skor yang dianggap aktivitas; sisanya polling baca-saja.
      data = await worldBossAction(identity, action, body);
      readOnlyPoll = !(action === "wb_start" || (action === "wb_state" && Number(body.score) > 0));
    } else if (action.startsWith("pv_")) {
      // v1.1.7: Arena. Hanya mulai duel yang dianggap aktivitas; sisanya (daftar lawan, peringkat, dll.) baca-saja.
      data = await arenaAction(identity, action, body);
      readOnlyPoll = action !== "pv_start";
    } else {
      return fail("Aksi pemain tidak dikenal.", 404);
    }
    // Every authenticated player request updates last-seen and invalidates the admin snapshot.
    // The dashboard also polls as a fallback if the broadcast is temporarily missed.
    if (!readOnlyPoll) await notifyAdminDashboard(identity, action);
    return json({ ok: true, data });
  } catch (error) {
    const e = error as Error & { status?: number };
    console.error("google-player action failed:", e.message);
    // v1.1.4: catat ke panel admin (kategori terpisah). Kesalahan input pemain biasa (400) tidak dicatat.
    const kind = classifyServerError(e);
    if (kind && actionName !== "report_client_error") {
      await logError(kind.category, actionName || "(tanpa aksi)", e.message || "Permintaan pemain gagal.", e.status ?? 400,
        { severity: kind.severity, player: who, detail: String(e.stack ?? "").slice(0, 4000) });
    }
    return fail(e.message || "Permintaan pemain gagal.", e.status ?? 400);
  }
});
