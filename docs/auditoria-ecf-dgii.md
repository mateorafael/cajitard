# Auditoría e-CF (DGII) — Listo POS v0.6.0 (versionCode 8)

Fecha: 30-10-2026. Alcance: lo que la app genera, firma y envía (E31, E32, E33, E34, RFCE, ARECF, Semilla firmada).

**Leyenda de estado**
- **VT** = verificado por test automático (corre en cada build).
- **VD** = verificado contra el documento oficial (lectura humana; sin test que lo pruebe en vivo).
- **NV** = no verificable sin la DGII real (certificado real, delegación, ambiente TesteCF/CerteCF).

**Fuentes oficiales** (todas en la página de documentación e-CF de la DGII):
- [S0] Página índice: https://dgii.gov.do/cicloContribuyente/facturacion/comprobantesFiscalesElectronicosE-CF/Paginas/documentacionSobreE-CF.aspx
- [XSD] Carpeta "Documentación Técnica (XSD)": e-CF 31/32/33/34 v.1.0, RFCE 32 v.1.0, ARECF v1.0, ACECF v.1.0, ANECF v.1.0, Semilla v.1.0 (copias exactas en `app/src/test/resources/xsd/`).
- [FMT] "Formato Comprobante Fiscal Electrónico (e-CF) v1.0" (carpeta "Formatos XML").
- [SRV] "Descripción Técnica Servicios DGII" (carpeta "Informe y Descripción Técnica").
- [FIR] "Firmado de e-CF" (carpeta "Informe y Descripción Técnica").
- [DEC] Decreto 587-24, Reglamento de Facturación Electrónica, Art. 40 (contingencia, 72 horas).

## Herramientas y método
- Validación XSD real con `javax.xml.validation` (Xerces del JDK) en `XsdValidationTest.kt`, sobre documentos **firmados** (el XSD termina cada raíz con un `xs:any` obligatorio = la firma, así que un documento sin firmar es inválido por diseño; hay test que lo confirma).
- Segunda validación independiente con **libxml2** (lxml) y verificación de firma con **xmlsec** (python-xmlsec 1.3.18 / libxmlsec1 1.3.13): `/workspace/dgii/verify_samples.py` sobre `app/build/ecf-samples/*.xml` (los exporta el test). Resultado: 7/7 firmas válidas, 7/7 XSD válidos, 7/7 alteraciones detectadas.
- **Golden files: no hay.** La DGII no publica XML de ejemplo oficiales en su página de documentación (revisadas las 4 carpetas). No inventamos "golden files" no oficiales.

## Defectos en los XSD oficiales (documentados, no tocamos los archivos)
1. `RFCE 32 v.1.0.xsd` (y 1 patrón de `ACECF`) usa `(?:` (grupo no capturante estilo .NET), que no es regex XSD válida: Xerces rechaza el esquema. En memoria lo cambiamos por `(`, que acepta exactamente las mismas cadenas.
2. e-CF 31/32/33/34/44/45 declaran `name=" IndicadorServicioTodoIncluidoType"` (espacio inicial): libxml2 no resuelve el tipo. En memoria se quita el espacio.
3. Los archivos traen BOM UTF-8; se ignora al leer.

## Checklist

| # | Requisito | Estado | Fuente / prueba |
|---|---|---|---|
| 1 | Estructura y orden de elementos E31/E32/E33/E34 según XSD | **VT** | [XSD]; `XsdValidationTest.e31_and_e34…`, `e32_and_rfce…`, `e33…` + libxml2 |
| 2 | RFCE (resumen consumo < RD$250,000) según XSD | **VT** | [XSD] RFCE 32; `e32_and_rfce_signed_are_xsd_valid` |
| 3 | ARECF (acuse de recibo) según XSD; códigos Estado 0/1 y CodigoMotivoNoRecibido 1–4 | **VT** | [XSD] ARECF; `arecf_and_semilla_signed_are_xsd_valid` |
| 4 | Semilla firmada completa (SemillaModel + firma) válida | **VT** (formato) / **NV** (aceptación DGII) | [XSD] Semilla, [SRV] |
| 5 | `FechaHoraFirma` dd-MM-yyyy HH:mm:ss, último elemento antes de la firma, hora RD | **VT** | [XSD]; test borra el campo → XSD falla. **Corregido** (faltaba) |
| 6 | `UnidadMedida` = código numérico Tabla IV (UND 43, LB 23, KG 21…) | **VT** | [FMT] Tabla IV; test con "UND" → XSD falla. **Corregido** (se enviaba texto) |
| 7 | `CantidadItem` máx. 2 decimales | **VT** | [XSD] Decimal18D1or2. **Corregido** (salían 3); se redondea, diferencia queda dentro de la tolerancia |
| 8 | `DireccionEmisor` obligatoria (máx. 100) | **VT** | [XSD]. **Corregido**: obligatoria en el asistente y en el estado "Negocio ✓" |
| 9 | E31: Comprador con RNC + razón social; E32 siempre con `<Comprador>` | **VT** | [XSD]. **Corregido** para E32 |
| 10 | E34: `IndicadorNotaCredito` (0 ≤ 30 días, 1 > 30) | **VT** (presencia/formato) / **VD** (regla 30 días) | [XSD], [FMT] |
| 11 | E33/E34: `InformacionReferencia` (NCFModificado, FechaNCFModificado, CodigoModificacion) | **VT** | [XSD]. `CodigoModificacion` 1 = devolución total (anula), 3 = devolución parcial (corrige montos) — **VD** ([FMT] tabla de códigos) |
| 12 | E31/E33: `FechaVencimientoSecuencia` | **VT** | [XSD]. **Corregido**: el rango E31/E33 ahora exige fecha (acepta dd-MM-aaaa o aaaa-MM-dd) |
| 13 | Truncado: RazonSocial 150, NombreItem 80 | **VT** | [XSD] |
| 14 | Montos con 2 decimales; totales = suma de líneas; ITBIS 18 % / 16 % / exento | **VT** | [FMT]; `InclusiveTaxTest`, `XsdValidationTest` |
| 15 | Tolerancia ±1 por línea, global = nº de líneas | **VD** | [FMT] sección de validaciones; app redondea por línea (diferencia máx. vista 0.22) |
| 16 | Firma: XMLDSig enveloped, C14N 20010315, RSA-SHA256, SHA-256, Reference URI="", X509Certificate en KeyInfo | **VT** | [FIR]; verificación con JDK `XMLSignature` (`EcfTest`) y **xmlsec** (script) + detección de alteración |
| 17 | Código de seguridad = 6 primeros caracteres del SignatureValue | **VD** (interpretación) / **NV** | [SRV]/[FMT] dicen "primeros seis dígitos del hash generado en el SignatureValue"; interpretamos los 6 primeros caracteres Base64. Confirmar en CerteCF |
| 18 | URL del QR (consultatimbre / consultatimbrefc) y parámetros en minúscula | **VD** | [FMT]/[SRV]. **Corregido** mayúsculas. Que el QR resuelva en la DGII: **NV** |
| 19 | Nombre de archivo = RNCEmisor + eNCF + ".xml" | **VD** | [SRV] |
| 20 | Endpoints testecf/certecf/ecf (recepción, recepcionfc, semilla, validarsemilla, consultaresultado) | **VD** | [SRV]. **Corregido**: antes solo había recepción por defecto |
| 21 | Autenticación: GET semilla → firmar → POST multipart `xml` → token Bearer | **VD** / **NV** | [SRV]. No probado contra servidor real |
| 22 | RFCE responde síncrono (`codigo`/`estado`/`mensajes`), sin trackId | **VD** | [SRV]. **Corregido** (antes esperaba trackId) |
| 23 | Consulta de estado: `codigo` 0 no encontrado, 1 aceptado, 2 rechazado, 3 en proceso, 4 aceptado condicional | **VD** | [SRV]. **Corregido** (antes leía texto) |
| 24 | Contingencia: enviar dentro de 72 h | **VD** | [DEC] Art. 40 |
| 25 | Leyenda de contingencia impresa, texto exacto | **VD** | [FMT]/[DEC]. **Corregido** (antes texto provisional) |
| 26 | Aprobación comercial (ACECF) recibida y guardada | **VT** (guardado) / **NV** (flujo real) | [XSD] ACECF |
| 27 | Certificación (set de pruebas CerteCF), postulación, delegación | **NV** | Requiere RNC y certificado reales; la app no lo puede probar sola |
| 28 | E41, E43–E47, ANECF (anulación de rangos) | Fuera de alcance | La app no emite esos tipos |

## Límites honestos
- Nada se envió a la DGII (regla del proyecto: no contactarla). Todo lo marcado NV puede fallar en CerteCF aunque pase los XSD.
- Los XSD no validan reglas de negocio (sumas, fechas, tolerancias); esas las cubren nuestros tests propios, no la DGII.
- El certificado de prueba es autofirmado: la DGII exige uno de una entidad autorizada; la validación de cadena de confianza es NV.
