"""v1.0.9 - gerbang Chat (nama panggilan kosong) ditambal + modify tahan tanpa nama pengguna."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
LIBS = [ROOT / "kingdom-in-chaos-decompiled/lib" / d / "libgame.so" for d in ("armeabi-v7a", "armeabi")]


def test_chat_gate_patched():
    for lib in LIBS:
        d = lib.read_bytes()
        assert d[0x3573B8:0x3573BC].hex() == "70b586b0"
        assert d[0x3573D0:0x3573D6].hex() == "1b68002bc046", lib


def test_modify_uses_saved_session():
    s = (ROOT / "dtp/src/com/destian/dtp/LocalAuthServer.java").read_text(encoding="utf-8")
    assert "user.isEmpty() || user.equalsIgnoreCase(saved)" in s and "needVerify" in s


def test_build_runs_chat_patch():
    assert "patch_chat_gate()" in (ROOT / "build_dtp.py").read_text(encoding="utf-8")
