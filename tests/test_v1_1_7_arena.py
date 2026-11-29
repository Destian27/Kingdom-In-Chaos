"""v1.1.7 - Arena / Pertandingan Peringkat: alamat game dialihkan ke server lokal, Edge Function + SQL menyediakan datanya."""
import importlib.util
import re
import shutil
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
read = lambda rel: (ROOT / rel).read_text(encoding="utf-8")
SRC = "dtp/src/com/destian/dtp/"
TS = "kingdom-in-chaos-dtp-player-function-v1_1_7.ts"
SQL = "kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_7.sql"
ROUTES = {"pvup": "pv_up", "pvopp": "pv_opp", "pvoppg": "pv_opp", "pvtop": "pv_top",
          "pvstart": "pv_start", "pvrec": "pv_rec", "pvfind": "pv_find"}


def load_patcher():
    spec = importlib.util.spec_from_file_location("arenapatch", ROOT / "tools/patch_v1_1_7_arena.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_patch_lengths_equal_and_routes_complete():
    mod = load_patcher()
    assert len(mod.PATCHES) == 7
    names = set()
    for old, new, tail in mod.PATCHES:
        assert len(old) == len(new)
        assert new.startswith(b"http://127.0.0.1:7391/%.0s")
        names.add(re.search(rb"%\.0s(pv[a-z]+)", new).group(1).decode())
        assert new.endswith(b"?") == old.endswith(b"?")
    assert names == set(ROUTES)


def test_libs_patched_in_both_abis():
    mod = load_patcher()
    for abi in ("armeabi-v7a", "armeabi"):
        data = (ROOT / "kingdom-in-chaos-decompiled/lib" / abi / "libgame.so").read_bytes()
        assert len(data) == 7874996  # ukuran file tidak berubah
        for old, new, tail in mod.PATCHES:
            rest = tail[1:] if tail.startswith(b"?") else tail
            assert data.count(b"\x00" + new + rest) == 1, (abi, new)
            assert data.count(b"\x00" + old + rest) == 0, (abi, old)
        assert b"http://%s/ph/boss/pvp/" not in data
        # parameter sesudah awalan tidak boleh berubah
        assert b"?uid=%d&bs=%s&oppoUid=%d&bts=%d&isPk=%d&cs=%s" in data
        assert b"&oppoRank=%d&myHonor=%d&oppoHonor=%d&bts=%d&iw=%d&vid=%s&rid=%d&modify=0" in data


def test_patch_idempotent():
    mod = load_patcher()
    for abi in ("armeabi-v7a", "armeabi"):
        assert mod.patch(str(ROOT / "kingdom-in-chaos-decompiled/lib" / abi / "libgame.so")) == 0


def test_patch_wired_into_build():
    build = read("build_dtp.py")
    assert "patch_arena()" in build and "patch_v1_1_7_arena.py" in build
    assert build.index("patch_world_boss()\n    patch_arena()") > 0


def test_local_server_routes_match_patch():
    srv = read(SRC + "LocalAuthServer.java")
    for name, action in ROUTES.items():
        assert f'"{name}".equals(name)' in srv and f'"{action}"' in srv, name
    assert 'path.startsWith("/pv")' in srv
    assert 'WB_ERROR_BODY = "ERR"' in srv
    # badan POST harus dibaca (dulu dibuang) + Expect: 100-continue + chunked
    assert "100-continue" in srv and "readChunked" in srv and "readFully" in srv
    assert 'HTTP/1.1 100 Continue' in srv and 'content-length' in srv
    assert "skip(n)" not in srv  # pembuangan badan lama sudah diganti
    # bingkai balasan mulai duel: [panjang JSON][JSON][buffer]
    assert "framed" in srv and "String.valueOf(jsonBytes.length)" in srv
    backend = read(SRC + "PlayerBackend.java")
    assert "public JSONObject arena(" in backend and 'pv_[a-z]{2,8}' in backend


def test_server_function_has_arena_and_matches_sql():
    ts = read(TS)
    assert 'action.startsWith("pv_")' in ts and "arenaAction(identity, action, body)" in ts
    assert "<<PV-JSON-BEGIN>>" in ts and "<<PV-JSON-END>>" in ts
    sql = read(SQL)
    for fn in re.findall(r'service\.rpc\("(game_arena_\w+)"|pvCall\("(game_arena_\w+)"', ts):
        name = fn[0] or fn[1]
        assert f"create or replace function public.{name}(" in sql, name
    for key in ("p_player", "p_team_b64", "p_team_md5", "p_pass_level", "p_score", "p_verify", "p_won", "p_seconds", "p_opp_uid", "p_limit", "p_uid"):
        assert key in ts and key in sql, key
    assert "1.1.7-arena" in ts and "game_arena_battles" in ts


def test_sql_arena_block_complete_and_safe():
    sql = read(SQL)
    blk = sql[sql.index("BAGIAN 6d: v1.1.7 ARENA"):sql.index("-- BAGIAN 7: penutup")]
    assert len(re.findall(r"(?m)^begin;", blk)) == 1 and len(re.findall(r"(?m)^commit;", blk)) == 1
    assert blk.count("$$") % 2 == 0
    for t in ("game_arena_settings", "game_arena_players", "game_arena_bots", "game_arena_battles"):
        assert f"create table if not exists public.{t}" in blk
        assert f"alter table public.{t} enable row level security" in blk
    funcs = re.findall(r"create or replace function public\.(game_arena_\w+)\(", blk)
    assert len(funcs) == 9
    for f in funcs:
        assert re.search(rf"revoke all on function public\.{f}\(", blk), f
        assert re.search(rf"grant execute on function public\.{f}\(.*\) to service_role;", blk), f
    assert blk.count("security definer set search_path = public") == len(funcs)
    assert len(re.findall(r"\(\d+, '[^']+', 1, -?\d+\)", blk)) == 40  # 40 bot
    assert "game_arena_overview" in sql[sql.index("-- BAGIAN 7: penutup"):]  # cek akhir ikut diperbarui
    assert sql.count("$$") % 2 == 0


def test_node_pure_functions():
    node = shutil.which("node")
    if not node:
        return
    run = subprocess.run([node, "--experimental-strip-types", str(ROOT / "tests/pv_arena_node_test.mjs"), str(ROOT / TS)],
                         capture_output=True, text=True)
    assert "OK: uji Node Arena lulus" in run.stdout, run.stdout + run.stderr
