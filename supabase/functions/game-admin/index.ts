// v1.4.5: EDIT LEVEL PEMAIN. Aksi baru set_player_level (player_uuid atau player_id, level 1-90, alasan) mengirim surat perintah { set_level: N } yang diklaim otomatis lalu dijalankan APK 1.4.5: level SEMUA hero yang sudah dimiliki pemain diubah, statistik (HP/Damage/Armor) ikut naik. Tanpa perubahan SQL (pakai SQL GABUNGAN v1_4_3).
// v1.4.3: daftar pemain memuat event_eyes dari saldo native (Mata Event ikut game). Wajib SQL GABUNGAN v1_4_3.
// v1.4.1: tidak ada perubahan logika (selaras dengan google-player v1.4.1, admin v1.4.1, APK 1.4.1).
// v1.3.8: tidak ada perubahan logika (admin tetap mengirim item lewat Surat; APK 1.3.8 menaruhnya di panel Pesan untuk diklaim pemain).
// v1.3.1: Simpan Hero + GANTI BOS LANGSUNG. save_world_boss_settings menerima settings.swap_boss (beholder/centaur/alchemist): setelah statistik tersimpan dan diterapkan, pertarungan berjalan ditutup (bos lama langsung mati) dan bos itu dibuka dengan statistik baru + HP penuh, dalam satu panggilan. Balasan memuat swapped_match. Wajib jalankan SQL GABUNGAN v1_3_1.
// v1.2.3: Bos Dunia REALTIME dari admin. Aksi baru world_boss_set_hp (mode kill / full / set / percent) mengubah HP pertarungan yang sedang berjalan; pemain yang sedang bertarung menerima perubahan dalam 1-2 detik (bos di game ikut mati bila HP 0). Ganti boss = world_boss_open_now (pertarungan lama berakhir, bos di game pemain langsung mati dan layar hasil muncul). get_world_boss_admin kini mengirim total damage per pemain. Wajib jalankan SQL GABUNGAN v1_2_3.
// v1.2.1: HERO BOS (Alchemist, Beholder, Centaur). boss_stats kini menerima per hero: hp (Darah), attack (Damage/serangan), armor. Kosong/null = nilai ASLI game. Regenerasi tetap mati dan HP tidak pernah naik. Aksi Boss Gua trigger_cave_boss_now / clear_cave_boss_override tetap ada di function tetapi tombolnya dihapus dari panel. Wajib jalankan SQL GABUNGAN v1_2_1 lebih dulu.
// v1.2.0: Bos Dunia DIROMBAK. Pengaturan hanya: enabled, auto_mode (otomatis beholder -> centaur -> alchemist; harus mati dulu baru ganti), fixed_boss (mode manual), respawn_seconds, dan DARAH per boss (boss_stats[{boss_name, hp}], hp kosong/null = darah ASLI game). Serangan/armor/regen/pengali damage tidak bisa diubah lagi (selalu asli, HP boss tidak pernah naik). Wajib jalankan SQL GABUNGAN v1_2_0 lebih dulu.
// v1.1.9: statistik boss + regen_per_sec + damage_factor PER BOSS; Simpan langsung berlaku ke pertarungan yang sedang berjalan (rpc game_wb_admin_apply_boss_stats). Wajib jalankan SQL GABUNGAN v1_1_9 lebih dulu.
// v1.1.8: Bos Dunia: statistik HP/serangan/armor PER BOSS (save_world_boss_settings menerima boss_stats; get_world_boss_admin mengembalikan boss_stats). Wajib jalankan SQL GABUNGAN v1_1_8 lebih dulu.
// v1.1.4: LOG ERROR per kategori. Aksi baru: list_error_logs, get_error_log, resolve_error_logs, delete_error_logs. Error function ini sendiri juga dicatat otomatis. Wajib jalankan SQL GABUNGAN v1_1_4 lebih dulu.
// v1.1.3: Edit Kode Hadiah (update_reward_code) + Hapus Kode Hadiah (delete_reward_code); siaran admin lewat REST (lebih cepat).
// v1.1.0: BOS DUNIA di panel admin. Aksi baru: get_world_boss_admin, save_world_boss_settings, world_boss_open_now, world_boss_end_now.
// (Tombol/halaman admin HTML untuk aksi ini belum ada; aksi bisa dipanggil lewat Test/curl, lihat CHANGELOG-V1.1.0-BOS-DUNIA.md.)
// v17.14.8: tidak ada perubahan perilaku dibanding v17.14.2. Hadiah admin diklaim dari tombol Bakat -> Hub Online di game.
// v17.14.18: requireAdmin menyiapkan identitas super_admin otomatis bila login admin utama valid tetapi belum ada baris game_admin_users.
// v17.14.17: log perintah admin lengkap (alasan + detail), broadcast ke dashboard, dan riwayat maintenance ikut tampil di feed aktivitas.
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SUPABASE_ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const SUPABASE_SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json; charset=utf-8",
};

function json(data: unknown, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: corsHeaders });
}
function fail(message: string, status = 400) {
  return json({ ok: false, error: message }, status);
}
function isObject(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === "object" && !Array.isArray(value);
}
function cleanText(value: unknown, min: number, max: number, name: string): string {
  if (typeof value !== "string") throw new Error(`${name} wajib berupa teks.`);
  const v = value.trim();
  if (v.length < min || v.length > max) throw new Error(`${name} harus ${min}-${max} karakter.`);
  return v;
}
function uuid(value: unknown, name = "User ID"): string {
  const v = typeof value === "string" ? value.trim() : "";
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(v)) {
    throw new Error(`${name} tidak valid.`);
  }
  return v;
}
type AdminAuthUser = { id: string; [key: string]: unknown };

if (!SUPABASE_URL || !SUPABASE_ANON_KEY || !SUPABASE_SERVICE_ROLE_KEY) {
  console.error("Missing one or more Supabase function environment variables.");
}

const service = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, {
  auth: { autoRefreshToken: false, persistSession: false },
});

/**
 * Send a small invalidation event through Supabase Realtime Broadcast.
 * The client then reloads the authenticated RPC snapshot; no player data or
 * service-role credentials are included in the broadcast payload.
 * Postgres Changes remains enabled as a second delivery path.
 */
async function publishRealtimeBroadcast(
  topic: string,
  event: string,
  payload: Record<string, unknown>,
): Promise<boolean> {
  // v1.1.3: REST broadcast (satu permintaan HTTP) jauh lebih cepat daripada membuat + berlangganan channel.
  try {
    const res = await fetch(`${SUPABASE_URL}/realtime/v1/api/broadcast`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        apikey: SUPABASE_SERVICE_ROLE_KEY,
        Authorization: `Bearer ${SUPABASE_SERVICE_ROLE_KEY}`,
      },
      body: JSON.stringify({ messages: [{ topic, event, payload, private: false }] }),
    });
    if (res.ok) { await res.arrayBuffer().catch(() => null); return true; }
    console.warn(`REST broadcast ditolak (${topic}/${event}):`, res.status);
  } catch (error) {
    console.warn(`REST broadcast gagal (${topic}/${event}):`, error);
  }
  const channel = service.channel(topic);
  try {
    const status = await channel.send({ type: "broadcast", event, payload });
    if (status !== "ok") {
      console.warn(`Realtime broadcast not acknowledged (${topic}/${event}):`, status);
      return false;
    }
    return true;
  } catch (error) {
    console.warn(`Realtime broadcast failed (${topic}/${event}):`, error);
    return false;
  } finally {
    try { await service.removeChannel(channel); } catch (error) {
      console.warn("Realtime channel cleanup failed:", error);
    }
  }
}

async function notifyPlayerStateChanged(targetId: string, resource: string) {
  return await publishRealtimeBroadcast(`player-state-${targetId}`, "player_state_updated", {
    resource,
    updated_at: new Date().toISOString(),
  });
}

async function sha256(value: string): Promise<Uint8Array> {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)));
}
function constantTimeEqual(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}
async function verifyMaintenanceCredentials(value: unknown): Promise<boolean> {
  if (!isObject(value)) return false;
  const configuredName = Deno.env.get("MAINTENANCE_ADMIN_NAME") ?? "";
  const configuredPassword = Deno.env.get("MAINTENANCE_ADMIN_PASSWORD") ?? "";
  const suppliedName = typeof value.name === "string" ? value.name : "";
  const suppliedPassword = typeof value.password === "string" ? value.password : "";
  if (!configuredName || !configuredPassword || !suppliedName || !suppliedPassword) return false;
  const [a, b, c, d] = await Promise.all([
    sha256(configuredName), sha256(suppliedName),
    sha256(configuredPassword), sha256(suppliedPassword),
  ]);
  return constantTimeEqual(a, b) && constantTimeEqual(c, d);
}

const SERVICE_ADMIN_EMAIL = "admin-utama@kic-dtp.example.com";

function actorLabel(user: AdminAuthUser): string {
  const email = String(user.email ?? "");
  if (email.toLowerCase() === SERVICE_ADMIN_EMAIL) return Deno.env.get("MAINTENANCE_ADMIN_NAME") || "Admin utama";
  return email || "Admin";
}

async function findAuthUserByEmail(email: string) {
  for (let page = 1; page <= 20; page++) {
    const { data, error } = await service.auth.admin.listUsers({ page, perPage: 1000 });
    if (error) return null;
    const hit = data.users.find((u) => (u.email ?? "").toLowerCase() === email);
    if (hit) return hit;
    if (data.users.length < 1000) break;
  }
  return null;
}

async function provisionServiceAdmin(pinnedId: string) {
  let userId = pinnedId;
  if (userId) {
    const { data, error } = await service.auth.admin.getUserById(userId);
    if (error || !data.user) {
      throw Object.assign(new Error("MAINTENANCE_ADMIN_USER_ID tidak cocok dengan akun mana pun di Supabase Auth."), { status: 403 });
    }
  } else {
    const configuredName = Deno.env.get("MAINTENANCE_ADMIN_NAME") ?? "admin";
    const created = await service.auth.admin.createUser({
      email: SERVICE_ADMIN_EMAIL,
      password: crypto.randomUUID() + crypto.randomUUID(),
      email_confirm: true,
      user_metadata: { service_admin: true, display_name: configuredName },
    });
    if (created.data?.user) userId = created.data.user.id;
    else {
      const existing = await findAuthUserByEmail(SERVICE_ADMIN_EMAIL);
      if (!existing) {
        throw Object.assign(new Error("Gagal menyiapkan identitas admin otomatis: " + (created.error?.message ?? "tidak diketahui")), { status: 503 });
      }
      userId = existing.id;
    }
  }
  const { data: row, error } = await service.from("game_admin_users")
    .upsert({ user_id: userId, role: "super_admin", active: true, created_by: userId }, { onConflict: "user_id" })
    .select("user_id, role, active").single();
  if (error || !row) {
    throw Object.assign(new Error("Gagal menyimpan hak super_admin otomatis. Pastikan SQL v17.14 sudah dijalankan."), { status: 503 });
  }
  return row;
}

async function requireAdmin(request: Request, body: Record<string, unknown>) {
  // Preferred: reuse the already authenticated first maintenance-admin session.
  if (await verifyMaintenanceCredentials(body.admin_credentials)) {
    const pinnedId = Deno.env.get("MAINTENANCE_ADMIN_USER_ID") ?? "";
    let query = service.from("game_admin_users")
      .select("user_id, role, active")
      .eq("active", true);
    if (pinnedId) query = query.eq("user_id", pinnedId);
    else query = query.eq("role", "super_admin");
    const { data: found, error: adminError } = await query.limit(1).maybeSingle();
    if (adminError) throw Object.assign(new Error("Pemeriksaan hak admin gagal. Jalankan SQL v17.14 dan pastikan admin aktif."), { status: 503 });
    let adminRow = found;
    if (!adminRow) adminRow = await provisionServiceAdmin(pinnedId);
    const { data: authData, error: authError } = await service.auth.admin.getUserById(adminRow.user_id);
    if (authError || !authData.user) throw Object.assign(new Error("Identitas admin database tidak ditemukan."), { status: 403 });
    return { user: authData.user as AdminAuthUser, admin: adminRow };
  }

  // Compatibility path for previously configured Supabase Auth admins.
  const header = request.headers.get("Authorization") ?? "";
  const match = header.match(/^Bearer\s+(.+)$/i);
  if (!match) throw Object.assign(new Error("Sesi admin utama tidak valid. Silakan login kembali."), { status: 401 });
  const token = match[1];
  const authClient = createClient(SUPABASE_URL, SUPABASE_ANON_KEY, {
    auth: { autoRefreshToken: false, persistSession: false },
  });
  const { data: authData, error: authError } = await authClient.auth.getUser(token);
  if (authError || !authData.user) throw Object.assign(new Error("Sesi admin tidak valid atau kedaluwarsa."), { status: 401 });
  const { data: adminRow, error: adminError } = await service.from("game_admin_users")
    .select("user_id, role, active").eq("user_id", authData.user.id).eq("active", true).maybeSingle();
  if (adminError) throw Object.assign(new Error("Pemeriksaan hak admin gagal."), { status: 503 });
  if (!adminRow) throw Object.assign(new Error("Akun ini belum diberi akses admin."), { status: 403 });
  return { user: authData.user, admin: adminRow };
}

async function requireData<T = unknown>(query: PromiseLike<{ data: T | null; error: { message: string } | null }>): Promise<T> {
  const { data, error } = await query;
  if (error) {
    console.error("Supabase admin operation failed:", error.message);
    throw Object.assign(new Error("Operasi database gagal. Pastikan SQL All-in-One v17 Realtime sudah dijalankan serta Edge Function game-admin v17 sudah dideploy."), { status: 500, dbDetail: String(error.message ?? "") });
  }
  return data as T;
}

// ---------------- Cave Boss hourly schedule (v16) ----------------
const BOSS_DIFFICULTIES = new Set(["normal", "hard", "elite", "nightmare", "custom"]);
function parseBossReward(value: unknown): Record<string, unknown> {
  let parsed: unknown = value;
  if (typeof parsed === "string") {
    try { parsed = JSON.parse(parsed); } catch { throw new Error("Reward harus JSON yang valid."); }
  }
  if (!isObject(parsed)) throw new Error("Reward harus berupa objek JSON, bukan array/null.");
  if (JSON.stringify(parsed).length > 8192) throw new Error("Reward JSON maksimal 8 KB.");
  return parsed;
}
function normalizeBossId(value: unknown, required: boolean): string {
  const v = typeof value === "string" ? value.trim() : "";
  if (!v && !required) return "";
  if (v.length < 1 || v.length > 80 || !/^[A-Za-z0-9_.:-]+$/.test(v)) {
    throw new Error("Boss ID wajib 1-80 karakter dan hanya boleh memakai huruf, angka, titik, garis bawah, titik dua, atau tanda hubung.");
  }
  return v;
}
function normalizeBossName(value: unknown, required: boolean): string {
  const v = typeof value === "string" ? value.trim() : "";
  if (!v && !required) return "";
  if (v.length < 1 || v.length > 120) throw new Error("Nama Boss wajib 1-120 karakter.");
  return v;
}
function normalizeDifficulty(value: unknown): string {
  const v = typeof value === "string" ? value : "normal";
  if (!BOSS_DIFFICULTIES.has(v)) throw new Error("Difficulty Boss tidak valid.");
  return v;
}
function normalizeHpMultiplier(value: unknown): number {
  const v = Number(value ?? 1);
  if (!Number.isFinite(v) || v < 0.1 || v > 10000) throw new Error("Pengali HP harus 0,1 sampai 10.000.");
  return Math.round(v * 1000) / 1000;
}
function normalizeDuration(value: unknown, min: number, max: number): number {
  const v = Number(value);
  if (!Number.isInteger(v) || v < min || v > max) throw new Error(`Durasi harus ${min}-${max} menit.`);
  return v;
}
function normalizeBossHours(raw: unknown): Record<string, unknown>[] {
  if (!Array.isArray(raw) || raw.length !== 24) throw new Error("Jadwal harus memiliki tepat 24 slot jam.");
  const seen = new Set<number>();
  return raw.map((entry) => {
    if (!isObject(entry)) throw new Error("Format slot jadwal Boss tidak valid.");
    const hour = Number(entry.hour_local);
    if (!Number.isInteger(hour) || hour < 0 || hour > 23 || seen.has(hour)) throw new Error("Jam jadwal harus unik dari 0 sampai 23.");
    seen.add(hour);
    if (typeof entry.enabled !== "boolean") throw new Error(`Status slot jam ${hour} tidak valid.`);
    const enabled = entry.enabled;
    const bossId = normalizeBossId(entry.boss_id, enabled);
    const bossName = normalizeBossName(entry.boss_name, enabled);
    const difficulty = normalizeDifficulty(entry.difficulty ?? "normal");
    const hpMultiplier = normalizeHpMultiplier(entry.hp_multiplier ?? 1);
    const spawnMinutes = normalizeDuration(entry.spawn_minutes ?? 60, 1, 60);
    const rewardConfig = parseBossReward(entry.reward_config ?? {});
    return {
      hour_local: hour, enabled, boss_id: bossId, boss_name: bossName,
      difficulty, hp_multiplier: hpMultiplier, spawn_minutes: spawnMinutes,
      reward_config: rewardConfig,
    };
  }).sort((a, b) => Number(a.hour_local) - Number(b.hour_local));
}
async function getCaveBossAdmin() {
  const [hours, override, logs, activeResult] = await Promise.all([
    requireData<any[]>(service.from("game_cave_boss_hourly_schedule").select("*").order("hour_local", { ascending: true })),
    requireData<any>(service.from("game_cave_boss_override").select("*").eq("id", true).maybeSingle()),
    requireData<any[]>(service.from("game_cave_boss_admin_log").select("log_id, admin_user_id, action, reason, details, created_at").order("created_at", { ascending: false }).limit(30)),
    service.rpc("get_active_cave_boss"),
  ]);
  if (activeResult.error) {
    console.error("get_active_cave_boss failed:", activeResult.error.message);
    throw Object.assign(new Error("RPC Boss Gua belum tersedia. Jalankan migrasi v16 dan periksa izin fungsi get_active_cave_boss."), { status: 503 });
  }
  return { hours, override, logs, active_boss: activeResult.data };
}
async function saveCaveBossSchedule(adminId: string, body: Record<string, unknown>) {
  const reason = cleanText(body.reason, 4, 500, "Alasan perubahan jadwal Boss");
  const hours = normalizeBossHours(body.hours);
  const saved = await requireData<any>(service.rpc("admin_save_cave_boss_hourly_schedule", {
    p_hours: hours, p_admin_user_id: adminId, p_reason: reason,
  }));
  const broadcastSent = await publishRealtimeBroadcast("cave-boss", "cave_boss_updated", {
    resource: "hourly_schedule", updated_at: new Date().toISOString(),
  });
  return { hours: saved, realtime: { broadcast_sent: broadcastSent, postgres_changes_enabled: true } };
}
async function triggerCaveBossNow(adminId: string, body: Record<string, unknown>) {
  const bossId = normalizeBossId(body.boss_id, true);
  const bossName = normalizeBossName(body.boss_name, true);
  const difficulty = normalizeDifficulty(body.difficulty ?? "normal");
  const hpMultiplier = normalizeHpMultiplier(body.hp_multiplier ?? 1);
  const duration = normalizeDuration(body.duration_minutes, 1, 180);
  const rewards = parseBossReward(body.reward_config ?? {});
  const reason = cleanText(body.reason, 4, 500, "Alasan pemanggilan Boss");
  const override = await requireData<any>(service.rpc("admin_set_cave_boss_override", {
    p_boss_id: bossId,
    p_boss_name: bossName,
    p_difficulty: difficulty,
    p_hp_multiplier: hpMultiplier,
    p_duration_minutes: duration,
    p_reward_config: rewards,
    p_admin_user_id: adminId,
    p_reason: reason,
  }));
  const broadcastSent = await publishRealtimeBroadcast("cave-boss", "cave_boss_updated", {
    resource: "manual_override", updated_at: new Date().toISOString(),
  });
  return { override, realtime: { broadcast_sent: broadcastSent, postgres_changes_enabled: true } };
}


async function getEventStoreAdmin() {
  const [config, items, logs] = await Promise.all([
    requireData<any>(service.from("game_event_store_config").select("*").eq("id", true).maybeSingle()),
    requireData<any[]>(service.from("game_event_store_items").select("*").order("sort_order", { ascending: true }).order("item_key", { ascending: true })),
    requireData<any[]>(service.from("game_event_store_admin_log").select("log_id, admin_user_id, action, reason, details, created_at").order("created_at", { ascending: false }).limit(30)),
  ]);
  return { config: config ?? null, items, logs };
}

async function saveEventStore(adminId: string, body: Record<string, unknown>) {
  const reason = cleanText(body.reason, 4, 500, "Alasan perubahan Event Shop");
  if (!isObject(body.config)) throw new Error("Konfigurasi Event Shop tidak valid.");
  if (!Array.isArray(body.items) || body.items.length > 100) throw new Error("Daftar item harus berupa array maksimal 100 item.");
  const config = body.config as Record<string, unknown>;
  const items = body.items.map((rawItem, index) => {
    if (!isObject(rawItem)) throw new Error(`Item #${index + 1} tidak valid.`);
    const itemKey = cleanText(rawItem.item_key, 1, 64, `Kunci item #${index + 1}`);
    if (!/^[A-Za-z0-9_-]+$/.test(itemKey)) throw new Error(`Kunci item #${index + 1} tidak valid.`);
    cleanText(rawItem.item_name, 1, 80, `Nama item #${index + 1}`);
    const price = String(rawItem.price_eyes ?? "");
    if (!/^\d{1,10}$/.test(price) || BigInt(price) > 2147483647n) throw new Error(`Harga item #${index + 1} harus 0-2.147.483.647.`);
    const order = Number(rawItem.sort_order);
    if (!Number.isInteger(order) || order < 0 || order > 100000) throw new Error(`Urutan item #${index + 1} tidak valid.`);
    if (rawItem.native_item_id !== null && rawItem.native_item_id !== undefined) {
      const nativeId = Number(rawItem.native_item_id);
      if (!Number.isInteger(nativeId) || nativeId < -2147483648 || nativeId > 2147483647) throw new Error(`ID native item #${index + 1} tidak valid.`);
    }
    if (typeof rawItem.enabled !== "boolean") throw new Error(`Status item #${index + 1} tidak valid.`);
    return rawItem;
  });
  if (typeof config.enabled !== "boolean") throw new Error("Status Event Shop harus berupa boolean.");
  cleanText(config.title, 1, 80, "Judul event");
  cleanText(config.banner_text, 1, 160, "Teks banner");
  if (!["once", "daily", "weekly"].includes(String(config.recurrence))) throw new Error("Mode pengulangan tidak valid.");
  const refresh = Number(config.refresh_minutes);
  if (!Number.isInteger(refresh) || refresh < 1 || refresh > 1440) throw new Error("Refresh harus 1-1440 menit.");
  const saved = await requireData<any>(service.rpc("admin_save_event_store", {
    p_config: config, p_items: items, p_admin_user_id: adminId, p_reason: reason,
  }));
  // A single Broadcast invalidation prompts every online client to reload the
  // current store snapshot immediately instead of processing many row events.
  const broadcastSent = await publishRealtimeBroadcast("event-store", "event_store_updated", {
    updated_at: new Date().toISOString(),
    item_count: items.length,
  });
  return {
    ...(isObject(saved) ? saved : { result: saved }),
    realtime: { broadcast_sent: broadcastSent, postgres_changes_enabled: true },
  };
}

async function clearCaveBossOverride(adminId: string, body: Record<string, unknown>) {
  const reason = cleanText(body.reason, 4, 500, "Alasan menghentikan override Boss");
  const override = await requireData<any>(service.rpc("admin_clear_cave_boss_override", {
    p_admin_user_id: adminId, p_reason: reason,
  }));
  const broadcastSent = await publishRealtimeBroadcast("cave-boss", "cave_boss_updated", {
    resource: "override_cleared", updated_at: new Date().toISOString(),
  });
  return { override, realtime: { broadcast_sent: broadcastSent, postgres_changes_enabled: true } };
}


// ---------------- Direct-Google player directory (v17.13) ----------------
async function listGooglePlayers() {
  const perPage = 1000;
  const maxRows = 20000;
  const players: any[] = [];
  for (let start = 0; start < maxRows; start += perPage) {
    const batch = await requireData<any[]>(service.from("game_google_players")
      .select("player_uuid, player_id, google_sub, email, email_verified, google_name, avatar_url, nickname, profile_completed, game_avatar_id, region, created_at, updated_at, last_seen_at")
      .order("created_at", { ascending: false }).range(start, start + perPage - 1));
    players.push(...batch);
    if (batch.length < perPage) break;
  }
  // Query wallets in small batches so a large player directory cannot exceed
  // the PostgREST URL/query-string limit when using .in(...).
  const walletMap = new Map<string, any>();
  const nativeWalletMap = new Map<string, any>();
  for (let i = 0; i < players.length; i += 150) {
    const ids = players.slice(i, i + 150).map((p: any) => p.player_uuid);
    if (!ids.length) continue;
    const [wallets, nativeWallets] = await Promise.all([
      requireData<any[]>(service.from("game_google_player_economy")
        .select("player_uuid, coins, crystals, goblin_coins, event_eyes, meat, meat_last_regen_at, energy, stamina, player_level, player_xp, updated_at")
        .in("player_uuid", ids)),
      requireData<any[]>(service.from("game_google_player_native_wallets")
        .select("player_uuid, coins, crystals, goblin_coins, event_eyes, meat, client_observed_at, server_received_at")
        .in("player_uuid", ids)),
    ]);
    for (const wallet of wallets) walletMap.set(wallet.player_uuid, wallet);
    for (const wallet of nativeWallets) nativeWalletMap.set(wallet.player_uuid, wallet);
  }
  return {
    players: players.map((p: any) => ({
      ...p,
      economy: walletMap.get(p.player_uuid) ?? null,
      native_wallet: nativeWalletMap.get(p.player_uuid) ?? null,
    })),
    total: players.length,
    truncated: players.length >= maxRows,
  };
}

// v1.1.2: item peralatan surat = [{ index: 1..999, quality: 0..5, count: 1..99 }], maks. 10 jenis.
// quality 4 = kuning (jingga), 5 = merah (asumsi dari pola data; verifikasi di game). 0 = bawaan item.
function validateGear(raw: unknown): Array<{ index: number; quality: number; count: number }> {
  if (!Array.isArray(raw)) throw new Error("Item peralatan harus berupa daftar.");
  if (raw.length > 10) throw new Error("Maksimal 10 jenis item peralatan per surat.");
  const merged = new Map<string, { index: number; quality: number; count: number }>();
  for (const g of raw) {
    if (!isObject(g)) throw new Error("Item peralatan tidak valid.");
    const index = Number(g.index), quality = Number(g.quality ?? 0), count = Number(g.count ?? 1);
    if (!Number.isInteger(index) || index < 1 || index > 999) throw new Error("Index item peralatan harus 1–999.");
    if (!Number.isInteger(quality) || quality < 0 || quality > 5) throw new Error("Kualitas item peralatan harus 0–5.");
    if (!Number.isInteger(count) || count < 1 || count > 99) throw new Error("Jumlah item peralatan harus 1–99.");
    const key = `${index}:${quality}`;
    const prev = merged.get(key);
    if (prev) prev.count = Math.min(99, prev.count + count); else merged.set(key, { index, quality, count });
  }
  return [...merged.values()];
}

// v1.4.5: level hero tertinggi yang bisa ditampilkan game (hero_max_level 89 tersimpan, tampil = tersimpan + 1).
const HERO_LEVEL_MAX = 90;

function validateRewardConfig(raw: unknown, allowGear = false) {
  if (!isObject(raw)) throw new Error("Reward harus berupa objek JSON.");
  const allowed = new Set(["coins", "crystals", "goblin_coins", "event_eyes", "meat"]);
  const reward: Record<string, unknown> = {};
  let positive = false;
  for (const [key, value] of Object.entries(raw)) {
    if (key === "clear_gear") {
      // v1.3.2: perintah hapus semua perlengkapan di tas pemain (yang sedang dipakai hero tidak ikut terhapus).
      if (!allowGear) throw new Error("Perintah hapus perlengkapan hanya bisa dikirim lewat Surat.");
      if (Number(value) === 1 || value === true) { reward.clear_gear = 1; positive = true; }
      continue;
    }
    if (key === "set_level") {
      // v1.4.5: perintah ubah level SEMUA hero pemain (angka yang tampil di layar game: 1-90). Hanya lewat Surat.
      if (!allowGear) throw new Error("Perintah ubah level hanya bisa dikirim lewat Surat.");
      const lv = Number(value);
      if (!Number.isInteger(lv) || lv < 1 || lv > HERO_LEVEL_MAX) throw new Error(`Level hero harus bilangan bulat 1-${HERO_LEVEL_MAX}.`);
      reward.set_level = lv; positive = true;
      continue;
    }
    if (key === "gear") {
      if (!allowGear) throw new Error("Item peralatan hanya bisa dikirim lewat Surat.");
      const gear = validateGear(value);
      if (gear.length) { reward.gear = gear; positive = true; }
      continue;
    }
    if (!allowed.has(key)) throw new Error(`Jenis reward tidak didukung: ${key}`);
    const n = Number(value);
    if (!Number.isSafeInteger(n) || n < 0 || n > 2147483647) throw new Error(`${key} harus bilangan bulat 0–2.147.483.647.`);
    if (key === "meat" && n > 24) throw new Error("Reward daging maksimal 24.");
    reward[key] = n;
    if (n > 0) positive = true;
  }
  if (!positive) throw new Error("Isi minimal satu reward dengan jumlah lebih dari 0.");
  return reward;
}

async function listRewardCodes() {
  return await requireData<any[]>(service.from("game_reward_codes")
    .select("code_id, code, reward_config, enabled, max_uses, uses_count, starts_at, expires_at, created_at")
    .order("created_at", { ascending: false }).limit(500));
}

// v1.0.9: siapa saja yang sudah klaim kode hadiah. Klaim tanpa login muncul sebagai "Tamu" (per perangkat);
// begitu perangkat itu masuk, klaimnya berpindah ke akun dan namanya tampil permanen di sini.
async function listRewardCodeClaims(body: Record<string, unknown>) {
  let query = service.from("game_reward_code_claims")
    .select("claim_id, code_id, player_uuid, device_id, guest, attached_at, reward_applied, claimed_at, native_credit, code:game_reward_codes(code), player:game_google_players(player_id, nickname, email)")
    .order("claimed_at", { ascending: false }).limit(500);
  if (typeof body.code_id === "string" && body.code_id) query = query.eq("code_id", uuid(body.code_id, "ID kode hadiah"));
  const rows = await requireData<any[]>(query);
  return rows.map((r: any) => ({
    claim_id: r.claim_id,
    code: r.code?.code ?? "",
    reward: r.reward_applied ?? {},
    claimed_at: r.claimed_at,
    guest: !!r.guest,
    attached_at: r.attached_at ?? null,
    device_short: r.device_id ? String(r.device_id).slice(0, 8) : "",
    player_uuid: r.player_uuid ?? null,
    player_id: r.player?.player_id ?? null,
    nickname: r.player?.nickname ?? null,
    email: r.player?.email ?? null,
  }));
}

async function createRewardCode(adminId: string, body: Record<string, unknown>) {
  const code = cleanText(body.code, 4, 40, "Kode hadiah").toUpperCase();
  if (!/^[A-Z0-9-]{4,40}$/.test(code)) throw new Error("Kode hanya boleh berisi huruf A-Z, angka, dan tanda hubung.");
  const rewards = validateRewardConfig(body.reward_config);
  const maxUses = Number(body.max_uses ?? 1);
  if (!Number.isInteger(maxUses) || maxUses < 1 || maxUses > 10000000) throw new Error("Batas klaim harus 1–10.000.000.");
  const reason = cleanText(body.reason, 4, 500, "Alasan pembuatan kode");
  const startsAt = body.starts_at ? new Date(String(body.starts_at)).toISOString() : null;
  const expiresAt = body.expires_at ? new Date(String(body.expires_at)).toISOString() : null;
  if (startsAt && expiresAt && new Date(expiresAt).getTime() <= new Date(startsAt).getTime()) throw new Error("Waktu kedaluwarsa harus setelah waktu mulai.");
  const row = await requireData<any>(service.from("game_reward_codes").insert({
    code, reward_config: rewards, max_uses: maxUses, starts_at: startsAt, expires_at: expiresAt,
    enabled: true, created_by: adminId,
  }).select("*").single());
  await requireData(service.from("game_reward_code_admin_log").insert({
    code_id: row.code_id, admin_user_id: adminId, action: "created", reason,
    details: { code, reward_config: rewards, max_uses: maxUses, starts_at: startsAt, expires_at: expiresAt },
  }));
  await recordAdminActivity(adminId, "Admin", "reward_code_created", null, { code, reward_config: rewards, max_uses: maxUses });
  return row;
}

async function setRewardCodeEnabled(adminId: string, body: Record<string, unknown>) {
  const codeId = uuid(body.code_id, "ID kode hadiah");
  if (typeof body.enabled !== "boolean") throw new Error("Status kode harus true/false.");
  const reason = cleanText(body.reason, 4, 500, "Alasan perubahan kode");
  const before = await requireData<any>(service.from("game_reward_codes").select("*").eq("code_id", codeId).single());
  const after = await requireData<any>(service.from("game_reward_codes").update({ enabled: body.enabled })
    .eq("code_id", codeId).select("*").single());
  await requireData(service.from("game_reward_code_admin_log").insert({
    code_id: codeId, admin_user_id: adminId, action: body.enabled ? "enabled" : "disabled", reason,
    details: { before_enabled: before.enabled, after_enabled: after.enabled },
  }));
  await recordAdminActivity(adminId, "Admin", body.enabled ? "reward_code_enabled" : "reward_code_disabled", null, { code: after.code });
  return after;
}


// ---------------- v1.1.3: Edit & Hapus Kode Hadiah ----------------
// Edit: hadiah/kuota/masa berlaku/teks kode berlaku untuk klaim BERIKUTNYA. Klaim lama menyimpan salinan hadiahnya
// sendiri (reward_applied), jadi riwayat dan saldo yang sudah masuk tidak berubah.
async function updateRewardCode(adminId: string, body: Record<string, unknown>) {
  const codeId = uuid(body.code_id, "ID kode hadiah");
  const reason = cleanText(body.reason, 4, 500, "Alasan perubahan kode");
  const before = await requireData<any>(service.from("game_reward_codes").select("*").eq("code_id", codeId).single());
  const code = body.code === undefined ? before.code : cleanText(body.code, 4, 40, "Kode hadiah").toUpperCase();
  if (!/^[A-Z0-9-]{4,40}$/.test(code)) throw new Error("Kode hanya boleh berisi huruf A-Z, angka, dan tanda hubung.");
  const rewards = body.reward_config === undefined ? before.reward_config : validateRewardConfig(body.reward_config);
  const maxUses = Number(body.max_uses ?? before.max_uses);
  if (!Number.isInteger(maxUses) || maxUses < 1 || maxUses > 10000000) throw new Error("Batas klaim harus 1–10.000.000.");
  if (maxUses < Number(before.uses_count ?? 0)) throw new Error(`Batas klaim tidak boleh di bawah jumlah yang sudah klaim (${before.uses_count}).`);
  const startsAt = "starts_at" in body ? (body.starts_at ? new Date(String(body.starts_at)).toISOString() : null) : before.starts_at;
  const expiresAt = "expires_at" in body ? (body.expires_at ? new Date(String(body.expires_at)).toISOString() : null) : before.expires_at;
  if (startsAt && expiresAt && new Date(expiresAt).getTime() <= new Date(startsAt).getTime()) throw new Error("Waktu kedaluwarsa harus setelah waktu mulai.");
  const { data: after, error } = await service.from("game_reward_codes").update({
    code, reward_config: rewards, max_uses: maxUses, starts_at: startsAt, expires_at: expiresAt,
  }).eq("code_id", codeId).select("*").single();
  if (error) {
    if (/duplicate|unique/i.test(error.message)) throw new Error(`Kode ${code} sudah dipakai kode lain.`);
    throw new Error(error.message);
  }
  await requireData(service.from("game_reward_code_admin_log").insert({
    code_id: codeId, admin_user_id: adminId, action: "updated", reason,
    details: {
      before: { code: before.code, reward_config: before.reward_config, max_uses: before.max_uses, starts_at: before.starts_at, expires_at: before.expires_at },
      after: { code, reward_config: rewards, max_uses: maxUses, starts_at: startsAt, expires_at: expiresAt },
    },
  }));
  await recordAdminActivity(adminId, "Admin", "reward_code_updated", null, { code, before_code: before.code, reward_config: rewards, max_uses: maxUses });
  return after;
}

// Hapus: klaim milik kode itu ikut terhapus (cascade), tetapi saldo pemain yang sudah masuk TIDAK ditarik.
// Konfirmasi wajib: teks kode diketik ulang. Log admin menyimpan salinan kode + jumlah klaim yang hilang.
async function deleteRewardCode(adminId: string, body: Record<string, unknown>) {
  const codeId = uuid(body.code_id, "ID kode hadiah");
  const reason = cleanText(body.reason, 4, 500, "Alasan penghapusan kode");
  const before = await requireData<any>(service.from("game_reward_codes").select("*").eq("code_id", codeId).single());
  if (String(body.confirm_code ?? "").trim().toUpperCase() !== before.code) throw new Error("Kode konfirmasi yang diketik tidak cocok.");
  const { count } = await service.from("game_reward_code_claims").select("claim_id", { count: "exact", head: true }).eq("code_id", codeId);
  await requireData(service.from("game_reward_code_admin_log").insert({
    code_id: codeId, admin_user_id: adminId, action: "deleted", reason,
    details: { code: before.code, reward_config: before.reward_config, max_uses: before.max_uses, uses_count: before.uses_count, claims_removed: count ?? 0 },
  }));
  const { error } = await service.from("game_reward_codes").delete().eq("code_id", codeId);
  if (error) throw new Error(error.message);
  await recordAdminActivity(adminId, "Admin", "reward_code_deleted", null, { code: before.code, claims_removed: count ?? 0 });
  return { deleted: true, code_id: codeId, code: before.code, claims_removed: count ?? 0 };
}


// Unified activity feed for the live admin dashboard.
async function listGoogleActivity() {
  const activities = await requireData<any[]>(service.from("game_google_activity")
    .select("activity_id,actor_type,player_uuid,admin_user_id,actor_email,action,details,created_at")
    .order("created_at", { ascending: false }).limit(300));
  const playerIds = [...new Set(activities.map((a: any) => a.player_uuid).filter(Boolean))];
  const playerMap = new Map<string, any>();
  for (let i = 0; i < playerIds.length; i += 150) {
    const batch = playerIds.slice(i, i + 150);
    if (!batch.length) continue;
    const players = await requireData<any[]>(service.from("game_google_players")
      .select("player_uuid,player_id,email,nickname,avatar_url,game_avatar_id").in("player_uuid", batch));
    for (const player of players) playerMap.set(player.player_uuid, player);
  }
  const rows: any[] = activities.map((a: any) => ({ ...a, player: a.player_uuid ? playerMap.get(a.player_uuid) ?? null : null }));

  // v17.14.17: perintah maintenance dikirim lewat Edge Function lain (maintenance-admin) dan tidak
  // masuk game_google_activity. Riwayatnya sudah dicatat di app_maintenance_log, jadi digabung di sini
  // (hanya dibaca) supaya SEMUA perintah admin terlihat dalam satu feed. Kalau tabel belum ada, abaikan.
  try {
    const { data: maint, error: maintError } = await service.from("app_maintenance_log")
      .select("id,created_at,is_active,title,message,end_at").order("created_at", { ascending: false }).limit(60);
    if (!maintError && Array.isArray(maint)) {
      for (const m of maint) {
        rows.push({
          activity_id: `maint-${m.id}`, actor_type: "admin", player_uuid: null, admin_user_id: null,
          actor_email: "Admin (maintenance)", action: m.is_active ? "maintenance_on" : "maintenance_off",
          details: { title: m.title ?? "", message: m.message ?? "", end_at: m.end_at ?? null },
          created_at: m.created_at, player: null,
        });
      }
    }
  } catch (e) { console.warn("Riwayat maintenance tidak dapat digabung:", (e as Error).message); }

  rows.sort((a, b) => new Date(b.created_at).getTime() - new Date(a.created_at).getTime());
  return { activities: rows.slice(0, 300) };
}

async function recordAdminActivity(
  adminId: string, adminEmail: string, action: string,
  playerUuid: string | null = null, details: Record<string, unknown> = {},
) {
  const { error } = await service.from("game_google_activity").insert({
    actor_type: "admin", player_uuid: playerUuid, admin_user_id: adminId,
    actor_email: adminEmail, action, details,
  });
  if (error) console.warn("Could not persist admin activity:", error.message);
}

// ---------------- In-game Surat mailbox (v17.14) ----------------
async function listPlayerMail() {
  const mails = await requireData<any[]>(service.from("game_google_player_mail")
    .select("mail_id, player_uuid, recipient_email, subject, message, reward_config, admin_name, reason, created_at, expires_at, claimed_at")
    .order("created_at", { ascending: false }).limit(300));
  // v1.3.9: status pengiriman item ke panel Pesan game = laporan terbaru dari APK (game_google_activity, action "mail_delivery").
  // Tambahan saja: bila gagal dibaca, daftar surat tetap tampil (delivery = null).
  try {
    const rows = await requireData<any[]>(service.from("game_google_activity")
      .select("created_at, details").eq("action", "mail_delivery")
      .order("created_at", { ascending: false }).limit(1000));
    const latest = new Map<string, any>();
    for (const r of rows) {
      const id = String(r.details?.mail_id ?? "");
      if (id && !latest.has(id)) latest.set(id, { ...r.details, reported_at: r.created_at });
    }
    for (const m of mails) m.delivery = latest.get(String(m.mail_id)) ?? null;
  } catch (error) {
    console.warn("Status pengiriman surat tidak terbaca:", (error as Error).message);
  }
  return mails;
}

// v1.3.2: Hapus semua perlengkapan di TAS pemain (bukan yang sedang dipakai hero). Dikirim sebagai surat khusus
// { clear_gear: 1 } yang diklaim otomatis lalu dieksekusi APK saat game pemain online.
async function clearPlayerGear(adminId: string, adminName: string, body: Record<string, unknown>) {
  const reason = cleanText(body.reason, 4, 500, "Alasan hapus perlengkapan");
  return await sendPlayerMail(adminId, adminName, {
    player_uuid: body.player_uuid, player_id: body.player_id,
    subject: "Pembersihan perlengkapan",
    message: "Admin membersihkan perlengkapan di tas Anda. Perlengkapan yang sedang dipakai tidak terhapus.",
    reward_config: { clear_gear: 1 }, reason,
  });
}

// v1.4.5: Edit Level Pemain. Dikirim sebagai surat khusus { set_level: N } yang diklaim otomatis (pull_rewards) lalu dijalankan APK
// saat game pemain online: level SEMUA hero yang sudah dimiliki = N, EXP di level itu direset 0. Statistik hero (HP/Damage/Armor)
// dihitung game dari level, jadi ikut naik. Pemain melihatnya setelah membuka ulang layar Hero.
async function setPlayerLevel(adminId: string, adminName: string, body: Record<string, unknown>) {
  const level = Number(body.level);
  if (!Number.isInteger(level) || level < 1 || level > HERO_LEVEL_MAX) throw new Error(`Level hero harus bilangan bulat 1-${HERO_LEVEL_MAX}.`);
  const reason = cleanText(body.reason, 4, 500, "Alasan ubah level");
  return await sendPlayerMail(adminId, adminName, {
    player_uuid: body.player_uuid, player_id: body.player_id,
    subject: "Level hero diubah admin",
    message: `Admin mengubah level semua hero Anda menjadi Level ${level}. Buka ulang layar Hero untuk melihat hasilnya.`,
    reward_config: { set_level: level }, reason,
  });
}

async function sendPlayerMail(adminId: string, adminName: string, body: Record<string, unknown>) {
  // v1.2.4: tujuan = player_uuid (dipilih dari daftar) atau player_id (angka ID pemain). Email tidak lagi diminta.
  const pickedUuid = typeof body.player_uuid === "string" ? body.player_uuid.trim() : "";
  const pickedId = body.player_id === undefined || body.player_id === null ? "" : String(body.player_id).trim();
  let q = service.from("game_google_players").select("player_uuid,email,email_verified,nickname,player_id");
  if (pickedUuid) q = q.eq("player_uuid", uuid(pickedUuid, "Pemain"));
  else if (/^\d{1,18}$/.test(pickedId)) q = q.eq("player_id", Number(pickedId));
  else throw new Error("Pilih pemain tujuan (atau isi ID pemain).");
  const player = await requireData<any>(q.maybeSingle());
  if (!player) throw new Error("Pemain tujuan tidak ditemukan.");
  const email = String(player.email ?? "").toLowerCase() || `pemain-${player.player_uuid}@akun.dtp.local`;
  const subject = cleanText(body.subject, 1, 100, "Judul surat");
  const message = cleanText(body.message, 1, 2000, "Isi surat");
  let rewards: Record<string, unknown> = {};
  if (body.reward_config !== undefined) {
    if (!isObject(body.reward_config)) throw new Error("Hadiah surat harus berupa objek.");
    const rc = body.reward_config as Record<string, unknown>;
    const hasPositiveReward = Object.entries(rc).some(([k, v]) => k === "gear" ? Array.isArray(v) && v.length > 0 : Number(v) > 0);
    rewards = hasPositiveReward ? validateRewardConfig(rc, true) : {};
  }
  const reason = cleanText(body.reason, 4, 500, "Alasan pengiriman surat");
  const expiresAt = body.expires_at ? new Date(String(body.expires_at)).toISOString() : null;
  if (expiresAt && new Date(expiresAt).getTime() <= Date.now()) throw new Error("Masa berlaku surat harus di masa depan.");
  const mail = await requireData<any>(service.from("game_google_player_mail").insert({
    player_uuid: player.player_uuid, recipient_email: email, subject, message,
    reward_config: rewards, created_by: adminId, admin_name: adminName || "Admin",
    reason, expires_at: expiresAt,
  }).select("mail_id,player_uuid,recipient_email,subject,message,reward_config,admin_name,reason,created_at,expires_at,claimed_at").single());
  await requireData(service.from("game_google_mail_admin_log").insert({
    mail_id: mail.mail_id, admin_user_id: adminId, action: "sent", reason,
    details: { player_id: player.player_id, nickname: player.nickname, recipient_email: email, reward_config: rewards },
  }));
  await recordAdminActivity(adminId, adminName || "Admin", "mail_sent", player.player_uuid, {
    mail_id: mail.mail_id, subject, recipient_email: email, reward_config: rewards,
  });
  const broadcastSent = await publishRealtimeBroadcast("google-admin-dashboard", "google_player_changed", {
    player_uuid: player.player_uuid, resource: "mail_sent", updated_at: new Date().toISOString(),
  });
  await publishRealtimeBroadcast(`google-player-${player.player_uuid}`, "mail_received", { mail_id: mail.mail_id });
  // v17.14.20: hadiah TIDAK dikreditkan saat surat dibuat, tetapi diklaim otomatis oleh server saat game
  // pemain online (pull_rewards, sekitar tiap 20 detik) lalu langsung masuk saldo game. delivery="auto".
  return { mail, player: { player_uuid: player.player_uuid, player_id: player.player_id, nickname: player.nickname },
    wallet_credited: false, delivery: "auto", has_reward: Object.keys(rewards).length > 0,
    realtime: { broadcast_sent: broadcastSent } };
}

// ---------------- v1.1.0: Bos Dunia (World Boss) ----------------
// Pengaturan jadwal/HP/hadiah disimpan di game_wb_settings (satu baris). Game membaca angka sebagai int 32-bit,
// maka semua nilai dibatasi di bawah 2.000.000.000.
function wbIntRange(value: unknown, min: number, max: number, name: string): number {
  const n = Number(value);
  if (!Number.isInteger(n) || n < min || n > max) throw new Error(`${name} harus bilangan bulat ${min}-${max}.`);
  return n;
}
const WB_BOSS_ORDER = ["beholder", "centaur", "alchemist"];
// Nilai ASLI game (unit.xml). Dipakai bila admin mengosongkan Darah/Damage/Armor sebuah hero.
const WB_ORIG: Record<string, { hp: number; attack: number; armor: number }> = {
  beholder: { hp: 300000, attack: 6000, armor: 1200 },
  centaur: { hp: 400000, attack: 10000, armor: 1500 },
  alchemist: { hp: 450000, attack: 20000, armor: 5000 },
};
const WB_ORIG_HP: Record<string, number> = Object.fromEntries(Object.entries(WB_ORIG).map(([k, v]) => [k, v.hp]));
async function getWorldBossAdmin() {
  const [settings, matches, bossStats] = await Promise.all([
    requireData<any>(service.from("game_wb_settings").select("*").eq("id", 1).maybeSingle()),
    requireData<any[]>(service.from("game_wb_matches").select("*").order("match_id", { ascending: false }).limit(15)),
    requireData<any[]>(service.from("game_wb_boss_stats").select("*").order("boss_name", { ascending: true })),
  ]);
  const active = await service.rpc("game_wb_ensure_match");
  if (active.error) {
    console.error("game_wb_ensure_match failed:", active.error.message);
    throw Object.assign(new Error("Tabel Bos Dunia belum ada. Jalankan SQL v1.1.0 (BAGIAN 6) di Supabase."), { status: 503 });
  }
  return { settings, matches, boss_stats: bossStats, boss_order: WB_BOSS_ORDER, boss_orig_hp: WB_ORIG_HP, boss_orig: WB_ORIG, active_match: active.data && (active.data as any).match_id ? active.data : null };
}
async function saveWorldBossSettings(body: Record<string, unknown>) {
  cleanText(body.reason, 4, 500, "Alasan perubahan Bos Dunia");
  const src = isObject(body.settings) ? body.settings : body;
  const patch: Record<string, unknown> = { updated_at: new Date().toISOString() };
  if (src.enabled !== undefined) patch.enabled = src.enabled === true;
  // v1.2.0: otomatis berurutan (true) atau manual satu boss (false + fixed_boss).
  if (src.auto_mode !== undefined) patch.auto_mode = src.auto_mode === true;
  if (src.fixed_boss !== undefined && src.fixed_boss !== null && src.fixed_boss !== "") {
    const fb = typeof src.fixed_boss === "string" ? src.fixed_boss.trim() : "";
    if (!WB_BOSS_ORDER.includes(fb)) throw new Error("Boss pilihan harus salah satu dari: beholder, centaur, alchemist.");
    patch.fixed_boss = fb;
  }
  // v1.4.0: jeda serang ulang pemain (detik) dan "bos selanjutnya" (kosong = ikut urutan/mode biasa).
  if (src.attack_cooldown_seconds !== undefined) patch.attack_cooldown_seconds = wbIntRange(src.attack_cooldown_seconds, 0, 3600, "Jeda serang ulang (detik)");
  if (src.next_boss !== undefined) {
    const nb = typeof src.next_boss === "string" ? src.next_boss.trim() : "";
    if (nb !== "" && !WB_BOSS_ORDER.includes(nb)) throw new Error("Bos selanjutnya harus salah satu dari: beholder, centaur, alchemist.");
    patch.next_boss = nb === "" ? null : nb;
  }
  if (src.respawn_seconds !== undefined) patch.respawn_seconds = wbIntRange(src.respawn_seconds, 0, 3600, "Jeda boss berikutnya (detik)");
  if (src.boss_names !== undefined) {
    if (!Array.isArray(src.boss_names) || src.boss_names.length < 1 || src.boss_names.length > 10) throw new Error("Daftar nama boss harus 1-10 item.");
    patch.boss_names = src.boss_names.map((n) => {
      const name = typeof n === "string" ? n.trim() : "";
      // Nama harus sama dengan berkas level game: worldBoss-<nama>.xml (saat ini: alchemist, beholder).
      if (!/^[a-z0-9_-]{1,40}$/i.test(name)) throw new Error("Nama boss hanya huruf/angka/_/-.");
      return name;
    });
  }
  if (src.battle_seconds !== undefined) patch.battle_seconds = wbIntRange(src.battle_seconds, 60, 86400, "Durasi pertarungan (detik)");
  if (src.interval_seconds !== undefined) patch.interval_seconds = wbIntRange(src.interval_seconds, 60, 604800, "Jarak antar pertarungan (detik)");
  if (src.anchor_at !== undefined) {
    const t = typeof src.anchor_at === "string" ? Date.parse(src.anchor_at) : NaN;
    if (!Number.isFinite(t)) throw new Error("anchor_at harus tanggal ISO 8601.");
    patch.anchor_at = new Date(t).toISOString();
  }
  if (src.rt_interval_seconds !== undefined) patch.rt_interval_seconds = wbIntRange(src.rt_interval_seconds, 1, 120, "Interval data langsung (detik)");
  if (src.max_score_per_submit !== undefined) patch.max_score_per_submit = wbIntRange(src.max_score_per_submit, 1, 2000000000, "Skor maksimum per pertarungan");
  if (src.lastblood_type !== undefined) patch.lastblood_type = wbIntRange(src.lastblood_type, 1, 4, "Tipe hadiah Last Blood");
  if (src.lastblood_count !== undefined) patch.lastblood_count = wbIntRange(src.lastblood_count, 0, 2000000000, "Jumlah hadiah Last Blood");
  if (src.rank_bonus !== undefined) {
    if (!Array.isArray(src.rank_bonus) || src.rank_bonus.length > 20) throw new Error("Hadiah peringkat maksimum 20 baris.");
    patch.rank_bonus = src.rank_bonus.map((r: unknown) => {
      if (!isObject(r)) throw new Error("Baris hadiah peringkat tidak valid.");
      const start = wbIntRange(r.start, 1, 100000, "Peringkat awal");
      const end = wbIntRange(r.end, start, 100000, "Peringkat akhir");
      return { start, end, type: wbIntRange(r.type, 1, 4, "Tipe hadiah"), count: wbIntRange(r.count, 0, 2000000000, "Jumlah hadiah") };
    });
  }
  // v1.2.1: per hero: Darah (hp), Damage (attack), Armor. Kosong/null = nilai ASLI game. Regen selalu 0.
  if (src.boss_stats !== undefined) {
    if (!Array.isArray(src.boss_stats) || src.boss_stats.length > 10) throw new Error("Daftar statistik hero maksimum 10 baris.");
    const optInt = (raw: unknown, min: number, max: number, label: string): number | null =>
      raw === undefined || raw === null || raw === "" ? null : wbIntRange(raw, min, max, label);
    const rows = src.boss_stats.map((r: unknown) => {
      if (!isObject(r)) throw new Error("Baris statistik hero tidak valid.");
      const name = typeof r.boss_name === "string" ? r.boss_name.trim() : "";
      const orig = WB_ORIG[name];
      if (!orig) throw new Error("Hero tidak dikenal: " + name + ". Pilihan: alchemist, beholder, centaur.");
      const hp = optInt(r.hp !== undefined ? r.hp : r.total_hp, 1, 2000000000, `Darah ${name}`);
      const atk = optInt(r.attack, 1, 2000000000, `Damage ${name}`);
      const arm = optInt(r.armor, 0, 2000000000, `Armor ${name}`);
      return {
        boss_name: name,
        hp_custom: hp,
        attack_custom: atk,
        armor_custom: arm,
        total_hp: hp ?? orig.hp,
        attack: atk ?? orig.attack,
        armor: arm ?? orig.armor,
        regen_per_sec: 0,
        damage_factor: null,
        updated_at: new Date().toISOString(),
      };
    });
    if (rows.length) await requireData<any>(service.from("game_wb_boss_stats").upsert(rows, { onConflict: "boss_name" }).select("*"));
  }
  // Constraint database (interval >= durasi) ikut menjaga konsistensi; pesan galat dari Postgres diteruskan apa adanya.
  const saved = await requireData<any>(service.from("game_wb_settings").update(patch).eq("id", 1).select("*").single());
  // v1.2.1: Darah/Damage/Armor baru langsung dipakai pertarungan yang sedang berjalan (HP sisa tidak pernah naik).
  let applied = 0;
  if (src.boss_stats !== undefined) {
    const ap = await service.rpc("game_wb_admin_apply_boss_stats");
    if (ap.error) throw Object.assign(new Error("Statistik tersimpan, tetapi gagal diterapkan ke pertarungan berjalan. Jalankan SQL GABUNGAN v1_2_1. (" + ap.error.message + ")"), { status: 503 });
    applied = Number(ap.data) || 0;
  }
  // v1.3.1: ganti bos langsung (bos lama mati, bos terpilih muncul dengan statistik baru + HP penuh).
  let swappedMatch: unknown = null;
  if (src.swap_boss !== undefined && src.swap_boss !== null && src.swap_boss !== "") {
    const sb = typeof src.swap_boss === "string" ? src.swap_boss.trim() : "";
    if (!WB_BOSS_ORDER.includes(sb)) throw new Error("Bos yang diganti harus salah satu dari: beholder, centaur, alchemist.");
    swappedMatch = await requireData<any>(service.rpc("game_wb_admin_open_now", { p_boss: sb }));
  }
  return { settings: saved, applied_matches: applied, swapped_match: swappedMatch };
}
async function worldBossOpenNow(body: Record<string, unknown>) {
  cleanText(body.reason, 4, 500, "Alasan membuka Bos Dunia");
  const boss = typeof body.boss_name === "string" && body.boss_name.trim() ? body.boss_name.trim() : null;
  if (boss !== null && !WB_BOSS_ORDER.includes(boss)) throw new Error("Boss harus salah satu dari: beholder, centaur, alchemist.");
  return { match: await requireData<any>(service.rpc("game_wb_admin_open_now", { p_boss: boss })) };
}
// v1.2.3: ubah HP pertarungan berjalan secara realtime. mode: kill | full | set | percent.
async function worldBossSetHp(body: Record<string, unknown>) {
  cleanText(body.reason, 4, 500, "Alasan mengubah HP Bos Dunia");
  const mode = typeof body.mode === "string" ? body.mode.trim() : "";
  if (!["kill", "full", "set", "percent"].includes(mode)) throw new Error("Mode HP harus kill, full, set, atau percent.");
  let value: number | null = null;
  if (mode === "set" || mode === "percent") {
    value = Number(body.value);
    if (!Number.isFinite(value) || value < 0) throw new Error("Nilai HP harus angka 0 atau lebih.");
    if (mode === "percent" && value > 100) throw new Error("Persen HP maksimal 100.");
    if (mode === "set" && value > 2000000000) throw new Error("HP maksimal 2.000.000.000.");
  }
  const { data, error } = await service.rpc("game_wb_admin_set_hp", { p_mode: mode, p_value: value });
  if (error) throw Object.assign(new Error(error.message.includes("game_wb_admin_set_hp") ? "Jalankan SQL GABUNGAN v1_2_3 di Supabase dulu. (" + error.message + ")" : error.message), { status: error.message.includes("game_wb_admin_set_hp") ? 503 : 400 });
  return { match: data };
}
async function worldBossEndNow(body: Record<string, unknown>) {
  cleanText(body.reason, 4, 500, "Alasan mengakhiri Bos Dunia");
  return { ended: await requireData<number>(service.rpc("game_wb_admin_end_now")) };
}

// ---------------- v17.14.17: pencatatan perintah admin yang konsisten ----------------
// Perintah yang mengubah apa yang dilihat pemain di game. Dicatat dengan alasan + ringkasan,
// lalu dashboard diberi broadcast agar semua tab admin menampilkan aktivitasnya seketika.
const COMMAND_ACTIVITY_ACTIONS = new Set([
  "save_cave_boss_schedule", "trigger_cave_boss_now", "clear_cave_boss_override", "save_event_store",
  "save_world_boss_settings", "world_boss_open_now", "world_boss_end_now", "world_boss_set_hp",
]);
// Dua aksi ini sudah mencatat aktivitasnya sendiri; di sini hanya perlu broadcast.
const BROADCAST_ONLY_ACTIONS = new Set(["create_reward_code", "set_reward_code_enabled", "update_reward_code", "delete_reward_code"]);

function describeAdminCommand(action: string, body: Record<string, unknown>): Record<string, unknown> {
  const details: Record<string, unknown> = {
    reason: typeof body.reason === "string" ? body.reason.trim().slice(0, 500) : "",
  };
  if (action === "save_cave_boss_schedule" && Array.isArray(body.hours)) {
    details.slot_aktif = (body.hours as unknown[]).filter((h) => isObject(h) && h.enabled === true).length;
    details.total_slot = (body.hours as unknown[]).length;
  } else if (action === "trigger_cave_boss_now") {
    details.boss_id = String(body.boss_id ?? "");
    details.boss_name = String(body.boss_name ?? "");
    details.difficulty = String(body.difficulty ?? "");
    details.hp_multiplier = Number(body.hp_multiplier ?? 1);
    details.duration_minutes = Number(body.duration_minutes ?? 0);
  } else if (action === "world_boss_open_now") {
    details.boss_name = String(body.boss_name ?? "");
  } else if (action === "world_boss_set_hp") {
    details.mode = String(body.mode ?? "");
    details.value = body.value === undefined || body.value === null ? "" : String(body.value);
  } else if (action === "save_world_boss_settings") {
    const src = isObject(body.settings) ? body.settings : body;
    details.kolom = Object.keys(src).filter((k) => k !== "reason" && k !== "action" && k !== "settings").slice(0, 20);
    if (src.auto_mode !== undefined) details.mode = src.auto_mode === true ? "otomatis" : "manual: " + String(src.fixed_boss ?? "");
    if (typeof src.swap_boss === "string" && src.swap_boss) details.ganti_bos = src.swap_boss;
    if (Array.isArray(src.boss_stats)) details.hero = (src.boss_stats as unknown[]).map((r) => isObject(r) ? `${String(r.boss_name)}: hp=${r.hp ?? r.total_hp ?? "asli"}, damage=${r.attack ?? "asli"}, armor=${r.armor ?? "asli"}` : "").filter(Boolean);
  } else if (action === "save_event_store") {
    const cfg = isObject(body.config) ? body.config : {};
    details.title = String(cfg.title ?? "").slice(0, 80);
    details.enabled = cfg.enabled === true;
    details.recurrence = String(cfg.recurrence ?? "");
    details.item_count = Array.isArray(body.items) ? (body.items as unknown[]).length : 0;
  }
  return details;
}

// ---------------- v1.1.2: Hapus Akun Pemain ----------------
// Memanggil RPC admin_delete_google_player (satu transaksi). Konfirmasi wajib: ID pemain diketik ulang + alasan.
async function deleteGooglePlayer(adminId: string, adminName: string, body: Record<string, unknown>) {
  const playerUuid = uuid(body.player_uuid, "UUID pemain");
  const confirmId = cleanText(String(body.confirm_player_id ?? ""), 1, 40, "ID pemain konfirmasi");
  const reason = cleanText(body.reason, 4, 500, "Alasan penghapusan akun");
  const { data: done, error: delError } = await service.rpc("admin_delete_google_player", {
    p_player_uuid: playerUuid, p_confirm_player_id: confirmId, p_admin_user_id: adminId, p_reason: reason,
  });
  if (delError) {
    console.error("admin_delete_google_player gagal:", delError.code, delError.message);
    // P0001 = raise exception dari fungsi SQL (ID tidak cocok, pemain tidak ada, dst): tampilkan apa adanya.
    if (delError.code === "P0001") throw Object.assign(new Error(delError.message), { status: 400 });
    throw Object.assign(new Error("Hapus akun gagal di database: " + delError.message), { status: 500, dbDetail: `${delError.code ?? ""} ${delError.message}` });
  }
  await publishRealtimeBroadcast("google-admin-dashboard", "google_player_changed", {
    player_uuid: playerUuid, resource: "player_deleted", updated_at: new Date().toISOString(),
  });
  console.log(`Akun pemain dihapus oleh ${adminName}: ${done?.player_id}`);
  return done;
}


// ---------------- v1.1.4: LOG ERROR per kategori ----------------
const ERROR_CATEGORIES = ["edge_player", "edge_admin", "auth", "database", "game_crash", "game_error"] as const;
type ErrorCategory = typeof ERROR_CATEGORIES[number];
const ERROR_COLUMNS = "id,category,severity,source,action,status_code,message,player_uuid,player_name,device_id,app_version,occurrences,resolved,created_at,last_at";

async function logAdminError(category: string, action: string, message: string, status: number | null, detail = "", actor = "") {
  try {
    const { error } = await service.rpc("game_log_error", {
      p_category: category, p_severity: category === "auth" ? "warning" : "error", p_source: "game-admin",
      p_action: action, p_status: status, p_message: message, p_detail: detail,
      p_player: null, p_player_name: actor, p_device: "", p_version: "",
    });
    if (error) console.error("logAdminError gagal:", error.message);
  } catch (e) { console.error("logAdminError gagal:", (e as Error).message); }
}

function classifyAdminError(e: Error & { status?: number }): string | null {
  const status = e.status ?? 400;
  const msg = String(e.message ?? "");
  if (status === 401 || status === 403) return "auth";
  if (status >= 500) return /database|sql|rpc|relation|column|schema|violates|permission denied|does not exist/i.test(msg) ? "database" : "edge_admin";
  if (e instanceof TypeError || e instanceof ReferenceError || e instanceof SyntaxError || e instanceof RangeError) return "edge_admin";
  return null; // kesalahan input admin biasa (400) tidak dicatat
}

function errorCategoryOf(value: unknown): ErrorCategory | null {
  return typeof value === "string" && (ERROR_CATEGORIES as readonly string[]).includes(value) ? value as ErrorCategory : null;
}

async function listErrorLogs(body: Record<string, unknown>) {
  const category = errorCategoryOf(body.category);
  const onlyOpen = body.only_open === true;
  const limit = Math.min(300, Math.max(1, Math.floor(Number(body.limit ?? 100)) || 100));
  let query = service.from("game_error_logs").select(ERROR_COLUMNS + ",detail").order("last_at", { ascending: false }).limit(limit);
  if (category) query = query.eq("category", category);
  if (onlyOpen) query = query.eq("resolved", false);
  const rows = await requireData<any[]>(query);
  const counts: Record<string, { total: number; open: number }> = {};
  for (const c of ERROR_CATEGORIES) counts[c] = { total: 0, open: 0 };
  const all = await requireData<any[]>(service.from("game_error_logs").select("category,resolved").limit(6000));
  for (const r of all) {
    const c = counts[r.category] ?? (counts[r.category] = { total: 0, open: 0 });
    c.total++; if (!r.resolved) c.open++;
  }
  // Detail panjang dipotong di daftar; ambil lengkap lewat get_error_log.
  const trimmed = rows.map((r) => ({ ...r, detail_length: String(r.detail ?? "").length, detail: String(r.detail ?? "").slice(0, 3000) }));
  return { rows: trimmed, counts, categories: ERROR_CATEGORIES };
}

async function getErrorLog(body: Record<string, unknown>) {
  const id = Math.floor(Number(body.id));
  if (!Number.isFinite(id) || id < 1) throw new Error("ID log tidak valid.");
  const row = await requireData<any>(service.from("game_error_logs").select("*").eq("id", id).maybeSingle());
  if (!row) throw Object.assign(new Error("Log tidak ditemukan (mungkin sudah dihapus)."), { status: 404 });
  return row;
}

function errorIds(body: Record<string, unknown>): number[] {
  const ids = Array.isArray(body.ids) ? (body.ids as unknown[]).map((v) => Math.floor(Number(v))).filter((n) => Number.isFinite(n) && n > 0) : [];
  return ids.slice(0, 500);
}

async function resolveErrorLogs(body: Record<string, unknown>) {
  const resolved = body.resolved !== false;
  const ids = errorIds(body);
  const category = errorCategoryOf(body.category);
  let query = service.from("game_error_logs").update({ resolved }).select("id");
  if (ids.length) query = query.in("id", ids);
  else if (category) query = query.eq("category", category).eq("resolved", !resolved);
  else throw new Error("Pilih log atau kategori yang akan ditandai.");
  const rows = await requireData<any[]>(query);
  return { updated: rows.length };
}

async function deleteErrorLogs(body: Record<string, unknown>) {
  const ids = errorIds(body);
  const category = errorCategoryOf(body.category);
  let query = service.from("game_error_logs").delete().select("id");
  if (ids.length) query = query.in("id", ids);
  else if (category) {
    query = query.eq("category", category);
    if (body.only_resolved === true) query = query.eq("resolved", true);
  } else if (body.all === true) {
    query = query.gt("id", 0);
    if (body.only_resolved === true) query = query.eq("resolved", true);
  } else throw new Error("Pilih log, kategori, atau semua log yang akan dihapus.");
  const rows = await requireData<any[]>(query);
  return { deleted: rows.length };
}

Deno.serve(async (request: Request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return fail("Gunakan POST.", 405);
  let actionLabel = "";
  let actorEmail = "";
  try {
    const body = await request.json().catch(() => null);
    if (!isObject(body)) return fail("Body JSON tidak valid.");
    actionLabel = String(body.action ?? "");
    const { user, admin } = await requireAdmin(request, body);
    actorEmail = actorLabel(user);
    const action = body.action;
    let result: unknown;
    if (action === "list_google_players") result = await listGooglePlayers();
    else if (action === "list_reward_codes") result = await listRewardCodes();
    else if (action === "list_reward_code_claims") result = await listRewardCodeClaims(body);
    else if (action === "list_player_mail") result = await listPlayerMail();
    else if (action === "list_google_activity") result = await listGoogleActivity();
    else if (action === "send_player_mail") result = await sendPlayerMail(user.id, actorLabel(user), body);
    else if (action === "clear_player_gear") result = await clearPlayerGear(user.id, actorLabel(user), body);
    else if (action === "set_player_level") result = await setPlayerLevel(user.id, actorLabel(user), body);
    else if (action === "delete_google_player") result = await deleteGooglePlayer(user.id, actorLabel(user), body);
    else if (action === "create_reward_code") result = await createRewardCode(user.id, body);
    else if (action === "set_reward_code_enabled") result = await setRewardCodeEnabled(user.id, body);
    else if (action === "update_reward_code") result = await updateRewardCode(user.id, body);
    else if (action === "delete_reward_code") result = await deleteRewardCode(user.id, body);
    else if (action === "get_cave_boss_admin") result = await getCaveBossAdmin();
    else if (action === "save_cave_boss_schedule") result = await saveCaveBossSchedule(user.id, body);
    else if (action === "trigger_cave_boss_now") result = await triggerCaveBossNow(user.id, body);
    else if (action === "clear_cave_boss_override") result = await clearCaveBossOverride(user.id, body);
    else if (action === "get_event_store_admin") result = await getEventStoreAdmin();
    else if (action === "save_event_store") result = await saveEventStore(user.id, body);
    else if (action === "get_world_boss_admin") result = await getWorldBossAdmin();
    else if (action === "save_world_boss_settings") result = await saveWorldBossSettings(body);
    else if (action === "world_boss_open_now") result = await worldBossOpenNow(body);
    else if (action === "world_boss_end_now") result = await worldBossEndNow(body);
    else if (action === "world_boss_set_hp") result = await worldBossSetHp(body);
    else if (action === "list_error_logs") result = await listErrorLogs(body);
    else if (action === "get_error_log") result = await getErrorLog(body);
    else if (action === "resolve_error_logs") result = await resolveErrorLogs(body);
    else if (action === "delete_error_logs") result = await deleteErrorLogs(body);
    else if (action === "whoami") {
      result = { admin: { user_id: user.id, email: actorLabel(user), role: admin.role } };
    } else return fail("Aksi admin tidak dikenal.");
    // v17.14.17: catat perintah dengan alasan/detail lengkap, lalu broadcast ke dashboard admin.
    // Kegagalan pencatatan/broadcast tidak boleh menggagalkan perintah yang sudah tersimpan.
    const actionName = String(action);
    if (COMMAND_ACTIVITY_ACTIONS.has(actionName)) {
      await recordAdminActivity(user.id, actorLabel(user), `admin_${actionName}`, null, describeAdminCommand(actionName, body));
    }
    if (COMMAND_ACTIVITY_ACTIONS.has(actionName) || BROADCAST_ONLY_ACTIONS.has(actionName)) {
      await publishRealtimeBroadcast("google-admin-dashboard", "google_player_changed", {
        resource: actionName, updated_at: new Date().toISOString(),
      });
    }
    return json({ ok: true, data: result });
  } catch (error) {
    const status = Number((error as { status?: number }).status ?? 400);
    const message = error instanceof Error ? error.message : "Permintaan gagal.";
    // v1.1.4: catat ke panel admin. Aksi baca/kelola log sendiri tidak dicatat agar tidak berputar.
    const category = error instanceof Error ? classifyAdminError(error as Error & { status?: number }) : null;
    if (category && !/_error_logs?$/.test(actionLabel)) {
      await logAdminError(category, actionLabel || "(tanpa aksi)", message, status, (((error as { dbDetail?: string }).dbDetail ? "DB: " + (error as { dbDetail?: string }).dbDetail + "\n" : "") + String((error as Error).stack ?? "")).slice(0, 4000), actorEmail);
    }
    return fail(message, status >= 400 && status <= 599 ? status : 500);
  }
});
