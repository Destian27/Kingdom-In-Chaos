# v1.3.1 — Simpan Hero = ganti bos langsung

Urutan deploy: (1) SQL GABUNGAN v1_3_1 di Supabase SQL Editor, (2) deploy game-admin v1_3_1.ts, (3) deploy google-player v1_3_1.ts (hanya nomor versi), (4) pakai admin v1_3_1.html.

- Admin > Hero Bos: kotak centang "Ganti bos langsung setelah simpan" (aktif bawaan). Simpan Hero mengirim satu permintaan
  `save_world_boss_settings` dengan `settings.swap_boss` = hero yang sedang dipilih.
- game-admin v1.3.1: setelah statistik tersimpan + diterapkan, memanggil `game_wb_admin_open_now`: pertarungan berjalan ditutup (bos lama
  langsung mati di game), hero terpilih dibuka dengan statistik baru dan HP penuh. Balasan memuat `swapped_match`; aktivitas admin mencatat `ganti_bos`.
- SQL GABUNGAN v1_3_1 (BAGIAN 6l): penerapan statistik hanya menyentuh pertarungan yang nilainya benar-benar berubah; HP sisa tidak pernah dipaksa 0.
- Workflow GitHub Actions: nama APK dicari otomatis (tidak lagi tertulis v1.1.0).
