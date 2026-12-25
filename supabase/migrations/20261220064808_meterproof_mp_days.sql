create or replace function public.mp_days(p_device uuid) returns jsonb
language sql stable security invoker set search_path = public as $$
  with tr as (
    select to_char(t.t at time zone 'Africa/Casablanca', 'YYYY-MM-DD') as day, count(*) as n
    from mp_track t where t.device_id = p_device group by 1
  ), rc as (
    select to_char(r.t at time zone 'Africa/Casablanca', 'YYYY-MM-DD') as day, count(*) as n
    from mp_records r where r.device_id = p_device group by 1
  ), d as (
    select coalesce(tr.day, rc.day) as day, coalesce(tr.n, 0) as track, coalesce(rc.n, 0) as records
    from tr full outer join rc on tr.day = rc.day
    order by 1 desc limit 60
  )
  select coalesce(jsonb_agg(to_jsonb(d) order by d.day desc), '[]'::jsonb) from d;
$$;
revoke all on function public.mp_days(uuid) from public, anon, authenticated;
grant execute on function public.mp_days(uuid) to service_role;