-- =====================================================================
-- BAGIAN 6n: v1.4.2 BOS DUNIA - HP BOS HANYA DIKIRIM SEKALI DI AKHIR PERTARUNGAN
-- =====================================================================
-- APK tidak lagi mengirim damage tiap detik. Damage dikumpulkan di perangkat dan dikirim SEKALI (wb_hit final=true) saat
-- semua karakter mati atau bos mati. Agar total damage seluruh pertarungan tidak terpotong batas 60 detik, kiriman FINAL
-- boleh memuat damage selama maks 2 jam x max_damage_per_sec. Aman dijalankan ulang.
create or replace function public.game_wb_hit(p_player uuid, p_ticket text, p_damage bigint, p_final boolean default false)
returns jsonb
language plpgsql security definer set search_path = public
as $$
declare
  s public.game_wb_settings; t public.game_wb_tickets; m public.game_wb_matches;
  v_add bigint := 0; v_applied bigint := 0; v_before bigint; v_nick text; v_secs numeric; v_ended boolean := false; v_hit_match bigint := null;
begin
  select * into s from public.game_wb_settings where id = 1;
  if p_ticket is not null and p_ticket <> '' then
    select * into t from public.game_wb_tickets where ticket = p_ticket and player_uuid = p_player for update;
    if t.ticket is not null then
      v_hit_match := t.match_id;
      select * into m from public.game_wb_matches where match_id = t.match_id for update;
      if m.match_id is null or now() >= m.ends_at or m.cur_hp <= 0 or m.killed_at is not null then
        v_ended := true;
      elsif t.used_at is not null or t.ended_at is not null then
        v_ended := true;
      elsif coalesce(p_damage, 0) > 0 then
        -- v1.4.2: kiriman tunggal di AKHIR pertarungan memuat damage seluruh pertarungan -> batas waktu dihitung sejak
        -- kiriman terakhir/tiket terbit (maks 2 jam), bukan 60 dtk. Kiriman non-final tetap maks 60 dtk (anti-curang).
        v_secs := greatest(1, least(case when p_final then 7200 else 60 end, extract(epoch from (now() - coalesce(t.last_hit_at, t.issued_at)))));
        v_add := least(p_damage, (s.max_damage_per_sec * v_secs)::bigint);
        update public.game_wb_tickets
           set live_damage = live_damage + v_add, live_hits = live_hits + 1, last_hit_at = now()
         where ticket = t.ticket;
        insert into public.game_wb_scores(match_id, player_uuid, score, hits, damage)
          values (m.match_id, p_player, 0, 0, v_add)
        on conflict (match_id, player_uuid) do update
          set damage = public.game_wb_scores.damage + excluded.damage, updated_at = now();
        v_before := m.cur_hp;
        update public.game_wb_matches set cur_hp = greatest(cur_hp - v_add, 0) where match_id = m.match_id returning * into m;
        v_applied := v_add;
        if v_before > 0 and m.cur_hp = 0 and m.killed_at is null then
          select coalesce(nullif(btrim(nickname), ''), 'Pemain') into v_nick from public.game_google_players where player_uuid = p_player;
          update public.game_wb_matches
             set killed_at = now(), last_blood_player = p_player, last_blood_name = coalesce(v_nick, 'Pemain')
           where match_id = m.match_id;
        end if;
      end if;
    end if;
  end if;
  -- v1.4.0: kiriman AKHIR pertarungan (semua karakter mati / bos mati / selesai) -> mulai jeda serang ulang.
  if p_final and coalesce(p_ticket, '') <> '' and t.ticket is not null then
    update public.game_wb_tickets set ended_at = now() where ticket = t.ticket and ended_at is null;
  end if;
  return public.game_wb_view(p_player)
         || jsonb_build_object('hit_applied', v_applied, 'hit_ended', v_ended, 'hit_match_id', v_hit_match);
end;
$$;

revoke all on function public.game_wb_hit(uuid, text, bigint, boolean) from public, anon, authenticated;
grant execute on function public.game_wb_hit(uuid, text, bigint, boolean) to service_role;

select 'fungsi game_wb_hit akhir-tunggal (v1.4.2)' as cek, to_regprocedure('public.game_wb_hit(uuid,text,bigint,boolean)') is not null as ok;
