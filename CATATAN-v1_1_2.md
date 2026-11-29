# Kingdom In Chaos DTP — v1.1.2 (basis: admin v1_0_9, SQL v1_1_0, function admin v1_1_0, function player v1_1_1, perbaikan v1_1_1)

## Yang berubah
1. **Hapus Akun Pemain** (admin → tabel pemain, tombol merah "Hapus Akun").
   - Dialog konfirmasi: ketik ulang ID pemain + alasan wajib.
   - Aksi `delete_google_player` di function game-admin → RPC SQL `admin_delete_google_player` (satu transaksi).
   - Semua tabel pemain `on delete cascade`: surat, saldo, kredensial, klaim, tiket Bos Dunia ikut terhapus. Log aktivitas tetap ada (identitas pemain disimpan di kolom details).
   - Sesi game pemain tersebut otomatis ditolak function player (401 "Akun tidak ditemukan").
2. **Item peralatan di Surat** (halaman Surat).
   - Pemilih: bagian → cari nama → kualitas (Kuning/Merah) → jumlah. Katalog 556 item (nama Indonesia) dari gear.xml + id.xml.
   - Jubah/Kalung/Cincin: kualitas otomatis dari level syarat (56–76 = kuning, 77+ = merah) → 63 + 42 item.
   - Disimpan di `reward_config.gear = [{index, quality, count}]` (maks. 10 jenis, jumlah 1–99). Divalidasi di function admin DAN di fungsi SQL klaim.
   - `pullRewards` (function player) sekarang juga mengklaim surat yang hanya berisi gear.
   - APK: jurnal `NativeGameRuntimeSync` menulis `gear_done` per unit, jadi retry tidak menggandakan item. Saldo dan gear dicatat terpisah (`wallet_done`).
   - Native: fungsi JNI baru `addGearNative` (game_runtime_bridge.cpp) memanggil `GameDataManager::generatingGearByIndex` + `UserDataManager::addGearInfoToBag`.
3. **Bug panel Maintenance muncul di layar login**: `#shell{display:flex}` mengalahkan `.hide{display:none}` (spesifisitas id). Diperbaiki dengan `#shell.hide,.page.hide{display:none!important}`.

## Urutan pasang
1. Jalankan `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_2.sql` di Supabase (aman diulang).
2. Deploy `...game-admin-function-v1_1_2.ts` dan `...player-function-v1_1_2.ts`.
3. Unggah `kingdom-in-chaos-dtp-admin-v1_1_2.html`.
4. Salin folder `dtp/` ke proyek (menimpa 2 file Java + game_runtime_bridge.cpp), build APK.

## Analisis celah — JUJUR, belum terverifikasi
- **Native belum diuji di perangkat.** Tanda tangan fungsi diambil dari disassembly (sret di r0, this di r1, index r2, kualitas r3, bool di stack). Dibungkus `runGuarded`: bila salah, hasilnya `GEAR_GENERATE_FAULTED`, bukan crash. Nama simbol yang di-`dlsym` (`_ZN15GameDataManager21generatingGearByIndexEi15GearQualityTypeb`, `_ZN15UserDataManager16addGearInfoToBagERK8GearInfo`, `_ZN15GameDataManager11getInstanceEv`) disusun dari simbol demangled; kalau tidak diekspor, hasilnya `GAME_SYMBOL_MISSING`. Cek `adb logcat -s` dan nilai pref `native_mail_last_result`.
- **Kualitas 4 = kuning, 5 = merah hanyalah asumsi** dari pola data, belum dicek ke aset bingkai. Cek di game setelah item pertama masuk; kalau terbalik, tukar nilai di option "Kualitas" dan di `q` katalog.
- Tas penuh → hasil `BAG_FULL`, item dicoba lagi nanti (tidak hilang, tidak ganda).
- SQL, TS, HTML hanya dicek sintaksnya (node/g++ stub); belum dijalankan terhadap Supabase sungguhan. Java belum dikompilasi (tidak ada javac/Android SDK di sini).
- `Realtime: CHANNEL_ERROR` di admin BELUM diselidiki.
