# v1.0.9 GABUNGAN FINAL — zip utama + zip "(1)" disatukan, SQL 100% nyambung dengan TS

## Yang disatukan
Dari zip "(1)" (SERVER-FIX) ke zip utama (KODE-HADIAH-TAMU):
- Patch Chat `tools/patch_v1_0_9_chat_gate.py` + `build_dtp.py` memanggilnya + libgame.so (armeabi-v7a & armeabi) sudah ter-patch (byte identik dengan zip (1)).
- `LocalAuthServer.modify`: nama panggilan/avatar tidak ditolak selama sesi akun sah.
- `PlayerBackend`: pesan jelas "Server belum diperbarui..." bila function lama masih terpasang.
- TS player: aksi `ping` (cek server) digabung ke kode Kode-Hadiah-Tamu.
- Tetap dari zip utama: Kode Hadiah tanpa login, perbaikan saldo native (getGlobalInfo + DHOnBank), tabel Riwayat klaim di admin.

## SQL — satu file lengkap `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_0_9.sql`
Temuan: SQL gabungan lama di zip utama TIDAK memuat BAGIAN login kata sandi (kolom `failed_attempts`, `locked_until`,
index nama pengguna unik), padahal TS player memakainya -> login/daftar bisa gagal bila SQL terpisah v1_0_7 belum dijalankan.
Sekarang berisi, berurutan: BAGIAN 1-3 (v17.14.20) + BAGIAN 4 (login kata sandi) + BAGIAN 5 (kode hadiah tamu) +
BAGIAN 6 (reload schema + laporan cek: 35 baris, semua harus "OK"). Cukup SATU file, aman diulang.

## Audit statis SQL <-> TS (google-player + game-admin)
- Semua RPC yang dipanggil TS (13) ada di SQL, nama argumen dan tipe cocok, grant ke service_role ada.
- Semua tabel/kolom yang dipakai TS ada di SQL (termasuk embed admin: claims -> codes, claims -> players).
- Salinan `supabase/functions/*/index.ts` identik dengan file TS di akar.
- Tes proyek: 122 lulus, 0 gagal.

## Urutan pasang
1. Supabase SQL Editor: jalankan penuh `kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_0_9.sql`; hasil akhir semua "OK".
2. Edge Function `google-player` <- `kingdom-in-chaos-dtp-player-function-v1_0_9.ts` (Verify JWT MATI).
3. Edge Function `game-admin` <- `kingdom-in-chaos-dtp-game-admin-function-v1_0_9.ts`.
4. Cek: POST {"action":"ping"} ke .../functions/v1/google-player -> `ok:true`, `version:"1.0.9-password"`, `guest_code:true`.
5. Upload `kingdom-in-chaos-dtp-admin-v1_0_9.html`, lalu build APK v1.0.9.

## Belum diuji (jujur)
SQL/Edge Function belum dijalankan ke Supabase (tidak ada Postgres/Deno/akses jaringan di sini); TS hanya lolos cek sintaks.
Java belum dikompilasi dan APK belum dibuild/dites di HP. Patch Chat hanya memastikan jendela Chat terbuka; server chat bawaan developer asli tetap di luar Supabase.
