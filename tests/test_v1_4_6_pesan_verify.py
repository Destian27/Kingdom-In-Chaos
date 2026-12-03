# -*- coding: utf-8 -*-
"""v1.4.6: item surat 100% masuk - baca-balik ISI panel Pesan, cadangan ke tas, laporan 'surat diterima'."""
import shutil
import struct
import subprocess
import tempfile
from pathlib import Path

R = Path(__file__).resolve().parents[1]
rd = lambda p: (R / p).read_text(encoding="utf8")
N = rd("dtp/native/game_runtime_bridge.cpp")
S = rd("dtp/src/com/destian/dtp/NativeGameRuntimeSync.java")
LIB = R / "kingdom-in-chaos-decompiled/lib/armeabi-v7a/libgame.so"
JNI_STUB = """#pragma once
#include <stdarg.h>
#include <stdint.h>
typedef int32_t jint; typedef int64_t jlong; typedef unsigned char jboolean;
struct _jobject {}; typedef _jobject* jobject; typedef jobject jclass; typedef jobject jstring; typedef jobject jthrowable;
struct _jmethodID; typedef _jmethodID* jmethodID;
struct JNIEnv_ { jclass FindClass(const char*) { return 0; } jmethodID GetStaticMethodID(jclass, const char*, const char*) { return 0; }
  void CallStaticVoidMethod(jclass, jmethodID, ...) {} bool ExceptionCheck() { return false; } void ExceptionClear() {}
  void DeleteLocalRef(jobject) {} jobject NewGlobalRef(jobject o) { return o; }
  const char* GetStringUTFChars(jstring, jboolean*) { return ""; } void ReleaseStringUTFChars(jstring, const char*) {}
  jstring NewStringUTF(const char*) { return 0; } };
typedef JNIEnv_ JNIEnv;
struct JavaVM_ { jint GetEnv(void**, jint) { return 0; } jint AttachCurrentThread(void**, void*) { return 0; } jint DetachCurrentThread() { return 0; } };
typedef JavaVM_ JavaVM;
#define JNIEXPORT
#define JNICALL
#define JNI_OK 0
#define JNI_ERR (-1)
#define JNI_FALSE 0
#define JNI_TRUE 1
#define JNI_VERSION_1_6 0x00010006
"""


def _sym(name):
    out = subprocess.check_output(["readelf", "-Ws", "--dyn-syms", str(LIB)]).decode()
    for line in out.splitlines():
        p = line.split()
        if len(p) >= 8 and p[-1] == name:
            return int(p[1], 16) & ~1
    raise AssertionError(name)


def test_simbol_pembaca_panel_ada_di_libgame():
    """Dua simbol baru benar-benar diekspor libgame.so (dlsym tidak NULL) - pelajaran v1.3.6 (salah hitung huruf)."""
    for name in ("_ZN14NoticesManager14pickAllNoticesERSt6vectorI11NoticesInfoSaIS1_EEi", "_ZdlPv"):
        assert ('"%s"' % name) in N
        assert _sym(name) > 0


def test_pickAllNotices_langkah_28_byte():
    """Bongkaran: pickAllNotices menaikkan penunjuk entri dengan 'adds r4,#28' (0x341C) = sizeof(NoticesInfo) 28 byte."""
    addr = _sym("_ZN14NoticesManager14pickAllNoticesERSt6vectorI11NoticesInfoSaIS1_EEi")
    data = LIB.read_bytes()
    hw = struct.unpack("<" + "H" * 0x1a0, data[addr:addr + 2 * 0x1a0])
    assert 0x341C in hw
    assert "kNoticeStride = 28" in N


def test_keputusan_berbasis_isi_bukan_isNoticesEmpty():
    fn = N.split("Java_com_destian_dtp_NativeGameRuntimeBridge_addGearNoticeNative")[1]
    assert "scanAfterMatch > job.scanBeforeMatch" in fn
    assert "NOTICE_NOT_STORED|add_notices_rejected;idx=" in fn and "verified=%d>%d" in fn


def test_java_cadangan_tas_satu_kali_dan_dijaga():
    assert S.count("NativeGameRuntimeBridge.addGear(") == 1
    assert "NOTICE_MISS_BEFORE_BAG = 2" in S
    guard = S.split("CADANGAN KE TAS")[1].split("NativeGameRuntimeBridge.addGear(")[0]
    assert "NOTICE_NOT_STORED" in guard
    # penolakan permanen tidak lagi memuat NOTICE_NOT_STORED (ditangani cadangan tas)
    rej = S.split("GEAR_INVALID / GEAR_GENERATE_FAULTED / UNSUPPORTED_RANGE")[1].split("{")[0]
    assert "NOTICE_NOT_STORED" not in rej


def test_java_laporan_diterima_dan_cadangan():
    assert "APK menerima surat; menunggu game siap memasukkan item" in S
    assert 'finalCode = "TAS_CADANGAN="' in S
    assert 'record.put("gear_last"' in S


def test_admin_menampilkan_cadangan_tas():
    for f in ("admin.html", "kingdom-in-chaos-dtp-admin-v1_4_6.html"):
        assert "TAS_CADANGAN" in rd(f)
    # v1.4.7: admin.html kini = v1_4_7 (arsip v1_4_6 tetap memuat label TAS_CADANGAN dan tidak berubah).
    assert rd("admin.html") == rd("kingdom-in-chaos-dtp-admin-v1_4_7.html")
    # arsip v1_4_5 tidak boleh berubah
    assert "TAS_CADANGAN" not in rd("kingdom-in-chaos-dtp-admin-v1_4_5.html")


def test_logika_baca_balik_di_host():
    """Kompilasi & jalankan kode produksi dengan game tiruan (x86-64). Dilewati bila g++ tidak ada."""
    gxx = shutil.which("g++")
    if not gxx:
        return
    with tempfile.TemporaryDirectory() as d:
        (Path(d) / "jni.h").write_text(JNI_STUB)
        exe = str(Path(d) / "host_scan")
        subprocess.check_call([gxx, "-std=c++14", "-O0", "-I" + d, "-o", exe, str(R / "tests/host_v1_4_6_scan.cpp")])
        out = subprocess.check_output([exe]).decode()
        assert "host_v1_4_6_scan OK" in out


def test_versi_146():
    yml = rd("kingdom-in-chaos-decompiled/apktool.yml")
    assert ("versionName: 1.4.6" in yml and "versionCode: 146" in yml) or ("versionName: 1.4.7" in yml and "versionCode: 147" in yml)
