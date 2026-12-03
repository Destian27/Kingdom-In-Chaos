#include <jni.h>
#include <dlfcn.h>
#include <limits.h>
#include <setjmp.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

#ifndef RTLD_NOLOAD
#define RTLD_NOLOAD 0x00004
#endif

namespace {
using GetLevelManager = void* (*)();
using GetIntValue = int (*)(void*);
using AdjustWithSourceAndFlag = void (*)(int, int, bool);
using AdjustWithSource = bool (*)(int, int);
using GetUserDataManager = void* (*)();
using IsSwitchOn = bool (*)(void*, int);
using OnPaidOK = void (*)(void*, int);
using GetPriceManager = void* (*)();
using IncreaseCurrency = void (*)(int, int, bool);
using IncreaseCrystal = void (*)(int, int, bool);
using IncreaseLife = void (*)(int, bool);
using BalanceLifeStatus = void (*)(int*, int*);
using GetLifeMax = int (*)();

JavaVM* g_vm = nullptr;
jclass g_bridgeClass = nullptr;
jmethodID g_onCrystalsEarned = nullptr;
jmethodID g_onBarterResult = nullptr;
jmethodID g_onPromoCode = nullptr;
bool g_promoHookInstalled = false;

OnPaidOK g_onPaidOK = nullptr;
GetPriceManager g_getPriceManager = nullptr;
GetUserDataManager g_getUserDataManager = nullptr;
IsSwitchOn g_isSwitchOn = nullptr;
AdjustWithSource g_decreaseCoins = nullptr;
AdjustWithSource g_decreaseCrystals = nullptr;
IncreaseCurrency g_increaseCoins = nullptr;
IncreaseCrystal g_increaseCrystals = nullptr;
IncreaseCrystal g_originalIncreaseCrystals = nullptr;
void* g_increaseCrystalTrampoline = nullptr;
void* g_gameHandle = nullptr;
bool g_hooksInstalled = false;
bool g_crystalHookInstalled = false;

jstring result(JNIEnv* env, const char* value) {
    return env->NewStringUTF(value ? value : "UNKNOWN_ERROR");
}

void* symbol(void* handle, const char* name) {
    return handle ? dlsym(handle, name) : nullptr;
}

// v17.14.6: pelindung SIGSEGV untuk membaca saldo dari libgame.so.
// LevelManager::getInstance() sudah mengembalikan pointer saat GameActivity baru dibuat,
// tetapi data di dalamnya (DHInt) belum dimuat. LevelManager::getCoin() lalu membaca
// anggota dari pointer NULL (fault addr 0x18, DHValue::getValue) dan mematikan proses.
// Pembacaan dibungkus sigsetjmp/siglongjmp: jika game belum siap, fungsi native
// mengembalikan GAME_STATE_NOT_READY dan game tetap hidup. Fault di luar blok terlindung
// diteruskan ke handler sebelumnya (perilaku crash normal tidak berubah).
__thread sigjmp_buf* t_guardJump = nullptr;
struct sigaction g_guardPrevious;
volatile int g_guardInstalled = 0;

void guardSegvHandler(int sig, siginfo_t* info, void* context) {
    if (t_guardJump) siglongjmp(*t_guardJump, 1);
    if (g_guardPrevious.sa_flags & SA_SIGINFO) {
        if (g_guardPrevious.sa_sigaction) {
            g_guardPrevious.sa_sigaction(sig, info, context);
            return;
        }
    } else if (g_guardPrevious.sa_handler != SIG_DFL && g_guardPrevious.sa_handler != SIG_IGN) {
        g_guardPrevious.sa_handler(sig);
        return;
    }
    // Tidak ada handler lain: kembalikan ke default agar fault diulang dan crash apa adanya.
    signal(sig, SIG_DFL);
}

void installGuardHandler() {
    if (g_guardInstalled) return;
    struct sigaction action;
    memset(&action, 0, sizeof(action));
    sigemptyset(&action.sa_mask);
    action.sa_sigaction = guardSegvHandler;
    action.sa_flags = SA_SIGINFO | SA_ONSTACK;
    if (sigaction(SIGSEGV, &action, &g_guardPrevious) == 0) g_guardInstalled = 1;
}

// Menjalankan body(arg); mengembalikan false bila body menyebabkan SIGSEGV.
bool runGuarded(void (*body)(void*), void* arg) {
    installGuardHandler();
    if (!g_guardInstalled) {
        body(arg);  // handler tidak dapat dipasang: perilaku lama
        return true;
    }
    sigjmp_buf jump;
    sigjmp_buf* volatile previous = t_guardJump;
    if (sigsetjmp(jump, 1) == 0) {
        t_guardJump = &jump;
        body(arg);
        t_guardJump = previous;
        return true;
    }
    t_guardJump = previous;
    return false;
}


// ---------------------------------------------------------------------------------------------
// v1.0.9: SALDO ASLI GAME = UserDataManager::getGlobalInfo(19 Koin / 20 Kristal / 21 Koin Goblin).
// Itu persis yang dibaca label Koin/Kristal di layar (UpdateCoinLabel/UpdateCrystalLabel) dan yang diubah
// IncreaseCoin/IncreaseCrystal/IncreaseGoblinCoin. Versi lama membaca LevelManager::getCoin()/getCrystal(),
// yaitu perolehan DI DALAM level (nilai float dikali pengganda, dibaca sebagai int) -> selalu 0 di luar level.
// Akibatnya hadiah masuk ke memori tetapi verifikasi selalu "tidak cocok", dicoba ulang berkali-kali, dan
// angka di layar tidak ikut berubah. Sekarang membaca sumber yang sama dengan layar, dan memberi tahu UI.
// ---------------------------------------------------------------------------------------------
using GetGlobalInfoFn = int (*)(void*, int);
using PostNotificationFn = void (*)(void*, const char*);
using SharedNotificationCenterFn = void* (*)();
constexpr int kGlobalCoins = 19;
constexpr int kGlobalCrystals = 20;
constexpr int kGlobalGoblin = 21;
constexpr int kSourcePromo = 19;  // DataSourcesType yang dipakai game asli untuk hadiah kode promo

// Memberi tahu seluruh UI game (bar Koin/Kristal, Toko, dll.) agar menyegarkan angkanya. Harus di thread GL.
// Game asli melakukan hal yang sama setelah memberi hadiah (UIMallLayer::onHttpResponse -> "DHOnBank").
void notifyWalletChanged(void* game) {
    SharedNotificationCenterFn shared = reinterpret_cast<SharedNotificationCenterFn>(
            symbol(game, "_ZN7cocos2d20CCNotificationCenter24sharedNotificationCenterEv"));
    PostNotificationFn post = reinterpret_cast<PostNotificationFn>(
            symbol(game, "_ZN7cocos2d20CCNotificationCenter16postNotificationEPKc"));
    if (!shared || !post) return;
    void* center = shared();
    if (!center) return;
    post(center, "DHOnBank");
}

struct WalletRead {
    GetUserDataManager getUdm;
    GetGlobalInfoFn getInfo;
    BalanceLifeStatus balanceLife;
    GetLifeMax getLifeMax;
    int coins;
    int crystals;
    int goblin;
    int life;
    int secondsToNextLife;
    int lifeMax;
};

void readWalletBody(void* raw) {
    WalletRead* w = static_cast<WalletRead*>(raw);
    w->coins = w->crystals = w->goblin = -1;
    void* udm = w->getUdm();
    if (!udm) return;
    w->coins = w->getInfo(udm, kGlobalCoins);
    w->crystals = w->getInfo(udm, kGlobalCrystals);
    w->goblin = w->getInfo(udm, kGlobalGoblin);
    w->life = 0;
    w->secondsToNextLife = 0;
    w->balanceLife(&w->life, &w->secondsToNextLife);
    w->lifeMax = w->getLifeMax();
}

// false = game belum siap (SIGSEGV ditangkap); saldo tidak boleh dipakai.
bool readWalletGuarded(WalletRead* w) {
    return runGuarded(readWalletBody, w);
}

// v1.0.9: mengisi penunjuk fungsi untuk membaca saldo asli game. false bila simbol tidak ada (libgame.so lain).
bool prepareWalletRead(void* game, WalletRead* w) {
    w->getUdm = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
    w->getInfo = reinterpret_cast<GetGlobalInfoFn>(symbol(game, "_ZN15UserDataManager13getGlobalInfoE12UserDataType"));
    w->balanceLife = reinterpret_cast<BalanceLifeStatus>(symbol(game, "_Z17BalanceLifeStatusPiS_"));
    w->getLifeMax = reinterpret_cast<GetLifeMax>(symbol(game, "_Z7LifeMaxv"));
    w->coins = w->crystals = w->goblin = -1;
    w->life = w->secondsToNextLife = w->lifeMax = 0;
    return w->getUdm && w->getInfo && w->balanceLife && w->getLifeMax;
}

bool protectCode(void* address, size_t length, int protection) {
    long pageSize = sysconf(_SC_PAGESIZE);
    if (pageSize <= 0) return false;
    uintptr_t start = reinterpret_cast<uintptr_t>(address);
    uintptr_t page = start & ~static_cast<uintptr_t>(pageSize - 1);
    uintptr_t end = (start + length + static_cast<uintptr_t>(pageSize - 1)) &
            ~static_cast<uintptr_t>(pageSize - 1);
    return mprotect(reinterpret_cast<void*>(page), end - page, protection) == 0;
}

void makeThumbJump(uint8_t* out, void* destination) {
    // Thumb-2: ldr.w pc, [pc, #0]; .word destination|1
    out[0] = 0xDF; out[1] = 0xF8; out[2] = 0x00; out[3] = 0xF0;
    uint32_t target = static_cast<uint32_t>(reinterpret_cast<uintptr_t>(destination)) | 1U;
    memcpy(out + 4, &target, sizeof(target));
}

bool patchThumbJump(void* targetFunction, void* hookFunction) {
    if (!targetFunction || !hookFunction) return false;
    uint8_t* code = reinterpret_cast<uint8_t*>(reinterpret_cast<uintptr_t>(targetFunction) & ~1U);
    uint8_t patch[8];
    makeThumbJump(patch, hookFunction);
    if (!protectCode(code, sizeof(patch), PROT_READ | PROT_WRITE | PROT_EXEC)) return false;
    memcpy(code, patch, sizeof(patch));
    __builtin___clear_cache(reinterpret_cast<char*>(code), reinterpret_cast<char*>(code + sizeof(patch)));
    protectCode(code, sizeof(patch), PROT_READ | PROT_EXEC);
    return true;
}

void* makeThumbTrampoline(void* targetFunction, size_t overwrittenBytes) {
    if (!targetFunction || overwrittenBytes != 8) return nullptr;
    void* memory = mmap(nullptr, 16, PROT_READ | PROT_WRITE,
                        MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (memory == MAP_FAILED) return nullptr;
    uint8_t* trampoline = static_cast<uint8_t*>(memory);
    uint8_t* original = reinterpret_cast<uint8_t*>(reinterpret_cast<uintptr_t>(targetFunction) & ~1U);
    memcpy(trampoline, original, overwrittenBytes);
    uint8_t jump[8];
    void* resume = reinterpret_cast<void*>(reinterpret_cast<uintptr_t>(original + overwrittenBytes) | 1U);
    makeThumbJump(jump, resume);
    memcpy(trampoline + overwrittenBytes, jump, sizeof(jump));
    if (mprotect(memory, 16, PROT_READ | PROT_EXEC) != 0) {
        munmap(memory, 16);
        return nullptr;
    }
    __builtin___clear_cache(reinterpret_cast<char*>(trampoline), reinterpret_cast<char*>(trampoline + 16));
    return reinterpret_cast<void*>(reinterpret_cast<uintptr_t>(memory) | 1U);
}

JNIEnv* currentEnv(bool* attached) {
    if (attached) *attached = false;
    if (!g_vm) return nullptr;
    JNIEnv* env = nullptr;
    if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK) return env;
#if defined(__ANDROID__)
    if (g_vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return nullptr;
#else
    if (g_vm->AttachCurrentThread(reinterpret_cast<void**>(&env), nullptr) != JNI_OK) return nullptr;
#endif
    if (attached) *attached = true;
    return env;
}

void notifyBarter(int offerId, int status) {
    if (!g_vm || !g_bridgeClass || !g_onBarterResult) return;
    bool attached = false;
    JNIEnv* env = currentEnv(&attached);
    if (!env) return;
    env->CallStaticVoidMethod(g_bridgeClass, g_onBarterResult, offerId, status);
    if (env->ExceptionCheck()) env->ExceptionClear();
    if (attached) g_vm->DetachCurrentThread();
}

void notifyCrystalsEarned(int amount) {
    if (amount <= 0 || !g_vm || !g_bridgeClass || !g_onCrystalsEarned) return;
    bool attached = false;
    JNIEnv* env = currentEnv(&attached);
    if (!env) return;
    env->CallStaticVoidMethod(g_bridgeClass, g_onCrystalsEarned, amount);
    if (env->ExceptionCheck()) env->ExceptionClear();
    if (attached) g_vm->DetachCurrentThread();
}

// Replaces the native IncreaseCrystal entry while retaining its original behavior.
void dtpIncreaseCrystalHook(int amount, int source, bool playSound) {
    if (g_originalIncreaseCrystals) {
        g_originalIncreaseCrystals(amount, source, playSound);
    }
    // Count newly earned DM only; spending DM never reduces this lifetime total.
    notifyCrystalsEarned(amount);
}


// v17.14.20: dialog "Kode Hadiah" asli game (UIMallLayer::onInputPromoCode) memanggil server promo
// bawaan yang sudah mati. Fungsi itu diganti: kode dikirim ke Java (server Supabase milik DTP).
// Hanya karakter A-Z, a-z, 0-9 dan '-' yang diteruskan, maksimal 40 karakter.
void notifyPromoCode(const char* raw) {
    if (!raw || !g_vm || !g_bridgeClass || !g_onPromoCode) return;
    char clean[48];
    size_t n = 0;
    for (size_t i = 0; raw[i] != '\0' && i < 256 && n < 40; ++i) {
        const char c = raw[i];
        if ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '-') clean[n++] = c;
    }
    clean[n] = '\0';
    bool attached = false;
    JNIEnv* env = currentEnv(&attached);
    if (!env) return;
    jstring value = env->NewStringUTF(clean);
    if (value) {
        env->CallStaticVoidMethod(g_bridgeClass, g_onPromoCode, value);
        env->DeleteLocalRef(value);
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
    if (attached) g_vm->DetachCurrentThread();
}

void dtpPromoCodeHook(void* /*self*/, const char* code) {
    notifyPromoCode(code);
}

struct OfferCost {
    bool usesCoins;
    int amount;
};

int doCurrencyExchange(int offerId);

bool getOfferCost(int paymentId, OfferCost* out) {
    if (!out) return false;
    if (paymentId == 0) { *out = {false, 299}; return true; }       // Newbie Value Pack
    if (paymentId == 1) { *out = {false, 999}; return true; }       // Newbie Rich Pack
    if (paymentId >= 26 && paymentId <= 37) {                       // Hero offers
        static const int heroCosts[6] = {140, 350, 1400, 490, 490, 700};
        *out = {false, heroCosts[(paymentId - 26) % 6]};
        return true;
    }
    if (paymentId == 38) { *out = {false, 599}; return true; }      // Weekly pack
    if (paymentId == 39) { *out = {false, 99}; return true; }       // PvP ticket
    if (paymentId == 40) { *out = {false, 600}; return true; }       // 30-day VIP (v17.14.15: dibayar Kristal/DM)
    if (paymentId >= 41 && paymentId <= 48) { *out = {false, 499}; return true; } // Equipment ($4.99 equivalent)
    if (paymentId == 49) { *out = {false, 70}; return true; }        // Luck Spree (v17.14.15: dibayar Kristal/DM)
    if (paymentId == 50) { *out = {false, 560}; return true; }      // Hero bundle
    if (paymentId == 51) { *out = {false, 420}; return true; }      // Gear bundle
    if (paymentId == 52) { *out = {false, 499}; return true; }      // Seasonal offer
    if (paymentId == 53) { *out = {false, 1499}; return true; }     // Seasonal offer
    return false;
}

int purchaseOffer(void* priceManager, int paymentId) {
    if (!priceManager && g_getPriceManager) priceManager = g_getPriceManager();
    if (!priceManager || !g_onPaidOK || !g_decreaseCoins || !g_decreaseCrystals) return 5;

    // Former cash-priced currency packs now route directly to a matching
    // currency exchange. They never call onPaidOK() or the billing provider.
    if (paymentId >= 2 && paymentId <= 13) {
        return doCurrencyExchange((paymentId - 2) % 3);
    }
    if (paymentId >= 14 && paymentId <= 25) {
        return doCurrencyExchange(3 + ((paymentId - 14) % 3));
    }

    OfferCost cost{};
    if (!getOfferCost(paymentId, &cost)) return 4;

    // Luck Spree is a one-time gift in the original game. Respect its native flag.
    if (paymentId == 49 && g_getUserDataManager && g_isSwitchOn) {
        void* data = g_getUserDataManager();
        if (data && g_isSwitchOn(data, 0x31)) return 3;
    }

    // DataSourcesType 6 is the game's existing shop-purchase source.
    const bool paid = cost.usesCoins
            ? g_decreaseCoins(cost.amount, 6)
            : g_decreaseCrystals(cost.amount, 6);
    if (!paid) return cost.usesCoins ? 1 : 2;

    // Keep the original reward implementation: VIP duration, rookie packs,
    // hero unlocks, equipment and all bundled items are granted by libgame.so.
    g_onPaidOK(priceManager, paymentId);
    return 0;
}

void dtpPricePayHook(void* self, int paymentId) {
    const int status = purchaseOffer(self, paymentId);
    notifyBarter(paymentId, status);
}

int doCurrencyExchange(int offerId) {
    if (!g_decreaseCoins || !g_decreaseCrystals || !g_increaseCoins || !g_increaseCrystals) return 5;
    int cost = 0;
    int reward = 0;
    bool payWithCoins = false;
    bool rewardCoins = false;
    switch (offerId) {
        case 0: cost = 200; reward = 10000; payWithCoins = false; rewardCoins = true; break;
        case 1: cost = 700; reward = 35000; payWithCoins = false; rewardCoins = true; break;
        case 2: cost = 2400; reward = 120000; payWithCoins = false; rewardCoins = true; break;
        case 3: cost = 10000; reward = 200; payWithCoins = true; rewardCoins = false; break;
        case 4: cost = 35000; reward = 700; payWithCoins = true; rewardCoins = false; break;
        case 5: cost = 120000; reward = 2400; payWithCoins = true; rewardCoins = false; break;
        default: return -1;
    }
    const bool deducted = payWithCoins
            ? g_decreaseCoins(cost, 6)
            : g_decreaseCrystals(cost, 6);
    if (!deducted) return payWithCoins ? 1 : 2;
    if (rewardCoins) g_increaseCoins(reward, 6, true);
    else g_increaseCrystals(reward, 6, true);
    return 0;
}

void* loadGameLibrary() {
    if (g_gameHandle) return g_gameHandle;
    g_gameHandle = dlopen("libgame.so", RTLD_NOW | RTLD_NOLOAD);
    return g_gameHandle;
}

} // namespace

// ---------------------------------------------------------------------------------------------
// v1.2.3: BOS DUNIA - DAMAGE LANGSUNG DARI KARAKTER (bukan dari skor).
//
// Temuan dari bongkaran libgame.so:
//  * Skor Bos Dunia di layar/pengiriman akhir = hasil hitung "damage score" (getDamageMonsterCount), BUKAN damage per
//    pukulan. Server lama hanya mengurangi HP bos dengan skor itu saat pertarungan SELESAI.
//  * Unit::reduceHP(float damage, DamageType, Unit* attacker) mengurangi HP target lalu memanggil
//    GameManager::handleReduceHp(faction, &target->name, damage). Nama target ada di Unit + 0xE4 dan damage yang dikirim
//    adalah damage akhir yang benar-benar mengurangi HP.
//
// Hook di sini:
//  1) handleReduceHp : bila target = bos dunia (nama memuat salah satu kunci), damage dijumlahkan ke penghitung.
//     Java membaca penghitung tiap ~1 detik lalu mengirimnya ke server (aksi wb_hit) -> HP bos turun SEKETIKA.
//  2) reduceHP       : bila server menyatakan HP bos 0 / pertarungan diganti admin, pukulan berikutnya ke bos diganti
//     damage sangat besar sehingga bos MATI lewat jalur kematian normal game (animasi + hasil pertarungan).
// Kedua hook memakai trampoline 8 byte; prolog fungsi DIPERIKSA dulu (harus sama persis dengan hasil bongkaran), bila beda
// hook dibatalkan dan game berjalan normal.
// ---------------------------------------------------------------------------------------------
namespace {
using ReduceHpFn = uint32_t (*)(void*, uint32_t, int, void*);
using HandleReduceHpFn = void (*)(void*, int, const void*, uint32_t);

constexpr uintptr_t kUnitNameOffset = 0xE4;     // Unit::name (std::string COW) -- dari Unit::reduceHP
constexpr size_t kWbMaxKeys = 4;
constexpr size_t kWbKeyLen = 24;

ReduceHpFn g_origReduceHp = nullptr;
HandleReduceHpFn g_origHandleReduceHp = nullptr;
void* g_reduceHpTrampoline = nullptr;
void* g_handleReduceHpTrampoline = nullptr;
bool g_wbHooksInstalled = false;

volatile int g_wbArmed = 0;
volatile int g_wbKill = 0;
volatile int g_wbInKill = 0;
volatile uint32_t g_wbDamage = 0;
void* volatile g_wbBossUnit = nullptr;
volatile uint32_t g_wbHitCalls = 0;
volatile uint32_t g_wbMatchedCalls = 0;
uint32_t g_wbHugeBits = 0;
char g_wbKeys[kWbMaxKeys][kWbKeyLen];
volatile int g_wbKeyCount = 0;
char g_wbLastName[48];

// Cocok bila salah satu kunci (huruf kecil) menjadi bagian dari nama unit (tanpa membedakan huruf besar/kecil).
bool wbNameMatches(const char* raw) {
    if (!raw) return false;
    char name[48];
    size_t n = 0;
    for (; n < sizeof(name) - 1 && raw[n] != '\0'; ++n) {
        char c = raw[n];
        if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
        name[n] = c;
    }
    name[n] = '\0';
    if (g_wbLastName[0] == '\0' || strncmp(g_wbLastName, name, sizeof(g_wbLastName) - 1) != 0) {
        strncpy(g_wbLastName, name, sizeof(g_wbLastName) - 1);
        g_wbLastName[sizeof(g_wbLastName) - 1] = '\0';
    }
    const int count = g_wbKeyCount;
    for (int i = 0; i < count && i < static_cast<int>(kWbMaxKeys); ++i) {
        if (g_wbKeys[i][0] != '\0' && strstr(name, g_wbKeys[i]) != nullptr) return true;
    }
    return false;
}

void dtpHandleReduceHpHook(void* manager, int faction, const void* nameObject, uint32_t damageBits) {
    if (g_origHandleReduceHp) g_origHandleReduceHp(manager, faction, nameObject, damageBits);
    if (!g_wbArmed || !nameObject) return;
    __atomic_fetch_add(&g_wbHitCalls, 1U, __ATOMIC_RELAXED);
    const char* text = *reinterpret_cast<const char* const*>(nameObject);  // std::string (COW): penunjuk karakter
    if (!wbNameMatches(text)) return;
    __atomic_fetch_add(&g_wbMatchedCalls, 1U, __ATOMIC_RELAXED);
    g_wbBossUnit = reinterpret_cast<void*>(reinterpret_cast<uintptr_t>(nameObject) - kUnitNameOffset);
    if (g_wbInKill) return;  // damage pembunuh buatan tidak dihitung
    float damage = 0.0f;
    memcpy(&damage, &damageBits, sizeof(damage));
    if (!(damage > 0.0f)) return;
    const uint32_t add = damage > 2.0e9f ? 2000000000U : static_cast<uint32_t>(damage);
    __atomic_fetch_add(&g_wbDamage, add, __ATOMIC_RELAXED);
}

uint32_t dtpReduceHpHook(void* self, uint32_t damageBits, int type, void* attacker) {
    if (g_wbArmed && g_wbKill && self != nullptr && self == g_wbBossUnit) {
        g_wbInKill = 1;
        const uint32_t out = g_origReduceHp(self, g_wbHugeBits, type, attacker);
        g_wbInKill = 0;
        return out;
    }
    return g_origReduceHp(self, damageBits, type, attacker);
}

// Prolog Thumb yang diharapkan (hasil bongkaran): semua instruksi tidak bergantung PC, aman disalin ke trampoline.
bool wbPrologMatches(void* function, const uint16_t* expected, size_t halfwords) {
    if (!function) return false;
    const uint16_t* code = reinterpret_cast<const uint16_t*>(reinterpret_cast<uintptr_t>(function) & ~1U);
    for (size_t i = 0; i < halfwords; ++i) {
        if (code[i] != expected[i]) return false;
    }
    return true;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_installWorldBossHooksNative(JNIEnv* env, jclass) {
    if (g_wbHooksInstalled) return result(env, "OK|wb_hooks_already_installed");
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");
    void* reduceHp = symbol(game, "_ZN4Unit8reduceHPEf10DamageTypePS_");
    void* handleHp = symbol(game, "_ZN11GameManager14handleReduceHpE11UnitFactionRKSsf");
    if (!reduceHp || !handleHp) return result(env, "WB_SYMBOL_MISSING|world_boss_live_damage_off");
    static const uint16_t kReduceProlog[4] = {0xB5F0, 0x4657, 0x464E, 0x4645};  // push {r4-r7,lr}; mov r7,r10; mov r6,r9; mov r5,r8
    static const uint16_t kHandleProlog[4] = {0xB5F8, 0x1C0C, 0x1C16, 0x1C1F};  // push {r3-r7,lr}; mov r4,r1; mov r6,r2; mov r7,r3
    if (!wbPrologMatches(reduceHp, kReduceProlog, 4) || !wbPrologMatches(handleHp, kHandleProlog, 4)) {
        return result(env, "WB_PROLOG_MISMATCH|libgame_berbeda_hook_dibatalkan");
    }
    const float huge = 1.0e12f;
    memcpy(&g_wbHugeBits, &huge, sizeof(huge));
    g_reduceHpTrampoline = makeThumbTrampoline(reduceHp, 8);
    g_handleReduceHpTrampoline = makeThumbTrampoline(handleHp, 8);
    if (!g_reduceHpTrampoline || !g_handleReduceHpTrampoline) return result(env, "WB_TRAMPOLINE_FAILED");
    g_origReduceHp = reinterpret_cast<ReduceHpFn>(g_reduceHpTrampoline);
    g_origHandleReduceHp = reinterpret_cast<HandleReduceHpFn>(g_handleReduceHpTrampoline);
    // Hook damage dipasang lebih dulu; hook pembunuh sesudahnya. Bila yang kedua gagal, hanya fitur "mati seketika" yang hilang.
    if (!patchThumbJump(handleHp, reinterpret_cast<void*>(&dtpHandleReduceHpHook))) return result(env, "WB_HOOK_DAMAGE_FAILED");
    if (!patchThumbJump(reduceHp, reinterpret_cast<void*>(&dtpReduceHpHook))) {
        g_wbHooksInstalled = true;
        return result(env, "OK|wb_damage_hook_only");
    }
    g_wbHooksInstalled = true;
    return result(env, "OK|wb_damage_and_kill_hooks");
}

// keys: nama boss dipisah koma (huruf kecil), mis. "alchemist,beholder,centaur". Mengosongkan penghitung dan tanda mati.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_wbArmNative(JNIEnv* env, jclass, jstring keys) {
    if (!g_wbHooksInstalled || !keys) return JNI_FALSE;
    const char* raw = env->GetStringUTFChars(keys, nullptr);
    if (!raw) return JNI_FALSE;
    g_wbArmed = 0;
    g_wbKill = 0;
    g_wbKeyCount = 0;
    memset(g_wbKeys, 0, sizeof(g_wbKeys));
    int count = 0;
    size_t len = 0;
    for (size_t i = 0;; ++i) {
        const char c = raw[i];
        if (c == ',' || c == '\0') {
            if (len > 0 && count < static_cast<int>(kWbMaxKeys)) { g_wbKeys[count][len] = '\0'; ++count; }
            len = 0;
            if (c == '\0') break;
            continue;
        }
        if (count >= static_cast<int>(kWbMaxKeys)) continue;
        char lower = c;
        if (lower >= 'A' && lower <= 'Z') lower = static_cast<char>(lower - 'A' + 'a');
        const bool ok = (lower >= 'a' && lower <= 'z') || (lower >= '0' && lower <= '9') || lower == '_' || lower == '-';
        if (ok && len < kWbKeyLen - 1) g_wbKeys[count][len++] = lower;
    }
    env->ReleaseStringUTFChars(keys, raw);
    if (count <= 0) return JNI_FALSE;
    g_wbKeyCount = count;
    g_wbDamage = 0;
    g_wbBossUnit = nullptr;
    g_wbInKill = 0;
    g_wbHitCalls = 0;
    g_wbMatchedCalls = 0;
    g_wbLastName[0] = '\0';
    g_wbArmed = 1;
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_wbDisarmNative(JNIEnv*, jclass) {
    g_wbArmed = 0;
    g_wbKill = 0;
    g_wbBossUnit = nullptr;
}

// Mengambil damage yang terkumpul sejak panggilan terakhir (dan mengosongkannya).
extern "C" JNIEXPORT jlong JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_wbTakeDamageNative(JNIEnv*, jclass) {
    return static_cast<jlong>(__atomic_exchange_n(&g_wbDamage, 0U, __ATOMIC_RELAXED));
}

extern "C" JNIEXPORT void JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_wbSetKillNative(JNIEnv*, jclass, jboolean kill) {
    g_wbKill = kill ? 1 : 0;
}

// Ringkasan untuk log/diagnosa: apakah hook menangkap pukulan dan nama unit terakhir yang dilihat.
extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_wbStatusNative(JNIEnv* env, jclass) {
    char buffer[160];
    snprintf(buffer, sizeof(buffer), "hooks=%d armed=%d kill=%d boss=%d calls=%u matched=%u last=%s",
             g_wbHooksInstalled ? 1 : 0, g_wbArmed, g_wbKill, g_wbBossUnit ? 1 : 0,
             static_cast<unsigned>(g_wbHitCalls), static_cast<unsigned>(g_wbMatchedCalls), g_wbLastName);
    return result(env, buffer);
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass local = env->FindClass("com/destian/dtp/NativeGameRuntimeBridge");
    if (!local) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return JNI_VERSION_1_6;
    }
    g_bridgeClass = static_cast<jclass>(env->NewGlobalRef(local));
    env->DeleteLocalRef(local);
    if (g_bridgeClass) {
        g_onCrystalsEarned = env->GetStaticMethodID(g_bridgeClass, "onCrystalsEarned", "(I)V");
        if (env->ExceptionCheck()) env->ExceptionClear();
        g_onBarterResult = env->GetStaticMethodID(g_bridgeClass, "onBarterResult", "(II)V");
        if (env->ExceptionCheck()) env->ExceptionClear();
        g_onPromoCode = env->GetStaticMethodID(g_bridgeClass, "onPromoCodeEntered", "(Ljava/lang/String;)V");
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_applyEconomyNative(
        JNIEnv* env, jclass, jlong targetCoins, jlong targetCrystals, jlong targetGoblinCoins,
        jlong targetEventEyes) {
    if (targetCoins < -1 || targetCoins > INT_MAX ||
        targetCrystals < -1 || targetCrystals > INT_MAX ||
        targetGoblinCoins < -1 || targetGoblinCoins > INT_MAX ||
        targetEventEyes < -1 || targetEventEyes > INT_MAX ||
        (targetCoins < 0 && targetCrystals < 0 && targetGoblinCoins < 0 && targetEventEyes < 0)) {
        return result(env, "UNSUPPORTED_RANGE|native_int_balance_required");
    }
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");

    const bool needWallet = targetCoins >= 0 || targetCrystals >= 0 || targetGoblinCoins >= 0;
    AdjustWithSourceAndFlag increaseCoins = reinterpret_cast<AdjustWithSourceAndFlag>(symbol(game, "_Z12IncreaseCoini15DataSourcesTypeb"));
    AdjustWithSource decreaseCoins = reinterpret_cast<AdjustWithSource>(symbol(game, "_Z12DecreaseCoini15DataSourcesType"));
    AdjustWithSourceAndFlag increaseCrystals = reinterpret_cast<AdjustWithSourceAndFlag>(symbol(game, "_Z15IncreaseCrystali15DataSourcesTypeb"));
    AdjustWithSource decreaseCrystals = reinterpret_cast<AdjustWithSource>(symbol(game, "_Z15DecreaseCrystali15DataSourcesType"));
    using AdjustWithFlag = void (*)(int, bool);
    using AdjustSimple = void (*)(int);
    AdjustWithFlag increaseGoblin = reinterpret_cast<AdjustWithFlag>(symbol(game, "_Z18IncreaseGoblinCoinib"));
    AdjustSimple decreaseGoblin = reinterpret_cast<AdjustSimple>(symbol(game, "_Z18DecreaseGoblinCoini"));
    GetUserDataManager getUserDataManager = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
    using SetGlobalInfo = void (*)(void*, int, int);
    GetGlobalInfoFn getGlobalInfo = reinterpret_cast<GetGlobalInfoFn>(symbol(game, "_ZN15UserDataManager13getGlobalInfoE12UserDataType"));
    SetGlobalInfo setGlobalInfo = reinterpret_cast<SetGlobalInfo>(symbol(game, "_ZN15UserDataManager13setGlobalInfoE12UserDataTypei"));

    if (!getUserDataManager || !getGlobalInfo ||
        (targetCoins >= 0 && (!increaseCoins || !decreaseCoins)) ||
        (targetCrystals >= 0 && (!increaseCrystals || !decreaseCrystals)) ||
        (targetGoblinCoins >= 0 && (!increaseGoblin || !decreaseGoblin)) ||
        (targetEventEyes >= 0 && !setGlobalInfo)) {
        return result(env, "GAME_SYMBOL_MISSING|unsupported_libgame_build");
    }

    WalletRead before{};
    if (!prepareWalletRead(game, &before)) return result(env, "GAME_SYMBOL_MISSING|unsupported_libgame_build");
    if (needWallet && !runGuarded(readWalletBody, &before)) {
        return result(env, "GAME_STATE_NOT_READY|economy_read_faulted");
    }
    void* userDataManager = getUserDataManager();
    if (!userDataManager) return result(env, "USER_DATA_MANAGER_NOT_READY");
    const int beforeEventEyes = targetEventEyes >= 0 ? getGlobalInfo(userDataManager, 0x85) : -1;
    if ((targetCoins >= 0 && before.coins < 0) || (targetCrystals >= 0 && before.crystals < 0) ||
        (targetGoblinCoins >= 0 && before.goblin < 0) || (targetEventEyes >= 0 && beforeEventEyes < 0)) {
        return result(env, "INVALID_NATIVE_BALANCE");
    }

    const int wantedCoins = static_cast<int>(targetCoins);
    const int wantedCrystals = static_cast<int>(targetCrystals);
    const int wantedGoblin = static_cast<int>(targetGoblinCoins);
    const int wantedEventEyes = static_cast<int>(targetEventEyes);
    bool coinsOk = true, crystalsOk = true;
    if (targetCoins >= 0) {
        if (wantedCoins >= before.coins) increaseCoins(wantedCoins - before.coins, 0, true);
        else coinsOk = decreaseCoins(before.coins - wantedCoins, 0);
    }
    if (targetCrystals >= 0) {
        if (wantedCrystals >= before.crystals) increaseCrystals(wantedCrystals - before.crystals, 0, true);
        else crystalsOk = decreaseCrystals(before.crystals - wantedCrystals, 0);
    }
    if (targetGoblinCoins >= 0) {
        if (wantedGoblin >= before.goblin) increaseGoblin(wantedGoblin - before.goblin, true);
        else decreaseGoblin(before.goblin - wantedGoblin);
    }
    if (targetEventEyes >= 0 && beforeEventEyes != wantedEventEyes) {
        setGlobalInfo(userDataManager, 0x85, wantedEventEyes);
    }

    WalletRead after{};
    prepareWalletRead(game, &after);
    if (needWallet) runGuarded(readWalletBody, &after);
    const int afterEventEyes = targetEventEyes >= 0 ? getGlobalInfo(userDataManager, 0x85) : -1;
    const bool verified = coinsOk && crystalsOk &&
            (targetCoins < 0 || after.coins == wantedCoins) &&
            (targetCrystals < 0 || after.crystals == wantedCrystals) &&
            (targetGoblinCoins < 0 || after.goblin == wantedGoblin) &&
            (targetEventEyes < 0 || afterEventEyes == wantedEventEyes);
    notifyWalletChanged(game);
    char message[240];
    snprintf(message, sizeof(message), "%s|coins=%d/%d|crystals=%d/%d|goblin=%d/%d|event_eyes=%d/%d",
             verified ? "OK" : "APPLY_MISMATCH", after.coins, wantedCoins,
             after.crystals, wantedCrystals, after.goblin, wantedGoblin, afterEventEyes, wantedEventEyes);
    return result(env, message);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_installEconomyHooksNative(JNIEnv* env, jclass) {
    if (g_hooksInstalled) return result(env, "OK|hooks_already_installed");
    if (!g_onCrystalsEarned || !g_onBarterResult || !g_bridgeClass) {
        return result(env, "BRIDGE_CALLBACK_UNAVAILABLE");
    }
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");

    void* pay = symbol(game, "_ZN12PriceManager3payEi");
    g_onPaidOK = reinterpret_cast<OnPaidOK>(symbol(game, "_ZN12PriceManager8onPaidOKEi"));
    g_getPriceManager = reinterpret_cast<GetPriceManager>(symbol(game, "_ZN12PriceManager11getInstanceEv"));
    g_getUserDataManager = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
    g_isSwitchOn = reinterpret_cast<IsSwitchOn>(symbol(game, "_ZN15UserDataManager10isSwitchOnE12UserDataType"));
    g_decreaseCoins = reinterpret_cast<AdjustWithSource>(symbol(game, "_Z12DecreaseCoini15DataSourcesType"));
    g_decreaseCrystals = reinterpret_cast<AdjustWithSource>(symbol(game, "_Z15DecreaseCrystali15DataSourcesType"));
    g_increaseCoins = reinterpret_cast<IncreaseCurrency>(symbol(game, "_Z12IncreaseCoini15DataSourcesTypeb"));
    g_increaseCrystals = reinterpret_cast<IncreaseCrystal>(symbol(game, "_Z15IncreaseCrystali15DataSourcesTypeb"));
    if (!pay || !g_onPaidOK || !g_getPriceManager || !g_decreaseCoins || !g_decreaseCrystals ||
        !g_increaseCoins || !g_increaseCrystals || !g_getUserDataManager || !g_isSwitchOn) {
        return result(env, "GAME_SYMBOL_MISSING|barter_hooks_not_installed");
    }

    void* crystalEntry = symbol(game, "_Z15IncreaseCrystali15DataSourcesTypeb");
    if (!g_crystalHookInstalled) {
        g_increaseCrystalTrampoline = makeThumbTrampoline(crystalEntry, 8);
        if (!g_increaseCrystalTrampoline) return result(env, "CRYSTAL_TRAMPOLINE_FAILED");
        g_originalIncreaseCrystals = reinterpret_cast<IncreaseCrystal>(g_increaseCrystalTrampoline);
        if (!patchThumbJump(crystalEntry, reinterpret_cast<void*>(&dtpIncreaseCrystalHook))) {
            return result(env, "CRYSTAL_HOOK_FAILED");
        }
        g_crystalHookInstalled = true;
    }
    if (!patchThumbJump(pay, reinterpret_cast<void*>(&dtpPricePayHook))) {
        return result(env, "PRICE_HOOK_FAILED|real_money_path_remains_blocked");
    }
    // v17.14.20: dialog Kode Hadiah asli. Tidak fatal bila gagal (dialog lama tetap berjalan).
    if (!g_promoHookInstalled && g_onPromoCode) {
        void* promo = symbol(game, "_ZN11UIMallLayer16onInputPromoCodeEPKc");
        if (promo && patchThumbJump(promo, reinterpret_cast<void*>(&dtpPromoCodeHook))) {
            g_promoHookInstalled = true;
        }
    }
    g_hooksInstalled = true;
    return result(env, g_promoHookInstalled ? "OK|native_barter_dm_progress_and_promo_active"
                                            : "OK|native_barter_and_dm_progress_active");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_performBarterNative(JNIEnv* env, jclass, jint offerId) {
    if (!g_hooksInstalled) return result(env, "HOOKS_NOT_READY");
    int status = 4;
    if (offerId >= 0 && offerId <= 5) {
        status = doCurrencyExchange(offerId);
    } else {
        // Overlay offer IDs 6+ map to the original in-game product/reward IDs.
        int paymentId = -1;
        if (offerId == 6) paymentId = 40;       // VIP 30 days
        else if (offerId == 7) paymentId = 49;  // Luck Spree
        else if (offerId == 8) paymentId = 0;   // Newbie Value
        else if (offerId == 9) paymentId = 1;   // Newbie Rich
        else if (offerId >= 10 && offerId <= 17) paymentId = 41 + (offerId - 10);
        else if (offerId == 18) paymentId = 50; // Hero pack
        else if (offerId == 19) paymentId = 51; // Gear pack
        else if (offerId == 20) paymentId = 38; // Weekly pack
        else if (offerId == 21) paymentId = 39; // PvP ticket
        else if (offerId == 22) paymentId = 52;
        else if (offerId == 23) paymentId = 53;
        if (paymentId >= 0) status = purchaseOffer(g_getPriceManager(), paymentId);
    }
    switch (status) {
        case 0: return result(env, "OK|barter_complete");
        case 1: return result(env, "INSUFFICIENT_COINS");
        case 2: return result(env, "INSUFFICIENT_DM");
        case 3: return result(env, "ALREADY_CLAIMED");
        case 5: return result(env, "NATIVE_NOT_READY");
        default: return result(env, "OFFER_UNAVAILABLE");
    }
}


extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_applyWalletTargetsNative(
        JNIEnv* env, jclass, jint targetCoins, jint targetCrystals,
        jint targetGoblinCoins, jint targetLife, jint targetEventEyes) {
    if (targetCoins < 0 || targetCrystals < 0 || targetGoblinCoins < 0 ||
        targetLife < 0 || targetEventEyes < 0 || targetCoins > INT_MAX || targetCrystals > INT_MAX ||
        targetGoblinCoins > INT_MAX || targetLife > 24) {
        return result(env, "UNSUPPORTED_RANGE|invalid_mail_wallet_target");
    }
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");

    AdjustWithSourceAndFlag increaseCoins = reinterpret_cast<AdjustWithSourceAndFlag>(symbol(game, "_Z12IncreaseCoini15DataSourcesTypeb"));
    AdjustWithSourceAndFlag increaseCrystals = reinterpret_cast<AdjustWithSourceAndFlag>(symbol(game, "_Z15IncreaseCrystali15DataSourcesTypeb"));
    using IncreaseGoblin = void (*)(int, bool);
    IncreaseGoblin increaseGoblin = reinterpret_cast<IncreaseGoblin>(symbol(game, "_Z18IncreaseGoblinCoinib"));
    IncreaseLife increaseLife = reinterpret_cast<IncreaseLife>(symbol(game, "_Z12IncreaseLifeib"));

    WalletRead before{};
    if (!prepareWalletRead(game, &before) || !increaseCoins || !increaseCrystals || !increaseGoblin || !increaseLife) {
        return result(env, "GAME_SYMBOL_MISSING|mail_reward_bridge_unavailable");
    }
    if (!runGuarded(readWalletBody, &before)) return result(env, "GAME_STATE_NOT_READY|wallet_read_faulted");
    const int beforeCoins = before.coins;
    const int beforeCrystals = before.crystals;
    const int beforeGoblin = before.goblin;
    const int beforeLife = before.life;
    const int lifeMax = before.lifeMax;
    if (beforeCoins < 0 || beforeCrystals < 0 || beforeGoblin < 0 ||
        beforeLife < 0 || lifeMax <= 0 || lifeMax > 24) {
        return result(env, "INVALID_NATIVE_BALANCE|mail_reward");
    }

    // Targets are monotonic: a retry never deducts a balance or applies the same
    // reward twice. The Java journal stores targets before this function is called.
    // v1.0.9: source = kSourcePromo (19), nilai yang sama dipakai game asli untuk hadiah kode promo.
    if (beforeCoins < targetCoins) increaseCoins(targetCoins - beforeCoins, kSourcePromo, true);
    if (beforeCrystals < targetCrystals) increaseCrystals(targetCrystals - beforeCrystals, kSourcePromo, true);
    if (beforeGoblin < targetGoblinCoins) increaseGoblin(targetGoblinCoins - beforeGoblin, true);
    const int safeLifeTarget = targetLife > lifeMax ? lifeMax : targetLife;
    if (beforeLife < safeLifeTarget) increaseLife(safeLifeTarget - beforeLife, true);

    // v1.1.1: Mata Event ada di UserDataManager slot 0x85 (sama dengan IncreaseFestivalActivityScorePoint).
    int eyesAfter = -1;
    {
        GetUserDataManager getUdm = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
        GetGlobalInfoFn getInfo = reinterpret_cast<GetGlobalInfoFn>(symbol(game, "_ZN15UserDataManager13getGlobalInfoE12UserDataType"));
        using SetGlobalInfoFn = void (*)(void*, int, int);
        SetGlobalInfoFn setInfo = reinterpret_cast<SetGlobalInfoFn>(symbol(game, "_ZN15UserDataManager13setGlobalInfoE12UserDataTypei"));
        void* udm = getUdm ? getUdm() : nullptr;
        if (targetEventEyes > 0 && (!udm || !getInfo || !setInfo)) {
            return result(env, "GAME_SYMBOL_MISSING|event_eyes_bridge_unavailable");
        }
        if (udm && getInfo) {
            int beforeEyes = getInfo(udm, 0x85);
            if (beforeEyes < 0) return result(env, "INVALID_NATIVE_BALANCE|event_eyes");
            if (targetEventEyes > beforeEyes && setInfo) setInfo(udm, 0x85, targetEventEyes);
            eyesAfter = getInfo(udm, 0x85);
        }
    }

    WalletRead after{};
    prepareWalletRead(game, &after);
    if (!runGuarded(readWalletBody, &after)) return result(env, "APPLY_MISMATCH|wallet_reread_faulted");
    // Segarkan label Koin/Kristal/Daging di layar yang sedang terbuka.
    notifyWalletChanged(game);
    const bool ok = after.coins >= targetCoins && after.crystals >= targetCrystals &&
        after.goblin >= targetGoblinCoins && after.life >= safeLifeTarget &&
        after.life <= after.lifeMax && after.lifeMax > 0 && after.lifeMax <= 24 &&
        eyesAfter >= targetEventEyes;
    char text[240];
    snprintf(text, sizeof(text), "%s|coins=%d|dm=%d|goblin=%d|life=%d/%d|eyes=%d",
        ok ? "OK" : "APPLY_MISMATCH", after.coins, after.crystals, after.goblin, after.life, after.lifeMax, eyesAfter);
    return result(env, text);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_getWalletNative(JNIEnv* env, jclass) {
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");
    WalletRead w{};
    if (!prepareWalletRead(game, &w)) return result(env, "GAME_SYMBOL_MISSING");
    // Dibaca lewat pelindung SIGSEGV agar game tidak crash bila data belum dimuat.
    if (!readWalletGuarded(&w)) return result(env, "GAME_STATE_NOT_READY|wallet_read_faulted");
    if (w.coins < 0 || w.crystals < 0 || w.goblin < 0) return result(env, "GAME_STATE_NOT_READY");
    int eyes = 0;
    {
        GetUserDataManager getUdm = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
        GetGlobalInfoFn getInfo = reinterpret_cast<GetGlobalInfoFn>(symbol(game, "_ZN15UserDataManager13getGlobalInfoE12UserDataType"));
        void* udm = getUdm ? getUdm() : nullptr;
        if (udm && getInfo) { eyes = getInfo(udm, 0x85); if (eyes < 0) eyes = 0; }
    }
    char text[220];
    snprintf(text, sizeof(text), "coins=%d;dm=%d;goblin=%d;life=%d;life_max=%d;eyes=%d",
             w.coins, w.crystals, w.goblin, w.life, w.lifeMax, eyes);
    return result(env, text);
}

// ---------------------------------------------------------------------------------------------
// v1.1.2: masukkan SATU item peralatan ke tas game (hadiah Surat admin).
// Alur asli game (dari disassembly libgame.so, armeabi-v7a):
//   GameDataManager::generatingGearByIndex(int index, GearQualityType q, bool isNew) -> GearInfo (sret)
//     ABI: r0 = pointer GearInfo (sret), r1 = this (GameDataManager), r2 = index, r3 = kualitas, [sp] = isNew.
//   UserDataManager::addGearInfoToBag(const GearInfo&) -> bool (false bila tas penuh). isNew=true menyalakan
//     penanda "baru" (UserDataType 116) dan memberi tahu GoogleAchievementManager::onGetGear.
// BELUM DIUJI di perangkat. Dipanggil di thread GL dan dibungkus runGuarded agar game tidak crash
// bila index tidak ada / data game belum siap (hasil: GEAR_GENERATE_FAULTED / GAME_STATE_NOT_READY).
// Java menulis jurnal per unit, jadi retry tidak menggandakan item yang sudah masuk.
// ---------------------------------------------------------------------------------------------
namespace {
using GenerateGearFn = void* (*)(void* sret, void* self, int index, int quality, bool isNew);
using AddGearToBagFn = bool (*)(void* userDataManager, const void* gearInfo);
using GetGameDataManager = void* (*)();

using CompareGearFn = bool (*)(const void*, const void*);

// v1.3.5: "uji crash" persis jalur yang menabrak saat Perlengkapan dibuka (SortGearInfos -> CompareGearByPart).
// Item yang pointer datanya kosong lolos cek getIntFromGearInfo != 0 tetapi crash di sini. Dipanggil di dalam runGuarded.
struct GearProbe {
    CompareGearFn byPart, full, byRequired, bySkill;
    const void* info;
};
void gearProbeBody(void* arg) {
    GearProbe* p = static_cast<GearProbe*>(arg);
    if (p->byPart) p->byPart(p->info, p->info);
    if (p->full) p->full(p->info, p->info);
    if (p->byRequired) p->byRequired(p->info, p->info);
    if (p->bySkill) p->bySkill(p->info, p->info);
}
bool gearLooksUsable(GearProbe* p, const void* info) {
    p->info = info;
    return runGuarded(gearProbeBody, p);
}
void loadGearProbe(void* game, GearProbe* p) {
    p->byPart = reinterpret_cast<CompareGearFn>(symbol(game, "_Z17CompareGearByPartRK8GearInfoS1_"));
    p->full = reinterpret_cast<CompareGearFn>(symbol(game, "_Z11CompareGearRK8GearInfoS1_"));
    p->byRequired = reinterpret_cast<CompareGearFn>(symbol(game, "_Z26CompareGearByRequiredLevelRK8GearInfoS1_"));
    p->bySkill = reinterpret_cast<CompareGearFn>(symbol(game, "_Z18CompareGearBySkillRK8GearInfoS1_"));
}

// v1.3.6: deklarasi maju perisai Perlengkapan (definisi ada setelah struct RawVec, di bawah).
bool ensureGearShield(void* game);
bool gearProbeReliable();

struct AddGearJob {
    GenerateGearFn generate;
    AddGearToBagFn addToBag;
    void* gdm;
    void* udm;
    int index;
    int quality;
    bool isNew;
    alignas(8) unsigned char info[96];  // GearInfo ~24 byte; sisanya cadangan agar aman
    int added;                          // 1 = masuk tas, 0 = tas penuh
    int generated;
    int invalid;                        // 1 = item kosong, tidak dimasukkan
    int (*toInt)(void*, const void*);   // getIntFromGearInfo (opsional)
    int (*bagCount)(void*);             // getBagCount (opsional) untuk verifikasi
    int before;                         // isi tas sebelum menambah
    int after;                          // isi tas sesudah menambah
    int verifyFailed;                   // 1 = addGearInfoToBag "berhasil" tetapi isi tas tidak bertambah
};

void generateGearBody(void* arg) {
    AddGearJob* job = static_cast<AddGearJob*>(arg);
    memset(job->info, 0, sizeof(job->info));
    job->generate(job->info, job->gdm, job->index, job->quality, job->isNew);
    job->generated = 1;
    if (job->toInt && job->toInt(job->udm, job->info) == 0) job->invalid = 1;
}

void addToBagBody(void* arg) {
    AddGearJob* job = static_cast<AddGearJob*>(arg);
    // v1.3.7: addGearInfoToBag mengembalikan 1 hanya setelah menulis item ke slot kosong, dan 0 bila tidak ada slot kosong
    // (terbukti dari bongkaran 0x2e1958: jalur sukses `movs r0,#1`, jalur tas penuh `movs r0,#0`).
    // JANGAN verifikasi dengan getBagCount(): fungsi itu mengembalikan KAPASITAS tas (20 x halaman terbuka, mis. 40),
    // bukan jumlah item, jadi nilainya tidak pernah bertambah -> dulu selalu salah lapor BAG_VERIFY_FAILED dan Java
    // mengulang tiap 5 dtk (item masuk berulang-ulang). Verifikasi sebenarnya dilakukan addGearNative lewat isi tas.
    job->added = job->addToBag(job->udm, job->info) ? 1 : 0;
}

// Hex 32 byte pertama GearInfo (untuk diagnosis di layar: pointer data kosong = 00000000).
void hexInfo(const unsigned char* info, char* out, size_t cap) {
    size_t n = 0;
    for (int i = 0; i < 32 && n + 3 < cap; i++) n += snprintf(out + n, cap - n, "%02x", info[i]);
    out[n < cap ? n : cap - 1] = 0;
}
}  // namespace

// ---------------------------------------------------------------------------------------------
// v1.3.2: hapus SEMUA perlengkapan di tas. Perlengkapan yang dipakai hero tersimpan terpisah (getHeroGearInfo),
// jadi tidak ikut tersentuh. Alur: getBagCount() -> getGearInfoFromBag(vector&) (salinan isi tas) -> untuk tiap
// elemen removeGearInfoFromBag(elemen), masing-masing dibungkus runGuarded agar satu item rusak tidak menghentikan
// semuanya. Ukuran elemen = (end-begin)/getBagCount().
// BELUM DIUJI di perangkat; tanda tangan getGearInfoFromBag/removeGearInfoFromBag diambil dari nama simbol.
// ---------------------------------------------------------------------------------------------
namespace {
struct RawVec { void* begin; void* end; void* cap; };
using GetBagCountFn = int (*)(void* udm);
using GetBagGearsFn = void* (*)(void* udm, RawVec* out);
using RemoveGearFn = bool (*)(void* udm, const void* gearInfo);
struct ClearBagJob {
    GetBagCountFn count; GetBagGearsFn getBag; RemoveGearFn remove;
    void* udm; RawVec vec; int bagCount; int stride; int removed; int failed;
    unsigned char* target;
};
void clearBagSnapshotBody(void* arg) {
    ClearBagJob* job = static_cast<ClearBagJob*>(arg);
    job->bagCount = job->count(job->udm);
    memset(&job->vec, 0, sizeof(job->vec));
    job->getBag(job->udm, &job->vec);
}
void clearBagRemoveBody(void* arg) {
    ClearBagJob* job = static_cast<ClearBagJob*>(arg);
    if (job->remove(job->udm, job->target)) job->removed++; else job->failed++;
}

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

// v1.4.7: alasan 'uji kontrol belum selesai' kini memuat jumlah percobaan (try=n/6) supaya admin melihat kemajuan pemanasan.
jstring probePendingResult(JNIEnv* env) {
    char text[96];
    snprintf(text, sizeof(text), "GAME_STATE_NOT_READY|probe_control_pending;try=%d/6", static_cast<int>(g_shieldTried));
    return result(env, text);
}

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

// v1.3.7: hitung isi tas SEBENARNYA. getGearInfoFromBag menyalin tiap slot terisi (maks 80 slot) sebagai GearInfo 24 byte,
// jadi jumlah item = (end-begin)/24. `matches` = berapa item yang int-nya sama dengan item yang akan/telah ditambahkan.
struct BagScanJob {
    GetBagGearsFn getBag; int (*toInt)(void*, const void*);
    void* udm; const void* wantInfo; int wantInt; bool haveWant;
    RawVec vec; int total; int matches;
};
void bagScanBody(void* arg) {
    BagScanJob* j = static_cast<BagScanJob*>(arg);
    j->total = -1; j->matches = 0;
    if (j->toInt && j->wantInfo && !j->haveWant) { j->wantInt = j->toInt(j->udm, j->wantInfo); j->haveWant = true; }
    memset(&j->vec, 0, sizeof(j->vec));
    j->getBag(j->udm, &j->vec);
    if (!j->vec.begin || j->vec.end <= j->vec.begin) { j->total = 0; return; }
    long bytes = static_cast<unsigned char*>(j->vec.end) - static_cast<unsigned char*>(j->vec.begin);
    if (bytes % kGearInfoBytes != 0) return;
    int n = static_cast<int>(bytes / kGearInfoBytes);
    if (n > kMaxFilterItems) return;
    j->total = n;
    if (j->toInt && j->haveWant) {
        unsigned char* base = static_cast<unsigned char*>(j->vec.begin);
        for (int i = 0; i < n; i++) if (j->toInt(j->udm, base + static_cast<long>(i) * kGearInfoBytes) == j->wantInt) j->matches++;
    }
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_clearBagGearNative(JNIEnv* env, jclass) {
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");
    GetUserDataManager getUdm = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
    ClearBagJob job{};
    job.count = reinterpret_cast<GetBagCountFn>(symbol(game, "_ZN15UserDataManager11getBagCountEv"));
    ensureGearShield(game);   // v1.3.6: pasang perisai lebih awal bila game sudah siap
    job.getBag = rawBagGetter(game);   // v1.3.6: pembaca ASLI (tanpa saringan) agar semua item, termasuk yang rusak, ikut terhapus
    job.remove = reinterpret_cast<RemoveGearFn>(symbol(game, "_ZN15UserDataManager21removeGearInfoFromBagERK8GearInfo"));
    if (!getUdm || !job.count || !job.getBag || !job.remove) return result(env, "GAME_SYMBOL_MISSING|clear_bag_unavailable");
    job.udm = getUdm();
    if (!job.udm) return result(env, "GAME_STATE_NOT_READY|udm_null");
    if (!runGuarded(clearBagSnapshotBody, &job)) return result(env, "GEAR_CLEAR_FAULTED|snapshot");
    if (job.bagCount <= 0 || job.vec.begin == nullptr) return result(env, "OK|removed=0;failed=0;bag_empty");
    long bytes = static_cast<unsigned char*>(job.vec.end) - static_cast<unsigned char*>(job.vec.begin);
    if (bytes <= 0 || bytes % job.bagCount != 0) return result(env, "BAG_LAYOUT_UNKNOWN|size_mismatch");
    job.stride = static_cast<int>(bytes / job.bagCount);
    if (job.stride < 8 || job.stride > 128) return result(env, "BAG_LAYOUT_UNKNOWN|stride");
    int faulted = 0;
    for (int i = 0; i < job.bagCount; i++) {
        job.target = static_cast<unsigned char*>(job.vec.begin) + static_cast<long>(i) * job.stride;
        if (!runGuarded(clearBagRemoveBody, &job)) { faulted++; job.failed++; }
    }
    char text[96];
    snprintf(text, sizeof(text), "OK|removed=%d;failed=%d;faulted=%d", job.removed, job.failed, faulted);
    return result(env, text);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_addGearNative(
        JNIEnv* env, jclass, jint index, jint quality) {
    if (index < 1 || index > 999 || quality < 0 || quality > 5) {
        return result(env, "UNSUPPORTED_RANGE|invalid_gear");
    }
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");
    GetGameDataManager getGdm = reinterpret_cast<GetGameDataManager>(symbol(game, "_ZN15GameDataManager11getInstanceEv"));
    GetUserDataManager getUdm = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
    AddGearJob job{};
    job.generate = reinterpret_cast<GenerateGearFn>(symbol(game, "_ZN15GameDataManager21generatingGearByIndexEi15GearQualityTypeb"));
    job.addToBag = reinterpret_cast<AddGearToBagFn>(symbol(game, "_ZN15UserDataManager16addGearInfoToBagERK8GearInfo"));
    job.toInt = reinterpret_cast<int (*)(void*, const void*)>(symbol(game, "_ZN15UserDataManager18getIntFromGearInfoERK8GearInfo"));
    job.bagCount = reinterpret_cast<int (*)(void*)>(symbol(game, "_ZN15UserDataManager11getBagCountEv"));
    if (!getGdm || !getUdm || !job.generate || !job.addToBag) {
        return result(env, "GAME_SYMBOL_MISSING|gear_bridge_unavailable");
    }
    job.gdm = getGdm();
    job.udm = getUdm();
    if (!job.gdm || !job.udm) return result(env, "GAME_STATE_NOT_READY|gear_managers_null");
    job.index = index;
    job.quality = quality;
    GearProbe probe{};
    loadGearProbe(game, &probe);
    ensureGearShield(game);   // v1.3.6: perisai Perlengkapan (hook saringan) dipasang sedini mungkin
    // v1.3.6: uji kontrol probe belum selesai (data game belum termuat) -> TUNDA (Java mengulang), jangan menilai item
    // sebagai GEAR_INVALID karena penilaian itu membuat unit hadiah dianggap selesai dan hilang. Setelah 6 kali gagal,
    // probe dianggap tidak andal di perangkat ini: item tetap dimasukkan (hanya diperiksa indeksnya) tanpa uji crash.
    const bool probeUnavailable = !gearProbeReliable() && g_shieldTried >= 6;
    if (!gearProbeReliable() && !probeUnavailable) return probePendingResult(env);

    // v1.3.5: coba isNew=true (normal), lalu isNew=false. Item hanya dipakai bila lolos uji crash.
    bool usable = false;
    for (int attempt = 0; attempt < 2 && !usable; attempt++) {
        job.isNew = (attempt == 0);
        job.invalid = 0; job.generated = 0;
        if (!runGuarded(generateGearBody, &job)) return result(env, "GEAR_GENERATE_FAULTED|invalid_index_or_not_ready");
        // v1.3.6: GearInfo.index (int pertama) HARUS sama dengan indeks yang diminta; selain itu item bukan hasil yang benar.
        { int gotIndex = -1; memcpy(&gotIndex, job.info, sizeof(gotIndex)); if (gotIndex != index) job.invalid = 1; }
        if (job.invalid) continue;
        usable = probeUnavailable ? true : gearLooksUsable(&probe, job.info);
    }
    if (!usable) {
        // Diagnosis: kualitas mana yang menghasilkan item layak pakai + isi mentah GearInfo.
        char hex[80]; hexInfo(job.info, hex, sizeof(hex));
        int okMask = 0;
        for (int q = 0; q <= 5; q++) {
            AddGearJob t{}; t.generate = job.generate; t.toInt = job.toInt; t.gdm = job.gdm; t.udm = job.udm;
            t.index = index; t.quality = q; t.isNew = false;
            if (runGuarded(generateGearBody, &t) && !t.invalid && gearLooksUsable(&probe, t.info)) okMask |= (1 << q);
        }
        char text[200];
        snprintf(text, sizeof(text), "GEAR_INVALID|crash_probe_failed;idx=%d;q=%d;okq=0x%x;info=%s", index, quality, okMask, hex);
        return result(env, text);
    }
    // v1.3.7: hitung isi tas SEBENARNYA sebelum & sesudah (pembaca asli tanpa saringan). Bila pembacaan tidak tersedia,
    // kembalian addGearInfoToBag (1 = sudah ditulis ke slot) tetap dipercaya, karena itu bukti dari game sendiri.
    BagScanJob scanBefore{}, scanAfter{};
    GetBagGearsFn rawGetter = rawBagGetter(game);
    scanBefore.getBag = scanAfter.getBag = rawGetter;
    scanBefore.toInt = scanAfter.toInt = job.toInt;
    scanBefore.udm = scanAfter.udm = job.udm;
    scanBefore.wantInfo = scanAfter.wantInfo = job.info;
    const bool beforeOk = rawGetter && runGuarded(bagScanBody, &scanBefore) && scanBefore.total >= 0;
    if (beforeOk) { scanAfter.wantInt = scanBefore.wantInt; scanAfter.haveWant = scanBefore.haveWant; }
    if (!runGuarded(addToBagBody, &job)) return result(env, "GEAR_ADD_FAULTED|addGearInfoToBag_crashed_guarded");
    if (!job.added) return result(env, "BAG_FULL|gear_not_added");
    const bool afterOk = beforeOk && runGuarded(bagScanBody, &scanAfter) && scanAfter.total >= 0;
    char text[160];
    if (afterOk) {
        const bool grew = scanAfter.total > scanBefore.total;
        const bool sameGrew = scanBefore.haveWant && scanAfter.matches > scanBefore.matches;
        if (!grew && !sameGrew) {
            snprintf(text, sizeof(text), "BAG_VERIFY_FAILED|items=%d>%d;same=%d>%d", scanBefore.total, scanAfter.total,
                     scanBefore.matches, scanAfter.matches);
            return result(env, text);
        }
        snprintf(text, sizeof(text), "OK|gear=%d;q=%d;items=%d>%d", index, quality, scanBefore.total, scanAfter.total);
        return result(env, text);
    }
    snprintf(text, sizeof(text), "OK|gear=%d;q=%d;items=unverified", index, quality);
    return result(env, text);
}

// ---------------------------------------------------------------------------------------------
// v1.3.4: bersihkan item KOSONG/rusak dari tas. Item kosong (getIntFromGearInfo == 0, atau pembacaannya crash)
// membuat UIArmoryLayer::showBagGears -> SortGearInfos -> CompareGearByPart menabrak null pointer saat
// Perlengkapan dibuka. Hanya item yang terbukti kosong yang dihapus; item normal tidak disentuh.
// BELUM DIUJI di perangkat (tanda tangan fungsi diambil dari nama simbol, sama seperti clearBagGear).
// ---------------------------------------------------------------------------------------------
namespace {
struct PurgeJob {
    GetBagCountFn count; GetBagGearsFn getBag; RemoveGearFn remove;
    int (*toInt)(void*, const void*);
    void* udm; RawVec vec; int bagCount; int stride;
    unsigned char* target; int intValue; int removedOk;
    GearProbe probe;
};
void purgeSnapshotBody(void* arg) {
    PurgeJob* job = static_cast<PurgeJob*>(arg);
    job->bagCount = job->count(job->udm);
    memset(&job->vec, 0, sizeof(job->vec));
    job->getBag(job->udm, &job->vec);
}
void purgeReadIntBody(void* arg) {
    PurgeJob* job = static_cast<PurgeJob*>(arg);
    job->intValue = job->toInt(job->udm, job->target);
}
void purgeRemoveBody(void* arg) {
    PurgeJob* job = static_cast<PurgeJob*>(arg);
    job->removedOk = job->remove(job->udm, job->target) ? 1 : 0;
}
}  // namespace

extern "C" JNIEXPORT jstring JNICALL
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
    if (!ensureGearShield(game)) return gearProbeReliable() ? result(env, "GAME_STATE_NOT_READY|shield") : probePendingResult(env);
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


// ---------------------------------------------------------------------------------------------
// v1.2.5 (UJI): masukkan satu entri ke panel "Pesan" bawaan game (UINoticesLayer / NoticesManager).
// Hasil bedah libgame.so (armeabi-v7a):
//   NoticesManager::addNotices(const NoticesInfo&) menyimpan entri terenkripsi (dhPrefs) lalu panel Pesan
//   menampilkannya dengan tombol Klaim bawaan game (UINoticesLayer::onClaim -> ClaimUserBonus).
//   NoticesInfo (28 byte) = { int +0 (0); int tipe (+4); int a (+8); int b (+12); vector<int> (+16,+20,+24) }
//   Serialisasi game: "%d,%d,%d" lalu ",%d" per elemen vector  ->  "tipe,a,b,v0,v1,...".
//   Hadiah Surat dunia-bos memakai tipe 4 dengan a,b dari UserBonusInfo. Arti angka lain BELUM diketahui:
//   dipakai lewat dialog uji (tekan lama tombol Surat) untuk memetakan jenis hadiah.
// Dipanggil di thread GL, dibungkus runGuarded.
// ---------------------------------------------------------------------------------------------
namespace {
struct NoticeRaw { int seq; int type; int a; int b; int* vb; int* ve; int* vc; };
using GetNoticesManagerFn = void* (*)();
using AddNoticesFn = void (*)(void* self, const NoticeRaw* info);
struct AddNoticeJob { AddNoticesFn add; void* mgr; NoticeRaw info; };
void addNoticeBody(void* arg) {
    AddNoticeJob* job = static_cast<AddNoticeJob*>(arg);
    job->add(job->mgr, &job->info);
}
}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_addNoticeNative(JNIEnv* env, jclass, jstring spec) {
    if (!spec) return result(env, "UNSUPPORTED_RANGE|spec_null");
    const char* raw = env->GetStringUTFChars(spec, nullptr);
    if (!raw) return result(env, "UNSUPPORTED_RANGE|spec_unreadable");
    int values[20];
    int count = 0;
    bool bad = false;
    const char* p = raw;
    while (*p && count < 20) {
        char* end = nullptr;
        long v = strtol(p, &end, 10);
        if (end == p) { bad = true; break; }
        values[count++] = static_cast<int>(v);
        p = end;
        if (*p == ',') ++p; else break;
    }
    if (*p && !bad && count >= 20) bad = true;
    env->ReleaseStringUTFChars(spec, raw);
    if (bad || count < 3) return result(env, "UNSUPPORTED_RANGE|format_tipe,a,b[,v...]");
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");
    GetNoticesManagerFn getMgr = reinterpret_cast<GetNoticesManagerFn>(symbol(game, "_ZN14NoticesManager11getInstanceEv"));
    AddNoticesFn add = reinterpret_cast<AddNoticesFn>(symbol(game, "_ZN14NoticesManager10addNoticesERK11NoticesInfo"));
    if (!getMgr || !add) return result(env, "GAME_SYMBOL_MISSING|notices_bridge_unavailable");
    AddNoticeJob job{};
    job.mgr = getMgr();
    if (!job.mgr) return result(env, "GAME_STATE_NOT_READY|notices_manager_null");
    job.add = add;
    int extra = count - 3;
    int* storage = nullptr;
    if (extra > 0) {
        storage = static_cast<int*>(malloc(sizeof(int) * extra));
        if (!storage) return result(env, "OUT_OF_MEMORY|notice_vector");
        for (int i = 0; i < extra; ++i) storage[i] = values[3 + i];
    }
    job.info.seq = 0;
    job.info.type = values[0];
    job.info.a = values[1];
    job.info.b = values[2];
    job.info.vb = storage;
    job.info.ve = storage ? storage + extra : nullptr;
    job.info.vc = job.info.ve;
    bool ok = runGuarded(addNoticeBody, &job);
    if (storage) free(storage);
    if (!ok) return result(env, "NOTICE_FAULTED|add_notices_crashed_guarded");
    char text[96];
    snprintf(text, sizeof(text), "OK|notice=%d,%d,%d+%d", values[0], values[1], values[2], extra);
    return result(env, text);
}


// ---------------------------------------------------------------------------------------------
// v1.2.6: masukkan SATU item peralatan sebagai entri hadiah di panel "Pesan" bawaan game.
// Hasil bedah libgame.so (armeabi-v7a), semua dari disassembly:
//   UINoticesLayer::onClaim  -> ClaimUserBonus(UserBonusInfo{jenis,nilai}); jenis item => getGearInfoFromInt(nilai) lalu
//                               UserDataManager::addGearInfoToBag  (tas penuh = item tidak masuk, entri tetap di Pesan).
//   UINoticesLayer::initNotices menampilkan ikon item lewat getGearInfoFromInt(NoticesInfo.b) bila jenis hadiah = 6.
//   NoticesInfo = { seq=0, tipe=4 (hadiah bonus), a = jenis hadiah (6 = item), b = nilai (item yang di-encode jadi int) }.
//   Encode int memakai fungsi game sendiri: UserDataManager::getIntFromGearInfo(GearInfo) supaya skill/atribut acak
//   hasil generatingGearByIndex ikut tersimpan dan tidak perlu menebak bit-field.
// BELUM DIUJI di perangkat: angka jenis hadiah 6 diambil dari pola percabangan kode, bukan dari data. Bila ikon/hadiah
// yang muncul bukan item, pakai dialog uji (tekan lama tombol Surat) dengan spec "4,<jenis>,<int>" untuk memetakan ulang.
// Dipanggil di thread GL, dibungkus runGuarded. Java menjaga anti-ganda per unit lewat jurnal gear_done.
// ---------------------------------------------------------------------------------------------
namespace {
using GetIntFromGearFn = int (*)(void* userDataManager, const void* gearInfo);
// v1.4.1: UserDataManager::getGearInfoFromInt(int) mengembalikan GearInfo (96 byte) lewat penunjuk keluaran (ABI ARM: r0=hasil, r1=this, r2=int).
using GetGearFromIntFn = void (*)(void* outGearInfo, void* userDataManager, int value);
using IsNoticesEmptyFn = bool (*)(void* self);
// v1.4.6: pembaca ISI panel Pesan. Persis fungsi yang dipakai UINoticesLayer::initNotices (pickAllNotices(vec, 100)).
// void/bool tidak berpengaruh di ARM (hasil di r0 diabaikan). _ZdlPv = operator delete(void*) yang diekspor libgame.so.
using PickAllNoticesFn = void (*)(void* self, void* vecOut, int limit);
using OperatorDeleteFn = void (*)(void*);
struct GearNoticeJob {
    GenerateGearFn generate;
    GetIntFromGearFn toInt;
    AddNoticesFn addNotice;
    void* gdm;
    void* udm;
    void* mgr;
    int index;
    int quality;
    alignas(8) unsigned char info[96];
    int gearInt;
    int generated;
    int invalid;   // v1.3.2: 1 = hasil generatingGearByIndex tidak valid, JANGAN dimasukkan ke Pesan/tas
    GearProbe probe;      // v1.3.7: uji crash yang sama dengan jalur tas (item rusak tidak boleh sampai ke tombol Klaim)
    bool checkProbe;
    // v1.4.1: pastikan entri BENAR-BENAR tersimpan di panel Pesan (addNotices menolak diam-diam bila int item tidak lolos).
    GetGearFromIntFn fromInt;   // decode int -> GearInfo (sama seperti yang dipakai addNotices untuk memvalidasi)
    IsNoticesEmptyFn emptyFn;   // NoticesManager::isNoticesEmpty() = pickAllNotices(vec,1) kosong?
    int roundTripBad;           // 1 = decode(int) != item asal (bit-field tidak muat) -> addNotices akan menolak
    int emptyBefore;            // -1 tak terbaca, 0/1
    int emptyAfter;             // -1 tak terbaca, 0/1
    // v1.4.6: baca-balik ISI panel Pesan (bukan sekadar 'kosong/tidak'). -1 = tidak terbaca.
    PickAllNoticesFn pick;
    OperatorDeleteFn del;
    int scanBeforeTotal;        // jumlah entri panel sebelum addNotices
    int scanBeforeMatch;        // dari itu, berapa yang sama persis dengan item ini (tipe 4, jenis 6, nilai = int item)
    int scanAfterTotal;
    int scanAfterMatch;
};
// ---------------------------------------------------------------------------------------------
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
void addGearNoticeBody(void* arg) {
    GearNoticeJob* job = static_cast<GearNoticeJob*>(arg);
    // v1.3.7: coba isNew=true lalu isNew=false; hanya item yang indeksnya benar, int-nya != 0, dan lolos uji crash
    // (CompareGearByPart dst.) yang boleh jadi hadiah di Pesan. Klaim bawaan game lalu memasukkannya ke tas.
    bool usable = false;
    for (int attempt = 0; attempt < 2 && !usable; attempt++) {
        memset(job->info, 0, sizeof(job->info));
        job->generate(job->info, job->gdm, job->index, job->quality, attempt == 0);
        job->generated = 1;
        job->gearInt = job->toInt(job->udm, job->info);
        // v1.3.2: int 0 = item kosong/tidak valid (index+kualitas tidak ada di data game). Item kosong di tas membuat
        // UIArmoryLayer::showBagGears -> CompareGearByPart menabrak pointer null saat Perlengkapan dibuka.
        if (job->gearInt == 0) continue;
        int gotIndex = -1; memcpy(&gotIndex, job->info, sizeof(gotIndex));
        if (gotIndex != job->index) continue;
        if (job->checkProbe && !gearLooksUsable(&job->probe, job->info)) continue;
        usable = true;
    }
    if (!usable) { job->invalid = 1; return; }
    // v1.4.1: NoticesManager::addNotices (jenis 6) memecah int kembali dengan getGearInfoFromInt lalu mencari GearData/GearSkillData.
    // Bila int hasil encode tidak bisa kembali ke item yang sama (bit-field 7 bit skill / 4 bit atribut meluap), addNotices KELUAR
    // TANPA menyimpan apa pun - dan sebelumnya APK tetap melapor "delivered". Uji bolak-balik yang sama dilakukan di sini.
    if (job->fromInt) {
        alignas(8) unsigned char back[96];
        memset(back, 0, sizeof(back));
        job->fromInt(back, job->udm, job->gearInt);
        // Hanya dua nilai yang divalidasi addNotices: id item (+0 -> GearData) dan id skill (+8 -> GearSkillData). Bidang lain
        // sengaja tidak dibandingkan agar item yang tadinya lolos tidak mendadak ditolak.
        int idA = 0, idB = 0, skA = 0, skB = 0;
        memcpy(&idA, job->info, 4);     memcpy(&idB, back, 4);
        memcpy(&skA, job->info + 8, 4); memcpy(&skB, back + 8, 4);
        if (idA != idB || skA != skB) { job->roundTripBad = 1; return; }
    }
    if (job->emptyFn) job->emptyBefore = job->emptyFn(job->mgr) ? 1 : 0;
    scanNotices(job, &job->scanBeforeTotal, &job->scanBeforeMatch);   // v1.4.6
    NoticeRaw notice;
    notice.seq = 0;
    notice.type = 4;
    notice.a = 6;
    notice.b = job->gearInt;
    notice.vb = nullptr;
    notice.ve = nullptr;
    notice.vc = nullptr;
    job->addNotice(job->mgr, &notice);
    if (job->emptyFn) job->emptyAfter = job->emptyFn(job->mgr) ? 1 : 0;
    scanNotices(job, &job->scanAfterTotal, &job->scanAfterMatch);     // v1.4.6
}
// v1.3.9: baca-balik DIAGNOSTIK setelah entri ditulis: NoticesManager::isNoticesEmpty() seharusnya false.
// Tidak mengubah alur (arti nilai ini belum diuji di perangkat); hanya dicantumkan di hasil: empty_after=0/1/-1(tak terbaca).
struct EmptyProbeJob { IsNoticesEmptyFn fn; void* mgr; int value; };
void emptyProbeBody(void* arg) {
    EmptyProbeJob* j = static_cast<EmptyProbeJob*>(arg);
    j->value = j->fn(j->mgr) ? 1 : 0;
}
}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_addGearNoticeNative(
        JNIEnv* env, jclass, jint index, jint quality) {
    if (index < 1 || index > 999 || quality < 0 || quality > 5) {
        return result(env, "UNSUPPORTED_RANGE|invalid_gear");
    }
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");
    GetGameDataManager getGdm = reinterpret_cast<GetGameDataManager>(symbol(game, "_ZN15GameDataManager11getInstanceEv"));
    GetUserDataManager getUdm = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
    GetNoticesManagerFn getMgr = reinterpret_cast<GetNoticesManagerFn>(symbol(game, "_ZN14NoticesManager11getInstanceEv"));
    GearNoticeJob job{};
    job.generate = reinterpret_cast<GenerateGearFn>(symbol(game, "_ZN15GameDataManager21generatingGearByIndexEi15GearQualityTypeb"));
    job.toInt = reinterpret_cast<GetIntFromGearFn>(symbol(game, "_ZN15UserDataManager18getIntFromGearInfoERK8GearInfo"));
    job.addNotice = reinterpret_cast<AddNoticesFn>(symbol(game, "_ZN14NoticesManager10addNoticesERK11NoticesInfo"));
    if (!getGdm || !getUdm || !getMgr || !job.generate || !job.toInt || !job.addNotice) {
        return result(env, "GAME_SYMBOL_MISSING|gear_notice_bridge_unavailable");
    }
    job.gdm = getGdm();
    job.udm = getUdm();
    job.mgr = getMgr();
    if (!job.gdm || !job.udm || !job.mgr) return result(env, "GAME_STATE_NOT_READY|gear_notice_managers_null");
    job.index = index;
    job.quality = quality;
    job.fromInt = reinterpret_cast<GetGearFromIntFn>(symbol(game, "_ZN15UserDataManager18getGearInfoFromIntEi"));   // v1.4.1 (null = lewati uji bolak-balik)
    job.emptyFn = reinterpret_cast<IsNoticesEmptyFn>(symbol(game, "_ZN14NoticesManager14isNoticesEmptyEv"));       // v1.4.1 (null = lewati uji tersimpan)
    job.roundTripBad = 0; job.emptyBefore = -1; job.emptyAfter = -1;
    // v1.4.6: pembaca isi panel Pesan (null = pemindaian dilewati, kembali ke uji isNoticesEmpty seperti v1.4.5)
    job.pick = reinterpret_cast<PickAllNoticesFn>(symbol(game, "_ZN14NoticesManager14pickAllNoticesERSt6vectorI11NoticesInfoSaIS1_EEi"));
    job.del = reinterpret_cast<OperatorDeleteFn>(symbol(game, "_ZdlPv"));
    job.scanBeforeTotal = job.scanBeforeMatch = job.scanAfterTotal = job.scanAfterMatch = -1;
    loadGearProbe(game, &job.probe);
    ensureGearShield(game);
    const bool probeUnavailable = !gearProbeReliable() && g_shieldTried >= 6;
    if (!gearProbeReliable() && !probeUnavailable) return probePendingResult(env);
    job.checkProbe = !probeUnavailable;
    if (!runGuarded(addGearNoticeBody, &job)) {
        // Sebelum item sempat di-generate = index tidak ada di data game; sesudahnya = gagal menulis entri Pesan.
        return result(env, job.generated ? "NOTICE_FAULTED|gear_notice_add_crashed_guarded"
                                         : "GEAR_GENERATE_FAULTED|invalid_index_or_not_ready");
    }
    if (job.invalid) return result(env, "GEAR_INVALID|generated_item_empty");
    // v1.4.1: item ditolak SEBELUM ditulis ke Pesan karena int-nya tidak bisa kembali ke item yang sama (addNotices akan membuangnya diam-diam).
    if (job.roundTripBad) return result(env, "GEAR_INVALID|int_roundtrip_mismatch");
    // v1.4.1: Pesan kosong sebelum DAN sesudah addNotices = tidak ada yang tersimpan. Jangan dilaporkan sebagai masuk; Java mengulang
    // (kode bukan OK/GEAR_INVALID => dianggap tertunda) dan admin melihat alasannya di Riwayat Surat.
    // v1.4.6: KEPUTUSAN BERDASAR ISI PANEL. Pemindaian dianggap sah bila kedua pembacaan berhasil dan panel belum penuh batas baca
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
    int emptyAfter = -1;
    IsNoticesEmptyFn isEmptyFn = reinterpret_cast<IsNoticesEmptyFn>(symbol(game, "_ZN14NoticesManager14isNoticesEmptyEv"));
    if (isEmptyFn) {
        EmptyProbeJob pj{isEmptyFn, job.mgr, -1};
        if (runGuarded(emptyProbeBody, &pj)) emptyAfter = pj.value;
    }
    char text[128];
    snprintf(text, sizeof(text), "OK|notice_gear=%d;q=%d;int=%d;empty_after=%d;verified=unavailable", index, quality, job.gearInt, emptyAfter);
    return result(env, text);
}

// ---------------------------------------------------------------------------------------------
// v1.4.5: LEVEL SEMUA HERO (Admin: Edit Level -> Simpan Sekarang)
//
// Temuan dari bongkaran libgame.so (armeabi-v7a), BUKAN tebakan:
//  * UserDataManager::getHeroInfo/setHeroInfo(UserDataType, heroIndex[, nilai]) menyimpan data hero lewat
//    dhPrefs::get/setEncryptInt. UserDataType 38 = LEVEL TERSIMPAN, 37 = EXP di level itu
//    (UserDataManager::increaseHeroExp membaca 37, menaikkan 38 saat EXP >= GameDataManager::getHeroLevelCap(level)).
//  * Layar Perlengkapan menampilkan level = nilai tersimpan + 1 (UIArmoryLayer::showHeroAttribs: sprintf(.., level + 1)).
//    Jadi level yang dipilih admin di layar = tersimpan + 1.
//  * Batas atas: getHeroInfo(38) mengembalikan min(tersimpan, config "hero_max_level" = 89), jadi layar maksimal Level 90.
//  * GameDataManager::getHeroAttribute menghitung HP/Damage/Armor = dasar + level_tersimpan * pertambahan_per_level
//    (+ bakat, gear). Statistik karenanya IKUT NAIK otomatis begitu level tersimpan diubah.
//  * UserDataManager::isHeroUnlock(heroIndex) = uji resmi game apakah hero itu sudah dimiliki pemain.
// Hanya hero yang SUDAH dimiliki yang diubah; hero terkunci tidak disentuh.
// Setiap panggilan dibungkus runGuarded (SIGSEGV tidak mematikan game). Hasil dibaca ulang untuk verifikasi.
// ---------------------------------------------------------------------------------------------
namespace {
using IsHeroUnlockFn = bool (*)(void* udm, int heroIndex);
using SetHeroInfoFn = void (*)(void* udm, int type, int heroIndex, int value);
using GetHeroInfoFn = int (*)(void* udm, int type, int heroIndex);

constexpr int kHeroInfoExp = 37;
constexpr int kHeroInfoLevel = 38;
constexpr int kHeroMaxStoredLevel = 89;   // config hero_max_level (global.xml)
constexpr int kHeroScanLimit = 32;        // hero.xml berisi 15 hero; pindai lebih lebar agar aman terhadap basis indeks 0/1

struct HeroLevelJob {
    IsHeroUnlockFn isUnlock;
    SetHeroInfoFn setInfo;
    GetHeroInfoFn getInfo;
    void* udm;
    int index;
    int storedLevel;
    bool unlocked;
    int readBack;
};

void heroLevelUnlockBody(void* arg) {
    HeroLevelJob* job = static_cast<HeroLevelJob*>(arg);
    job->unlocked = job->isUnlock(job->udm, job->index);
}

void heroLevelSetBody(void* arg) {
    HeroLevelJob* job = static_cast<HeroLevelJob*>(arg);
    job->setInfo(job->udm, kHeroInfoExp, job->index, 0);                   // EXP di level baru mulai dari 0
    job->setInfo(job->udm, kHeroInfoLevel, job->index, job->storedLevel);  // level tersimpan
}

void heroLevelReadBody(void* arg) {
    HeroLevelJob* job = static_cast<HeroLevelJob*>(arg);
    job->readBack = job->getInfo(job->udm, kHeroInfoLevel, job->index);
}
}  // namespace

// Parameter: level seperti yang TAMPIL di layar (1..90). Panggil di thread GL.
extern "C" JNIEXPORT jstring JNICALL
Java_com_destian_dtp_NativeGameRuntimeBridge_setAllHeroLevelNative(JNIEnv* env, jclass, jint displayLevel) {
    if (displayLevel < 1 || displayLevel > kHeroMaxStoredLevel + 1) return result(env, "BAD_LEVEL|1-90");
    void* game = loadGameLibrary();
    if (!game) return result(env, "GAME_LIBRARY_NOT_LOADED");
    GetUserDataManager getUdm = reinterpret_cast<GetUserDataManager>(symbol(game, "_ZN15UserDataManager11getInstanceEv"));
    HeroLevelJob job{};
    job.isUnlock = reinterpret_cast<IsHeroUnlockFn>(symbol(game, "_ZN15UserDataManager12isHeroUnlockEi"));
    job.setInfo = reinterpret_cast<SetHeroInfoFn>(symbol(game, "_ZN15UserDataManager11setHeroInfoE12UserDataTypeii"));
    job.getInfo = reinterpret_cast<GetHeroInfoFn>(symbol(game, "_ZN15UserDataManager11getHeroInfoE12UserDataTypei"));
    if (!getUdm || !job.isUnlock || !job.setInfo || !job.getInfo) return result(env, "GAME_SYMBOL_MISSING|hero_level_unavailable");
    job.udm = getUdm();
    if (!job.udm) return result(env, "GAME_STATE_NOT_READY|udm_null");

    const int storedTarget = displayLevel - 1;
    int owned = 0, verified = 0, faulted = 0, mismatched = 0;
    for (int index = 0; index < kHeroScanLimit; index++) {
        job.index = index;
        job.unlocked = false;
        if (!runGuarded(heroLevelUnlockBody, &job)) { faulted++; continue; }
        if (!job.unlocked) continue;
        owned++;
        job.storedLevel = storedTarget;
        if (!runGuarded(heroLevelSetBody, &job)) { faulted++; continue; }
        job.readBack = -1;
        if (!runGuarded(heroLevelReadBody, &job)) { faulted++; continue; }
        if (job.readBack == storedTarget) verified++; else mismatched++;
    }
    if (owned == 0) return result(env, "GAME_STATE_NOT_READY|no_hero_unlocked");   // data game belum dimuat: coba lagi nanti
    char text[128];
    if (verified != owned) {
        snprintf(text, sizeof(text), "HERO_LEVEL_NOT_STORED|heroes=%d;verified=%d;mismatch=%d;faulted=%d", owned, verified, mismatched, faulted);
        return result(env, text);
    }
    snprintf(text, sizeof(text), "OK|heroes=%d;level=%d;verified=%d;faulted=%d", owned, displayLevel, verified, faulted);
    return result(env, text);
}
