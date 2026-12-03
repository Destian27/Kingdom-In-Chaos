# -*- coding: utf-8 -*-
"""
patch_v1_4_6.py - menambal proyek Kingdom In Chaos DTP v1.4.5 -> v1.4.6.

Dijalankan:  python3 tools/patch_v1_4_6.py <folder-proyek-v1.4.5>
Setiap penggantian WAJIB cocok tepat satu kali (assert), jadi bila basis bukan v1.4.5 skrip berhenti,
bukan diam-diam menulis file setengah jadi.

RINGKAS MASALAH (laporan 1 Des 2026): admin menekan "Kirim Surat ke Kotak Surat Pemain" berisi Jubah/Kalung/Cincin
Universal. Game berbunyi, tetapi panel "Pesan" tetap kosong.

Yang TERBUKTI dari bongkaran libgame.so (bukan tebakan):
  * Bunyi = NoticesManager::addNotices memposting "DHNoticesIsEmpty" HANYA setelah validasi item lolos. Jadi pemanggilan
    sampai ke game, tetapi setelah itu tidak ada bukti entri tersimpan di panel.
  * Panel membaca lewat pickAllNotices(vec, 100) -> kunci yang sama dengan addNotices (slot GOT 0x773a7c), tidak ada
    kode Bos Dunia yang menghapus entri ini (removeWorldBossNotices memakai kunci & format "%d:" yang lain).
  * Verifikasi v1.4.1 hanya memakai isNoticesEmpty() (hanya "ada/tidak ada entri APA PUN"). Itu BUKAN bukti bahwa entri ITEM
    kita tersimpan: bila panel sudah punya entri lain, atau bila game menolak diam-diam, hasilnya menyesatkan.

Yang BELUM terbukti (tanpa perangkat): kenapa persisnya entri tidak muncul di HP pengguna. Karena itu v1.4.6 TIDAK menebak
penyebabnya, melainkan: (1) membaca-balik ISI panel dengan fungsi yang sama dengan yang dipakai panel, (2) bila terbukti
tidak tersimpan, item langsung dimasukkan ke TAS (cadangan) supaya 100% sampai, (3) melapor lebih rinci ke admin.
"""
import re
import sys
from pathlib import Path

ROOT = Path(sys.argv[1]).resolve()


def sub_once(text, old, new, label):
    n = text.count(old)
    assert n == 1, "%s: pola cocok %d kali (harus 1)" % (label, n)
    return text.replace(old, new)


# =====================================================================================================================
# 1) C++ : dtp/native/game_runtime_bridge.cpp
# =====================================================================================================================
cpp_path = ROOT / "dtp/native/game_runtime_bridge.cpp"
cpp = cpp_path.read_text(encoding="utf8")

# 1a. tipe fungsi baru
cpp = sub_once(
    cpp,
    "using IsNoticesEmptyFn = bool (*)(void* self);\n",
    "using IsNoticesEmptyFn = bool (*)(void* self);\n"
    "// v1.4.6: pembaca ISI panel Pesan. Persis fungsi yang dipakai UINoticesLayer::initNotices (pickAllNotices(vec, 100)).\n"
    "// void/bool tidak berpengaruh di ARM (hasil di r0 diabaikan). _ZdlPv = operator delete(void*) yang diekspor libgame.so.\n"
    "using PickAllNoticesFn = void (*)(void* self, void* vecOut, int limit);\n"
    "using OperatorDeleteFn = void (*)(void*);\n",
    "cpp:typedef",
)

# 1b. field baru di GearNoticeJob
cpp = sub_once(
    cpp,
    "    int emptyBefore;            // -1 tak terbaca, 0/1\n    int emptyAfter;             // -1 tak terbaca, 0/1\n};\n",
    "    int emptyBefore;            // -1 tak terbaca, 0/1\n    int emptyAfter;             // -1 tak terbaca, 0/1\n"
    "    // v1.4.6: baca-balik ISI panel Pesan (bukan sekadar 'kosong/tidak'). -1 = tidak terbaca.\n"
    "    PickAllNoticesFn pick;\n    OperatorDeleteFn del;\n"
    "    int scanBeforeTotal;        // jumlah entri panel sebelum addNotices\n"
    "    int scanBeforeMatch;        // dari itu, berapa yang sama persis dengan item ini (tipe 4, jenis 6, nilai = int item)\n"
    "    int scanAfterTotal;\n    int scanAfterMatch;\n};\n",
    "cpp:struct",
)

# 1c. fungsi pemindai, disisipkan tepat sebelum addGearNoticeBody
scan_code = r'''// ---------------------------------------------------------------------------------------------
// v1.4.6: BACA-BALIK ISI PANEL PESAN.
// Alasan (bug "bunyi ada, panel Pesan kosong"): sampai v1.4.5 keberhasilan hanya dinilai dari NoticesManager::isNoticesEmpty()
// yang hanya menjawab "adakah entri APA PUN". Jawaban itu tidak membuktikan bahwa entri ITEM ini tersimpan.
// Di sini kita memanggil pickAllNotices(vec, 100) - fungsi yang SAMA dengan yang dipakai UINoticesLayer::initNotices untuk
// menggambar panel - lalu menghitung entri yang cocok persis (tipe 4, jenis hadiah 6, nilai = int item). Bila sebelum/sesudah
// tidak bertambah, panel PASTI tetap tidak menampilkannya.
// Tata letak NoticesInfo di ARM 32-bit = 28 byte: +0 seq, +4 tipe, +8 a, +12 b, +16 vector<int>.begin (dibebaskan seperti
// isNoticesEmpty bawaan game: delete vector dalam, lalu delete buffer luar).
// Dibaca dengan memcpy pada offset tetap (bukan sizeof(struct)) supaya hasil sama di tes host x86-64.
// ---------------------------------------------------------------------------------------------
constexpr int kNoticeStride = 28;
constexpr int kNoticeReadLimit = 100;   // sama dengan angka yang dipakai initNotices
struct NoticeScanJob {
    PickAllNoticesFn pick;
    OperatorDeleteFn del;
    void* mgr;
    int wantType, wantA, wantB;
    int total;      // -1 = tidak terbaca
    int matches;
};
void noticeScanBody(void* arg) {
    NoticeScanJob* j = static_cast<NoticeScanJob*>(arg);
    RawVec vec;
    memset(&vec, 0, sizeof(vec));
    j->pick(j->mgr, &vec, kNoticeReadLimit);
    unsigned char* begin = static_cast<unsigned char*>(vec.begin);
    unsigned char* end = static_cast<unsigned char*>(vec.end);
    long bytes = static_cast<long>(end - begin);
    if (begin == nullptr || bytes == 0) { j->total = 0; j->matches = 0; return; }
    if (bytes < 0 || bytes % kNoticeStride != 0 || bytes > static_cast<long>(kNoticeStride) * 1000) {
        j->total = -1; j->matches = 0;   // tata letak tidak sesuai dugaan: JANGAN dipercaya
        return;
    }
    int n = static_cast<int>(bytes / kNoticeStride);
    int matches = 0;
    for (int i = 0; i < n; i++) {
        const unsigned char* p = begin + static_cast<long>(i) * kNoticeStride;
        int type = 0, a = 0, b = 0;
        memcpy(&type, p + 4, 4); memcpy(&a, p + 8, 4); memcpy(&b, p + 12, 4);
        if (type == j->wantType && a == j->wantA && b == j->wantB) matches++;
    }
    j->total = n;
    j->matches = matches;
    if (j->del) {
        for (int i = 0; i < n; i++) {
            uint32_t inner = 0;
            memcpy(&inner, begin + static_cast<long>(i) * kNoticeStride + 16, 4);
            if (inner) j->del(reinterpret_cast<void*>(static_cast<uintptr_t>(inner)));
        }
        j->del(begin);
    }
}
// Dipanggil DI DALAM addGearNoticeBody (sudah terlindung). Pemindaian punya runGuarded sendiri (boleh bersarang:
// runGuarded menyimpan/memulihkan t_guardJump), jadi fault saat membaca tidak menggugurkan penulisan entri.
void scanNotices(GearNoticeJob* job, int* total, int* matches) {
    *total = -1; *matches = -1;
    if (!job->pick || !job->mgr) return;
    NoticeScanJob s{};
    s.pick = job->pick; s.del = job->del; s.mgr = job->mgr;
    s.wantType = 4; s.wantA = 6; s.wantB = job->gearInt;
    s.total = -1; s.matches = 0;
    if (!runGuarded(noticeScanBody, &s)) return;
    if (s.total < 0) return;
    *total = s.total;
    *matches = s.matches;
}
'''
cpp = sub_once(cpp, "void addGearNoticeBody(void* arg) {\n    GearNoticeJob* job = static_cast<GearNoticeJob*>(arg);\n",
               scan_code + "void addGearNoticeBody(void* arg) {\n    GearNoticeJob* job = static_cast<GearNoticeJob*>(arg);\n",
               "cpp:scan-insert")

# 1d. panggilan pemindaian di sekitar addNotices
cpp = sub_once(
    cpp,
    "    if (job->emptyFn) job->emptyBefore = job->emptyFn(job->mgr) ? 1 : 0;\n    NoticeRaw notice;\n",
    "    if (job->emptyFn) job->emptyBefore = job->emptyFn(job->mgr) ? 1 : 0;\n"
    "    scanNotices(job, &job->scanBeforeTotal, &job->scanBeforeMatch);   // v1.4.6\n"
    "    NoticeRaw notice;\n",
    "cpp:scan-before",
)
cpp = sub_once(
    cpp,
    "    job->addNotice(job->mgr, &notice);\n    if (job->emptyFn) job->emptyAfter = job->emptyFn(job->mgr) ? 1 : 0;\n}\n",
    "    job->addNotice(job->mgr, &notice);\n    if (job->emptyFn) job->emptyAfter = job->emptyFn(job->mgr) ? 1 : 0;\n"
    "    scanNotices(job, &job->scanAfterTotal, &job->scanAfterMatch);     // v1.4.6\n}\n",
    "cpp:scan-after",
)

# 1e. inisialisasi di JNI
cpp = sub_once(
    cpp,
    "    job.roundTripBad = 0; job.emptyBefore = -1; job.emptyAfter = -1;\n",
    "    job.roundTripBad = 0; job.emptyBefore = -1; job.emptyAfter = -1;\n"
    "    // v1.4.6: pembaca isi panel Pesan (null = pemindaian dilewati, kembali ke uji isNoticesEmpty seperti v1.4.5)\n"
    "    job.pick = reinterpret_cast<PickAllNoticesFn>(symbol(game, \"_ZN14NoticesManager14pickAllNoticesERSt6vectorI11NoticesInfoSaIS1_EEi\"));\n"
    "    job.del = reinterpret_cast<OperatorDeleteFn>(symbol(game, \"_ZdlPv\"));\n"
    "    job.scanBeforeTotal = job.scanBeforeMatch = job.scanAfterTotal = job.scanAfterMatch = -1;\n",
    "cpp:init",
)

# 1f. keputusan hasil: ganti blok v1.4.1 (hanya isNoticesEmpty) dengan keputusan berbasis isi
old_decide = '''    if (job.emptyBefore == 1 && job.emptyAfter == 1) return result(env, "NOTICE_NOT_STORED|add_notices_rejected");
'''
new_decide = '''    // v1.4.6: KEPUTUSAN BERDASAR ISI PANEL. Pemindaian dianggap sah bila kedua pembacaan berhasil dan panel belum penuh batas baca
    // (100 entri; di atas itu entri baru bisa tak terlihat sehingga "tidak bertambah" belum tentu berarti ditolak).
    // Skill diambil dari GearInfo +8 (itulah yang divalidasi addNotices lewat GearSkillData) untuk diagnosis di Riwayat Surat.
    {
        int skill = -1; memcpy(&skill, job.info + 8, sizeof(skill));
        const bool scanOk = job.scanBeforeTotal >= 0 && job.scanAfterTotal >= 0 && job.scanBeforeTotal < kNoticeReadLimit
                            && job.scanBeforeMatch >= 0 && job.scanAfterMatch >= 0;
        if (scanOk) {
            char text[224];
            if (job.scanAfterMatch > job.scanBeforeMatch) {
                snprintf(text, sizeof(text), "OK|notice_gear=%d;q=%d;skill=%d;int=%d;verified=%d>%d;total=%d>%d",
                         index, quality, skill, job.gearInt, job.scanBeforeMatch, job.scanAfterMatch,
                         job.scanBeforeTotal, job.scanAfterTotal);
                return result(env, text);
            }
            // Terbukti: panel TIDAK menampung entri ini. Java mengulang lalu memasukkan item ke TAS sebagai cadangan.
            snprintf(text, sizeof(text), "NOTICE_NOT_STORED|add_notices_rejected;idx=%d;q=%d;skill=%d;int=%d;total=%d>%d;same=%d>%d",
                     index, quality, skill, job.gearInt, job.scanBeforeTotal, job.scanAfterTotal,
                     job.scanBeforeMatch, job.scanAfterMatch);
            return result(env, text);
        }
    }
    // Pemindaian tidak tersedia / tidak sah: pakai uji lama v1.4.1 (kosong sebelum DAN sesudah = tidak tersimpan).
    if (job.emptyBefore == 1 && job.emptyAfter == 1) return result(env, "NOTICE_NOT_STORED|add_notices_rejected;scan=unavailable");
'''
cpp = sub_once(cpp, old_decide, new_decide, "cpp:decide")
cpp = sub_once(
    cpp,
    '    snprintf(text, sizeof(text), "OK|notice_gear=%d;q=%d;int=%d;empty_after=%d", index, quality, job.gearInt, emptyAfter);\n',
    '    snprintf(text, sizeof(text), "OK|notice_gear=%d;q=%d;int=%d;empty_after=%d;verified=unavailable", index, quality, job.gearInt, emptyAfter);\n',
    "cpp:ok-unverified",
)
cpp_path.write_text(cpp, encoding="utf8")

# =====================================================================================================================
# 2) Java : NativeGameRuntimeSync.java
# =====================================================================================================================
java_path = ROOT / "dtp/src/com/destian/dtp/NativeGameRuntimeSync.java"
java = java_path.read_text(encoding="utf8")

# 2a. komentar streak
java = sub_once(
    java,
    "    private static volatile int noticeNotStoredStreak;\n",
    "    private static volatile int noticeNotStoredStreak;\n"
    "    // v1.4.6: setelah 2 kali BERTURUT-TURUT terbukti (baca-balik isi panel) bahwa Pesan tidak menampung item, item dimasukkan langsung\n"
    "    // ke TAS Perlengkapan lewat jalur addGear (sudah terverifikasi sejak v1.3.7). Item tidak lagi \"ditolak\" hanya karena Pesan menolak.\n"
    "    private static final int NOTICE_MISS_BEFORE_BAG = 2;\n",
    "java:const",
)

# 2b. jalur cadangan ke tas + syarat penolakan tanpa NOTICE_NOT_STORED
old_reject = '''                                        prefs.edit().putString("native_mail_last_result", gr).apply();
                                        // GEAR_INVALID / GEAR_GENERATE_FAULTED / UNSUPPORTED_RANGE: tidak bisa diperbaiki dengan mengulang;
                                        // lewati unit ini agar tidak berputar tiap detik (item kosong tidak pernah dimasukkan ke tas).
                                        if (gr != null && (gr.startsWith("GEAR_INVALID") || gr.startsWith("GEAR_GENERATE_FAULTED")
                                                || gr.startsWith("UNSUPPORTED_RANGE")
                                                || (gr.startsWith("NOTICE_NOT_STORED") && ++noticeNotStoredStreak >= 3))) {
'''
new_reject = '''                                        prefs.edit().putString("native_mail_last_result", gr).apply();
                                        // v1.4.6: CADANGAN KE TAS. native melapor NOTICE_NOT_STORED hanya bila isi panel Pesan TERBUKTI tidak bertambah
                                        // (baca-balik pickAllNotices). Dua kali berturut-turut = Pesan menolak item ini di perangkat ini; supaya item
                                        // "100% masuk", item dimasukkan langsung ke tas (addGear = generate + addGearInfoToBag + verifikasi isi tas).
                                        // Anti-ganda: Pesan TIDAK menyimpan apa pun (terbukti), jadi tidak mungkin item ada di Pesan DAN tas.
                                        if (gr != null && gr.startsWith("NOTICE_NOT_STORED") && ++noticeNotStoredStreak >= NOTICE_MISS_BEFORE_BAG) {
                                            String br = NativeGameRuntimeBridge.addGear(g.optInt("index"), g.optInt("quality"));
                                            prefs.edit().putString("native_mail_last_result", "TAS_CADANGAN|" + br + "|" + gr).apply();
                                            Log.w(TAG, "Pesan menolak item, cadangan ke tas: " + br + " <- " + gr);
                                            if (br != null && br.startsWith("OK|")) {
                                                noticeNotStoredStreak = 0;
                                                record.put("gear_bag", record.optInt("gear_bag", 0) + 1);
                                                record.put("gear_last", br);
                                                record.put("gear_done", ++done);
                                                prefs.edit().putString(key, record.toString()).commit();
                                                toastOnce(activity, "bagfb:" + reportMailId,
                                                        "Panel Pesan menolak item, jadi item masuk langsung ke TAS Perlengkapan.");
                                                continue;
                                            }
                                            // Gagal juga di tas: alasan tas yang dilaporkan (GEAR_INVALID => ditolak; BAG_FULL dst. => tertunda & diulang).
                                            gr = (br == null) ? "BAG_NULL|addGear_returned_null" : br;
                                        }
                                        // GEAR_INVALID / GEAR_GENERATE_FAULTED / UNSUPPORTED_RANGE: tidak bisa diperbaiki dengan mengulang;
                                        // lewati unit ini agar tidak berputar tiap detik (item kosong tidak pernah dimasukkan ke tas).
                                        if (gr != null && (gr.startsWith("GEAR_INVALID") || gr.startsWith("GEAR_GENERATE_FAULTED")
                                                || gr.startsWith("UNSUPPORTED_RANGE"))) {
'''
java = sub_once(java, old_reject, new_reject, "java:fallback")

# 2c. simpan hasil gear terakhir yang sungguhan di jurnal (dulu laporan "delivered" memuat hasil dompet, bukan hasil item)
java = sub_once(
    java,
    '''                                        if (gr != null && gr.startsWith("OK|")) {
                                            noticeNotStoredStreak = 0;
                                            record.put("gear_done", ++done);
''',
    '''                                        if (gr != null && gr.startsWith("OK|")) {
                                            noticeNotStoredStreak = 0;
                                            record.put("gear_last", gr);   // v1.4.6: hasil item sungguhan (verified=a>b) untuk laporan ke admin
                                            record.put("gear_done", ++done);
''',
    "java:gear_last",
)

# 2d. laporan akhir memuat hasil item + penanda cadangan tas
old_final = '''                                    } else if (unitsTotal > 0) {
                                        reportDelivery(activity.getApplicationContext(), id, "delivered", prefs.getString("native_mail_last_result", ""), unitsTotal, unitsTotal);
                                        toastOnce(activity, "delivered:" + id, "Hadiah item masuk Pesan. Tutup lalu buka lagi panel Pesan untuk Klaim.");
                                    }
'''
new_final = '''                                    } else if (unitsTotal > 0) {
                                        // v1.4.6: kode laporan = hasil ITEM terakhir (bukan hasil dompet) + berapa unit masuk lewat cadangan tas.
                                        final int bagUnits = record.optInt("gear_bag", 0);
                                        String finalCode = record.optString("gear_last", prefs.getString("native_mail_last_result", ""));
                                        if (bagUnits > 0) finalCode = "TAS_CADANGAN=" + bagUnits + "/" + unitsTotal + "; " + finalCode;
                                        reportDelivery(activity.getApplicationContext(), id, "delivered", finalCode, unitsTotal, unitsTotal);
                                        if (bagUnits > 0) {
                                            toastOnce(activity, "delivered:" + id, bagUnits + " item masuk TAS Perlengkapan (Pesan menolak). Buka Perlengkapan untuk melihatnya.");
                                        } else {
                                            toastOnce(activity, "delivered:" + id, "Hadiah item masuk Pesan. Tutup lalu buka lagi panel Pesan untuk Klaim.");
                                        }
                                    }
'''
java = sub_once(java, old_final, new_final, "java:final-report")

# 2e. laporan "APK menerima surat" saat antre (supaya admin bisa membedakan: surat belum sampai APK vs sudah sampai tapi gagal masuk)
old_queue = '''        return prefs.edit().putString(pendingKey, record.toString()).commit();
    }

    /**
     * v17.14.19: antrekan hadiah kode hadiah'''
new_queue = '''        boolean queued = prefs.edit().putString(pendingKey, record.toString()).commit();
        // v1.4.6: surat berisi item sudah DITERIMA APK. Dilaporkan sebagai "Tertunda" supaya di Riwayat Surat admin bisa membedakan
        // "surat belum sampai ke APK" (tidak ada laporan sama sekali) dari "sudah sampai tetapi item belum masuk" (ada laporan).
        if (queued && gear.length() > 0) {
            int queuedUnits = 0;
            for (int qi = 0; qi < gear.length(); qi++) {
                JSONObject qg = gear.optJSONObject(qi);
                if (qg != null) queuedUnits += qg.optInt("count", 0);
            }
            reportDelivery(app, mailId, "deferred", "APK menerima surat; menunggu game siap memasukkan item", 0, queuedUnits);
        }
        return queued;
    }

    /**
     * v17.14.19: antrekan hadiah kode hadiah'''
java = sub_once(java, old_queue, new_queue, "java:queue-report")
java_path.write_text(java, encoding="utf8")

# =====================================================================================================================
# 3) Admin : admin.html + kingdom-in-chaos-dtp-admin-v1_4_5.html -> label status baru
# =====================================================================================================================
old_label = '''  if (d.status === "delivered") return `<br><b>✓ Masuk Pesan game</b>${n}${apk}${code}${when}`;
  if (d.status === "item_rejected") return `<br><b>✗ Item ditolak game</b>${n}${apk}${code}${when}`;'''
new_label = '''  // v1.4.6: bila Pesan terbukti menolak item, APK memasukkannya langsung ke tas dan memberi kode "TAS_CADANGAN=n/N".
  if (d.status === "delivered" && /TAS_CADANGAN/.test(String(d.code || ""))) return `<br><b>✓ Masuk TAS Perlengkapan (cadangan; panel Pesan menolak)</b>${n}${apk}${code}${when}`;
  if (d.status === "delivered") return `<br><b>✓ Masuk Pesan game</b>${n}${apk}${code}${when}`;
  if (d.status === "item_rejected") return `<br><b>✗ Item ditolak game</b>${n}${apk}${code}${when}`;'''
# Berkas admin v1_4_5 TIDAK diubah (arsip versi); admin.html ditambal lalu disalin sebagai kingdom-in-chaos-dtp-admin-v1_4_6.html.
admin_path = ROOT / "admin.html"
admin = sub_once(admin_path.read_text(encoding="utf8"), old_label, new_label, "admin:admin.html")
admin_path.write_text(admin, encoding="utf8")
(ROOT / "kingdom-in-chaos-dtp-admin-v1_4_6.html").write_text(admin, encoding="utf8")

# =====================================================================================================================
# 4) Versi
# =====================================================================================================================
yml_path = ROOT / "kingdom-in-chaos-decompiled/apktool.yml"
yml = yml_path.read_text(encoding="utf8")
yml = sub_once(yml, "versionCode: 145", "versionCode: 146", "yml:code")
yml = sub_once(yml, "versionName: 1.4.5", "versionName: 1.4.6", "yml:name")
yml_path.write_text(yml, encoding="utf8")
(ROOT / "VERSION-v1.4.6.txt").write_text(
    "v1.4.6 - Item Surat (Cincin/Kalung/Jubah Universal) 100% masuk: isi panel Pesan dibaca-balik dengan pickAllNotices; "
    "bila Pesan terbukti menolak, item masuk TAS sebagai cadangan; APK melapor 'surat diterima' ke admin. "
    "SQL/TS tidak berubah (pakai v1_4_3 / v1_4_5). Admin v1_4_6.\n", encoding="utf8")

# Tes lama yang melarang addGear di Java: sekarang addGear boleh ada TEPAT SATU kali sebagai cadangan setelah NOTICE_NOT_STORED.
tp = ROOT / "tests/test_v1_3_5_crash_probe.py"; tt = tp.read_text(encoding="utf8")
tt = sub_once(tt, '    assert "NativeGameRuntimeBridge.addGear(" not in s\n',
    '    # v1.4.6: Pesan tetap jalur UTAMA; addGear (tas) hanya cadangan satu-satunya, dijaga NOTICE_NOT_STORED.\n'
    '    assert s.count("NativeGameRuntimeBridge.addGear(") == 1\n'
    '    assert s.index("NativeGameRuntimeBridge.addGearNotice(") < s.index("NativeGameRuntimeBridge.addGear(")\n'
    '    assert "NOTICE_NOT_STORED" in s[s.index("NativeGameRuntimeBridge.addGearNotice("):s.index("NativeGameRuntimeBridge.addGear(")]\n',
    "test:v1_3_5")
tp.write_text(tt, encoding="utf8")
tp = ROOT / "tests/test_v1_3_8_pesan.py"; tt = tp.read_text(encoding="utf8")
tt = sub_once(tt, '    assert "NativeGameRuntimeBridge.addGear(" not in S\n',
    '    # v1.4.6: addGear (tas) hanya sebagai cadangan setelah Pesan TERBUKTI menolak (NOTICE_NOT_STORED), tepat satu pemanggilan.\n'
    '    assert S.count("NativeGameRuntimeBridge.addGear(") == 1\n'
    '    assert S.index("NativeGameRuntimeBridge.addGearNotice(g.optInt") < S.index("NativeGameRuntimeBridge.addGear(")\n',
    "test:v1_3_8")
tp.write_text(tt, encoding="utf8")
print("patch v1.4.6 selesai")
