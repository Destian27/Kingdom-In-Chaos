#!/usr/bin/env python3
"""v1.1.6: tombol "Sinkronkan" (Ubah Akun) -> server lokal 127.0.0.1:7391 (/sync...) yang login/menyambung ulang akun DTP.

1) Dua URL unggah-save bawaan (upload_check_v16.php / upload_record_v16.php, server lama sudah mati) dialihkan ke loopback.
   Panjang string SAMA persis (sisa format sprintf tidak disentuh); argumen host tetap dikonsumsi lewat %.0s.
2) UIPopupAccountModify::onSynchronizationCallback (0x317ab4): `cmp r1,#1 ; beq.n sukses` (01 29 16 D0) diganti
   `b.n sukses` (01 29 16 E0). Jenis balasan selain 0 kini menampilkan toast sukses, bukan "Kesalahan jaringan".
Aman dijalankan ulang (idempoten).
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIBS = [os.path.join(ROOT, "kingdom-in-chaos-decompiled", "lib", d, "libgame.so") for d in ("armeabi-v7a", "armeabi")]
BASE = b"http://127.0.0.1:7391/%.0s"


def pad(old, prefix):
    new = BASE + prefix
    assert len(new) <= len(old), (old, new)
    if new.endswith(b"?"):
        new = new[:-1] + b"x" * (len(old) - len(new)) + b"?"
    else:
        new = new + b"x" * (len(old) - len(new))
    return new


PATCHES = [
    (b"http://%s/ph/boss/upload/upload_check_v16.php?", pad(b"http://%s/ph/boss/upload/upload_check_v16.php?", b"sync/c?")),
    (b"http://%s/ph/boss/upload/upload_record_v16.php", pad(b"http://%s/ph/boss/upload/upload_record_v16.php", b"sync/r")),
]
FUNC, FUNC_HEAD = 0x317AB4, bytes.fromhex("70b5041c")
SITE = 0x317AC2
CTX = bytes.fromhex("0129")   # cmp r1,#1 (0x317AC0)
OLD = bytes.fromhex("16d0")   # beq.n sukses
NEW = bytes.fromhex("16e0")   # b.n sukses


def patch(path):
    if not os.path.exists(path):
        return 0
    data = bytearray(open(path, "rb").read())
    changed = 0
    for old, new in PATCHES:
        assert len(old) == len(new)
        hits, done = data.count(old), data.count(new)
        if hits == 0 and done == 1:
            continue
        if hits != 1:
            sys.exit("%s: %r ditemukan %d kali (harus 1)" % (path, old, hits))
        pos = data.find(old)
        assert pos > 0 and data[pos - 1] == 0, "awal string tidak berdiri sendiri"
        data[pos:pos + len(old)] = new
        changed += 1
    if bytes(data[SITE - 2:SITE]) != CTX or bytes(data[FUNC:FUNC + 4]) != FUNC_HEAD:
        sys.exit("%s: konteks onSynchronizationCallback tidak cocok, patch dibatalkan" % path)
    cur = bytes(data[SITE:SITE + 2])
    if cur == OLD:
        data[SITE:SITE + 2] = NEW
        changed += 1
    elif cur != NEW:
        sys.exit("%s: byte di 0x%x = %s (diharapkan %s)" % (path, SITE, cur.hex(), OLD.hex()))
    if changed:
        open(path, "wb").write(bytes(data))
    return changed


if __name__ == "__main__":
    for lib in LIBS:
        print("%s: %d patch" % (os.path.relpath(lib, ROOT), patch(lib)))
    print("selesai")
