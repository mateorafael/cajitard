// CajitaRD · buzón e-CF del negocio (Cloudflare Workers, plan GRATIS). Lo instala la app en la cuenta de Cloudflare DEL NEGOCIO.
// Nada pasa por los servidores de CajitaRD. Servicios según DGII "Descripción Técnica Emisores Electrónicos" (receptor):
//   GET  .../fe/autenticacion/api/semilla               -> SemillaModel (opcional en la DGII; sin estado: HMAC)
//   POST .../fe/autenticacion/api/validacioncertificado -> token (json o xml según Accept)
//   POST .../fe/recepcion/api/ecf                       -> ARECF firmado (XMLDSig RSA-SHA256, WebCrypto)
//   POST .../fe/aprobacioncomercial/api/ecf             -> 200 / 400
// La app baja lo recibido con /cajitard/v1/inbox (secreto por instalación) y luego lo borra con /cajitard/v1/ack.
// Bindings: INBOX (KV), RNC, NAME, AUTH_REQUIRED ("0"/"1") y secretos ECF_KEY (PKCS#8 base64), ECF_CERT (X.509 DER base64), PULL_SECRET.
export const VERSION = '1.0.0';
const ENVS = ['testecf', 'certecf', 'ecf'];
const MAX_BODY = 2 * 1024 * 1024;
const SEED_TTL = 5 * 60_000, TOKEN_TTL = 60 * 60_000;
const DSIG = 'http://www.w3.org/2000/09/xmldsig#';
const enc = new TextEncoder();

const txt = (s, status = 200, h = {}) => new Response(s, { status, headers: { 'content-type': 'text/plain; charset=utf-8', ...h } });
const xmlr = (s, status = 200) => new Response(s, { status, headers: { 'content-type': 'application/xml; charset=utf-8' } });
const json = (o, status = 200) => new Response(JSON.stringify(o), { status, headers: { 'content-type': 'application/json; charset=utf-8' } });
const b64 = (u8) => { let s = ''; for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode(...u8.subarray(i, i + 0x8000)); return btoa(s); };
const unb64 = (s) => Uint8Array.from(atob(String(s).replace(/\s/g, '')), (c) => c.charCodeAt(0));
const b64url = (u8) => b64(u8).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const unb64url = (s) => unb64(String(s).replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((String(s).length + 3) % 4));
async function sha256b64(s) { return b64(new Uint8Array(await crypto.subtle.digest('SHA-256', enc.encode(s)))); }
async function sha256hex(s) { return [...new Uint8Array(await crypto.subtle.digest('SHA-256', enc.encode(s)))].map((x) => x.toString(16).padStart(2, '0')).join(''); }
function eqConst(a, b) { if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) return false; let r = 0; for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i); return r === 0; }
const bearer = (req) => (/^bearer\s+(.+)$/i.exec(req.headers.get('authorization') || '') || [])[1]?.trim() || null;
const esc = (s) => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

// ---------------------------------------------------------------- XML helpers (DGII documents are flat and unprefixed)
export function tag(xml, name) {
  const m = new RegExp('<(?:[\\w-]+:)?' + name + '(?:\\s[^>]*)?>([\\s\\S]*?)</(?:[\\w-]+:)?' + name + '>').exec(xml);
  return m ? m[1].trim() : null;
}
export const stripDecl = (xml) => String(xml).replace(/^\uFEFF?\s*<\?xml[^>]*\?>\s*/i, '');
export function rootName(xml) {
  const s = stripDecl(xml).replace(/^(\s*<!--[\s\S]*?-->)*\s*/, '');
  const m = /^<([\w:-]+)/.exec(s);
  return m ? m[1].replace(/^[\w-]+:/, '') : null;
}

// ---------------------------------------------------------------- tiny DER reader: X.509 -> SubjectPublicKeyInfo + validity
function der(u8, p) {
  const t = u8[p]; let len = u8[p + 1], h = 2;
  if (len & 0x80) { const n = len & 0x7f; len = 0; for (let i = 0; i < n; i++) len = len * 256 + u8[p + 2 + i]; h = 2 + n; }
  return { t, s: p, h, len, e: p + h + len };
}
function kids(u8, node) { const out = []; let p = node.s + node.h; while (p < node.e) { const k = der(u8, p); out.push(k); p = k.e; } return out; }
function asnTime(u8, n) {
  const s = new TextDecoder().decode(u8.subarray(n.s + n.h, n.e));
  const m = n.t === 0x17 ? /^(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)?Z$/.exec(s) : /^(\d{4})(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)?/.exec(s);
  if (!m) return NaN;
  let y = Number(m[1]); if (n.t === 0x17) y += y < 50 ? 2000 : 1900;
  return Date.UTC(y, Number(m[2]) - 1, Number(m[3]), Number(m[4]), Number(m[5]), Number(m[6] || 0));
}
export function certInfo(certDer) {
  const cert = der(certDer, 0); const tbs = kids(certDer, cert)[0]; let f = kids(certDer, tbs);
  if (f[0].t === 0xa0) f = f.slice(1);                      // [0] version
  const validity = kids(certDer, f[3]);
  return { spki: certDer.slice(f[5].s, f[5].e), notBefore: asnTime(certDer, validity[0]), notAfter: asnTime(certDer, validity[1]) };
}

// ---------------------------------------------------------------- XMLDSig (same layout as CajitaRD's RsaXmlDsigSigner)
const RSA = { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' };
export async function verifyEnveloped(xml, now = Date.now()) {
  const body = stripDecl(xml);
  const sm = /<Signature\b[\s\S]*<\/Signature>/.exec(body);
  if (!sm) return { ok: false, reason: 'sin_firma' };
  const sig = sm[0];
  const unsigned = body.slice(0, sm.index) + body.slice(sm.index + sig.length);
  const digest = tag(sig, 'DigestValue'), sigVal = tag(sig, 'SignatureValue'), certB64 = tag(sig, 'X509Certificate');
  let si = (/<SignedInfo\b[\s\S]*?<\/SignedInfo>/.exec(sig) || [])[0];
  if (!digest || !sigVal || !certB64 || !si) return { ok: false, reason: 'firma_incompleta' };
  if (!/^<SignedInfo\s+xmlns=/.test(si)) si = si.replace(/^<SignedInfo/, `<SignedInfo xmlns="${DSIG}"`);
  if (await sha256b64(unsigned) !== digest.replace(/\s/g, '')) return { ok: false, reason: 'digest' };
  let info;
  try { info = certInfo(unb64(certB64)); } catch { return { ok: false, reason: 'certificado' }; }
  let ok = false;
  try { const k = await crypto.subtle.importKey('spki', info.spki, RSA, false, ['verify']); ok = await crypto.subtle.verify(RSA.name, k, unb64(sigVal), enc.encode(si)); } catch { ok = false; }
  if (!ok) return { ok: false, reason: 'firma' };
  if (now < info.notBefore || now > info.notAfter) return { ok: false, reason: 'certificado_vencido' };
  return { ok: true };
}
let keyCache = null;
async function signingKey(env) {
  if (!keyCache || keyCache.src !== env.ECF_KEY) keyCache = { src: env.ECF_KEY, key: await crypto.subtle.importKey('pkcs8', unb64(env.ECF_KEY), RSA, false, ['sign']) };
  return keyCache.key;
}
export async function signXml(env, canonicalXml, rootTag) {
  const digest = await sha256b64(canonicalXml);
  const siBody = '<CanonicalizationMethod Algorithm="http://www.w3.org/TR/2001/REC-xml-c14n-20010315"></CanonicalizationMethod>' +
    '<SignatureMethod Algorithm="http://www.w3.org/2001/04/xmldsig-more#rsa-sha256"></SignatureMethod>' +
    '<Reference URI=""><Transforms><Transform Algorithm="http://www.w3.org/2000/09/xmldsig#enveloped-signature"></Transform></Transforms>' +
    `<DigestMethod Algorithm="http://www.w3.org/2001/04/xmlenc#sha256"></DigestMethod><DigestValue>${digest}</DigestValue></Reference>`;
  const sv = b64(new Uint8Array(await crypto.subtle.sign(RSA.name, await signingKey(env), enc.encode(`<SignedInfo xmlns="${DSIG}">${siBody}</SignedInfo>`))));
  const block = `<Signature xmlns="${DSIG}"><SignedInfo>${siBody}</SignedInfo><SignatureValue>${sv}</SignatureValue>` +
    `<KeyInfo><X509Data><X509Certificate>${String(env.ECF_CERT).replace(/\s/g, '')}</X509Certificate></X509Data></KeyInfo></Signature>`;
  const end = `</${rootTag}>`;
  return canonicalXml.slice(0, -end.length) + block + end;
}

// ---------------------------------------------------------------- stateless seed + token (HMAC, no KV writes)
async function hmacKey(env) { return crypto.subtle.importKey('raw', enc.encode('cajitard-auth:' + env.PULL_SECRET), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign', 'verify']); }
async function mac(env, bytes) { return new Uint8Array(await crypto.subtle.sign('HMAC', await hmacKey(env), bytes)); }
function tsBytes(ms) { const b = new Uint8Array(8); new DataView(b.buffer).setBigUint64(0, BigInt(ms)); return b; }
async function newSeed(env, now) { const body = new Uint8Array(24); body.set(crypto.getRandomValues(new Uint8Array(16))); body.set(tsBytes(now), 16); const m = await mac(env, body); const all = new Uint8Array(56); all.set(body); all.set(m, 24); return b64(all); }
async function seedOk(env, valor, now) {
  let all; try { all = unb64(valor); } catch { return false; } if (all.length !== 56) return false;
  const body = all.subarray(0, 24), m = await mac(env, body);
  if (!eqConst(b64(m), b64(all.subarray(24)))) return false;
  const ts = Number(new DataView(body.buffer, body.byteOffset).getBigUint64(16)); return now - ts >= -60_000 && now - ts <= SEED_TTL;
}
async function newToken(env, exp) { const p = enc.encode(JSON.stringify({ exp, n: b64url(crypto.getRandomValues(new Uint8Array(9))) })); return b64url(p) + '.' + b64url(await mac(env, p)); }
async function tokenOk(env, t, now) {
  const [p, s] = String(t || '').split('.'); if (!p || !s) return false;
  let pb; try { pb = unb64url(p); } catch { return false; }
  if (!eqConst(b64url(await mac(env, pb)), s)) return false;
  try { return JSON.parse(new TextDecoder().decode(pb)).exp > now; } catch { return false; }
}

// ---------------------------------------------------------------- request helpers
async function extractXml(req) {
  const ct = req.headers.get('content-type') || '';
  if (/multipart\/form-data/i.test(ct)) {
    try { const f = await req.formData(); let v = f.get('xml'); if (v == null) for (const [, x] of f) { v = x; break; } return v == null ? null : (typeof v === 'string' ? v : await v.text()); } catch { return null; }
  }
  const t = await req.text();
  return t.trim().startsWith('<') ? t : null;
}
function drTime(ms) {          // FechaHoraAcuseRecibo dd-MM-yyyy HH:mm:ss, hora de RD (UTC-4, sin horario de verano)
  const d = new Date(ms - 4 * 3600_000); const p = (n) => String(n).padStart(2, '0');
  return `${p(d.getUTCDate())}-${p(d.getUTCMonth() + 1)}-${d.getUTCFullYear()} ${p(d.getUTCHours())}:${p(d.getUTCMinutes())}:${p(d.getUTCSeconds())}`;
}
const isoZ = (ms) => new Date(ms).toISOString().replace(/\.\d{3}Z$/, 'Z');
const newId = (now) => now.toString(36).padStart(9, '0') + '-' + b64url(crypto.getRandomValues(new Uint8Array(9)));

async function putSafe(env, k, v) { try { await env.INBOX.put(k, v); return true; } catch { return false; } }   // free-plan daily write cap -> keep answering the DGII

// ---------------------------------------------------------------- recepción e-CF -> ARECF
export async function receiveEcf(env, xml, envName, now, selfTest) {
  const want = ['Version', 'TipoeCF', 'eNCF', 'RNCEmisor', 'RazonSocialEmisor', 'FechaEmision', 'MontoTotal'];
  const f = {}; for (const k of [...want, 'RNCComprador', 'TotalITBIS']) f[k] = tag(xml, k);
  const sha = await sha256hex(xml);
  const seenKey = `seen:${f.RNCEmisor}:${f.eNCF}`;
  const seen = selfTest ? null : await env.INBOX.get(seenKey, 'json').catch(() => null);
  if (seen && seen.sha === sha && seen.arecf) return { arecf: seen.arecf, estado: seen.estado, motivo: seen.motivo ?? null, stored: false };   // mismo documento: misma respuesta
  const v = await verifyEnveloped(xml, now);
  let motivo = null;
  if (rootName(xml) !== 'ECF' || want.some((k) => !f[k])) motivo = 1;
  else if (!v.ok) motivo = 2;
  else if (seen && seen.estado === 0) motivo = 3;
  else if (f.RNCComprador !== String(env.RNC)) motivo = 4;
  const estado = motivo == null ? 0 : 1;
  const canonical = '<ARECF><DetalleAcusedeRecibo><Version>1.0</Version>' +
    `<RNCEmisor>${esc(f.RNCEmisor)}</RNCEmisor><RNCComprador>${esc(f.RNCComprador || env.RNC)}</RNCComprador><eNCF>${esc(f.eNCF)}</eNCF>` +
    `<Estado>${estado}</Estado>` + (motivo != null ? `<CodigoMotivoNoRecibido>${motivo}</CodigoMotivoNoRecibido>` : '') +
    `<FechaHoraAcuseRecibo>${drTime(now)}</FechaHoraAcuseRecibo></DetalleAcusedeRecibo></ARECF>`;
  const arecf = await signXml(env, canonical, 'ARECF');
  let stored = false;
  if (!selfTest && estado === 0) {          // solo lo aceptado se guarda (lo rechazado no gasta el límite gratis de escrituras)
    const id = newId(now);
    stored = await putSafe(env, 'in:' + id, JSON.stringify({ id, kind: 'ecf', env: envName, xml, arecf, estado, motivo, sha, receivedAt: new Date(now).toISOString() }));
    if (stored) await putSafe(env, seenKey, JSON.stringify({ sha, arecf, estado, motivo }));
  }
  return { arecf, estado, motivo, stored };
}

export async function receiveAcecf(env, xml, envName, now, selfTest) {
  if (rootName(xml) !== 'ACECF') return { ok: false, why: 'formato' };
  const encf = tag(xml, 'eNCF'), rncEmisor = tag(xml, 'RNCEmisor'), estado = tag(xml, 'Estado');
  if (!encf || !estado || !tag(xml, 'RNCComprador')) return { ok: false, why: 'formato' };
  if (rncEmisor !== String(env.RNC)) return { ok: false, why: 'rnc' };
  const v = await verifyEnveloped(xml, now);
  if (!selfTest) { const id = newId(now); await putSafe(env, 'in:' + id, JSON.stringify({ id, kind: 'acecf', env: envName, xml, estado, sigOk: v.ok, sha: await sha256hex(xml), receivedAt: new Date(now).toISOString() })); }
  return { ok: true, sigOk: v.ok };
}

// ---------------------------------------------------------------- router
export default {
  async fetch(req, env) {
    const now = Date.now();
    const url = new URL(req.url);
    let path; try { path = decodeURIComponent(url.pathname); } catch { path = url.pathname; }
    path = path.toLowerCase().replace(/recepción/g, 'recepcion').replace(/\/+$/, '') || '/';
    if (Number(req.headers.get('content-length') || 0) > MAX_BODY) return txt('Demasiado grande', 413);
    const seg = path.split('/').filter(Boolean);
    const envName = ENVS.includes(seg[0]) ? seg[0] : 'ecf';
    const owner = !!env.PULL_SECRET && eqConst(bearer(req) || '', String(env.PULL_SECRET));

    if (path === '/' || path === '/healthz') return json({ ok: true, service: 'cajitard-ecf', v: VERSION, rnc: String(env.RNC || '') });

    if (path.endsWith('/fe/autenticacion/api/semilla')) {
      if (req.method !== 'GET') return txt('', 405);
      return xmlr(`<?xml version="1.0" encoding="utf-8"?><SemillaModel xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:xsd="http://www.w3.org/2001/XMLSchema"><valor>${await newSeed(env, now)}</valor><fecha>${new Date(now).toISOString()}</fecha></SemillaModel>`);
    }
    const dgii = path.endsWith('/fe/autenticacion/api/validacioncertificado') || path.endsWith('/fe/recepcion/api/ecf') || path.endsWith('/fe/aprobacioncomercial/api/ecf');
    if (dgii) {
      if (req.method !== 'POST') return txt('', 405);
      const xml = await extractXml(req);
      if (!xml || xml.length > MAX_BODY) return txt('Falta el campo xml', 400);
      if (path.endsWith('/validacioncertificado')) {
        const valor = tag(xml, 'valor'); const v = await verifyEnveloped(xml, now);
        if (!valor || !v.ok || !(await seedOk(env, valor, now))) return txt('Semilla inválida', 400);
        const token = await newToken(env, now + TOKEN_TTL);
        if (/json/i.test(req.headers.get('accept') || '')) return json({ token, expira: isoZ(now + TOKEN_TTL), expedido: isoZ(now) });
        return xmlr(`<?xml version="1.0" encoding="utf-8"?><RespuestaAutenticacion><token>${token}</token><expira>${isoZ(now + TOKEN_TTL)}</expira><expedido>${isoZ(now)}</expedido></RespuestaAutenticacion>`);
      }
      const selfTest = owner && req.headers.get('x-cajitard-selftest') === '1';
      if (String(env.AUTH_REQUIRED) === '1' && !selfTest && !(await tokenOk(env, bearer(req), now))) return txt('Token inválido o vencido', 401, { 'www-authenticate': 'Bearer' });
      if (path.endsWith('/fe/recepcion/api/ecf')) {
        if (rootName(xml) !== 'ECF') return txt('No es un e-CF', 400);
        const r = await receiveEcf(env, xml, envName, now, selfTest);
        return xmlr('<?xml version="1.0" encoding="utf-8"?>' + r.arecf);
      }
      const r = await receiveAcecf(env, xml, envName, now, selfTest);
      return r.ok ? txt('', 200) : txt(r.why === 'rnc' ? 'RNCEmisor no corresponde' : 'No es una aprobación comercial válida', 400);
    }

    if (path.startsWith('/cajitard/v1/')) {          // solo la app del negocio (secreto por instalación)
      if (!owner) return json({ error: 'no_autorizado' }, 401);
      if (path === '/cajitard/v1/inbox' && req.method === 'GET') {
        const l = await env.INBOX.list({ prefix: 'in:', limit: 50 });
        const items = (await Promise.all(l.keys.map((k) => env.INBOX.get(k.name, 'json')))).filter(Boolean);
        return json({ items, more: !l.list_complete });
      }
      if (path === '/cajitard/v1/ack' && req.method === 'POST') {
        let b; try { b = await req.json(); } catch { return json({ error: 'json' }, 400); }
        const ids = (Array.isArray(b.ids) ? b.ids : []).map(String).filter((x) => /^[\w-]{1,64}$/.test(x)).slice(0, 100);
        await Promise.all(ids.map((id) => env.INBOX.delete('in:' + id)));
        return json({ ok: true, deleted: ids.length });
      }
      if (path === '/cajitard/v1/status' && req.method === 'GET') {
        let notAfter = null; try { notAfter = new Date(certInfo(unb64(env.ECF_CERT)).notAfter).toISOString(); } catch {}
        return json({ ok: true, v: VERSION, rnc: String(env.RNC || ''), name: String(env.NAME || ''), certNotAfter: notAfter, hasKey: !!env.ECF_KEY });
      }
      return json({ error: 'ruta' }, 404);
    }
    return txt('No encontrado', 404);
  },
};
