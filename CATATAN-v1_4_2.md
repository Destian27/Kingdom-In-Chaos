# v1.4.2 - Bos Dunia: HP bos hanya dikirim sekali di akhir pertarungan

## Perubahan
1. APK (WorldBossLive.java): pengiriman damage/HP bos tiap ~1 detik (wb_hit) DIHAPUS. Damage hanya dikumpulkan di perangkat.
   Saat game mengirim hasil (semua karakter mati ATAU bos mati) total damage dikirim SATU kali (wb_hit final) -> server menyimpan HP terakhir.
2. SQL (BAGIAN 6n, game_wb_hit): kiriman final boleh memuat damage sampai 2 jam x max_damage_per_sec (dulu maks 60 dtk),
   supaya total damage seluruh pertarungan tidak terpotong. Kiriman non-final tetap maks 60 dtk.
3. versionName 1.4.2 / versionCode 142.

## Deploy
1. Jalankan SQL: kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_4_2.sql (atau hanya kingdom-in-chaos-dtp-SQL-PATCH-v1_4_2-bos-akhir.sql).
2. Fungsi player & game-admin: tidak berubah (tetap v1_4_1 / v1_4_0).  3. Admin: tidak berubah.  4. Bangun APK 1.4.2.

## Batas
- Selama pertarungan HP bos di server tidak turun (baru turun di akhir). Bila game ditutup paksa sebelum pertarungan selesai, damage itu tidak terkirim.
- Penggantian/akhir pertarungan oleh admin tidak lagi mematikan bos di layar saat itu juga (tidak ada polling tiap detik); berlaku di kiriman akhir.
- Java tidak bisa dikompilasi di lingkungan ini (tanpa javac) - hanya ditinjau manual; belum diuji di perangkat.
