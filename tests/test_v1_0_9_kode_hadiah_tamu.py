"""v1.0.9 - Kode Hadiah tanpa login (tamu) + klaim tercatat ke akun + Kristal/Koin benar-benar masuk ke game."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
read = lambda rel: (ROOT / rel).read_text(encoding="utf-8")
SRC = "dtp/src/com/destian/dtp/"


def balanced(text):
    # abaikan kurung di dalam string/komentar secara kasar: cukup cek keseimbangan total
    text = re.sub(r'"(?:\\.|[^"\\])*"', '""', text)
    text = re.sub(r"//.*", "", text)
    return all(text.count(a) == text.count(b) for a, b in ("{}", "()", "[]"))


def test_java_files_balanced():
    for name in ("GameOnlineOverlay.java", "PlayerBackend.java"):
        assert balanced(read(SRC + name)), name


def test_promo_code_works_without_login():
    ov = read(SRC + "GameOnlineOverlay.java")
    assert "Masuk dulu untuk memakai Kode Hadiah" not in ov
    assert "redeemGiftCodeAsGuest(code)" in ov and "backend.redeemGiftCode(code)" in ov
    be = read(SRC + "PlayerBackend.java")
    assert '"redeem_code_guest"' in be and "getDeviceId()" in be
    assert 'body.put("device_id", getDeviceId())' in be  # login/daftar memindahkan klaim tamu ke akun
    # device id tidak ikut terhapus saat Keluar dari Akun
    assert "kic_device_v1" in be and "KEY_DEVICE_ID" not in be.split("public void clearAccount()")[1].split("}")[0]


def test_server_guest_redeem_and_attach():
    ts = read("kingdom-in-chaos-dtp-player-function-v1_0_9.ts")
    assert 'action === "redeem_code_guest"' in ts
    # aksi tamu harus diproses SEBELUM verifySession
    assert ts.index('action === "redeem_code_guest"') < ts.index("await verifySession(request)")
    assert "game_attach_guest_claims" in ts and "attachGuestClaims(String(done.player.player_uuid), body)" in ts
    assert "stampClaimDevice" in ts
    assert read("supabase/functions/google-player/index.ts") == read("kingdom-in-chaos-dtp-player-function-v1_1_0.ts")


def test_sql_guest_claims():
    for name in ("kingdom-in-chaos-dtp-SQL-v1_0_9-kode-hadiah-tamu.sql", "kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_0_9.sql"):
        sql = read(name)
        assert "alter column player_uuid drop not null" in sql
        assert "game_guest_redeem_reward_code" in sql and "game_attach_guest_claims" in sql
        assert "game_reward_claims_guest_device_uq" in sql
        assert "grant execute on function public.game_guest_redeem_reward_code(text, text) to service_role" in sql
        assert sql.count("begin;") >= 1
    assert read("kingdom-in-chaos-dtp-SQL-v1_0_9-kode-hadiah-tamu.sql").rstrip().endswith("commit;")
    merged = read("kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_0_9.sql")
    assert "game_google_player_credentials" in merged and "BAGIAN 2" in merged
    # v1.0.9 gabungan penuh: login password + kode tamu + laporan cek, satu file
    assert "BAGIAN 4" in merged and "BAGIAN 5" in merged and "BAGIAN 6" in merged
    assert "add column if not exists failed_attempts" in merged and "locked_until timestamptz" in merged
    assert "notify pgrst, 'reload schema'" in merged
    assert merged.count("begin;") == merged.count("commit;")


def test_admin_sees_who_claimed():
    ts = read("kingdom-in-chaos-dtp-game-admin-function-v1_0_9.ts")
    assert 'action === "list_reward_code_claims"' in ts and "listRewardCodeClaims" in ts
    html = read("kingdom-in-chaos-dtp-admin-v1_0_9.html")
    assert "rewardClaimRows" in html and 'gameAdminRequest("list_reward_code_claims")' in html
    assert "Tamu" in html and read("admin.html") == html
    assert read("supabase/functions/game-admin/index.ts") == read("kingdom-in-chaos-dtp-game-admin-function-v1_1_0.ts")


def test_native_reads_real_wallet_and_refreshes_ui():
    cpp = read("dtp/native/game_runtime_bridge.cpp")
    # Saldo asli = getGlobalInfo(19/20/21); LevelManager::getCoin/getCrystal hanyalah perolehan dalam level.
    assert "_ZN12LevelManager7getCoinEv" not in cpp and "_ZN12LevelManager10getCrystalEv" not in cpp
    assert "w->getInfo(udm, kGlobalCrystals)" in cpp
    # setelah mengubah saldo, UI diberi tahu seperti game asli ("DHOnBank")
    assert 'post(center, "DHOnBank")' in cpp
    assert cpp.count("notifyWalletChanged(game);") >= 2
    assert "kSourcePromo = 19" in cpp
    # hook kode hadiah tetap terpasang
    assert "_ZN11UIMallLayer16onInputPromoCodeEPKc" in cpp


def test_libgame_has_expected_symbols_and_notification():
    data = (ROOT / "kingdom-in-chaos-decompiled/lib/armeabi-v7a/libgame.so").read_bytes()
    for sym in (b"_ZN15UserDataManager13getGlobalInfoE12UserDataType",
                b"_ZN7cocos2d20CCNotificationCenter24sharedNotificationCenterEv",
                b"_ZN7cocos2d20CCNotificationCenter16postNotificationEPKc",
                b"_ZN11UIMallLayer16onInputPromoCodeEPKc"):
        assert sym in data, sym
    assert b"DHOnBank\x00" in data


def test_version_bumped():
    assert "versionCode: 110" in read("kingdom-in-chaos-decompiled/apktool.yml")
    assert "KingdomInChaosDTP-v1.1.0.apk" in read("build_dtp.py")


def test_player_ts_ping_and_sql_match():
    import re
    ts = read("kingdom-in-chaos-dtp-player-function-v1_0_9.ts")
    merged = read("kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_0_9.sql")
    assert 'action === "ping"' in ts and "1.0.9-password" in ts
    assert ts.index('action === "ping"') < ts.index("await verifySession(request)")  # tanpa sesi
    # setiap RPC yang dipanggil TS player+admin harus ada di SQL gabungan
    admin = read("kingdom-in-chaos-dtp-game-admin-function-v1_0_9.ts")
    for name in set(re.findall(r'\.rpc\("(\w+)"', ts + admin)):
        assert "create or replace function public.%s(" % name in merged, name
    # kolom yang dipakai TS player pada credentials/claims ada di SQL
    for col in ("failed_attempts", "locked_until"):
        assert col in ts and col in merged
    for col in ("device_id", "guest", "attached_at"):
        assert col in merged
    # kedua salinan function di folder supabase identik dengan file di akar
    assert read("supabase/functions/google-player/index.ts") == read("kingdom-in-chaos-dtp-player-function-v1_1_0.ts")
    assert read("supabase/functions/game-admin/index.ts") == read("kingdom-in-chaos-dtp-game-admin-function-v1_1_0.ts")
