// node --test test.mjs   (Node 20+: WebCrypto, FormData, Request/Response built in)
import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import worker, { signXml, verifyEnveloped, certInfo, tag } from '../app/app/src/main/assets/cf/cajitard-ecf.js';

function mkCert(cn) {
  const d = mkdtempSync(join(tmpdir(), 'cf-'));
  execFileSync('openssl', ['req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-keyout', join(d, 'k.pem'), '-out', join(d, 'c.pem'), '-days', '2', '-subj', '/CN=' + cn], { stdio: 'ignore' });
  const keyDer = execFileSync('openssl', ['pkcs8', '-topk8', '-nocrypt', '-in', join(d, 'k.pem'), '-outform', 'DER']);
  const certDer = execFileSync('openssl', ['x509', '-in', join(d, 'c.pem'), '-outform', 'DER']);
  return { ECF_KEY: keyDer.toString('base64'), ECF_CERT: certDer.toString('base64') };
}
class KV { constructor() { this.m = new Map(); this.writes = 0; }
  async get(k, t) { const v = this.m.get(k); return v == null ? null : t === 'json' ? JSON.parse(v) : v; }
  async put(k, v) { this.writes++; this.m.set(k, v); } async delete(k) { this.m.delete(k); }
  async list({ prefix, limit }) { const keys = [...this.m.keys()].filter((k) => k.startsWith(prefix)).sort().slice(0, limit).map((name) => ({ name })); return { keys, list_complete: true }; } }

const RNC = '131234567';
const buyer = mkCert('Negocio Prueba'), supplier = mkCert('Proveedor Prueba');
const mkEnv = () => ({ ...buyer, RNC, NAME: 'Colmado Prueba', PULL_SECRET: 'pull-secret-test-0123456789', AUTH_REQUIRED: '0', INBOX: new KV() });
const ecf = (encf = 'E310000000001', comprador = RNC, total = '118.00') =>
  `<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>${encf}</eNCF></IdDoc><Emisor><RNCEmisor>101000001</RNCEmisor>` +
  `<RazonSocialEmisor>Proveedor SRL</RazonSocialEmisor><FechaEmision>01-10-2026</FechaEmision></Emisor><Comprador><RNCComprador>${comprador}</RNCComprador></Comprador>` +
  `<Totales><MontoTotal>${total}</MontoTotal><TotalITBIS>18.00</TotalITBIS></Totales></Encabezado></ECF>`;
const signedBySupplier = (x, root = 'ECF') => signXml(supplier, x, root);
const post = (env, path, xml, h = {}) => { const fd = new FormData(); fd.set('xml', new Blob([xml], { type: 'text/xml' }), 'doc.xml');
  return worker.fetch(new Request('https://cajitard-ecf.x.workers.dev' + path, { method: 'POST', body: fd, headers: h }), env); };
const get = (env, path, h = {}) => worker.fetch(new Request('https://cajitard-ecf.x.workers.dev' + path, { headers: h }), env);
const owner = (env) => ({ authorization: 'Bearer ' + env.PULL_SECRET });

test('cert parser reads validity', () => { const i = certInfo(Buffer.from(buyer.ECF_CERT, 'base64')); assert.ok(i.notAfter > Date.now() && i.notBefore <= Date.now() + 1000); });

test('signed doc verifies; tampered fails', async () => {
  const s = await signedBySupplier(ecf()); assert.equal((await verifyEnveloped(s)).ok, true);
  assert.equal((await verifyEnveloped(s.replace('118.00', '1.00'))).reason, 'digest');
  assert.equal((await verifyEnveloped(ecf())).reason, 'sin_firma');
});

test('recepcion: accepted -> signed ARECF estado 0, stored, pulled, deleted', async () => {
  const env = mkEnv();
  const r = await post(env, '/certecf/fe/recepcion/api/ecf', await signedBySupplier(ecf()));
  assert.equal(r.status, 200); const a = await r.text();
  assert.match(a, /^<\?xml/); assert.equal(tag(a, 'Estado'), '0'); assert.equal(tag(a, 'RNCComprador'), RNC); assert.equal(tag(a, 'eNCF'), 'E310000000001');
  assert.match(tag(a, 'FechaHoraAcuseRecibo'), /^\d\d-\d\d-\d{4} \d\d:\d\d:\d\d$/);
  const v = await verifyEnveloped(a); assert.equal(v.ok, true);
  assert.ok(a.includes(buyer.ECF_CERT));
  // same document again: same answer, no new item
  const again = await (await post(env, '/certecf/fe/recepcion/api/ecf', await signedBySupplier(ecf()))).text();
  assert.equal(tag(again, 'Estado'), '0');
  assert.equal((await get(env, '/cajitard/v1/inbox')).status, 401);
  const inbox = await (await get(env, '/cajitard/v1/inbox', owner(env))).json();
  assert.equal(inbox.items.length, 1); assert.equal(inbox.items[0].env, 'certecf'); assert.equal(inbox.items[0].kind, 'ecf');
  const ack = await worker.fetch(new Request('https://x/cajitard/v1/ack', { method: 'POST', headers: { ...owner(env), 'content-type': 'application/json' }, body: JSON.stringify({ ids: [inbox.items[0].id] }) }), env);
  assert.equal((await ack.json()).deleted, 1);
  assert.equal((await (await get(env, '/cajitard/v1/inbox', owner(env))).json()).items.length, 0);
});

test('recepcion: rejections 2 (firma), 3 (duplicado), 4 (otro RNC); not stored', async () => {
  const env = mkEnv();
  const bad = (await signedBySupplier(ecf('E310000000002'))).replace('118.00', '9.00');
  assert.equal(tag(await (await post(env, '/fe/recepcion/api/ecf', bad)).text(), 'CodigoMotivoNoRecibido'), '2');
  const other = await signedBySupplier(ecf('E310000000003', '999999999'));
  assert.equal(tag(await (await post(env, '/fe/recepcion/api/ecf', other)).text(), 'CodigoMotivoNoRecibido'), '4');
  await post(env, '/fe/recepcion/api/ecf', await signedBySupplier(ecf('E310000000004')));
  const dup = await (await post(env, '/fe/recepcion/api/ecf', await signedBySupplier(ecf('E310000000004', RNC, '200.00')))).text();
  assert.equal(tag(dup, 'CodigoMotivoNoRecibido'), '3'); assert.equal(tag(dup, 'Estado'), '1'); assert.equal((await verifyEnveloped(dup)).ok, true);
  assert.equal((await (await get(env, '/cajitard/v1/inbox', owner(env))).json()).items.length, 1);
  assert.equal((await post(env, '/fe/recepcion/api/ecf', '<ACECF/>')).status, 400);
});

test('case-insensitive paths, raw body, ecf default env', async () => {
  const env = mkEnv();
  const r = await worker.fetch(new Request('https://x/FE/Recepci%C3%B3n/API/ECF', { method: 'POST', headers: { 'content-type': 'text/xml' }, body: await signedBySupplier(ecf('E310000000009')) }), env);
  assert.equal(r.status, 200); assert.equal(tag(await r.text(), 'Estado'), '0');
  assert.equal((await (await get(env, '/cajitard/v1/inbox', owner(env))).json()).items[0].env, 'ecf');
});

test('selftest is not stored', async () => {
  const env = mkEnv();
  const r = await post(env, '/fe/recepcion/api/ecf', await signedBySupplier(ecf()), { ...owner(env), 'x-cajitard-selftest': '1' });
  assert.equal(tag(await r.text(), 'Estado'), '0'); assert.equal(env.INBOX.writes, 0);
});

test('aprobacion comercial 200 / 400', async () => {
  const env = mkEnv();
  const acecf = (rnc) => `<ACECF><DetalleAprobacionComercial><Version>1.0</Version><RNCEmisor>${rnc}</RNCEmisor><eNCF>E310000000001</eNCF><FechaEmision>01-10-2026</FechaEmision><MontoTotal>118.00</MontoTotal><RNCComprador>101000001</RNCComprador><Estado>1</Estado><FechaHoraAprobacionComercial>01-10-2026 10:00:00</FechaHoraAprobacionComercial></DetalleAprobacionComercial></ACECF>`;
  assert.equal((await post(env, '/ecf/fe/aprobacioncomercial/api/ecf', await signXml(supplier, acecf(RNC), 'ACECF'))).status, 200);
  assert.equal((await post(env, '/ecf/fe/aprobacioncomercial/api/ecf', await signXml(supplier, acecf('101000009'), 'ACECF'))).status, 400);
  assert.equal((await post(env, '/ecf/fe/aprobacioncomercial/api/ecf', '<ECF/>')).status, 400);
  const items = (await (await get(env, '/cajitard/v1/inbox', owner(env))).json()).items;
  assert.equal(items.length, 1); assert.equal(items[0].kind, 'acecf'); assert.equal(items[0].sigOk, true);
});

test('autenticacion: semilla -> firmada -> token; AUTH_REQUIRED enforces it', async () => {
  const env = { ...mkEnv(), AUTH_REQUIRED: '1' };
  const s = await (await get(env, '/certecf/fe/autenticacion/api/semilla')).text();
  assert.match(s, /<SemillaModel/);
  const valor = tag(s, 'valor'), fecha = tag(s, 'fecha');
  const signed = await signXml(supplier, `<SemillaModel><valor>${valor}</valor><fecha>${fecha}</fecha></SemillaModel>`, 'SemillaModel');
  const tr = await post(env, '/certecf/fe/autenticacion/api/validacioncertificado', signed, { accept: 'application/json' });
  assert.equal(tr.status, 200); const tok = (await tr.json()).token; assert.ok(tok);
  const bad = await post(env, '/certecf/fe/autenticacion/api/validacioncertificado', signed.replace(valor, valor.slice(0, -4) + 'AAA='));
  assert.equal(bad.status, 400);
  assert.equal((await post(env, '/certecf/fe/recepcion/api/ecf', await signedBySupplier(ecf()))).status, 401);
  assert.equal((await post(env, '/certecf/fe/recepcion/api/ecf', await signedBySupplier(ecf()), { authorization: 'Bearer ' + tok })).status, 200);
});

test('health + status', async () => {
  const env = mkEnv();
  assert.equal((await (await get(env, '/healthz')).json()).service, 'cajitard-ecf');
  const st = await (await get(env, '/cajitard/v1/status', owner(env))).json(); assert.equal(st.rnc, RNC); assert.ok(st.certNotAfter); assert.equal(st.hasKey, true);
});
