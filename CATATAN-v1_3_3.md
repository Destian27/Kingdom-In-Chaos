# v1.3.3 — Masuk & Daftar kembali Nama Pengguna + Kata Sandi

- Dialog bawaan game (Masuk / Daftar + Verifikasi Kata Sandi) berfungsi lagi; dialog Email + kode OTP dihapus.
- APK: hapus `EmailOtpDialog.java`; `LocalAuthServer`, `PlayerBackend`, `GameOnlineOverlay` kembali ke alur nama pengguna + kata sandi.
- Server: `kingdom-in-chaos-dtp-player-function-v1_3_3.ts` (aksi `register` aktif lagi, `otp_request`/`email_verify`/`set_nickname` dimatikan, `ping` tidak lagi memeriksa pengirim email).
- SQL: tidak berubah (pakai SQL GABUNGAN v1_3_1/v1_3_2 yang sudah ada). Secret BREVO/RESEND tidak diperlukan lagi.
- Pasang: deploy `google-player` = player-function v1_3_3, lalu build APK 1.3.3 (`python build_dtp.py`).
- BELUM DIUJI: APK tidak dibangun/dijalankan di perangkat; TS tidak dijalankan di Deno.
