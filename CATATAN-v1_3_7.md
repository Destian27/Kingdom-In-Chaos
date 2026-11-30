# v1.3.7 — Item #679 "belum masuk tas: BAG_VERIFY_FAILED|before=40;after=40"

Hanya APK yang berubah (native C++). SQL, TS, dan admin TIDAK berubah.

## Penyebab (terbukti dari bongkaran libgame.so armeabi-v7a, bukan tebakan)
1. `UserDataManager::getBagCount()` (0x2e1848) BUKAN jumlah item. Isinya hanya menghitung
   `20 x (halaman terbuka) + 5 x (tambahan)` dari tiga nilai UserData (ID 0x20/0x21/0x22). Pada akun ini hasilnya selalu 40
   (2 halaman terbuka x 20 slot), tidak peduli berapa isi tas.
2. Verifikasi v1.3.4–v1.3.6 membandingkan `getBagCount()` sebelum dan sesudah `addGearInfoToBag`. Karena nilainya kapasitas,
   `after` selalu sama dengan `before` -> SELALU dilaporkan `BAG_VERIFY_FAILED|before=40;after=40`.
3. `addGearInfoToBag` (0x2e1958) sebenarnya mengembalikan 1 hanya setelah menulis item ke slot kosong (jalur sukses `movs r0,#1`),
   dan 0 bila tidak ada slot kosong (`movs r0,#0`). Jadi item SUDAH masuk, tetapi Java menganggap gagal, tidak menaikkan
   `gear_done`, dan mengulang kirim tiap 5 detik. Akibatnya item bisa masuk berkali-kali sampai tas penuh.

## Perubahan
1. `addToBagBody`: verifikasi berbasis `getBagCount` dihapus; hasil `addGearInfoToBag` dipakai apa adanya.
2. `addGearNative`: verifikasi baru memakai isi tas NYATA lewat pembaca asli `getGearInfoFromBag` (tanpa saringan perisai;
   jumlah item = (end-begin)/24). Item dianggap masuk bila jumlah item bertambah ATAU jumlah item dengan kode yang sama bertambah.
   - `OK|gear=..;q=..;items=A>B` : terverifikasi.
   - `OK|gear=..;q=..;items=unverified` : pembacaan tas tidak tersedia, kembalian game (1) dipercaya.
   - `BAG_FULL|gear_not_added` : tidak ada slot kosong (tas penuh).
   - `BAG_VERIFY_FAILED|items=A>B;same=C>D` : sekarang hanya muncul bila isi tas benar-benar tidak bertambah.
3. Versi APK 1.3.7 (versionCode 137). Tes: `tests/test_v1_3_7_bag_verify.py`.

## Yang perlu kamu tahu
- Item #679 kemungkinan besar sudah masuk (bisa berkali-kali) di akun DESTIAN sebelum perbaikan ini. Cek tab Perlengkapan;
  duplikat bisa dijual manual. Jika tas penuh (40 slot terisi), item baru tetap tidak bisa masuk sampai ada slot kosong atau
  halaman tas dibuka (toast `BAG_FULL`).
- `clearBagGearNative` dan `purgeInvalidBagGearNative` memakai `getBagCount` dengan cara yang salah untuk menghitung ukuran elemen
  (kesalahan yang sama). TIDAK diubah di versi ini karena keduanya menghapus item dan belum diuji di perangkat.

## BELUM DIUJI (jujur)
- Tidak ada Android NDK/SDK di sini: C++ hanya dicek sintaks (g++ + stub JNI) dan dicocokkan statis dengan libgame.so;
  APK TIDAK dibangun dan TIDAK dijalankan di perangkat. Build ulang APK dengan `build_apk.py` / `build_dtp.py` di komputermu.

## Tambahan Java
`NativeGameRuntimeSync`: bila tas penuh (`BAG_FULL`) kini muncul Toast jelas. Sebelumnya diam, sehingga terlihat seperti item "tidak masuk" tanpa alasan. Item tetap dicoba ulang otomatis begitu ada slot kosong.
