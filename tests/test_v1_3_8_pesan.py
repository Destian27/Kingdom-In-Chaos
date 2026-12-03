# -*- coding: utf-8 -*-
"""v1.3.8: item hadiah masuk panel Pesan (pemain klaim sendiri), TIDAK langsung ke tas."""
from pathlib import Path

R = Path(__file__).resolve().parents[1]
N = (R / "dtp/native/game_runtime_bridge.cpp").read_text(encoding="utf8")
S = (R / "dtp/src/com/destian/dtp/NativeGameRuntimeSync.java").read_text(encoding="utf8")


def test_java_kirim_ke_pesan_bukan_tas():
    assert "NativeGameRuntimeBridge.addGearNotice(g.optInt" in S
    # v1.4.6: addGear (tas) hanya sebagai cadangan setelah Pesan TERBUKTI menolak (NOTICE_NOT_STORED), tepat satu pemanggilan.
    assert S.count("NativeGameRuntimeBridge.addGear(") == 1
    assert S.index("NativeGameRuntimeBridge.addGearNotice(g.optInt") < S.index("NativeGameRuntimeBridge.addGear(")


def test_native_pesan_memakai_uji_crash():
    body = N.split("void addGearNoticeBody(void* arg) {")[1].split("\n}\n")[0]
    assert "gearLooksUsable" in body and "gotIndex != job->index" in body
    fn = N.split("Java_com_destian_dtp_NativeGameRuntimeBridge_addGearNoticeNative")[1]
    # v1.4.7: alasan memuat try=n/6 lewat pembantu probePendingResult.
    assert "probePendingResult" in fn and "checkProbe" in fn


def test_versi_138():
    yml = (R / "kingdom-in-chaos-decompiled/apktool.yml").read_text(encoding="utf8")
    assert "versionName: 1.3." in yml and "versionCode: 13" in yml


def test_ts_sql_v138_ada():
    assert (R / "kingdom-in-chaos-dtp-player-function-v1_3_8.ts").exists()
    assert (R / "kingdom-in-chaos-dtp-game-admin-function-v1_3_8.ts").exists()
    assert (R / "kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_3_8.sql").read_bytes() == (R / "kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_3_3.sql").read_bytes()
    assert "AUTO_CLAIM_GEAR_MAIL = true" in (R / "kingdom-in-chaos-dtp-player-function-v1_3_8.ts").read_text(encoding="utf8")
