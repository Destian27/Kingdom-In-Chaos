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

## Hapus semua perlengkapan pemain (bukan yang dipakai)
Admin > Surat > kotak merah "Hapus Semua Perlengkapan Pemain": pilih pemain (daftar/ID), isi alasan, konfirmasi.
- game-admin v1_3_2.ts: aksi `clear_player_gear` = surat khusus `{clear_gear:1}` (tercatat di Riwayat Surat + aktivitas admin).
- player-function v1_3_2.ts: surat `clear_gear` diklaim otomatis (seperti surat item). SQL tidak berubah (kunci tak dikenal diabaikan; salinan v1_3_2 hanya ganti nama).
- APK: `NativeGameRuntimeSync` menjalankan `clearBagGear()` sebelum item baru; native `clearBagGearNative` = getBagCount ->
  getGearInfoFromBag -> removeGearInfoFromBag per elemen (tiap item dibungkus runGuarded). Hasil log: `OK|removed=N;failed=M;faulted=K`.
- Perlengkapan yang dipakai hero tersimpan terpisah (getHeroGearInfo), jadi tidak ikut terhapus — ASUMSI dari nama simbol, belum diuji.
- Urutan deploy: TS game-admin v1_3_2, TS player v1_3_2, admin v1_3_2, build APK. BELUM DIKOMPILASI/DIUJI (TS & HTML hanya cek sintaks).
- Item rusak yang membuat Perlengkapan crash mungkin gagal dihapus (failed>0): removeGearInfoFromBag bisa menabrak item kosong; bila begitu, hasilnya terlihat di log.
