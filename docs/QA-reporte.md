# Reporte QA — CajitaRD APK (Android)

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

## Preguntas para ti (no las cambié para no adivinar)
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
