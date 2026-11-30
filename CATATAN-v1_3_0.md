# v1.3.0 — Daftar & Masuk dengan EMAIL + KODE OTP

Dasar: proyek `v1.2.6` + patch APK/TS/SQL `v1.3.0`. Akun baru **tidak lagi memakai kata sandi**.

## Alur
1. Pemain mengetuk Masuk/Daftar di dialog bawaan game -> `LocalAuthServer` membuka dialog Android **EmailOtpDialog**
   (kolom Nama Pengguna game hanya menerima huruf/angka, jadi email tidak bisa diketik di sana).
2. Email -> **Kirim Kode** (aksi `otp_request`) -> kode 6 digit dikirim lewat Brevo/Resend.
   Email baru: muncul kolom **Nama Panggilan** (3-25 karakter, unik).
3. Kode 6 digit -> **Verifikasi** (aksi `email_verify`) -> server memberi token sesi + `device_secret` acak.
   `device_secret` disimpan terenkripsi (CredentialVault) dan dipakai masuk ulang otomatis (`login` dengan `nickname=email`,
   `password=device_secret`) tanpa OTP baru. Kode OTP sendiri tidak pernah disimpan di perangkat.
4. Pemain mengetuk Masuk/Daftar di dialog game sekali lagi -> `LocalAuthServer.acceptVerifiedEmail()` menjawab sukses.
5. Akun lama (nama pengguna + kata sandi) tetap bisa masuk lewat tombol "Punya akun lama".
   Daftar akun baru dengan kata sandi dinonaktifkan di server (aksi `register` -> HTTP 410).

## Keamanan OTP (di SQL, atomik)
HMAC-SHA256 (tidak disimpan polos) · berlaku 10 menit · sekali pakai · maks 5 salah lalu terkunci · jeda kirim ulang 60 detik ·
maks 5 kiriman/jam/email · tabel hanya bisa diakses `service_role`.

## Perubahan v1.3.0 (dibanding v1.2.6)
- Baru: `EmailOtpDialog.java`. Diubah: `PlayerBackend`, `LocalAuthServer`, `GameOnlineOverlay`.
- `LocalAuthServer.restoreEmailSession()` (baru di rilis ini): akun email yang sesinya masih ada di perangkat dianggap sudah
  masuk, jadi game yang mengirim ulang nama akun tersimpan saat dibuka tidak memunculkan dialog email berulang.
- TS player `v1_3_0`: aksi `otp_request`, `email_verify`, `set_nickname`; `ping` memeriksa tabel/fungsi OTP + pengirim email.
- TS game-admin `v1_3_0`: detail galat database tercatat di log galat admin; hapus akun menampilkan pesan galat asli.
- SQL GABUNGAN `v1_3_0` (+ `SQL-PATCH-v1_3_0-email-otp.sql` bila hanya butuh bagian OTP).
- Salinan deploy `supabase/functions/google-player/index.ts` dan `game-admin/index.ts` diperbarui ke v1_3_0
  (sebelumnya masih v1.1.9).

## Urutan pasang (wajib berurutan)
1. Supabase -> SQL Editor: jalankan `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_3_0.sql` (atau PATCH OTP bila v1_2_x sudah pernah dijalankan).
   Hasil cek di akhir harus `true` semua.
2. Supabase -> Edge Functions -> Secrets: `BREVO_API_KEY` (atau `RESEND_API_KEY`) + `MAIL_FROM_EMAIL`
   (+ opsional `MAIL_FROM_NAME`, `MAIL_PROVIDER` = `brevo`/`resend`). Email pengirim harus sudah diverifikasi di Brevo/Resend.
3. Deploy function `google-player` = `kingdom-in-chaos-dtp-player-function-v1_3_0.ts` dan `game-admin` = `...game-admin-function-v1_3_0.ts`.
4. Uji: panggil `ping` (harus `ok:true`; baris "pengirim email OTP" harus `ok`).
5. Build APK 1.3.0 (`python build_dtp.py`) dan pasang.

## BELUM DIUJI (jujur)
- Java dicek sintaks dengan javac (tanpa android.jar, jadi tipe Android tidak terverifikasi); APK tidak dibangun dan tidak dijalankan di perangkat.
- TS dicek tipe dengan tsc + stub Deno; SQL dibaca dan dicocokkan dengan TS, tetapi tidak dijalankan di Postgres.
- Pengiriman email nyata (Brevo/Resend), dan apakah game memanggil `/login` sendiri saat dibuka, hanya bisa dipastikan di perangkat.
