# Kingdom In Chaos DTP — v1.1.8: Bos Dunia (jadwal dari admin) + Sambungkan akun saat Sinkronkan

## Yang berubah
| File | Perubahan |
|---|---|
| `dtp/.../GameOnlineOverlay.java` | `promptReconnect()`: dialog "Sambungkan akun" (nama terisi, minta kata sandi sekali, login, kata sandi disimpan terenkripsi). |
| `dtp/.../LocalAuthServer.java` | Sinkronkan, Mulai Bos Dunia, dan Arena memunculkan dialog itu bila belum masuk (`needsLogin`). |
| `dtp/.../PlayerBackend.java` | `ensureSession()` tidak lagi mengaku tersambung bila server tidak terjangkau / sesi ditolak. |
| `dtp/.../AccountSession.java` | `nativeUsername()` untuk mengisi nama di dialog. |
| `admin.html`, `kingdom-in-chaos-dtp-admin-v1_1_8.html` | Menu BARU "Bos Dunia": lama BUKA / ISTIRAHAT, patokan WIB, preset, pratinjau, boss/HP/serangan/armor, Simpan, Buka SEKARANG, Akhiri. |
| `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_8.sql` | Sudah gabungan 1.1.4 + 1.1.6 (BAGIAN 6e, Bos Dunia selalu buka) + 1.1.7. 6e menimpa pengaturan Bos Dunia tiap SQL dijalankan. |
| `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_8.sql` | Menggantikan v1_1_7. BARU: tabel `game_wb_boss_stats` (HP/serangan/armor PER BOSS; bawaan data asli unit.xml: alchemist 450000/20000/5000, beholder 300000/6000/1200). Pertarungan baru memakai statistik bossnya; BAGIAN 6f memperbaiki pertarungan aktif yang belum ada skor. |
| `kingdom-in-chaos-dtp-game-admin-function-v1_1_8.ts` | `get_world_boss_admin` + `save_world_boss_settings` menerima/mengembalikan `boss_stats`. |
| TS player | Tidak berubah: v1_1_7. |

## Urutan pasang
1. Jalankan SQL GABUNGAN v1_1_7 di Supabase (semua baris hasil akhir OK).
2. Deploy TS player v1_1_7 dan TS admin v1_1_8.
3. Buka admin.html baru → menu Bos Dunia → atur jadwal.
4. Build APK, pasang, tekan Sinkronkan, masukkan kata sandi bila diminta.

## Belum diuji di perangkat / Supabase asli.
