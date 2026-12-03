# v1.4.7 - Surat item: alasan "Tertunda" kini selalu terlihat, surat macet tidak memblokir surat lain

## Laporan (3 Des 2026, APK 1.4.6, akun DESTIAN)
Surat Jubah/Kalung/Cincin Universal berstatus **"Tertunda 0/3 - APK menerima surat; menunggu game siap memasukkan item"**, panel Pesan kosong.
Sampai ~35 detik kemudian tidak ada laporan baru ke admin. Log ID 50 "Game Crash / force_close" juga masuk.

## Yang terlihat dari kode (bukan tebakan)
- Laporan awal saat surat diterima memakai jatah jeda 15 dtk/surat. Alasan tertunda asli (mis. `probe_control_pending`) baru boleh
  terkirim setelah 15 dtk game di layar depan. Pemain pindah ke browser lebih cepat dari itu, jadi alasannya tidak pernah terkirim.
- Uji kontrol perisai bisa menunda sampai 6 percobaan x 5 dtk = 30 dtk sebelum item pertama sempat dicoba.
- Saat game di-pause siklus 1 dtk berhenti, tanpa kabar ke admin.
- `break` pada penundaan menghentikan SEMUA surat di belakangnya.
- KOREKSI analisis awal: batas 8 percobaan x 5 dtk BUKAN penyebab macet permanen, karena `reconcileClaimedMail` dipanggil tiap 1 dtk
  selama game di layar depan dan memulai ulang percobaan.

## Yang BELUM terbukti
Penyebab persis di HP (apakah uji kontrol perisai gagal terus di perangkat ini, atau item memang belum sempat dicoba). Tanpa log
perangkat itu tidak bisa dibuktikan. v1.4.7 tidak menebak; ia membuatnya terlihat dan mempercepat pemanasan.

## Perubahan
1. Jeda laporan tertunda 15 dtk -> 3 dtk (state yang sama tetap tidak dikirim ulang).
2. Kode `GAME_STATE_NOT_READY|probe_control_pending;try=n/6` (kemajuan pemanasan terlihat di Riwayat Surat).
3. Jeda percobaan ulang saat pemanasan 5 dtk -> 1,5 dtk. Logika perisai/uji kontrol native TIDAK diubah (tetap maks. 6 percobaan terhitung).
4. Alasan `GL_SURFACE_NOT_READY` / `GL_QUEUE_FAILED` dan penundaan saldo/hapus tas ikut dilaporkan. `cooldown` dan `MAIL_REWARDS_PENDING`
   sengaja tidak dilaporkan (hanya jeda/generik; akan menimpa kode rinci dan membuat status berkedip).
5. Game di-pause saat masih ada surat ber-item belum selesai -> laporan `GAME_PAUSED|...` (admin: "Menunggu game dibuka lagi").
6. Satu surat tertunda tidak lagi menghentikan surat lain. Pengecualian: surat dengan perintah urutan (hapus tas / ubah level) tetap menahan yang di belakangnya.
7. Laporan "keluar sendiri" yang BUKAN crash (tanpa Java exception, tanpa CRASH_NATIVE/CRASH_JAVA/ANR/SIGSEGV, jejak terakhir "game paused")
   dikirim sebagai kategori error, aksi `background_kill`, bukan "Game Crash/force_close". Ragu = tetap dianggap crash.

## Deploy
1. SQL: tidak berubah (v1_4_3). game-admin v1_4_5 dan google-player v1_4_5: tidak berubah.
2. Admin: pasang `kingdom-in-chaos-dtp-admin-v1_4_7.html` (sama dengan admin.html).
3. APK wajib dibangun ulang: versionName 1.4.7 / versionCode 147.

## Cara tes di HP
Kirim surat uji, **biarkan game terbuka di layar depan minimal 30 detik**, lalu Muat ulang Surat:
- `✓ Masuk Pesan game` + `verified=0>1` -> buka panel Pesan.
- `✓ Masuk TAS Perlengkapan (cadangan...)` -> Pesan menolak; item ada di Perlengkapan. Salin kode `NOTICE_NOT_STORED|...`.
- `… memanaskan uji keamanan item` + `try=n/6` -> pemanasan berjalan; kalau berhenti di angka yang sama, kirim kodenya.
- `⏸ Menunggu game dibuka lagi` -> game dijeda sebelum item masuk.

## BELUM DIUJI / batas
- Java tidak bisa dikompilasi penuh di sini (tanpa Android SDK): hanya cek sintaks (tanpa error sintaks; sisa error hanya simbol Android yang tak ada).
- C++: lolos cek sintaks dengan jni.h tiruan; tes host v1.4.6 (pembaca panel Pesan) tetap lolos.
- `isBackgroundKill` dijalankan lewat Java sungguhan terhadap kode produksi (tes baru). Pemicu pause di DtpApp belum dijalankan di perangkat.
- 27 tes lama gagal sama persis dengan basis v1.4.6 (menguji nomor versi lama / berkas yang tak ada); tidak diubah.
