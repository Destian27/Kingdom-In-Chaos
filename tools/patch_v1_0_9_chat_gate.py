#!/usr/bin/env python3
"""v1.0.9: tombol Chat tidak lagi dialihkan ke "Ubah Akun" bila nama panggilan di memori game kosong.

UIFloatingWindow::onChat (0x3573b8) memeriksa: uid > 0 ? lalu panjang string nama panggilan (NetworkManager+32) == 0 ?
Bila kosong, game membuka UIPopupAccountModify(true) dan Chat tidak terbuka. Skrip ini mengganti SATU instruksi
`beq.n 0x35742a` di 0x3573d4 (bytes 29 D0) dengan `nop` (C0 46), sehingga Chat terbuka selama uid > 0.
Aman dijalankan ulang (idempoten). Memeriksa dulu bahwa byte di sekitarnya persis seperti hasil disassembly.
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIBS = [os.path.join(ROOT, "kingdom-in-chaos-decompiled", "lib", d, "libgame.so") for d in ("armeabi-v7a", "armeabi")]
FUNC = 0x3573B8            # awal UIFloatingWindow::onChat: push {r4,r5,r6,lr} ; sub sp,#24
FUNC_HEAD = bytes.fromhex("70b586b0")
SITE = 0x3573D4            # beq.n -> AccountModify
OLD = bytes.fromhex("29d0")
NEW = bytes.fromhex("c046")  # nop (mov r8, r8)
# instruksi sebelumnya harus: ldr r3,[r3,#0] ; cmp r3,#0  (0x3573d0..0x3573d3)
CONTEXT = bytes.fromhex("1b68002b")


def patch(path):
    if not os.path.exists(path):
        return 0
    data = bytearray(open(path, "rb").read())
    if bytes(data[FUNC:FUNC + 4]) != FUNC_HEAD:
        sys.exit("%s: awal onChat tidak cocok, patch dibatalkan" % path)
    if bytes(data[SITE - 4:SITE]) != CONTEXT:
        sys.exit("%s: konteks percabangan tidak cocok, patch dibatalkan" % path)
    current = bytes(data[SITE:SITE + 2])
    if current == NEW:
        return 0
    if current != OLD:
        sys.exit("%s: byte di 0x%x = %s (diharapkan %s)" % (path, SITE, current.hex(), OLD.hex()))
    data[SITE:SITE + 2] = NEW
    open(path, "wb").write(bytes(data))
    return 1


if __name__ == "__main__":
    for lib in LIBS:
        print("%s: %d patch" % (os.path.relpath(lib, ROOT), patch(lib)))
    print("selesai")
