#!/usr/bin/env python3
"""v1.1.9: bos baru di stage 9-10.

Sebelumnya 9-10 hanya punya satu bos (centaur / Raja Elf Gelap). Sekarang setelah centaur
dikalahkan, muncul gelombang kedua: bos ALCHEMIST (data asli unit.xml: HP 450.000, serangan 20.000,
armor 5.000). Level selesai bila kedua bos kalah. Berkas level memakai format asli game:
4 byte panjang (big-endian, ukuran XML setelah dekompresi) + aliran zlib. Idempotent.
"""
from __future__ import annotations

import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LEVEL = os.path.join(ROOT, "kingdom-in-chaos-decompiled", "assets", "public", "config", "levels", "9-10.xml")

BOS_BARU = '<i d="2" k="alchemist" l="0" t="1" bt="1"/>'


def baca(path: str) -> str:
    data = open(path, "rb").read()
    xml = zlib.decompress(data[4:])
    if struct.unpack(">I", data[:4])[0] != len(xml):
        raise RuntimeError("Header panjang tidak cocok: " + path)
    return xml.decode("utf-8")


def tulis(path: str, xml: str) -> None:
    raw = xml.encode("utf-8")
    open(path, "wb").write(struct.pack(">I", len(raw)) + zlib.compress(raw))


def main() -> None:
    xml = baca(LEVEL)
    if 'k="alchemist"' in xml:
        print("9-10: bos alchemist sudah ada, dilewati")
        return
    lama = '<wave nextCount="0">\n      <i d="0" k="centaur" l="0" t="1" bt="1"/>\n    </wave>'
    if lama not in xml:
        raise RuntimeError("Susunan 9-10.xml tidak dikenali; tidak diubah")
    baru = lama + '\n    <wave nextCount="0">\n      ' + BOS_BARU + '\n    </wave>'
    xml = xml.replace(lama, baru, 1)
    tulis(LEVEL, xml)
    assert baca(LEVEL) == xml
    print("9-10: gelombang bos alchemist ditambahkan")


if __name__ == "__main__":
    main()
