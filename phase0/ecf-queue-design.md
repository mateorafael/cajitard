# Listo POS — e-CF Queue Design (Phase 0)

> Not legal/tax advice. Items marked **UNVERIFIED** must be checked against current DGII documents before production (see `dgii-gap-notes.md`).

## 1. Flow overview
1. Checkout confirmed → one SQLite transaction writes `sales`, `sale_lines`, `payments`, `stock_movements`, `cash_ledger` (cash only), allocates an e-NCF (`encf_allocations`), and inserts `e_cf_queue` row in `BUILT` with the unsigned XML.
2. Signer (same process, immediately) signs XML (XMLDSig, RSA-SHA256, Reference URI="" — verified in DGII "Firmado de e-CF") → `SIGNED`; stores `signed_at`, `security_code` (first 6 chars of SignatureValue hash), `qr_url`.
3. RI is printed **right after signing**, before any network call. Sale is never blocked by connectivity.
4. Background worker (Android WorkManager, network-constrained + foreground trigger on connectivity change) submits due rows.

## 2. States
| State | Meaning | Next |
|---|---|---|
| BUILT | XML generated, not signed (e.g. cert missing) | SIGNED / DEAD |
| SIGNED | Signed, printable, awaiting send | SUBMITTING |
| SUBMITTING | Lease held by worker (with `updated_at` lease; stale >2 min → SIGNED) | SUBMITTED / FAILED_RETRYABLE / REJECTED |
| SUBMITTED | DGII returned TrackId (or RFCE accepted for processing) | ACCEPTED / ACCEPTED_CONDITIONAL / REJECTED (via status polling) |
| ACCEPTED / ACCEPTED_CONDITIONAL | Terminal OK (exact DGII status strings **UNVERIFIED**) | — |
| REJECTED | DGII validation rejected. Terminal for that e-NCF. Requires operator action: fix data and re-issue with a **new** e-NCF (verify rule); RI of rejected e-CF can't support crédito fiscal (Informe Técnico). | — |
| FAILED_RETRYABLE | Network/5xx/timeout/auth failure | SUBMITTING after backoff |
| DEAD | Unrecoverable local problem (cert expired, malformed). Visible alert. | manual |

Only `SIGNED` and `FAILED_RETRYABLE` with `next_attempt_at <= now` are picked up, ordered by `created_at`.

## 3. Retry / backoff
- Exponential with full jitter: delay = random(0, min(30 min, 15 s × 2^attempts)).
- Connectivity change or app foreground resets wait for rows with attempts < 3.
- HTTP 4xx validation errors → REJECTED (no retry). 401/403 → refresh token once, then retry. 429/5xx/timeouts → FAILED_RETRYABLE.
- Status polling for SUBMITTED: 10 s, 30 s, 2 min, then every 15 min up to 24 h.
- Alarm banner when any row is older than 24 h unsent; red alert at 60 h (before the 72 h contingency window **UNVERIFIED as official; seen in third-party docs citing Decreto 587-24 Art. 40**).

## 4. Idempotency
- `sales.idempotency_key` (UUIDv7) created when the payment screen opens; double-tap/crash-retry hits the UNIQUE constraint → return existing sale.
- One e-NCF per sale (`e_cf_queue.sale_id UNIQUE`, `encf UNIQUE`).
- **Resubmission safety:** the signed XML is immutable (trigger). Before re-sending after an ambiguous failure (timeout after upload), first query DGII status by RNC+e-NCF / TrackId (service exists per Descripción Técnica; exact contract **UNVERIFIED**). If already received, move to SUBMITTED; never re-sign with a new timestamp.
- DGII does not take our UUID; the e-NCF itself is the natural idempotency key on DGII's side.

## 5. Contingency behavior
- Offline or DGII down: sale proceeds, RI printed with QR + security code + signature date, plus legend (text per third-party source, **verify**): *"e-CF emitido en modalidad de Contingencia, el cual podrá ser consultado para su validez fiscal, a partir de las setenta y dos (72) horas."*
- `is_contingency = 1` set when the first submit attempt did not succeed within N seconds of sale (receipt printed in contingency mode). `submit_deadline_at = created_at + 72h`.
- If no signing certificate is available, the device cannot emit valid e-CF at all → block fiscal sales with a clear message (no fallback to paper NCF assumed; **verify** whether pre-printed contingency B-series is allowed for this taxpayer).

## 6. Sequence allocation rules
- e-NCF format: `E` + type (2 digits) + sequence (10 digits) = 13 chars (consistent with DGII examples like `E310000000001`).
- Allocation happens inside the sale transaction: pick ACTIVE range for (environment, type) with lowest `range_from`, not expired, `next_value <= range_to`; take `next_value`, increment. SQLite single-writer makes this race-free on one device.
- Gapless by construction. If a number is consumed but the sale transaction later can't be emitted (e.g. DEAD), mark `VOID_PENDING_ANECF` and submit an ANECF (Anulación) — format exists (ANECF v1.0); service details **UNVERIFIED**.
- Warn at 90% usage and 30 days before `expires_on`; EXHAUSTED/EXPIRED ranges auto-close.
- Separate ranges per environment; switching TESTECF→ECF never reuses test numbers.
- Ranges are obtained by the taxpayer from DGII (Oficina Virtual) and entered in-app; no automatic request in Phase 3.
- Pre-certification env: DGII grants 1–10,000,000 per type (32: 1–50,000,000) expiring 31-12-2028; 32 and 34 no expiry (verified, Descripción Técnica Servicios DGII).

## 7. Which e-CF type when
| Type | Name | Listo usage |
|---|---|---|
| 32 | Factura de Consumo Electrónica | Default: walk-in customer, no RNC. If total < RD$250,000 → send **RFCE summary** (not full e-CF) to the FC service; full XML still kept/signed locally. ≥ RD$250k → full e-CF to recepción. |
| 31 | Factura de Crédito Fiscal Electrónica | Buyer provides RNC/cédula and wants crédito fiscal. Requires buyer RNC. |
| 34 | Nota de Crédito Electrónica | Refunds/returns/post-sale discounts; references original e-NCF. (DGII time rules for ITBIS adjustment **UNVERIFIED**.) |
| 33 | Nota de Débito Electrónica | Additional charge after a sale (rare; Phase 3+ optional). |
| 44 | Regímenes Especiales | Sales to special-regime buyers (e.g. zonas francas) — optional, later. |
| 45 | Gubernamental | Sales to government entities — optional, later. |
| 41, 43, 46, 47 | Compras, Gastos Menores, Exportaciones, Pagos al Exterior | Not emitted by a retail POS; out of scope. |

Void before submission: there is no "delete" — issue type 34 against the e-CF (or ANECF only for numbers never used in a document; **verify**).

## 8. Representación Impresa (RI) contents (verified from Informe Técnico e-CF v1.0 / FAQ; layout rules for thermal paper **UNVERIFIED**)
- Emisor: razón social, nombre comercial, RNC, dirección, fecha de emisión.
- Document title (e.g. "Factura de Consumo Electrónica"), e-NCF, fecha de vencimiento de secuencia where applicable.
- Comprador: RNC + razón social (type 31 required).
- Lines: qty, description, unit price, ITBIS per line, amount; max 1,000 lines (10,000 for type 32 < RD$250k).
- Totals: subtotal gravado by rate (18%/16%), exento, descuentos, total ITBIS, total.
- QR (min 22×22 mm, 3 mm margin): URL
  - Standard: `https://ecf.dgii.gov.do/ecf/ConsultaTimbre?RncEmisor=&RncComprador=&ENCF=&FechaEmision=dd-MM-aaaa&MontoTotal=&FechaFirma=dd-MM-aaaa%20HH:mm:ss&CodigoSeguridad=`
  - Type 32 < RD$250k: `https://fc.dgii.gov.do/eCF/ConsultaTimbreFC?RncEmisor=&ENCF=&MontoTotal=&CodigoSeguridad=`
  - Use `testecf`/`certecf` path segments in non-prod (seen in third-party examples; **verify**).
- Under QR: "Código de Seguridad: XXXXXX" and "Fecha de Firma Digital: dd-MM-aaaa HH:mm:ss".
- Contingency legend when applicable.
- Payment breakdown (CASH/CARD/…) and change: our addition, not fiscal.
- Note: Informe Técnico says QR goes bottom-left with 2 cm from page edge — written for full-page RI; how this maps to 58/80 mm rolls is **UNVERIFIED** (on 58 mm, 22 mm QR + margins fits).

## 9. Cash-ledger movements that never produce e-CF
`OPENING_FLOAT`, `PAY_IN` (cambio added), `PAY_OUT` (petty cash out, e.g. buying ice), `SAFE_DROP`, `CLOSING_ADJUSTMENT`. These have no sale, no e-NCF, no queue row (enforced by CHECK: only SALE_CASH/REFUND_CASH carry `sale_id`). Expenses paid from the drawer are the business's purchases, not sales — any fiscal documentation (e.g. type 43 Gastos Menores) is out of scope.

## 10. Security
- .p12 certificate imported by the operator, private key stored in Android Keystore (non-exportable) or encrypted with Keystore-wrapped key; never bundled in APK or exported in backups.
- DGII auth token kept in memory only.
