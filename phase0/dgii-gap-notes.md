# DGII gap notes (checked 2026-10-30)

Limited, focused research (official dgii.gov.do docs via search excerpts; PDFs not fully read). Not legal advice.

## Official sources used
- Documentación sobre e-CF (index): https://dgii.gov.do/cicloContribuyente/facturacion/comprobantesFiscalesElectronicosE-CF/Paginas/documentacionSobreE-CF.aspx
- Descripción Técnica Servicios DGII: https://dgii.gov.do/cicloContribuyente/facturacion/comprobantesFiscalesElectronicosE-CF/Documentacin%20sobre%20eCF/Informe%20y%20Descripci%C3%B3n%20T%C3%A9cnica/Descripcion%20Tecnica%20Servicios%20DGII.pdf
- Descripción Técnica Emisores Electrónicos: https://dgii.gov.do/cicloContribuyente/facturacion/comprobantesFiscalesElectronicosE-CF/Documentacin%20sobre%20eCF/Informe%20y%20Descripci%C3%B3n%20T%C3%A9cnica/Descripcion%20Tecnica%20Emisores%20Electronicos.pdf
- Descripción técnica de facturación electrónica: https://dgii.gov.do/cicloContribuyente/facturacion/comprobantesFiscalesElectronicosE-CF/Documentacin%20sobre%20eCF/Informe%20y%20Descripci%C3%B3n%20T%C3%A9cnica/Descripcion-tecnica-de-facturacion-electronica.pdf
- Informe Técnico e-CF v1.0: https://dgii.gov.do/cicloContribuyente/facturacion/comprobantesFiscalesElectronicosE-CF/Documentacin%20sobre%20eCF/Informe%20y%20Descripci%C3%B3n%20T%C3%A9cnica/Informe%20T%C3%A9cnico%20e-CF%20v1.0.pdf
- Firmado de e-CF: https://dgii.gov.do/cicloContribuyente/facturacion/comprobantesFiscalesElectronicosE-CF/Documentacin%20sobre%20eCF/Instructivos%20sobre%20Facturaci%C3%B3n%20Electr%C3%B3nica/Firmado%20de%20e-CF.pdf
- Preguntas Técnicas e-CF: https://dgii.gov.do/cicloContribuyente/facturacion/comprobantesFiscalesElectronicosE-CF/Preguntas%20frecuentes/T%C3%A9cnicas/Preguntas%20T%C3%A9cnicas%20e-CF.pdf

## VERIFIED (official)
**XML format**
- Root tags: ECF (e-CF), ACECF (aprobación comercial), ARECF (acuse de recibo), ANECF (anulación de secuencias), RFCE (resumen factura consumo < RD$250,000).
- Published formats + XSDs: e-CF 31, 32, 33, 34, 41, 43, 44, 45, 46, 47 (v1.0; 31/32 XSD updated 16/10/2025, 33/34 on 01/04/2026), RFCE 32, ARECF, ANECF, ACECF, Semilla. "Formato e-CF V1.0" updated 30/10/2025. → Must download current XSDs at Phase 3 start; they change.
- File naming: RNCEmisor + e-NCF + .xml (e.g. 101672919E310000000001.xml in one doc; another shows 13-char e-NCF — the doc examples are inconsistent, use the XSD).
- Type 32 < RD$250,000 are **not** accepted by the recepción service; a resumen (RFCE) is sent to the FC service instead.

**Signing**
- XMLDSig enveloped, SHA-256 for SignatureMethod and DigestMethod (mandatory), Reference URI="" (whole document). DGII provides sample code incl. TypeScript and Java. Certificate must belong to the emisor (issued by an authorized certifying authority).

**Environments** (base host ecf.dgii.gov.do, also fc.dgii.gov.do for FC services)
- TesteCF (pre-certification): /testecf/… — data kept 60 days; pre-assigned ranges 1–10,000,000 per type (32: 1–50,000,000), expiring 31-12-2028 except 32 and 34 (no expiry).
- CerteCF (certification): /certecf/…
- eCF (production): /ecf/…
- Recepción URLs: https://ecf.dgii.gov.do/{testecf|certecf|ecf}/recepcion — takes signed XML + session token, returns TrackId used to query validation status.
- Each service exposes help at …/{env}/{servicio}/help/index.html (Swagger) — use these to get exact contracts.
- Authentication uses a "Semilla" (seed) XML (XSD published) that is signed and exchanged for a token.

**RI / QR**
- RI mandatory fields per Decreto 254-06 and Norma General 06-2018; QR ≥22×22 mm; security code = first 6 chars of SignatureValue hash, printed under QR with signature date-time.
- QR URLs: https://ecf.dgii.gov.do/ecf/ConsultaTimbre?RncEmisor&RncComprador&ENCF&FechaEmision&MontoTotal&FechaFirma&CodigoSeguridad; for FC < RD$250k: https://fc.dgii.gov.do/eCF/ConsultaTimbreFC?RncEmisor&ENCF&MontoTotal&CodigoSeguridad.
- RI of an e-CF not received or rejected by DGII cannot support crédito fiscal.

**Certification**
- Two official guides exist: "Proceso de Certificación para ser Emisor Electrónico" (19/08/2025) and "…con Proveedor de Servicios de FE Certificado" (29/05/2026). Not read in full.

## UNVERIFIED / OPEN
1. Exact service paths, request/response JSON and status codes for: semilla/autenticación, consulta de resultado (TrackId), consulta estado, recepción FC (RFCE), anulación (ANECF), directorio de receptores. → read Swagger per env.
2. Token lifetime and refresh behavior.
3. Exact status vocabulary (Aceptado / Aceptado Condicional / Rechazado / En proceso?).
4. Contingency rules: 72 h submission window and legend text come from a third-party provider doc (Medasoft) citing Decreto 587-24 Art. 40 — read decree/Norma directly.
5. Whether a direct emisor using its **own** software (Listo) must pass the full certification test set itself (likely yes per guide), how long it takes, and whether DGII certifies software separately from the taxpayer. Business decision: self-certify per customer vs. partner with a certified Proveedor de Servicios FE.
6. Approved certificate authorities (Avansi, Cámara de Comercio?), cost, and accepted formats (.p12).
7. Whether an Android device signing locally is acceptable (no rule found against it) and storage requirements.
8. Mandatory e-CF adoption calendar for small taxpayers under Ley 32-23 and whether B-series paper NCF remains allowed as fallback.
9. IndicadorFacturacion codes for 18% / 16% / exento and rounding rules (Formato e-CF document).
10. Thermal-roll RI layout acceptability (QR placement rules written for full page).
11. Credit-note (34) time limits and rules for ITBIS reversal; how to void unused/skipped e-NCF (ANECF) timing.
12. Rounding: per-line vs per-document ITBIS tolerance accepted by validator.
13. Whether the FC (RFCE) summary is per document or batched.

## Not researched
Azul/Verifone integration (out of scope: card payments recorded only).
