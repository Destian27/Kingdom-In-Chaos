# -*- coding: utf-8 -*-
"""v1.3.6: uji statis terhadap libgame.so asli (bukan tebakan nama) + isi patch Perlengkapan."""
import re
import struct
import subprocess
from pathlib import Path

R = Path(__file__).resolve().parents[1]
N = (R / "dtp/native/game_runtime_bridge.cpp").read_text(encoding="utf8")
LIB = R / "kingdom-in-chaos-decompiled/lib/armeabi-v7a/libgame.so"


def _dynsyms():
    out = subprocess.check_output(["readelf", "-Ws", "--dyn-syms", str(LIB)]).decode()
    table = {}
    for line in out.splitlines():
        p = line.split()
        if len(p) >= 8 and p[-1].startswith("_Z") and p[6] != "UND":
            table[p[-1]] = int(p[1], 16)
    return table


def _halfwords(addr, n=4):
    data = LIB.read_bytes()          # segmen LOAD pertama berpetakan 1:1 (offset = vaddr)
    a = addr & ~1
    return struct.unpack("<" + "H" * n, data[a:a + 2 * n])


def test_semua_simbol_dlsym_ada_di_libgame():
    """Penyebab bug v1.1.2-v1.3.5: 17getIntFromGearInfo (salah hitung huruf) -> dlsym NULL."""
    have = _dynsyms()
    wanted = set(re.findall(r'"(_Z[A-Za-z0-9_]+)"', N))
    missing = sorted(w for w in wanted if w not in have)
    assert not missing, missing


def test_simbol_getIntFromGearInfo_18_huruf():
    assert "17getIntFromGearInfo" not in N
    assert "_ZN15UserDataManager18getIntFromGearInfoERK8GearInfo" in N


def test_kepala_fungsi_yang_di_hook_sama_dengan_bedah():
    have = _dynsyms()
    bag = have["_ZN15UserDataManager18getGearInfoFromBagERSt6vectorI8GearInfoSaIS1_EE"]
    srt = have["_Z13SortGearInfosRSt6vectorI8GearInfoSaIS0_EE"]
    assert (bag & ~1) % 4 == 0 and (srt & ~1) % 4 == 0           # syarat ldr.w pc,[pc,#0]
    assert _halfwords(bag) == (0xB5F0, 0x465F, 0x4656, 0x464D)
    assert _halfwords(srt) == (0xB570, 0x6806, 0x6845, 0x42AE)
    assert "0xb5f0, 0x465f, 0x4656, 0x464d" in N and "0xb570, 0x6806, 0x6845, 0x42ae" in N


def test_compare_gear_by_part_membaca_data_plus_4():
    """CompareGearByPart: ldr r4,[r3,#4] dengan r3 = map[index] -> NULL memberi fault addr 0x4 (laporan crash)."""
    have = _dynsyms()
    hw = _halfwords(have["_Z17CompareGearByPartRK8GearInfoS1_"], 36)
    assert 0x685C in hw        # ldr r4,[r3,#4]


def test_perisai_dan_pembersih():
    for token in ("filterGearVector", "dtpGetGearInfoFromBagHook", "dtpSortGearInfosHook", "controlProbeOk",
                  "PURGE_ABORTED", "rawBagGetter", "probe_control_pending", "kGearInfoBytes = 24"):
        assert token in N, token


def test_java_jeda_percobaan_ulang_dan_versi():
    sync = (R / "dtp/src/com/destian/dtp/NativeGameRuntimeSync.java").read_text(encoding="utf8")
    assert "gearRetryNotBeforeMs" in sync and "GEAR_RETRY_COOLDOWN_MS" in sync and "PURGE_ABORTED" in sync
    yml = (R / "kingdom-in-chaos-decompiled/apktool.yml").read_text(encoding="utf8")
    assert "versionName: 1.3.6" in yml and "versionCode: 136" in yml
