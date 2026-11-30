# -*- coding: utf-8 -*-
"""v1.3.7: getBagCount = KAPASITAS tas (bukan jumlah item); verifikasi masuk-tas harus memakai isi tas nyata."""
import struct
import subprocess
from pathlib import Path

R = Path(__file__).resolve().parents[1]
N = (R / "dtp/native/game_runtime_bridge.cpp").read_text(encoding="utf8")
LIB = R / "kingdom-in-chaos-decompiled/lib/armeabi-v7a/libgame.so"


def _sym(name):
    out = subprocess.check_output(["readelf", "-Ws", "--dyn-syms", str(LIB)]).decode()
    for line in out.splitlines():
        p = line.split()
        if len(p) >= 8 and p[-1] == name:
            return int(p[1], 16) & ~1
    raise AssertionError(name)


def _hw(addr, n):
    data = LIB.read_bytes()
    return struct.unpack("<" + "H" * n, data[addr:addr + 2 * n])


def test_getBagCount_hanya_menghitung_kapasitas():
    """Bongkaran: hasil = 20*(a+b+1)+5*c dari tiga nilai UserData 0x20/0x21/0x22 (movs r1,#0x20/#0x21/#0x22), tanpa membaca slot."""
    hw = _hw(_sym("_ZN15UserDataManager11getBagCountEv"), 0x26)
    assert 0x2120 in hw and 0x2121 in hw and 0x2122 in hw        # tiga ID data
    assert 0x3714 in hw                                          # adds r7,#20  (halaman dasar 20 slot)
    assert 0x00B6 in hw and 0x0080 in hw                         # lsls #2 (x4) membentuk x20 bersama x5


def test_addGearInfoToBag_mengembalikan_1_hanya_bila_menulis_slot():
    addr = _sym("_ZN15UserDataManager16addGearInfoToBagERK8GearInfo")
    hw = _hw(addr, 0x98)
    i1 = hw.index(0x2001)                 # movs r0,#1  (sukses)
    i0 = hw.index(0x2000)                 # movs r0,#0  (tidak ada slot kosong)
    assert i1 < i0 and hw[i1 + 1] == 0xE000   # sukses lompat melewati jalur gagal


def test_getGearInfoFromBag_memindai_80_slot_dan_membuat_item_24_byte():
    hw = _hw(_sym("_ZN15UserDataManager18getGearInfoFromBagERSt6vectorI8GearInfoSaIS1_EE"), 0x7e)
    assert 0x2C50 in hw                   # cmp r4,#80
    assert 0x3318 in hw                   # adds r3,#24  (end += 0x18)


def test_verifikasi_tidak_lagi_memakai_getBagCount():
    body = N.split("void addToBagBody(void* arg) {")[1].split("\n}\n")[0]
    assert "bagCount" not in body and "verifyFailed" not in body
    assert "struct BagScanJob" in N and "bagScanBody" in N
    add = N.split("Java_com_destian_dtp_NativeGameRuntimeBridge_addGearNative")[1].split("v1.3.4: bersihkan item KOSONG")[0]
    assert "scanBefore" in add and "scanAfter" in add
    assert "job.before" not in add and "job.after" not in add
    assert "items=unverified" in add and "BAG_VERIFY_FAILED|items=" in add


def test_versi_137():
    yml = (R / "kingdom-in-chaos-decompiled/apktool.yml").read_text(encoding="utf8")
    assert "versionName: 1.3.7" in yml and "versionCode: 137" in yml
