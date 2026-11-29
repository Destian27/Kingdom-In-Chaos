# v1.1.0 — BOS DUNIA bisa dibuka (info boss, bertarung, peringkat)

## Penyebab
Tombol Bos Dunia (kapal bendera tengkorak) memanggil server pengembang asli `http://<host>/ph/boss/*.php`.
Server itu sudah mati, jadi game hanya menampilkan "network_error" dan halaman berikutnya tidak pernah terbuka.

## Perbaikan
1. `tools/patch_v1_1_0_world_boss.py` — 7 alamat Bos Dunia di `libgame.so` (armeabi-v7a + armeabi) dialihkan ke
   `127.0.0.1:7391` (panjang string sama persis; parameter setelahnya tidak disentuh). Sudah dipasang di `build_dtp.py`.
2. `LocalAuthServer.java` — jalur `/wbinfo /wbstate /wbstart /wbrinfo /wbrtdata /wbtime /wbranks` diteruskan ke Edge
   Function (`PlayerBackend.worldBoss`). Bila gagal, balasannya sengaja BUKAN JSON ("ERR") agar game memakai toast
   `network_error` bawaannya (JSON dengan status di luar 1..3 membuat game diam menunggu).
3. `google-player` v1.1.0 — aksi `wb_info, wb_state, wb_start, wb_rank_info, wb_realtime, wb_time, wb_ranks`; JSON disusun
   persis seperti yang dibaca `NetworkManager::onGetWorldBoss*` (kunci, tipe int 32-bit, batas nilai dari bongkaran).
4. SQL v1.1.0 (BAGIAN 6) — tabel `game_wb_settings / game_wb_matches / game_wb_scores / game_wb_tickets` + fungsi
   `game_wb_view / start / submit / past_ranks / admin_open_now / admin_end_now` (hanya service_role).
5. `game-admin` v1.1.0 — aksi `get_world_boss_admin, save_world_boss_settings, world_boss_open_now, world_boss_end_now`.
6. Versi aplikasi 1.1.0 (versionCode 110); `tests/test_v1_1_0_bos_dunia.py`.

## Cara kerja Bos Dunia
- Jadwal otomatis: default tiap 4 jam (`interval_seconds`=14400), bertarung 1 jam (`battle_seconds`=3600), boss bergantian
  alchemist/beholder, HP 3.000.000. Semua bisa diubah di tabel `game_wb_settings` atau lewat aksi admin.
- Status ke game: 1 = berlangsung, 2 = istirahat/waktu habis, 3 = boss sudah dikalahkan.
- Mulai bertarung -> server memberi tiket (`uvryid`); skor dikirim sekali per tiket, dibatasi `max_score_per_submit`.
- Peringkat, Last Blood, dan daftar hadiah peringkat dibaca dari tabel yang sama.

## Urutan pasang
1. Supabase SQL Editor: jalankan `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_0.sql` (semua baris hasil akhir harus OK).
2. Ganti kode Edge Function `google-player` dengan `kingdom-in-chaos-dtp-player-function-v1_1_0.ts`
   (opsional `game-admin` dengan `kingdom-in-chaos-dtp-game-admin-function-v1_1_0.ts`).
3. Uji tanpa APK: panggil aksi `ping` di function `google-player` -> `ok:true`, `version: 1.1.0-bos-dunia`.
4. Build APK (GitHub Actions / `python build_dtp.py`) -> `KingdomInChaosDTP-v1.1.0.apk`, pasang, masuk akun, tekan Bos Dunia.
5. Buka paksa pertarungan tanpa menunggu jadwal: panggil aksi admin `world_boss_open_now`
   atau jalankan di SQL Editor: `select public.game_wb_admin_open_now('alchemist');`

## Belum diverifikasi / batasan (jujur)
- Belum diuji di perangkat dan SQL belum dijalankan di Postgres asli; yang sudah diuji: 128 tes proyek, uji node untuk JSON
  semua respons, dan pengecekan panjang/jumlah string di `libgame.so`.
- Arti tipe hadiah 1..4 (koin/kristal/dst.) belum dipastikan; isi `rank_bonus` di `game_wb_settings` sesuai kebutuhan.
- Pembayaran hadiah peringkat dilakukan kode game dari angka di atas; server belum mengirim hadiah lewat Surat.
- Panel admin HTML belum punya tombol Bos Dunia (aksi admin hanya lewat API/SQL).
- Boss Gua tetap hanya banner (gameplay-nya belum ada di game).
