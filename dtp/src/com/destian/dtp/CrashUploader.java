package com.destian.dtp;

import android.content.Context;
import android.content.pm.PackageInfo;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * v1.1.4: kirim laporan crash ("game keluar sendiri") ke server agar admin bisa membacanya di panel Error & Log.
 * Hanya jalan bila pemain sudah masuk akun (server menolak laporan tanpa sesi). Bila gagal (tanpa internet dsb.)
 * laporan tetap tersimpan di perangkat dan dicoba lagi pada pembukaan aplikasi / login berikutnya.
 * Setelah terkirim, file laporan lokal dihapus. Tidak pernah melempar exception ke pemanggil.
 */
final class CrashUploader {
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private CrashUploader() { }

    static void uploadPendingAsync(final Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        if (!RUNNING.compareAndSet(false, true)) return;
        Thread worker = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    uploadPending(app);
                } catch (Throwable ignored) {
                    // Laporan tetap di perangkat; dicoba lagi nanti.
                } finally {
                    RUNNING.set(false);
                }
            }
        }, "kic-crash-upload");
        worker.setDaemon(true);
        worker.start();
    }

    private static void uploadPending(Context app) throws Exception {
        PlayerBackend backend = new PlayerBackend(app);
        if (!backend.hasAccount()) return;
        String report = CrashReporter.peekReport(app);
        if (report == null) return;
        // v1.4.7: penanda sesi bertahan saat game hanya di-pause, jadi proses yang dimatikan Android/MIUI di latar belakang (atau digeser
        // dari Recent) dulu dicatat sebagai "Game Crash/force_close". Bila tidak ada exception Java, jejak terakhir = "game paused", dan
        // Android tidak menyebut CRASH/ANR, laporan dikirim sebagai catatan biasa (kategori error, aksi background_kill).
        if (isBackgroundKill(report)) {
            backend.reportClientError("error", "Proses game dihentikan saat di latar belakang (bukan crash: tidak ada exception, jejak terakhir game paused)",
                    report, "background_kill", versionName(app));
        } else {
            backend.reportClientError("crash", summarize(report), report, "force_close", versionName(app));
        }
        CrashReporter.deleteReport(app);
    }

    /** v1.4.7: true bila laporan tampak seperti proses yang dimatikan saat game di-pause (bukan crash). Ragu = false (tetap dianggap crash). */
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
            int to = report.indexOf("\n== ", from);
            String trace = to < 0 ? report.substring(from) : report.substring(from, to);
            String last = "";
            for (String line : trace.split("\n")) {
                if (line.trim().length() > 0) last = line.trim();
            }
            return last.contains("game paused");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Satu baris ringkasan: nama exception Java bila ada, bila tidak "Game keluar sendiri". */
    private static String summarize(String report) {
        try {
            int at = report.indexOf("JAVA UNCAUGHT EXCEPTION");
            if (at >= 0) {
                String[] lines = report.substring(at).split("\n");
                for (int i = 1; i < lines.length && i < 12; i++) {
                    String line = lines[i].trim();
                    if (line.contains("Exception") || line.contains("Error")) {
                        return line.length() > 300 ? line.substring(0, 300) : line;
                    }
                }
                return "Game keluar sendiri (Java exception)";
            }
        } catch (Throwable ignored) { }
        return "Game keluar sendiri (tanpa Java exception; lihat detail alasan proses Android)";
    }

    private static String versionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return String.valueOf(info.versionName);
        } catch (Throwable ignored) {
            return "";
        }
    }
}
