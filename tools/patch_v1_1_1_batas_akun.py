#!/usr/bin/env python3
"""v1.1.1: batas Nama Pengguna 25 karakter dan Kata Sandi 30 karakter di libgame.so (armeabi-v7a + armeabi).

Tiap patch hanya mengganti 2 byte instruksi Thumb (konstanta langsung) dan memeriksa byte lama dulu.
  IsAccount   0x3021be  cmp r3,#15 -> #24   (panjang 1..25)
  IsPassword  0x30220a  cmp r3,#12 -> #26   (panjang 4..30)
  Login       0x30a6fa  setMaxLength(16) -> 25   (kolom nama)
  Login       0x30a754  setMaxLength(16) -> 30   (kolom sandi)
  Daftar      0x30c030, 0x30c084  setMaxLength(10) -> 30  (sandi + verifikasi sandi)
  Ubah sandi  0x30f0a6, 0x30f10c  setMaxLength(10) -> 30
Aman dijalankan ulang (idempoten).
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIBS = [os.path.join(ROOT, "kingdom-in-chaos-decompiled", "lib", abi, "libgame.so")
        for abi in ("armeabi-v7a", "armeabi")]
PATCHES = [
    (0x3021be, "0f2b", "182b"),
    (0x30220a, "0c2b", "1a2b"),
    (0x30a6fa, "1021", "1921"),
    (0x30a754, "1021", "1e21"),
    (0x30c030, "0a21", "1e21"),
    (0x30c084, "0a21", "1e21"),
    (0x30f0a6, "0a21", "1e21"),
    (0x30f10c, "0a21", "1e21"),
]


def patch(path):
    if not os.path.exists(path):
        return 0
    data = bytearray(open(path, "rb").read())
    changed = 0
    for off, old, new in PATCHES:
        cur = data[off:off + 2].hex()
        if cur == new:
            continue
        if cur != old:
            sys.exit("%s: byte di 0x%x = %s, diharapkan %s" % (path, off, cur, old))
        data[off:off + 2] = bytes.fromhex(new)
        changed += 1
    if changed:
        open(path, "wb").write(bytes(data))
    return changed


if __name__ == "__main__":
    for lib in LIBS:
        print("%s: %d patch" % (os.path.relpath(lib, ROOT), patch(lib)))
    print("selesai")
