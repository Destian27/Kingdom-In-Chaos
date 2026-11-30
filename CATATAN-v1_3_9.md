# v1.3.9 - Pastikan hadiah item benar-benar masuk panel Pesan (dan bisa dipantau admin)

## Masalah (gambar: admin "terkirim" tetapi panel Pesan di game kosong)
Jalur admin -> surat -> klaim server -> APK -> panel Pesan hanya bisa gagal diam-diam: banyak alasan
penundaan (mis. `GAME_STATE_NOT_READY|probe_control_pending`) tidak menampilkan apa pun, dan admin
tidak punya cara melihat apakah item benar-benar masuk.

## Perubahan
- APK: setiap surat ber-item kini melaporkan statusnya ke server: `delivered` (semua item sudah ditulis ke
  panel Pesan, n/N), `item_rejected` (item ditolak game, mis. GEAR_INVALID), `deferred` (menunggu; kode alasan ikut).
  Laporan hanya dikirim saat keadaan berubah, jeda minimal 15 dtk per surat, gagal kirim = diulang.
- APK: SEMUA alasan tertunda kini tampil sebagai toast (maks. 1x / 20 dtk per kode). Saat semua item masuk Pesan
  muncul toast "Hadiah item masuk Pesan. Tutup lalu buka lagi panel Pesan untuk Klaim."
- Native: setelah entri ditulis, `NoticesManager::isNoticesEmpty()` dibaca balik dan dicantumkan di hasil
  (`empty_after=0/1/-1`). HANYA diagnostik - arti nilainya belum diuji di perangkat, tidak mengubah alur.
- Server pemain: aksi baru `report_mail_delivery` (mencatat baris aktivitas `mail_delivery`; surat harus milik
  pemain). TANPA perubahan SQL.
- Server admin: `list_player_mail` menyertakan `delivery` (laporan terbaru per surat).
- Admin HTML: kolom Status Riwayat Surat menampilkan "Masuk Pesan game n/N", "Item ditolak game", "Tertunda"
  (+ kode, versi APK, waktu) atau "Belum ada laporan dari game". Pesan sukses kirim untuk surat ber-item diperbaiki.
- `supabase/functions/google-player/index.ts` dan `game-admin/index.ts` di zip 1.3.8 BASI (isi v1.3.3 dan
  sebelum v1.3.2) - kini disinkronkan ke v1_3_9.

## Deploy
1. Deploy fungsi `google-player` dan `game-admin` (isi = file v1_3_9). SQL TIDAK berubah (v1_3_8 tetap).
2. Ganti admin.html. 3. Bangun APK 1.3.9 (build-apk.yml) dan pasang.

## Cara tes (surat BARU; surat lama yang sudah "applied" di HP tidak dikirim ulang)
Kirim surat berisi 1 item -> buka game online -> tunggu toast -> tutup & buka Pesan -> Klaim -> cek Perlengkapan.
Lihat kolom Status di Riwayat Surat (tekan Muat ulang Surat).

## BELUM DIUJI DI PERANGKAT / yang tidak bisa diverifikasi tanpa perangkat
- Bahwa entri tipe 4 / jenis 6 benar-benar tampil di panel Pesan (asumsi dari bedah kode, belum terbukti).
- Klaim -> item masuk Perlengkapan -> bisa dipakai (kode asli game).
- Item yang ditolak (GEAR_INVALID) tetap dianggap selesai dan tidak dikirim ulang (hanya dilaporkan).
- Kompilasi: C++ lolos cek sintaks (stub JNI); Java NativeGameRuntimeSync + PlayerBackend lolos kompilasi dengan stub
  Android; TS/JS hanya cek sintaks. APK belum dibangun.
