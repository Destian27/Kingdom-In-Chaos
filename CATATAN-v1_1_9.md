# Kingdom In Chaos DTP — v1.1.9: Bos Dunia regenerasi HP + edit boss langsung berlaku

| File | Perubahan |
|---|---|
| `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_9.sql` | BAGIAN 6g: kolom `regen_per_sec` dan `damage_factor` per boss (tabel `game_wb_boss_stats` dan `game_wb_matches`); fungsi `game_wb_apply_regen` (HP boss pulih sendiri), `game_wb_admin_apply_boss_stats` (statistik admin langsung ke pertarungan berjalan). Nilai awal regen: alchemist 100/detik, beholder 60/detik (hanya diisi sekali; tidak menimpa edit admin). |
| `kingdom-in-chaos-dtp-game-admin-function-v1_1_9.ts` | `save_world_boss_settings` menerima `regen_per_sec` + `damage_factor` per boss dan langsung menerapkannya ke pertarungan yang sedang berjalan. |
| `admin.html`, `kingdom-in-chaos-dtp-admin-v1_1_9.html` | Menu Bos Dunia: tiap boss punya HP, Serangan, Armor, Regen HP/detik, Pengali damage. |
| TS player | `kingdom-in-chaos-dtp-player-function-v1_1_9.ts`: logika sama, ping memeriksa SQL v1_1_9. |

## Urutan pasang
1. Jalankan SQL GABUNGAN v1_1_9 di Supabase (semua baris hasil akhir OK).
2. Deploy TS admin v1_1_9 (player tetap v1_1_7). Tidak perlu build APK baru.
3. Admin -> Bos Dunia -> atur nilai -> Simpan (langsung berlaku).

## Belum diuji di perangkat / Supabase asli.

## Bos baru di stage 9-10
- `tools/patch_v1_1_9_stage_9_10.py` (dipanggil `build_dtp.py`): setelah Centaur (Raja Elf Gelap) kalah, gelombang kedua memunculkan bos Alchemist (HP 450.000 / serangan 20.000 / armor 5.000, data asli unit.xml). Perlu build APK baru. Belum diuji di perangkat.

## Pilihan 3 boss di admin (Centaur, Alchemist, Beholder)
- Admin > Bos Dunia: centang boss yang bergantian + pilihan boss untuk "Buka SEKARANG".
- `tools/patch_v1_1_9_boss_centaur.py` (dipanggil `build_dtp.py`): level `worldBoss-centaur.xml`, teks judul/deskripsi centaur di semua bahasa, gambar peta sementara. Perlu build APK baru; SQL v1_1_9 menambah baris centaur (400.000 / 10.000 / 1.500, regen 80). Belum diuji di perangkat.
- Perbaikan build: `translation-source/id.xml` ikut diberi kunci centaur (patch_ui_polish.py mensyaratkan jumlah item sama dengan us.xml; sebelumnya gagal "2256 vs 2254"). Seluruh langkah patch build_dtp.py sudah diuji dijalankan dua kali tanpa galat.
