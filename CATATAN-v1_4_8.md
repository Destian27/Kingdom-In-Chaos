# v1.4.8 - Item Universal ditolak "int_roundtrip_mismatch" -> masuk TAS

## Laporan (3 Des 2026, APK 1.4.7, akun DESTIAN)
- Riwayat Surat: "Item ditolak game 0/3 - ditolak 3 dari 3; OK|WALLET_SKIPPED".
- Toast di game: "Item #681 ditolak: GEAR_INVALID|int_roundtrip_mismatch". Panel Pesan kosong.
- Log ID 51 "background_kill": proses dihentikan Android di latar belakang (bukan crash). Tidak ada yang diubah.

## Terbukti dari kode
- v1.4.7 sudah berhasil membuat alasan terlihat: pemanasan perisai selesai dan item sampai ke tahap uji bolak-balik int.
- Uji itu (addGearNoticeBody) gagal untuk Universal, lalu Java menganggapnya "tidak valid" dan MENGGUGURKAN unit tanpa mencoba TAS.
- Jalur TAS (addGearNative) TIDAK memakai uji int itu; jalur itu yang terbukti jalan sejak v1.3.7 (item #679 pernah masuk tas).

## Perubahan (hanya Java: NativeGameRuntimeSync.java)
1. `GEAR_INVALID|int_roundtrip_mismatch` -> langsung cadangan ke TAS lewat addGear (tanpa menunggu 2x NOTICE_NOT_STORED).
2. Item hanya "ditolak" bila gagal juga di TAS (GEAR_INVALID dari addGear).
3. Versi 1.4.8 / 148.

## Deploy
SQL, game-admin, google-player, admin: tidak berubah. Bangun ulang APK. Surat lama yang sudah "ditolak" tidak dikirim ulang: KIRIM SURAT BARU.

## Cara tes
Kirim 1 Cincin Universal, game di layar depan ~30 dtk. Harapan di Riwayat Surat: "Masuk TAS Perlengkapan (cadangan)". Lalu buka Perlengkapan.

## BELUM DIUJI / batas (jujur)
- Java tidak dikompilasi (tanpa javac/Android SDK). Perubahan 1 kondisi `if`, kurung sudah dicek manual, belum dijalankan.
- Belum diuji di perangkat.
- RISIKO: int Universal tidak bisa kembali ke item yang sama. Jika game menyimpan tas lewat int itu, item bisa berubah/hilang setelah game ditutup lalu dibuka lagi, atau Perlengkapan crash. Belum terbukti aman. Tes: masukkan 1 item, tutup game total, buka lagi, cek Perlengkapan.
- Uji bolak-balik mungkin salah-negatif (konvensi panggilan getGearInfoFromInt belum pernah diuji di perangkat). Belum bisa dibedakan dari log ini.
- Surat 1/12 21:15 masih "Tertunda 0/3 - APPLY_MISMATCH|coins=73251083|dm=..." (teks terpotong di tangkapan layar). Penyebab belum diselidiki; kirim teks lengkapnya.
