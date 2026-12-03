# -*- coding: utf-8 -*-
"""
patch_v1_4_7.py - menambal proyek Kingdom In Chaos DTP v1.4.6 -> v1.4.7.

Dijalankan:  python3 tools/patch_v1_4_7.py <folder-proyek-v1.4.6>
Setiap penggantian WAJIB cocok tepat satu kali (assert).

LATAR (laporan 3 Des 2026, APK 1.4.6): surat Jubah/Kalung/Cincin Universal berstatus "Tertunda 0/3 - APK menerima surat;
menunggu game siap memasukkan item" dan panel Pesan kosong. Tidak ada laporan baru ke admin sesudah laporan awal.
Itu berarti langkah native (addGearNotice -> baca-balik -> cadangan tas) belum sempat/belum terbukti berjalan.

Yang terlihat dari kode (bukan tebakan): laporan tertunda dibatasi 15 dtk/surat (laporan awal saat surat diterima sudah
memakai jatah itu), uji kontrol perisai bisa menunda sampai 6 percobaan x 5 dtk, dan saat game di-pause (pemain pindah
ke browser) siklus 1 dtk berhenti tanpa memberi tahu admin. Penyebab pasti di HP BELUM terbukti; v1.4.7 membuat keadaan
itu TERLIHAT dan mempercepat pemanasan, tanpa mengubah logika keamanan perisai.
"""
import sys
from pathlib import Path

ROOT = Path(sys.argv[1]).resolve()


def sub_once(text, old, new, label):
    n = text.count(old)
    assert n == 1, "%s: pola cocok %d kali (harus 1)" % (label, n)
    return text.replace(old, new)


# ===================================================================================================================
# 1) Java: NativeGameRuntimeSync
# ===================================================================================================================
jp = ROOT / "dtp/src/com/destian/dtp/NativeGameRuntimeSync.java"
j = jp.read_text(encoding="utf8")

# 1a. jeda laporan "tertunda" 15 dtk -> 3 dtk (status yang sama tetap tidak dikirim ulang oleh pembanding state)
j = sub_once(j, "if (last != null && now - last < 15000L) return;",
             "if (last != null && now - last < REPORT_MIN_GAP_MS) return;", "java:throttle")
j = sub_once(j, "    private static final long GEAR_RETRY_COOLDOWN_MS = 5000L;\n",
             "    private static final long GEAR_RETRY_COOLDOWN_MS = 5000L;\n"
             "    // v1.4.7: pemanasan uji kontrol perisai (hingga 6 percobaan) dulu butuh 6 x 5 dtk = 30 dtk game di layar depan sebelum item\n"
             "    // pertama sempat dicoba. Percobaan itu hanya dihitung bila data game sudah ada dan dilindungi runGuarded, jadi jedanya dipendekkan.\n"
             "    private static final long PROBE_PENDING_COOLDOWN_MS = 1500L;\n"
             "    // v1.4.7: jeda minimum antar laporan 'tertunda' berbeda untuk satu surat (dulu 15 dtk sehingga alasan sebenarnya tidak sempat terkirim).\n"
             "    private static final long REPORT_MIN_GAP_MS = 3000L;\n", "java:consts")

# 1b. cooldown pendek bila alasan = uji kontrol belum selesai
j = sub_once(j,
    "gearRetryNotBeforeMs = android.os.SystemClock.elapsedRealtime() + GEAR_RETRY_COOLDOWN_MS;   // v1.3.6",
    "gearRetryNotBeforeMs = android.os.SystemClock.elapsedRealtime()\n"
    "                                                + ((gr != null && gr.startsWith(\"GAME_STATE_NOT_READY|probe_control_pending\"))\n"
    "                                                    ? PROBE_PENDING_COOLDOWN_MS : GEAR_RETRY_COOLDOWN_MS);   // v1.3.6 / v1.4.7",
    "java:cooldown")

# 1c. satu surat macet tidak boleh memblokir surat lain + semua alasan tertunda dilaporkan
old_def = '''                            } else {
                                Log.w(TAG, "Mail reward native sync deferred: " + result);
                                break;
                            }'''
new_def = '''                            } else {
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
                            }'''
j = sub_once(j, old_def, new_def, "java:no-block")

# 1d. alasan 'surface belum siap' dilaporkan, plus helper pelaporan untuk semua surat tertunda
old_retry = '''    private static void retryPending(final Activity activity, int retry, String reason) {
        if (activity == null || activity.isFinishing()) return;
        activity.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString("native_mail_last_result", reason).apply();'''
new_retry = '''    /** v1.4.7: jumlah unit item (gear) pada satu catatan surat. */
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
        }'''
j = sub_once(j, old_retry, new_retry, "java:retryPending")
jp.write_text(j, encoding="utf8")

# ===================================================================================================================
# 2) Java: DtpApp - lapor saat game dijeda
# ===================================================================================================================
dp = ROOT / "dtp/src/com/destian/dtp/DtpApp.java"
d = dp.read_text(encoding="utf8")
d = sub_once(d, '''            CrashReporter.mark(this, "game paused; changingConfigurations="
                    + a.isChangingConfigurations());''',
'''            CrashReporter.mark(this, "game paused; changingConfigurations="
                    + a.isChangingConfigurations());
            // v1.4.7: surat ber-item yang belum selesai dilaporkan ke admin sebagai "menunggu game dibuka lagi".
            if (!a.isChangingConfigurations()) NativeGameRuntimeSync.reportPausedPending(this);''', "dtpapp:paused")
dp.write_text(d, encoding="utf8")

# ===================================================================================================================
# 3) Java: CrashUploader - proses dimatikan di latar belakang BUKAN "Game Crash"
# ===================================================================================================================
cp = ROOT / "dtp/src/com/destian/dtp/CrashUploader.java"
c = cp.read_text(encoding="utf8")
c = sub_once(c, '''        backend.reportClientError("crash", summarize(report), report, "force_close", versionName(app));''',
'''        // v1.4.7: penanda sesi bertahan saat game hanya di-pause, jadi proses yang dimatikan Android/MIUI di latar belakang (atau digeser
        // dari Recent) dulu dicatat sebagai "Game Crash/force_close". Bila tidak ada exception Java, jejak terakhir = "game paused", dan
        // Android tidak menyebut CRASH/ANR, laporan dikirim sebagai catatan biasa (kategori error, aksi background_kill).
        if (isBackgroundKill(report)) {
            backend.reportClientError("error", "Proses game dihentikan saat di latar belakang (bukan crash: tidak ada exception, jejak terakhir game paused)",
                    report, "background_kill", versionName(app));
        } else {
            backend.reportClientError("crash", summarize(report), report, "force_close", versionName(app));
        }''', "uploader:send")
c = sub_once(c, '''    /** Satu baris ringkasan: nama exception Java bila ada, bila tidak "Game keluar sendiri". */''',
'''    /** v1.4.7: true bila laporan tampak seperti proses yang dimatikan saat game di-pause (bukan crash). Ragu = false (tetap dianggap crash). */
    static boolean isBackgroundKill(String report) {
        try {
            if (report == null) return false;
            if (report.contains("JAVA UNCAUGHT EXCEPTION") || report.contains("== JAVA CRASH: EXCEPTION DAN STACK TRACE ==")) return false;
            if (report.contains("CRASH_NATIVE") || report.contains("CRASH_JAVA") || report.contains("alasan=ANR")
                    || report.contains("INITIALIZATION_FAILURE")) return false;
            if (report.contains("SIGSEGV") || report.contains("Fatal signal") || report.contains("AndroidRuntime: FATAL")) return false;
            String head = "== JEJAK SESI SEBELUMNYA ==";
            int at = report.indexOf(head);
            if (at < 0) return false;
            int from = at + head.length();
            int to = report.indexOf("\\n== ", from);
            String trace = to < 0 ? report.substring(from) : report.substring(from, to);
            String last = "";
            for (String line : trace.split("\\n")) {
                if (line.trim().length() > 0) last = line.trim();
            }
            return last.contains("game paused");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Satu baris ringkasan: nama exception Java bila ada, bila tidak "Game keluar sendiri". */''', "uploader:helper")
cp.write_text(c, encoding="utf8")

# ===================================================================================================================
# 4) C++: kode 'probe_control_pending' memuat jumlah percobaan (try=n/6)
# ===================================================================================================================
np_ = ROOT / "dtp/native/game_runtime_bridge.cpp"
n = np_.read_text(encoding="utf8")
n = sub_once(n, "bool gearProbeReliable() { return g_probeReliable != 0; }\n",
"bool gearProbeReliable() { return g_probeReliable != 0; }\n"
"\n"
"// v1.4.7: alasan 'uji kontrol belum selesai' kini memuat jumlah percobaan (try=n/6) supaya admin melihat kemajuan pemanasan.\n"
"jstring probePendingResult(JNIEnv* env) {\n"
"    char text[96];\n"
"    snprintf(text, sizeof(text), \"GAME_STATE_NOT_READY|probe_control_pending;try=%d/6\", static_cast<int>(g_shieldTried));\n"
"    return result(env, text);\n"
"}\n", "cpp:helper")
old_a = 'if (!gearProbeReliable() && !probeUnavailable) return result(env, "GAME_STATE_NOT_READY|probe_control_pending");'
assert n.count(old_a) == 2, "cpp:pending dua tempat: %d" % n.count(old_a)
n = n.replace(old_a, 'if (!gearProbeReliable() && !probeUnavailable) return probePendingResult(env);')
n = sub_once(n,
    'if (!ensureGearShield(game)) return result(env, gearProbeReliable() ? "GAME_STATE_NOT_READY|shield" : "GAME_STATE_NOT_READY|probe_control_pending");',
    'if (!ensureGearShield(game)) return gearProbeReliable() ? result(env, "GAME_STATE_NOT_READY|shield") : probePendingResult(env);',
    "cpp:purge")
np_.write_text(n, encoding="utf8")

# ===================================================================================================================
# 5) Admin: label status baru
# ===================================================================================================================
old_label = '''  if (d.status === "delivered") return `<br><b>✓ Masuk Pesan game</b>${n}${apk}${code}${when}`;'''
assert old_label.count("\n") == 0
ap = ROOT / "admin.html"
a = ap.read_text(encoding="utf8")
a = sub_once(a, "  // v1.4.6: bila Pesan terbukti menolak item,",
 '''  // v1.4.7: alasan tertunda yang kini dilaporkan APK diberi penjelasan singkat.
  if (d.status === "deferred" && /^GAME_PAUSED/.test(String(d.code || ""))) return `<br><b>⏸ Menunggu game dibuka lagi</b>${n}${apk}${code}${when}<br><span class="mini">Game dijeda/ditutup sebelum item masuk. Buka game dan biarkan di layar depan.</span>`;
  if (d.status === "deferred" && /probe_control_pending/.test(String(d.code || ""))) return `<br><b>… Game masih memanaskan uji keamanan item</b>${n}${apk}${code}${when}<br><span class="mini">Biarkan game terbuka beberapa detik; item dicoba otomatis.</span>`;
  // v1.4.6: bila Pesan terbukti menolak item,''', "admin:label")
ap.write_text(a, encoding="utf8")
(ROOT / "kingdom-in-chaos-dtp-admin-v1_4_7.html").write_text(a, encoding="utf8")

# ===================================================================================================================
# 6) Versi
# ===================================================================================================================
yp = ROOT / "kingdom-in-chaos-decompiled/apktool.yml"
y = yp.read_text(encoding="utf8")
y = sub_once(y, "versionCode: 146", "versionCode: 147", "yml:code")
y = sub_once(y, "versionName: 1.4.6", "versionName: 1.4.7", "yml:name")
yp.write_text(y, encoding="utf8")
(ROOT / "VERSION-v1.4.7.txt").write_text(
    "v1.4.7 - Surat item: SEMUA alasan tertunda dilaporkan ke admin (jeda laporan 15->3 dtk, game dijeda, GL belum siap, try=n/6), "
    "pemanasan uji perisai lebih cepat (jeda 1,5 dtk), satu surat macet tidak lagi memblokir surat lain, proses yang dimatikan di "
    "latar belakang tidak lagi dicatat sebagai Game Crash. SQL/TS tidak berubah (v1_4_3 / v1_4_5). Admin v1_4_7.\n", encoding="utf8")

# ===================================================================================================================
# 7) Tes lama yang mengunci keadaan v1.4.6 (nilai literal yang memang diubah v1.4.7)
# ===================================================================================================================
tp = ROOT / "tests/test_v1_3_8_pesan.py"; tt = tp.read_text(encoding="utf8")
tt = sub_once(tt, 'assert "probe_control_pending" in fn and "checkProbe" in fn',
              '# v1.4.7: alasan memuat try=n/6 lewat pembantu probePendingResult.\n    assert "probePendingResult" in fn and "checkProbe" in fn', "test:v1_3_8")
tp.write_text(tt, encoding="utf8")
tp = ROOT / "tests/test_v1_3_9_delivery.py"; tt = tp.read_text(encoding="utf8")
tt = sub_once(tt, 'assert "15000L" in S  # jeda laporan per surat',
              'assert "REPORT_MIN_GAP_MS = 3000L" in S  # jeda laporan per surat (v1.4.7: 15 dtk -> 3 dtk)', "test:v1_3_9")
tp.write_text(tt, encoding="utf8")
tp = ROOT / "tests/test_v1_4_6_pesan_verify.py"; tt = tp.read_text(encoding="utf8")
tt = sub_once(tt, '    assert rd("admin.html") == rd("kingdom-in-chaos-dtp-admin-v1_4_6.html")\n',
              '    # v1.4.7: admin.html kini = v1_4_7 (arsip v1_4_6 tetap memuat label TAS_CADANGAN dan tidak berubah).\n'
              '    assert rd("admin.html") == rd("kingdom-in-chaos-dtp-admin-v1_4_7.html")\n', "test:v1_4_6:admin")
tt = sub_once(tt, 'assert "versionName: 1.4.6" in yml and "versionCode: 146" in yml',
              'assert ("versionName: 1.4.6" in yml and "versionCode: 146" in yml) or ("versionName: 1.4.7" in yml and "versionCode: 147" in yml)', "test:v1_4_6:ver")
tp.write_text(tt, encoding="utf8")

print("patch v1.4.7 selesai")
