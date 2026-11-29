"""v1.1.0 - Bos Dunia: alamat game dialihkan ke server lokal, Edge Function + SQL menyediakan datanya."""
import importlib.util
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
read = lambda rel: (ROOT / rel).read_text(encoding="utf-8")
SRC = "dtp/src/com/destian/dtp/"
ROUTES = {
    "wbinfo": "wb_info", "wbstate": "wb_state", "wbstart": "wb_start", "wbrinfo": "wb_rank_info",
    "wbrtdata": "wb_realtime", "wbtime": "wb_time", "wbranks": "wb_ranks",
}


def load_patcher():
    spec = importlib.util.spec_from_file_location("wbpatch", ROOT / "tools/patch_v1_1_0_world_boss.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_patch_lengths_equal_and_routes_complete():
    mod = load_patcher()
    assert len(mod.PATCHES) == 7
    for old, new in mod.PATCHES:
        assert len(old) == len(new)
        assert new.startswith(b"http://127.0.0.1:7391/%.0s")
    names = {re.search(rb"%\.0s(wb[a-z]+)", new).group(1).decode() for _, new in mod.PATCHES}
    assert names == set(ROUTES)


def test_libs_patched_in_both_abis():
    mod = load_patcher()
    for abi in ("armeabi-v7a", "armeabi"):
        data = (ROOT / "kingdom-in-chaos-decompiled/lib" / abi / "libgame.so").read_bytes()
        for old, new in mod.PATCHES:
            assert data.count(new) == 1, (abi, new)
            assert data.count(old) == 0, (abi, old)
        # parameter sesudah awalan tidak boleh berubah
        assert b"uid=%d&score=%d&ibd=%d&uvryid=%s&cs=%s" in data or b"&score=%d&ibd=%d&uvryid=%s&cs=%s" in data
        assert b"world_boss_state_info_v16.php" not in data


def test_patch_wired_into_build():
    build = read("build_dtp.py")
    assert "patch_world_boss()" in build and "patch_v1_1_0_world_boss.py" in build
    assert "KingdomInChaosDTP-v1.1.0.apk" in build
    yml = read("kingdom-in-chaos-decompiled/apktool.yml")
    assert "versionName: 1.1.0" in yml and "versionCode: 110" in yml


def test_local_server_routes_match_patch():
    srv = read(SRC + "LocalAuthServer.java")
    for path, action in ROUTES.items():
        assert f'path.startsWith("/{path}")' in srv and f'"{action}"' in srv, path
    # galat HARUS bukan JSON supaya game memanggil callback galat bawaannya
    assert 'WB_ERROR_BODY = "ERR"' in srv
    assert 'q.get("matchIds")' in srv and 'q.get("uvryid")' in srv and 'q.get("score")' in srv
    backend = read(SRC + "PlayerBackend.java")
    assert "public JSONObject worldBoss(" in backend


def test_player_function_has_all_actions_and_sql_objects():
    ts = read("kingdom-in-chaos-dtp-player-function-v1_1_0.ts")
    for action in ROUTES.values():
        assert f'"{action}"' in ts, action
    sql = read("kingdom-in-chaos-dtp-SQL-GABUNGAN-v1_1_0.sql")
    for rpc in re.findall(r'wbCall\("(game_wb_[a-z_]+)"', ts):
        assert f"function public.{rpc}(" in sql, rpc
    for table in ("game_wb_settings", "game_wb_matches", "game_wb_scores", "game_wb_tickets"):
        assert f"create table if not exists public.{table}" in sql, table
    # keamanan: fungsi Bos Dunia hanya untuk service_role
    assert "revoke all on function public.game_wb_submit(uuid, text, bigint) from public, anon, authenticated;" in sql
    assert "grant execute on function public.game_wb_submit(uuid, text, bigint) to service_role;" in sql


def test_admin_function_actions():
    ts = read("kingdom-in-chaos-dtp-game-admin-function-v1_1_0.ts")
    for action in ("get_world_boss_admin", "save_world_boss_settings", "world_boss_open_now", "world_boss_end_now"):
        assert f'action === "{action}"' in ts, action
    assert '"save_world_boss_settings", "world_boss_open_now", "world_boss_end_now"' in ts
