-- Kingdom In Chaos DTP v1.0.9 — Kode Hadiah TANPA LOGIN (tamu) + tercatat permanen setelah masuk
-- Jalankan SEKALI di Supabase SQL Editor, SETELAH SQL GABUNGAN v17_14_20 dan SQL v1_0_7-login-password.
-- Aman dijalankan ulang. Tidak menghapus data lama.
--
-- Cara kerja:
--  * Pemain TANPA akun menukar kode -> klaim disimpan dengan device_id (UUID acak dari perangkat), player_uuid kosong.
--  * Begitu perangkat itu Masuk/Daftar, semua klaim tamu perangkat tsb otomatis dipindahkan ke akun
--    (player_uuid terisi) sehingga tersimpan permanen dan admin bisa melihat siapa yang sudah klaim.
--  * Satu perangkat hanya bisa klaim satu kode yang sama satu kali (cek device_id), satu akun satu kali (aturan lama).
begin;

alter table public.game_reward_code_claims alter column player_uuid drop not null;
alter table public.game_reward_code_claims
  add column if not exists device_id text,
  add column if not exists guest boolean not null default false,
  add column if not exists attached_at timestamptz;

alter table public.game_reward_code_claims drop constraint if exists game_reward_claims_device_chk;
alter table public.game_reward_code_claims add constraint game_reward_claims_device_chk
  check (device_id is null or device_id ~ '^[A-Za-z0-9-]{16,64}$');
alter table public.game_reward_code_claims drop constraint if exists game_reward_claims_owner_chk;
alter table public.game_reward_code_claims add constraint game_reward_claims_owner_chk
  check (player_uuid is not null or (guest and device_id is not null));

create unique index if not exists game_reward_claims_guest_device_uq
  on public.game_reward_code_claims(code_id, device_id) where guest;
create index if not exists game_reward_claims_device_idx
  on public.game_reward_code_claims(device_id) where device_id is not null;
create index if not exists game_reward_claims_code_idx
  on public.game_reward_code_claims(code_id, claimed_at desc);

-- Tukar kode tanpa akun. Hadiah dikembalikan agar APK memasukkannya ke saldo game di perangkat.
create or replace function public.game_guest_redeem_reward_code(p_device_id text, p_code text)
returns jsonb
language plpgsql security definer
set search_path = public, pg_temp
as $$
declare
  v_code public.game_reward_codes;
  v_reward jsonb;
  v_claim_id uuid;
begin
  if p_device_id is null or p_device_id !~ '^[A-Za-z0-9-]{16,64}$' then
    raise exception 'ID perangkat tidak valid.';
  end if;
  select * into v_code from public.game_reward_codes where code = upper(btrim(p_code)) for update;
  if not found then raise exception 'Kode hadiah tidak ditemukan.'; end if;
  if not v_code.enabled then raise exception 'Kode hadiah sudah dinonaktifkan.'; end if;
  if v_code.starts_at is not null and now() < v_code.starts_at then raise exception 'Kode hadiah belum berlaku.'; end if;
  if v_code.expires_at is not null and now() > v_code.expires_at then raise exception 'Kode hadiah sudah kedaluwarsa.'; end if;
  if v_code.uses_count >= v_code.max_uses then raise exception 'Kuota kode hadiah sudah habis.'; end if;
  if exists(select 1 from public.game_reward_code_claims where code_id = v_code.code_id and device_id = p_device_id) then
    raise exception 'Perangkat ini sudah pernah memakai kode tersebut.';
  end if;

  v_reward := v_code.reward_config;
  insert into public.game_reward_code_claims(code_id, player_uuid, reward_applied, native_credit, device_id, guest)
  values(v_code.code_id, null, v_reward, false, p_device_id, true)
  returning claim_id into v_claim_id;
  update public.game_reward_codes set uses_count = uses_count + 1 where code_id = v_code.code_id;

  return jsonb_build_object('guest', true,
    'claim', jsonb_build_object('claim_id', v_claim_id, 'code', v_code.code, 'rewards', v_reward));
end;
$$;
revoke all on function public.game_guest_redeem_reward_code(text, text) from public, anon, authenticated;
grant execute on function public.game_guest_redeem_reward_code(text, text) to service_role;

-- Pindahkan klaim tamu perangkat ini ke akun yang baru masuk. Hadiah Koin/Kristal/Goblin sudah masuk ke game
-- saat tamu menukar; hanya Mata Event (saldo akun, dipakai Event Shop) dikreditkan di sini, sekali saja.
create or replace function public.game_attach_guest_claims(p_player_uuid uuid, p_device_id text)
returns jsonb
language plpgsql security definer
set search_path = public, pg_temp
as $$
declare
  r record;
  v_attached integer := 0;
  v_skipped integer := 0;
  v_eyes bigint := 0;
  v_row_eyes bigint;
begin
  if p_player_uuid is null or p_device_id is null or p_device_id !~ '^[A-Za-z0-9-]{16,64}$' then
    return jsonb_build_object('attached', 0, 'skipped', 0, 'event_eyes', 0);
  end if;
  for r in
    select claim_id, code_id, reward_applied from public.game_reward_code_claims
     where device_id = p_device_id and guest and player_uuid is null
     order by claimed_at for update
  loop
    if exists(select 1 from public.game_reward_code_claims where code_id = r.code_id and player_uuid = p_player_uuid) then
      v_skipped := v_skipped + 1;
      continue;
    end if;
    update public.game_reward_code_claims
       set player_uuid = p_player_uuid, guest = false, attached_at = now()
     where claim_id = r.claim_id;
    v_attached := v_attached + 1;
    v_row_eyes := least(2147483647, greatest(0, coalesce((r.reward_applied->>'event_eyes')::bigint, 0)));
    v_eyes := v_eyes + v_row_eyes;
  end loop;
  if v_eyes > 0 then
    insert into public.game_google_player_economy(player_uuid) values(p_player_uuid) on conflict do nothing;
    update public.game_google_player_economy
       set event_eyes = least(2147483647, event_eyes + v_eyes), updated_at = now()
     where player_uuid = p_player_uuid;
  end if;
  return jsonb_build_object('attached', v_attached, 'skipped', v_skipped, 'event_eyes', v_eyes);
end;
$$;
revoke all on function public.game_attach_guest_claims(uuid, text) from public, anon, authenticated;
grant execute on function public.game_attach_guest_claims(uuid, text) to service_role;

commit;
