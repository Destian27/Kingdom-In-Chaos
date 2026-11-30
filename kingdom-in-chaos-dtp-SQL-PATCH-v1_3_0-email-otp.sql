-- PATCH v1_3_0 (email-otp): HANYA bagian Email + OTP. Pakai bila SQL GABUNGAN v1_2_3/v1_2_6 sudah pernah dijalankan.
-- Bila belum pernah menjalankan SQL apa pun, jalankan SQL GABUNGAN v1_3_0 saja (sudah termasuk bagian ini). Aman diulang.
-- =====================================================================
-- BAGIAN v1.3.0: Daftar & Masuk dengan Email + Kode OTP
-- =====================================================================
-- =====================================================================
-- Kingdom In Chaos DTP v1.3.0 — DAFTAR & MASUK dengan EMAIL + KODE OTP
-- Jalankan SEKALI di Supabase SQL Editor SEBELUM deploy function google-player v1_3_0.
-- Aman dijalankan ulang. Tabel hanya bisa diakses service_role (Edge Function).
--
-- Isi:
--   game_email_otp            : 1 baris OTP aktif per email (hash saja, kedaluwarsa 10 menit)
--   game_player_device_secrets: rahasia perangkat (hash) untuk masuk ulang otomatis tanpa OTP baru
--   game_email_otp_issue()    : buat/ganti OTP, jeda kirim ulang 60 detik, maks 5 kiriman per jam
--   game_email_otp_verify()   : cek OTP atomik, maks 5 salah lalu terkunci sampai kode baru diminta
-- =====================================================================
begin;

create table if not exists public.game_email_otp (
  email        text primary key check (email = lower(email) and char_length(email) between 5 and 254),
  code_hash    text not null,
  expires_at   timestamptz not null,
  attempts     integer not null default 0 check (attempts >= 0),
  send_count   integer not null default 1 check (send_count >= 1),
  window_start timestamptz not null default now(),
  last_sent_at timestamptz not null default now(),
  created_at   timestamptz not null default now()
);
create index if not exists game_email_otp_expires_idx on public.game_email_otp(expires_at);

create table if not exists public.game_player_device_secrets (
  secret_hash  text primary key check (char_length(secret_hash) = 64),
  player_uuid  uuid not null references public.game_google_players(player_uuid) on delete cascade,
  device_id    text not null default '',
  created_at   timestamptz not null default now(),
  last_used_at timestamptz not null default now()
);
create index if not exists game_player_device_secrets_player_idx
  on public.game_player_device_secrets(player_uuid, last_used_at desc);

alter table public.game_email_otp enable row level security;
alter table public.game_player_device_secrets enable row level security;
revoke all on public.game_email_otp, public.game_player_device_secrets from public, anon, authenticated;
grant select, insert, update, delete on public.game_email_otp, public.game_player_device_secrets to service_role;

-- Buat / ganti OTP. Hasil: 'ok' | 'cooldown' | 'hourly'
create or replace function public.game_email_otp_issue(p_email text, p_code_hash text, p_ttl_seconds integer default 600)
returns text
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  r public.game_email_otp;
  v_email text := lower(btrim(coalesce(p_email, '')));
  v_in_window boolean;
begin
  if char_length(v_email) < 5 or p_code_hash is null or char_length(p_code_hash) < 32 then
    raise exception 'Parameter OTP tidak valid.';
  end if;
  select * into r from public.game_email_otp where email = v_email for update;
  if found then
    if now() - r.last_sent_at < interval '60 seconds' then return 'cooldown'; end if;
    v_in_window := r.window_start > now() - interval '1 hour';
    if v_in_window and r.send_count >= 5 then return 'hourly'; end if;
    update public.game_email_otp
       set code_hash = p_code_hash,
           expires_at = now() + make_interval(secs => greatest(60, least(p_ttl_seconds, 1800))),
           attempts = 0,
           last_sent_at = now(),
           send_count = case when v_in_window then r.send_count + 1 else 1 end,
           window_start = case when v_in_window then r.window_start else now() end
     where email = v_email;
  else
    insert into public.game_email_otp(email, code_hash, expires_at)
    values (v_email, p_code_hash, now() + make_interval(secs => greatest(60, least(p_ttl_seconds, 1800))));
  end if;
  -- pembersihan ringan baris kedaluwarsa lama (> 1 hari)
  delete from public.game_email_otp where expires_at < now() - interval '1 day';
  return 'ok';
end;
$$;
revoke all on function public.game_email_otp_issue(text, text, integer) from public, anon, authenticated;
grant execute on function public.game_email_otp_issue(text, text, integer) to service_role;

-- Batalkan OTP bila pengiriman email gagal (agar jeda 60 detik tidak menghukum pemain).
create or replace function public.game_email_otp_revoke(p_email text)
returns void
language sql
security definer
set search_path = public, pg_temp
as $$
  delete from public.game_email_otp where email = lower(btrim(coalesce(p_email, '')));
$$;
revoke all on function public.game_email_otp_revoke(text) from public, anon, authenticated;
grant execute on function public.game_email_otp_revoke(text) to service_role;

-- Cek OTP. Hasil: 'ok' (OTP langsung dihapus = sekali pakai) | 'none' | 'expired' | 'wrong' | 'locked'
create or replace function public.game_email_otp_verify(p_email text, p_code_hash text)
returns text
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  r public.game_email_otp;
  v_email text := lower(btrim(coalesce(p_email, '')));
begin
  select * into r from public.game_email_otp where email = v_email for update;
  if not found then return 'none'; end if;
  if r.expires_at < now() then
    delete from public.game_email_otp where email = v_email;
    return 'expired';
  end if;
  if r.attempts >= 5 then return 'locked'; end if;
  if r.code_hash = p_code_hash then
    delete from public.game_email_otp where email = v_email;
    return 'ok';
  end if;
  update public.game_email_otp set attempts = attempts + 1 where email = v_email;
  if r.attempts + 1 >= 5 then return 'locked'; end if;
  return 'wrong';
end;
$$;
revoke all on function public.game_email_otp_verify(text, text) from public, anon, authenticated;
grant execute on function public.game_email_otp_verify(text, text) to service_role;

commit;

-- Cek hasil (harus 'true' semua):
select 'tabel game_email_otp' as cek, to_regclass('public.game_email_otp') is not null as ok
union all select 'tabel game_player_device_secrets', to_regclass('public.game_player_device_secrets') is not null
union all select 'fungsi game_email_otp_issue', to_regprocedure('public.game_email_otp_issue(text,text,integer)') is not null
union all select 'fungsi game_email_otp_verify', to_regprocedure('public.game_email_otp_verify(text,text)') is not null
union all select 'fungsi game_email_otp_revoke', to_regprocedure('public.game_email_otp_revoke(text)') is not null;
