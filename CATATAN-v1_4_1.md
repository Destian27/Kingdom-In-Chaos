# v1.4.1 - Surat admin -> panel Pesan game (langsung & bisa diklaim), status dapat dipercaya

## Alur (tidak berubah, hanya dibuat jujur)
Admin tekan "Kirim Surat ke Kotak Surat Pemain" -> server mengklaim otomatis surat berisi item -> APK menarik tiap ~1 dtk ->
tiap item ditulis ke daftar Pesan bawaan game (NoticesManager::addNotices) -> pemain membuka panel Pesan dan menekan Klaim.
Saldo (Koin/Kristal/Goblin/Mata Event/Daging) tetap masuk otomatis ke saldo, TIDAK lewat Pesan.

## Yang diperbaiki
1. Native (game_runtime_bridge.cpp, addGearNotice): sebelum menulis ke Pesan, int item dibaca-balik dengan
   UserDataManager::getGearInfoFromInt dan id item + id skill harus sama (ini yang divalidasi addNotices; bila tidak sama addNotices
   KELUAR TANPA MENYIMPAN). Hasil: GEAR_INVALID|int_roundtrip_mismatch. Setelah addNotices, NoticesManager::isNoticesEmpty()
   (= pickAllNotices(vec,1) kosong, terbukti dari disassembly) dibaca: kosong sebelum DAN sesudah -> NOTICE_NOT_STORED.
2. Java (NativeGameRuntimeSync): NOTICE_NOT_STORED diulang maks. 3x lalu dianggap ditolak. Unit yang ditolak dihitung (gear_rejected) dan
   laporan akhir surat = "item_rejected" (bukan "delivered" untuk semua). Laporan AKHIR (delivered/item_rejected) tidak lagi kena
   jeda 15 dtk (dulu "deferred" lalu "delivered" <15 dtk membuat laporan akhir terbuang -> admin selamanya "Tertunda") dan dicoba
   sampai 4x (0/2/5/10 dtk).
3. Server google-player: report_mail_delivery menyiarkan resource "mail_delivery" ke dashboard admin.
4. Admin: Riwayat Surat dimuat ulang senyap saat siaran itu datang (Status berubah sendiri). Teks "sekitar 20 detik" -> "biasanya
   dalam beberapa detik" (aslinya penarikan tiap 1 dtk). Pesan sukses kirim menjelaskan "tutup lalu buka lagi panel Pesan".
5. versionName 1.4.1 / versionCode 141 (apktool.yml) - laporan APK di Riwayat Surat menampilkan "APK 1.4.1".

## Deploy
1. SQL: TIDAK berubah (tetap v1_4_0).  2. Deploy fungsi google-player = kingdom-in-chaos-dtp-player-function-v1_4_1.ts.
3. game-admin: tidak ada perubahan logika (v1_4_1 hanya nomor/komentar; tidak wajib deploy ulang).  4. Ganti admin.html = admin v1_4_1.
5. Bangun APK 1.4.1 (build-apk.yml) dan pasang. Tanpa APK baru, hanya perbaikan teks admin + siaran yang berlaku.

## Cara tes (surat BARU)
Kirim surat berisi 1 item -> game online -> tunggu toast -> TUTUP lalu BUKA panel Pesan -> Klaim -> cek Perlengkapan.
Lihat Status di Riwayat Surat: "✓ Masuk Pesan game" / "✗ Item ditolak game" (+kode) / "… Tertunda" (+kode).

## BELUM DIUJI / batas
- Tidak ada perangkat dan APK belum dibangun. C++ lolos cek sintaks (stub JNI); Java TIDAK bisa dikompilasi di lingkungan ini
  (tidak ada javac) - hanya ditinjau manual; TS lolos cek sintaks; tes python proyek lolos (26, 2 dilewati).
- Panel Pesan tidak menyegarkan diri bila sedang terbuka saat item masuk (daftar dibaca sekali di initNotices). Belum ada perbaikan.
- Hadiah non-item lewat Pesan: arti "jenis hadiah" selain 6 (item) belum dipetakan.
- Panggilan getGearInfoFromInt memakai konvensi ARM (r0=hasil, r1=this, r2=int) seperti terbaca di disassembly addNotices; belum diuji.
