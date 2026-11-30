# v1.3.5 — Perlengkapan crash / game keluar sendiri (lanjutan v1.3.4)

Hanya APK yang berubah (SQL, TS, admin tetap). Mengganti catatan v1.3.4 (isinya tetap berlaku: tombol Surat dihapus, item langsung ke tas).

## Dugaan penyebab (BELUM terbukti di perangkat)
Crash: UIArmoryLayer::showBagGears -> SortGearInfos -> CompareGearByPart, null pointer. Itu terjadi bila ada GearInfo di tas yang
pointer datanya (GearData*) kosong. Guard lama `getIntFromGearInfo != 0` TIDAK menangkapnya (int dihitung dari field, bukan dari pointer),
sehingga item rusak tetap masuk tas dan Perlengkapan crash saat dibuka.

## Perubahan
1. `addGearNative`: item hasil generatingGearByIndex diuji dulu lewat jalur crash asli (CompareGearByPart, CompareGear,
   CompareGearByRequiredLevel, CompareGearBySkill dengan item yang sama, di dalam runGuarded). Hanya yang lolos masuk tas.
   Coba isNew=true lalu isNew=false. Bila gagal: `GEAR_INVALID|crash_probe_failed;idx=..;q=..;okq=0x..;info=<hex>`
   (okq = bitmask kualitas 0..5 yang menghasilkan item layak; info = 32 byte GearInfo, pointer kosong = 00000000).
2. `purgeInvalidBagGearNative`: tiap item di tas diuji dengan uji yang sama; yang gagal (atau int = 0) dibuang.
3. `NativeGameRuntimeSync.keepBagClean`: pembersihan tas tiap ~8 dtk selama game di depan (dipanggil dari DtpApp), tidak lagi
   menunggu ada surat. Bila ada yang dibuang, muncul Toast `Perlengkapan dibersihkan: OK|scanned=..;bad=..;removed=..`.
4. Toast kode hasil di layar bila item ditolak / tidak bisa masuk tas (untuk screenshot).

## Uji
Kirim 1 Cincin Universal dari admin. Bila muncul Toast "Item #681 ditolak: GEAR_INVALID|crash_probe_failed;...okq=0x..;info=...",
kirim screenshot-nya: itu menunjukkan apakah item Universal memang tidak bisa dibuat lewat generatingGearByIndex (perlu jalur lain).

## BELUM DIUJI
Java tidak dikompilasi (tanpa Android SDK); C++ hanya dicek sintaks dengan stub JNI. Uji crash memakai fungsi bebas yang diekspor
libgame.so (nama simbol tercantum di .cpp). Risiko: item normal yang gagal uji karena alasan lain ikut terbuang dari tas.
