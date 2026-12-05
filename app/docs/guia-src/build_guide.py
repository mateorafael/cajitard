#!/usr/bin/env python3
"""Builds the single merged guide: guia-listo-pos.html -> ../guia-listo-pos.pdf + ../guia-indice.tsv.
Two passes: render, find each section's page with pdftotext, write page numbers into the TOC, render again."""
import re, subprocess, os, html, sys
import cf_section
D = os.path.dirname(os.path.abspath(__file__)); os.chdir(D)
src = open("guia-dgii.html", encoding="utf-8").read()
css = src[:src.index("</style>")]
body = src[src.index("</style></head><body>") + len("</style></head><body>"):src.rindex("</body>")]
# drop the old cover (first <div class="cover">…</div></div>)
cs = body.index('<div class="cover">'); ce = body.index('</div></div>', cs) + len('</div></div>')
body = body[:cs] + body[ce:]

def st(n, title, ver, hac, img, cap="Pantalla real de CajitaRD (datos de ejemplo)"):
    return (f'<div class="st"><div class="hd"><div class="n">{n}</div><h3>{title}</h3></div><div class="vh"><div class="ver"><b class="t">Lo que vas a ver</b>{ver}</div>'
            f'<div class="hac"><b class="t">Lo que tienes que hacer</b>{hac}</div></div><figure class="s"><img src="v8/{img}"><figcaption>{cap}</figcaption></figure></div>\n')

# --- Etapa 4 · 4: putting the certificate into the app (new 13-step wizard) ---
cert_new = (st("A", "Abre el asistente DGII", "Arriba sale <b>Facturas DGII: falta configurar</b>. En Opciones, el cuadro <b>DGII</b> dice “Falta”.", "Toca <b>Configurar</b> arriba, o <b>Opciones → DGII</b>.", "v8-menu.png")
 + st("B", "Paso 6: ¿Cómo vas a firmar tus facturas?", "Dos opciones grandes.", "Toca <b>Firmo yo (certificado propio)</b> y luego <b>Seguir</b>.", "05-firma.png")
 + st("C", "Paso 7: Busca tu firma digital", "Un botón para escoger el archivo que termina en <b>.p12</b>.", "Tócalo, abre <b>Descargas</b> y toca tu archivo.", "06-archivo.png")
 + st("D", "Paso 8: Escribe la contraseña de tu firma", "Un cuadro para la contraseña.", "Escríbela igualita y toca <b>Seguir</b>. Si sale un error, mira la tabla de abajo.", "07-clave.png"))
a = body.index('<div class="st"><div class="hd"><div class="n">A</div>'); b = body.index('<div class="st"><div class="hd"><div class="n">C</div>'); b = body.index('</div>\n', body.index('</figure>', b)) + len('</div>\n')
body = body[:a] + cert_new + body[b:]

# --- Etapa 8: all 13 wizard steps ---
W = [("1", "Hola", "La bienvenida: <i>Vamos a conectar tu negocio con la DGII</i>.", "Toca <b>¡Vamos a empezar!</b>. Puedes seguir vendiendo mientras tanto.", "00-hola.png"),
 ("2", "El nombre de tu negocio", "<i>¿Cómo se llama tu negocio?</i>", "Escríbelo tal como sale en tu RNC.", "01-nombre.png"),
 ("3", "Tu RNC o cédula", "Un cuadro para el número.", "Escribe 9 números (RNC) u 11 (cédula). Si falta un número, la app te avisa.", "02-rnc.png"),
 ("4", "Dirección y teléfono", "<i>¿Dónde queda y cuál es el teléfono?</i>", "La <b>dirección es obligatoria</b> (sale en tus facturas). El teléfono es opcional.", "03-contacto.png"),
 ("5", "¿Cobras ITBIS?", "Sí o No.", "Escoge lo que te corresponde. Si no sabes, pregúntale a tu contador.", "04-itbis.png"),
 ("6", "¿Cómo vas a firmar?", "<b>Firmo yo</b> o <b>Uso un proveedor certificado</b>.", "Escoge una. Si usas proveedor, la app salta los pasos del archivo.", "05-firma.png"),
 ("7", "Tu firma digital (.p12)", "El botón para escoger el archivo.", "Escoge tu archivo .p12.", "06-archivo.png"),
 ("8", "La contraseña", "Un cuadro para la contraseña.", "Escríbela y toca <b>Seguir</b>.", "07-clave.png"),
 ("9", "Tus números de factura", "Tipos <b>E31</b> (crédito fiscal), <b>E32</b> (consumo), <b>E34</b> (nota de crédito).", "Copia lo que te dio la DGII: <b>Desde</b>, <b>Hasta</b> y la <b>Fecha de vencimiento</b>. Para E31 la fecha es obligatoria.", "08-numeros.png"),
 ("10", "¿Practicar o de verdad?", "<b>Pruebas</b>, <b>Certificación</b> y <b>Producción</b>.", "Empieza en <b>Pruebas</b>. Las direcciones de la DGII ya vienen puestas; no tienes que copiar nada.", "09-ambiente.png"),
 ("11", "Recibir facturas", "Tu buzón de Cloudflare y sus tres direcciones para la DGII.", "Si el buzón no está en verde, toca <b>Configurar Cloudflare</b> (Etapa 5). Cuando esté en verde y hayas puesto las direcciones en la DGII, toca <b>Ya las puse en la DGII</b>.", "10-recibir.png"),
 ("12", "Probemos la conexión", "Un botón para mandar un saludo a la DGII.", "Tócalo. Si sale bien, sigue.", "11-probar.png"),
 ("13", "¡Todo listo!", "El resumen de todo.", "Si algo falta, tócalo para completarlo.", "12-todo-listo.png")]
wiz = "".join(st(n, t, v, h, i) for n, t, v, h, i in W)
a = body.index('<div class="st"><div class="hd"><div class="n">8.1</div>'); b = body.index('<div class="chk"><h4>✔ Lista de esta etapa: CajitaRD')
body = body[:a] + wiz + body[b:]
body = body.replace("<li>Rangos copiados igualito</li>", "<li>Dirección puesta</li><li>Rangos copiados igualito, con fecha de vencimiento</li>")
body = re.sub(r"En el paso 4: <b>Producción</b>", "En el paso 10 (<i>¿Practicar o de verdad?</i>): <b>Producción</b>", body)
body = body.replace("Las direcciones marcadas <b>NO VERIFICADO</b> cópialas solo de documentos de la DGII.", "")
body = body.replace("<li>Ambiente correcto</li>", "<li>Ambiente correcto</li><li>Buzón de Cloudflare en verde (paso 11)</li>")
# --- Etapa 5: Configura Cloudflare (the business's own e-CF inbox) ---
k = body.index('<h1 class="sec pb">Etapa 6 · Portal de Certificación')
body = body[:k] + cf_section.section() + body[k:]

# --- Part 1: using the app (v8) ---
p1 = '''
<h1 class="sec pb" data-toc="Parte 1 · Usar CajitaRD">Parte 1 · Usar CajitaRD</h1>
<div class="box need"><h2>Lo que necesitas</h2><ul class="check">
<li>☐ Una tableta o celular Android</li><li>☐ El archivo de la app (<b>listo-pos-release.apk</b>)</li>
<li>☐ Tus productos con su precio</li><li>☐ Una impresora Bluetooth de recibos (si quieres imprimir)</li>
<li>☐ Para las facturas DGII: tu RNC y tu certificado digital (o un proveedor). Eso es la Parte 2.</li></ul></div>
<div class="tip"><b>Tranquilo:</b> puedes vender desde el primer día. La parte de la DGII la haces después.</div>
<div class="step"><div class="num">1</div><h2>Instala la app</h2></div>
<ol><li>Pasa el archivo <b>listo-pos-release.apk</b> a tu tableta (WhatsApp, correo o cable).</li><li>Tócalo para abrirlo.</li>
<li>Si Android te avisa, toca <b>Ajustes</b> y activa <b>Permitir de esta fuente</b>.</li><li>Vuelve atrás y toca <b>Instalar</b>.</li></ol>
<div class="tip"><b>¿Ya tenías la app?</b> Instala encima. Tus ventas y productos se quedan.</div>
<div class="step"><div class="num">2</div><h2>La pantalla de inicio</h2></div>
<ol><li>Arriba ves el logo, el aviso <span class="btn w">Facturas DGII: falta configurar</span> (es normal), <b>EN</b> para inglés y <span class="btn">Opciones</span>.</li>
<li>A la derecha está la <b>Venta actual</b> y el botón verde <span class="btn g">COBRAR</span>.</li>
<li>La primera vez salen dos botones: <span class="btn">Agrega tu primer producto</span> y <span class="btn" style="background:#F2A33A;color:#16212B">Agrega tu primer tipo de producto</span>.</li></ol>
<img class="shot" src="v8/v8-inicio-vacio.png">
<div class="step pb"><div class="num">3</div><h2>Tipos de producto (carpetas)</h2></div>
<p>Un <b>tipo de producto</b> es como una carpeta: por ejemplo «Bebidas» o «Comida». Adentro pones sus productos.</p>
<ol><li>Toca el botón naranja <span class="btn" style="background:#F2A33A;color:#16212B">+</span> y escoge <b>Agregar tipo de producto</b>.</li>
<li>Escribe el nombre, escoge un dibujito y toca <span class="btn">Crear y abrir</span>.</li>
<li>Para entrar a una carpeta, tócala. Para salir, toca <b>Volver</b> o <b>Todo</b>. Para cambiarle el nombre, toca <b>Cambiar</b>.</li></ol>
<img class="shot" src="v8/v8-mas-elegir.png">
<div class="step pb"><div class="num">4</div><h2>Agrega tus productos con foto</h2></div>
<ol><li>Toca <span class="btn" style="background:#F2A33A;color:#16212B">+</span> → <b>Agregar producto</b>. Dentro de una carpeta, toca <b>Agregar producto aquí</b> y se guarda en esa carpeta.</li>
<li>Toca <span class="btn">Tomar foto</span> o <span class="btn">Escoger foto</span>.</li>
<li>Escribe el <b>Nombre</b> y el <b>Precio</b>. Toca <span class="btn g">Guardar</span>.</li></ol>
<img class="shot" src="v8/v8-carpeta.png">
<div class="tip"><b>El precio que pones es sin ITBIS.</b> En el carrito, cada producto tiene tres botones en fila: <b>18%</b>, <b>16%</b> (canasta básica) o <b>Exento</b>. Escoge uno en cada producto; hasta que todos tengan su tasa, <b>COBRAR</b> no se activa. El ITBIS sale separado por tasa en el recibo. <b>10% Propina legal</b> es para toda la venta y suma el 10%, si lo usas.</div>
<div class="tip"><b>¿Quieres cambiar o borrar un producto?</b> <b>Opciones → Editar productos</b>.</div>
<div class="step pb"><div class="num">5</div><h2>Haz una venta</h2></div>
<ol><li>Toca la foto del producto. Cada toque suma uno. ¿Algo sin producto? Toca <b>Otro monto</b>.</li>
<li>Toca <span class="btn g">COBRAR</span> y escoge: <b>Efectivo</b>, <b>Tarjeta</b>, <b>Transferencia</b> o <b>Crédito</b>.</li>
<li>En efectivo, toca lo que te dieron (<b>Exacto</b>, 500, 1,000 o 2,000). La <b>Devuelta</b> sale grande.</li>
<li>Con tarjeta o transferencia puedes anotar la <b>referencia</b> del voucher o del banco. Es opcional.</li>
<li>¿Paga con dos métodos? Toca <b>Más opciones</b>, escoge el primer método (el que sea), escribe en <b>Monto de esta parte</b> cuánto paga con ese y toca <b>Pagar una parte con este método</b>. Luego cobra el resto con el otro.</li>
<li>Toca <span class="btn g">Cobrar</span> para terminar.</li></ol>
<img class="shot" src="v8/3-cobrar.png">
<div class="step pb"><div class="num">6</div><h2>El cuadre de caja</h2></div>
<p>Puedes vender sin abrir la caja. El cuadre es opcional. Ve a <b>Opciones → Cuadre de caja</b>. Son 3 pasos:</p>
<ol><li><b>Abrir caja con</b>: escribe con cuánto efectivo empiezas y toca <span class="btn">OK</span>. Si te equivocaste, toca <b>Corregir</b>.</li>
<li><b>Ventas en el día</b>: ahí ves cuánto has vendido hoy, sin la propina (igual que en <b>Reportes</b>). Si cobras propina, sale aparte junto con el <b>total cobrado con propina</b> y cómo te pagaron: efectivo, tarjeta o transferencia. Si hubo <b>devoluciones</b>, sale una línea roja: tócala y ves a qué hora fue, qué se había vendido, qué se devolvió y cuánto dinero se devolvió.</li>
<li><b>Cerrar caja</b>: cuenta el efectivo, escríbelo y toca <span class="btn">Cerrar caja</span>. La app te dice si <b>cuadra perfecto</b>, si <b>sobra</b> o si <b>falta</b>.</li></ol>
<img class="shot" src="v8/cuadre.png">
<div class="tip"><b>Debe haber</b> = lo que abriste + lo que vendiste en efectivo − lo que devolviste en efectivo. Después de cerrar puedes <b>imprimir</b> o <b>compartir</b> el resumen.</div>
<div class="step"><div class="num">7</div><h2>Conecta la impresora</h2></div>
<ol><li>Prende la impresora y emparéjala en <b>Ajustes de Android → Bluetooth</b>.</li>
<li>En la app: <b>Opciones → Impresora</b>. Acepta el permiso de Bluetooth.</li>
<li>Toca tu impresora, escoge el <b>Papel</b> y toca <span class="btn">Imprimir prueba</span>.</li></ol>
<div class="step pb"><div class="num">8</div><h2>Opciones</h2></div>
<img class="shot" src="v8/v8-menu.png">
<ul class="check"><li><b>Editar productos</b>: cambia, ordena o borra productos y carpetas.</li><li><b>Cuadre de caja</b>: abrir, ver las ventas del día y cerrar.</li>
<li><b>Facturas</b>: las que tú emites. <b>Facturas recibidas</b>: las que te mandan tus suplidores, que llegan solas a tu buzón de Cloudflare.</li><li><b>Cloudflare (recibir facturas)</b>: tu buzón para recibirlas (Parte 2, Etapa 5).</li><li><b>Ventas</b> y <b>Reportes</b>: lo que has vendido.</li>
<li><b>Impresora</b>, <b>DGII</b> (el asistente de la Parte 2) y <b>Ajustes</b>.</li><li><b>Ayuda con configuración</b>: esta misma guía, dentro de la app y sin internet.</li></ul>
<div class="step pb"><div class="num">9</div><h2>Ver tus facturas</h2></div>
<ol><li><b>Opciones → Facturas</b>. Escoge las fechas y, si quieres, el estado: <span class="btn g">Aceptada</span> <span class="btn" style="background:#9A5B00">Pendiente</span> <span class="btn" style="background:#B42318">Rechazada</span>.</li>
<li>Busca por e-NCF, RNC del cliente o monto. Toca una factura para ver el detalle, <b>Reimprimir</b>, <b>Reintentar envío</b> o <b>Ver QR</b>.</li>
<li>Para tu contador: <span class="btn w">PDF</span> o <span class="btn w">Excel</span>.</li></ol>
<img class="shot" src="v8/4-facturas.png" style="width:88%;display:block;margin:6px auto">
<div class="tip"><b>¿Una rechazada?</b> No se reenvía igual: confirma con la DGII o tu contador qué hacer.</div>
<div class="tip"><b>¿Sin internet?</b> Sigue vendiendo. Las facturas se guardan y se mandan solas cuando vuelva (la DGII da hasta 72 horas). El recibo dice que se emitió en contingencia.</div>
<div class="step pb"><div class="num">10</div><h2>Las facturas que te mandan tus suplidores</h2></div>
<p>Las facturas electrónicas que te mandan tus suplidores llegan solas a CajitaRD, a través de tu buzón de Cloudflare. El buzón le contesta a la DGII por ti, aunque tu tableta esté apagada.</p>
<ol>
<li>Configura tu buzón una sola vez: <b>Opciones → Cloudflare (recibir facturas)</b>. Son 7 pasos y te toma unos 10 minutos (Parte 2, Etapa 5).</li>
<li>Abre <b>Opciones → Facturas recibidas</b>. Ahí ves cada factura con el suplidor, la fecha y el monto, y el total del mes.</li>
<li>Toca <b>Buscar nuevas</b> para bajarlas ahora mismo; CajitaRD también las baja solo.</li>
<li>Toca una factura para ver el detalle o <b>Compartir el XML</b> con tu contador.</li>
</ol>
<img class="shot" src="cf/recibidas-lista.png">
<div class="tip"><b>¿Sale «Falta configurar tu buzón de Cloudflare»?</b> Toca <b>Configurar Cloudflare</b> y sigue los pasos. Si en la pantalla de ventas sale <b>Tu buzón de facturas no responde</b>, toca <b>Revisar</b>.</div>
<h1 class="sec pb" data-toc="Parte 2 · Facturación electrónica DGII">Parte 2 · Facturación electrónica DGII, paso a paso</h1>
<p class="lead">Cómo hacerte emisor electrónico tú mismo, directo con la DGII, y dejar tu caja lista.</p>
'''
# Mark the stage headings for the TOC
def mark(m):
    txt = re.sub("<[^>]+>", "", m.group(2)).strip()
    return f'<h1 class="sec{m.group(1)}" data-toc="{html.escape(txt)}">{m.group(2)}</h1>'
body = re.sub(r'<h1 class="sec( pb)?">(.*?)</h1>', mark, body)

extra_src = '''<h2 style="color:#0B524C">Documentos técnicos usados por la app</h2><ul class="small">
<li>Formato Comprobante Fiscal Electrónico (e-CF) y esquemas XSD oficiales (e-CF 31/32/33/34, RFCE, ARECF, ACECF, ANECF, Semilla), dgii.gov.do</li>
<li>Decreto 587-24, Reglamento de Facturación Electrónica, Art. 40 (contingencia, 72 horas)</li></ul>'''
body = body.replace('<div class="tip"><b>Recuerda:</b> las pantallas de la DGII pueden cambiar.', extra_src + '<div class="tip"><b>Recuerda:</b> las pantallas de la DGII pueden cambiar.')

cover = '''<div class="cover"><img src="cajitard.svg"><div><span class="logo">CajitaRD</span><h1>Guía completa</h1>
<p>Usar la app y conectarla con la DGII. Versión 0.9 · diciembre 2026</p></div></div>
<div class="tip"><b>Importante.</b> Esta guía no es asesoría legal ni de impuestos. Lo que pasa fuera de la app: <b>confirma con la DGII o tu contador</b>.</div>'''
extra_css = cf_section.CSS + '''
img.shot{width:auto;max-width:100%;max-height:330px;display:block;margin:8px auto}
.toc{list-style:none;padding:0;margin:8px 0}.toc li{display:flex;font-size:13pt;margin:7px 0;break-inside:avoid}
.toc li span.t{flex:none;max-width:85%}.toc li span.d{flex:1;border-bottom:2px dotted #9FB8B4;margin:0 6px 5px}.toc li b{color:#0B524C}
.toc li.part{font-weight:800;color:#0B524C;font-size:14pt;margin-top:14px}'''

def build(pages):
    full = p1 + body
    ent = re.findall(r'data-toc="([^"]+)"', full)
    items = "".join(f'<li class="{"part" if e.startswith("Parte") else ""}"><span class="t">{e}</span><span class="d"></span><b>{pages.get(html.unescape(e), "")}</b></li>' for e in ent)
    toc = f'<h1 class="sec" style="margin-top:14px">Contenido</h1><ul class="toc">{items}</ul>'
    return css + extra_css + "</style></head><body>" + cover + toc + full + "</body></html>", [html.unescape(e) for e in ent]

def render(h):
    open("guia-listo-pos.html", "w", encoding="utf-8").write(h)
    out = os.path.abspath("../guia-listo-pos.pdf")
    subprocess.run(["google-chrome", "--headless=new", "--no-sandbox", "--disable-gpu", "--no-pdf-header-footer", f"--print-to-pdf={out}", "file://" + os.path.abspath("guia-listo-pos.html")], check=True, capture_output=True)
    return out

norm = lambda s: re.sub(r"\s+", " ", s).strip().lower()
pages = {e: "00" for e in build({})[1]}  # placeholder width so TOC length is stable between passes
for _ in range(3):
    h, ents = build(pages); out = render(h)
    n = int(re.search(r"Pages:\s+(\d+)", subprocess.run(["pdfinfo", out], capture_output=True, text=True).stdout).group(1))
    texts = [norm(subprocess.run(["pdftotext", "-f", str(i), "-l", str(i), out, "-"], capture_output=True, text=True).stdout) for i in range(1, n + 1)]
    new, start = {}, 2  # skip cover/TOC page
    for e in ents:
        key = norm(e)[:40]
        p = next((i + 1 for i in range(start - 1, n) if key in texts[i]), None)
        if p is None: sys.exit(f"heading not found in PDF: {e}")
        new[e] = p; start = p
    if new == pages: break
    pages = new
open("../guia-indice.tsv", "w", encoding="utf-8").write("1\tPortada y contenido\n" + "".join(f"{pages[e]}\t{e}\n" for e in ents))
print(n, "pages"); print(open("../guia-indice.tsv").read())
