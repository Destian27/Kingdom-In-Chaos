package com.destian.dtp;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/**
 * v1.2.3: BOS DUNIA - damage langsung dari karakter.
 *
 * Hook native (game_runtime_bridge.cpp) menjumlahkan damage akhir tiap pukulan ke bos dunia. Kelas ini membacanya
 * tiap ~1 detik dan mengirimnya ke server (aksi wb_hit) sehingga HP bos turun SEKETIKA, bukan menunggu pertarungan
 * selesai. Balasan server juga dipakai untuk mematikan bos di game bila HP server sudah 0, atau bila admin mengganti /
 * mengakhiri pertarungan (bos langsung mati dan layar hasil muncul).
 *
 * Skor game hanya Poin (peringkat); HP bos TIDAK lagi diambil dari skor selama damage langsung aktif.
 */
final class WorldBossLive {
    private static final String TAG = "KicWbLive";
    private static final String KEYS = "alchemist,beholder,centaur";
    private static final long TICK_MS = 1000L;
    private static final long MAX_ARMED_MS = 100L * 60L * 1000L;
    private static final int MAX_FAILURES = 6;

    private static final Object STATE = new Object();
    private static final Object TICK = new Object();
    private static Thread worker;
    private static volatile boolean armed;
    private static volatile String ticket = "";
    private static volatile long armedAt;
    private static long pending;
    private static int failures;
    private static int idleTicks;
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
            failures = 0;
            idleTicks = 0;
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
     * Akhir pertarungan (game mengirim hasil): kirim sisa damage, lalu matikan penghitung. Dipanggil SEBELUM hasil/skor
     * diteruskan ke server supaya HP bos sudah memuat seluruh damage.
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
                // v1.4.0: kiriman AKHIR selalu dikirim (walau damage 0): server menutup tiket, memulai jeda serang ulang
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

    private static void loop(String mine) {
        while (armed && mine.equals(ticket)) {
            try { Thread.sleep(TICK_MS); } catch (InterruptedException e) { return; }
            if (!armed || !mine.equals(ticket)) return;
            if (System.currentTimeMillis() - armedAt > MAX_ARMED_MS) {
                synchronized (STATE) { armed = false; }
                NativeGameRuntimeBridge.wbDisarm();
                return;
            }
            synchronized (TICK) {
                if (!armed || !mine.equals(ticket)) return;
                try {
                    pending += NativeGameRuntimeBridge.wbTakeDamage();
                    // Tanpa damage baru: tetap tanya server tiap 2 detik (bos bisa sudah dikalahkan pemain lain / admin).
                    if (pending <= 0L && ++idleTicks < 2) continue;
                    idleTicks = 0;
                    send(pending, false);
                    pending = 0L;
                    failures = 0;
                } catch (IOException e) {
                    if (++failures >= MAX_FAILURES) {
                        Log.w(TAG, "Server tidak menjawab " + failures + "x, damage langsung dihentikan: " + e.getMessage());
                        synchronized (STATE) { armed = false; }
                        NativeGameRuntimeBridge.wbDisarm();
                        return;
                    }
                } catch (Throwable e) {
                    Log.w(TAG, "wb_hit galat: " + e);
                }
            }
        }
    }

    /** Mengirim damage ke server (0 = hanya membaca keadaan) dan menerapkan jawabannya ke game. */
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
