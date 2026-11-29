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
        backend.reportClientError("crash", summarize(report), report, "force_close", versionName(app));
        CrashReporter.deleteReport(app);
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
