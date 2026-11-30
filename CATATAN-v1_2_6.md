# v1.2.6 — Cincin / Kalung / Jubah Universal masuk ke panel "Pesan" game (realtime)

## Penggabungan
Dasar `v1.2.3` + patch APK `v1.2.5` (MailBoxDialog, chip Surat, `addNotice`, poll 1 detik) + TS `v1.2.4`
(player + game-admin) digabung jadi satu proyek. SQL GABUNGAN tidak berubah (`v1_2_3`, disalin sebagai `v1_2_6`).

## Penyebab "item universal tidak pernah masuk"
1. **Admin tidak punya item-nya.** Katalog admin (hasil parse gear.xml) melompat dari #678 ke #682, jadi
   Jubah Universal #679, Kalung Universal #680, Cincin Universal #681 tidak pernah muncul di pemilih → mustahil dikirim.
2. **Item masuk lewat jalur salah.** Item hanya diproses setelah pemain menekan Klaim di kotak Surat buatan APK,
   lalu dimasukkan diam-diam ke tas. Panel "Pesan" bawaan game tetap kosong.

## Perubahan
- `kingdom-in-chaos-dtp-admin-v1_2_6.html` (+ `admin.html`): tambah #679/#680/#681 (kualitas dipilih admin: Kuning/Merah).
- `kingdom-in-chaos-dtp-player-function-v1_2_6.ts`: surat yang berisi item peralatan diklaim server otomatis
  (atomik, sekali, RPC yang sama). Surat tanpa item tetap manual lewat tombol Klaim. Ubah `AUTO_CLAIM_GEAR_MAIL=false` untuk mematikan.
- `kingdom-in-chaos-dtp-game-admin-function-v1_2_6.ts`: isi sama dengan v1_2_4 (hanya diganti nama).
- `game_runtime_bridge.cpp`: fungsi baru `addGearNoticeNative` → membuat entri hadiah di `NoticesManager` (tipe notice 4,
  jenis hadiah 6 = item, nilai = int dari `UserDataManager::getIntFromGearInfo`). Pemain menekan Klaim bawaan game
  (`ClaimUserBonus` → `addGearInfoToBag`).
- `NativeGameRuntimeBridge.java`: `addGearNotice(index, quality)`.
- `NativeGameRuntimeSync.java`: item dikirim ke Pesan per unit (jurnal `gear_done` anti-ganda tetap). Jika jembatan Pesan
  tidak tersedia (`GAME_SYMBOL_MISSING` / `NOTICE_FAULTED`), otomatis jatuh ke jalur lama langsung ke tas.

## Urutan pasang
1. (SQL tidak berubah) — jalankan `...SQL-GABUNGAN-v1_2_6.sql` hanya bila v1_2_3 belum pernah dijalankan.
2. Deploy TS player `v1_2_6` dan TS game-admin `v1_2_6`.
3. Pasang admin `v1_2_6`, build APK 1.2.6.

## BELUM DIUJI (jujur)
- Java tidak dikompilasi (tidak ada javac/Android SDK); C++ hanya dicek sintaks dengan stub JNI; HTML/TS hanya cek sintaks.
- **Angka jenis hadiah `6` = item** diambil dari pola percabangan disassembly `UINoticesLayer::initNotices/onClaim`,
  bukan dari data. Uji: kirim 1 Cincin Universal → buka Pesan. Jika ikon/hadiah salah, tekan lama tombol **Surat**
  (dialog uji) dan coba spec `4,<jenis>,<int>`; log `adb logcat -s` + pref `native_mail_last_result` menunjukkan hasilnya.
- **Apakah #679–#681 ada di data game** belum terverifikasi: gear.xml terenkripsi di sini, hanya nama Indonesia di id.xml yang
  terbaca. Jika tidak ada, hasilnya `GEAR_GENERATE_FAULTED` (bukan crash) dan item ditahan di jurnal.
- Panel Pesan yang **sedang terbuka** tidak menyegarkan diri; entri baru terlihat saat panel dibuka lagi (daftar dibangun di `initNotices`).
