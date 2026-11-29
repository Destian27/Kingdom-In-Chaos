# Kingdom In Chaos DTP — v1.1.7: ARENA / Pertandingan Peringkat ONLINE (pemain asli + bot) — basis v1.1.6

## Penyebab "Kesalahan jaringan"
Tombol Pertandingan Peringkat (Arena) memanggil server pengembang asli `http://<host>/ph/boss/pvp/*.php` (7 alamat). Server itu
sudah mati dan `LocalAuthServer` hanya melayani login/daftar/ubah profil/Bos Dunia, jadi semuanya dijawab galat jaringan.
(Arena juga TERKUNCI sampai stage 3-2 tamat; itu aturan game, bukan bug.)

## Yang berubah
| File | Perubahan |
|---|---|
| `tools/patch_v1_1_7_arena.py` (BARU) + `build_dtp.py` (`patch_arena()`) | 7 alamat Arena di `libgame.so` (armeabi-v7a + armeabi) dialihkan ke `127.0.0.1:7391/pv...`; panjang string sama persis, parameter tidak disentuh. **libgame.so di zip ini SUDAH ditambal.** |
| `dtp/src/.../LocalAuthServer.java` | Membaca permintaan HTTP lengkap (badan POST multipart, `Expect: 100-continue`, chunked; batas 1 MB). Jalur `/pv*` → `PlayerBackend.arena`. Balasan "mulai duel" disusun `[panjang JSON][JSON][buffer tim lawan]`. Galat → badan `ERR` (game memakai toast bawaan). |
| `dtp/src/.../PlayerBackend.java` | `arena(action, params)` (ikut login-ulang otomatis v1.1.6 lewat `requestSavedAccount`). |
| `kingdom-in-chaos-dtp-player-function-v1_1_7.ts` | Aksi `pv_up, pv_opp, pv_start, pv_top, pv_rec, pv_find`. Basis v1.1.4 (log error tetap ada). |
| `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_7.sql` | BAGIAN 6d: tabel `game_arena_settings/players/bots/battles` + 9 fungsi `game_arena_*` (hanya service_role) + cek akhir. Basis v1_1_4. |
| `tests/test_v1_1_7_arena.py`, `tests/pv_arena_node_test.mjs` | 8 tes baru. |

## Cara kerja
- Game mengunggah tim pemain (buffer biner) saat membuka Arena; server menyimpannya apa adanya.
- Tiap penyegaran: 3 lawan = sampai 2 PEMAIN ASLI (honor terdekat, yang pernah membuka Arena ≤30 hari) + sisanya BOT. Bot = nama dari
  `game_arena_bots` (40 nama) memakai SALINAN tim tersimpan milik pemain mana pun. Bila belum ada pemain lain, bot memakai tim pemain sendiri (cermin).
- Mulai duel memakai 1 jatah (10/hari, reset tengah malam WIB; lalu `extra_tickets`) dan mengeluarkan `verify_id` sekali pakai.
  Game memeriksa `md5` buffer lawan sendiri; server mengirim MD5 buffer yang sama.
- Hasil duel (`iw`=1/0 + `vid`) mengubah honor: menang +20 (±bonus selisih honor), kalah −10 (batas bawah 0). Hasil di luar jendela
  8 dtk–30 menit dicatat tetapi tidak mengubah honor.
- Peringkat & cari pemain (PK) memakai data pemain asli saja.

## Pengaturan (SQL Editor)
`update public.game_arena_settings set daily_free_count = 20, real_slots = 3, honor_win = 25, honor_lose = 5, enabled = true where id = 1;`
(`real_slots` 0–3; `tz_offset_hours` default 7; `battle_seconds` = batas waktu duel yang dikirim ke game.)
Tiket tambahan: `update public.game_arena_players set extra_tickets = extra_tickets + 5 where player_uuid = '<uuid>';`

## Urutan pasang
1. Supabase SQL Editor: jalankan `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_7.sql` (semua baris hasil akhir harus OK; ada 11 cek Arena baru).
2. Ganti kode Edge Function `google-player` dengan `kingdom-in-chaos-dtp-player-function-v1_1_7.ts`. (`game-admin` tidak berubah.)
3. Uji tanpa APK: panggil aksi `ping` → `ok:true`, `version: 1.1.7-arena`, `fungsi game_arena_top: ok`.
4. Build APK dari zip ini (`python build_dtp.py` / GitHub Actions), pasang, masuk akun, selesaikan stage 3-2, buka Pertandingan Peringkat.

## Belum diuji / batasan (jujur)
- **Belum dicoba di perangkat dan belum dijalankan di Supabase/Postgres asli** (tidak ada di sini). SQL hanya ditinjau baris demi baris + cek
  kurung/`$$`/begin-commit/grant otomatis. Java TIDAK dikompilasi dengan android.jar; yang dikompilasi & diuji dengan soket sungguhan hanya
  pembaca HTTP (Content-Length, 100-continue, chunked). TS: sintaks diperiksa, fungsi murni (MD5 vs crypto Node, base64, multipart biner,
  bentuk JSON) diuji di Node.
- Yang saya TEBAK dari bongkaran, bukan terbukti: (1) `md5` jawaban mulai duel = MD5 buffer lawan (disimpulkan dari urutan salin-string → `MD5String`);
  (2) `bofct/bamfct/bl_factor/skopfct` = "1" (netral?) dan `btime` = 180 dtk — arti pastinya belum diketahui; (3) nama bagian multipart tidak
  diketahui — buffer dicari lewat kecocokan MD5 dengan kolom `md5`, cadangannya bagian berkas terbesar; (4) hasil duel dilaporkan lewat
  `get_opponent_info_2` dengan `vid` + `iw` (0/1); bila game memakai nilai lain, honor tidak berubah.
- Riwayat pertandingan masih kosong (`count:0`); format kolom `br%d` belum terbukti. Beli tiket (kristal) belum dihidupkan (`chanceToBuyTickets:0`).
- Tim bot = salinan tim pemain lain, jadi kekuatannya sama dengan pemain itu. Hasil duel dihitung di game, jadi klien yang dimodifikasi bisa
  berbohong; server hanya memeriksa tiket sekali pakai dan jendela waktu.
- Bila Arena terbuka tapi tombol Lawan gagal: Admin → Error & Log (Database / Edge: Pemain), dan di SQL Editor
  `select * from public.game_arena_battles order by started_at desc limit 20;` (baris `finished_at` kosong = hasil tidak sampai ke server).
