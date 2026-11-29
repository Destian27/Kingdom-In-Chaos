# Kingdom In Chaos DTP — login otomatis / sesi tersambung ulang (basis v1.1.5)

## File berubah (dtp/src/com/destian/dtp/)
- CredentialVault.java (BARU): simpan nama+kata sandi terenkripsi AES-GCM (Android Keystore, tidak bisa diekspor). Dihapus saat Keluar/Ganti Akun.
- PlayerBackend.java: login/daftar sukses -> simpan ke vault. Token hilang atau ditolak server (401) -> login ulang otomatis lalu permintaan diulang sekali (berlaku untuk Bos Dunia, saldo, surat, kode hadiah). Tambah ensureSession().
- DtpApp.java: saat aplikasi dibuka, sesi disambungkan ulang di latar belakang.

## Pasang
Salin 3 file itu ke dtp/src/com/destian/dtp/, build APK ulang. Tidak perlu ubah SQL/function.
Akun harus login SEKALI lagi setelah update (agar kata sandi masuk vault).

## Belum diuji (jujur)
- Java tidak dikompilasi dan belum dicoba di perangkat (tidak ada javac/android.jar di sini).
- Tombol "Sinkronkan" bawaan game adalah unggah save ke server lama (toast_uploadSuccess; URL upload_check/record_v16.php, server sudah mati). Tombolnya TIDAK diubah: format balasannya belum terverifikasi dari libgame.so. Login ulang kini otomatis tanpa tombol itu.
- Bila Bos Dunia masih "istirahat" setelah login tersambung, penyebabnya di server (SQL BAGIAN 4B / function): cek admin -> Error & Log.
