package com.destian.dtp;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.opengl.GLSurfaceView;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;

/** Applies only admin-revised wallet fields to the actual Cocos native runtime. */
final class NativeGameRuntimeSync {
    private static final String TAG = "KIC-NativeSync";
    private static final String PREFS = "kic_server_runtime_state";
    private static final int MAX_RETRIES = 8;
    private static final long START_GRACE_MS = 20000L;
    private static final long RETRY_MS = 5000L;
    private static final String MAIL_PENDING_PREFIX = "mail_reward_pending_";
    private static final String MAIL_APPLIED_PREFIX = "mail_reward_applied_";
    private static volatile boolean mailReconcileRunning;
    private static volatile boolean googleWalletSyncRunning;
    private static volatile boolean bagPurgedThisSession;   // v1.3.4
    // v1.3.6: bila item peralatan belum bisa masuk (tas penuh / game belum siap / tidak terverifikasi), JANGAN diulang tiap
    // detik (reconcileClaimedMail dipanggil tiap 1 dtk). Tiap ulangan = generate + uji crash + tambah di thread GL -> lag.
    private static volatile long gearRetryNotBeforeMs;
    private static final long GEAR_RETRY_COOLDOWN_MS = 5000L;
    // v1.4.7: pemanasan uji kontrol perisai (hingga 6 percobaan) dulu butuh 6 x 5 dtk = 30 dtk game di layar depan sebelum item
    // pertama sempat dicoba. Percobaan itu hanya dihitung bila data game sudah ada dan dilindungi runGuarded, jadi jedanya dipendekkan.
    private static final long PROBE_PENDING_COOLDOWN_MS = 1500L;
    // v1.4.7: jeda minimum antar laporan 'tertunda' berbeda untuk satu surat (dulu 15 dtk sehingga alasan sebenarnya tidak sempat terkirim).
    private static final long REPORT_MIN_GAP_MS = 3000L;
    // v1.4.1: native melapor NOTICE_NOT_STORED bila addNotices tidak menyimpan entri (Pesan tetap kosong). Diulang maks. 3x berturut-turut,
    // setelah itu dianggap ditolak (dilaporkan ke admin) agar tidak berputar selamanya.
    private static volatile int noticeNotStoredStreak;
    // v1.4.6: setelah 2 kali BERTURUT-TURUT terbukti (baca-balik isi panel) bahwa Pesan tidak menampung item, item dimasukkan langsung
    // ke TAS Perlengkapan lewat jalur addGear (sudah terverifikasi sejak v1.3.7). Item tidak lagi "ditolak" hanya karena Pesan menolak.
    private static final int NOTICE_MISS_BEFORE_BAG = 2;
    // v1.3.9: laporan pengiriman ke server dibatasi (maks. 1 percobaan / 15 dtk / surat) agar tidak membanjiri saat server belum diperbarui.
    private static final java.util.Map<String, Long> reportAttemptMs = new java.util.HashMap<String, Long>();
    private static volatile String lastToastKey = "";
    private static volatile long lastToastMs;
    // v1.1.3: kirim ke server hanya saat saldo berubah, atau sebagai detak jantung tiap 10 detik.
    private static final long WALLET_HEARTBEAT_MS = 10000L;
    private static volatile boolean walletSentOnce;
    private static volatile long walletSentAtMs;
    private static volatile int walletSentCoins, walletSentDm, walletSentGoblin, walletSentLife, walletSentEyes;
    // v1.4.3: nomor urut pengamatan saldo (diambil saat saldo DIBACA, naik terus, tahan restart) agar server bisa membuang laporan basi.
    private static long walletSeq;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private NativeGameRuntimeSync() { }

    /** Capture actual native values on Cocos GL thread and report a read-only snapshot to admin. */
    static void syncGoogleWallet(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        final PlayerBackend backend = new PlayerBackend(activity.getApplicationContext());
        if (!backend.hasAccount()) { walletSentOnce = false; return; } // hanya pemain yang sudah login yang diikuti
        if (googleWalletSyncRunning) return;
        final GLSurfaceView gl = findGameSurface(activity);
        if (gl == null) return;
        googleWalletSyncRunning = true;
        try {
            gl.queueEvent(new Runnable() {
                @Override public void run() {
                    final Map<String, Integer> wallet = parseWallet(NativeGameRuntimeBridge.getWallet());
                    if (wallet == null) {
                        googleWalletSyncRunning = false;
                        return;
                    }
                    final int wCoins = wallet.get("coins"), wDm = wallet.get("dm"),
                            wGoblin = wallet.get("goblin"), wLife = wallet.get("life"),
                            wEyes = wallet.containsKey("eyes") ? wallet.get("eyes") : 0;
                    final boolean unchanged = walletSentOnce && wCoins == walletSentCoins && wDm == walletSentDm
                            && wGoblin == walletSentGoblin && wLife == walletSentLife && wEyes == walletSentEyes;
                    if (unchanged && android.os.SystemClock.elapsedRealtime() - walletSentAtMs < WALLET_HEARTBEAT_MS) {
                        googleWalletSyncRunning = false;
                        return;
                    }
                    final long seq;
                    synchronized (NativeGameRuntimeSync.class) {
                        walletSeq = Math.max(walletSeq + 1L, System.currentTimeMillis());
                        seq = walletSeq;
                    }
                    Thread upload = new Thread(new Runnable() {
                        @Override public void run() {
                            try {
                                backend.syncNativeWallet(wCoins, wDm, wGoblin, wLife, wEyes, seq);
                                walletSentCoins = wCoins; walletSentDm = wDm; walletSentGoblin = wGoblin; walletSentLife = wLife;
                                walletSentEyes = wEyes;
                                walletSentAtMs = android.os.SystemClock.elapsedRealtime();
                                walletSentOnce = true;
                            } catch (Exception error) {
                                Log.w(TAG, "Google native wallet sync deferred: " + error.getMessage());
                            } finally {
                                googleWalletSyncRunning = false;
                            }
                        }
                    }, "KIC-Google-Wallet-Upload");
                    upload.setDaemon(true);
                    upload.start();
                }
            });
        } catch (RuntimeException error) {
            googleWalletSyncRunning = false;
            Log.w(TAG, "Could not queue native wallet snapshot", error);
        }
    }

    private static volatile boolean bagPurgeRunning;
    private static volatile long bagPurgeAtMs;
    private static final long BAG_PURGE_EVERY_MS = 8000L;

    /**
     * v1.3.5: bersihkan item rusak di tas secara BERKALA (tiap ~8 dtk) selama game di depan, tidak menunggu ada surat.
     * Item rusak (pointer data kosong) membuat Perlengkapan crash dan game keluar sendiri saat dibuka. Aman dipanggil tiap detik.
     */
    static void keepBagClean(final Activity activity) {
        if (activity == null || activity.isFinishing() || bagPurgeRunning) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - bagPurgeAtMs < BAG_PURGE_EVERY_MS) return;
        final GLSurfaceView gl = findGameSurface(activity);
        if (gl == null) return;
        bagPurgeRunning = true;
        bagPurgeAtMs = now;
        try {
            gl.queueEvent(new Runnable() {
                @Override public void run() {
                    try {
                        String pr = NativeGameRuntimeBridge.purgeInvalidBagGear();
                        SharedPreferences prefs = activity.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                        prefs.edit().putString("native_bag_purge_last_result", String.valueOf(pr)).apply();
                        if (pr != null && pr.startsWith("OK|") && !pr.contains("removed=0")) {
                            Log.w(TAG, "Item rusak dibuang dari tas: " + pr);
                            toast(activity, "Perlengkapan dibersihkan: " + pr);
                        } else if (pr != null && pr.startsWith("PURGE_ABORTED")) {
                            // v1.3.6: katup pengaman native membatalkan penghapusan (terlalu banyak item dianggap rusak).
                            Log.w(TAG, "Pembersihan tas dibatalkan: " + pr);
                            toast(activity, "Pembersihan tas dibatalkan: " + pr);
                        }
                    } finally { bagPurgeRunning = false; }
                }
            });
        } catch (RuntimeException error) { bagPurgeRunning = false; }
    }

    /** v1.3.5: tampilkan kode hasil di layar (untuk screenshot) saat item ditolak / tidak bisa masuk tas. */
    private static void toast(final Activity activity, final String text) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                try { android.widget.Toast.makeText(activity, text, android.widget.Toast.LENGTH_LONG).show(); }
                catch (Throwable ignored) { }
            }
        });
    }

    /** v1.3.9: toast yang tidak berulang untuk kode yang sama dalam 20 detik (supaya bisa difoto, tidak menutupi layar). */
    private static void toastOnce(final Activity activity, String key, String text) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (key.equals(lastToastKey) && now - lastToastMs < 20000L) return;
        lastToastKey = key;
        lastToastMs = now;
        toast(activity, text);
    }

    private static String apkVersion(Context context) {
        try {
            return String.valueOf(context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName);
        } catch (Throwable ignored) { return "?"; }
    }

    /**
     * v1.3.9: laporkan nasib item surat ke server supaya admin bisa MEMASTIKAN (Riwayat Surat).
     * status: delivered (semua item sudah di panel Pesan) | item_rejected | deferred. Hanya dikirim saat keadaan berubah;
     * bila gagal terkirim, dicoba lagi pada siklus berikutnya (jeda 15 dtk).
     */
    private static void reportDelivery(final Context app, final String mailId, final String status,
                                       final String code, final int done, final int total) {
        if (app == null || mailId == null || mailId.isEmpty() || total <= 0) return;
        final String id = mailId.toLowerCase(java.util.Locale.US);
        final SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        final String stateKey = "mail_delivery_state_" + id;
        final String safeCode = code == null ? "" : code;
        final String state = status + "|" + safeCode + "|" + done + "/" + total;
        if (state.equals(prefs.getString(stateKey, ""))) return;
        // v1.4.1: status AKHIR (delivered / item_rejected) tidak boleh kena jeda 15 dtk. Dulu laporan "deferred" lalu "delivered" dalam
        // <15 dtk membuat laporan akhir terbuang (jurnal surat sudah dihapus sehingga tidak diulang) dan admin terus melihat "Tertunda".
        final boolean finalState = "delivered".equals(status) || "item_rejected".equals(status);
        if (!finalState) {
            long now = android.os.SystemClock.elapsedRealtime();
            synchronized (reportAttemptMs) {
                Long last = reportAttemptMs.get(id);
                if (last != null && now - last < REPORT_MIN_GAP_MS) return;
                reportAttemptMs.put(id, now);
            }
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                // Status akhir dicoba sampai 4x (jeda 0/2/5/10 dtk) karena tidak ada siklus lain yang mengulangnya.
                final int attempts = finalState ? 4 : 1;
                final long[] waits = {0L, 2000L, 5000L, 10000L};
                for (int attempt = 0; attempt < attempts; attempt++) {
                    try {
                        if (waits[attempt] > 0L) Thread.sleep(waits[attempt]);
                        JSONObject body = new JSONObject();
                        body.put("mail_id", id);
                        body.put("status", status);
                        body.put("code", safeCode);
                        body.put("done", done);
                        body.put("total", total);
                        body.put("apk", apkVersion(app));
                        new PlayerBackend(app).reportMailDelivery(body);
                        prefs.edit().putString(stateKey, state).apply();
                        return;
                    } catch (Exception error) {
                        Log.w(TAG, "Laporan pengiriman surat tertunda: " + error.getMessage());
                    }
                }
            }
        }, "KIC-Mail-Report");
        t.setDaemon(true);
        t.start();
    }

    /** Queue a claimed mail reward locally. No currency is modified here. */
    static boolean queueClaimedMail(Context context, JSONObject mail) {
        if (context == null || mail == null) return false;
        String mailId = mail.optString("mail_id", "").trim();
        if (!mailId.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) return false;
        JSONObject rewards = mail.optJSONObject("reward_config");
        if (rewards == null) {
            JSONObject claimResult = mail.optJSONObject("claim_result");
            rewards = claimResult == null ? null : claimResult.optJSONObject("rewards");
        }
        if (rewards == null) return false;
        int coins = safeReward(rewards, "coins");
        int crystals = safeReward(rewards, "crystals");
        int goblin = safeReward(rewards, "goblin_coins");
        int meat = safeReward(rewards, "meat");
        int eyes = safeReward(rewards, "event_eyes");
        org.json.JSONArray gear = sanitizeGear(rewards.optJSONArray("gear"));
        boolean clearGear = rewards.optInt("clear_gear", 0) == 1;
        int setLevel = safeHeroLevel(rewards);   // v1.4.5: perintah admin "Edit Level" (1..90, 0 = tidak ada)
        if (coins == 0 && crystals == 0 && goblin == 0 && meat == 0 && eyes == 0 && gear.length() == 0 && !clearGear && setLevel == 0) return false;

        Context app = context.getApplicationContext();
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String pendingKey = MAIL_PENDING_PREFIX + mailId.toLowerCase(java.util.Locale.US);
        String appliedKey = MAIL_APPLIED_PREFIX + mailId.toLowerCase(java.util.Locale.US);
        if (prefs.contains(appliedKey) || prefs.contains(pendingKey)) return false;
        JSONObject record = new JSONObject();
        try {
            record.put("mail_id", mailId);
            record.put("created_at", mail.optString("created_at", ""));
            record.put("coins", coins);
            record.put("crystals", crystals);
            record.put("goblin_coins", goblin);
            record.put("meat", meat);
            record.put("event_eyes", eyes);
            // v1.1.2: item peralatan + penghitung unit yang sudah masuk tas (anti-ganda saat retry).
            record.put("gear", gear);
            record.put("gear_done", 0);
            record.put("clear_gear", clearGear);   // v1.3.2: hapus semua perlengkapan di tas (bukan yang dipakai)
            record.put("clear_done", false);
            record.put("set_level", setLevel);     // v1.4.5: level SEMUA hero yang sudah dimiliki
            record.put("level_done", false);
        } catch (Exception ignored) { return false; }
        boolean queued = prefs.edit().putString(pendingKey, record.toString()).commit();
        // v1.4.6: surat berisi item sudah DITERIMA APK. Dilaporkan sebagai "Tertunda" supaya di Riwayat Surat admin bisa membedakan
        // "surat belum sampai ke APK" (tidak ada laporan sama sekali) dari "sudah sampai tetapi item belum masuk" (ada laporan).
        if (queued && gear.length() > 0) {
            int queuedUnits = 0;
            for (int qi = 0; qi < gear.length(); qi++) {
                JSONObject qg = gear.optJSONObject(qi);
                if (qg != null) queuedUnits += qg.optInt("count", 0);
            }
            reportDelivery(app, mailId, "deferred", "APK menerima surat; menunggu game siap memasukkan item", 0, queuedUnits);
        }
        return queued;
    }

    /**
     * v17.14.19: antrekan hadiah kode hadiah ke saldo native. Memakai jurnal yang sama dengan Surat;
     * claim_id (UUID dari server) menjadi kunci anti-ganda sehingga satu klaim hanya dikreditkan sekali.
     */
    static boolean queueCodeClaim(Context context, String claimId, JSONObject rewards) {
        if (context == null || rewards == null || claimId == null) return false;
        try {
            JSONObject pseudoMail = new JSONObject();
            pseudoMail.put("mail_id", claimId.trim());
            pseudoMail.put("created_at", "");
            pseudoMail.put("reward_config", rewards);
            return queueClaimedMail(context, pseudoMail);
        } catch (Exception ignored) { return false; }
    }

    /** v17.14.21: status jurnal sebuah klaim: "applied" (sudah masuk saldo game), "pending" (menunggu) atau "none". */
    static String claimState(Context context, String claimId) {
        if (context == null || claimId == null) return "none";
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String id = claimId.trim().toLowerCase(java.util.Locale.US);
        if (prefs.contains(MAIL_APPLIED_PREFIX + id)) return "applied";
        if (prefs.contains(MAIL_PENDING_PREFIX + id)) return "pending";
        return "none";
    }

    /** v1.1.2: buang entri gear yang tidak valid (index 1..999, kualitas 0..5, jumlah 1..99, maks. 10 jenis). */
    static org.json.JSONArray sanitizeGear(org.json.JSONArray raw) {
        org.json.JSONArray out = new org.json.JSONArray();
        if (raw == null) return out;
        try {
            for (int i = 0; i < raw.length() && out.length() < 10; i++) {
                JSONObject g = raw.optJSONObject(i);
                if (g == null) continue;
                int index = g.optInt("index", 0), quality = g.optInt("quality", 0), count = g.optInt("count", 0);
                if (index < 1 || index > 999 || quality < 0 || quality > 5 || count < 1 || count > 99) continue;
                JSONObject c = new JSONObject();
                c.put("index", index); c.put("quality", quality); c.put("count", count);
                out.put(c);
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** v17.14.21: apakah hadiah ini punya bagian yang harus masuk ke saldo native (Koin/Kristal/Goblin/Daging). */
    static boolean hasNativeReward(JSONObject rewards) {
        if (rewards == null) return false;
        return safeReward(rewards, "coins") > 0 || safeReward(rewards, "crystals") > 0
                || safeReward(rewards, "goblin_coins") > 0 || safeReward(rewards, "meat") > 0
                || safeReward(rewards, "event_eyes") > 0
                || sanitizeGear(rewards.optJSONArray("gear")).length() > 0
                || rewards.optInt("clear_gear", 0) == 1
                || safeHeroLevel(rewards) > 0;   // v1.4.5
    }

    /** v17.14.21: hasil terakhir percobaan memasukkan hadiah ke libgame.so (untuk diagnosis di layar). */
    static String lastNativeResult(Context context) {
        if (context == null) return "";
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("native_mail_last_result", "");
    }

    /** v1.4.5: level hero perintah admin; hanya 1..90 (angka yang tampil di layar) yang dianggap sah. */
    static int safeHeroLevel(JSONObject rewards) {
        if (rewards == null) return 0;
        int level = rewards.optInt("set_level", 0);
        return (level >= 1 && level <= 90) ? level : 0;
    }

    /**
     * v1.4.5: apakah perintah level ini sudah basi? Basi bila ada perintah level LEBIH BARU yang masih menunggu, atau sudah ada
     * perintah level yang lebih baru yang sudah dijalankan. Urutan jurnal surat adalah urutan UUID (acak), jadi tanpa ini dua kali
     * Simpan beruntun bisa menghasilkan level lama sebagai hasil akhir. created_at dari server berformat sama, jadi urut teks = urut waktu.
     */
    private static boolean levelCommandStale(SharedPreferences prefs, String ownKey, String madeAt) {
        if (madeAt == null || madeAt.length() == 0) return false;
        String lastApplied = prefs.getString("native_level_last_created_at", "");
        if (lastApplied.length() > 0 && madeAt.compareTo(lastApplied) <= 0) return true;
        for (String other : pendingMailKeys(prefs)) {
            if (other.equals(ownKey)) continue;
            try {
                JSONObject o = new JSONObject(prefs.getString(other, "{}"));
                if (o.optInt("set_level", 0) > 0 && !o.optBoolean("level_done", false)
                        && o.optString("created_at", "").compareTo(madeAt) > 0) return true;
            } catch (Exception ignored) { }
        }
        return false;
    }

    private static int safeReward(JSONObject rewards, String key) {
        long value = rewards.optLong(key, 0L);
        if (value < 0L) return 0;
        return (int) Math.min(Integer.MAX_VALUE, value);
    }

    /**
     * Recover claimed letters after app restarts, then apply their wallet deltas
     * on the native Cocos GL thread. The journal stores absolute targets before
     * the native call, so partial retries do not duplicate a completed currency.
     */
    static void reconcileClaimedMail(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        final PlayerBackend backend = new PlayerBackend(activity.getApplicationContext());
        if (!backend.hasAccount() || mailReconcileRunning) {
            applyPendingMailRewards(activity);
            return;
        }
        mailReconcileRunning = true;
        Thread worker = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Context appCtx = activity.getApplicationContext();
                    boolean pulled = false;
                    try {
                        // v17.14.20: server mengklaim surat admin otomatis lalu mengembalikan semua klaim.
                        JSONObject pull = backend.pullRewards();
                        JSONArray claims = pull == null ? null : pull.optJSONArray("claims");
                        if (claims != null) {
                            for (int i = 0; i < claims.length(); i++) {
                                JSONObject claim = claims.optJSONObject(i);
                                if (claim == null) continue;
                                queueCodeClaim(appCtx, claim.optString("claim_id", ""), claim.optJSONObject("rewards"));
                            }
                        }
                        pulled = true;
                    } catch (Exception pullError) {
                        Log.w(TAG, "pull_rewards belum tersedia, memakai jalur lama: " + pullError.getMessage());
                    }
                    if (!pulled) {
                        // Cadangan bila Edge Function google-player lama masih terpasang.
                        JSONObject inbox = backend.getInbox();
                        JSONArray messages = inbox.optJSONArray("messages");
                        if (messages != null) {
                            for (int i = 0; i < messages.length(); i++) {
                                JSONObject mail = messages.optJSONObject(i);
                                if (mail == null) continue;
                                String claimedAt = mail.optString("claimed_at", "");
                                if (!claimedAt.isEmpty() && !"null".equals(claimedAt)) queueClaimedMail(appCtx, mail);
                            }
                        }
                        JSONObject claims = backend.getCodeClaims();
                        JSONArray list = claims == null ? null : claims.optJSONArray("claims");
                        if (list != null) {
                            for (int i = 0; i < list.length(); i++) {
                                JSONObject claim = list.optJSONObject(i);
                                if (claim == null) continue;
                                queueCodeClaim(appCtx, claim.optString("claim_id", ""), claim.optJSONObject("reward_applied"));
                            }
                        }
                    }
                } catch (Exception error) {
                    Log.w(TAG, "Mail recovery deferred: " + error.getMessage());
                } finally {
                    mailReconcileRunning = false;
                    MAIN.post(new Runnable() {
                        @Override public void run() { applyPendingMailRewards(activity); }
                    });
                }
            }
        }, "KIC-Mail-Reconcile");
        worker.setDaemon(true);
        worker.start();
    }

    static void applyPendingMailRewards(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        MAIN.postDelayed(new Runnable() {
            @Override public void run() { attemptPendingMailRewards(activity, 0); }
        }, 700L);
    }

    private static void attemptPendingMailRewards(final Activity activity, final int retry) {
        if (activity == null || activity.isFinishing()) return;
        final SharedPreferences prefs = activity.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        final List<String> keys = pendingMailKeys(prefs);
        if (keys.isEmpty()) return;
        final GLSurfaceView gl = findGameSurface(activity);
        if (gl == null) {
            retryPending(activity, retry, "GL_SURFACE_NOT_READY");
            return;
        }
        try {
            gl.queueEvent(new Runnable() {
                @Override public void run() {
                    for (String key : keys) {
                        String raw = prefs.getString(key, null);
                        if (raw == null) continue;
                        try {
                            JSONObject record = new JSONObject(raw);
                            int targetCoins = 0, targetCrystals = 0, targetGoblin = 0, targetLife = 0, targetEyes = 0;
                            // v1.1.2: bagian saldo dilewati bila surat hanya berisi item peralatan atau saldo sudah masuk.
                            final boolean walletNeeded = !record.optBoolean("wallet_done", false)
                                    && (record.optInt("coins", 0) > 0 || record.optInt("crystals", 0) > 0
                                    || record.optInt("goblin_coins", 0) > 0 || record.optInt("meat", 0) > 0
                                    || record.optInt("event_eyes", 0) > 0);
                            if (!walletNeeded) {
                                // tidak ada yang perlu dikreditkan ke saldo
                            } else {
                                // v1.4.3: target dihitung ULANG dari saldo SAAT INI di setiap percobaan (bukan memakai angka lama yang
                                // tersimpan). Dulu percobaan ulang menulis target basi sehingga pembelian di antaranya "kembali".
                                // Mata uang yang jelas sudah masuk (saldo == target lama dan target lama != saldo awal) tidak ditambah lagi.
                                String wallet = NativeGameRuntimeBridge.getWallet();
                                Map<String, Integer> current = parseWallet(wallet);
                                if (current == null) {
                                    prefs.edit().putString("native_mail_last_result", wallet).apply();
                                    break;
                                }
                                final boolean had = record.has("target_coins");
                                final int curEyes = current.containsKey("eyes") ? current.get("eyes") : 0;
                                int[] c = rebaseTarget(current.get("coins"), record.optInt("coins", 0), had, record, "coins", "target_coins");
                                int[] d = rebaseTarget(current.get("dm"), record.optInt("crystals", 0), had, record, "dm", "target_crystals");
                                int[] g = rebaseTarget(current.get("goblin"), record.optInt("goblin_coins", 0), had, record, "goblin", "target_goblin");
                                int[] l = rebaseTarget(current.get("life"), record.optInt("meat", 0), had, record, "life", "target_life");
                                int[] e = rebaseTarget(curEyes, record.optInt("event_eyes", 0), had, record, "eyes", "target_eyes");
                                targetCoins = c[0]; targetCrystals = d[0]; targetGoblin = g[0];
                                targetLife = Math.min(current.get("life_max"), l[0]);
                                targetEyes = e[0];
                                record.put("base_coins", c[1]); record.put("target_coins", targetCoins);
                                record.put("base_dm", d[1]); record.put("target_crystals", targetCrystals);
                                record.put("base_goblin", g[1]); record.put("target_goblin", targetGoblin);
                                record.put("base_life", l[1]); record.put("target_life", targetLife);
                                record.put("base_eyes", e[1]); record.put("target_eyes", targetEyes);
                                // Persist the exact target before touching libgame.so.
                                if (!prefs.edit().putString(key, record.toString()).commit()) {
                                    prefs.edit().putString("native_mail_last_result", "MAIL_JOURNAL_WRITE_FAILED").apply();
                                    break;
                                }
                            }
                            String result = "OK|WALLET_SKIPPED";
                            if (walletNeeded) {
                                result = NativeGameRuntimeBridge.applyMailWalletTargets(
                                        targetCoins, targetCrystals, targetGoblin, targetLife, targetEyes);
                                if (result != null && result.startsWith("OK|")) {
                                    record.put("wallet_done", true);
                                    prefs.edit().putString(key, record.toString()).commit();
                                }
                            }
                            // v1.1.2: item peralatan, SATU unit per panggilan; jurnal "gear_done" disimpan tiap unit.
                            // v1.3.2: perintah hapus semua perlengkapan di tas, dijalankan SEBELUM item baru ditambahkan.
                            if (result != null && result.startsWith("OK|") && record.optBoolean("clear_gear", false)
                                    && !record.optBoolean("clear_done", false)) {
                                String cr = NativeGameRuntimeBridge.clearBagGear();
                                prefs.edit().putString("native_mail_last_result", cr).apply();
                                if (cr != null && cr.startsWith("OK|")) {
                                    record.put("clear_done", true);
                                    prefs.edit().putString(key, record.toString()).commit();
                                } else { result = "GEAR_DEFERRED|" + cr; }
                            }
                            // v1.4.5: perintah Edit Level dari admin -> level SEMUA hero yang sudah dimiliki (EXP direset 0, dibaca ulang).
                            if (result != null && result.startsWith("OK|") && record.optInt("set_level", 0) > 0
                                    && !record.optBoolean("level_done", false)) {
                                final int wantLevel = record.optInt("set_level", 0);
                                final String madeAt = record.optString("created_at", "");
                                final String levelMailId = record.optString("mail_id", "");
                                final Context levelCtx = activity.getApplicationContext();
                                if (levelCommandStale(prefs, key, madeAt)) {
                                    record.put("level_done", true);
                                    prefs.edit().putString(key, record.toString()).commit();
                                    Log.i(TAG, "Perintah level " + wantLevel + " dilewati: ada perintah level yang lebih baru.");
                                    reportDelivery(levelCtx, levelMailId, "delivered", "LEVEL_SUPERSEDED|" + wantLevel, 1, 1);
                                } else {
                                    String lr = NativeGameRuntimeBridge.setAllHeroLevel(wantLevel);
                                    prefs.edit().putString("native_mail_last_result", lr).apply();
                                    Log.i(TAG, "setAllHeroLevel(" + wantLevel + ") -> " + lr);
                                    if (lr != null && lr.startsWith("OK|")) {
                                        record.put("level_done", true);
                                        SharedPreferences.Editor ed = prefs.edit().putString(key, record.toString());
                                        if (madeAt.length() > 0) ed.putString("native_level_last_created_at", madeAt);
                                        ed.commit();
                                        reportDelivery(levelCtx, levelMailId, "delivered", lr, 1, 1);
                                        toastOnce(activity, "level:" + levelMailId,
                                                "Level hero diubah admin menjadi Level " + wantLevel + ". Buka ulang layar Hero untuk melihatnya.");
                                    } else if (lr != null && (lr.startsWith("GAME_SYMBOL_MISSING") || lr.startsWith("BAD_LEVEL")
                                            || lr.startsWith("BRIDGE_NOT_LOADED"))) {
                                        // Tidak bisa diperbaiki dengan mengulang: selesaikan surat ini dan laporkan jujur ke admin.
                                        record.put("level_done", true);
                                        prefs.edit().putString(key, record.toString()).commit();
                                        reportDelivery(levelCtx, levelMailId, "item_rejected", lr, 0, 1);
                                        toast(activity, "Level hero tidak bisa diubah: " + lr);
                                    } else {
                                        // GAME_STATE_NOT_READY / HERO_LEVEL_NOT_STORED / SIGSEGV terlindung: coba lagi (idempotent).
                                        reportDelivery(levelCtx, levelMailId, "deferred", String.valueOf(lr), 0, 1);
                                        result = "LEVEL_DEFERRED|" + lr;
                                    }
                                }
                            }
                            // v1.3.4: bersihkan item KOSONG di tas (sisa kiriman lama) sekali per sesi, sebelum item baru masuk.
                            if (result != null && result.startsWith("OK|") && !bagPurgedThisSession
                                    && record.optJSONArray("gear") != null && record.optJSONArray("gear").length() > 0) {
                                String pr = NativeGameRuntimeBridge.purgeInvalidBagGear();
                                prefs.edit().putString("native_bag_purge_last_result", pr).apply();
                                Log.i(TAG, "purgeInvalidBagGear -> " + pr);
                                if (pr != null && pr.startsWith("OK|")) bagPurgedThisSession = true;
                            }
                            // v1.3.6: masa jeda setelah kegagalan memasukkan item (lihat gearRetryNotBeforeMs).
                            if (result != null && result.startsWith("OK|") && record.optJSONArray("gear") != null
                                    && record.optJSONArray("gear").length() > 0
                                    && android.os.SystemClock.elapsedRealtime() < gearRetryNotBeforeMs) {
                                result = "GEAR_DEFERRED|cooldown";
                            }
                            if (result != null && result.startsWith("OK|")) {
                                org.json.JSONArray gear = record.optJSONArray("gear");
                                int done = record.optInt("gear_done", 0), seen = 0;
                                boolean stop = false;
                                int totalUnits = 0;   // v1.3.9: untuk laporan "n/N item masuk Pesan"
                                for (int ti = 0; gear != null && ti < gear.length(); ti++) totalUnits += gear.getJSONObject(ti).optInt("count", 0);
                                final Context reportCtx = activity.getApplicationContext();
                                final String reportMailId = record.optString("mail_id", "");
                                for (int gi = 0; gear != null && gi < gear.length() && !stop; gi++) {
                                    JSONObject g = gear.getJSONObject(gi);
                                    for (int u = 0; u < g.optInt("count", 0); u++) {
                                        if (seen++ < done) continue;
                                        // v1.3.4: item dari server LANGSUNG masuk ke tas Perlengkapan (tanpa panel Pesan / tombol Klaim).
                                        // addGear = generatingGearByIndex + addGearInfoToBag, lalu native memverifikasi isi tas bertambah 1.
                                        // Jurnal gear_done tetap per unit, jadi retry tidak menggandakan item yang sudah masuk.
                                        String gr = NativeGameRuntimeBridge.addGearNotice(g.optInt("index"), g.optInt("quality"));   // v1.3.7: ke panel Pesan, pemain klaim sendiri
                                        prefs.edit().putString("native_mail_last_result", gr).apply();
                                        // v1.4.6: CADANGAN KE TAS. native melapor NOTICE_NOT_STORED hanya bila isi panel Pesan TERBUKTI tidak bertambah
                                        // (baca-balik pickAllNotices). Dua kali berturut-turut = Pesan menolak item ini di perangkat ini; supaya item
                                        // "100% masuk", item dimasukkan langsung ke tas (addGear = generate + addGearInfoToBag + verifikasi isi tas).
                                        // Anti-ganda: Pesan TIDAK menyimpan apa pun (terbukti), jadi tidak mungkin item ada di Pesan DAN tas.
                                        // v1.4.8: int item tidak bisa kembali ke item yang sama (id/skill meluap) = addNotices PASTI membuangnya (deterministik,
                                        // tidak perlu diulang). Dulu ini langsung "ditolak" padahal jalur TAS (addGear) tidak memakai int dan terbukti jalan.
                                        // Sekarang langsung cadangan ke tas, tanpa menunggu 2x NOTICE_NOT_STORED.
                                        final boolean roundTripMiss = gr != null && gr.startsWith("GEAR_INVALID|int_roundtrip_mismatch");
                                        if (gr != null && ((roundTripMiss) || (gr.startsWith("NOTICE_NOT_STORED") && ++noticeNotStoredStreak >= NOTICE_MISS_BEFORE_BAG))) {
                                            String br = NativeGameRuntimeBridge.addGear(g.optInt("index"), g.optInt("quality"));
                                            prefs.edit().putString("native_mail_last_result", "TAS_CADANGAN|" + br + "|" + gr).apply();
                                            Log.w(TAG, "Pesan menolak item, cadangan ke tas: " + br + " <- " + gr);
                                            if (br != null && br.startsWith("OK|")) {
                                                noticeNotStoredStreak = 0;
                                                record.put("gear_bag", record.optInt("gear_bag", 0) + 1);
                                                record.put("gear_last", br);
                                                record.put("gear_done", ++done);
                                                prefs.edit().putString(key, record.toString()).commit();
                                                toastOnce(activity, "bagfb:" + reportMailId,
                                                        "Panel Pesan menolak item, jadi item masuk langsung ke TAS Perlengkapan.");
                                                continue;
                                            }
                                            // Gagal juga di tas: alasan tas yang dilaporkan (GEAR_INVALID => ditolak; BAG_FULL dst. => tertunda & diulang).
                                            gr = (br == null) ? "BAG_NULL|addGear_returned_null" : br;
                                        }
                                        // GEAR_INVALID / GEAR_GENERATE_FAULTED / UNSUPPORTED_RANGE: tidak bisa diperbaiki dengan mengulang;
                                        // lewati unit ini agar tidak berputar tiap detik (item kosong tidak pernah dimasukkan ke tas).
                                        if (gr != null && (gr.startsWith("GEAR_INVALID") || gr.startsWith("GEAR_GENERATE_FAULTED")
                                                || gr.startsWith("UNSUPPORTED_RANGE"))) {
                                            noticeNotStoredStreak = 0;
                                            Log.w(TAG, "Item peralatan dilewati (tidak valid): " + gr);
                                            toast(activity, "Item #" + g.optInt("index") + " ditolak: " + gr);
                                            reportDelivery(reportCtx, reportMailId, "item_rejected", "#" + g.optInt("index") + " " + gr, done, totalUnits);
                                            record.put("gear_rejected", record.optInt("gear_rejected", 0) + 1);   // v1.4.1: jangan dilaporkan "delivered" untuk unit yang ditolak
                                            record.put("gear_done", ++done);
                                            prefs.edit().putString(key, record.toString()).commit();
                                            continue;
                                        }
                                        if (gr != null && gr.startsWith("OK|")) {
                                            noticeNotStoredStreak = 0;
                                            record.put("gear_last", gr);   // v1.4.6: hasil item sungguhan (verified=a>b) untuk laporan ke admin
                                            record.put("gear_done", ++done);
                                            prefs.edit().putString(key, record.toString()).commit();
                                        } else {
                                            // v1.3.9: SEMUA alasan tertunda kini terlihat (dulu GAME_STATE_NOT_READY dst. diam sehingga Pesan tampak kosong tanpa sebab).
                                            toastOnce(activity, String.valueOf(gr), "Item #" + g.optInt("index") + " belum masuk Pesan: " + gr);
                                            reportDelivery(reportCtx, reportMailId, "deferred", "#" + g.optInt("index") + " " + gr, done, totalUnits);
                                            gearRetryNotBeforeMs = android.os.SystemClock.elapsedRealtime()
                                                + ((gr != null && gr.startsWith("GAME_STATE_NOT_READY|probe_control_pending"))
                                                    ? PROBE_PENDING_COOLDOWN_MS : GEAR_RETRY_COOLDOWN_MS);   // v1.3.6 / v1.4.7
                                            result = "GEAR_DEFERRED|" + gr; stop = true; break;
                                        }
                                    }
                                }
                            }
                            prefs.edit().putString("native_mail_last_result", result).apply();
                            if (result != null && result.startsWith("OK|")) {
                                String id = record.optString("mail_id", "").toLowerCase(java.util.Locale.US);
                                // v1.3.9: semua item surat ini sudah ditulis ke panel Pesan -> beri tahu pemain & server.
                                try {
                                    int unitsTotal = 0;
                                    org.json.JSONArray gDone = record.optJSONArray("gear");
                                    for (int ti = 0; gDone != null && ti < gDone.length(); ti++) unitsTotal += gDone.getJSONObject(ti).optInt("count", 0);
                                    final int rejectedUnits = record.optInt("gear_rejected", 0);   // v1.4.1
                                    if (unitsTotal > 0 && rejectedUnits > 0) {
                                        // Sebagian/semua item ditolak game: laporkan jujur (admin melihat "Item ditolak"), jangan klaim semua masuk Pesan.
                                        reportDelivery(activity.getApplicationContext(), id, "item_rejected",
                                                "ditolak " + rejectedUnits + " dari " + unitsTotal + "; " + prefs.getString("native_mail_last_result", ""),
                                                unitsTotal - rejectedUnits, unitsTotal);
                                        if (unitsTotal - rejectedUnits > 0) {
                                            toastOnce(activity, "partial:" + id, (unitsTotal - rejectedUnits) + " item masuk Pesan, " + rejectedUnits
                                                    + " ditolak game. Tutup lalu buka lagi panel Pesan untuk Klaim.");
                                        }
                                    } else if (unitsTotal > 0) {
                                        // v1.4.6: kode laporan = hasil ITEM terakhir (bukan hasil dompet) + berapa unit masuk lewat cadangan tas.
                                        final int bagUnits = record.optInt("gear_bag", 0);
                                        String finalCode = record.optString("gear_last", prefs.getString("native_mail_last_result", ""));
                                        if (bagUnits > 0) finalCode = "TAS_CADANGAN=" + bagUnits + "/" + unitsTotal + "; " + finalCode;
                                        reportDelivery(activity.getApplicationContext(), id, "delivered", finalCode, unitsTotal, unitsTotal);
                                        if (bagUnits > 0) {
                                            toastOnce(activity, "delivered:" + id, bagUnits + " item masuk TAS Perlengkapan (Pesan menolak). Buka Perlengkapan untuk melihatnya.");
                                        } else {
                                            toastOnce(activity, "delivered:" + id, "Hadiah item masuk Pesan. Tutup lalu buka lagi panel Pesan untuk Klaim.");
                                        }
                                    }
                                } catch (Exception ignored) { }
                                prefs.edit().remove(key)
                                        .putString(MAIL_APPLIED_PREFIX + id, String.valueOf(System.currentTimeMillis()))
                                        .putLong("native_mail_applied_ms", System.currentTimeMillis()).commit();
                                Log.i(TAG, "Claimed mail rewards applied to native wallet: " + id + " " + result);
                            } else {
                                Log.w(TAG, "Mail reward native sync deferred: " + result);
                                // v1.4.7: alasan tertunda yang belum dilaporkan di titik kegagalannya (mis. saldo/hapus tas) kini ikut ke admin.
                                // GEAR_DEFERRED/LEVEL_DEFERRED sudah dilaporkan lebih rinci di tempatnya; 'cooldown' tidak dilaporkan (hanya jeda).
                                if (result != null && !result.startsWith("GEAR_DEFERRED") && !result.startsWith("LEVEL_DEFERRED")) {
                                    reportPendingState(activity.getApplicationContext(), record, result);
                                }
                                // v1.4.7: dulu 'break' menghentikan SEMUA surat di belakang satu surat yang tertunda. Kini lanjut ke surat berikutnya,
                                // kecuali surat ini membawa perintah urutan (hapus tas / ubah level) yang harus selesai lebih dulu.
                                if (record.optBoolean("clear_gear", false) && !record.optBoolean("clear_done", false)) break;
                                if (record.optInt("set_level", 0) > 0 && !record.optBoolean("level_done", false)) break;
                                continue;
                            }
                        } catch (Exception error) {
                            prefs.edit().putString("native_mail_last_result", "MAIL_REWARD_ERROR:" + error.getMessage()).apply();
                            Log.e(TAG, "Could not apply pending mail reward", error);
                            break;
                        }
                    }
                    if (!pendingMailKeys(prefs).isEmpty()) {
                        MAIN.post(new Runnable() {
                            @Override public void run() { retryPending(activity, retry, "MAIL_REWARDS_PENDING"); }
                        });
                    }
                }
            });
        } catch (RuntimeException error) {
            retryPending(activity, retry, "GL_QUEUE_FAILED:" + error.getClass().getSimpleName());
        }
    }

    private static List<String> pendingMailKeys(SharedPreferences prefs) {
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (entry.getKey().startsWith(MAIL_PENDING_PREFIX) && entry.getValue() instanceof String) keys.add(entry.getKey());
        }
        Collections.sort(keys, new Comparator<String>() {
            @Override public int compare(String left, String right) { return left.compareTo(right); }
        });
        return keys;
    }

    private static Map<String, Integer> parseWallet(String value) {
        if (value == null || !value.startsWith("coins=")) return null;
        java.util.HashMap<String, Integer> result = new java.util.HashMap<>();
        try {
            for (String part : value.split("[;|]")) {
                String[] pair = part.split("=", 2);
                if (pair.length == 2) result.put(pair[0].trim(), Integer.parseInt(pair[1].trim()));
            }
            if (!result.containsKey("coins") || !result.containsKey("dm") || !result.containsKey("goblin")
                    || !result.containsKey("life") || !result.containsKey("life_max")) return null;
            return result;
        } catch (Exception ignored) { return null; }
    }

    /**
     * v1.4.3: hitung target saldo untuk satu mata uang. Hasil {target, saldoAwal}.
     * - belum pernah dihitung            -> target = saldo sekarang + hadiah, saldoAwal = saldo sekarang
     * - target lama ada dan saldo sekarang == target lama (dan target lama != saldoAwal lama) -> sudah masuk: target = saldo sekarang
     * - selain itu (belum masuk / saldo berubah karena pembelian) -> target = saldo sekarang + hadiah (BUKAN target lama yang basi)
     */
    private static int[] rebaseTarget(int current, int delta, boolean had, JSONObject record, String baseKey, String targetKey) {
        if (had) {
            int oldBase = record.optInt("base_" + baseKey, -1);
            int oldTarget = record.optInt(targetKey, -1);
            if (oldBase >= 0 && oldTarget >= 0 && oldTarget != oldBase && current == oldTarget) {
                return new int[] { current, oldBase };
            }
        }
        return new int[] { safeAdd(current, delta), current };
    }

    private static int safeAdd(int value, int delta) {
        long total = (long) value + Math.max(0, delta);
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    /** v1.4.7: jumlah unit item (gear) pada satu catatan surat. */
    private static int gearUnits(JSONObject record) {
        int total = 0;
        org.json.JSONArray gear = record == null ? null : record.optJSONArray("gear");
        for (int i = 0; gear != null && i < gear.length(); i++) {
            JSONObject g = gear.optJSONObject(i);
            if (g != null) total += g.optInt("count", 0);
        }
        return total;
    }

    /** v1.4.7: laporkan alasan tertunda untuk satu surat ber-item (tidak melapor bila surat tanpa item / sudah selesai). */
    private static void reportPendingState(Context app, JSONObject record, String reason) {
        try {
            if (app == null || record == null || reason == null || reason.length() == 0) return;
            int total = gearUnits(record);
            if (total <= 0) return;
            int done = Math.min(total, record.optInt("gear_done", 0));
            if (done >= total) return;
            reportDelivery(app, record.optString("mail_id", ""), "deferred", reason, done, total);
        } catch (Throwable ignored) { }
    }

    /**
     * v1.4.7: game di-pause / ditutup saat masih ada surat ber-item belum selesai. Siklus 1 detik berhenti selama game tidak di layar depan,
     * jadi admin perlu tahu bahwa surat menunggu game dibuka lagi (dulu terlihat macet tanpa sebab).
     */
    static void reportPausedPending(Context context) {
        try {
            if (context == null) return;
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            for (String key : pendingMailKeys(prefs)) {
                String raw = prefs.getString(key, null);
                if (raw == null) continue;
                reportPendingState(app, new JSONObject(raw), "GAME_PAUSED|game dijeda/ditutup sebelum item masuk; menunggu game dibuka lagi");
            }
        } catch (Throwable ignored) { }
    }

    private static void retryPending(final Activity activity, int retry, String reason) {
        if (activity == null || activity.isFinishing()) return;
        activity.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString("native_mail_last_result", reason).apply();
        // v1.4.7: hanya alasan 'game belum punya permukaan GL / antrean GL gagal' yang dilaporkan di sini. MAIL_REWARDS_PENDING sengaja
        // tidak dilaporkan karena akan menimpa kode alasan yang lebih rinci dari langkah native.
        if (reason != null && (reason.startsWith("GL_SURFACE_NOT_READY") || reason.startsWith("GL_QUEUE_FAILED"))) {
            try {
                SharedPreferences rp = activity.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                for (String rk : pendingMailKeys(rp)) {
                    String rraw = rp.getString(rk, null);
                    if (rraw != null) reportPendingState(activity.getApplicationContext(), new JSONObject(rraw), reason);
                }
            } catch (Throwable ignored) { }
        }
        if (retry >= MAX_RETRIES) return;
        MAIN.postDelayed(new Runnable() {
            @Override public void run() { attemptPendingMailRewards(activity, retry + 1); }
        }, RETRY_MS);
    }

    static void apply(final Activity activity, final JSONObject snapshot) {
        if (activity == null || snapshot == null || activity.isFinishing()) return;
        final JSONObject economy = snapshot.optJSONObject("economy");
        if (economy == null || economy.length() == 0) return;

        final SharedPreferences prefs = activity.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        JSONObject profile = snapshot.optJSONObject("profile");
        String userId = profile == null ? "" : profile.optString("user_id", "");
        if (userId.length() == 0) return;
        final String coinsKey = "native_coins_revision_applied_" + userId;
        final String crystalsKey = "native_crystals_revision_applied_" + userId;
        final String goblinKey = "native_goblin_revision_applied_" + userId;
        final String eventEyesKey = "native_event_eyes_revision_applied_" + userId;
        final String coinsRevision = economy.optString("coins_admin_revision", "");
        final String crystalsRevision = economy.optString("crystals_admin_revision", "");
        final String goblinRevision = economy.optString("goblin_coins_admin_revision", "");
        final String eventEyesRevision = economy.optString("event_eyes_admin_revision", "");
        final long coins = newTarget(economy, "coins", coinsRevision, prefs, coinsKey);
        final long crystals = newTarget(economy, "crystals", crystalsRevision, prefs, crystalsKey);
        final long goblin = newTarget(economy, "goblin_coins", goblinRevision, prefs, goblinKey);
        final long eventEyes = newTarget(economy, "event_eyes", eventEyesRevision, prefs, eventEyesKey);
        if (coins < 0 && crystals < 0 && goblin < 0 && eventEyes < 0) return;

        // Beri waktu game selesai memuat (menu awal / tombol Start) sebelum menyentuh state native.
        MAIN.postDelayed(new Runnable() {
            @Override public void run() {
                attempt(activity, prefs, coinsRevision, crystalsRevision, goblinRevision, eventEyesRevision,
                        coinsKey, crystalsKey, goblinKey, eventEyesKey, coins, crystals, goblin, eventEyes, 0);
            }
        }, START_GRACE_MS);
    }

    private static long newTarget(JSONObject economy, String field, String revision,
                                  SharedPreferences prefs, String appliedKey) {
        if (revision == null || revision.length() == 0
                || revision.equals(prefs.getString(appliedKey, ""))) return -1L;
        long value = economy.optLong(field, -1L);
        return value >= 0L ? value : -1L;
    }

    private static void attempt(final Activity activity, final SharedPreferences prefs,
                                final String coinsRevision, final String crystalsRevision,
                                final String goblinRevision, final String eventEyesRevision,
                                final String coinsKey, final String crystalsKey, final String goblinKey,
                                final String eventEyesKey, final long coins, final long crystals,
                                final long goblin, final long eventEyes, final int retry) {
        if (activity.isFinishing()) return;
        final GLSurfaceView gl = findGameSurface(activity);
        if (gl == null) {
            retry(activity, prefs, coinsRevision, crystalsRevision, goblinRevision, eventEyesRevision,
                    coinsKey, crystalsKey, goblinKey, eventEyesKey, coins, crystals, goblin, eventEyes, retry, "GL_SURFACE_NOT_READY");
            return;
        }
        try {
            gl.queueEvent(new Runnable() {
                @Override public void run() {
                    String result = NativeGameRuntimeBridge.applyEconomy(coins, crystals, goblin, eventEyes);
                    prefs.edit().putString("native_economy_last_result", result).apply();
                    if (result != null && result.startsWith("OK|")) {
                        SharedPreferences.Editor edit = prefs.edit()
                                .putLong("native_economy_applied_ms", System.currentTimeMillis());
                        if (coins >= 0 && coinsRevision.length() > 0)
                            edit.putString(coinsKey, coinsRevision);
                        if (crystals >= 0 && crystalsRevision.length() > 0)
                            edit.putString(crystalsKey, crystalsRevision);
                        if (goblin >= 0 && goblinRevision.length() > 0)
                            edit.putString(goblinKey, goblinRevision);
                        if (eventEyes >= 0 && eventEyesRevision.length() > 0)
                            edit.putString(eventEyesKey, eventEyesRevision);
                        edit.apply();
                        Log.i(TAG, "Admin wallet revision applied to native game: " + result);
                    } else {
                        Log.w(TAG, "Native wallet sync not applied: " + result);
                        if ("GAME_STATE_NOT_READY".equals(result) || "GAME_LIBRARY_NOT_LOADED".equals(result)
                                || "USER_DATA_MANAGER_NOT_READY".equals(result)) {
                            retry(activity, prefs, coinsRevision, crystalsRevision, goblinRevision, eventEyesRevision,
                                    coinsKey, crystalsKey, goblinKey, eventEyesKey, coins, crystals, goblin, eventEyes, retry, result);
                        }
                    }
                }
            });
        } catch (RuntimeException error) {
            retry(activity, prefs, coinsRevision, crystalsRevision, goblinRevision, eventEyesRevision,
                    coinsKey, crystalsKey, goblinKey, eventEyesKey, coins, crystals, goblin, eventEyes, retry, "GL_QUEUE_FAILED:" + error.getClass().getSimpleName());
        }
    }

    private static void retry(final Activity activity, final SharedPreferences prefs,
                              final String coinsRevision, final String crystalsRevision,
                              final String goblinRevision, final String eventEyesRevision,
                              final String coinsKey, final String crystalsKey, final String goblinKey,
                              final String eventEyesKey, final long coins, final long crystals,
                              final long goblin, final long eventEyes, final int retry, String reason) {
        prefs.edit().putString("native_economy_last_result", reason).apply();
        if (retry >= MAX_RETRIES || activity.isFinishing()) return;
        MAIN.postDelayed(new Runnable() {
            @Override public void run() {
                attempt(activity, prefs, coinsRevision, crystalsRevision, goblinRevision, eventEyesRevision,
                        coinsKey, crystalsKey, goblinKey, eventEyesKey, coins, crystals, goblin, eventEyes, retry + 1);
            }
        }, RETRY_MS);
    }

    /** v17.14.21: cadangan bila refleksi mGLSurfaceView gagal: cari GLSurfaceView di pohon view activity. */
    private static GLSurfaceView findSurfaceInTree(View view) {
        if (view instanceof GLSurfaceView) return (GLSurfaceView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                GLSurfaceView found = findSurfaceInTree(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /** v1.2.5 (UJI): jalankan addNotice di thread GL; hasil dikirim ke callback di thread UI. */
    static void debugAddNotice(final Activity activity, final String spec, final android.os.Handler.Callback done) {
        final GLSurfaceView gl = findGameSurface(activity);
        if (gl == null) { MAIN.post(new Runnable() { @Override public void run() {
            android.os.Message msg = android.os.Message.obtain(); msg.obj = "GL_SURFACE_NOT_READY"; done.handleMessage(msg); } }); return; }
        gl.queueEvent(new Runnable() {
            @Override public void run() {
                final String r = NativeGameRuntimeBridge.addNotice(spec);
                Log.i(TAG, "addNotice(" + spec + ") -> " + r);
                MAIN.post(new Runnable() { @Override public void run() {
                    android.os.Message msg = android.os.Message.obtain(); msg.obj = r; done.handleMessage(msg); } });
            }
        });
    }

    private static GLSurfaceView findGameSurface(Activity activity) {
        GLSurfaceView viaField = findGameSurfaceByField(activity);
        if (viaField != null) return viaField;
        try { return findSurfaceInTree(activity.getWindow().getDecorView()); }
        catch (RuntimeException ignored) { return null; }
    }

    private static GLSurfaceView findGameSurfaceByField(Activity activity) {
        Class<?> type = activity.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField("mGLSurfaceView");
                field.setAccessible(true);
                Object value = field.get(activity);
                return value instanceof GLSurfaceView ? (GLSurfaceView) value : null;
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            } catch (Exception error) {
                Log.w(TAG, "Could not access Cocos GL surface", error);
                return null;
            }
        }
        return null;
    }
}
