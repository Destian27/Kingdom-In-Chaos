-- =====================================================================
-- BAGIAN 6o: v1.4.3 SALDO MENGIKUTI GAME (Koin, Kristal, Koin Goblin, Mata Event) - tanpa "kembali ke angka lama"
-- =====================================================================
-- 1) Laporan saldo kini membawa nomor urut pengamatan (seq, naik terus, diambil saat saldo DIBACA di game). Laporan yang
--    LEBIH TUA dari yang sudah tersimpan dibuang -> laporan yang tiba terlambat / tidak berurutan tidak lagi mengembalikan
--    saldo lama (penyebab "habis beli tapi angka naik lagi").
-- 2) Mata Event ikut dilaporkan dan disimpan.
-- 3) Saldo game juga disalin ke saldo cloud pemain (coins/crystals/goblin_coins/event_eyes) tanpa menyentuh revisi admin,
--    sehingga seluruh tampilan admin ikut angka game. Daging tidak disalin (dihitung server).
-- Aman dijalankan ulang.
begin;
alter table public.game_google_player_native_wallets add column if not exists event_eyes bigint not null default 0;
alter table public.game_google_player_native_wallets add column if not exists client_seq bigint not null default 0;

drop function if exists public.game_google_sync_wallet(text, bigint, bigint, bigint, integer);
drop function if exists public.game_google_sync_wallet(text, bigint, bigint, bigint, integer, bigint, bigint);
create or replace function public.game_google_sync_wallet(
  p_google_sub text, p_coins bigint, p_crystals bigint, p_goblin bigint, p_meat integer,
  p_eyes bigint default null, p_seq bigint default null)
returns jsonb
language plpgsql security definer
set search_path = public, pg_temp
as $$
declare
  v_player record;
  v_prior record;
  v_has_prior boolean;
  v_changed boolean;
  v_prev_seen timestamptz;
  v_now timestamptz := now();
  v_eyes bigint;
begin
  if p_coins is null or p_crystals is null or p_goblin is null or p_meat is null
     or p_coins < 0 or p_crystals < 0 or p_goblin < 0 or p_meat < 0 or p_meat > 24
     or p_coins > 2147483647 or p_crystals > 2147483647 or p_goblin > 2147483647
     or (p_eyes is not null and (p_eyes < 0 or p_eyes > 2147483647)) then
    raise exception 'Saldo native tidak valid.';
  end if;
  select player_uuid, email, last_seen_at into v_player
    from public.game_google_players where google_sub = p_google_sub;
  if not found then
    raise exception 'Akun belum terdaftar sebagai pemain. Masuk ulang lewat tombol LOGIN di game.';
  end if;
  v_prev_seen := v_player.last_seen_at;

  select coins, crystals, goblin_coins, meat, event_eyes, client_seq into v_prior
    from public.game_google_player_native_wallets where player_uuid = v_player.player_uuid for update;
  v_has_prior := found;

  -- Pengamatan basi (lebih tua dari yang tersimpan): jangan menimpa; kembalikan saldo tersimpan.
  if v_has_prior and p_seq is not null and v_prior.client_seq > 0 and p_seq <= v_prior.client_seq then
    return jsonb_build_object(
      'player_uuid', v_player.player_uuid, 'email', coalesce(v_player.email, ''),
      'changed', false, 'notify', false, 'stale', true, 'last_seen_at', v_prev_seen,
      'wallet', jsonb_build_object('player_uuid', v_player.player_uuid, 'coins', v_prior.coins, 'crystals', v_prior.crystals,
        'goblin_coins', v_prior.goblin_coins, 'event_eyes', v_prior.event_eyes, 'meat', v_prior.meat));
  end if;

  v_eyes := coalesce(p_eyes, case when v_has_prior then v_prior.event_eyes else 0 end);
  if v_has_prior then
    v_changed := v_prior.coins <> p_coins or v_prior.crystals <> p_crystals
              or v_prior.goblin_coins <> p_goblin or v_prior.meat <> p_meat or v_prior.event_eyes <> v_eyes;
  else
    v_changed := true;
  end if;

  insert into public.game_google_player_native_wallets(player_uuid, coins, crystals, goblin_coins, meat, event_eyes, client_seq,
                                                       client_observed_at, server_received_at)
  values (v_player.player_uuid, p_coins, p_crystals, p_goblin, p_meat, v_eyes, coalesce(p_seq, 0), v_now, v_now)
  on conflict (player_uuid) do update
    set coins = excluded.coins, crystals = excluded.crystals, goblin_coins = excluded.goblin_coins,
        meat = excluded.meat, event_eyes = excluded.event_eyes,
        client_seq = greatest(public.game_google_player_native_wallets.client_seq, excluded.client_seq),
        client_observed_at = excluded.client_observed_at,
        server_received_at = excluded.server_received_at;

  -- Saldo cloud mengikuti game (tidak menyentuh *_admin_revision, jadi tidak memicu penimpaan balik ke game).
  if v_changed then
    update public.game_google_player_economy
       set coins = p_coins, crystals = p_crystals, goblin_coins = p_goblin,
           event_eyes = case when p_eyes is not null then p_eyes else event_eyes end,
           updated_at = v_now
     where player_uuid = v_player.player_uuid;
  end if;

  update public.game_google_players set last_seen_at = v_now, updated_at = v_now
   where player_uuid = v_player.player_uuid;

  if v_changed then
    insert into public.game_google_activity(actor_type, player_uuid, actor_email, action, details)
    values ('player', v_player.player_uuid, coalesce(v_player.email, ''), 'native_wallet_observed',
      jsonb_build_object('coins', p_coins, 'crystals', p_crystals, 'goblin_coins', p_goblin, 'meat', p_meat, 'event_eyes', v_eyes,
        'coins_before', case when v_has_prior then v_prior.coins end,
        'crystals_before', case when v_has_prior then v_prior.crystals end));
  end if;

  return jsonb_build_object(
    'player_uuid', v_player.player_uuid,
    'email', coalesce(v_player.email, ''),
    'changed', v_changed, 'stale', false,
    'notify', v_changed or not v_has_prior or v_prev_seen is null or v_now - v_prev_seen >= interval '8 seconds',
    'last_seen_at', v_now,
    'wallet', jsonb_build_object('player_uuid', v_player.player_uuid, 'coins', p_coins, 'crystals', p_crystals,
      'goblin_coins', p_goblin, 'event_eyes', v_eyes, 'meat', p_meat, 'client_observed_at', v_now, 'server_received_at', v_now));
end;
$$;
revoke all on function public.game_google_sync_wallet(text, bigint, bigint, bigint, integer, bigint, bigint) from public, anon, authenticated;
grant execute on function public.game_google_sync_wallet(text, bigint, bigint, bigint, integer, bigint, bigint) to service_role;
commit;

select 'game_google_sync_wallet seq+eyes (v1.4.3)' as cek,
       to_regprocedure('public.game_google_sync_wallet(text,bigint,bigint,bigint,integer,bigint,bigint)') is not null as ok;
