# v1.4.6 - Item Surat (Cincin/Kalung/Jubah Universal) harus 100% sampai ke pemain

## Laporan
Admin menekan **Kirim Surat ke Kotak Surat Pemain** (Jubah/Kalung/Cincin Universal Merah x1). Game berbunyi, tetapi panel **Pesan** tetap kosong.

## Analisis celah (jujur: apa yang terbukti, apa yang belum)
**Terbukti dari bongkaran libgame.so (bukan tebakan):**
- Bunyi/titik pemberitahuan = `NoticesManager::addNotices` memposting "DHNoticesIsEmpty" **setelah** validasi item lolos. Jadi pemanggilan sampai ke game; yang tidak terbukti adalah entri benar-benar tampil di panel.
- Panel membaca dengan `pickAllNotices(vec, 100)` dari kunci yang sama dengan `addNotices`. Tidak ada kode Bos Dunia yang menghapus entri ini (`removeWorldBossNotices` memakai kunci dan format "%d:" yang berbeda). Penyebab "terhapus oleh Bos Dunia" sudah saya periksa dan **gugur**.
- Server (SQL v1_4_3, `pull_rewards` v1_4_5) membawa `gear` apa adanya ke APK. Tidak ditemukan bug di sisi server.
- Uji "tersimpan" v1.4.1 hanya memakai `isNoticesEmpty()` = "adakah entri APA PUN". Itu tidak membuktikan entri ITEM ini tersimpan (tes host v1.4.6 skenario 3 memperagakan celahnya).

**BELUM terbukti (tidak ada perangkat/log di sini):** kenapa persisnya entri tidak tampil di HP Anda. Karena itu v1.4.6 **tidak menebak penyebab**; ia membuat hasilnya terjamin dan terlihat.

Catatan dari tangkapan layar: setelah kirim sukses, admin mengosongkan form (isi surat, alasan, daftar item). Tangkapan layar admin (21:14:58) masih berisi semuanya dan lebih baru daripada tangkapan layar game (21:14:01 / 21:14:11). Jadi pastikan lewat **Riwayat Surat** surat mana yang sebenarnya terkirim dan berstatus apa.

## Perubahan
1. **Baca-balik ISI panel Pesan** (C++): sebelum dan sesudah `addNotices`, panggil `pickAllNotices(vec, 100)` (fungsi yang sama dengan penggambar panel), hitung entri yang cocok persis (tipe 4, jenis 6, nilai = int item). Sukses hanya bila jumlah cocok **bertambah**. Hasil memuat bukti: `verified=0>1;total=2>3;skill=..;int=..`. Bila tidak bertambah: `NOTICE_NOT_STORED|...;idx=;skill=;int=;total=a>b;same=c>d`.
2. **Cadangan ke TAS** (Java): dua kali berturut-turut terbukti Pesan tidak menampung -> item langsung masuk tas lewat `addGear` (jalur yang sudah terverifikasi isi tas sejak v1.3.7). Anti-ganda terjamin: entri Pesan terbukti tidak ada, jadi item tidak bisa ada di Pesan **dan** tas. Item hanya "ditolak" bila item itu sendiri tidak valid (GEAR_INVALID) di tas juga.
3. **Laporan lebih rinci ke admin**: saat surat diterima APK -> "Tertunda: APK menerima surat" (admin kini bisa membedakan *belum sampai APK* vs *sampai tapi belum masuk*). Laporan akhir memuat hasil ITEM (bukan hasil dompet seperti sebelumnya) + `TAS_CADANGAN=n/N` bila memakai cadangan. Admin menampilkan label "Masuk TAS Perlengkapan (cadangan; panel Pesan menolak)".

## Deploy
1. SQL: tidak berubah (v1_4_3).
2. game-admin: tidak berubah (v1_4_5). google-player: tidak berubah (v1_4_5).
3. Admin: pasang `kingdom-in-chaos-dtp-admin-v1_4_6.html` (sama dengan admin.html).
4. **APK wajib dibangun ulang**: versionName 1.4.6 / versionCode 146. Tanpa APK baru tidak ada yang berubah di game.

## Cara memastikan di HP
Kirim surat uji, tunggu ~10 detik, lihat **Riwayat Surat**:
- `✓ Masuk Pesan game` + `verified=0>1` = entri terbukti ada di panel; buka panel Pesan.
- `✓ Masuk TAS Perlengkapan (cadangan...)` = Pesan menolak di perangkat itu; item sudah di tas (buka Perlengkapan). Salin kode `NOTICE_NOT_STORED|...` yang tampil: itu bukti untuk memperbaiki Pesan dengan benar.
- Tidak ada laporan sama sekali = surat belum sampai APK (APK lama, game belum dibuka, atau akun beda).

## BELUM DIUJI / batas
- Java dan C++ tidak bisa dibangun penuh di sini (tanpa Android SDK/NDK). C++: kompilasi sintaks + **tes host** logika baca-balik dengan game tiruan (6 skenario lolos). Java: sintaks diperiksa; nama variabel baru terselesaikan; belum dijalankan.
- Tes lama `test_versi_13x` dan `test_salinan_deploy_sinkron` sudah gagal di basis v1.4.5 (menguji nomor versi lama); tidak diubah. 
- Cadangan tas memakai `addGear`; bila tas penuh, item tertunda dan diulang (tidak hilang). 
