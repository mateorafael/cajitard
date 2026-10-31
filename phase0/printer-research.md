# Bluetooth ESC/POS printing — research (checked 2026-10-30)

## Candidates
| Library | Last publish | Transports | QR | Image/logo | Cut | Notes |
|---|---|---|---|---|---|---|
| [`@haroldtran/react-native-thermal-printer`](https://www.npmjs.com/package/@haroldtran/react-native-thermal-printer) ([GitHub](https://github.com/phattran1201/react-native-thermal-printer)) | v1.2.0, 2026-03-04 | BLE*, TCP, USB | ✅ | ✅ base64 | ✅ | Maintained fork of `react-native-thermal-receipt-printer-image-qr` (that one last published 2024-09, effectively stale). "BLEPrinter" on Android is classic BT in the upstream lineage (verify on device). `printRaw` Android only. |
| [`react-native-thermal-printer-driver`](https://github.com/bloodf/expo-thermal-printer-driver) | created 2026-03 | BT Classic (Android), BLE, TCP | ✅ | ✅ dithering | ✅ | TurboModule/New Arch, raw ESCPOSBuilder, cash drawer. Very new, single maintainer, 0 stars, tested on one 58mm printer. |
| [`@vardrz/react-native-bluetooth-escpos-printer`](https://www.npmjs.com/package/@vardrz/react-native-bluetooth-escpos-printer) | v0.1.2, 2026-01-23 | BT Classic, Android only | ✅ | ✅ | ✅ | TS fork of januslo's classic lib (original unmaintained, 191 open issues). Low adoption. |
| [`react-native-receipt-printer`](https://github.com/mbugua70/react-native-receipt-printer) | 2026-03 | Bluetooth | ✅ | ❌ (no image listed) | ✅ | Requires RN ≥0.83 New Arch; queue+retry built in; no logo. |

## Recommendation
- **Primary:** design our own thin `PrinterPort` interface and generate ESC/POS bytes in TypeScript (receipt layout, codepage, QR via `GS ( k`, raster logo via `GS v 0`, cut `GS V`). Use a library only as a **byte transport** over Bluetooth Classic SPP (most cheap 58/80 mm DR printers are BT Classic, not BLE).
- Transport pick for Phase 2 spike: `@haroldtran/react-native-thermal-printer` (most active, raw + image + QR) with `react-native-thermal-printer-driver` as fallback. Decide after testing on 2 real printers (one 58, one 80 mm). None of these is mature; all are small-maintainer forks — keep the dependency swappable.
- Fallback if QR command unsupported by a printer: render QR to bitmap (e.g. `qrcode` JS lib) and print as raster image.

## 58 vs 80 mm
| | 58 mm | 80 mm |
|---|---|---|
| Printable dots @203dpi | ~384 | ~576 (some 512) |
| Chars/line Font A | 32 | 48 (42 on some) |
| Cutter | often none (tear bar) | usually auto-cut |
| QR 22×22 mm | ~176 dots — fits | fits |
- Store width, chars/line, dots, codepage, cutter in `printer_config`; layout engine must wrap descriptions and right-align amounts per width.
- Spanish accents/ñ/RD$: select codepage (CP850/CP858/WPC1252) via `ESC t n`; codepage numbers vary by vendor → test page in settings.
- Android 12+: need `BLUETOOTH_CONNECT`/`BLUETOOTH_SCAN` runtime permissions; pair in system settings, list bonded devices in-app.
- Logo: pre-dither to 1-bit, width ≤ 384 / 576 dots, cache bytes in `printer_config.logo_png_base64`.
