# Kingdom In Chaos DTP — login otomatis / sesi tersambung ulang (basis v1.1.5)

## File berubah (dtp/src/com/destian/dtp/)
- CredentialVault.java (BARU): simpan nama+kata sandi terenkripsi AES-GCM (Android Keystore, tidak bisa diekspor). Dihapus saat Keluar/Ganti Akun.
- PlayerBackend.java: login/daftar sukses -> simpan ke vault. Token hilang atau ditolak server (401) -> login ulang otomatis lalu permintaan diulang sekali (berlaku untuk Bos Dunia, saldo, surat, kode hadiah). Tambah ensureSession().
- DtpApp.java: saat aplikasi dibuka, sesi disambungkan ulang di latar belakang.

## Tombol Sinkronkan (tambahan)
- tools/patch_v1_1_6_sync.py (dipanggil build_dtp.py -> patch_sync): URL upload_check/upload_record_v16.php dialihkan ke 127.0.0.1:7391/sync...; callback tombol 0x317ac2 (beq -> b) agar tidak lagi "Kesalahan jaringan".
- LocalAuthServer.java: jalur /sync memanggil ensureSession() (login otomatis), toast "Akun tersambung ke server." atau alasan gagal.
- libgame.so di folder kingdom-in-chaos-decompiled SUDAH ditambal di zip ini.
- Catatan jujur: bila game ternyata memakai URL lain untuk Sinkronkan, toast sukses tetap muncul tanpa memanggil /sync (login otomatis tetap jalan saat app dibuka & saat bos dibuka).

## Toast "Silakan masuk dengan akun terlebih dahulu" di layar bos
Itu datang dari APK (tidak ada token sesi DTP & belum ada kredensial tersimpan), BUKAN dari SQL/TS. Perbaikan: PlayerBackend mencoba SEKALI memakai akun yang sudah tersimpan di game (kunci native 2 & 3 = username & password). Bila tidak cocok: Ganti Akun -> Masuk sekali (kredensial lalu tersimpan terenkripsi).

## Pasang
Pakai zip ini penuh (ada CredentialVault, LocalAuthServer, PlayerBackend, DtpApp, patch libgame.so), build APK ulang. Tidak perlu ubah SQL/function.
Akun harus login SEKALI lagi setelah update (agar kata sandi masuk vault).

## Belum diuji (jujur)
- Java tidak dikompilasi dan belum dicoba di perangkat (tidak ada javac/android.jar di sini).
- Tombol "Sinkronkan" bawaan game adalah unggah save ke server lama (toast_uploadSuccess; URL upload_check/record_v16.php, server sudah mati). Tombolnya TIDAK diubah: format balasannya belum terverifikasi dari libgame.so. Login ulang kini otomatis tanpa tombol itu.
- Bila Bos Dunia masih "istirahat" setelah login tersambung, penyebabnya di server (SQL BAGIAN 4B / function): cek admin -> Error & Log.
