import pathlib
ROOT = pathlib.Path(__file__).resolve().parents[1]
SRC = ROOT / "dtp/src/com/destian/dtp"
def read(p): return pathlib.Path(p).read_text(encoding="utf-8")

def test_email_otp_removed_from_apk():
    assert not (SRC / "EmailOtpDialog.java").exists()
    for f in ("LocalAuthServer", "PlayerBackend", "GameOnlineOverlay"):
        s = read(SRC / f"{f}.java")
        assert "EmailOtp" not in s and "showEmailLogin" not in s and "isEmailAccount" not in s

def test_signup_uses_password_backend():
    s = read(SRC / "LocalAuthServer.java")
    assert "callBackend(false, user, pass)" in s and "callBackend(true, user, pass)" in s

def test_server_register_enabled():
    ts = read(ROOT / "kingdom-in-chaos-dtp-player-function-v1_3_3.ts")
    assert 'action === "register" || action === "login"' in ts
    assert 'if (action === "otp_request")' not in ts
    assert read(ROOT / "supabase/functions/google-player/index.ts") == ts
