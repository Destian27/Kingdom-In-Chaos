# v1.2.3 — Bos Dunia: damage langsung dari karakter + HP realtime dari admin

## Penyebab
Game mengirim "skor" (hasil hitung damage score) hanya saat pertarungan selesai, dan server mengurangi HP bos dengan skor itu. Damage per pukulan tidak pernah sampai ke server.

## Perubahan
- `dtp/native/game_runtime_bridge.cpp`: hook `GameManager::handleReduceHp` (damage akhir per pukulan ke bos) dan `Unit::reduceHP` (bos mati seketika bila server minta). Prolog fungsi diperiksa dulu; bila beda hook batal dan game normal.
- `WorldBossLive.java` (baru) + `LocalAuthServer.java`: setelah wb_start sukses, damage dikirim tiap ~1 detik (aksi `wb_hit`); saat game mengirim hasil, sisa damage dikirim dulu. Bos di game mati bila HP server 0 atau admin mengganti/mengakhiri pertarungan.
- SQL v1_2_3 (BAGIAN 6k): `game_wb_hit`, `game_wb_admin_set_hp`, `game_wb_submit` baru (skor = Poin saja; skor TIDAK PERNAH memotong HP (`score_fallback=false` bawaan; skor hanya untuk hadiah/mata uang)). Batas anti-curang `max_damage_per_sec` (3.000.000).
- TS player v1_2_3 (`wb_hit`), TS admin v1_2_3 (`world_boss_set_hp`), admin v1_2_3: kendali HP langsung (Bunuh / HP penuh / set HP / set %), tampilan HP tersegarkan tiap 3 detik. Ganti bos = Mulai SEKARANG.

## Urutan pasang
1. Jalankan SQL GABUNGAN v1_2_3 di Supabase (semua baris hasil OK).
2. Deploy TS player v1_2_3 dan TS admin v1_2_3.
3. Build APK baru (versi 1.2.3). Pasang admin v1_2_3.

## Belum diuji di perangkat / Supabase asli
- Offset nama unit (0xE4) dan prolog fungsi diambil dari pembacaan kode mesin libgame.so; kunci nama bos (alchemist/beholder/centaur) dicocokkan sebagai bagian nama unit. Bila damage tidak masuk, log tag `KicWbLive` menampilkan `calls/matched/last` (nama unit terakhir) untuk koreksi.
