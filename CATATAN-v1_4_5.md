# v1.4.5 - Edit Level Pemain (admin: isi Level -> Simpan Sekarang)

## Fitur
Di dashboard admin, halaman Pemain, tiap baris punya tombol **Edit Level**. Admin mengisi Level (1-90) dan alasan, lalu menekan
**Simpan Sekarang**. Level SEMUA hero yang sudah dimiliki pemain berubah ke level itu. Damage, Darah, dan Armor hero ikut berubah
karena game menghitungnya dari level (GameDataManager::getHeroAttribute = dasar + level tersimpan x pertambahan per level).

## Cara kerja (memakai jalur surat perintah yang sudah ada, seperti clear_gear)
1. admin.html -> aksi `set_player_level` (game-admin v1_4_5) -> surat khusus `reward_config = { set_level: N }`.
2. google-player v1_4_5: surat itu diklaim otomatis saat game pemain online (pull_rewards), sama seperti `clear_gear`.
3. APK 1.4.5 (NativeGameRuntimeSync) menjalankan `NativeGameRuntimeBridge.setAllHeroLevel(N)` di thread GL
   -> `setAllHeroLevelNative` (game_runtime_bridge.cpp): untuk tiap hero yang `isHeroUnlock`, EXP = 0 dan level tersimpan = N-1,
   lalu dibaca ulang untuk verifikasi. Hasil dilaporkan ke admin (Riwayat Surat: "Level diterapkan di game" / "Tertunda" / "ditolak").
4. Dua kali Simpan beruntun: hanya perintah terbaru yang berlaku (perintah lama dilewati).

## Temuan dari libgame.so (bukan tebakan)
- UserDataType 38 = level hero tersimpan, 37 = EXP hero. Layar menampilkan level = tersimpan + 1.
- Batas game `hero_max_level` = 89 tersimpan, jadi layar maksimal **Level 90**.
- Hanya hero yang sudah dimiliki (`UserDataManager::isHeroUnlock`) yang diubah.

## Deploy
1. SQL: tidak berubah (pakai v1_4_3).
2. Deploy game-admin = kingdom-in-chaos-dtp-game-admin-function-v1_4_5.ts.
3. Deploy google-player = kingdom-in-chaos-dtp-player-function-v1_4_5.ts.
4. Pasang admin = kingdom-in-chaos-dtp-admin-v1_4_5.html (juga admin.html).
5. Bangun APK 1.4.5 (versionName 1.4.5 / versionCode 145). Tanpa APK baru, perintah level tidak dijalankan.

## BELUM DIUJI / batas
- Java dan C++ tidak bisa dikompilasi penuh di sini (tanpa Android SDK/NDK): hanya sintaks yang diperiksa. Wajib dibangun dan dites di HP.
- TS/HTML belum dijalankan di Supabase/browser sungguhan (hanya cek sintaks).
- Level baru terlihat setelah pemain membuka ulang layar Hero.
- Level tidak dilaporkan balik ke admin (admin tidak melihat level saat ini), hanya status perintah.
- Hero yang dibeli/dibuka SETELAH perintah level tidak ikut berubah (kirim ulang perintah).
