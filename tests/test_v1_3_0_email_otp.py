"""v1.3.0 - Daftar & Masuk dengan Email + OTP: sambungan Java <-> TS <-> SQL (pemeriksaan teks/struktur)."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
read = lambda rel: (ROOT / rel).read_text(encoding="utf-8")
SRC = "dtp/src/com/destian/dtp/"
TS = "kingdom-in-chaos-dtp-player-function-v1_3_0.ts"
ADMIN_TS = "kingdom-in-chaos-dtp-game-admin-function-v1_3_0.ts"
SQL = "kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_3_0.sql"
PATCH = "kingdom-in-chaos-dtp-SQL-PATCH-v1_3_0-email-otp.sql"


def test_version_files():
    assert read("VERSION-v1.3.0.txt").strip() == "1.3.0"
    assert "versionName: 1.3.0" in read("kingdom-in-chaos-decompiled/apktool.yml")
    assert "KingdomInChaosDTP-v1.3.0.apk" in read("build_dtp.py")


def test_actions_called_by_java_exist_in_ts():
    backend = read(SRC + "PlayerBackend.java")
    ts = read(TS)
    for action in ("otp_request", "email_verify", "set_nickname", "login"):
        assert f'"{action}"' in backend, action
        assert f'action === "{action}"' in ts or f'"{action}"' in ts, action
    assert 'action === "register"' in ts and "status: 410" in ts  # daftar dengan kata sandi dimatikan


def test_ts_rpc_names_and_params_match_sql():
    ts, sql = read(TS), read(SQL)
    calls = {
        "game_email_otp_issue": ("p_email", "p_code_hash", "p_ttl_seconds"),
        "game_email_otp_verify": ("p_email", "p_code_hash"),
        "game_email_otp_revoke": ("p_email",),
    }
    for fn, params in calls.items():
        assert f'rpc("{fn}"' in ts, fn
        m = re.search(r"create or replace function public\." + fn + r"\(([^)]*)\)", sql)
        assert m, fn
        for p in params:
            assert p in m.group(1), (fn, p)
            assert re.search(fn + r'".*?\b' + p + r"\b", ts, re.S), (fn, p)
        assert f"grant execute on function public.{fn}" in sql and "to service_role" in sql


def test_ts_tables_exist_in_sql_and_are_locked_down():
    ts, sql = read(TS), read(SQL)
    for table in ("game_email_otp", "game_player_device_secrets"):
        assert f'"{table}"' in ts
        assert f"create table if not exists public.{table}" in sql
        assert f"alter table public.{table} enable row level security" in sql
    assert "revoke all on public.game_email_otp, public.game_player_device_secrets from public, anon, authenticated" in sql
    assert "references public.game_google_players(player_uuid) on delete cascade" in sql


def test_sql_patch_is_exact_tail_of_combined_sql():
    sql, patch = read(SQL), read(PATCH)
    body = patch.split("\n", 2)[2]
    assert body.strip() in sql
    assert "game_email_otp_verify" in patch and "BAGIAN 1" not in patch


def test_responses_have_fields_java_reads():
    ts = read(TS)
    assert "sent: true, is_new: !player, cooldown_seconds: 60, expires_in" in ts
    assert "token: await issueSessionToken" in ts and "device_secret: deviceSecret" in ts and "profile: player" in ts
    dialog = read(SRC + "EmailOtpDialog.java")
    for field in ("is_new", "cooldown_seconds"):
        assert f'"{field}"' in dialog
    assert 'Tunggu 60 detik' in dialog and "Tunggu 60 detik" in ts  # cooldown yang sama di server dan dialog


def test_ts_otp_rules():
    ts = read(TS)
    assert "const OTP_TTL_SECONDS = 600" in ts
    assert "/^\\d{6}$/" in ts
    assert 'verdict === "locked"' in ts and 'verdict === "expired"' in ts
    assert "otp_request" in ts and "game_email_otp_revoke" in ts  # gagal kirim email -> OTP dibatalkan
    assert "1.3.0-email-otp" in ts and "pengirim email OTP" in ts


def test_device_secret_auto_login_is_consistent():
    backend = read(SRC + "PlayerBackend.java")
    assert "CredentialVault.save(context, email.trim().toLowerCase(java.util.Locale.ROOT), secret)" in backend
    ts = read(TS)
    assert 'body.nickname.includes("@")) return await loginWithDeviceSecret(body)' in ts
    assert "[0-9a-f]{64}" in ts and "toHex(crypto.getRandomValues(new Uint8Array(32)))" in ts  # 32 byte -> 64 hex


def test_local_auth_server_opens_email_dialog_and_accepts_verified():
    srv = read(SRC + "LocalAuthServer.java")
    assert "acceptVerifiedEmail()" in srv and "restoreEmailSession(user)" in srv
    assert "GameOnlineOverlay.showEmailLogin(" in srv and "static void onEmailVerified(" in srv
    assert "LocalAuthServer.onEmailVerified(res)" in read(SRC + "EmailOtpDialog.java")
    assert (ROOT / SRC / "EmailOtpDialog.java").exists()
    overlay = read(SRC + "GameOnlineOverlay.java")
    assert "public static void showEmailLogin(String intro)" in overlay and "EmailOtpDialog.show(" in overlay


def test_deploy_copies_match_v1_3_0():
    assert read("supabase/functions/google-player/index.ts") == read(TS)
    assert read("supabase/functions/game-admin/index.ts") == read(ADMIN_TS)


def test_java_build_picks_up_all_sources():
    assert 'os.path.join(JAVA_SRC, "**", "*.java")' in read("build_dtp.py")
