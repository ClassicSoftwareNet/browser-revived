-- ============================================================================
-- Browser Revived — Supabase Setup SQL
-- Run this in: Supabase Dashboard -> SQL Editor -> New Query
--
-- ALSO in Supabase Dashboard:
-- 1. Authentication -> Providers -> Email -> turn OFF "Confirm email"
--    (you can turn it back ON later when you connect a custom SMTP provider).
-- 2. Authentication -> Hooks -> Before User Created:
--    Enable and select schema "public", function "block_underage_signup".
-- 3. Project Settings -> JWT Keys -> switch to Asymmetric Signing Keys (ECC P-256)
--    so /.well-known/jwks.json publishes your public verification key.
-- ============================================================================

-- 1. Before User Created Auth Hook: 13+ age gate + display_name validation
CREATE OR REPLACE FUNCTION public.block_underage_signup(event jsonb)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    meta         jsonb := COALESCE(event->'user'->'user_metadata', '{}'::jsonb);
    raw_year     text  := meta->>'birth_year';
    raw_month    text  := meta->>'birth_month';
    raw_day      text  := COALESCE(meta->>'birth_day', '1');
    raw_name     text  := meta->>'display_name';
    b_year       int;
    b_month      int;
    b_day        int;
    birth_dt     date;
    today_utc    date  := (now() AT TIME ZONE 'UTC')::date;
    trimmed_name text;
BEGIN
    -- Validate birth_year, birth_month, and birth_day strictly
    IF raw_year IS NULL OR raw_month IS NULL
       OR raw_year !~ '^[0-9]{4}$'
       OR raw_month !~ '^[0-9]{1,2}$'
       OR raw_day !~ '^[0-9]{1,2}$' THEN
        RETURN jsonb_build_object(
            'error', jsonb_build_object(
                'http_code', 400,
                'message', 'Valid birth_year, birth_month, and birth_day are required.'
            )
        );
    END IF;

    b_year  := raw_year::int;
    b_month := raw_month::int;
    b_day   := raw_day::int;

    IF b_year < 1900 OR b_year > EXTRACT(YEAR FROM today_utc)::int
       OR b_month < 1 OR b_month > 12 OR b_day < 1 OR b_day > 31 THEN
        RETURN jsonb_build_object(
            'error', jsonb_build_object(
                'http_code', 400,
                'message', 'Invalid birth date.'
            )
        );
    END IF;

    BEGIN
        birth_dt := make_date(b_year, b_month, b_day);
    EXCEPTION WHEN others THEN
        RETURN jsonb_build_object(
            'error', jsonb_build_object(
                'http_code', 400,
                'message', 'Invalid calendar birth date.'
            )
        );
    END;

    -- Enforce exact 13+ age gate (UTC year, month, and day)
    IF birth_dt > (today_utc - INTERVAL '13 years')::date THEN
        RETURN jsonb_build_object(
            'error', jsonb_build_object(
                'http_code', 403,
                'message', 'Account creation is not available.'
            )
        );
    END IF;

    -- Validate display_name: trimmed, 1-30 chars, A-Z a-z space _ - ., must include a letter
    trimmed_name := btrim(COALESCE(raw_name, ''));
    IF length(trimmed_name) < 1 OR length(trimmed_name) > 30
       OR trimmed_name !~ '^[A-Za-z _.-]{1,30}$'
       OR trimmed_name !~ '[A-Za-z]' THEN
        RETURN jsonb_build_object(
            'error', jsonb_build_object(
                'http_code', 400,
                'message', 'Invalid display_name.'
            )
        );
    END IF;

    RETURN '{}'::jsonb;
END;
$$;

GRANT EXECUTE ON FUNCTION public.block_underage_signup(jsonb) TO supabase_auth_admin;
REVOKE EXECUTE ON FUNCTION public.block_underage_signup(jsonb) FROM PUBLIC, authenticated, anon;

-- 2. Public 'avatars' bucket (200 KB max, WebP / JPEG only)
INSERT INTO storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
VALUES ('avatars', 'avatars', true, 204800, ARRAY['image/webp', 'image/jpeg'])
ON CONFLICT (id) DO UPDATE
SET public             = true,
    file_size_limit    = 204800,
    allowed_mime_types = ARRAY['image/webp', 'image/jpeg'];

-- 3. Strict single-file per-user RLS on storage.objects
-- Prevents users from uploading multiple files into their folder to exhaust 1 GB free quota
-- SELECT policy is also required by Postgres RLS for INSERT ... ON CONFLICT (x-upsert: true)
DROP POLICY IF EXISTS "Anyone can read avatars" ON storage.objects;
CREATE POLICY "Anyone can read avatars"
ON storage.objects FOR SELECT
USING (bucket_id = 'avatars');

DROP POLICY IF EXISTS "Users can upload own single avatar" ON storage.objects;
CREATE POLICY "Users can upload own single avatar"
ON storage.objects FOR INSERT TO authenticated
WITH CHECK (
    bucket_id = 'avatars'
    AND (storage.foldername(name))[1] = auth.uid()::text
    AND name = (auth.uid()::text || '/avatar.webp')
);

DROP POLICY IF EXISTS "Users can overwrite own single avatar" ON storage.objects;
CREATE POLICY "Users can overwrite own single avatar"
ON storage.objects FOR UPDATE TO authenticated
USING (
    bucket_id = 'avatars'
    AND (storage.foldername(name))[1] = auth.uid()::text
    AND name = (auth.uid()::text || '/avatar.webp')
)
WITH CHECK (
    bucket_id = 'avatars'
    AND (storage.foldername(name))[1] = auth.uid()::text
    AND name = (auth.uid()::text || '/avatar.webp')
);

DROP POLICY IF EXISTS "Users can delete own single avatar" ON storage.objects;
CREATE POLICY "Users can delete own single avatar"
ON storage.objects FOR DELETE TO authenticated
USING (
    bucket_id = 'avatars'
    AND (storage.foldername(name))[1] = auth.uid()::text
    AND name = (auth.uid()::text || '/avatar.webp')
);
