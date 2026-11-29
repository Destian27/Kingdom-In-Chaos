#!/usr/bin/env python3
"""v1.1.7: arahkan 7 permintaan ARENA (Pertandingan Peringkat) bawaan game ke server lokal di dalam aplikasi.

Alasan: tombol Pertandingan Peringkat memanggil server pengembang asli (http://<host>/ph/boss/pvp/*.php).
Server itu sudah mati, sehingga game hanya menampilkan "Kesalahan jaringan".

Cara kerja sama dengan patch_v1_1_0_world_boss.py: hanya AWALAN string format di libgame.so yang diganti
menjadi http://127.0.0.1:7391/%.0s<nama>... dengan panjang SAMA PERSIS (parameter ?uid=%s&... tidak disentuh).
%.0s mengonsumsi argumen host pertama sprintf sehingga urutan argumen tetap benar. Nama jalur dipadatkan dengan
garis bawah; LocalAuthServer.arenaAction membuang '_' di akhir lalu mencocokkan nama persis.

  upload_team_info.php            (POST multipart) -> /pvup      unggah tim pemain
  get_opponent_info_2.php         (POST multipart) -> /pvopp     daftar lawan + unggah tim
  get_opponent_info_2.php?uid=... (GET)            -> /pvoppg    daftar lawan / laporan hasil duel
  get_top_rank.php                                 -> /pvtop     papan peringkat
  start_pvp_battle.php?...                         -> /pvstart   mulai duel (balasan = JSON + buffer tim lawan)
  get_battle_records.php?...                       -> /pvrec     riwayat
  search_user.php?...                              -> /pvfind    cari pemain (PK)

Aman dijalankan ulang (idempoten).
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIBS = [
    os.path.join(ROOT, "kingdom-in-chaos-decompiled", "lib", "armeabi-v7a", "libgame.so"),
    os.path.join(ROOT, "kingdom-in-chaos-decompiled", "lib", "armeabi", "libgame.so"),
]
PORT = 7391
BASE = "http://127.0.0.1:%d/%%.0s" % PORT
PVP = b"http://%s/ph/boss/pvp/"

# (nama berkas lama, nama jalur baru, penanda yang HARUS mengikuti string lama).
# Penanda memisahkan string mandiri (diikuti NUL) dari string panjang yang berawalan sama (diikuti '?').
ROUTES = [
    (b"upload_team_info.php", "pvup", b"\x00"),
    (b"get_opponent_info_2.php", "pvopp", b"\x00"),
    (b"get_opponent_info_2.php", "pvoppg", b"?uid="),
    (b"get_top_rank.php", "pvtop", b"\x00"),
    (b"start_pvp_battle.php", "pvstart", b"?uid="),
    (b"get_battle_records.php", "pvrec", b"?uid="),
    (b"search_user.php", "pvfind", b"?uid="),
]


def build_patches():
    """Daftar (lama, baru, penanda). 'lama' = awalan sebelum penanda; 'baru' berpanjang sama persis."""
    out = []
    for fname, name, tail in ROUTES:
        old = PVP + fname + (b"?" if tail.startswith(b"?") else b"")
        keep_q = tail.startswith(b"?")
        room = len(old) - len(BASE) - (1 if keep_q else 0)
        assert room >= len(name), (fname, "ruang jalur tidak cukup", room)
        new = (BASE + name + "_" * (room - len(name)) + ("?" if keep_q else "")).encode()
        assert len(new) == len(old), (old, new)
        out.append((old, new, tail))
    return out


PATCHES = build_patches()


def _context(old, tail):
    """Byte yang dicari di biner: NUL di depan (awal string) + lama + sisa penanda (tanpa '?' yang sudah di 'old')."""
    rest = tail[1:] if tail.startswith(b"?") else tail
    return b"\x00" + old + rest


def patch(path):
    if not os.path.exists(path):
        return 0
    data = bytearray(open(path, "rb").read())
    changed = 0
    for old, new, tail in PATCHES:
        rest = tail[1:] if tail.startswith(b"?") else tail
        old_ctx = b"\x00" + old + rest
        new_ctx = b"\x00" + new + rest
        hits = data.count(old_ctx)
        already = data.count(new_ctx)
        if hits == 0 and already == 1:
            continue
        if hits != 1:
            sys.exit("%s: %r ditemukan %d kali (harus 1)" % (path, old_ctx, hits))
        pos = data.find(old_ctx) + 1
        data[pos:pos + len(old)] = new
        changed += 1
    if changed:
        open(path, "wb").write(bytes(data))
    return changed


def main():
    total = 0
    for lib in LIBS:
        n = patch(lib)
        total += n
        print("%s: %d alamat Arena dialihkan" % (os.path.relpath(lib, ROOT), n))
    if total == 0:
        print("Semua alamat Arena sudah dialihkan (tidak ada perubahan).")


if __name__ == "__main__":
    main()
