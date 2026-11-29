# Kingdom In Chaos DTP — v1.1.3 (basis v1.1.2)

## Yang berubah
1. **Kode Hadiah: Edit + Hapus** (admin → Kode Hadiah, kolom Aksi: Aktifkan/Nonaktifkan, Edit, Hapus).
   - Edit: ubah teks kode, hadiah (Mata Event, Kristal, Koin, Koin Goblin), maks. klaim, mulai, berakhir. Alasan wajib.
     Berlaku untuk klaim BERIKUTNYA; hadiah yang sudah masuk ke pemain tidak ditarik. Maks. klaim tidak boleh di bawah jumlah yang sudah klaim.
   - Hapus: ketik ulang kode + alasan. Riwayat klaim kode itu ikut hilang dari daftar (cascade); salinan kode & jumlah klaim tersimpan di log admin.
   - Aksi baru di function admin: `update_reward_code`, `delete_reward_code`. Semua tab admin ikut segar lewat siaran.
2. **Saldo pemain instan di admin** (contoh: Koin 380 → beli senjata 60 → 320 langsung tampil).
   - APK: saldo native dibaca tiap 1 detik dan DIKIRIM SEGERA saat berubah (tidak lagi menunggu 2 detik); bila tidak berubah hanya detak jantung 10 detik.
   - Function player: `sync_native_wallet` = 1 RPC SQL (`game_google_sync_wallet`) + 1 siaran REST berisi saldo baru (sebelumnya 4–5 query berurutan + channel baru).
   - Admin: saldo ditempelkan langsung dari siaran ke baris pemain (tanpa ambil ulang seluruh daftar); baris berkedip kuning. Aktivitas diperbarui ±0,7 dtk kemudian.
   - Status Online: 30 detik (sebelumnya 120 dtk), kedaluwarsa sendiri tiap 5 detik. Polling cadangan 10 dtk.
3. **Hanya pemain yang login diikuti**: APK tidak melapor tanpa akun; function menolak (403) bila sesi tidak valid / akun belum terdaftar. Tamu (kode hadiah tanpa login) tidak pernah memicu siaran saldo.

## Urutan pasang
1. Jalankan `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_3.sql` di Supabase (aman diulang; baris cek akhir harus semua OK, termasuk `fungsi game_google_sync_wallet`).
2. Deploy `...player-function-v1_1_3.ts` (google-player) dan `...game-admin-function-v1_1_3.ts`. Urutan SQL dulu: tanpa SQL, laporan saldo akan gagal dengan pesan jelas.
3. Unggah `kingdom-in-chaos-dtp-admin-v1_1_3.html`.
4. Ganti `DtpApp.java` dan `NativeGameRuntimeSync.java` di `dtp/src/com/destian/dtp/`, build APK ulang.

## Belum diuji (jujur)
- Belum dijalankan terhadap Supabase sungguhan: SQL hanya dibaca ulang, TS dicek sintaksnya (tsc), JS admin dicek `node --check`. Java tidak dikompilasi (tidak ada javac); hanya keseimbangan kurung dicek.
- Siaran memakai endpoint REST Realtime `/realtime/v1/api/broadcast`; bila ditolak, otomatis jatuh ke jalur channel lama (lebih lambat).
- Perubahan DARI admin KE game (mis. admin mengubah saldo) tidak diubah di versi ini.
