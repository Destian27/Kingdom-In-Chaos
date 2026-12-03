# -*- coding: utf-8 -*-
"""v1.4.7: semua alasan tertunda dilaporkan, surat macet tidak memblokir surat lain, proses dimatikan di latar belakang bukan Game Crash."""
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

R = Path(__file__).resolve().parents[1]
SYNC = (R / "dtp/src/com/destian/dtp/NativeGameRuntimeSync.java").read_text(encoding="utf8")
UPLOADER = (R / "dtp/src/com/destian/dtp/CrashUploader.java").read_text(encoding="utf8")
DTPAPP = (R / "dtp/src/com/destian/dtp/DtpApp.java").read_text(encoding="utf8")
CPP = (R / "dtp/native/game_runtime_bridge.cpp").read_text(encoding="utf8")
ADMIN = (R / "admin.html").read_text(encoding="utf8")


def test_jeda_laporan_tertunda_pendek():
    assert "REPORT_MIN_GAP_MS = 3000L" in SYNC
    assert "now - last < 15000L" not in SYNC


def test_surat_macet_tidak_memblokir_surat_lain():
    seg = SYNC[SYNC.index('Log.w(TAG, "Mail reward native sync deferred: "'):]
    seg = seg[:seg.index("} catch (Exception error)")]
    assert "continue;" in seg
    # perintah berurutan (hapus tas / ubah level) tetap menahan surat di belakangnya
    assert 'record.optBoolean("clear_gear", false)' in seg and 'record.optInt("set_level", 0) > 0' in seg
    assert seg.count("break;") == 2


def test_alasan_tertunda_dilaporkan_dan_tidak_flapping():
    assert "static void reportPausedPending(Context context)" in SYNC
    assert "GAME_PAUSED|" in SYNC
    # MAIL_REWARDS_PENDING generik tidak boleh dilaporkan (menimpa kode rinci)
    seg = SYNC[SYNC.index("private static void retryPending"):]
    seg = seg[:seg.index("static void apply(")]
    assert 'reason.startsWith("GL_SURFACE_NOT_READY")' in seg and "MAIL_REWARDS_PENDING" not in seg.split("hanya alasan")[1].split("try {")[0].replace("MAIL_REWARDS_PENDING sengaja", "")
    # 'cooldown' tidak dilaporkan
    assert '!result.startsWith("GEAR_DEFERRED")' in SYNC


def test_pause_memicu_laporan():
    assert "NativeGameRuntimeSync.reportPausedPending(this)" in DTPAPP


def test_cooldown_pendek_untuk_probe_pending():
    assert "PROBE_PENDING_COOLDOWN_MS = 1500L" in SYNC
    assert 'startsWith("GAME_STATE_NOT_READY|probe_control_pending")' in SYNC


def test_cpp_probe_pending_memuat_percobaan():
    assert "probePendingResult" in CPP
    assert CPP.count('"GAME_STATE_NOT_READY|probe_control_pending"') == 0   # hanya lewat pembantu
    assert "probe_control_pending;try=%d/6" in CPP


def test_admin_label():
    assert "Menunggu game dibuka lagi" in ADMIN and "memanaskan uji keamanan" in ADMIN
    assert (R / "kingdom-in-chaos-dtp-admin-v1_4_7.html").read_text(encoding="utf8") == ADMIN


def _java_harness(report_text):
    """Menjalankan isBackgroundKill PRODUKSI (disalin apa adanya dari CrashUploader.java) lewat java source-launcher."""
    start = UPLOADER.index("    static boolean isBackgroundKill(String report) {")
    end = UPLOADER.index("    /** Satu baris ringkasan")
    method = UPLOADER[start:end]
    src = "public class H {\n" + method + '\n  public static void main(String[] a) throws Exception {\n' \
          '    String r = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(a[0])), "UTF-8");\n' \
          '    System.out.println(isBackgroundKill(r));\n  }\n}\n'
    d = Path(tempfile.mkdtemp())
    (d / "H.java").write_text(src, encoding="utf8")
    (d / "r.txt").write_text(report_text, encoding="utf8")
    out = subprocess.check_output(["java", str(d / "H.java"), str(d / "r.txt")]).decode().strip()
    shutil.rmtree(d)
    return out == "true"


BASE = ("Waktu laporan: 2026-12-03 08:20:54.970\nAplikasi: 1.4.6 (versionCode=146)\n\n== JEJAK SESI SEBELUMNYA ==\n"
        "2026-12-01 21:15:14.096 game resumed; activity=com.droidhang.ph.GameActivity; pid=15310\n"
        "2026-12-01 21:15:24.001 {last}\n\n== JAVA CRASH ==\n(tidak ada uncaught exception Java yang tersimpan)\n"
        "\n== RIWAYAT ALASAN PROSES ANDROID ==\nApplicationExitInfo memerlukan Android 11 (API 30) atau lebih baru.\n"
        "\n== LOG SISTEM YANG RELEVAN (LOGCAT) ==\n12-03 08:20:54.568 E ngdominchaosdt: Not starting debugger since process cannot load the jdwp agent.\n")


def test_proses_dimatikan_saat_pause_bukan_crash():
    assert _java_harness(BASE.format(last="game paused; changingConfigurations=false")) is True


def test_jejak_terakhir_resumed_tetap_crash():
    assert _java_harness(BASE.format(last="game resumed; activity=com.droidhang.ph.GameActivity; pid=1")) is False


def test_java_exception_tetap_crash():
    rep = BASE.format(last="game paused; changingConfigurations=false").replace(
        "== JAVA CRASH ==\n(tidak ada uncaught exception Java yang tersimpan)",
        "== JAVA CRASH: EXCEPTION DAN STACK TRACE ==\njava.lang.NullPointerException")
    assert _java_harness(rep) is False


def test_native_crash_atau_anr_tetap_crash():
    base = BASE.format(last="game paused; changingConfigurations=false")
    assert _java_harness(base + "alasan=CRASH_NATIVE(5)\n") is False
    assert _java_harness(base + "alasan=ANR(6)\n") is False
    assert _java_harness(base + "Fatal signal 11 (SIGSEGV)\n") is False


def test_tanpa_jejak_dianggap_crash():
    assert _java_harness("== JAVA CRASH ==\n(x)\n") is False
