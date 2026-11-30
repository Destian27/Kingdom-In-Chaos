package com.destian.dtp;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * v1.0.8: jembatan Masuk / Daftar BAWAAN game.
 *
 * Dialog Masuk, Daftar, dan pengisian nama panggilan/avatar milik game (UIPopupLogIn, UIPopupSignUpAccount,
 * UIPopupSignUpInfo) memanggil NetworkManager::logIn / signUp / modifyAccount. Fungsi native itu mengirim
 * permintaan HTTP ke server lama. libgame.so sudah ditambal (tools/patch_v1_0_8_local_auth.py) sehingga
 * tiga permintaan itu menuju http://127.0.0.1:7391/ — server kecil ini. Jawabannya meniru format JSON asli
 * ({"status":..,"region":..,"image":..,"nickname":..}); semua logika game (toast, popup lanjutan, penyimpanan
 * akun) tetap dijalankan kode native game. Kata sandi diteruskan ke Edge Function lewat HTTPS dan TIDAK
 * disimpan oleh kelas ini; hanya token sesi (PlayerBackend) dan data tampilan (nama panggilan, avatar, wilayah).
 *
 * Kode status (pasti dari disassembly NetworkManager::onLogInHttpResponse / onSignupHttpResponse):
 *   Masuk : status >= 0 sukses (nilainya = id akun) | -1 akun tidak ada | -2 kata sandi salah/akun lama ditolak | negatif lain = galat jaringan.
 *   Daftar: status > 0 sukses (id akun) | 0 nama sudah dipakai | negatif = galat jaringan.
 */
public final class LocalAuthServer {
    public static final int PORT = 7391;

    private static final String PROFILE_PREFS = "kic_native_profile_v1";
    private static final long BACKEND_DEADLINE_MS = 17000L; // game menunggu 20 dtk (CCHttpClient timeout)
    private static final int NETWORK_ERROR = -9;
    private static final Pattern HTTP_CODE = Pattern.compile("^\\[HTTP (\\d{3})\\]\\s*(.*)$", Pattern.DOTALL);
    private static final String DEFAULT_REGION = "US";
    private static final int DEFAULT_IMAGE = 1;

    private static LocalAuthServer instance;
    /** Ringkasan (nama+kata sandi) yang sudah terbukti benar di server selama proses ini; hanya di memori. */
    private static volatile String verifiedDigest = "";

    /** v1.3.0: akun email yang baru lolos OTP di dialog Android; diterima game pada ketukan Masuk/Daftar berikutnya. */
    private static final class VerifiedEmail {
        final String name; final int uid; final long at = System.currentTimeMillis();
        VerifiedEmail(String name, int uid) { this.name = name; this.uid = uid; }
    }
    private static volatile VerifiedEmail pendingEmail;
    private static volatile VerifiedEmail lastAcceptedEmail;
    private static final long PENDING_TTL_MS = 10 * 60 * 1000L;
    private static final long REPLAY_TTL_MS = 2 * 60 * 1000L;

    /** Dipanggil EmailOtpDialog setelah OTP terverifikasi (result = balasan email_verify). */
    static void onEmailVerified(JSONObject result) {
        JSONObject profile = result == null ? null : result.optJSONObject("profile");
        String name = profile == null ? "" : profile.optString("nickname", "");
        if (name.isEmpty()) return;
        pendingEmail = new VerifiedEmail(name, uidOf(profile, name));
    }

    /** v1.3.0: balas profil akun email yang sudah masuk di perangkat bila nama yang dikirim game sama (atau kosong). */
    private JSONObject restoreEmailSession(String user) {
        PlayerBackend backend = new PlayerBackend(context);
        if (!backend.hasAccount() || !backend.isEmailAccount()) return null;
        String saved = backend.getSavedAccountName();
        if (saved.isEmpty() || !(user.isEmpty() || user.equalsIgnoreCase(saved))) return null;
        SharedPreferences prefs = context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE);
        int uid = prefs.getInt("uid." + saved.toLowerCase(Locale.ROOT), 0);
        if (uid <= 0) uid = uidFromName(saved);
        GameOnlineOverlay.refreshAccountChip();
        return profileJson(saved, uid);
    }

    private JSONObject acceptVerifiedEmail() {
        VerifiedEmail p = pendingEmail;
        long now = System.currentTimeMillis();
        if (p != null && now - p.at <= PENDING_TTL_MS) {
            pendingEmail = null;
            lastAcceptedEmail = p;
        } else {
            pendingEmail = null;
            p = lastAcceptedEmail; // ketukan ganda dari game: jawab sama selama 2 menit
            if (p == null || now - p.at > REPLAY_TTL_MS || !new PlayerBackend(context).hasAccount()) return null;
        }
        context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE).edit()
                .putInt("uid." + p.name.toLowerCase(Locale.ROOT), p.uid).apply();
        verifiedDigest = "";
        GameOnlineOverlay.refreshAccountChip();
        return profileJson(p.name, p.uid);
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());

    private LocalAuthServer(Context context) {
        this.context = context.getApplicationContext();
    }

    public static synchronized void start(Context context) {
        if (instance != null || context == null) return;
        instance = new LocalAuthServer(context);
        instance.begin();
    }

    public static void forgetVerifiedPassword() {
        verifiedDigest = "";
    }

    private void begin() {
        Thread acceptor = new Thread(new Runnable() {
            @Override public void run() { acceptLoop(); }
        }, "kic-local-auth");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    private void acceptLoop() {
        ServerSocket server = null;
        for (int attempt = 0; attempt < 20 && server == null; attempt++) {
            try {
                ServerSocket candidate = new ServerSocket();
                candidate.setReuseAddress(true);
                candidate.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), PORT), 16);
                server = candidate;
            } catch (IOException busy) {
                try { Thread.sleep(1500L); } catch (InterruptedException stop) { return; }
            }
        }
        if (server == null) return;
        while (!server.isClosed()) {
            try {
                final Socket client = server.accept();
                Thread worker = new Thread(new Runnable() {
                    @Override public void run() { serve(client); }
                }, "kic-local-auth-conn");
                worker.setDaemon(true);
                worker.start();
            } catch (IOException e) {
                if (server.isClosed()) return;
            }
        }
    }

    // ---------------------------------------------------------------- HTTP

    /** v1.1.7: permintaan HTTP lengkap (Arena mengunggah tim lewat POST multipart, jadi badan harus dibaca). */
    private static final class Request {
        String method = "GET";
        String target = "/";
        String contentType = "";
        byte[] body = new byte[0];
    }

    private static final int MAX_BODY_BYTES = 1024 * 1024;

    private void serve(Socket socket) {
        try {
            socket.setSoTimeout(8000);
            if (!socket.getInetAddress().isLoopbackAddress()) return;
            Request request = readRequest(socket.getInputStream(), socket.getOutputStream());
            byte[] body;
            if (request == null) {
                body = status(NETWORK_ERROR, null).toString().getBytes(StandardCharsets.UTF_8);
            } else {
                body = handleBytes(request);
            }
            String head = "HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\n"
                    + "Cache-Control: no-store\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
        } catch (IOException ignored) {
            // Game akan menampilkan galat jaringan bawaannya.
        } finally {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    /** Baca baris permintaan + header (batas 16 KB), lalu badan (Content-Length atau chunked; batas 1 MB). */
    private static Request readRequest(InputStream in, OutputStream out) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int previous3 = 0, previous2 = 0, previous1 = 0, current;
        while (head.size() < 16384 && (current = in.read()) != -1) {
            head.write(current);
            if (previous3 == '\r' && previous2 == '\n' && previous1 == '\r' && current == '\n') break;
            previous3 = previous2; previous2 = previous1; previous1 = current;
        }
        String text = new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
        String[] lines = text.split("\r?\n");
        if (lines.length == 0 || lines[0].trim().isEmpty()) return null;
        String[] parts = lines[0].trim().split(" ");
        Request request = new Request();
        request.method = parts[0].toUpperCase(Locale.ROOT);
        request.target = parts.length >= 2 ? parts[1] : "/";
        int length = -1;
        boolean chunked = false, expectContinue = false;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) continue;
            String name = lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = lines[i].substring(colon + 1).trim();
            if ("content-length".equals(name)) {
                try { length = Integer.parseInt(value); } catch (NumberFormatException e) { length = -1; }
            } else if ("content-type".equals(name)) {
                request.contentType = value;
            } else if ("transfer-encoding".equals(name) && value.toLowerCase(Locale.ROOT).contains("chunked")) {
                chunked = true;
            } else if ("expect".equals(name) && value.toLowerCase(Locale.ROOT).contains("100-continue")) {
                expectContinue = true;
            }
        }
        boolean hasBody = chunked || length > 0;
        if (hasBody && length > MAX_BODY_BYTES) throw new IOException("Badan permintaan terlalu besar.");
        if (hasBody && expectContinue) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }
        if (chunked) request.body = readChunked(in);
        else if (length > 0) request.body = readFully(in, length);
        return request;
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        byte[] data = new byte[length];
        int done = 0;
        while (done < length) {
            int n = in.read(data, done, length - done);
            if (n < 0) throw new IOException("Badan permintaan terputus.");
            done += n;
        }
        return data;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') line.write(c);
            if (line.size() > 64) break;
        }
        return new String(line.toByteArray(), StandardCharsets.ISO_8859_1).trim();
    }

    private static byte[] readChunked(InputStream in) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            int semi = sizeLine.indexOf(';');
            if (semi >= 0) sizeLine = sizeLine.substring(0, semi).trim();
            int size;
            try { size = Integer.parseInt(sizeLine, 16); } catch (NumberFormatException e) { throw new IOException("Potongan tidak valid."); }
            if (size < 0 || body.size() + size > MAX_BODY_BYTES) throw new IOException("Badan permintaan terlalu besar.");
            if (size == 0) { while (!readLine(in).isEmpty()) { /* buang trailer */ } break; }
            body.write(readFully(in, size));
            readLine(in); // CRLF penutup potongan
        }
        return body.toByteArray();
    }

    /** v1.1.7: jalur Arena (/pv...) memakai badan permintaan; selain itu sama seperti sebelumnya (hanya URL). */
    private byte[] handleBytes(Request request) {
        String target = request.target;
        String path = target;
        String query = "";
        int mark = target.indexOf('?');
        if (mark >= 0) { path = target.substring(0, mark); query = target.substring(mark + 1); }
        if (path.startsWith("/pv")) {
            try {
                return arena(path, parseQuery(query), request);
            } catch (RuntimeException e) {
                return WB_ERROR_BODY.getBytes(StandardCharsets.UTF_8);
            }
        }
        return handleBody(target).getBytes(StandardCharsets.UTF_8);
    }

    /** v1.1.0: jalur Bos Dunia (/wb...) membalas JSON game apa adanya; selain itu tetap jalur login v1.0.8. */
    private String handleBody(String target) {
        String path = target;
        String query = "";
        int mark = target.indexOf('?');
        if (mark >= 0) { path = target.substring(0, mark); query = target.substring(mark + 1); }
        if (path.startsWith("/sync")) return syncAccount();
        if (path.startsWith("/wb")) {
            try {
                return worldBoss(path, parseQuery(query));
            } catch (RuntimeException e) {
                return WB_ERROR_BODY;
            }
        }
        return handle(target).toString();
    }

    private JSONObject handle(String target) {
        String path = target;
        String query = "";
        int mark = target.indexOf('?');
        if (mark >= 0) { path = target.substring(0, mark); query = target.substring(mark + 1); }
        Map<String, String> params = parseQuery(query);
        try {
            if (path.startsWith("/login")) return login(params);
            if (path.startsWith("/signup")) return signup(params);
            if (path.startsWith("/mo")) return modify(params);
        } catch (RuntimeException e) {
            return status(NETWORK_ERROR, null);
        }
        return status(NETWORK_ERROR, null);
    }

    static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) return map;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            map.put(key, lenientDecode(value));
        }
        return map;
    }

    /** Game tidak meng-encode nama/kata sandi; %XX hanya didekode bila benar-benar berbentuk %XX. '+' dibiarkan. */
    static String lenientDecode(String value) {
        if (value == null) return "";
        if (value.indexOf('%') < 0) return value;
        byte[] raw = value.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length);
        for (int i = 0; i < raw.length; i++) {
            if (raw[i] == '%' && i + 2 < raw.length) {
                int hi = Character.digit((char) raw[i + 1], 16);
                int lo = Character.digit((char) raw[i + 2], 16);
                if (hi >= 0 && lo >= 0) { out.write((hi << 4) | lo); i += 2; continue; }
            }
            out.write(raw[i]);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- Bos Dunia (v1.1.0)

    /**
     * Badan balasan untuk galat. Bukan JSON ('{...}') sehingga parser game menolaknya dan memanggil callback galat
     * bawaan (toast "network_error"). Balasan JSON dengan status di luar 1..3 justru membuat game diam menunggu.
     */
    static final String WB_ERROR_BODY = "ERR";
    private static final long WB_TOAST_GAP_MS = 15000L;
    private static volatile long lastWorldBossToast = 0L;

    // v1.2.2: HP Bos Dunia TIDAK PERNAH naik di layar. (1) Selama pertarungan (matchid) yang sama, cur_hp yang naik dibuang
    // dan diganti HP terendah yang pernah diterima. (2) Bila jaringan gagal, balasan cadangan memakai balasan sah TERAKHIR
    // (bukan HP penuh 3.000.000 atau HP 0 seperti sebelumnya).
    private static final Object WB_HP_LOCK = new Object();
    private static long wbHpMatch = -1L;
    private static long wbHpFloor = -1L;
    private static final Map<String, String> WB_LAST_GOOD = new HashMap<String, String>();

    private static void wbClampHp(JSONObject result) {
        if (result == null) return;
        try {
            if (!result.has("cur_hp")) return;
            long match = result.optLong("matchid", -1L);
            long hp = result.optLong("cur_hp", -1L);
            if (match <= 0 || hp < 0) return;
            synchronized (WB_HP_LOCK) {
                if (match != wbHpMatch) { wbHpMatch = match; wbHpFloor = hp; return; }
                if (wbHpFloor >= 0 && hp > wbHpFloor) result.put("cur_hp", wbHpFloor);
                else wbHpFloor = hp;
            }
        } catch (JSONException ignored) { }
    }

    private static String wbLastGoodKey(String action, JSONObject params) {
        if ("wb_realtime".equals(action) || "wb_time".equals(action) || "wb_info".equals(action)) return action;
        if ("wb_state".equals(action) && params != null && params.optInt("score", -1) <= 0) return "wb_state_read";
        return null;
    }

    /** Jalur -> aksi Edge Function. Urutan penting: "/wbrinfo" dan "/wbranks" tidak saling awalan. */
    static String worldBossAction(String path) {
        if (path == null) return null;
        if (path.startsWith("/wbinfo")) return "wb_info";
        if (path.startsWith("/wbstate")) return "wb_state";
        if (path.startsWith("/wbstart")) return "wb_start";
        if (path.startsWith("/wbrinfo")) return "wb_rank_info";
        if (path.startsWith("/wbrtdata")) return "wb_realtime";
        if (path.startsWith("/wbtime")) return "wb_time";
        if (path.startsWith("/wbranks")) return "wb_ranks";
        return null;
    }

    private String worldBoss(String path, Map<String, String> q) {
        String action = worldBossAction(path);
        if (action == null) return WB_ERROR_BODY;
        JSONObject params = new JSONObject();
        try {
            if ("wb_state".equals(action)) {
                // score=-1 berarti hanya membaca keadaan boss; score>0 + uvryid sah = kirim hasil pertarungan.
                params.put("score", parseInt(q.get("score"), -1));
                params.put("ibd", parseInt(q.get("ibd"), 0));
                params.put("uvryid", trim(q.get("uvryid")));
                // v1.2.3: game mengirim hasil (tiket terisi) = pertarungan selesai -> kirim sisa damage langsung dulu.
                if (!trim(q.get("uvryid")).isEmpty()) WorldBossLive.finish();
            } else if ("wb_ranks".equals(action)) {
                params.put("matchids", trim(q.get("matchIds")));
            }
        } catch (JSONException e) {
            return WB_ERROR_BODY;
        }
        // v1.1.5: aksi baca-saja (info, waktu, peringkat) dicoba ulang SEKALI bila gagal karena jaringan/waktu habis
        // (bukan karena server menolak), supaya Tantangan Bos tidak gagal hanya karena Edge Function sedang dingin.
        boolean readOnly = isWorldBossReadOnly(action, params);
        IOException failure = null;
        final long began = System.currentTimeMillis();
        for (int attempt = 0; attempt < (readOnly ? 2 : 1); attempt++) {
            // Game menunggu 20 dtk: ulangi hanya bila percobaan pertama gagal cepat (< 6 dtk).
            if (attempt > 0 && System.currentTimeMillis() - began > 6000L) break;
            try {
                JSONObject result = callWorldBoss(action, params);
                // v1.2.3: tiket pertarungan baru (status 1 = berlangsung) -> mulai hitung damage langsung dari karakter.
                if ("wb_start".equals(action) && result != null && result.optInt("status", 0) == 1) {
                    WorldBossLive.arm(result.optString("uvryid", ""));
                }
                // Jangan pernah meneruskan balasan kosong: game menganggap {} sebagai respons rusak tanpa callback galat jelas.
                if (result == null || result.length() == 0) return readOnly ? worldBossFallback(action) : WB_ERROR_BODY;
                if ("wb_realtime".equals(action) || "wb_state".equals(action)) wbClampHp(result);
                String goodKey = wbLastGoodKey(action, params);
                if (goodKey != null) { synchronized (WB_HP_LOCK) { WB_LAST_GOOD.put(goodKey, result.toString()); } }
                return result.toString();
            } catch (IOException e) {
                failure = e;
                if (httpCode(e) != 0) break; // server menjawab dengan galat: mengulang tidak membantu
            }
        }
        // Polling (hitung mundur & data langsung) tidak boleh membanjiri layar dengan toast.
        boolean polling = "wb_time".equals(action) || "wb_realtime".equals(action);
        if (!polling && needsLogin(failure)) GameOnlineOverlay.promptReconnect(); // v1.1.8
        String detail = httpDetail(failure);
        long now = System.currentTimeMillis();
        if (!polling && !detail.isEmpty() && now - lastWorldBossToast > WB_TOAST_GAP_MS) {
            lastWorldBossToast = now;
            toast(detail);
        }
        // v1.1.5: untuk aksi baca-saja, balas keadaan "istirahat" yang sah supaya layar Tantangan Bos tetap terbuka
        // (penyebab galat tetap tampil lewat toast di atas). Mulai bertarung & kirim skor tetap galat apa adanya.
        if (readOnly) {
            String goodKey = wbLastGoodKey(action, params);
            if (goodKey != null) {
                synchronized (WB_HP_LOCK) {
                    String last = WB_LAST_GOOD.get(goodKey);
                    if (last != null) return last; // v1.2.2: pakai balasan sah terakhir, HP tidak lompat
                }
            }
            return worldBossFallback(action);
        }
        return WB_ERROR_BODY;
    }

    /** v1.1.8: galat "belum masuk" (tidak ada sesi/kata sandi tersimpan, atau kata sandi tersimpan ditolak). */
    static boolean needsLogin(IOException e) {
        String m = e == null ? null : e.getMessage();
        return m != null && (m.contains("Silakan masuk dengan akun") || m.startsWith("[HTTP 401]"));
    }

    /** Aksi yang hanya membaca keadaan boss: aman diulang dan aman dijawab dengan keadaan istirahat. */
    static boolean isWorldBossReadOnly(String action, JSONObject params) {
        if ("wb_info".equals(action) || "wb_time".equals(action) || "wb_realtime".equals(action)
                || "wb_rank_info".equals(action) || "wb_ranks".equals(action)) return true;
        return "wb_state".equals(action) && params != null && params.optInt("score", -1) <= 0;
    }

    /**
     * Balasan cadangan berbentuk persis JSON server (kunci sama dengan google-player v1.1.x): status 2 = istirahat.
     * Dipakai hanya bila server tidak terjangkau; tidak mengubah data apa pun.
     */
    static String worldBossFallback(String action) {
        try {
            JSONObject out = new JSONObject();
            if ("wb_time".equals(action)) {
                out.put("status", 2); out.put("time", 3600);
            } else if ("wb_realtime".equals(action)) {
                out.put("status", 2); out.put("cur_hp", 0); out.put("boss_time", 0); out.put("myrank", 0);
                out.put("related_rank_size", 0); out.put("top_rank_size", 0);
            } else if ("wb_rank_info".equals(action)) {
                out.put("status", 0); out.put("myrank", 0); out.put("myscore", 0); out.put("top_rank_size", 0);
            } else if ("wb_ranks".equals(action)) {
                out.put("status", 0); out.put("result", ""); putFallbackBonuses(out);
            } else if ("wb_state".equals(action)) {
                out.put("status", 2); out.put("total_hp", 3000000); out.put("cur_hp", 3000000);
                out.put("attack", 60); out.put("armor", 20); out.put("matchid", 0);
                out.put("get_rt_data_interval", "5"); out.put("damage_factor", "1");
                out.put("boss_time", 0); out.put("wait_time", 0); out.put("total_wait_time", 0);
                out.put("myrank", 0); out.put("myscore", 0);
                out.put("related_rank_size", 0); out.put("top_rank_size", 0);
            } else { // wb_info
                out.put("status", 2); out.put("boss_name", "alchemist"); out.put("require_version", 0);
                out.put("time", 3600); putFallbackBonuses(out);
            }
            return out.toString();
        } catch (JSONException e) {
            return WB_ERROR_BODY;
        }
    }

    private static void putFallbackBonuses(JSONObject out) throws JSONException {
        int[][] rows = {{1, 1, 2, 300}, {2, 3, 2, 150}, {4, 10, 2, 60}, {11, 50, 1, 20000}};
        out.put("lastblood", new JSONObject().put("type", 2).put("count", 50));
        out.put("bonus_size", rows.length);
        for (int i = 0; i < rows.length; i++) {
            out.put("bonus" + i, new JSONObject().put("start", rows[i][0]).put("end", rows[i][1])
                    .put("type", rows[i][2]).put("count", rows[i][3]));
        }
    }

    private JSONObject callWorldBoss(final String action, final JSONObject params) throws IOException {
        final PlayerBackend backend = new PlayerBackend(context);
        FutureTask<JSONObject> task = new FutureTask<>(new Callable<JSONObject>() {
            @Override public JSONObject call() throws Exception {
                return backend.worldBoss(action, params);
            }
        });
        Thread worker = new Thread(task, "kic-local-worldboss");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(BACKEND_DEADLINE_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IOException("Server terlalu lama menjawab.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Dibatalkan.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException(String.valueOf(cause), cause);
        }
    }

    // ---------------------------------------------------------------- Arena (v1.1.7)

    private static volatile long lastArenaToast = 0L;

    /** Jalur -> aksi Edge Function. Nama jalur dipadatkan dengan '_' di akhir (lihat tools/patch_v1_1_7_arena.py). */
    static String arenaAction(String path) {
        if (path == null || !path.startsWith("/pv")) return null;
        String name = path.substring(1);
        int end = name.length();
        while (end > 0 && name.charAt(end - 1) == '_') end--;
        name = name.substring(0, end);
        if ("pvup".equals(name)) return "pv_up";
        if ("pvopp".equals(name) || "pvoppg".equals(name)) return "pv_opp";
        if ("pvtop".equals(name)) return "pv_top";
        if ("pvstart".equals(name)) return "pv_start";
        if ("pvrec".equals(name)) return "pv_rec";
        if ("pvfind".equals(name)) return "pv_find";
        return null;
    }

    private byte[] arena(String path, Map<String, String> q, Request request) {
        final byte[] error = WB_ERROR_BODY.getBytes(StandardCharsets.UTF_8);
        String action = arenaAction(path);
        if (action == null) return error;
        JSONObject params = new JSONObject();
        try {
            for (Map.Entry<String, String> entry : q.entrySet()) params.put(entry.getKey(), entry.getValue());
            if (request.body.length > 0) {
                params.put("body_b64", Base64.encodeToString(request.body, Base64.NO_WRAP));
                params.put("content_type", request.contentType);
            }
        } catch (JSONException e) {
            return error;
        }
        IOException failure = null;
        final long began = System.currentTimeMillis();
        // Mulai duel memakai jatah: tidak diulang. Aksi lain boleh diulang SEKALI bila gagal cepat karena jaringan.
        int attempts = "pv_start".equals(action) ? 1 : 2;
        for (int attempt = 0; attempt < attempts; attempt++) {
            if (attempt > 0 && System.currentTimeMillis() - began > 6000L) break;
            try {
                JSONObject result = callArena(action, params);
                if (result == null || result.length() == 0) return error;
                return arenaBody(result);
            } catch (IOException e) {
                failure = e;
                if (httpCode(e) != 0) break;
            } catch (JSONException e) {
                return error;
            }
        }
        if (needsLogin(failure)) GameOnlineOverlay.promptReconnect(); // v1.1.8
        String detail = httpDetail(failure);
        long now = System.currentTimeMillis();
        if (!detail.isEmpty() && now - lastArenaToast > WB_TOAST_GAP_MS) {
            lastArenaToast = now;
            toast(detail);
        }
        return error;
    }

    /**
     * Susun badan balasan. Jawaban "mulai duel" (framed=true) berbentuk: [panjang JSON desimal][JSON][buffer tim lawan];
     * game memotongnya dengan panjang itu dan memeriksa md5 buffer. Jawaban lain adalah JSON biasa.
     */
    static byte[] arenaBody(JSONObject result) throws JSONException {
        JSONObject json = result.optJSONObject("json");
        if (json == null) return result.toString().getBytes(StandardCharsets.UTF_8);
        byte[] jsonBytes = json.toString().getBytes(StandardCharsets.UTF_8);
        if (!result.optBoolean("framed", false)) return jsonBytes;
        String b64 = result.optString("buffer_b64", "");
        byte[] buffer = b64.isEmpty() ? new byte[0] : Base64.decode(b64, Base64.DEFAULT);
        ByteArrayOutputStream out = new ByteArrayOutputStream(jsonBytes.length + buffer.length + 12);
        byte[] prefix = String.valueOf(jsonBytes.length).getBytes(StandardCharsets.US_ASCII);
        out.write(prefix, 0, prefix.length);
        out.write(jsonBytes, 0, jsonBytes.length);
        out.write(buffer, 0, buffer.length);
        return out.toByteArray();
    }

    private JSONObject callArena(final String action, final JSONObject params) throws IOException {
        final PlayerBackend backend = new PlayerBackend(context);
        FutureTask<JSONObject> task = new FutureTask<>(new Callable<JSONObject>() {
            @Override public JSONObject call() throws Exception {
                return backend.arena(action, params);
            }
        });
        Thread worker = new Thread(task, "kic-local-arena");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(BACKEND_DEADLINE_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IOException("Server terlalu lama menjawab.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Dibatalkan.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException(String.valueOf(cause), cause);
        }
    }

    // ---------------------------------------------------------------- actions

    /**
     * v1.1.6: tombol "Sinkronkan" bawaan game (dulu unggah save ke server lama yang sudah mati). Kini: pastikan akun
     * DTP tersambung ke server (login otomatis dengan kredensial tersimpan bila token hilang/kedaluwarsa), lalu
     * balas JSON sukses. Bila gagal, alasan ditampilkan lewat toast.
     */
    private String syncAccount() {
        final PlayerBackend backend = new PlayerBackend(context);
        FutureTask<Boolean> task = new FutureTask<>(new Callable<Boolean>() {
            @Override public Boolean call() { return backend.ensureSession(); }
        });
        Thread worker = new Thread(task, "kic-local-sync");
        worker.setDaemon(true);
        worker.start();
        boolean ok = false;
        try {
            ok = task.get(BACKEND_DEADLINE_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            toast("Server terlalu lama menjawab. Coba lagi.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            // abaikan: dianggap gagal
        }
        if (!ok) {
            if (!backend.hasAccount()) {
                // v1.1.8: tanpa kata sandi tersimpan -> minta kata sandi lewat dialog (sekali), bukan hanya toast.
                toast("Akun belum tersambung. Masuk lagi dengan email dan kode OTP.");
                GameOnlineOverlay.promptReconnect();
            } else {
                toast("Server tidak terjangkau. Periksa internet lalu coba lagi.");
            }
            return WB_ERROR_BODY;
        }
        GameOnlineOverlay.refreshAccountChip();
        toast("Akun tersambung ke server.");
        try {
            return new JSONObject().put("status", 1).put("ts", System.currentTimeMillis() / 1000L)
                    .put("gid", "").put("md5", "").toString();
        } catch (JSONException e) {
            return WB_ERROR_BODY;
        }
    }

    private JSONObject login(Map<String, String> q) {
        JSONObject verified = acceptVerifiedEmail(); // v1.3.0: email + OTP sudah lolos di dialog Android
        if (verified != null) return verified;
        String user = trim(q.get("username"));
        String pass = q.get("password") == null ? "" : q.get("password");
        // v1.3.0: akun email yang sesinya masih ada di perangkat (token atau rahasia perangkat) dianggap sudah masuk,
        // jadi game yang mengirim ulang nama akun tersimpan saat dibuka tidak memunculkan dialog email berulang.
        JSONObject restored = restoreEmailSession(user);
        if (restored != null) return restored;
        try {
            // Akun lama (Nama Pengguna + Kata Sandi) tetap bisa masuk lewat dialog bawaan game.
            JSONObject result = callBackend(true, user, pass);
            return accepted(user, pass, result);
        } catch (IOException e) {
            int code = httpCode(e);
            if (code == 429) return status(-2, httpDetail(e));
            if (code == 0) return status(NETWORK_ERROR, null);
            if (code == 401 || code == 400) {
                GameOnlineOverlay.showEmailLogin("Masuk kini memakai email + kode OTP. Akun lama? ketuk tombol di bawah.");
                return status(NETWORK_ERROR, "Masuk memakai Email + kode OTP. Dialog email dibuka.");
            }
            return status(NETWORK_ERROR, httpDetail(e));
        }
    }

    private JSONObject signup(Map<String, String> q) {
        JSONObject verified = acceptVerifiedEmail(); // v1.3.0
        if (verified != null) return verified;
        // Daftar akun baru = email + OTP (kolom Nama Pengguna game hanya menerima huruf/angka, jadi email diketik di dialog Android).
        GameOnlineOverlay.showEmailLogin("Daftar dengan email. Kami kirim kode 6 digit ke emailmu.");
        return status(NETWORK_ERROR, "Daftar memakai Email + kode OTP. Dialog email dibuka.");
    }

    /** modify.php: nama panggilan / avatar / wilayah (dan, di game, ubah kata sandi). */
    private JSONObject modify(Map<String, String> q) {
        String user = trim(q.get("username"));
        String pass = q.get("password") == null ? "" : q.get("password");
        PlayerBackend backend = new PlayerBackend(context);
        // v1.0.9: dialog nama panggilan/avatar kadang mengirim permintaan tanpa nama pengguna atau tanpa kata sandi.
        // Selama sesi akun ini masih sah di perangkat, pakai nama akun yang tersimpan dan jangan menolak.
        String saved = backend.getSavedAccountName();
        // v1.3.0: akun email tidak memakai kata sandi; nama/sandi di dialog game hanyalah isian bebas.
        boolean emailAccount = backend.hasAccount() && backend.isEmailAccount();
        boolean sameSession = backend.hasAccount() && !saved.isEmpty()
                && (emailAccount || user.isEmpty() || user.equalsIgnoreCase(saved));
        if (sameSession) user = saved;
        boolean needVerify = !(sameSession && (emailAccount || pass.isEmpty() || digest(user, pass).equals(verifiedDigest)));
        if (needVerify) {
            try {
                accepted(user, pass, callBackend(true, user, pass));
            } catch (IOException e) {
                int code = httpCode(e);
                if (code == 401) {
                    // Kata sandi yang dikirim berbeda dari milik akun = percobaan UBAH kata sandi.
                    return status(NETWORK_ERROR, "Mengubah kata sandi belum didukung server DTP. Hubungi admin.");
                }
                return status(NETWORK_ERROR, code == 0 ? null : httpDetail(e));
            }
        }
        SharedPreferences prefs = context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE);
        String key = user.toLowerCase(Locale.ROOT);
        String nick = trim(q.get("nickname"));
        String region = trim(q.get("region"));
        int image = parseInt(q.get("image"), -1);
        SharedPreferences.Editor edit = prefs.edit();
        if (!nick.isEmpty()) edit.putString("nick." + key, nick);
        if (!region.isEmpty()) edit.putString("region." + key, region);
        if (image > 0) edit.putInt("image." + key, image);
        edit.apply();
        if (emailAccount && !nick.isEmpty() && !nick.equalsIgnoreCase(saved)) {
            // v1.3.0: nama panggilan dari popup game ikut ke server (admin melihat nama yang sama). Gagal = tetap tersimpan lokal.
            final String wanted = nick;
            new Thread(new Runnable() {
                @Override public void run() {
                    try { new PlayerBackend(context).setNickname(wanted); }
                    catch (IOException e) { toast(EmailOtpDialog.clean(e)); }
                }
            }, "kic-set-nickname").start();
        }
        return profileJson(user, prefs.getInt("uid." + key, uidFromName(user)));
    }

    private JSONObject accepted(String user, String pass, JSONObject result) {
        JSONObject profile = result == null ? null : result.optJSONObject("profile");
        String name = profile == null ? user : profile.optString("nickname", user);
        if (name.isEmpty()) name = user;
        int uid = uidOf(profile, name);
        context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE).edit()
                .putInt("uid." + user.toLowerCase(Locale.ROOT), uid).apply();
        verifiedDigest = digest(user, pass);
        GameOnlineOverlay.refreshAccountChip();
        return profileJson(name, uid);
    }

    private JSONObject profileJson(String user, int uid) {
        SharedPreferences prefs = context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE);
        String key = user.toLowerCase(Locale.ROOT);
        JSONObject json = new JSONObject();
        try {
            json.put("status", uid);
            json.put("region", prefs.getString("region." + key, DEFAULT_REGION));
            json.put("image", prefs.getInt("image." + key, DEFAULT_IMAGE));
            json.put("nickname", prefs.getString("nick." + key, user));
        } catch (JSONException ignored) { }
        return json;
    }

    private JSONObject status(int code, String message) {
        if (message != null && !message.isEmpty()) toast(message);
        JSONObject json = new JSONObject();
        try { json.put("status", code); } catch (JSONException ignored) { }
        return json;
    }

    // ---------------------------------------------------------------- helpers

    private JSONObject callBackend(final boolean login, final String user, final String pass) throws IOException {
        final PlayerBackend backend = new PlayerBackend(context);
        FutureTask<JSONObject> task = new FutureTask<>(new Callable<JSONObject>() {
            @Override public JSONObject call() throws Exception {
                return login ? backend.login(user, pass) : backend.register(user, pass);
            }
        });
        Thread worker = new Thread(task, "kic-local-auth-backend");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(BACKEND_DEADLINE_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IOException("Server terlalu lama menjawab.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Dibatalkan.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException(String.valueOf(cause), cause);
        }
    }

    private void toast(final String message) {
        main.post(new Runnable() {
            @Override public void run() {
                try { Toast.makeText(context, message, Toast.LENGTH_LONG).show(); } catch (RuntimeException ignored) { }
            }
        });
    }

    private static int httpCode(IOException e) {
        String message = e == null ? null : e.getMessage();
        if (message == null) return 0;
        Matcher m = HTTP_CODE.matcher(message);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private static String httpDetail(IOException e) {
        String message = e == null ? null : e.getMessage();
        if (message == null) return "";
        Matcher m = HTTP_CODE.matcher(message);
        return (m.find() ? m.group(2) : message).trim();
    }

    /** Id angka stabil (>0) untuk game; hanya dipakai game secara lokal. */
    static int uidOf(JSONObject profile, String fallbackName) {
        long value = 0;
        if (profile != null) {
            String digits = profile.optString("player_id", "").replaceAll("[^0-9]", "");
            if (!digits.isEmpty() && digits.length() <= 9) value = Long.parseLong(digits);
            if (value <= 0) value = (profile.optString("player_uuid", "").hashCode() & 0x3fffffff);
        }
        if (value <= 0) value = uidFromName(fallbackName);
        return (int) value;
    }

    static int uidFromName(String name) {
        int v = (name == null ? "" : name.toLowerCase(Locale.ROOT)).hashCode() & 0x3fffffff;
        return v <= 0 ? 1 : v;
    }

    private static String digest(String user, String pass) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] out = sha.digest((user.toLowerCase(Locale.ROOT) + "\u0000" + pass).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : out) hex.append(String.format(Locale.ROOT, "%02x", b));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return "";
        }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static int parseInt(String value, int fallback) {
        try { return Integer.parseInt(value == null ? "" : value.trim()); } catch (NumberFormatException e) { return fallback; }
    }
}
