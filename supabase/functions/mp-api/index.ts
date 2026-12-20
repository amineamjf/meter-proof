// MeterProof: دالة الاستقبال ولوحة المدير.
// - الأجهزة: POST /activate (رمز تفعيل) ثم POST /sync (رمز الجهاز في Authorization: Bearer).
// - المدير: /admin/* (مفتاح المدير في Authorization: Bearer؛ نخزّن بصمته فقط في mp_admin_keys).
// الدالة تُنشر بـ verify_jwt=false لأنها تتحقق بنفسها. كل الوصول للجداول بمفتاح الخدمة من داخلها فقط.
import { createClient } from "jsr:@supabase/supabase-js@2";

const sb = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false, autoRefreshToken: false } },
);

const CORS: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, content-type",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS, "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}

const enc = new TextEncoder();

async function sha256(s: string): Promise<string> {
  const d = await crypto.subtle.digest("SHA-256", enc.encode(s));
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function randHex(bytes: number): string {
  const a = new Uint8Array(bytes);
  crypto.getRandomValues(a);
  return [...a].map((b) => b.toString(16).padStart(2, "0")).join("");
}

// أحرف بلا لبس (بدون 0/O و1/I)، وعددها 32 فلا انحياز في التوزيع
const ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
function newCode(len = 10): string {
  const a = new Uint8Array(len);
  crypto.getRandomValues(a);
  return [...a].map((b) => ALPHABET[b % ALPHABET.length]).join("");
}

function bearer(req: Request): string {
  const h = req.headers.get("authorization") ?? "";
  return h.replace(/^Bearer\s+/i, "").trim();
}

function clientIp(req: Request): string {
  return (req.headers.get("x-forwarded-for") ?? "").split(",")[0].trim() || "unknown";
}

/** يعيد true إن تجاوز المفتاح الحد في الدقيقة الحالية. عند خلل في العدّاد لا نحجب أحدًا. */
async function limited(key: string, max: number): Promise<boolean> {
  const bucket = Math.floor(Date.now() / 60000);
  const { data, error } = await sb.rpc("mp_hit", { p_key: key, p_bucket: bucket });
  if (Math.random() < 0.02) {
    await sb.from("mp_rate").delete().lt("bucket", bucket - 60);
  }
  if (error) return false;
  return (data as number) > max;
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function num(v: unknown): number | null {
  const n = typeof v === "number" ? v : parseFloat(String(v ?? ""));
  return Number.isFinite(n) ? n : null;
}

/** وقت بالميلي ثانية (رقم أو نص) إلى ISO، مع رفض ما قبل 2020 أو بعد الغد */
function tsOf(v: unknown): string | null {
  const n = num(v);
  if (n === null) return null;
  if (n < 1577836800000 || n > Date.now() + 86400000) return null;
  return new Date(n).toISOString();
}

function str(v: unknown, max = 500): string | null {
  if (v === null || v === undefined) return null;
  const s = String(v);
  return s.length ? s.slice(0, max) : null;
}

// ------------------------------------------------------------------ الأجهزة

type Device = {
  id: string;
  status: string;
  last_fix_at: string | null;
  config: Record<string, unknown>;
  config_version: number;
};

async function authDevice(req: Request): Promise<Device | null> {
  const tok = bearer(req);
  if (!tok) return null;
  const { data } = await sb
    .from("mp_devices")
    .select("id,status,last_fix_at,config,config_version")
    .eq("token_hash", await sha256(tok))
    .maybeSingle();
  if (!data || data.status !== "active") return null;
  return data as Device;
}

async function activate(req: Request): Promise<Response> {
  if (await limited(`act:${clientIp(req)}`, 10)) return json({ error: "too_many_requests" }, 429);
  const b = await req.json().catch(() => null);
  const code = String(b?.code ?? "").toUpperCase().replace(/[^A-Z0-9]/g, "");
  if (code.length < 8 || code.length > 16) return json({ error: "invalid_code" }, 400);

  const token = randHex(32);
  // ربط ذرّي: ينجح مرة واحدة فقط لكل رمز
  const { data, error } = await sb
    .from("mp_devices")
    .update({ token_hash: await sha256(token), bound_at: new Date().toISOString() })
    .eq("activation_code", code)
    .eq("status", "active")
    .is("token_hash", null)
    .select("id,config,config_version")
    .maybeSingle();
  if (error) {
    console.error("activate", error.message);
    return json({ error: "server_error" }, 500);
  }
  if (!data) return json({ error: "invalid_or_used_code" }, 403);
  return json({ ok: true, token, config: data.config, config_version: data.config_version });
}

const MAX_TRACK = 500;
const MAX_EVENTS = 200;
const MAX_RECORDS = 200;

async function sync(req: Request): Promise<Response> {
  const dev = await authDevice(req);
  if (!dev) return json({ error: "unauthorized" }, 401);
  if (await limited(`sync:${dev.id}`, 60)) return json({ error: "too_many_requests" }, 429);

  const len = Number(req.headers.get("content-length") ?? "0");
  if (len > 1_000_000) return json({ error: "too_large" }, 413);
  const b = await req.json().catch(() => null);
  if (!b || typeof b !== "object") return json({ error: "bad_json" }, 400);

  let rejected = 0;

  const trackRows: Record<string, unknown>[] = [];
  for (const p of (Array.isArray(b.track) ? b.track.slice(0, MAX_TRACK) : [])) {
    const t = tsOf(p?.t);
    const lat = num(p?.lat);
    const lon = num(p?.lon);
    if (!t || lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
      rejected++;
      continue;
    }
    trackRows.push({
      device_id: dev.id, t, lat, lon,
      acc: num(p?.acc), reason: str(p?.r, 20), flags: str(p?.flags, 100),
    });
  }

  const eventRows: Record<string, unknown>[] = [];
  for (const e of (Array.isArray(b.events) ? b.events.slice(0, MAX_EVENTS) : [])) {
    const t = tsOf(e?.t);
    const id = String(e?.id ?? "");
    const type = str(e?.type, 60);
    if (!t || !UUID_RE.test(id) || !type) {
      rejected++;
      continue;
    }
    eventRows.push({
      device_id: dev.id, event_id: id, type, t,
      lat: num(e?.lat), lon: num(e?.lon), acc: num(e?.acc),
      detail: str(e?.detail, 1000), prev: str(e?.prev, 80), hash: str(e?.hash, 80),
    });
  }

  const recordRows: Record<string, unknown>[] = [];
  for (const r of (Array.isArray(b.records) ? b.records.slice(0, MAX_RECORDS) : [])) {
    const t = tsOf(r?.t);
    const id = String(r?.id ?? "");
    if (!t || !UUID_RE.test(id)) {
      rejected++;
      continue;
    }
    recordRows.push({
      device_id: dev.id, record_id: id, t,
      lat: num(r?.lat), lon: num(r?.lon), acc: num(r?.acc),
      mode: str(r?.mode, 30), sha: str(r?.sha, 80), prev: str(r?.prev, 80), hash: str(r?.hash, 80),
      flags: str(r?.flags, 200), meter: str(r?.meter, 100),
    });
  }

  // الإدخال متكرر الأمان: التكرار يُتجاهل، فإعادة المحاولة بعد انقطاع لا تضاعف شيئًا
  const jobs = [
    trackRows.length
      ? sb.from("mp_track").upsert(trackRows, { onConflict: "device_id,t,lat,lon", ignoreDuplicates: true })
      : null,
    eventRows.length
      ? sb.from("mp_events").upsert(eventRows, { onConflict: "device_id,event_id", ignoreDuplicates: true })
      : null,
    recordRows.length
      ? sb.from("mp_records").upsert(recordRows, { onConflict: "device_id,record_id", ignoreDuplicates: true })
      : null,
  ];
  for (const j of jobs) {
    if (!j) continue;
    const { error } = await j;
    if (error) {
      console.error("sync insert", error.message);
      return json({ error: "server_error" }, 500);
    }
  }

  // حالة الجهاز
  const s = (b.status && typeof b.status === "object") ? b.status : {};
  const upd: Record<string, unknown> = { last_seen_at: new Date().toISOString() };
  if (typeof s.sessionActive === "boolean") upd.session_active = s.sessionActive;
  if (typeof s.paused === "boolean") upd.paused = s.paused;
  if ("motion" in s) upd.motion_state = str(s.motion, 20);
  const bat = num(s.battery);
  if (bat !== null && bat >= 0 && bat <= 100) upd.battery = Math.round(bat);
  const ph = num(s.photos);
  if (ph !== null && ph >= 0) upd.photo_count = Math.round(ph);
  if ("appVersion" in s) upd.app_version = str(s.appVersion, 30);
  if ("lastError" in s) upd.last_error = str(s.lastError, 300);

  let newest: Record<string, unknown> | null = null;
  for (const r of trackRows) {
    if (!newest || String(r.t) > String(newest.t)) newest = r;
  }
  if (newest && (!dev.last_fix_at || String(newest.t) > new Date(dev.last_fix_at).toISOString())) {
    upd.last_fix_at = newest.t;
    upd.last_lat = newest.lat;
    upd.last_lon = newest.lon;
    upd.last_acc = newest.acc;
  }
  const { error: ue } = await sb.from("mp_devices").update(upd).eq("id", dev.id);
  if (ue) console.error("sync status", ue.message);

  const out: Record<string, unknown> = {
    ok: true,
    received: { track: trackRows.length, events: eventRows.length, records: recordRows.length },
    rejected,
    config_version: dev.config_version,
  };
  if (num(b.cfgv) !== dev.config_version) out.config = dev.config;
  return json(out);
}

// ------------------------------------------------------------------ المدير

async function isAdmin(req: Request): Promise<boolean> {
  const k = bearer(req);
  if (!k) return false;
  const { data } = await sb.from("mp_admin_keys").select("key_hash").eq("key_hash", await sha256(k)).maybeSingle();
  return !!data;
}

/** يتحقق من الإعدادات التي يحق للمدير تغييرها، ويعيد null إن كان فيها خطأ */
function cleanConfig(c: unknown): Record<string, unknown> | null {
  if (!c || typeof c !== "object" || Array.isArray(c)) return null;
  const src = c as Record<string, unknown>;
  const out: Record<string, unknown> = {};
  const ints: [string, number, number][] = [
    ["minMinutes", 1, 240],
    ["maxMinutes", 1, 480],
    ["startHour", 0, 23],
    ["endHour", 1, 24],
    ["stopAfterSeconds", 10, 600],
    ["syncIntervalSeconds", 30, 3600],
  ];
  for (const [k, lo, hi] of ints) {
    if (!(k in src)) continue;
    const v = src[k];
    if (typeof v !== "number" || !Number.isInteger(v) || v < lo || v > hi) return null;
    out[k] = v;
  }
  for (const k of ["photoOnStop", "paused", "sessionWanted", "workerMinimal"]) {
    if (!(k in src)) continue;
    if (typeof src[k] !== "boolean") return null;
    out[k] = src[k];
  }
  if ("privacyMode" in src) {
    if (src.privacyMode !== "FACES" && src.privacyMode !== "FULL") return null;
    out.privacyMode = src.privacyMode;
  }
  return out;
}

function isoParam(v: string | null, fallback: string): string | null {
  if (!v) return fallback;
  const d = new Date(v);
  return Number.isNaN(d.getTime()) ? null : d.toISOString();
}

async function admin(req: Request, url: URL, path: string): Promise<Response> {
  if (await limited(`adm:${clientIp(req)}`, 120)) return json({ error: "too_many_requests" }, 429);
  if (!(await isAdmin(req))) return json({ error: "unauthorized" }, 401);

  if (path === "/admin/devices" && req.method === "GET") {
    const { data, error } = await sb.from("mp_devices").select("*").order("worker_name").limit(1000);
    if (error) return json({ error: "server_error" }, 500);
    const list = (data ?? []).map((d: Record<string, unknown>) => {
      const bound = !!d.token_hash;
      const { token_hash: _t, activation_code, ...rest } = d;
      return { ...rest, bound, activation_code: bound ? null : activation_code };
    });
    return json({ devices: list });
  }

  if (path === "/admin/stats" && req.method === "GET") {
    const { data, error } = await sb.rpc("mp_stats");
    if (error) return json({ error: "server_error" }, 500);
    return json(data);
  }

  if (path === "/admin/heat" && req.method === "GET") {
    const days = Math.min(30, Math.max(1, Number(url.searchParams.get("days") ?? "7") || 7));
    const to = new Date(Date.now() + 86400000).toISOString();
    const from = new Date(Date.now() - days * 86400000).toISOString();
    const { data, error } = await sb.rpc("mp_heat", { p_from: from, p_to: to });
    if (error) return json({ error: "server_error" }, 500);
    return json({ cells: data ?? [], days });
  }

  if (path === "/admin/days" && req.method === "GET") {
    const device = url.searchParams.get("device") ?? "";
    if (!UUID_RE.test(device)) return json({ error: "bad_device" }, 400);
    const { data, error } = await sb.rpc("mp_days", { p_device: device });
    if (error) return json({ error: "server_error" }, 500);
    return json({ days: data ?? [] });
  }

  if ((path === "/admin/track" || path === "/admin/events" || path === "/admin/records") && req.method === "GET") {
    const device = url.searchParams.get("device") ?? "";
    if (!UUID_RE.test(device)) return json({ error: "bad_device" }, 400);
    const from = isoParam(url.searchParams.get("from"), new Date(Date.now() - 86400000).toISOString());
    const to = isoParam(url.searchParams.get("to"), new Date(Date.now() + 86400000).toISOString());
    if (!from || !to) return json({ error: "bad_time" }, 400);
    const table = path === "/admin/track" ? "mp_track" : path === "/admin/events" ? "mp_events" : "mp_records";
    const cols = path === "/admin/track"
      ? "t,lat,lon,acc,reason,flags"
      : path === "/admin/events"
      ? "event_id,type,t,lat,lon,acc,detail,prev,hash"
      : "record_id,t,lat,lon,acc,mode,sha,prev,hash,flags,meter";
    const { data, error } = await sb
      .from(table).select(cols)
      .eq("device_id", device).gte("t", from).lt("t", to)
      .order("t", { ascending: true }).limit(1000);
    if (error) return json({ error: "server_error" }, 500);
    return json({ rows: data ?? [], more: (data ?? []).length === 1000 });
  }

  if (req.method !== "POST") return json({ error: "not_found" }, 404);
  const b = await req.json().catch(() => null);
  if (!b || typeof b !== "object") return json({ error: "bad_json" }, 400);

  if (path === "/admin/create-device") {
    const name = str(b.worker_name, 80);
    if (!name) return json({ error: "name_required" }, 400);
    for (let i = 0; i < 5; i++) {
      const code = newCode();
      const { data, error } = await sb
        .from("mp_devices").insert({ worker_name: name, activation_code: code })
        .select("id,worker_name,activation_code").single();
      if (!error) return json({ ok: true, device: data });
      if (!/duplicate|unique/i.test(error.message)) {
        console.error("create-device", error.message);
        return json({ error: "server_error" }, 500);
      }
    }
    return json({ error: "server_error" }, 500);
  }

  const device = String(b.device ?? "");
  if (!UUID_RE.test(device)) return json({ error: "bad_device" }, 400);

  if (path === "/admin/reset-device") {
    // يفكّ ربط الهاتف ويولّد رمز تفعيل جديدًا (لتغيير الهاتف أو إعادة التثبيت)
    const { data, error } = await sb
      .from("mp_devices").update({ token_hash: null, bound_at: null, activation_code: newCode() })
      .eq("id", device).select("id,activation_code").maybeSingle();
    if (error || !data) return json({ error: "not_found" }, 404);
    return json({ ok: true, device: data });
  }

  if (path === "/admin/set-status") {
    if (b.status !== "active" && b.status !== "suspended") return json({ error: "bad_status" }, 400);
    const { error } = await sb.from("mp_devices").update({ status: b.status }).eq("id", device);
    return error ? json({ error: "server_error" }, 500) : json({ ok: true });
  }

  if (path === "/admin/rename-device") {
    const name = str(b.worker_name, 80);
    if (!name) return json({ error: "name_required" }, 400);
    const { error } = await sb.from("mp_devices").update({ worker_name: name }).eq("id", device);
    return error ? json({ error: "server_error" }, 500) : json({ ok: true });
  }

  if (path === "/admin/set-config") {
    const patch = cleanConfig(b.config);
    if (!patch) return json({ error: "bad_config" }, 400);
    const { data: cur } = await sb.from("mp_devices").select("config,config_version").eq("id", device).maybeSingle();
    if (!cur) return json({ error: "not_found" }, 404);
    const merged = { ...(cur.config as Record<string, unknown>), ...patch };
    const mn = merged.minMinutes as number | undefined;
    const mx = merged.maxMinutes as number | undefined;
    if (mn !== undefined && mx !== undefined && mn > mx) return json({ error: "min_gt_max" }, 400);
    const { error } = await sb
      .from("mp_devices").update({ config: merged, config_version: (cur.config_version as number) + 1 })
      .eq("id", device);
    return error ? json({ error: "server_error" }, 500) : json({ ok: true, config: merged });
  }

  return json({ error: "not_found" }, 404);
}

// ------------------------------------------------------------------ المدخل

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: CORS });
  try {
    const url = new URL(req.url);
    const path = url.pathname.replace(/^.*\/mp-api/, "").replace(/\/+$/, "") || "/";
    if (path === "/health") return json({ ok: true });
    if (path === "/activate" && req.method === "POST") return await activate(req);
    if (path === "/sync" && req.method === "POST") return await sync(req);
    if (path.startsWith("/admin/")) return await admin(req, url, path);
    return json({ error: "not_found" }, 404);
  } catch (e) {
    console.error("unhandled", e instanceof Error ? e.message : String(e));
    return json({ error: "server_error" }, 500);
  }
});
