# Listo POS — Phase 0 deliverables
| File | What |
|---|---|
| schema.sql | SQLite schema (21 tables + view + append-only triggers + seed). Loaded and smoke-tested with SQLite 3.46.1 (append-only trigger fires). |
| ecf-queue-design.md | Queue states, backoff, idempotency, contingency, e-NCF allocation, e-CF type mapping, RI contents, non-fiscal cash movements. |
| printer-research.md | Bluetooth ESC/POS library comparison and 58/80 mm notes. |
| dgii-gap-notes.md | Verified DGII facts with links + explicit UNVERIFIED list. |

## Key decisions
- Money = INTEGER centavos; qty = INTEGER thousandths (exact DECIMAL(12,3)); tax rates = basis points.
- ITBIS rates resolved from effective-dated `fiscal_parameters`, snapshotted on each sale line.
- Sales/lines/payments/stock/cash ledger append-only (DB triggers); refunds = new REFUND sale + e-CF 34.
- e-NCF allocated inside the sale transaction from locally entered DGII ranges; gapless; burned numbers → ANECF.
- Sign + print RI immediately; submit asynchronously (WorkManager) with jittered backoff; signed XML immutable; check status before any resend.
- Default doc type 32; RFCE summary for < RD$250k; 31 when buyer RNC given.
- Cert private key only in Android Keystore; never in APK/backups.
- Printing: our own ESC/POS byte builder in TS behind a swappable transport; spike `@haroldtran/react-native-thermal-printer`.

## Phase 1 next steps
1. Scaffold React Native (New Architecture) + TypeScript, i18n (es-DO default, en), Zod.
2. SQLite: choose `op-sqlite` or `expo-sqlite` (check maintenance), add migration runner, ship schema.sql as migration 001.
3. Money/qty utilities + unit tests (rounding, ITBIS calc, discounts pre-ITBIS).
4. Bubble design system (≥64–80 px targets, high contrast, a11y labels, BACK button).
5. Catalog CRUD + cart (bulk decimal qty keypad, Cargo Libre, options).
6. Parallel (non-code): get DGII Swagger contracts from TesteCF, decide self-certification vs certified provider, acquire a test certificate, buy 1×58 mm + 1×80 mm BT printer for Phase 2.
