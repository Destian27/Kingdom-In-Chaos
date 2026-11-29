#!/usr/bin/env python3
"""v1.1.9: Centaur (Raja Elf Gelap) menjadi pilihan ketiga Bos Dunia (selain alchemist dan beholder).

- Level Bos Dunia: levels/worldBoss-centaur.xml (susunan sama seperti worldBoss-alchemist.xml, unit "centaur").
- Teks judul/deskripsi: kunci world_boss_title_centaur / world_boss_desc_centaur di semua berkas string.
- Gambar peta: world_boss_centaur.png (salinan world_boss_alchemist.png sebagai pengganti sementara).
Format berkas asli: 4 byte panjang (big-endian, ukuran setelah dekompresi) + aliran zlib. Idempotent.
"""
from __future__ import annotations

import os
import shutil
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "kingdom-in-chaos-decompiled", "assets")
CFG = os.path.join(ASSETS, "public", "config")

JUDUL = {"id": "Raja Elf Gelap"}
DESKRIPSI = {
    "id": "Centaur menyerap kekuatan Jantung Titan dan&#x0A;menjadi raja elf gelap terkuat. Serangannya&#x0A;keras dan armornya tebal.",
}
JUDUL_UMUM = "Dark Elf King"
DESKRIPSI_UMUM = "Centaur absorbed the heart of Titan and became&#x0A;the most powerful dark elf king. His attacks hit&#x0A;hard and his armor is thick."


def baca(path: str) -> str:
    data = open(path, "rb").read()
    xml = zlib.decompress(data[4:])
    if struct.unpack(">I", data[:4])[0] != len(xml):
        raise RuntimeError("Header panjang tidak cocok: " + path)
    return xml.decode("utf-8")


def tulis(path: str, xml: str) -> None:
    raw = xml.encode("utf-8")
    open(path, "wb").write(struct.pack(">I", len(raw)) + zlib.compress(raw))


def level() -> None:
    src = os.path.join(CFG, "levels", "worldBoss-alchemist.xml")
    dst = os.path.join(CFG, "levels", "worldBoss-centaur.xml")
    xml = baca(src)
    assert 'k="alchemist"' in xml
    baru = xml.replace('k="alchemist"', 'k="centaur"')
    if os.path.exists(dst) and baca(dst) == baru:
        print("level worldBoss-centaur: sudah ada")
        return
    tulis(dst, baru)
    print("level worldBoss-centaur: dibuat")


def teks() -> None:
    folder = os.path.join(CFG, "string")
    for nama in sorted(os.listdir(folder)):
        if not nama.endswith(".xml"):
            continue
        lang = nama[:-4]
        path = os.path.join(folder, nama)
        xml = baca(path)
        if "world_boss_title_centaur" in xml:
            continue
        titik = xml.find('<i key="world_boss_title_beholder">')
        if titik < 0:
            print("string", nama, ": kunci beholder tidak ditemukan, dilewati")
            continue
        awal = xml.rfind("\n", 0, titik) + 1
        indent = xml[awal:titik]
        nl = "\r\n" if "\r\n" in xml[awal:awal + 400] else "\n"
        judul = JUDUL.get(lang, JUDUL_UMUM)
        desk = DESKRIPSI.get(lang, DESKRIPSI_UMUM)
        sisip = (indent + '<i key="world_boss_title_centaur">' + judul + "</i>" + nl +
                 indent + '<i key="world_boss_desc_centaur">' + desk + "</i>" + nl)
        tulis(path, xml[:awal] + sisip + xml[awal:])
        assert "world_boss_title_centaur" in baca(path)
        print("string", nama, ": kunci centaur ditambahkan")


def sumber() -> None:
    """translation-source/id.xml (teks biasa) dipakai patch_ui_polish.py: jumlah item harus sama dengan us.xml."""
    path = os.path.join(ROOT, "translation-source", "id.xml")
    if not os.path.isfile(path):
        return
    raw = open(path, "rb").read().decode("utf-8")
    if "world_boss_title_centaur" in raw:
        return
    titik = raw.find('<i key="world_boss_title_beholder">')
    if titik < 0:
        print("translation-source/id.xml: kunci beholder tidak ditemukan, dilewati")
        return
    awal = raw.rfind("\n", 0, titik) + 1
    indent = raw[awal:titik]
    nl = "\r\n" if "\r\n" in raw[awal:awal + 400] else "\n"
    sisip = (indent + '<i key="world_boss_title_centaur">' + JUDUL["id"] + "</i>" + nl +
             indent + '<i key="world_boss_desc_centaur">' + DESKRIPSI["id"] + "</i>" + nl)
    open(path, "wb").write((raw[:awal] + sisip + raw[awal:]).encode("utf-8"))
    print("translation-source/id.xml: kunci centaur ditambahkan")


def gambar() -> None:
    src = os.path.join(ASSETS, "release", "map", "world_boss_alchemist.png")
    dst = os.path.join(ASSETS, "release", "map", "world_boss_centaur.png")
    if os.path.isfile(src) and not os.path.exists(dst):
        shutil.copyfile(src, dst)
        print("gambar world_boss_centaur.png: dibuat (salinan sementara)")


if __name__ == "__main__":
    level()
    teks()
    sumber()
    gambar()
