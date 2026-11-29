# Kingdom In Chaos DTP — perbaikan Tantangan Bos (ikon gua) — basis v1.1.4

## Yang berubah (hanya 1 file: dtp/src/com/destian/dtp/LocalAuthServer.java)
1. Aksi baca-saja Bos Dunia (info, waktu, peringkat, data langsung) dicoba ulang SEKALI bila gagal karena jaringan/waktu habis
   (tidak diulang bila server menjawab galat HTTP; tidak diulang bila percobaan pertama sudah > 6 dtk).
2. Bila tetap gagal, game dibalas keadaan "istirahat" yang sah (status 2, kunci JSON sama dengan google-player v1.1.x),
   sehingga layar Tantangan Bos TETAP TERBUKA, bukan "Kesalahan jaringan". Penyebab asli tetap tampil lewat toast.
3. Mulai bertarung (wb_start) dan kirim skor tetap galat apa adanya: tidak ada pertarungan/skor palsu.

## Pasang
Ganti file di dtp/src/com/destian/dtp/ lalu build APK ulang. Tidak perlu ubah SQL/function.

## Belum diuji (jujur)
- Java TIDAK dikompilasi dan belum dicoba di perangkat. SQL/TS Bos Dunia sudah ditinjau, tidak ketemu salah sintaks/kunci;
  kunci JSON info dicocokkan dengan bongkaran libgame.so (status, boss_name, require_version, time, lastblood, bonus_size, bonus%d).
- Penyebab pasti "Kesalahan jaringan" belum terbukti. Bila setelah ini layar terbuka tapi tombol Mulai gagal / toast muncul,
  cek admin -> Error & Log (Database / Edge: Pemain / Login-Sesi) dan kirim isinya.
- Ekspedisi (kapal) memanggil get_time.php ke server lama yang belum dialihkan; itu masalah terpisah.
