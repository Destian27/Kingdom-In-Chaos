# v1.3.8 — Item hadiah ke panel "Pesan" (klaim manual), tidak langsung ke Perlengkapan

Hanya APK yang berubah. SQL, TS, dan admin TIDAK berubah. Perbaikan v1.3.7 (verifikasi isi tas, bukan kapasitas) tetap ada.

## Perubahan
1. `NativeGameRuntimeSync.java`: item peralatan dari Surat admin dikirim lewat `addGearNotice` (entri hadiah di panel Pesan bawaan game),
   BUKAN `addGear` (langsung ke tas). Pemain menekan Klaim bawaan game; game sendiri yang memasukkan item ke tas.
   Tas penuh = entri tetap di Pesan sampai ada slot kosong. Jurnal `gear_done` per unit tetap mencegah entri ganda.
2. `addGearNoticeNative` memakai uji yang sama dengan jalur tas: indeks hasil generate harus sama, int != 0, lolos uji crash
   (CompareGearByPart dst.) dengan isNew=true lalu false. Item rusak tidak dibuat jadi entri Pesan. Bila uji kontrol belum siap,
   hasilnya `GAME_STATE_NOT_READY|probe_control_pending` dan Java mengulang (item tidak hilang).
3. Tidak ada jalur cadangan langsung ke tas. Bila jembatan Pesan gagal, muncul Toast `Item #N belum masuk Pesan: <kode>` dan dicoba lagi.
4. Versi APK 1.3.8 (versionCode 138). Tes: `tests/test_v1_3_8_pesan.py`.

## Catatan
- Panel Pesan yang sedang terbuka tidak menyegarkan diri (daftar dibangun saat dibuka): tutup lalu buka lagi Pesan.
- Item yang sudah terlanjur masuk tas dari versi lama TIDAK ditarik kembali.

## BELUM DIUJI (jujur)
- Tidak ada Android NDK/SDK di sini: C++ hanya dicek sintaks (g++ + stub JNI); Java tidak dikompilasi; APK tidak dibangun/dijalankan.
- Angka jenis hadiah `6` = item berasal dari bongkaran v1.2.6 dan belum pernah diuji di perangkat. Bila ikon/hadiah yang muncul
  di Pesan bukan item, kirim screenshot + isi pref `native_mail_last_result`.

## TS dan SQL
- Tidak ada perubahan logika. Server memang sudah dirancang untuk Pesan (v1.2.6): surat berisi item peralatan diklaim server otomatis
  (atomik, sekali), lalu APK menaruh item di panel Pesan. Yang menyimpang hanya APK v1.3.4–v1.3.7 (langsung ke tas) dan itu sudah dikembalikan.
- `kingdom-in-chaos-dtp-player-function-v1_3_8.ts`: hanya label versi pada `health` (`1.3.8-pesan-klaim+...`) dan satu baris catatan.
- `kingdom-in-chaos-dtp-game-admin-function-v1_3_8.ts`: hanya satu baris catatan.
- `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_3_8.sql`: isi IDENTIK dengan v1_3_3 (tidak ada perubahan skema). Tidak perlu dijalankan ulang bila v1_3_3 sudah dijalankan.
- Deploy ulang TS hanya bila ingin label versi baru di health check; fungsi tidak berubah.
