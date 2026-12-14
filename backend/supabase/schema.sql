create extension if not exists pgcrypto;

create table if not exists public.profiles (
  id uuid primary key default gen_random_uuid(),
  display_name text not null default 'Pendengar',
  country text,
  city text,
  share_location boolean not null default false,
  opted_in boolean not null default false,
  top_artists jsonb not null default '[]'::jsonb,
  top_genres jsonb not null default '[]'::jsonb,
  updated_at timestamptz not null default now()
);

create table if not exists public.songs (
  video_id text primary key,
  title text not null default '',
  artist text not null default ''
);

create table if not exists public.chord_sheets (
  id uuid primary key default gen_random_uuid(),
  song_id text not null references public.songs(video_id) on delete cascade,
  author_id uuid references public.profiles(id) on delete set null,
  key text,
  capo int not null default 0 check (capo between 0 and 11),
  text text not null,
  helpful int not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.chord_revisions (
  id bigserial primary key,
  sheet_id uuid not null references public.chord_sheets(id) on delete cascade,
  text text not null,
  created_at timestamptz not null default now()
);

create table if not exists public.chord_ratings (
  sheet_id uuid not null references public.chord_sheets(id) on delete cascade,
  rater_id uuid not null references public.profiles(id) on delete cascade,
  helpful boolean not null default true,
  created_at timestamptz not null default now(),
  primary key (sheet_id, rater_id)
);

create index if not exists chord_sheets_song_idx on public.chord_sheets (song_id, helpful desc);
create index if not exists chord_revisions_sheet_idx on public.chord_revisions (sheet_id, created_at desc);

alter table public.profiles enable row level security;
alter table public.songs enable row level security;
alter table public.chord_sheets enable row level security;
alter table public.chord_revisions enable row level security;
alter table public.chord_ratings enable row level security;

create policy profiles_public_read on public.profiles
  for select using (opted_in);
create policy profiles_own_write on public.profiles
  for all using (auth.uid() = id) with check (auth.uid() = id);

create policy songs_public_read on public.songs
  for select using (true);

create policy sheets_public_read on public.chord_sheets
  for select using (true);
create policy sheets_author_write on public.chord_sheets
  for insert with check (auth.uid() = author_id);
create policy sheets_author_update on public.chord_sheets
  for update using (auth.uid() = author_id) with check (auth.uid() = author_id);

create policy revisions_public_read on public.chord_revisions
  for select using (true);

create policy ratings_public_read on public.chord_ratings
  for select using (true);
create policy ratings_own_write on public.chord_ratings
  for all using (auth.uid() = rater_id) with check (auth.uid() = rater_id);
