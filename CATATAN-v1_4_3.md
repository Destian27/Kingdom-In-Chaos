# v1.4.3 - Saldo mengikuti game (Koin, Kristal, Koin Goblin, Mata Event); bug "tidak berkurang / kembali ke angka lama"

## Penyebab yang ditemukan & diperbaiki
1. Server: laporan saldo bisa tiba TIDAK BERURUTAN (jaringan lambat/timeout) -> laporan lama menimpa yang baru. Sekarang tiap laporan
   membawa nomor urut (seq, diambil saat saldo DIBACA di game); server membuang laporan yang lebih tua (SQL BAGIAN 6o).
2. Admin: tampilan memilih saldo cloud bila lebih baru dari saldo game -> angka bisa "tetap"/kembali. Sekarang selalu memakai saldo game
   (bila ada); siaran yang terlambat/basi diabaikan.
3. Mata Event sebelumnya tidak ikut dilaporkan dari game; sekarang ikut (kolom Mata + Total Mata di admin). Saldo game juga disalin ke
   saldo cloud (tanpa menyentuh revisi admin).
4. APK: percobaan ulang hadiah Surat/Kode Hadiah menulis target saldo LAMA yang tersimpan -> pembelian di antaranya "kembali". Sekarang
   target dihitung ulang dari saldo saat itu di tiap percobaan (mata uang yang sudah masuk tidak ditambah dua kali).
5. versionName 1.4.3 / versionCode 143.

## Deploy (urutan penting)
1. SQL: kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_4_3.sql (atau hanya ...-SQL-PATCH-v1_4_3-saldo.sql).
2. Deploy fungsi google-player = kingdom-in-chaos-dtp-player-function-v1_4_3.ts; game-admin = kingdom-in-chaos-dtp-game-admin-function-v1_4_3.ts.
3. Ganti admin.html = kingdom-in-chaos-dtp-admin-v1_4_3.html.  4. Bangun APK 1.4.3.
(APK lama + SQL baru tetap jalan; urutan/Mata baru aktif setelah APK 1.4.3.)

## BELUM DIUJI / batas
- Tidak ada perangkat; Java tidak bisa dikompilasi di sini (tanpa javac), hanya ditinjau manual; SQL/TS belum dijalankan di Supabase.
- Bila game ditutup tepat saat membeli, perubahan terakhir baru terkirim saat game dibuka lagi.
