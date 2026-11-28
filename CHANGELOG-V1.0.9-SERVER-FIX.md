# v1.0.9 - Perbaikan "Google ID token tidak valid atau kedaluwarsa" saat Daftar

## Penyebab
APK v1.0.8 sudah memakai Nama Pengguna + Kata Sandi (tanpa Google). Pesan "Google ID token tidak valid..."
hanya bisa keluar dari Edge Function `google-player` VERSI LAMA (v17.14.x). Artinya function di Supabase
belum diganti dengan kode v1.0.9 (v1.0.7), sehingga server lama menganggap permintaan Daftar sebagai token Google.

## Yang diperbaiki
- Function baru `kingdom-in-chaos-dtp-player-function-v1_0_9.ts` (= v1.0.7 + aksi `ping` untuk cek server).
- SQL tunggal `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_0_9-FINAL.sql` (v17_14_20 + kolom pembatas login v1.0.7).
- APK: bila server masih versi lama, game kini menampilkan "Server belum diperbarui: ganti kode function google-player..."
  alih-alih pesan Google yang membingungkan. versionCode 109 / versionName 1.0.9.

## Urutan pasang (WAJIB berurutan)
1. Supabase > SQL Editor: jalankan penuh `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_0_9-FINAL.sql`.
2. Supabase > Edge Functions > `google-player` > ganti SELURUH kode dengan `kingdom-in-chaos-dtp-player-function-v1_0_9.ts` > Deploy.
   Pastikan "Verify JWT" MATI.
3. Cek server: kirim POST ke https://gunzwimrxspbmiducphg.supabase.co/functions/v1/google-player dengan body {"action":"ping"}
   (header apikey = anon key). Hasil benar: {"ok":true,"data":{"version":"1.0.9-password",...}}.
4. Build APK v1.0.9, pasang, lalu Daftar.

## Belum diuji
Tidak ada Deno/Android SDK di sini; server Supabase kamu tidak bisa diakses dari sini. TypeScript lolos parse Node,
tes struktur lolos, Java hanya dicek keseimbangan kurung.

## Tambahan SQL (BAGIAN 5 + perbaikan)
- Index nama pengguna unik kini aman: bila ada nama kembar di data lama, SQL tidak gagal total (hanya memberi NOTICE).
- `notify pgrst, 'reload schema'` di akhir agar kolom/tabel baru langsung terbaca Edge Function.
- Laporan cek otomatis di akhir (tabel, kolom, index, fungsi): semua baris harus "OK".
- Audit statis: semua tabel, kolom, dan RPC yang dipakai function player + admin ada di SQL; tidak ada konflik tipe kembalian fungsi;
  semua policy/trigger/publication aman diulang.

## Tambahan APK v1.0.9: tombol Chat tidak lagi memantul ke "Ubah Akun"
- Temuan dari disassembly `UIFloatingWindow::onChat` (0x3573b8): Chat hanya terbuka bila uid > 0 DAN nama panggilan di memori
  game (NetworkManager+32) tidak kosong. Bila kosong, game membuka UIPopupAccountModify (halaman "Ubah Akun") dan Chat batal.
- `tools/patch_v1_0_9_chat_gate.py` (dipanggil build_dtp.py): satu instruksi `beq.n` di 0x3573d4 diganti `nop`, sehingga Chat
  terbuka selama pemain sudah masuk. Divalidasi byte-demi-byte; idempoten; berlaku di armeabi-v7a dan armeabi.
- `LocalAuthServer.modify`: permintaan nama panggilan/avatar tanpa nama pengguna atau tanpa kata sandi tidak lagi ditolak
  selama sesi akun masih sah di perangkat (sebelumnya memicu toast "Kesalahan jaringan").

## Batasan jujur
- Jendela Chat memakai server chat bawaan pengembang asli (socket :21345 ke alamat dari aset worldBossIps_eng). Server itu
  bukan bagian dari Supabase DTP, jadi pesan chat waktu nyata baru berfungsi bila server tersebut masih hidup. Perbaikan ini
  hanya memastikan jendela Chat terbuka dan tidak memantul ke Ubah Akun.
- Tombol lain selain Chat yang ikut membuka "Ubah Akun" tidak ditemukan di kode game (hanya onChat dan tombol avatar beranda
  yang membukanya). Bila masih terjadi, kirim nama tombol + screenshot-nya.
- Belum dibuild/diuji di HP (tidak ada SDK di sini). Perlu build APK ulang dari zip ini.
