#!/usr/bin/env python3
"""v1.1.0: arahkan 7 permintaan BOS DUNIA bawaan game ke server lokal di dalam aplikasi (LocalAuthServer).

Alasan: tombol Bos Dunia (kapal bendera tengkorak) memanggil server pengembang asli
(http://<host>/ph/boss/world_boss_*.php). Server itu sudah mati, sehingga game hanya menampilkan
"network_error" dan halaman berikutnya (info boss, bertarung, peringkat) tidak pernah terbuka.

Cara kerja sama dengan patch_v1_0_8_local_auth.py: hanya AWALAN string format di libgame.so yang diganti
menjadi http://127.0.0.1:7391/%.0s<nama>... dengan panjang SAMA PERSIS (sisa string, yaitu parameter
?uid=%d&... tidak disentuh). %.0s mengonsumsi argumen host pertama sprintf supaya urutan argumen tetap benar.
Nama jalur dipadatkan dengan garis bawah agar panjangnya sama; LocalAuthServer mencocokkan dengan startsWith.

  world_boss_info_v16.php        -> /wbinfo      (info boss + hadiah)
  world_boss_state_info_v16.php  -> /wbstate     (keadaan boss; juga pengiriman skor)
  start_world_boss_battle.php    -> /wbstart     (mulai bertarung, tiket uvryid)
  world_boss_rank_info.php       -> /wbrinfo     (tab peringkat)
  realtime_data.php              -> /wbrtdata    (HP + peringkat langsung)
  realtime_bosstime.php          -> /wbtime      (hitung mundur)
  world_boss_ranks.php           -> /wbranks     (hasil pertarungan lama / klaim hadiah)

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

# (awalan lama, nama jalur baru, diakhiri '?' atau tidak). Awalan lama = seluruh bagian sebelum parameter.
ROUTES = [
    (b"http://%s/ph/boss/world_boss_info_v16.php?", "wbinfo", True),
    (b"http://%s/ph/boss/world_boss_state_info_v16.php?", "wbstate", True),
    (b"http://%s/ph/boss/start_world_boss_battle.php?", "wbstart", True),
    (b"http://%s/ph/boss/world_boss_rank_info.php?", "wbrinfo", True),
    (b"http://%s/ph/boss/realtime_data.php?", "wbrtdata", True),
    (b"http://%s/ph/boss/realtime_bosstime.php", "wbtime", False),
    (b"http://%s/ph/boss/world_boss_ranks.php?", "wbranks", True),
]


def build_patches():
    out = []
    for old, name, query in ROUTES:
        tail = "?" if query else ""
        room = len(old) - len(BASE) - len(tail)
        assert room >= len(name), (old, "ruang jalur tidak cukup", room)
        new = (BASE + name + "_" * (room - len(name)) + tail).encode()
        assert len(new) == len(old), (old, new)
        out.append((old, new))
    return out


PATCHES = build_patches()


def patch(path):
    if not os.path.exists(path):
        return 0
    data = bytearray(open(path, "rb").read())
    changed = 0
    for old, new in PATCHES:
        already = data.count(new)
        hits = data.count(old)
        if hits == 0 and already == 1:
            continue
        if hits != 1:
            sys.exit("%s: %r ditemukan %d kali (harus 1)" % (path, old, hits))
        pos = data.find(old)
        assert pos > 0 and data[pos - 1] == 0, "awal string tidak berdiri sendiri"
        data[pos:pos + len(old)] = new
        changed += 1
    if changed:
        open(path, "wb").write(bytes(data))
    return changed


if __name__ == "__main__":
    total = 0
    for lib in LIBS:
        n = patch(lib)
        print("%s: %d string diganti" % (os.path.relpath(lib, ROOT), n))
        total += n
    print("selesai")
