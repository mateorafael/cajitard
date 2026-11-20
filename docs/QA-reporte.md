# Reporte QA — CajitaRD APK (Android)

## 0.9.23 (versionCode 35) — hora de RD en Ventas y tú

Fecha: 20 nov 2026. La suite completa tiene **329 pruebas, 0 fallas** (2 nuevas: `i6_sale_dates_use_dominican_time_not_raw_utc` en `qa/QaI18nTest.kt` y `qa/QaR23ComposeTest.kt`).

- **Ventas** ya no muestra la fecha cruda en UTC (por ejemplo `2026-11-20T16:30`). Ahora sale en hora de República Dominicana (`America/Santo_Domingo`, UTC-4), en el mismo formato `dd/MM/yy HH:mm` de Mis facturas y Recibidas. El mismo arreglo está en **Envíos a la DGII**. Los recibos, el Cuadre y Mis facturas/Recibidas también formatean en hora de RD (antes usaban la zona del aparato).
- **9 textos** que todavía hablaban de "usted" pasaron a tú: *Consulta* (antes Consulte), *si lo dejas vacío*, *llénalo*, *Emparéjala*, *Cierra RLabel*, *Activa "Controlar inventario"*, *Cuando escribes el RNC*, *si cambias de equipo, impórtalo*, *Empareja / elige / cierra*. No toqué textos oficiales de la DGII ni frases impersonales ("Debe haber en caja").
- La prueba de idioma ahora también busca esas formas formales. Captura de Ventas con una venta a las 16:30 UTC, que se ve a las 12:30 de RD: `screens/qa/ventas-hora-rd.png`.

Publicado: `latest.json` en vivo dice versionCode 35 / 0.9.23. SHA-256 del APK: `e44444709367468fe2100493c94015bafbd582aef53e9d2cc381e4d9591ea503`, igual al APK descargado en vivo. aapt2: com.listo.pos v35 0.9.23. Firma: el certificado de siempre (a7e11279…).

---

## 0.9.22 (versionCode 34) — sin demo

Fecha: 20 nov 2026. La suite completa tiene **327 pruebas, 0 fallas** (7 nuevas: `qa/QaR22Test.kt`, `qa/QaR22JdbcTest.kt` y `qa/QaR22ComposeTest.kt`).

- Quité el botón **"Cargar ejemplos"** de la pantalla de inicio vacía y quité **"Modo demostración"** (Encender/Apagar) del paso 1 del asistente DGII. También borré sus textos y el código que cargaba los ejemplos.
- **Instalaciones viejas con el modo demo encendido:** al abrir la app se apaga solo y no se borra nada: ni productos, ni ventas, ni comprobantes. Queda en proveedor si hay uno configurado, en certificado propio si hay certificado, y si no, "sin configurar" (las ventas esperan a que termines la configuración DGII).
- **Aunque quede guardado, la app ya no simula nada:** no hay transporte simulado, la configuración no cuenta como "lista" y nada se marca como enviado.
- Los comprobantes que se hicieron con el modo demo antes siguen diciendo "SIMULADO - SIN VALIDEZ FISCAL" en el recibo, porque nunca llegaron a la DGII. Los demás no. **No los volví a enviar a la DGII.**
- Las pruebas que usaban los productos de ejemplo ahora los crean con un fixture que existe solo en las pruebas (`TestSupport.loadDemo`).
- La foto de la guía "Probar conexión" mostraba "Modo demostración". Ahora muestra una conexión exitosa con la DGII, hecha con una DGII falsa dentro de la prueba. También tomé de nuevo las fotos del paso 1 y del inicio, y regeneré la guía PDF.
- Bug arreglado: al abrir la app, el arranque podía tocar campos de la pantalla que todavía no existían (por ejemplo, el aviso de importación). En las pruebas eso daba un fallo de vez en cuando. Ahora el arranque se ejecuta al final, cuando ya todo está listo.
- De paso: "Primero complete el paso 2" ahora dice "Primero completa el paso 2" (tú).

Capturas:
- Inicio vacío sin "Cargar ejemplos": `screens/qa/inicio-vacio-sin-ejemplos.png`
- Paso 1 de la DGII sin "Modo demostración": `screens/qa/dgii-paso1-sin-demostracion.png`

Publicado: `latest.json` en vivo dice versionCode 34 / 0.9.22. SHA-256 del APK: `6524c34f44b3c0a4eff3369737ddd9ab4bb80a167f69f970d8f1cb57dad37d94`, igual al APK descargado en vivo. aapt2: com.listo.pos v34 0.9.22. Firma: el certificado de siempre (a7e11279…).

---

## 0.9.21 (versionCode 33) — respuestas de Rafael aplicadas

Fecha: 20 nov 2026. La suite completa tiene **320 pruebas, 0 fallas**: 16 pruebas nuevas en `qa/QaR21Test.kt` y `qa/QaR21ComposeTest.kt`, más una de XSD.

Qué cambió:
1. **Nuevo interruptor "16% ITBIS (canasta básica)"** en el carrito.
   - 18% y 16% se excluyen: al encender uno, el otro se apaga. Con los dos apagados, la venta va exenta. La app recuerda tu última elección.
   - Con 16%, todas las líneas pagan 16%. El recibo dice "ITBIS 16%" (y las de 18% dicen "ITBIS 18%").
   - El e-CF lleva IndicadorFacturacion 2, MontoGravadoI2, ITBIS2=16 y TotalITBIS2. E31, E32, RFCE y E34 firmados pasan los XSD oficiales de la DGII.
   - Editar venta mantiene la tasa de la venta original. Reportes y cuadre suman bien las dos tasas.
2. **Suscripción: solo mensual.** Quité el plan anual de la pantalla. No toqué el relay.
3. Editar venta sigue bloqueado si la suscripción está bloqueada. Sin cambios.
4. **Dividir pago funciona empezando con cualquier método.** En "Más opciones" hay un campo nuevo, "Monto de esta parte": escoges tarjeta, transferencia, crédito o efectivo, escribes cuánto y tocas "Pagar una parte con este método". El resto lo cobras con otro método. Antes no hacía nada si empezabas con tarjeta o transferencia.
5. **Propina igual en Cuadre y Reportes.**
   - "Ventas en el día" va ahora sin propina, igual que "Total vendido" en Reportes.
   - La propina sale aparte, junto con el "Total cobrado con propina" y el desglose por método. En Reportes, la tarjeta de propina dice "Total con propina".
   - Lo que debe haber en caja no cambia: incluye la propina en efectivo.
6. **Paso 2 de Suscribirse:** si ya tienes configuración DGII, el RNC sale de ahí, bloqueado (con candado), con la nota "Es el RNC de tu configuración DGII". No se puede escribir otro.
7. **Guía PDF con fotos nuevas.** Todas las pantallas de la app en la guía son de ahora: dicen "Opciones" y muestran los 3 interruptores. También explica el 16% y Dividir pago. La regeneré (46 páginas) y la incluí en la app.
8. Cuenta regresiva: sin cambios.
9. Demo: sin cambios. **Aviso:** en la APK pública, la pantalla de inicio sin productos muestra el botón **"Cargar ejemplos"**. El paso 1 del asistente DGII muestra **"Modo demostración"** (Encender/Apagar). No los quité.

Capturas:
- Carrito con los 3 interruptores: `screens/qa/cobro-3-interruptores.png` (18% encendido) y `screens/qa/cobro-3-interruptores-16.png` (16% encendido).
- Suscripción solo mensual: `screens/qa/suscripcion-solo-mensual.png`.
- Paso 2 con el RNC de la DGII bloqueado: `screens/qa/suscripcion-paso2-rnc-dgii.png`.

Publicación: **0.9.21 (v33) en vivo**. `latest.json` apunta a `CajitaRD-0.9.21.apk`, el sha256 del APK descargado coincide (`ead02290…a3c11`) y la firma es la misma.

Arreglo en las pruebas: `QaComposeTest.v12` fallaba a veces, porque el arranque del VM pisaba la suscripción de prueba. Ahora espera a que el VM termine de arrancar.

---

## 0.9.20 (versionCode 32)
Fecha: 20 nov 2026. Versión publicada: **0.9.20 (versionCode 32)**. Paquete `com.listo.pos` sin cambios.

## En números
- **26 funcionalidades** revisadas y **18 cruces** entre ellas. El detalle está en `docs/QA-funcionalidades.md`.
- **90 pruebas nuevas** en `app/app/src/test/java/com/listo/pos/qa/`.
- La suite completa tiene **304 pruebas, 0 fallas**.
- Para confirmar cada arreglo, corrí las pruebas contra el código viejo: fallaban, y con el arreglo pasan.

## Errores encontrados y arreglados
1. **El descuento del carrito no era el del recibo.** En productos viejos guardados "con ITBIS incluido", el carrito mostraba el descuento con ITBIS (RD$11.80) y el recibo sin ITBIS (RD$10.00).
   - Por qué: cada pantalla usaba un campo distinto.
   - Arreglo: un solo valor (`shownDiscountMinor`) para el carrito y el cobro.
   - Prueba: f06_4.
2. **Las líneas del recibo no sumaban el subtotal cuando había descuento.** Cada línea salía ya descontada y no había línea de "Descuento".
   - Arreglo: las líneas van con su precio sin ITBIS, luego "Descuento -X", luego "Subtotal sin ITBIS", ITBIS, Propina 10% y Total.
   - Esto vale para el recibo impreso y para el que se abre desde Facturas.
   - Pruebas: f09_1, f09_2, v16.
3. **El recibo en inglés tenía palabras en español** (por ejemplo "Subtotal sin ITBIS").
   - Arreglo: ahora dice "Subtotal before ITBIS" y "Service charge 10%".
   - Prueba: f09_4.
4. **Editar venta cambiaba el total por centavos** (RD$203.03 en vez de RD$203.05).
   - Por qué: al rearmar la venta, el precio por unidad se redondeaba y se perdía el descuento.
   - Arreglo: se usa el precio por unidad con el descuento exacto, o el precio ajustado solo cuando da exacto.
   - Prueba: f13_2.
5. **"Otro monto" no recibía el ITBIS encima.** Se guardaba como "ITBIS incluido", al revés de todos los demás precios.
   - Arreglo: ahora es sin ITBIS y sigue los interruptores.
   - Prueba: v03.
6. **Editar una venta te cambiaba el interruptor de ITBIS para siempre.** Si editabas una venta sin ITBIS, las ventas siguientes también salían sin ITBIS.
   - Arreglo: al editar se usa el ITBIS de esa venta, y al terminar vuelve tu elección de siempre.
   - Prueba: v06.
7. **Editar venta podía crear una venta doble.** Si la venta original se enviaba a la DGII mientras la editabas, quedaban la vieja y la nueva.
   - Arreglo: se revisa y se reemplaza en un solo paso. Si ya no se puede, no se cobra nada y te avisa "ya es tarde".
   - Prueba: v08.

## Incongruencias arregladas
- Unos 30 textos en español estaban de **usted**; ahora van de **tú**. La prueba i4 lo revisa siempre.
- La pantalla **Impuestos** decía "Lo escoges en cada producto" (el modelo viejo). Ahora dice **"Precios sin ITBIS"** y explica los interruptores, en ES y EN.
- El botón de suscripción ahora dice **"Suscribirse"**.
- La **guía PDF** decía "Menú" y que los precios incluyen ITBIS. Ahora dice "Opciones" y "precios sin ITBIS + interruptores". La regeneré y la incluí en la app.

## Preguntas que te hice (respondidas: ver 0.9.21 arriba)
1. Un producto marcado **exento** (canasta básica) o con **16%** igual recibe el 18% si el interruptor está encendido. ¿Así lo quieres, o deben respetar su tasa?
2. Con RNC, la pantalla Suscripción todavía muestra la opción de **plan anual**. Tú dijiste solo mensual. ¿La quito?
3. Con la suscripción bloqueada, tampoco se puede **Editar venta** (porque crea una venta nueva). Borrar y devolver sí funcionan. ¿Está bien así?
4. **"Dividir pago"** no hace nada si eliges tarjeta o transferencia primero. Solo funciona con efectivo primero y tarjeta después. ¿Lo cambio?
5. El **Cuadre** cuenta la propina dentro de "Ventas", pero **Reportes** la saca de "Total vendido" y la muestra aparte. ¿Las igualo?
6. En el paso 2 del asistente de suscripción, si ya tienes un perfil DGII, se usa ese RNC y no el que escribes. ¿Está bien así?
7. Las **fotos de la guía** todavía muestran el botón viejo "Menú". Hay que tomarlas de nuevo.
8. Cuenta regresiva: muestra días (redondeados hacia arriba), luego horas y luego "menos de 1 hora". El 0 sale solo cuando ya se bloqueó. ¿Te parece bien?
9. Los **datos de demostración** tienen precios pensados con ITBIS incluido. Ahora se les suma el 18% encima. ¿Los bajo?

## Lo que no se puede probar automáticamente
- Impresora Bluetooth real (papel, corte, tildes en la impresora).
- Cobro real con **HandyPay** (no hice cargos reales).
- Envío real a la **DGII** en CERTECF o producción. Se probó con simulación y con TESTECF del lado del código.
- Instalación OTA real en una **tablet** (permiso de instalar, reinicio).
- Recepción real de e-CF de otros negocios por el relay en vivo.
- Ver la app con los ojos en la tablet: tamaños, teclado, rotación.

## Publicación
- La 0.9.20 (v32) está en vivo. `latest.json` apunta a `CajitaRD-0.9.20.apk`.
- El hash sha256 del APK descargado coincide: `b8e35c95…0ce6`.
- La firma del APK es la misma de siempre.
