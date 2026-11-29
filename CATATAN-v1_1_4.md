# Kingdom In Chaos DTP — v1.1.4 (basis v1.1.3)

## Yang berubah
1. **Laporan crash DIHAPUS dari game.** Tombol "!" dan dialog "LAPORAN LENGKAP FORCE CLOSE" tidak ada lagi.
   Laporan (alasan proses Android, Java exception, logcat) dikirim OTOMATIS ke server oleh `CrashUploader`
   (hanya bila pemain sudah masuk akun; bila gagal dicoba lagi saat aplikasi dibuka 20 detik / saat login), lalu file lokal dihapus.
2. **Halaman baru di admin: "Error & Log"** — dipisah per kategori (ada penghitung belum-selesai + lencana merah di menu):
   | Kategori | Isi |
   |---|---|
   | Edge: Pemain | error tak terduga / 5xx / aksi tak dikenal di function `google-player` |
   | Edge: Admin | error tak terduga / 5xx di function `game-admin` |
   | Login / Sesi | 401 / 403 (sesi/token tidak valid, admin ditolak) |
   | Database | kegagalan SQL/RPC/tabel (mis. SQL belum dijalankan) |
   | Game Crash | laporan force close dari APK |
   | Error Game | laporan error lain dari APK (aksi `report_client_error`, kind "error") |
   Tiap baris: Detail (stack/laporan lengkap + tombol Salin), Selesai/Buka lagi, Hapus. Tombol massal: tandai kategori selesai, hapus yang selesai, hapus semua. Segar otomatis tiap 15 dtk.
3. Error yang sama dalam 10 menit digabung (kolom Jml) agar tidak banjir. Log > 30 hari & di atas 5000 baris dibuang otomatis. Kesalahan input pemain biasa (HTTP 400) tidak dicatat.

## Urutan pasang
1. Jalankan `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_4.sql` di Supabase (aman diulang; cek akhir harus OK, termasuk `tabel game_error_logs` dan `fungsi game_log_error`).
2. Deploy `...player-function-v1_1_4.ts` (google-player) dan `...game-admin-function-v1_1_4.ts`. SQL dulu.
3. Unggah `kingdom-in-chaos-dtp-admin-v1_1_4.html`.
4. Ganti `DtpApp.java`, `GameOnlineOverlay.java`, `PlayerBackend.java`, `CrashReporter.java`, tambah `CrashUploader.java` di `dtp/src/com/destian/dtp/`, lalu build APK ulang.

## Belum diuji (jujur)
- Belum dijalankan terhadap Supabase sungguhan. TS dicek `tsc` (hanya error lama yang sudah ada), JS admin `node --check`. Java TIDAK dikompilasi (tidak ada javac); hanya keseimbangan kurung & tidak ada sisa pemanggilan fungsi yang dihapus.
- Log mentah Supabase tetap perlu dilihat di dashboard Supabase untuk permintaan yang ditolak gerbang Supabase sebelum sampai ke function (mis. 401 karena JWT/kunci salah) — itu tidak bisa dicatat oleh function.
- Tes lama `test_admin_sees_who_claimed`, `test_admin_html_label_filter_refresh`, `test_admin_panel_no_longer_tells_admin_to_wait_for_player_claim` sudah gagal sebelum v1.1.4 (menunjuk file versi lama); tidak diubah.
