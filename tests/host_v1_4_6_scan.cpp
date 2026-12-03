// Tes host (x86-64) untuk pembaca-balik isi panel Pesan v1.4.6. Meng-include game_runtime_bridge.cpp apa adanya
// supaya yang diuji adalah kode produksi, bukan salinan. Fungsi game diganti tiruan yang meniru tata letak NoticesInfo
// 28 byte (+4 tipe, +8 a, +12 b, +16 penunjuk vector dalam).
#include "../dtp/native/game_runtime_bridge.cpp"
#include <vector>
#include <cassert>
#include <cstdio>

namespace {
struct Fake {
    std::vector<std::vector<unsigned char>> rows;   // tiap baris 28 byte
    bool storeOnAdd = true;                         // false = meniru addNotices yang menolak diam-diam
    int mode = 0;                                   // 0 normal, 1 byte-count tidak kelipatan 28, 2 fault saat membaca
};
Fake g_fake;

void fakePick(void*, void* vecOut, int limit) {
    RawVec* v = static_cast<RawVec*>(vecOut);
    if (g_fake.mode == 2) { volatile int* p = nullptr; *p = 1; }
    int n = static_cast<int>(g_fake.rows.size());
    if (n > limit) n = limit;
    if (n == 0) { v->begin = v->end = v->cap = nullptr; return; }
    size_t bytes = static_cast<size_t>(n) * 28 + (g_fake.mode == 1 ? 2 : 0);
    unsigned char* buf = static_cast<unsigned char*>(calloc(1, bytes));
    for (int i = 0; i < n; i++) memcpy(buf + i * 28, g_fake.rows[i].data(), 28);
    v->begin = buf; v->end = buf + bytes; v->cap = v->end;
}
void fakeDel(void* p) { free(p); }
std::vector<unsigned char> row(int type, int a, int b) {
    std::vector<unsigned char> r(28, 0);
    memcpy(r.data() + 4, &type, 4); memcpy(r.data() + 8, &a, 4); memcpy(r.data() + 12, &b, 4);
    return r;
}
void* fakeGenerate(void* sret, void*, int index, int quality, bool) {
    memset(sret, 0, 96);
    int idx = index; memcpy(sret, &idx, 4);
    int skill = 57; memcpy(static_cast<unsigned char*>(sret) + 8, &skill, 4);
    (void)quality;
    return sret;
}
int fakeToInt(void*, const void*) { return 0x2A70D939; }
void fakeAdd(void*, const NoticeRaw* info) {
    if (!g_fake.storeOnAdd) return;
    g_fake.rows.push_back(row(info->type, info->a, info->b));
}
GearNoticeJob makeJob() {
    GearNoticeJob job{};
    job.generate = fakeGenerate; job.toInt = fakeToInt; job.addNotice = fakeAdd;
    job.pick = fakePick; job.del = fakeDel; job.mgr = &g_fake;
    job.index = 679; job.quality = 5;
    job.emptyBefore = job.emptyAfter = -1;
    job.scanBeforeTotal = job.scanBeforeMatch = job.scanAfterTotal = job.scanAfterMatch = -1;
    return job;
}
}  // namespace

int main() {
    // 1) panel kosong + addNotices menyimpan -> sebelum 0/0, sesudah 1/1
    { g_fake = Fake(); GearNoticeJob j = makeJob(); addGearNoticeBody(&j);
      assert(j.invalid == 0 && j.gearInt == 0x2A70D939);
      assert(j.scanBeforeTotal == 0 && j.scanBeforeMatch == 0 && j.scanAfterTotal == 1 && j.scanAfterMatch == 1); }
    // 2) panel sudah berisi entri LAIN dan satu entri item yang sama -> match bertambah 1, total 3
    { g_fake = Fake(); g_fake.rows.push_back(row(4, 1, 100)); g_fake.rows.push_back(row(4, 6, 0x2A70D939));
      GearNoticeJob j = makeJob(); addGearNoticeBody(&j);
      assert(j.scanBeforeTotal == 2 && j.scanBeforeMatch == 1 && j.scanAfterTotal == 3 && j.scanAfterMatch == 2); }
    // 3) addNotices MENOLAK diam-diam dan panel sudah punya entri lain: uji lama (isNoticesEmpty) tertipu, pemindaian isi tidak
    { g_fake = Fake(); g_fake.storeOnAdd = false; g_fake.rows.push_back(row(4, 1, 100));
      GearNoticeJob j = makeJob(); addGearNoticeBody(&j);
      assert(j.scanBeforeTotal == 1 && j.scanAfterTotal == 1);
      assert(j.scanAfterMatch == j.scanBeforeMatch);   // tidak bertambah => NOTICE_NOT_STORED
    }
    // 4) tata letak tak masuk akal (byte bukan kelipatan 28) -> pemindaian TIDAK dipercaya (-1)
    { g_fake = Fake(); g_fake.mode = 1; g_fake.rows.push_back(row(4, 6, 1));
      GearNoticeJob j = makeJob(); addGearNoticeBody(&j);
      assert(j.scanBeforeTotal == -1 && j.scanAfterTotal == -1); }
    // 5) fault (SIGSEGV) saat membaca ditelan runGuarded, penulisan entri tetap jalan
    { g_fake = Fake(); g_fake.mode = 2;
      GearNoticeJob j = makeJob(); addGearNoticeBody(&j);
      assert(j.scanBeforeTotal == -1 && j.scanAfterTotal == -1);
      assert(g_fake.rows.size() == 1); }
    // 6) tanpa pembaca (null) -> -1, kembali ke uji lama
    { g_fake = Fake(); GearNoticeJob j = makeJob(); j.pick = nullptr; addGearNoticeBody(&j);
      assert(j.scanBeforeTotal == -1 && j.scanAfterTotal == -1); }
    printf("host_v1_4_6_scan OK\n");
    return 0;
}
