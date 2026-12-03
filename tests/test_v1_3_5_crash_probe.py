from pathlib import Path
R = Path(__file__).resolve().parents[1]
J = R / "dtp/src/com/destian/dtp"
N = (R / "dtp/native/game_runtime_bridge.cpp").read_text(encoding="utf8")

def test_surat_chip_removed():
    s = (J / "GameOnlineOverlay.java").read_text(encoding="utf8")
    body = s[s.index("private static void addMailboxChip"):s.index("public static void refreshMailboxChip")]
    assert "root.removeView(existing)" in body
    assert 'setText("Surat")' not in body and "root.addView" not in body

def test_gear_goes_to_pesan_panel():
    s = (J / "NativeGameRuntimeSync.java").read_text(encoding="utf8")
    assert "NativeGameRuntimeBridge.addGearNotice(" in s
    # v1.4.6: Pesan tetap jalur UTAMA; addGear (tas) hanya cadangan satu-satunya, dijaga NOTICE_NOT_STORED.
    assert s.count("NativeGameRuntimeBridge.addGear(") == 1
    assert s.index("NativeGameRuntimeBridge.addGearNotice(") < s.index("NativeGameRuntimeBridge.addGear(")
    assert "NOTICE_NOT_STORED" in s[s.index("NativeGameRuntimeBridge.addGearNotice("):s.index("NativeGameRuntimeBridge.addGear(")]
    assert "purgeInvalidBag" in s

def test_native_verifies_and_purges():
    assert "BAG_VERIFY_FAILED" in N and "purgeInvalidBagGearNative" in N
    b = (J / "NativeGameRuntimeBridge.java").read_text(encoding="utf8")
    assert "purgeInvalidBagGearNative" in b

def test_crash_probe_and_periodic_purge():
    assert "gearLooksUsable" in N and "CompareGearByPartRK8GearInfoS1_" in N and "crash_probe_failed" in N
    sync = (J / "NativeGameRuntimeSync.java").read_text(encoding="utf8")
    assert "keepBagClean" in sync
    assert "keepBagClean" in (J / "DtpApp.java").read_text(encoding="utf8")
