package com.destian.dtp;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/**
 * v1.4.2: BOS DUNIA - damage dihitung di perangkat, dikirim ke server SEKALI saja di akhir pertarungan.
 *
 * Hook native (game_runtime_bridge.cpp) menjumlahkan damage akhir tiap pukulan ke bos dunia. Kelas ini hanya
 * mengumpulkannya di perangkat (tiap ~1 detik dipindah dari penghitung native ke memori, TANPA mengirim apa pun ke
 * server). HP bos di server TIDAK lagi diubah tiap saat; hanya saat game mengirim hasil pertarungan (semua karakter
 * mati ATAU bos mati) total damage dikirim satu kali (wb_hit final) dan server menyimpan sisa HP terakhir.
 *
 * Skor game hanya Poin (peringkat).
 */
final class WorldBossLive {
    private static final String TAG = "KicWbLive";
    private static final String KEYS = "alchemist,beholder,centaur";
    private static final long TICK_MS = 1000L;
    private static final long MAX_ARMED_MS = 100L * 60L * 1000L;

    private static final Object STATE = new Object();
    private static final Object TICK = new Object();
    private static Thread worker;
    private static volatile boolean armed;
    private static volatile String ticket = "";
    private static volatile long armedAt;
    private static long pending;
    private static boolean sentAny;

    private WorldBossLive() { }

    /** Dipanggil LocalAuthServer setelah server memberi tiket pertarungan (wb_start sukses, status 1). */
    static void arm(String newTicket) {
        if (newTicket == null || !newTicket.matches("[0-9a-f]{32}")) return;
        String state = NativeGameRuntimeBridge.installWorldBossHooks();
        if (state == null || !state.startsWith("OK|")) {
            Log.w(TAG, "Hook damage Bos Dunia tidak aktif: " + state);
            return;
        }
        synchronized (STATE) {
            stopWorkerLocked();
            if (!NativeGameRuntimeBridge.wbArm(KEYS)) {
                Log.w(TAG, "wbArm gagal");
                return;
            }
            ticket = newTicket;
            armedAt = System.currentTimeMillis();
            pending = 0L;
            sentAny = false;
            armed = true;
            final String mine = newTicket;
            Thread t = new Thread(new Runnable() {
                @Override public void run() { loop(mine); }
            }, "kic-wb-live");
            t.setDaemon(true);
            worker = t;
            t.start();
        }
        Log.i(TAG, "Damage langsung aktif (" + state + ")");
    }

    /**
     * Akhir pertarungan (game mengirim hasil: karakter mati atau bos mati): kirim TOTAL damage satu kali, lalu matikan
     * penghitung. Dipanggil SEBELUM hasil/skor diteruskan ke server supaya HP bos terakhir sudah tersimpan.
     */
    static void finish() {
        if (!armed) return;
        synchronized (STATE) {
            if (!armed) return;
            armed = false;
            stopWorkerLocked();
        }
        synchronized (TICK) {
            try {
                pending += NativeGameRuntimeBridge.wbTakeDamage();
                // v1.4.2: ini SATU-SATUNYA kiriman damage ke server. Selalu dikirim (walau damage 0): server menutup tiket, memulai jeda serang ulang
                // dan mengembalikan sisa HP bos (final_pct: mis. 67 bila semua karakter mati saat bos 67%, 0 bila bos mati).
                try {
                    send(pending, true);
                    pending = 0L;
                } catch (IOException first) {
                    try { Thread.sleep(400L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    try { send(pending, true); pending = 0L; } catch (IOException second) { Log.w(TAG, "Kiriman akhir gagal dikirim: " + second.getMessage()); }
                }
            } finally {
                Log.i(TAG, "Selesai. " + NativeGameRuntimeBridge.wbStatus());
                NativeGameRuntimeBridge.wbDisarm();
                ticket = "";
            }
        }
    }

    private static void stopWorkerLocked() {
        Thread t = worker;
        worker = null;
        if (t != null && t != Thread.currentThread()) t.interrupt();
    }

    /** Hanya memindahkan damage dari penghitung native ke memori (mencegah luapan); TIDAK ada kiriman ke server. */
    private static void loop(String mine) {
        while (armed && mine.equals(ticket)) {
            try { Thread.sleep(TICK_MS); } catch (InterruptedException e) { return; }
            if (!armed || !mine.equals(ticket)) return;
            if (System.currentTimeMillis() - armedAt > MAX_ARMED_MS) return; // berhenti menghitung; finish() tetap mengirim
            synchronized (TICK) {
                if (!armed || !mine.equals(ticket)) return;
                try {
                    pending += NativeGameRuntimeBridge.wbTakeDamage();
                } catch (Throwable e) {
                    Log.w(TAG, "wbTakeDamage galat: " + e);
                }
            }
        }
    }

    /** Mengirim total damage akhir ke server dan menerapkan jawabannya ke game. */
    private static void send(long damage, boolean last) throws IOException {
        DtpApp app = DtpApp.getInstance();
        if (app == null) throw new IOException("Aplikasi belum siap.");
        JSONObject params = new JSONObject();
        try {
            params.put("uvryid", ticket);
            params.put("damage", Math.max(0L, damage));
            if (last) params.put("final", true);
        } catch (JSONException e) {
            throw new IOException("Tidak dapat menyiapkan wb_hit.", e);
        }
        JSONObject reply = new PlayerBackend(app).worldBoss("wb_hit", params);
        if (reply == null) throw new IOException("Balasan kosong.");
        if (damage > 0L) sentAny = true;
        if (last) Log.i(TAG, "Akhir pertarungan: sisa HP bos " + reply.optDouble("final_pct", -1.0) + "%");
        long cur = reply.optLong("cur_hp", -1L);
        boolean ended = reply.optBoolean("hit_ended", false);
        long ticketMatch = reply.optLong("hit_match_id", -1L);
        long nowMatch = reply.optLong("matchid", -1L);
        boolean replaced = ticketMatch > 0L && nowMatch > 0L && ticketMatch != nowMatch;
        boolean dead = cur == 0L && (ticketMatch <= 0L || nowMatch <= 0L || ticketMatch == nowMatch);
        // Pertarungan diganti/diakhiri admin atau bos sudah mati di server -> bos di game ikut mati seketika.
        if (ended || replaced || dead) NativeGameRuntimeBridge.wbSetKill(true);
    }

    /** Untuk diagnosa (mis. laporan error). */
    static String status() {
        return "armed=" + armed + " sentAny=" + sentAny + " " + NativeGameRuntimeBridge.wbStatus();
    }
}
