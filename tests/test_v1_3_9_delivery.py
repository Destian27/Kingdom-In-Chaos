# -*- coding: utf-8 -*-
"""v1.3.9: laporan status pengiriman item surat (APK -> server -> admin) + toast terlihat + baca-balik panel Pesan."""
from pathlib import Path

R = Path(__file__).resolve().parents[1]
rd = lambda p: (R / p).read_text(encoding="utf8")
S = rd("dtp/src/com/destian/dtp/NativeGameRuntimeSync.java")
B = rd("dtp/src/com/destian/dtp/PlayerBackend.java")
N = rd("dtp/native/game_runtime_bridge.cpp")
P = rd("kingdom-in-chaos-dtp-player-function-v1_3_9.ts")
A = rd("kingdom-in-chaos-dtp-game-admin-function-v1_3_9.ts")
H = rd("admin.html")


def test_apk_melapor_status():
    assert 'requestSavedAccount("report_mail_delivery"' in B
    for status in ('"delivered"', '"item_rejected"', '"deferred"'):
        assert status in S
    assert "REPORT_MIN_GAP_MS = 3000L" in S  # jeda laporan per surat (v1.4.7: 15 dtk -> 3 dtk)


def test_semua_alasan_tertunda_terlihat():
    assert 'toastOnce(activity, String.valueOf(gr)' in S
    assert 'gr.startsWith("GAME_SYMBOL_MISSING")' not in S  # filter 3-kode lama sudah dibuang


def test_native_baca_balik():
    assert "_ZN14NoticesManager14isNoticesEmptyEv" in N and "empty_after=%d" in N


def test_server_pemain_aksi_baru():
    assert 'action === "report_mail_delivery"' in P and 'action: "mail_delivery"' in P
    assert '["delivered", "item_rejected", "deferred"]' in P
    assert "game_google_player_mail" in P.split("async function reportMailDelivery")[1].split("\n}\n")[0]


def test_server_admin_menyertakan_delivery():
    assert 'eq("action", "mail_delivery")' in A and "m.delivery" in A


def test_admin_html_menampilkan_status():
    assert "mailDeliveryHtml(m)" in H and "Masuk Pesan game" in H
    assert "mail_delivery:" in H


def test_salinan_deploy_sinkron():
    assert rd("supabase/functions/google-player/index.ts") == P
    assert rd("supabase/functions/game-admin/index.ts") == A


def test_versi_139():
    yml = rd("kingdom-in-chaos-decompiled/apktool.yml")
    assert "versionName: 1.4.0" in yml and "versionCode: 140" in yml
