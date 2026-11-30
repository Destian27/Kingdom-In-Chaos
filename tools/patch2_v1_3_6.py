# -*- coding: utf-8 -*-
# Patch lanjutan v1.3.6: jangan MENGONSUMSI item (GEAR_INVALID) saat uji kontrol probe belum selesai.
import sys
from pathlib import Path
CPP = Path(sys.argv[1]) / "dtp/native/game_runtime_bridge.cpp"
s = CPP.read_text(encoding="utf8")
def must_replace(text, old, new):
    assert text.count(old) == 1, old[:60]
    return text.replace(old, new)

s = must_replace(s,
"""    ensureGearShield(game);   // v1.3.6: perisai Perlengkapan (hook saringan) dipasang sedini mungkin
""",
"""    ensureGearShield(game);   // v1.3.6: perisai Perlengkapan (hook saringan) dipasang sedini mungkin
    // v1.3.6: uji kontrol probe belum selesai (data game belum termuat) -> TUNDA (Java mengulang), jangan menilai item
    // sebagai GEAR_INVALID karena penilaian itu membuat unit hadiah dianggap selesai dan hilang. Setelah 6 kali gagal,
    // probe dianggap tidak andal di perangkat ini: item tetap dimasukkan (hanya diperiksa indeksnya) tanpa uji crash.
    const bool probeUnavailable = !gearProbeReliable() && g_shieldTried >= 6;
    if (!gearProbeReliable() && !probeUnavailable) return result(env, "GAME_STATE_NOT_READY|probe_control_pending");
""")
s = must_replace(s,
"""        usable = gearLooksUsable(&probe, job.info);
    }
    if (!usable) {""",
"""        usable = probeUnavailable ? true : gearLooksUsable(&probe, job.info);
    }
    if (!usable) {""")
CPP.write_text(s, encoding="utf8")
print("patch2 OK")
