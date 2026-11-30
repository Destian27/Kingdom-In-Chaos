# v1.3.2 — Surat Hadiah: pilih pemain + 6 Item Universal

Hanya file admin yang berubah. SQL dan kedua TS tetap v1_3_1 (tidak perlu deploy ulang).

- Kolom email dihapus. Diganti daftar SEMUA pemain (otomatis), bisa dicari lewat nama/ID, dan kolom "cari manual lewat ID".
- Tombol "Kirim Surat" di tabel pemain langsung memilih pemain itu.
- Admin sekarang mengirim `player_uuid` / `player_id` (server v1.2.4+ memang sudah meminta ini; admin lama masih
  mengirim `recipient_email`, jadi surat selalu ditolak dan Riwayat Surat kosong).
- 6 tombol cepat: Jubah/Kalung/Cincin Universal x Kuning/Merah (#679/#680/#681, kualitas 4/5).
- Riwayat Surat menampilkan nama + ID pemain.

Belum diuji di perangkat: item masuk ke layar Hero (gambar 7) bergantung pada APK v1.2.6+ (jalur Pesan -> tas).

## Perbaikan crash Perlengkapan (APK)
Crash: UIArmoryLayer::showBagGears -> SortGearInfos -> CompareGearByPart, null pointer (alamat 0x4) = ada item kosong di tas.
- game_runtime_bridge.cpp: item hasil generatingGearByIndex ditolak bila getIntFromGearInfo = 0 (GEAR_INVALID), baik jalur Pesan maupun jalur langsung ke tas.
- NativeGameRuntimeSync.java: jalur langsung ke tas HANYA bila jembatan Pesan tidak ada (bukan setelah NOTICE_FAULTED); item tidak valid dilewati, tidak diulang tiap detik.
BELUM DIKOMPILASI / DIUJI. Item kosong yang SUDAH ada di tas tidak hilang oleh patch ini.
