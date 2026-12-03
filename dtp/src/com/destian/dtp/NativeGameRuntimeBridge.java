package com.destian.dtp;

import android.content.Context;
import android.content.SharedPreferences;

/** JNI bridge into the existing Cocos2d-x libgame.so. */
public final class NativeGameRuntimeBridge {
    private static volatile boolean loaded;
    private static volatile String loadFailure = "";
    private static final String PREFS = "kic_barter_economy";
    private static final String KEY_DM_EARNED = "lifetime_dm_earned";

    private NativeGameRuntimeBridge() { }

    private static synchronized boolean ensureLoaded() {
        if (loaded) return true;
        if (loadFailure.length() > 0) return false;
        try {
            System.loadLibrary("kicgamebridge");
            loaded = true;
            return true;
        } catch (Throwable error) {
            loadFailure = error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
            return false;
        }
    }

    /** Reconciles explicitly admin-revised native balances. A target of -1 leaves a wallet untouched. */
    public static String applyEconomy(long coins, long crystals, long goblinCoins, long eventEyes) {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return applyEconomyNative(coins, crystals, goblinCoins, eventEyes);
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /** Installs the native barter gate and DM-earned counter after libgame.so is loaded. */
    public static String installEconomyHooks() {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            String state = installEconomyHooksNative();
            if (state != null && state.startsWith("OK|")) {
                // v17.14.6: JANGAN membaca saldo di sini. Dipanggil di thread UI tepat saat
                // GameActivity resume, ketika data LevelManager di libgame.so belum dimuat
                // (SIGSEGV DHValue::getValue). Seed DM dilakukan malas di getWallet().
                DtpApp app = DtpApp.getInstance();
                if (app != null) GameOnlineOverlay.refreshBarterStatus();
            }
            return state;
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /** v1.2.3: memasang hook damage Bos Dunia (sekali). Hasil "OK|..." = aktif; selain itu fitur damage langsung mati (game normal). */
    public static String installWorldBossHooks() {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return installWorldBossHooksNative();
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /** v1.2.3: mulai menghitung damage ke boss (kunci nama dipisah koma). */
    static boolean wbArm(String keys) {
        if (!ensureLoaded()) return false;
        try { return wbArmNative(keys); } catch (Throwable ignored) { return false; }
    }

    static void wbDisarm() {
        if (!loaded) return;
        try { wbDisarmNative(); } catch (Throwable ignored) { }
    }

    /** Damage yang terkumpul sejak panggilan terakhir; 0 bila belum ada / bridge belum siap. */
    static long wbTakeDamage() {
        if (!loaded) return 0L;
        try { return Math.max(0L, wbTakeDamageNative()); } catch (Throwable ignored) { return 0L; }
    }

    /** true = pukulan berikutnya ke bos dunia membuatnya mati (HP server 0 / pertarungan diganti admin). */
    static void wbSetKill(boolean kill) {
        if (!loaded) return;
        try { wbSetKillNative(kill); } catch (Throwable ignored) { }
    }

    static String wbStatus() {
        if (!loaded) return "bridge_not_loaded";
        try { return String.valueOf(wbStatusNative()); } catch (Throwable error) { return "status_error"; }
    }

    /** Runs one real barter exchange or original in-game reward package. */
    public static String performBarter(int offerId) {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return performBarterNative(offerId);
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /**
     * Applies monotonic native-wallet targets from a claimed in-game letter.
     * Targets are persisted by NativeGameRuntimeSync before this is called,
     * making retries after process death safe against duplicate credits.
     */
    public static String applyMailWalletTargets(int coins, int crystals, int goblinCoins, int life, int eventEyes) {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return applyWalletTargetsNative(coins, crystals, goblinCoins, life, eventEyes);
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /**
     * v1.1.2: masukkan SATU item peralatan ke tas game (hadiah Surat). Harus dipanggil di thread GL.
     * Hasil "OK|..." = masuk tas; "BAG_FULL|..." = tas penuh (coba lagi nanti); lainnya = belum siap/gagal.
     */
    public static String addGear(int index, int quality) {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return addGearNative(index, quality);
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /** v1.3.2: hapus SEMUA perlengkapan di tas (bukan yang dipakai hero). Thread GL. "OK|removed=N;failed=M". */
    public static String clearBagGear() {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return clearBagGearNative();
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /**
     * v1.4.5: atur level SEMUA hero yang sudah dimiliki pemain (perintah admin "Edit Level"). Thread GL.
     * level = angka yang tampil di layar (1..90). "OK|heroes=N;level=L;verified=N;faulted=0" bila berhasil dan terbaca ulang.
     */
    public static String setAllHeroLevel(int level) {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return setAllHeroLevelNative(level);
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /** v1.3.4: buang item KOSONG/rusak dari tas (penyebab crash Perlengkapan). Thread GL. "OK|scanned=N;removed=M;...". */
    public static String purgeInvalidBagGear() {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return purgeInvalidBagGearNative();
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /** v1.2.6: item peralatan sebagai hadiah di panel Pesan bawaan game (pemain menekan Klaim di game). Thread GL. */
    public static String addGearNotice(int index, int quality) {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return addGearNoticeNative(index, quality);
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /** v1.2.5 (UJI): entri panel Pesan bawaan. spec = "tipe,a,b[,v0,v1,...]". Thread GL. */
    public static String addNotice(String spec) {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            return addNoticeNative(spec);
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /** Reads current in-game wallet values from LevelManager. */
    public static String getWallet() {
        if (!ensureLoaded()) return "BRIDGE_NOT_LOADED|" + loadFailure;
        try {
            String wallet = getWalletNative();
            // Saldo berhasil dibaca = game sudah siap: mulai meter DM dari saldo saat ini (sekali).
            seedLifetimeDmFromWallet(wallet);
            return wallet;
        } catch (Throwable error) {
            return "BRIDGE_CALL_FAILED|" + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
        }
    }

    /** Starts the cumulative-DM meter from the existing balance once per installation. */
    private static void seedLifetimeDmFromCurrentWallet() {
        try {
            seedLifetimeDmFromWallet(getWalletNative());
        } catch (Throwable ignored) { }
    }

    /** Seeds from an already-read "coins=..;dm=.." string; ignores errors/not-ready replies. */
    private static void seedLifetimeDmFromWallet(String wallet) {
        DtpApp app = DtpApp.getInstance();
        if (app == null || wallet == null || !wallet.startsWith("coins=")) return;
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.contains(KEY_DM_EARNED)) return;
        try {
            int marker = wallet.indexOf("dm=");
            if (marker < 0) return;
            String raw = wallet.substring(marker + 3).trim().split("[;|]", 2)[0].trim();
            long balance = Long.parseLong(raw);
            if (balance < 0L) balance = 0L;
            prefs.edit().putLong(KEY_DM_EARNED, balance).apply();
        } catch (Throwable ignored) { }
    }

    /** Called by the native IncreaseCrystal hook after the actual wallet is increased. */
    static void onCrystalsEarned(int amount) {
        if (amount <= 0) return;
        DtpApp app = DtpApp.getInstance();
        if (app == null) return;
        synchronized (NativeGameRuntimeBridge.class) {
            SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (!prefs.contains(KEY_DM_EARNED)) {
                // Hook berjalan setelah saldo bertambah: saldo sekarang sudah termasuk `amount`.
                seedLifetimeDmFromCurrentWallet();
                if (prefs.contains(KEY_DM_EARNED)) {
                    GameOnlineOverlay.refreshBarterStatus();
                    return;
                }
            }
            long current = prefs.getLong(KEY_DM_EARNED, 0L);
            long next = current > Long.MAX_VALUE - amount ? Long.MAX_VALUE : current + amount;
            prefs.edit().putLong(KEY_DM_EARNED, next).apply();
        }
        GameOnlineOverlay.refreshBarterStatus();
    }

    /** Called by the native barter hook; the UI callback only displays a result message. */
    static void onBarterResult(int offerId, int status) {
        GameOnlineOverlay.notifyBarterResult(offerId, status);
    }

    /**
     * v17.14.20: dipanggil dari hook native saat pemain menekan "Oke" di dialog Kode Hadiah asli game.
     * Berjalan di thread GL; pekerjaan jaringan dan UI dipindah ke GameOnlineOverlay.
     */
    static void onPromoCodeEntered(String code) {
        try { GameOnlineOverlay.handlePromoCode(code); } catch (Throwable ignored) { }
    }

    public static long getLifetimeDmEarned(Context context) {
        if (context == null) return 0L;
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_DM_EARNED, 0L);
    }

    private static native String applyEconomyNative(long coins, long crystals, long goblinCoins, long eventEyes);
    private static native String installEconomyHooksNative();
    private static native String performBarterNative(int offerId);
    private static native String getWalletNative();
    private static native String addGearNative(int index, int quality);
    private static native String clearBagGearNative();
    private static native String purgeInvalidBagGearNative();
    private static native String setAllHeroLevelNative(int level);
    private static native String addNoticeNative(String spec);
    private static native String addGearNoticeNative(int index, int quality);
    private static native String applyWalletTargetsNative(int coins, int crystals, int goblinCoins, int life, int eventEyes);
    private static native String installWorldBossHooksNative();
    private static native boolean wbArmNative(String keys);
    private static native void wbDisarmNative();
    private static native long wbTakeDamageNative();
    private static native void wbSetKillNative(boolean kill);
    private static native String wbStatusNative();
}
