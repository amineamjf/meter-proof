-- Binds a device to the merchant owning the code in ONE statement, so two phones activating at the same instant
-- cannot both win. Returns the merchant row, or nothing when the code is bound to another device.
create or replace function public.bind_device(p_code text, p_device text, p_name text, p_token_hash text)
returns table (name text, status text, expires_at timestamptz)
language sql
security definer
set search_path = public
as $$
  update merchants m
     set device_id = p_device,
         device_name = p_name,
         token_hash = p_token_hash,
         activated_at = coalesce(m.activated_at, now()),
         last_seen_at = now()
   where m.activation_code = p_code
     and (m.device_id is null or m.device_id = p_device)
  returning m.name, m.status, m.expires_at;
$$;
revoke execute on function public.bind_device(text, text, text, text) from public, anon, authenticated;
grant execute on function public.bind_device(text, text, text, text) to service_role;