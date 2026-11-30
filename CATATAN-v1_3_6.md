# v1.3.6 — Perisai Perlengkapan (klik Perlengkapan tidak boleh crash / lag) + item Universal masuk

Hanya APK yang berubah (native C++ + sedikit Java). SQL, TS, dan admin TIDAK berubah (tetap v1_3_3 / v1_3_3 / v1_3_2).

## Gap analysis (jujur) — yang ditemukan sebelum memperbaiki
Semua ini diperiksa langsung pada `libgame.so` (armeabi-v7a) dan `gear.xml` yang didekompres, bukan dari tebakan nama:

1. **BUG NYATA (v1.1.2 s/d v1.3.5): nama simbol `getIntFromGearInfo` salah hitung huruf** (`17` seharusnya `18`).
   `dlsym` selalu NULL, jadi: cek "item kosong" tidak pernah jalan, `purgeInvalidBagGearNative` selalu
   `GAME_SYMBOL_MISSING` (tas rusak TIDAK PERNAH dibersihkan walau v1.3.4/v1.3.5 menyatakan begitu), dan jembatan Pesan mati.
   Tes baru memeriksa SEMUA 34 simbol `dlsym` terhadap tabel simbol `libgame.so`; hanya satu ini yang salah.
2. **Titik crash terbukti**: `CompareGearByPart` = `map[a.index]` lalu membaca `data+4`. Bila map tidak punya `GearData`
   untuk `index` item di tas, hasilnya NULL dan menabrak alamat `0x4` — persis laporan crash `showBagGears -> SortGearInfos -> CompareGearByPart`.
3. **Item #679/#680/#681 memang ada di data game** (`gear.xml`: cloak_111 / necklace_114 / ring_114, skill 57, `onlyGift=1`,
   struktur sama persis dengan #561–#563 yang asli; ikon PNG ada; nama ada di `id.xml`/`us.xml`). Catatan v1.2.6 menulis
   "belum terverifikasi" — sekarang terverifikasi.
4. **Masih BELUM terbukti**: item mana yang membuat `GearData` kosong di tas pemain, dan kenapa. Tanpa perangkat, itu tidak bisa
   dipastikan. Karena itu perbaikan dipasang DI TITIK CRASH, bukan menebak sumbernya.
5. **Lag**: penyebab pastinya belum terbukti. Yang ditemukan: bila item belum bisa masuk (tas penuh / game belum siap), `reconcileClaimedMail`
   (tiap 1 dtk) mengulang generate + uji + tambah di thread GL tiap detik. Itu sekarang diberi jeda 5 dtk.

## Perubahan
1. `game_runtime_bridge.cpp`: simbol dibetulkan (`18getIntFromGearInfo`).
2. **Perisai**: hook `UserDataManager::getGearInfoFromBag` dan `SortGearInfos`. Item yang gagal uji crash (CompareGearByPart,
   CompareGear, CompareGearByRequiredLevel, CompareGearBySkill, semua di dalam `runGuarded`) DISARING dari daftar yang dilihat UI,
   jadi Perlengkapan tidak bisa menabrak NULL walau ada item rusak. Data tas asli tidak diubah oleh hook.
   Hook dipasang HANYA bila: 8 byte awal fungsi persis sama dengan hasil bedah, alamat rata 4 byte, dan uji kontrol lolos.
3. **Uji kontrol**: item indeks 1 kualitas 0 (pasti ada) harus lolos uji. Bila tidak, probe dianggap tidak andal dan perisai +
   pembersih tidak bertindak (mencegah probe yang salah menghapus perlengkapan sehat).
4. **Pembersih tas** (`purgeInvalidBagGearNative`) sekarang benar-benar jalan; membaca tas lewat pembaca ASLI (tanpa saringan),
   dua tahap (tandai dulu, baru hapus), dan **katup pengaman**: bila >50% tas (min. 4 item) dianggap rusak, tidak ada yang dihapus
   (`PURGE_ABORTED|too_many_bad`, tampil sebagai Toast).
5. `addGearNative`: tunda (bukan "ditolak") bila uji kontrol belum selesai, supaya unit hadiah tidak hilang; indeks hasil generate harus
   sama dengan indeks yang diminta. Setelah 6 kali uji kontrol gagal, item tetap dimasukkan tanpa uji crash (perisai tidak aktif).
6. Java `NativeGameRuntimeSync`: jeda 5 dtk setelah item gagal masuk; Toast bila pembersihan dibatalkan.
7. Versi APK 1.3.6 (versionCode 136). Skrip patch: `tools/patch_v1_3_6.py` + `tools/patch2_v1_3_6.py` (dijalankan terhadap v1.3.5).

## Cara uji di perangkat
1. Pasang APK 1.3.6, buka game, tunggu ±10–20 dtk di menu utama (perisai terpasang saat siklus pembersihan pertama).
2. Admin > Surat: kirim 1 Cincin Universal Merah. Titik merah di Perlengkapan muncul, lalu buka Perlengkapan.
3. Bila muncul Toast `Item #681 ditolak: GEAR_INVALID|...` -> kirim screenshot Toast itu (isi `okq=` dan `info=` menentukan langkah berikutnya).
4. Bila muncul Toast `Perlengkapan dibersihkan: OK|scanned=..;bad=..;removed=..` -> ada item rusak lama yang dibuang (ini yang diharapkan sekali saja).
5. Hasil terakhir tersimpan di pref `native_bag_purge_last_result` / `native_mail_last_result`; `hook=3` = kedua hook aktif, `hook=0` = tidak terpasang.

## BELUM DIUJI (jujur)
- Java tidak dikompilasi (tidak ada javac/Android SDK). C++ dicek sintaks (g++ + stub JNI) dan logika saringan + pelindung SIGSEGV
  diuji di host x86 (item rusak terbuang, urutan dan data item sehat utuh). Pemasangan hook ARM Thumb TIDAK bisa diuji di sini.
- Perisai menyembunyikan item rusak; bila item Universal sendiri yang gagal uji, ia tidak akan tampil dan Toast `GEAR_INVALID` yang menjelaskan alasannya.
- Pembersih bisa menghapus item yang gagal uji tetapi sebenarnya "sehat" bila probe salah pada kasus tertentu; katup pengaman + uji kontrol membatasi risikonya, tidak menghilangkannya.
