# v1.4.4 - Bos pilihan admin tampil walau BELUM login

## Masalah
Sebelum login, layar Tantangan Bos selalu menampilkan Alchemist (balasan cadangan bawaan APK), sedangkan setelah login bos yang tampil
adalah bos pilihan admin (mis. Beholder).

## Perbaikan
1. Server (google-player v1_4_4): aksi baru `wb_public` (tanpa sesi) - hanya membaca info/waktu/keadaan/peringkat-info bos. Tidak mengubah data.
2. APK: bila belum ada akun masuk, aksi baca-saja Bos Dunia (wb_info, wb_time, wb_state baca, wb_realtime, wb_rank_info) memakai jalur publik itu.
   Bos yang tampil = bos pilihan admin, sama seperti saat sudah login. Menekan "mulai" tetap butuh login (muncul permintaan masuk).
3. APK: nama bos terakhir yang diketahui disimpan; bila server tidak terjangkau, cadangan memakai bos itu (bukan "alchemist" bawaan).
4. versionName 1.4.4 / versionCode 144.

## Deploy
1. SQL: tidak berubah (pakai v1_4_3).  2. Deploy google-player = kingdom-in-chaos-dtp-player-function-v1_4_4.ts.  3. game-admin & admin: tidak berubah.  4. Bangun APK 1.4.4.
(Tanpa APK baru, belum ada perubahan di layar; fungsi server baru aman dipasang lebih dulu.)

## BELUM DIUJI / batas
- Java tidak bisa dikompilasi di sini (tanpa javac), hanya ditinjau manual; TS belum dijalankan di Supabase; belum diuji di perangkat.
- Pertarungan dan peringkat pribadi tetap butuh login (tanpa akun tidak ada tiket/skor).
