# -*- coding: utf-8 -*-
"""Patch v1.3.6 (skrip patch massal): perisai Perlengkapan + perbaikan simbol getIntFromGearInfo."""
import re, sys
from pathlib import Path

R = Path(sys.argv[1])
CPP = R / "dtp/native/game_runtime_bridge.cpp"
SYNC = R / "dtp/src/com/destian/dtp/NativeGameRuntimeSync.java"
s = CPP.read_text(encoding="utf8")

def must_replace(text, old, new, count=1):
    assert text.count(old) == count, ("pola tidak ditemukan / ganda", old[:70], text.count(old))
    return text.replace(old, new)

# ---------------------------------------------------------------------------------------------
# 1) BUG UTAMA: nama simbol salah. "getIntFromGearInfo" = 18 huruf, tetapi tertulis 17 -> dlsym selalu NULL.
#    Akibatnya (v1.1.2 s/d v1.3.5): toInt == nullptr, cek item-kosong tidak pernah jalan, purgeInvalidBagGearNative
#    selalu mengembalikan GAME_SYMBOL_MISSING (tas rusak TIDAK pernah dibersihkan), dan jembatan Pesan mati.
# ---------------------------------------------------------------------------------------------
assert s.count("17getIntFromGearInfo") == 3
s = s.replace("_ZN15UserDataManager17getIntFromGearInfoERK8GearInfo",
              "_ZN15UserDataManager18getIntFromGearInfoERK8GearInfo")

# ---------------------------------------------------------------------------------------------
# 2) Deklarasi maju agar addGearNative bisa memanggil perisai (definisinya di bawah, setelah RawVec).
# ---------------------------------------------------------------------------------------------
s = must_replace(s,
"""struct AddGearJob {
    GenerateGearFn generate;""",
"""// v1.3.6: deklarasi maju perisai Perlengkapan (definisi ada setelah struct RawVec, di bawah).
bool ensureGearShield(void* game);
bool gearProbeReliable();

struct AddGearJob {
    GenerateGearFn generate;""")

# ---------------------------------------------------------------------------------------------
# 3) Blok perisai: disisipkan tepat sebelum clearBagGearNative (RawVec/GetBagGearsFn sudah ada di atasnya).
# ---------------------------------------------------------------------------------------------
SHIELD = r'''
// ---------------------------------------------------------------------------------------------
// v1.3.6: PERISAI PERLENGKAPAN  (inti perbaikan "klik Perlengkapan -> game keluar sendiri + lag")
//
// Bukti dari bongkaran libgame.so (armeabi-v7a), BUKAN tebakan:
//  * CompareGearByPart(a,b) = { GameDataManager::getInstance(); data = gdm->map_gear[a.index]; ... data->part (+4) }.
//    Bila map tidak punya GearData untuk a.index maka data == NULL dan pembacaan data+4 menabrak alamat 0x4
//    -> persis laporan crash: UIArmoryLayer::showBagGears -> SortGearInfos -> CompareGearByPart (fault addr 0x4).
//  * GearInfo = 24 byte (end += 0x18 di getGearInfoFromBag), vector<GearInfo> = {begin,end,cap}.
//  * Tas maksimal 80 item (loop getGearInfoFromBag berhenti di 0x50).
//
// Karena penyebab item rusak itu tidak bisa dipastikan tanpa perangkat, perlindungannya dibuat di TITIK CRASH:
//  (a) getGearInfoFromBag di-hook: setelah salinan tas dibuat, item yang gagal uji crash dibuang dari SALINAN itu
//      (data tas asli tidak diubah oleh hook; pembersihan permanen dilakukan purgeInvalidBagGearNative).
//  (b) SortGearInfos di-hook dengan saringan yang sama, jadi daftar apa pun yang diurutkan game aman.
// Hook hanya dipasang bila 8 byte awal fungsi PERSIS sama dengan hasil bedah (aman untuk libgame.so lain),
// alamatnya rata 4 byte (syarat ldr.w pc,[pc,#0]), dan uji kontrol lolos (lihat controlProbeOk).
// ---------------------------------------------------------------------------------------------
constexpr int kGearInfoBytes = 24;
constexpr int kMaxFilterItems = 512;

GetBagGearsFn g_bagGetterOriginal = nullptr;       // trampoline ke getGearInfoFromBag ASLI (tanpa saringan)
using SortGearInfosFn = void (*)(RawVec*);
SortGearInfosFn g_sortOriginal = nullptr;           // trampoline ke SortGearInfos ASLI
GearProbe g_shieldProbe{};
volatile int g_shieldTried = 0;                     // berapa kali uji kontrol gagal (menunggu data game siap)
volatile int g_probeReliable = 0;                   // 1 = uji kontrol lolos: probe boleh dipercaya
volatile int g_shieldHooked = 0;                    // bit0 = hook getGearInfoFromBag, bit1 = hook SortGearInfos
volatile int g_shieldFilteredTotal = 0;             // total item yang disaring dari daftar sejak aplikasi dibuka

// Menyaring vector<GearInfo> di tempat: item yang gagal uji crash dibuang, sisanya dipadatkan.
int filterGearVector(RawVec* v) {
    if (!g_probeReliable || !v || !v->begin || v->end <= v->begin) return 0;
    long bytes = static_cast<unsigned char*>(v->end) - static_cast<unsigned char*>(v->begin);
    if (bytes % kGearInfoBytes != 0) return 0;
    int n = static_cast<int>(bytes / kGearInfoBytes);
    if (n <= 0 || n > kMaxFilterItems) return 0;
    unsigned char* base = static_cast<unsigned char*>(v->begin);
    GearProbe probe = g_shieldProbe;
    int kept = 0;
    for (int i = 0; i < n; i++) {
        unsigned char* item = base + static_cast<long>(i) * kGearInfoBytes;
        if (gearLooksUsable(&probe, item)) {
            if (kept != i) memmove(base + static_cast<long>(kept) * kGearInfoBytes, item, kGearInfoBytes);
            kept++;
        }
    }
    if (kept != n) {
        v->end = base + static_cast<long>(kept) * kGearInfoBytes;
        g_shieldFilteredTotal += (n - kept);
    }
    return n - kept;
}

void* dtpGetGearInfoFromBagHook(void* udm, RawVec* out) {
    void* r = g_bagGetterOriginal ? g_bagGetterOriginal(udm, out) : nullptr;
    filterGearVector(out);
    return r;
}

void dtpSortGearInfosHook(RawVec* v) {
    filterGearVector(v);
    if (g_sortOriginal) g_sortOriginal(v);
}

// Uji kontrol: item indeks 1 (pedang pertama, pasti ada di gear.xml) kualitas 0 HARUS lolos uji.
// Bila tidak lolos, probe/ABI tidak bisa dipercaya -> perisai & pembersihan tas TIDAK boleh bertindak
// (mencegah probe yang salah menghapus perlengkapan pemain yang sehat).
bool controlProbeOk(void* game, void* gdm, void* udm) {
    AddGearJob t{};
    t.generate = reinterpret_cast<GenerateGearFn>(symbol(game, "_ZN15GameDataManager21generatingGearByIndexEi15GearQualityTypeb"));
    if (!t.generate) return false;
    t.gdm = gdm; t.udm = udm; t.index = 1; t.quality = 0; t.isNew = false;
    if (!runGuarded(generateGearBody, &t)) return false;
    GearProbe p = g_shieldProbe;
    return gearLooksUsable(&p, t.info);
}

bool hookMatches(void* fn, const uint16_t* expected) {
    uintptr_t addr = reinterpret_cast<uintptr_t>(fn) & ~static_cast<uintptr_t>(1);
    if (addr & 3U) return false;                                  // ldr.w pc,[pc,#0] butuh alamat rata 4 byte
    return memcmp(reinterpret_cast<const void*>(addr), expected, 8) == 0;
}

bool gearProbeReliable() { return g_probeReliable != 0; }

// Aman dipanggil berulang (GL thread). true = probe andal. Hook dipasang sekali.
bool ensureGearShield(void* game) {
    if (g_probeReliable && g_shieldHooked == 3) return true;
    if (!game) return false;
    if (!g_probeReliable) {
        if (g_shieldTried >= 6) return false;                     // sudah menyerah: probe tidak andal di perangkat ini
        GetGameDataManager getGdm = reinterpret_cast<GetGameDataManager>(symbol(game, "_ZN15GameDataManager11getInstanceEv"));
        GetUserDataManager getUdm = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
        if (!getGdm || !getUdm) { g_shieldTried = 6; return false; }
        void* gdm = getGdm();
        void* udm = getUdm();
        if (!gdm || !udm) return false;                           // game belum siap: coba lagi nanti (tidak dihitung)
        loadGearProbe(game, &g_shieldProbe);
        if (!g_shieldProbe.byPart) { g_shieldTried = 6; return false; }
        if (!controlProbeOk(game, gdm, udm)) { g_shieldTried++; return false; }
        g_probeReliable = 1;
    }
    // Pasang hook (sekali). Kegagalan memasang hook TIDAK membatalkan probe: pembersihan tas tetap jalan.
    static const uint16_t kBagGetterHead[4] = {0xb5f0, 0x465f, 0x4656, 0x464d};   // push {r4-r7,lr}; mov r7,fp; mov r6,sl; mov r5,r9
    static const uint16_t kSortHead[4]      = {0xb570, 0x6806, 0x6845, 0x42ae};   // push {r4-r6,lr}; ldr r6,[r0]; ldr r5,[r0,#4]; cmp r6,r5
    void* bagGetter = symbol(game, "_ZN15UserDataManager18getGearInfoFromBagERSt6vectorI8GearInfoSaIS1_EE");
    void* sorter = symbol(game, "_Z13SortGearInfosRSt6vectorI8GearInfoSaIS0_EE");
    if (!(g_shieldHooked & 1) && bagGetter && hookMatches(bagGetter, kBagGetterHead)) {
        void* tramp = makeThumbTrampoline(bagGetter, 8);
        if (tramp) {
            g_bagGetterOriginal = reinterpret_cast<GetBagGearsFn>(tramp);
            if (patchThumbJump(bagGetter, reinterpret_cast<void*>(&dtpGetGearInfoFromBagHook))) g_shieldHooked |= 1;
            else g_bagGetterOriginal = nullptr;
        }
    }
    if (!(g_shieldHooked & 2) && sorter && hookMatches(sorter, kSortHead)) {
        void* tramp = makeThumbTrampoline(sorter, 8);
        if (tramp) {
            g_sortOriginal = reinterpret_cast<SortGearInfosFn>(tramp);
            if (patchThumbJump(sorter, reinterpret_cast<void*>(&dtpSortGearInfosHook))) g_shieldHooked |= 2;
            else g_sortOriginal = nullptr;
        }
    }
    return true;
}

// Pembaca isi tas yang TIDAK tersaring (dipakai pembersih/penghapus agar tetap melihat item rusak).
GetBagGearsFn rawBagGetter(void* game) {
    if (g_bagGetterOriginal) return g_bagGetterOriginal;
    return reinterpret_cast<GetBagGearsFn>(symbol(game, "_ZN15UserDataManager18getGearInfoFromBagERSt6vectorI8GearInfoSaIS1_EE"));
}
'''
anchor = '''}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_clearBagGearNative(JNIEnv* env, jclass) {'''
s = must_replace(s, anchor, SHIELD + "\n" + anchor)

# clearBagGear memakai pembaca tas asli (tidak tersaring)
s = must_replace(s,
'''    job.getBag = reinterpret_cast<GetBagGearsFn>(symbol(game, "_ZN15UserDataManager18getGearInfoFromBagERSt6vectorI8GearInfoSaIS1_EE"));
    job.remove = reinterpret_cast<RemoveGearFn>(symbol(game, "_ZN15UserDataManager21removeGearInfoFromBagERK8GearInfo"));
    if (!getUdm || !job.count || !job.getBag || !job.remove) return result(env, "GAME_SYMBOL_MISSING|clear_bag_unavailable");''',
'''    ensureGearShield(game);   // v1.3.6: pasang perisai lebih awal bila game sudah siap
    job.getBag = rawBagGetter(game);   // v1.3.6: pembaca ASLI (tanpa saringan) agar semua item, termasuk yang rusak, ikut terhapus
    job.remove = reinterpret_cast<RemoveGearFn>(symbol(game, "_ZN15UserDataManager21removeGearInfoFromBagERK8GearInfo"));
    if (!getUdm || !job.count || !job.getBag || !job.remove) return result(env, "GAME_SYMBOL_MISSING|clear_bag_unavailable");''')

# ---------------------------------------------------------------------------------------------
# 4) addGearNative: pasang perisai lebih dulu + pastikan indeks hasil generate = indeks yang diminta.
# ---------------------------------------------------------------------------------------------
s = must_replace(s,
'''    GearProbe probe{};
    loadGearProbe(game, &probe);

    // v1.3.5: coba isNew=true (normal), lalu isNew=false. Item hanya dipakai bila lolos uji crash.''',
'''    GearProbe probe{};
    loadGearProbe(game, &probe);
    ensureGearShield(game);   // v1.3.6: perisai Perlengkapan (hook saringan) dipasang sedini mungkin

    // v1.3.5: coba isNew=true (normal), lalu isNew=false. Item hanya dipakai bila lolos uji crash.''')
s = must_replace(s,
'''        if (!runGuarded(generateGearBody, &job)) return result(env, "GEAR_GENERATE_FAULTED|invalid_index_or_not_ready");
        if (job.invalid) continue;
        usable = gearLooksUsable(&probe, job.info);''',
'''        if (!runGuarded(generateGearBody, &job)) return result(env, "GEAR_GENERATE_FAULTED|invalid_index_or_not_ready");
        // v1.3.6: GearInfo.index (int pertama) HARUS sama dengan indeks yang diminta; selain itu item bukan hasil yang benar.
        { int gotIndex = -1; memcpy(&gotIndex, job.info, sizeof(gotIndex)); if (gotIndex != index) job.invalid = 1; }
        if (job.invalid) continue;
        usable = gearLooksUsable(&probe, job.info);''')

# ---------------------------------------------------------------------------------------------
# 5) purgeInvalidBagGearNative: pembaca asli + uji kontrol + katup pengaman (tidak menghapus bila probe meragukan).
# ---------------------------------------------------------------------------------------------
old_purge_start = s.index('extern "C" JNIEXPORT jstring JNICALL\nJava_com_destian_dtp_NativeGameRuntimeBridge_purgeInvalidBagGearNative')
old_purge_end = s.index('// ---------------------------------------------------------------------------------------------\n// v1.2.5 (UJI): masukkan satu entri ke panel')
NEW_PURGE = r'''extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_purgeInvalidBagGearNative(JNIEnv* env, jclass) {
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");
    GetUserDataManager getUdm = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
    PurgeJob job{};
    job.count = reinterpret_cast<GetBagCountFn>(symbol(game, "_ZN15UserDataManager11getBagCountEv"));
    job.remove = reinterpret_cast<RemoveGearFn>(symbol(game, "_ZN15UserDataManager21removeGearInfoFromBagERK8GearInfo"));
    // v1.3.6: nama simbol sudah dibetulkan (18 huruf). Sebelumnya NULL sehingga fungsi ini TIDAK PERNAH berjalan.
    job.toInt = reinterpret_cast<int (*)(void*, const void*)>(symbol(game, "_ZN15UserDataManager18getIntFromGearInfoERK8GearInfo"));
    if (!getUdm || !job.count || !job.remove || !job.toInt) return result(env, "GAME_SYMBOL_MISSING|purge_bag_unavailable");
    job.udm = getUdm();
    if (!job.udm) return result(env, "GAME_STATE_NOT_READY|udm_null");
    // Perisai + uji kontrol. Tanpa probe yang andal, TIDAK ADA item yang boleh dihapus.
    if (!ensureGearShield(game)) return result(env, gearProbeReliable() ? "GAME_STATE_NOT_READY|shield" : "GAME_STATE_NOT_READY|probe_control_pending");
    job.getBag = rawBagGetter(game);   // pembaca ASLI (tanpa saringan) supaya item rusak terlihat
    if (!job.getBag) return result(env, "GAME_SYMBOL_MISSING|purge_bag_unavailable");
    loadGearProbe(game, &job.probe);
    if (!runGuarded(purgeSnapshotBody, &job)) return result(env, "GEAR_PURGE_FAULTED|snapshot");
    if (job.bagCount <= 0 || job.vec.begin == nullptr) return result(env, "OK|scanned=0;removed=0;bag_empty");
    long bytes = static_cast<unsigned char*>(job.vec.end) - static_cast<unsigned char*>(job.vec.begin);
    if (bytes <= 0 || bytes % job.bagCount != 0) return result(env, "BAG_LAYOUT_UNKNOWN|size_mismatch");
    job.stride = static_cast<int>(bytes / job.bagCount);
    if (job.stride != kGearInfoBytes) return result(env, "BAG_LAYOUT_UNKNOWN|stride");
    if (job.bagCount > 128) return result(env, "BAG_LAYOUT_UNKNOWN|count");
    // Tahap 1: tandai item rusak (belum menghapus apa pun).
    int badIdx[128]; int bad = 0, scanned = 0;
    for (int i = 0; i < job.bagCount; i++) {
        job.target = static_cast<unsigned char*>(job.vec.begin) + static_cast<long>(i) * job.stride;
        job.intValue = 1;
        scanned++;
        bool readOk = runGuarded(purgeReadIntBody, &job);
        if (readOk && job.intValue != 0 && gearLooksUsable(&job.probe, job.target)) continue;   // item normal: jangan disentuh
        badIdx[bad++] = i;
    }
    if (bad == 0) {
        char ok[120];
        snprintf(ok, sizeof(ok), "OK|scanned=%d;bad=0;removed=0;failed=0;hook=%d;filtered=%d", scanned, g_shieldHooked, g_shieldFilteredTotal);
        return result(env, ok);
    }
    // Katup pengaman: bila SEBAGIAN BESAR tas dianggap rusak, kemungkinan probe yang salah -> jangan hapus apa pun.
    if (scanned >= 4 && bad * 2 > scanned) {
        char abortText[140];
        snprintf(abortText, sizeof(abortText), "PURGE_ABORTED|too_many_bad;scanned=%d;bad=%d;hook=%d", scanned, bad, g_shieldHooked);
        return result(env, abortText);
    }
    // Tahap 2: hapus hanya item yang ditandai rusak.
    int removed = 0, failed = 0;
    for (int b = 0; b < bad; b++) {
        job.target = static_cast<unsigned char*>(job.vec.begin) + static_cast<long>(badIdx[b]) * job.stride;
        job.removedOk = 0;
        if (runGuarded(purgeRemoveBody, &job) && job.removedOk) removed++; else failed++;
    }
    char text[140];
    snprintf(text, sizeof(text), "OK|scanned=%d;bad=%d;removed=%d;failed=%d;hook=%d;filtered=%d", scanned, bad, removed, failed, g_shieldHooked, g_shieldFilteredTotal);
    return result(env, text);
}


'''
s = s[:old_purge_start] + NEW_PURGE + s[old_purge_end:]
CPP.write_text(s, encoding="utf8")
print("cpp OK")

# =============================== JAVA: NativeGameRuntimeSync ===============================
j = SYNC.read_text(encoding="utf8")

# (a) penanda jeda percobaan ulang item (sumber lag: generate+probe+add diulang tiap ~1 dtk saat item belum bisa masuk)
j = must_replace(j,
"""    private static volatile boolean bagPurgedThisSession;   // v1.3.4""",
"""    private static volatile boolean bagPurgedThisSession;   // v1.3.4
    // v1.3.6: bila item peralatan belum bisa masuk (tas penuh / game belum siap / tidak terverifikasi), JANGAN diulang tiap
    // detik (reconcileClaimedMail dipanggil tiap 1 dtk). Tiap ulangan = generate + uji crash + tambah di thread GL -> lag.
    private static volatile long gearRetryNotBeforeMs;
    private static final long GEAR_RETRY_COOLDOWN_MS = 5000L;""")

# (b) lewati bagian item selama masa jeda
j = must_replace(j,
"""                            if (result != null && result.startsWith("OK|")) {
                                org.json.JSONArray gear = record.optJSONArray("gear");
                                int done = record.optInt("gear_done", 0), seen = 0;""",
"""                            // v1.3.6: masa jeda setelah kegagalan memasukkan item (lihat gearRetryNotBeforeMs).
                            if (result != null && result.startsWith("OK|") && record.optJSONArray("gear") != null
                                    && record.optJSONArray("gear").length() > 0
                                    && android.os.SystemClock.elapsedRealtime() < gearRetryNotBeforeMs) {
                                result = "GEAR_DEFERRED|cooldown";
                            }
                            if (result != null && result.startsWith("OK|")) {
                                org.json.JSONArray gear = record.optJSONArray("gear");
                                int done = record.optInt("gear_done", 0), seen = 0;""")

# (c) pasang jeda ketika item ditunda
j = must_replace(j,
"""                                            result = "GEAR_DEFERRED|" + gr; stop = true; break;""",
"""                                            gearRetryNotBeforeMs = android.os.SystemClock.elapsedRealtime() + GEAR_RETRY_COOLDOWN_MS;   // v1.3.6
                                            result = "GEAR_DEFERRED|" + gr; stop = true; break;""")

# (d) keepBagClean: beri tahu bila pembersihan dibatalkan katup pengaman
j = must_replace(j,
"""                        if (pr != null && pr.startsWith("OK|") && !pr.contains("removed=0")) {
                            Log.w(TAG, "Item rusak dibuang dari tas: " + pr);
                            toast(activity, "Perlengkapan dibersihkan: " + pr);
                        }""",
"""                        if (pr != null && pr.startsWith("OK|") && !pr.contains("removed=0")) {
                            Log.w(TAG, "Item rusak dibuang dari tas: " + pr);
                            toast(activity, "Perlengkapan dibersihkan: " + pr);
                        } else if (pr != null && pr.startsWith("PURGE_ABORTED")) {
                            // v1.3.6: katup pengaman native membatalkan penghapusan (terlalu banyak item dianggap rusak).
                            Log.w(TAG, "Pembersihan tas dibatalkan: " + pr);
                            toast(activity, "Pembersihan tas dibatalkan: " + pr);
                        }""")
SYNC.write_text(j, encoding="utf8")
print("java OK")

# ======================================= VERSI + CATATAN =======================================
Y = R / "kingdom-in-chaos-decompiled/apktool.yml"
y = Y.read_text(encoding="utf8")
y = must_replace(y, "versionCode: 135", "versionCode: 136")
y = must_replace(y, "versionName: 1.3.5", "versionName: 1.3.6")
Y.write_text(y, encoding="utf8")
(R / "VERSION-v1.3.6.txt").write_text(
    "v1.3.6 - Perisai Perlengkapan: perbaikan simbol getIntFromGearInfo (18 huruf), saringan item rusak di getGearInfoFromBag + SortGearInfos, "
    "pembersih tas dengan uji kontrol & katup pengaman, jeda percobaan ulang item\n", encoding="utf8")
print("versi OK")
