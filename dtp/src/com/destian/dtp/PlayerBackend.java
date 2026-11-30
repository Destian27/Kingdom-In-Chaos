package com.destian.dtp;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * v1.3.0: akun baru memakai EMAIL + KODE OTP (requestEmailOtp / verifyEmailOtp); akun lama tetap Nama Pengguna + Kata Sandi.
 * v1.0.7: login pemain memakai Nama Pengguna + Kata Sandi (tanpa Google).
 * Server (Edge Function) memeriksa kata sandi (hash PBKDF2) lalu memberi token sesi bertanda tangan.
 * Token itu disimpan di perangkat dan dikirim sebagai Bearer pada setiap permintaan berikutnya.
 * Supabase hanya dipakai sebagai host database/function, bukan Auth pemain.
 */
public final class PlayerBackend {
    private static final String API_URL = "https://gunzwimrxspbmiducphg.supabase.co/functions/v1/google-player";
    private static final String ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6Imd1bnp3aW1yeHNwYm1pZHVjcGhnIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTU2Njk0NDYsImV4cCI6MjExMTI0NTQ0Nn0.OQn69Q-IZ4k1ZyXc6hk8oBi7vFyOBfWTgRUXuKZqocY";
    private static final String PREFS = "kic_player_session_v1";
    private static final String KEY_TOKEN = "session_token";
    private static final String KEY_NAME = "player_name";
    // v1.0.9: ID perangkat acak (bukan data pribadi). Dipakai agar klaim Kode Hadiah TANPA login tercatat per perangkat
    // dan otomatis berpindah ke akun saat perangkat ini Masuk/Daftar. Tidak dihapus saat Keluar dari Akun.
    private static final String DEVICE_PREFS = "kic_device_v1";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final int TIMEOUT_MS = 20000;

    private final Context context;
    private final SharedPreferences prefs;

    public PlayerBackend(Context context) {
        if (context == null) throw new IllegalArgumentException("Context wajib diisi.");
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** v1.0.9: ID perangkat anonim (UUID acak, dibuat sekali). */
    public String getDeviceId() {
        SharedPreferences dev = context.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE);
        String id = dev.getString(KEY_DEVICE_ID, "");
        if (id == null || !id.matches("[A-Za-z0-9-]{16,64}")) {
            id = java.util.UUID.randomUUID().toString();
            dev.edit().putString(KEY_DEVICE_ID, id).commit();
        }
        return id;
    }

    public boolean hasAccount() {
        String value = prefs.getString(KEY_TOKEN, null);
        return value != null && !value.trim().isEmpty();
    }

    /** Nama pengguna akun yang sedang masuk (untuk tampilan saja). */
    public String getSavedAccountName() {
        return prefs.getString(KEY_NAME, "");
    }

    /** Keluar: hapus token sesi dari perangkat. Kata sandi tidak pernah disimpan di perangkat. */
    public void clearAccount() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_NAME).apply();
        CredentialVault.clear(context);
    }

    /** v1.0.8: sama dengan clearAccount() tetapi sinkron (commit) agar tidak hilang bila proses langsung dimatikan. */
    public void clearAccountNow() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_NAME).commit();
        CredentialVault.clear(context);
    }

    /** Daftar akun baru: nama pengguna + kata sandi (4-30). Server menyimpan kata sandi hanya sebagai hash. */
    public JSONObject register(String nickname, String password) throws IOException {
        return authenticate("register", nickname, password);
    }

    /** Masuk ke akun yang sudah terdaftar. */
    public JSONObject login(String nickname, String password) throws IOException {
        return authenticate("login", nickname, password);
    }

    private JSONObject authenticate(String action, String nickname, String password) throws IOException {
        JSONObject body = new JSONObject();
        try {
            body.put("nickname", nickname == null ? "" : nickname.trim());
            body.put("password", password == null ? "" : password);
            body.put("device_id", getDeviceId()); // v1.0.9: klaim kode hadiah tamu dipindah ke akun ini
        } catch (JSONException e) { throw new IOException("Tidak dapat menyiapkan data akun.", e); }
        JSONObject result = playerRequest(action, body, ANON_KEY);
        String token = result.optString("token", "");
        if (token.isEmpty()) throw new IOException("Server tidak mengirim token sesi.");
        JSONObject profile = result.optJSONObject("profile");
        String name = profile == null ? "" : profile.optString("nickname", "");
        if (name.isEmpty() && nickname != null) name = nickname.trim();
        prefs.edit().putString(KEY_TOKEN, token).putString(KEY_NAME, name).apply();
        CredentialVault.save(context, nickname == null ? "" : nickname.trim(), password); // v1.1.6: pemulihan sesi otomatis
        CrashUploader.uploadPendingAsync(context); // v1.1.4: kirim laporan crash yang tertunda sejak sebelum login
        return result;
    }

    // ------------------------------------------------------------------ v1.3.0: email + OTP

    /** Minta kode OTP 6 digit dikirim ke email. Balasan: {sent, is_new, cooldown_seconds, expires_in}. */
    public JSONObject requestEmailOtp(String email) throws IOException {
        JSONObject body = new JSONObject();
        try { body.put("email", email == null ? "" : email.trim()); }
        catch (JSONException e) { throw new IOException("Tidak dapat menyiapkan permintaan kode.", e); }
        return playerRequest("otp_request", body, ANON_KEY);
    }

    /**
     * Verifikasi OTP: masuk (email terdaftar) atau daftar (email baru, nickname wajib). Server memberi token sesi dan
     * device_secret acak; secret itu (BUKAN kode OTP) disimpan terenkripsi di CredentialVault untuk masuk ulang otomatis.
     */
    public JSONObject verifyEmailOtp(String email, String code, String nickname) throws IOException {
        JSONObject body = new JSONObject();
        try {
            body.put("email", email == null ? "" : email.trim());
            body.put("code", code == null ? "" : code.trim());
            if (nickname != null && !nickname.trim().isEmpty()) body.put("nickname", nickname.trim());
            body.put("device_id", getDeviceId());
        } catch (JSONException e) { throw new IOException("Tidak dapat menyiapkan verifikasi.", e); }
        JSONObject result = playerRequest("email_verify", body, ANON_KEY);
        String token = result.optString("token", "");
        String secret = result.optString("device_secret", "");
        if (token.isEmpty() || secret.isEmpty()) throw new IOException("Server tidak mengirim token sesi.");
        JSONObject profile = result.optJSONObject("profile");
        String name = profile == null ? "" : profile.optString("nickname", "");
        if (name.isEmpty()) name = email == null ? "" : email.trim();
        prefs.edit().putString(KEY_TOKEN, token).putString(KEY_NAME, name).commit();
        CredentialVault.save(context, email.trim().toLowerCase(java.util.Locale.ROOT), secret);
        CrashUploader.uploadPendingAsync(context);
        return result;
    }

    /** True bila akun yang tersimpan adalah akun email (CredentialVault berisi email + device secret). */
    public boolean isEmailAccount() {
        String[] saved = CredentialVault.load(context);
        return saved != null && saved[0].indexOf('@') > 0;
    }

    /** Sinkronkan nama panggilan dari popup game ke server (akun email). */
    public void setNickname(String nickname) throws IOException {
        JSONObject body = new JSONObject();
        try { body.put("nickname", nickname == null ? "" : nickname.trim()); }
        catch (JSONException e) { throw new IOException("Tidak dapat menyiapkan nama panggilan.", e); }
        requestSavedAccount("set_nickname", body);
    }

    public JSONObject getState() throws IOException {
        return requestSavedAccount("get_state", new JSONObject());
    }

    public JSONObject buyMeat(int amount) throws IOException {
        JSONObject body = new JSONObject();
        try { body.put("amount", amount); }
        catch (JSONException e) { throw new IOException("Tidak dapat menyiapkan pembelian daging.", e); }
        return requestSavedAccount("buy_meat", body);
    }

    public JSONObject consumeMeat() throws IOException {
        return requestSavedAccount("consume_meat", new JSONObject());
    }

    public JSONObject redeemGiftCode(String code) throws IOException {
        JSONObject body = new JSONObject();
        try { body.put("code", code == null ? "" : code.trim()); body.put("device_id", getDeviceId()); }
        catch (JSONException e) { throw new IOException("Tidak dapat menyiapkan kode hadiah.", e); }
        return requestSavedAccount("redeem_code", body);
    }

    /**
     * v1.0.9: tukar Kode Hadiah TANPA login. Server memvalidasi kode dan mencatat klaim per perangkat; hadiah dimasukkan
     * ke game oleh APK. Setelah perangkat ini Masuk/Daftar, klaim otomatis berpindah ke akun (tercatat permanen).
     */
    public JSONObject redeemGiftCodeAsGuest(String code) throws IOException {
        JSONObject body = new JSONObject();
        try { body.put("code", code == null ? "" : code.trim()); body.put("device_id", getDeviceId()); }
        catch (JSONException e) { throw new IOException("Tidak dapat menyiapkan kode hadiah.", e); }
        return playerRequest("redeem_code_guest", body, ANON_KEY);
    }

    /** v17.14.19: klaim kode hadiah milik akun ini yang hadiahnya perlu dimasukkan ke saldo native. */
    public JSONObject getCodeClaims() throws IOException {
        return requestSavedAccount("get_code_claims", new JSONObject());
    }

    /**
     * v17.14.20: hadiah dari admin (surat/hadiah langsung) diklaim otomatis oleh server, lalu daftar
     * semua klaim (surat + kode hadiah) dikembalikan agar APK memasukkannya ke saldo native.
     */
    public JSONObject pullRewards() throws IOException {
        return requestSavedAccount("pull_rewards", new JSONObject());
    }

    /** Uploads a read-only observation of the current native game wallet. */
    public JSONObject syncNativeWallet(int coins, int crystals, int goblinCoins, int meat) throws IOException {
        JSONObject body = new JSONObject();
        try {
            body.put("coins", coins);
            body.put("crystals", crystals);
            body.put("goblin_coins", goblinCoins);
            body.put("meat", meat);
        } catch (JSONException e) {
            throw new IOException("Tidak dapat menyiapkan sinkronisasi saldo game.", e);
        }
        return requestSavedAccount("sync_native_wallet", body);
    }

    /** Read the authenticated player's in-game mailbox. */
    public JSONObject getInbox() throws IOException {
        return requestSavedAccount("get_mail", new JSONObject());
    }

    /**
     * v17.14.17: Boss Gua aktif dari server. Pemain tidak punya sesi Supabase Auth,
     * jadi SupabaseGameBackend.getActiveCaveBoss() tidak bisa dipakai; jalur ini lewat Edge Function.
     */
    public JSONObject getCaveBoss() throws IOException {
        return requestSavedAccount("get_cave_boss", new JSONObject());
    }

    /** v17.14.17: katalog + jadwal Event Shop dari server untuk pemain (termasuk saldo Event Eyes). */
    public JSONObject getEventStore() throws IOException {
        return requestSavedAccount("get_event_store", new JSONObject());
    }

    /**
     * v1.1.0: Bos Dunia. Dipanggil LocalAuthServer untuk 7 permintaan bawaan game (world_boss_*.php).
     * action: wb_info | wb_state | wb_start | wb_rank_info | wb_realtime | wb_time | wb_ranks.
     * Balasan sudah berupa JSON persis format yang dibaca game (disusun Edge Function google-player v1.1.0).
     */
    public JSONObject worldBoss(String action, JSONObject params) throws IOException {
        if (action == null || !action.matches("wb_[a-z_]{3,16}")) throw new IOException("Aksi Bos Dunia tidak valid.");
        return requestSavedAccount(action, params == null ? new JSONObject() : params);
    }

    /**
     * v1.1.7: Arena (Pertandingan Peringkat). Aksi pv_up, pv_opp, pv_start, pv_top, pv_rec, pv_find.
     * Balasan sudah berupa JSON yang dibaca game (disusun Edge Function google-player v1.1.7).
     */
    public JSONObject arena(String action, JSONObject params) throws IOException {
        if (action == null || !action.matches("pv_[a-z]{2,8}")) throw new IOException("Aksi Arena tidak valid.");
        return requestSavedAccount(action, params == null ? new JSONObject() : params);
    }

    /** v1.1.4: kirim laporan crash/error game ke admin (panel Error & Log). Butuh akun yang sedang masuk. */
    public void reportClientError(String kind, String message, String detail, String clientAction, String appVersion) throws IOException {
        JSONObject body = new JSONObject();
        try {
            body.put("kind", "crash".equals(kind) ? "crash" : "error");
            body.put("message", message == null ? "" : message);
            body.put("detail", detail == null ? "" : detail);
            body.put("client_action", clientAction == null ? "" : clientAction);
            body.put("app_version", appVersion == null ? "" : appVersion);
            body.put("device_id", getDeviceId());
        } catch (JSONException e) { throw new IOException("Tidak dapat menyiapkan laporan error.", e); }
        requestSavedAccount("report_client_error", body);
    }

    /** Claim a single mail item. The server atomically credits the wallet once. */
    public JSONObject claimMail(String mailId) throws IOException {
        if (mailId == null || !mailId.trim().matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) {
            throw new IOException("ID surat tidak valid.");
        }
        JSONObject body = new JSONObject();
        try { body.put("mail_id", mailId.trim()); }
        catch (JSONException e) { throw new IOException("Tidak dapat menyiapkan klaim surat.", e); }
        return requestSavedAccount("claim_mail", body);
    }

    private JSONObject requestSavedAccount(String action, JSONObject body) throws IOException {
        String token = prefs.getString(KEY_TOKEN, "");
        // v1.1.6: sesi hilang -> masuk ulang otomatis dengan akun yang tersimpan (terenkripsi).
        if (token == null || token.trim().isEmpty()) token = autoLogin();
        if (token == null || token.trim().isEmpty()) throw new IOException("Silakan masuk dengan akun terlebih dahulu.");
        try {
            return playerRequest(action, body, token.trim());
        } catch (IOException e) {
            String message = e.getMessage();
            // Token ditolak server (kedaluwarsa/tidak valid): masuk ulang otomatis sekali, lalu ulangi permintaan.
            if (message != null && message.startsWith("[HTTP 401]")) {
                prefs.edit().remove(KEY_TOKEN).apply();
                String fresh = autoLogin();
                if (fresh != null && !fresh.trim().isEmpty()) return playerRequest(action, body, fresh.trim());
            }
            throw e;
        }
    }

    /** v1.1.6: masuk ulang memakai kredensial tersimpan. Kata sandi salah (401) -> kredensial dibuang. Galat jaringan -> dibiarkan. */
    private synchronized String autoLogin() {
        String current = prefs.getString(KEY_TOKEN, "");
        if (current != null && !current.trim().isEmpty()) return current; // sudah dipulihkan thread lain
        String[] saved = CredentialVault.load(context);
        if (saved == null) saved = nativeCredentialsOnce(); // akun yang sudah tersimpan di game sebelum v1.1.6
        if (saved == null) return null;
        try {
            authenticate("login", saved[0], saved[1]);
            return prefs.getString(KEY_TOKEN, "");
        } catch (IOException e) {
            String m = e.getMessage();
            if (m != null && m.startsWith("[HTTP 401]")) CredentialVault.clear(context);
            return null;
        }
    }

    private static volatile boolean nativeTried = false;

    /**
     * v1.1.6: akun yang sudah masuk sebelum update hanya tersimpan di game (Cocos2dxPrefsFile; urutan kunci =
     * uid, username, password, nickname, image, region seperti parameter modify.php). Dicoba SEKALI per proses
     * (agar tidak memicu penguncian percobaan salah di server); bila cocok, hasil login masuk ke CredentialVault.
     */
    private String[] nativeCredentialsOnce() {
        if (nativeTried) return null;
        nativeTried = true;
        try {
            SharedPreferences np = context.getSharedPreferences(AccountSession.NATIVE_PREFS, Context.MODE_PRIVATE);
            Object u = np.getAll().get(AccountSession.NATIVE_ACCOUNT_KEYS[1]);
            Object p = np.getAll().get(AccountSession.NATIVE_ACCOUNT_KEYS[2]);
            if (!(u instanceof String) || !(p instanceof String)) return null;
            String user = ((String) u).trim(), pass = (String) p;
            if (user.length() < 3 || user.length() > 30 || pass.isEmpty() || pass.length() > 60) return null;
            if (!user.matches("[\\p{L}\\p{N}_.\\-]+")) return null;
            return new String[]{user, pass};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** v1.1.6: dipanggil saat aplikasi dibuka / layar bos dibuka agar status "sudah login" tersambung ke server. */
    public boolean ensureSession() {
        try {
            if (hasAccount()) { getState(); return hasAccount(); } // uji token; 401 memicu login ulang otomatis
            String t = autoLogin();
            return t != null && !t.trim().isEmpty();
        } catch (IOException e) {
            return false; // v1.1.8: server tidak terjangkau / sesi ditolak -> jangan mengaku tersambung
        }
    }

    private JSONObject playerRequest(String action, JSONObject payload, String bearerToken) throws IOException {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(API_URL);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("apikey", ANON_KEY);
            connection.setRequestProperty("Authorization", "Bearer " + bearerToken);
            JSONObject request = new JSONObject(payload.toString());
            request.put("action", action);
            byte[] bytes = request.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = connection.getOutputStream()) { out.write(bytes); }
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
            String response = readAll(stream);
            JSONObject json;
            try { json = new JSONObject(response); }
            catch (JSONException notJson) {
                throw new IOException("Server pemain membalas HTTP " + status + " (bukan JSON).", notJson);
            }
            if (status < 200 || status >= 300 || json.optBoolean("ok", true) == false) {
                // v17.14.16: tampilkan pesan asli. Gateway Supabase memakai "message"/"msg", function memakai "error".
                String detail = json.optString("error", "");
                if (detail.isEmpty()) detail = json.optString("message", "");
                if (detail.isEmpty()) detail = json.optString("msg", "");
                if (detail.isEmpty()) detail = "Permintaan server pemain gagal.";
                // v1.0.9: function google-player di Supabase masih versi Google lama (belum diganti v1.0.9).
                String lower = detail.toLowerCase(java.util.Locale.ROOT);
                if (lower.contains("google id token") || lower.contains("google web oauth")
                        || lower.contains("aksi pemain tidak dikenal")) {
                    detail = "Server belum diperbarui: ganti kode function google-player di Supabase dengan versi terbaru (v1.1.0), lalu coba lagi.";
                }
                throw new IOException("[HTTP " + status + "] " + detail);
            }
            JSONObject data = json.optJSONObject("data");
            return data == null ? json : data;
        } catch (JSONException e) {
            throw new IOException("Jawaban server pemain tidak valid.", e);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readAll(InputStream input) throws IOException {
        if (input == null) return "{}";
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
