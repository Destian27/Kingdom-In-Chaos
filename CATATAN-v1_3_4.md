# v1.3.4 — Item Universal langsung ke Perlengkapan, tombol "Surat" dihapus, perbaikan bug Perlengkapan

Hanya APK yang berubah. SQL, TS player/game-admin, dan admin tetap v1_3_3 / v1_3_2 (TIDAK perlu deploy ulang).

## 1. Tombol "Surat" (ungu di layar judul/lobi) dihapus
- `GameOnlineOverlay.addMailboxChip` sekarang hanya MEMBUANG chip lama; chip "Akun: <nama>" tetap ada.
- Surat/hadiah admin tetap masuk otomatis (server mengklaim surat berisi item, APK menarik klaim tiap detik).

## 2. Item dari server LANGSUNG tersimpan ke Perlengkapan (tas)
- `NativeGameRuntimeSync`: jalur utama = `addGear` (generatingGearByIndex + addGearInfoToBag). Jalur panel "Pesan"
  (`addGearNotice`, perlu menekan Klaim) tidak dipakai lagi.
- Native `addGearNative` kini MEMVERIFIKASI isi tas (`getBagCount`) bertambah tepat 1. Hasil sukses: `OK|gear=679;q=4;bag=12>13`.
  Bila addGearInfoToBag "berhasil" tetapi isi tas tidak bertambah: `BAG_VERIFY_FAILED|before=..;after=..` -> jurnal TIDAK
  ditandai selesai, dicoba lagi (tidak menggandakan item karena isi tas tidak berubah).
- Item kosong (getIntFromGearInfo = 0) tetap ditolak sebelum masuk tas (`GEAR_INVALID`).

## 3. Bug Perlengkapan (crash CompareGearByPart akibat item kosong di tas)
- Fungsi baru `purgeInvalidBagGearNative`: memindai tas, hanya item yang terbukti kosong (int = 0 atau pembacaannya crash,
  dibungkus runGuarded) yang dihapus. Dijalankan sekali per sesi sebelum item baru masuk. Hasil di pref `native_bag_purge_last_result`.
- Data game dicek: gear.xml (didekripsi) memuat #679 (cloak_111), #680 (necklace_114), #681 (ring_114), skill 57, onlyGift=1,
  di grup back/necklace/ring yang sama dengan item normal, tanpa batas vocation -> struktur datanya normal.

## BELUM DIUJI (jujur)
- Java tidak dikompilasi (tidak ada javac/Android SDK); C++ hanya dicek sintaks dengan stub JNI.
- Penyebab pasti item kosong di tas tidak bisa dibuktikan tanpa menjalankan game / disassembler ARM; patch ini mencegah item
  kosong masuk, memverifikasi penyimpanan, dan membersihkan sisa lama. Uji: kirim 1 Cincin Universal -> buka Perlengkapan.
  Cek `adb logcat -s KIC-NativeSync` dan pref `native_mail_last_result`.
- Item kosong yang sudah ada dihapus lewat getGearInfoFromBag/removeGearInfoFromBag (tanda tangan dari nama simbol).
- Build: `python build_dtp.py` (APK 1.3.4).
