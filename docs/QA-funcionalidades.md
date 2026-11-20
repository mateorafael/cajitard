# CajitaRD (APK Android) — Funcionalidades y plan de pruebas

Versión revisada: 0.9.19 → 0.9.20 → **0.9.21** (respuestas de Rafael aplicadas). Solo Android (paquete `com.listo.pos`). Mac y Windows no entran aquí.

Cómo leer esta lista: cada funcionalidad dice **cómo debe funcionar** y trae sus **pruebas numeradas**. Entre corchetes está el nombre de la prueba automática que la verifica. Las pruebas nuevas están en `app/app/src/test/java/com/listo/pos/qa/`. Las que ya existían (por ejemplo `HoldTest`, `PrintTest`) aparecen por el nombre de su archivo. Las pruebas **I-x** son de integración: verifican que dos funcionalidades trabajen bien juntas.

Reglas generales:
- El dinero se guarda en centavos y la cantidad en milésimas. Nunca se usan decimales flotantes.
- **Todo precio es SIN ITBIS.** El ITBIS y la propina se suman encima al cobrar, según los dos interruptores.
- No hay inicio de sesión. Las actualizaciones llegan por OTA. El botón de arriba se llama **Opciones**. El español va de **tú**.

---

## F01. Dinero y cantidades
Debe funcionar así: escribes "150", "150.50", "1,500.25" o "RD$150" y la app entiende el monto. Los montos se muestran con comas de miles y dos decimales. Al redondear, .5 sube.
1. Acepta punto, coma y "RD$" [f01_1]
2. Formatea miles y negativos [f01_2]
3. Redondeo .5 hacia afuera [f01_3]
4. Cantidades con decimales y su formato [f01_4]
Además: `MoneyCartTest`.

## F02. Catálogo: productos, carpetas, imágenes, opciones
Debe funcionar así: creas productos con precio sin ITBIS, foto, carpeta y opciones (por ejemplo "Grande +RD$50"). Si borras una carpeta, sus productos no se pierden: suben al nivel principal.
1. Crear, editar y archivar productos [RepoTest]
2. Las opciones suman al precio [m8]
3. Borrar carpeta deja los productos arriba [m7, v18]
4. Imágenes de productos [ImagesDemoTest]. Desde la 0.9.22 la app **no trae datos de ejemplo**: el catálogo de ejemplo existe solo dentro de las pruebas (`TestSupport.loadDemo`) [m6]
5. La pantalla de inicio vacía no tiene "Cargar ejemplos" [e01]
6. Importar catálogo; un paquete malo no cambia nada [CatalogImportTest]

## F03. Productos por peso
Debe funcionar así: vendes 1.25 lb y cada línea se redondea por separado.
1. Redondeo por línea [f03_1]
2. Muchas líneas siguen cuadrando [f03_2]

## F04. Interruptores ITBIS 18%, ITBIS 16% (canasta básica) y Propina legal 10%
Debe funcionar así: en el carrito hay tres interruptores. **18% y 16% nunca van juntos**: al encender uno, el otro se apaga. Con los dos apagados, la venta es exenta. Con 16%, todas las líneas pagan 16% en el total, en el recibo ("ITBIS 16%") y en el e-CF (IndicadorFacturacion 2, MontoGravadoI2, ITBIS2=16, TotalITBIS2). La app recuerda tu última elección. Al tocarlos, el total cambia en el acto. El ITBIS (18%) se suma encima del precio. La propina es 10% del subtotal sin ITBIS. La app recuerda tu elección de ITBIS para la próxima venta. "Para llevar" quita la propina solo en esa venta.
1. ITBIS encendido suma 18% encima [f04_1]
2. ITBIS apagado deja todo exento [f04_2]
3. La propina es 10% del subtotal sin ITBIS [f04_3]
4. Productos viejos guardados "con ITBIS incluido" ahora se tratan como sin ITBIS [f04_4]
5. Un producto marcado exento o con 16% se ignora: manda el interruptor; para canasta básica está el interruptor 16% [f04_5]
6. Las 4 combinaciones siempre suman bien [f04_6]
7. Carrito vacío da 0 [f04_7]
8. En el VM el total cambia en el acto y la elección se recuerda [v01]
9. "Para llevar" quita la propina solo en una venta [v02]
10. En pantalla, el texto del total cambia al tocar el interruptor [v19]
11. 18% y 16% se excluyen; con los dos apagados la venta es exenta; la propina va encima del 16% [r01]
12. La elección de 16% se recuerda al reiniciar la app [r02]
13. En pantalla salen los 3 interruptores y se excluyen al tocarlos [c01]
Además: `SaleTogglesTest`, `PropinaTest`, `InclusiveTaxTest`.

## F05. Otro monto
Debe funcionar así: escribes un monto suelto. Es sin ITBIS, como cualquier precio, y sigue los interruptores.
1. Sigue los interruptores [f05_1]
2. Se puede mezclar con productos [f05_2]
3. En el VM recibe ITBIS encima [v03]

## F06. Carrito y descuentos
Debe funcionar así: el mismo producto se junta en una sola línea, y si pones cantidad 0 la línea se quita. Los descuentos (por línea o global, en % o en monto) se aplican antes del ITBIS y la propina. El descuento que ves en el carrito es el mismo que sale en el recibo.
1. Descuento % por línea antes del ITBIS [f06_1]
2. Descuento global en monto, repartido exacto [f06_2]
3. El descuento no puede pasar el valor de la venta [f06_3]
4. El descuento del carrito es igual al del recibo [f06_4]
5. Descuento con el ITBIS apagado [f06_5]
6. Juntar líneas y quitar con cantidad 0 [v04]; descuento de línea en el VM [v05]

## F07. Cobro: métodos de pago, cambio y pago dividido
Debe funcionar así: pagas en efectivo, tarjeta o transferencia. El cambio se calcula solo. Puedes dividir el pago (efectivo + tarjeta). Lo pagado debe ser igual al total, y si tocas "Cobrar" dos veces no se crean dos ventas.
1. Cálculo del cambio [f07_1]
2. El reparto suma exacto [f07_2]
3. Lo pagado debe ser igual al total, sin venta doble [f08_2]
4. Pago dividido con cambio [f08_3]
5. **Dividir pago** funciona empezando con cualquier método (tarjeta, transferencia, crédito o efectivo); cada parte debe dejar algo por pagar [r09]
6. Tarjeta primero y luego efectivo: se guardan los dos pagos, y a la caja solo entra el efectivo [r10]
7. En pantalla: Tarjeta → Monto de esta parte → "Pagar una parte con este método" → queda el resto [c04]

## F08. Guardar la venta y el tipo de comprobante
Debe funcionar así: la venta guarda exactamente lo que se cobró (interruptores, ITBIS, propina). Si el cliente da RNC, el comprobante es Crédito Fiscal (31). Si no, es Consumo (32).
1. Se guardan los interruptores y los montos exactos [f08_1]
2. 31 con RNC y 32 sin RNC [f08_4]

## F09. Recibo (pantalla, impresión, compartir)
Debe funcionar así, en este orden: líneas con precio sin ITBIS, Descuento (si hay), **Subtotal sin ITBIS**, ITBIS, Propina 10%, TOTAL. En inglés no queda ninguna palabra en español. Una devolución sale en negativo.
1. Orden correcto [f09_1]
2. Las líneas suman el subtotal, también con descuento [f09_2]
3. Con ITBIS apagado: ITBIS 0 y sin línea de propina si está apagada [f09_3]
4. En inglés, sin etiquetas en español [f09_4]
5. Recibo de devolución en negativo que cuadra [f09_5]
6. El recibo leído de la base de datos sigue el idioma [v16]
7. Impresión ESC/POS, etiquetas TSPL/ZPL y ancho de papel [PrintTest]
8. Una venta al 16% se guarda como ITBIS_REDUCED (1600) y el recibo dice "ITBIS 16%" [r03]; una venta normal dice "ITBIS 18%" [r04]

## F10. e-CF hacia la DGII
Debe funcionar así: cada venta va directo a la DGII según el Ambiente del negocio (TESTECF, CERTECF o ECF). El QR apunta a ese mismo ambiente. Un consumo menor de RD$250,000 va como RFCE (resumen) y uno mayor como e-CF completo. Los totales del XML son iguales a los de la venta. La Nota de Crédito (34) hace referencia a la factura. Sin configuración, las ventas esperan en "pendiente de configurar".
1. Ambiente, endpoint y QR coinciden [f10_1]
2. RFCE o e-CF según el monto [f10_2]
3. Los totales del XML cuadran con Otro monto y descuento [f10_3]
4. La NC34 hace referencia a la factura e incluye la propina [f10_4]
5. Sin configuración, las ventas quedan pendientes [f10_5]
6. Firma, cola, reintentos y retención [EcfTest, HoldTest, XsdValidationTest]
7. Con 16%: E32, RFCE, E31 y E34 firmados pasan los XSD oficiales de la DGII y llevan indicador 2, MontoGravadoI2, ITBIS2=16 y TotalITBIS2, sin I1 [XsdValidationTest.itbis16_e32_rfce_e31_e34_are_xsd_valid]

## F11. Secuencias (NCF / e-NCF)
Debe funcionar así: cada ambiente tiene su propia secuencia, sin huecos. La app avisa cuando la secuencia está por acabarse o vencer, y un rango vencido no se usa.
1. Validación y asignación sin huecos [f11_1]
2. Secuencias separadas por ambiente [f11_2]
3. Avisos de fin y de vencimiento [m10]
4. Un rango vencido no se usa [m11]

## F12. Devoluciones
Debe funcionar así: al devolver se regresan el ITBIS, la propina y el dinero. La devolución aparece en el cuadre y resta en los reportes. Si fue con tarjeta, no toca la caja.
1. Regresa propina, ITBIS y efectivo [f12_1]
2. Sale en el cuadre y resta en reportes [f12_2]
3. Con tarjeta no toca la caja [f12_3]

## F13. Borrar y Editar venta (dentro de la ventana permitida)
Debe funcionar así: mientras la venta no se haya enviado ni devuelto, puedes borrarla y desaparece de reportes, cuadre y "Más vendidos". Al editarla, la venta nueva queda exacta al centavo y usa el ITBIS de esa venta. Al terminar, vuelve tu ITBIS de siempre. Si la venta se envió mientras la editabas, no se cobra nada nuevo.
1. Borrar la quita de todo [f13_1]
2. Editar queda exacto al centavo [f13_2, v07]
3. Editar sin descuento mantiene el precio unitario [f13_3]
4. No se puede corregir después de enviar o devolver [f13_4, v09]
5. Editar usa el ITBIS de esa venta y luego restaura el tuyo [v06]
6. Si la venta se envió mientras la editabas, no se crea una venta doble [v08]
7. Editar una venta al 16% la mantiene al 16% y luego vuelve tu 18% de siempre [r05]; editar una venta al 18% con tu elección en 16% la mantiene al 18% [r06]

## F14. Reportes y "Más vendidos"
Debe funcionar así: "Total vendido" no incluye la propina. La propina sale aparte, con el "Total con propina". Las ventas al 16% y al 18% suman bien en ITBIS. "Más vendidos" funciona por día, semana, mes y año, junta el mismo producto y ordena por monto. También compara con el período anterior.
1. Total sin propina y propina aparte [f14_1]
2. Más vendidos en todos los períodos [f14_2]
3. Junta productos y ordena por monto [f14_3]
4. Comparación con el período anterior [f14_4]
5. La analítica mensual cuadra con el reporte [f14_5]
6. Ventas al 16% y al 18% suman bien en reportes y cuadre [r07]
Además: `ReportTest`, `ReportesShotTest`.

## F15. Cuadre de caja
Debe funcionar así: abres con un fondo, vendes y cierras. **"Ventas en el día" va sin propina**, igual que Reportes. La propina sale aparte, con el "Total cobrado con propina" y el desglose por método. Lo que debe haber en caja sí incluye la propina en efectivo. La app te dice si cuadra, si falta o si sobra. Las entradas y salidas de efectivo cambian solo lo esperado en caja. Si abres dos veces, se corrige el fondo.
1. Abrir, vender en efectivo y cerrar exacto [f15_1]
2. Faltante y sobrante [f15_2]
3. Parte en efectivo de la propina en un pago dividido [f15_3]
4. Entradas y salidas de efectivo [m4]
5. Abrir dos veces corrige el fondo [m5]
6. Las Ventas del Cuadre son iguales al Total vendido de Reportes. La propina es la misma en los dos. La caja cuenta la propina en efectivo, y una devolución deja todo en 0 [r08]
Además: `CuadreTest`, `CuadreShotTest`.

## F16. Historial y Facturas
Debe funcionar así: muestra la lista de ventas con resumen y búsqueda.
1. Lista, resumen y búsqueda [f16_1]
Además: `InvoiceTest`.

## F17. Inventario (stock) y costo
Debe funcionar así: el stock baja al vender y sube al devolver o borrar la venta. El costo se registra si se conoce. Los movimientos inválidos se rechazan.
1. Venta, devolución y borrado mueven el stock [m1]
2. Se registra el costo [m2]
3. Se rechazan movimientos malos [m3]

## F18. Impuestos y tasas
Debe funcionar así: un cambio de tasa vale desde su fecha y no cambia las ventas viejas. La pantalla Impuestos explica "Precios sin ITBIS" y los interruptores.
1. El cambio de tasa vale desde su fecha [m12]
2. La pantalla dice "Precios sin ITBIS" [V8Test.menu_and_taxes_screens]

## F19. Configuración DGII (asistente, certificado, ambientes)
Debe funcionar así: un asistente de pasos te guía con RNC, certificado .p12 y su clave, ambiente y una prueba de conexión.
1. Pantallas y textos del asistente [DgiiShotsTest, V8Test]
2. Certificado y firma [EcfTest]

Sin modo demostración (0.9.22): el paso 1 ya no tiene "Modo demostración" [e02]. Si una instalación vieja lo tenía encendido, al abrir la app se apaga sin borrar nada: queda en proveedor si hay uno configurado, en certificado propio si hay certificado, y si no, "sin configurar" [d01, d03]. La app nunca simula envíos [d02]. Solo los comprobantes que de verdad se simularon antes siguen diciendo SIMULADO [d04]. No quedan textos de demo [d05].

## F20. Recibidas (relay)
Debe funcionar así: los e-CF que otros te envían llegan por el relay y se guardan con su acuse.
1. Recepción, firma y aprobación [RelayTest]

## F21. Suscripción
Debe funcionar así:
- El botón **Suscribirse** abre un asistente de 3 pasos: precio RD$1,000/mes con ITBIS incluido; negocio y RNC; pagar con HandyPay (mensual, recurrente).
- El código RAFITELOREGALA funciona.
- Cuando vence, sale el banner rojo **PAGAR SUSCRIPCIÓN** con cuenta regresiva de 5 a 0 días, el aviso "PERDERÁS ACCESO A LA DGII" y el botón "Pagar ahora".
- Después de los 5 días de gracia se bloquean solo las ventas nuevas. Borrar, devolver, cuadre y reportes siguen funcionando.
- "Mis facturas" aparece solo si hay RNC.
- **Solo plan mensual** (no hay plan anual en la pantalla).
- En el paso 2 del asistente, si ya hay configuración DGII, el RNC es el de la DGII, bloqueado, con la nota "Es el RNC de tu configuración DGII".
- Con la suscripción bloqueada, Editar venta también queda bloqueado (decisión de Rafael).
1. Cuenta regresiva de 5 a 0 y luego bloqueo [v11]
2. Textos del banner y "Pagar ahora" [v12]
3. Sin RNC no aparece "Mis facturas"; el asistente muestra RD$1,000.00 ITBIS incluido; el RNC habilita "Siguiente" [v13]
4. Con RNC aparece "Mis facturas" [v14]
5. El bloqueo frena la venta nueva, pero no borrar, devolver, cuadre ni reportes [v10]
6. Solo mensual: no hay "Anual" ni "al año" [c02]
7. Paso 2 con configuración DGII: el RNC está bloqueado con su nota y "Siguiente" está activo [c03]; el RNC de la suscripción es el de la DGII [r11]
8. Código promocional [SubRedeemTest]; bloqueo [SubLockTest]; facturas en PDF [SubInvoicesTest]; estados [SubTest, SubScreenshotTest]

## F22. Idioma (español / inglés)
Debe funcionar así: el cambio se guarda y toda la app (y el recibo) cambia de idioma. Las mismas claves existen en los dos idiomas, sin textos vacíos, y el español usa tú.
1. Mismas claves en ES y EN [i1]
2. Sin textos vacíos [i2]
3. Mismos marcadores {x} [i3]
4. Español de tú, no de usted [i4]
5. Etiquetas obligatorias presentes [i5]
6. El cambio se guarda y traduce [v15]

## F23. Actualizaciones OTA
Debe funcionar así: la app consulta `latest.json`, descarga, verifica el hash y la firma, e instala. Nunca actualiza con una venta abierta.
1. Decisiones (obligatoria, opcional, al día) [m9, UpdateCoreTest]
2. Rechaza actualizar con una venta abierta [v17]
3. Flujo completo [UpdateFlowTest]

## F24. Respaldo y restauración
Debe funcionar así: exporta un archivo `.cajita` y lo restaura. Un archivo que no es respaldo, o que es de una versión más nueva, se rechaza.
1. Exportar y restaurar [UpdateFlowTest]

## F25. Ayuda / guía PDF
Debe funcionar así: la guía viene dentro de la app, se abre sin internet y el índice lleva a cada página.
1. Guía incluida e índice [GuideTest]

## F26. Base de datos y migraciones
Debe funcionar así: al actualizar desde cualquier versión vieja no se pierden datos.
1. Migraciones [MigrationTest]

---

## Pruebas de integración (cruces entre funcionalidades)
| # | Cruce | Prueba |
|---|---|---|
| I-1 | Interruptores × Recibo | f09_1, f09_3 |
| I-2 | Interruptores × XML e-CF | f10_3, f08_1 |
| I-3 | Descuento × Recibo × Carrito | f06_4, f09_2 |
| I-4 | Otro monto × Interruptores × e-CF | f05_1, v03, f10_3 |
| I-5 | Devolución × Cuadre × Reportes × Stock | f12_2, f12_3, m1 |
| I-6 | Devolución × NC34 × Propina | f10_4, f12_1 |
| I-7 | Borrar venta × Reportes × Cuadre × Más vendidos × Stock | f13_1, m1 |
| I-8 | Editar venta × Interruptores (restaurar ITBIS) | v06 |
| I-9 | Editar venta × Cola e-CF (enviada mientras editas) | v08, v09, f13_4 |
| I-10 | Suscripción bloqueada × Borrar / Devolver / Cuadre / Reportes | v10 |
| I-11 | Suscripción × RNC × Mis facturas | v13, v14 |
| I-12 | Idioma × Recibo | f09_4, v16 |
| I-13 | OTA × Venta abierta | v17 |
| I-14 | Carpetas × Productos | m7, v18 |
| I-15 | Ambiente × Secuencias × QR | f10_1, f11_2 |
| I-16 | Pago dividido × Propina × Cuadre | f15_3, f08_3 |
| I-17 | Tasa con fecha × Ventas viejas | m12 |
| I-18 | Interruptores × Pantalla del carrito | v19, c01 |
| I-19 | 16% × Recibo × e-CF (XSD) | r03, XsdValidationTest.itbis16_* |
| I-20 | 16% × Editar venta | r05, r06 |
| I-21 | 16% × Reportes × Cuadre | r07 |
| I-22 | Propina × Cuadre × Reportes × Caja | r08 |
| I-23 | Dividir pago × Métodos × Caja | r09, r10, c04 |
| I-24 | Suscripción × RNC DGII | c03, r11 |
| I-25 | Modo demo viejo × Configuración DGII × Cola e-CF × Recibo | d01–d04 |

Total de pruebas nuevas (QA): 90 en la 0.9.20, más 16 en la 0.9.21 (QaR21Test, QaR21ComposeTest y una de XSD), más 7 en la 0.9.22 (QaR22Test, QaR22JdbcTest, QaR22ComposeTest): 113. Se suman a las pruebas que ya había.
