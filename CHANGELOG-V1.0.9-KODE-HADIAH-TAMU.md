# CHANGELOG — v1.0.9 Kode Hadiah tanpa login + Kristal/Koin benar-benar masuk ke game

## 1. Kode Hadiah boleh TANPA login
- Sebelumnya tombol "Oke" di dialog Kode Hadiah menolak pemain yang belum masuk ("Masuk dulu...").
- Sekarang: belum masuk -> klaim **tamu** (aksi baru `redeem_code_guest`, dicatat per perangkat dengan `device_id`
  acak). Sudah masuk -> klaim **akun** (`redeem_code`), tersimpan permanen di server.
- Begitu perangkat itu Masuk/Daftar, semua klaim tamu perangkat tersebut otomatis **berpindah ke akun**
  (`game_attach_guest_claims`, dipanggil di aksi `login`/`register`). Mata Event dari klaim tamu dikreditkan ke akun
  saat itu (Koin/Kristal/Goblin sudah masuk ke game saat menukar).
- Anti-ganda: satu perangkat satu kali per kode (termasuk klaim akun dari perangkat itu), satu akun satu kali per kode.
  Kuota `max_uses` kode tetap berlaku untuk semua klaim (tamu + akun).
- Admin: bagian Kode Hadiah punya tabel baru **Riwayat klaim** (waktu, kode, pemain/Tamu, hadiah, status). Aksi admin
  baru `list_reward_code_claims`.

## 2. Kenapa Kristal/Koin tidak benar-benar masuk (akar masalah, dari disassembly libgame.so)
- Jembatan native membaca saldo lewat `LevelManager::getCoin()/getCrystal()`. Ternyata itu **perolehan di dalam level**
  (nilai float dikali pengganda, dibaca sebagai int) — selalu 0 di luar level, bukan saldo dompet.
- Layar Koin/Kristal membaca `UserDataManager::getGlobalInfo(19/20/21)`; itulah saldo asli yang diubah
  `IncreaseCoin/IncreaseCrystal/IncreaseGoblinCoin`.
- Akibatnya: hadiah ditambahkan, lalu verifikasi membaca nilai yang salah -> "tidak cocok" -> dicoba lagi berulang
  (risiko hadiah dobel) dan hasil tidak pernah ditandai selesai; saldo yang dilaporkan ke admin juga salah.
- `IncreaseCoin/IncreaseCrystal` asli **tidak** memberi tahu UI; game asli memanggil notifikasi `"DHOnBank"` sendiri
  setelah memberi hadiah (mis. `UIMallLayer::onHttpResponse`). Kode lama tidak melakukannya, jadi angka di layar
  tidak ikut berubah walau saldo sudah bertambah.
- Perbaikan (`dtp/native/game_runtime_bridge.cpp`): saldo dibaca dari `getGlobalInfo(19/20/21)` (tetap dalam pelindung
  SIGSEGV), verifikasi memakai nilai yang benar, lalu `CCNotificationCenter::postNotification("DHOnBank")` agar bar
  Koin/Kristal menyegarkan diri. Sumber hadiah kode memakai DataSourcesType 19 (sama seperti game asli untuk kode promo).
  Berlaku juga untuk hadiah Surat admin dan perubahan saldo oleh admin.

## Urutan pasang
1. Supabase SQL Editor: jalankan `kingdom-in-chaos-dtp-SQL-v1_0_9-kode-hadiah-tamu.sql`
   (instal baru: `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_0_9.sql`). Aman diulang.
2. Deploy `kingdom-in-chaos-dtp-player-function-v1_0_9.ts` (function **google-player**) dan
   `kingdom-in-chaos-dtp-game-admin-function-v1_0_9.ts` (function **game-admin**).
3. Upload `kingdom-in-chaos-dtp-admin-v1_0_9.html` ke hosting admin.
4. Build APK ulang (Java + C++ berubah): output `KingdomInChaosDTP-v1.0.9.apk` (versionCode 109).

## Belum diuji (jujur)
- Belum dibuild dan belum dites di HP; Java tidak dikompilasi di sini (tidak ada javac/Android SDK). C++ hanya lolos
  cek sintaks (g++ -fsyntax-only dengan jni.h tiruan). Tes statis proyek: 118 lulus.
- Nama simbol dan notifikasi dicocokkan dengan libgame.so (readelf + disassembly), tetapi perilaku di perangkat belum dicoba.
- SQL/Edge Function belum dijalankan ke Supabase dari sini.
- Keterbatasan klaim tamu: ID perangkat hilang bila data aplikasi dihapus/instal ulang, sehingga kode yang sama bisa
  dipakai lagi sebagai tamu (dibatasi oleh `max_uses` kode). Dialog "Masukkan kode promo" bawaan game tetap terbuka
  setelah "Oke"; hasilnya muncul sebagai dialog Android di atasnya.
