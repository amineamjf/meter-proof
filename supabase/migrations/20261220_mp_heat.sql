-- خريطة حرارة: كثافة نقاط المسار لكل العمال في فترة، مجمعة في خلايا ~11 م
create or replace function public.mp_heat(p_from timestamptz, p_to timestamptz) returns jsonb
language sql stable security invoker set search_path = public as $$
  with g as (
    select round(lat::numeric, 4) as la, round(lon::numeric, 4) as lo, count(*) as n,
           count(distinct device_id) as w
    from mp_track
    where t >= p_from and t < p_to and lat is not null and lon is not null
    group by 1, 2
    order by n desc limit 20000
  )
  select coalesce(jsonb_agg(jsonb_build_array(g.la, g.lo, g.n, g.w)), '[]'::jsonb) from g;
$$;
revoke all on function public.mp_heat(timestamptz, timestamptz) from public, anon, authenticated;
grant execute on function public.mp_heat(timestamptz, timestamptz) to service_role;
