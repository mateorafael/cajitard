"""Etapa 5 · Configura Cloudflare (tu buzón para recibir facturas). Real CajitaRD screens (cf/*.png, from CloudflareShotsTest)
plus drawn mock-ups of the Cloudflare pages. The drawings are labelled as drawings; they are not screenshots of Cloudflare."""
import os
from PIL import Image, ImageChops
D = os.path.dirname(os.path.abspath(__file__))

SRC = os.path.abspath(os.path.join(D, "..", "..", "..", "screens", "cloudflare"))   # written by CloudflareShotsTest
def sync():
    """Copies the fresh CloudflareShotsTest screens into cf/, trimming the empty space below the content."""
    if not os.path.isdir(SRC): return
    os.makedirs(os.path.join(D, "cf"), exist_ok=True)
    for f in sorted(os.listdir(SRC)):
        if not f.endswith(".png"): continue
        im = Image.open(os.path.join(SRC, f)).convert("RGB"); w, h = im.size
        bg = im.getpixel((w - 3, h - 3)); box = ImageChops.difference(im, Image.new("RGB", im.size, bg)).convert("L").point(lambda v: 255 if v > 14 else 0).getbbox()
        bottom = min(h, (box[3] if box else h) + 60)
        im = im.crop((0, 0, w, bottom)); im = im.resize((1024, round(bottom * 1024 / w)), Image.LANCZOS) if w > 1024 else im
        im.quantize(colors=192, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE).save(os.path.join(D, "cf", f), optimize=True)

def parts(name, maxh=99999):
    """Splits a tall phone/tablet screenshot into readable pieces at blank rows. Returns relative paths."""
    src = os.path.join(D, "cf", name + ".png"); im = Image.open(src).convert("RGB"); w, h = im.size
    if h <= maxh + 250: return [f"cf/{name}.png"]
    bg = im.getpixel((w - 3, h - 3)); g = ImageChops.difference(im, Image.new("RGB", im.size, bg)).convert("L")
    rows = [max(g.crop((0, y, w, y + 1)).getdata()) < 14 for y in range(h)]
    out, top, k = [], 0, 0
    os.makedirs(os.path.join(D, "cf", "p"), exist_ok=True)
    while h - top > maxh + 250:
        cut = next((y for y in range(top + maxh, top + int(maxh * 0.55), -1) if rows[y] and rows[y - 1]), top + maxh)
        p = f"cf/p/{name}-{k}.png"; im.crop((0, top, w, cut)).save(os.path.join(D, p), optimize=True); out.append(p); top, k = cut, k + 1
    p = f"cf/p/{name}-{k}.png"; im.crop((0, top, w, h)).save(os.path.join(D, p), optimize=True); out.append(p)
    return out

REAL = "Pantalla real de CajitaRD (datos de ejemplo)"
DRAW = "Dibujo hecho para esta guía para que sepas dónde tocar. La página de Cloudflare puede verse un poco distinta."
def shots(name, cap=REAL, maxh=99999):
    ps = parts(name, maxh)
    return "".join(f'<figure class="cfs"><img src="{p}"><figcaption>{cap}{" (" + str(i + 1) + " de " + str(len(ps)) + ")" if len(ps) > 1 else ""}</figcaption></figure>' for i, p in enumerate(ps))

# ---------- drawing helpers ----------
def tap(n): return f'<i class="tap">{n}</i>'
def field(label, value, n=None, wide=True): return f'<div class="mf{" hl" if n else ""}"><small>{label}</small><span>{value}</span>{tap(n) if n else ""}</div>'
def button(text, n=None, kind="o"): return f'<div class="mrow"><span class="mb {kind}{" hl" if n else ""}">{text}</span>{tap(n) if n else ""}</div>'
def mock(url, inner, cap=DRAW, title="Cloudflare"):
    return (f'<figure class="mock"><div class="mframe"><div class="mbar"><i></i><i></i><i></i><span>🔒 {url}</span></div>'
            f'<div class="mhead">{title}</div><div class="mbody">{inner}</div></div><figcaption>{cap}</figcaption></figure>')
def perm(a, b, c, n): return f'<div class="mperm hl"><span>{a} ▾</span><span>{b} ▾</span><span>{c} ▾</span>{tap(n)}</div>'

def st(n, title, ver, hac, figs):
    return (f'<div class="cfst"><div class="hd"><div class="n">{n}</div><h3>{title}</h3></div><div class="vh"><div class="ver"><b class="t">Lo que vas a ver</b>{ver}</div>'
            f'<div class="hac"><b class="t">Lo que tienes que hacer</b>{hac}</div></div>{figs}</div>\n')

CSS = '''
.cfst{margin:14px 0 20px}.cfst .hd{display:flex;gap:12px;align-items:center;margin-bottom:6px;break-after:avoid}
.cfst .n{flex:none;min-width:44px;height:44px;border-radius:22px;background:#F38020;color:#fff;font-weight:800;font-size:15pt;display:flex;align-items:center;justify-content:center;padding:0 8px}
.cfst h3{margin:0;font-size:16pt;color:#0B524C}.cfst .vh{break-inside:avoid;break-after:avoid}
figure.cfs{break-inside:avoid;margin:8px 0 0}figure.cfs img{width:auto;max-width:100%;max-height:560px;display:block;margin:0 auto;border:2px solid #E6E8E3;border-radius:12px}
.cfgrid figure.cfs img{max-height:480px}
figure.mock{break-inside:avoid;margin:10px auto 0;max-width:92%}
.mframe{border:2px solid #C9CED3;border-radius:12px;background:#fff;text-align:left;overflow:hidden;box-shadow:0 2px 6px rgba(0,0,0,.08)}
.mbar{background:#EEF0F2;padding:6px 10px;display:flex;gap:6px;align-items:center;font-size:10pt;color:#44505B}
.mbar i{width:10px;height:10px;border-radius:50%;background:#C9CED3;display:inline-block}.mbar span{margin-left:8px;background:#fff;border-radius:8px;padding:2px 10px;flex:1}
.mhead{font-weight:800;font-size:12pt;padding:8px 14px;border-bottom:1px solid #E6E8E3;color:#333}
.mbody{padding:10px 14px;font-size:11pt}
.mf{position:relative;border:1.5px solid #C9CED3;border-radius:8px;padding:4px 10px;margin:7px 34px 7px 0}.mf small{display:block;color:#66707A;font-size:9pt}.mf span{font-family:monospace;font-size:11pt}
.hl{outline:3px solid #F38020;outline-offset:1px}
.mrow{display:flex;align-items:center;gap:8px;margin:8px 0}
.mb{display:inline-block;border-radius:8px;padding:5px 14px;font-weight:700;font-size:11pt}.mb.o{background:#F38020;color:#fff}.mb.b{background:#2F6FDE;color:#fff}.mb.w{background:#fff;color:#2F6FDE;border:1.5px solid #2F6FDE}
.tap{display:inline-flex;align-items:center;justify-content:center;width:24px;height:24px;border-radius:50%;background:#16212B;color:#fff;font-style:normal;font-weight:800;font-size:11pt;flex:none}
.mf .tap,.mperm .tap{position:absolute;right:-32px;top:50%;margin-top:-12px}
.mperm{position:relative;display:flex;gap:6px;margin:7px 34px 7px 0;border-radius:8px;padding:3px}.mperm span{flex:1;border:1.5px solid #C9CED3;border-radius:8px;padding:4px 8px;font-size:10.5pt;background:#fff}
.mlist div{display:flex;justify-content:space-between;align-items:center;border-bottom:1px solid #EEF0F2;padding:6px 0}.mlist div.hl{padding:6px 8px;border-radius:8px}
.mnote{color:#66707A;font-size:9.5pt;margin:4px 0}
.mmail{border:1.5px solid #C9CED3;border-radius:8px;padding:8px 10px;margin:6px 0}
.cfgrid{display:grid;grid-template-columns:1fr 1fr;gap:8px}
'''

def section():
    sync()
    tok = "•" * 26
    h = '<h1 class="sec pb">Etapa 5 · Configura Cloudflare (tu buzón para recibir facturas)</h1>\n'
    h += ('<p class="lead">La DGII pide que todo el que factura electrónico también <b>reciba</b> las facturas electrónicas que le mandan sus suplidores. '
          'Para eso CajitaRD te instala un <b>buzón</b> en una cuenta <b>gratis</b> de Cloudflare a tu nombre. El buzón está prendido las 24 horas, aunque tu tableta esté apagada: '
          'recibe cada factura, le contesta a la DGII con un acuse de recibo firmado con tu firma digital y la guarda hasta que CajitaRD la baja a tu tableta.</p>\n')
    h += ('<div class="need6"><div><span>📧</span><b>Un correo</b><p>Uno que puedas abrir ahora mismo.</p></div><div><span>🔏</span><b>Tu firma digital</b><p>El mismo archivo .p12 y su clave (Etapa 4).</p></div>'
          '<div><span>📶</span><b>Internet</b><p>En la tableta, mientras lo configuras.</p></div><div><span>⏱️</span><b>Unos 10 minutos</b><p>Sin pagar nada: el plan Free alcanza de sobra.</p></div></div>\n')
    h += ('<div class="tip"><b>Hazlo antes del Portal de Certificación (Etapa 6).</b> Ahí la DGII te pide tres direcciones de internet: <b>recepción</b>, <b>aprobación comercial</b> y <b>autenticación</b>. '
          'Al final de esta etapa CajitaRD te las da listas para copiar. La configuración de la DGII en CajitaRD no se completa hasta que Cloudflare esté en verde.</div>\n')
    h += ('<div class="tl tlw"><div>1. Abre Cloudflare en CajitaRD</div><b>›</b><div class="a">2. Crea la cuenta</div><b>›</b><div class="a">3. Verifica tu correo</div><b>›</b><div class="a">4. Crea la llave</div><b>›</b>'
          '<div>5. Pégala en CajitaRD</div><b>›</b><div>6. Tu dirección workers.dev</div><b>›</b><div>7. Instala el buzón</div><b>›</b><div>8. Prueba en verde</div><b>›</b><div>9. Direcciones a la DGII</div></div>'
          '<p class="small">Los cuadros naranja pasan en la página de Cloudflare; los verdes, dentro de CajitaRD. En cada paso de la app tienes <b>¿Qué es esto?</b> y <b>Necesito ayuda</b>, y si sales a medias, CajitaRD te deja en el mismo paso cuando vuelvas.</p>\n')

    h += st("5.1", "Abre Cloudflare en CajitaRD", "En <b>Opciones</b> hay un cuadro nuevo: <b>Cloudflare (recibir facturas)</b>. Mientras falte, dice <b>Falta</b>.",
            "Toca <b>Opciones → Cloudflare (recibir facturas)</b>. Lee la primera pantalla y toca <b>¡Vamos a empezar!</b>. También llegas desde <b>Configurar DGII</b>, en el paso <b>Recibir facturas</b>.",
            shots("menu-opciones") + shots("01-por-que"))
    h += st("5.2", "Si te trabas: ¿Qué es esto? y Necesito ayuda", "Dos botones debajo del título de cada paso.",
            "<b>¿Qué es esto?</b> te lo explica fácil. <b>Necesito ayuda</b> te dice qué hacer si algo sale mal, te recuerda que tu avance está guardado y te abre esta guía.",
            '<div class="cfgrid">' + shots("01c-que-es-esto") + shots("01b-necesito-ayuda") + '</div>')
    h += st("5.3", "Crea tu cuenta gratis de Cloudflare", "En CajitaRD, el paso 2 con el botón naranja <b>Abrir Cloudflare</b>. Se abre la página para crear la cuenta.",
            "<ol><li>Toca <b>Abrir Cloudflare</b>.</li><li>Escribe tu correo ①.</li><li>Crea una contraseña ② y anótala en un lugar seguro. <b>Es tuya: CajitaRD nunca te la va a pedir.</b></li>"
            "<li>Toca <b>Sign up</b> ③. Si sale una casilla de «no soy un robot», márcala.</li></ol>Si sale <i>This email is already in use</i>, ya tienes cuenta: toca <b>Log in</b> y entra.",
            mock("dash.cloudflare.com/sign-up", '<b>Create an account</b>' + field("Email", "tu@correo.com", 1) + field("Password", "••••••••••", 2) + button("Sign up", 3)
                 + '<p class="mnote">Already have an account? <u>Log in</u></p>') + shots("02-crear-cuenta"))
    h += st("5.4", "Verifica tu correo", "Un correo de Cloudflare que dice <b>Verify your email address</b>.",
            "<ol><li>Abre tu correo y toca el mensaje de Cloudflare ①. Si no está, búscalo en <b>Spam</b> o <b>Promociones</b>.</li><li>Toca el botón <b>Verify email</b> ②.</li>"
            "<li>Si Cloudflare te pregunta qué quieres hacer, puedes saltarlo. Si te ofrece planes, quédate en <b>Free</b>. <b>No pongas tarjeta.</b></li><li>Vuelve a CajitaRD y toca <b>Ya tengo mi cuenta</b>.</li></ol>",
            mock("Tu correo · Bandeja de entrada", '<div class="mlist"><div class="hl"><span><b>Cloudflare</b> · Verify your email address</span>' + tap(1) + '</div><div><span>Otro correo</span><span></span></div></div>'
                 + '<div class="mmail"><b>Verify your email address</b><p class="mnote">Click the button below to verify your email.</p>' + button("Verify email", 2) + '</div>', title="Correo"))
    h += st("5.5", "Abre la página de llaves (API Tokens)", "En CajitaRD, el paso 3 con el botón <b>Abrir la página de llaves</b>. Se abre <b>My Profile → API Tokens</b>.",
            "Toca <b>Abrir la página de llaves</b>, entra con tu cuenta si te lo pide y toca <b>Create Token</b> ①.",
            mock("dash.cloudflare.com/profile/api-tokens", '<p class="mnote">My Profile › <b>API Tokens</b></p><b>API Tokens</b><p class="mnote">Manage access and permissions for your accounts, sites, and products</p>'
                 + button("Create Token", 1, "b")) + shots("03-crear-llave"))
    h += st("5.6", "Escoge «Custom token»", "Una lista de modelos de llaves (templates).",
            "Baja hasta el final, donde dice <b>Custom token · Create Custom Token</b>, y toca <b>Get started</b> ②. No uses los modelos de arriba.",
            mock("dash.cloudflare.com/profile/api-tokens/create", '<b>Create API Token</b><div class="mlist"><div><span>API token templates…</span><span class="mb w">Use template</span></div>'
                 '<div><span>…</span><span class="mb w">Use template</span></div><div class="hl"><span><b>Custom token</b><br><small>Create Custom Token</small></span><span style="display:flex;gap:8px;align-items:center"><span class="mb b">Get started</span>' + tap(2) + '</span></div></div>'))
    h += st("5.7", "Ponle nombre y los 3 permisos", "Un formulario: <b>Token name</b>, <b>Permissions</b> y <b>Account Resources</b>.",
            "<ol><li>En <b>Token name</b> escribe <b>CajitaRD</b> ③.</li><li>En <b>Permissions</b>, primera fila: <b>Account · Workers Scripts · Edit</b> ④.</li>"
            "<li>Toca <b>+ Add more</b> y pon la segunda fila: <b>Account · Workers KV Storage · Edit</b> ⑤.</li><li>Toca <b>+ Add more</b> otra vez: <b>Account · Account Settings · Read</b> ⑥.</li>"
            "<li>En <b>Account Resources</b> deja <b>Include</b> y escoge tu cuenta ⑦.</li><li>Toca <b>Continue to summary</b> ⑧.</li></ol>"
            "Cada fila tiene tres casillas: la primera dice <b>Account</b>, la segunda el permiso y la tercera <b>Edit</b> o <b>Read</b>. No agregues más permisos.",
            mock("dash.cloudflare.com/profile/api-tokens/create", '<b>Create Custom Token</b>' + field("Token name", "CajitaRD", 3) + '<p class="mnote"><b>Permissions</b></p>'
                 + perm("Account", "Workers Scripts", "Edit", 4) + perm("Account", "Workers KV Storage", "Edit", 5) + perm("Account", "Account Settings", "Read", 6)
                 + '<p class="mnote">+ Add more</p><p class="mnote"><b>Account Resources</b></p><div class="mperm hl"><span>Include ▾</span><span>Tu cuenta ▾</span>' + tap(7) + '</div>'
                 + button("Continue to summary", 8, "b")))
    h += st("5.8", "Crea la llave y cópiala", "Un resumen y después tu llave: una línea larga de letras y números.",
            "<ol><li>Revisa que salgan los 3 permisos y toca <b>Create Token</b> ⑨.</li><li>Toca <b>Copy</b> ⑩ al lado de la llave.</li></ol>"
            "<b>Cloudflare la enseña una sola vez.</b> Si cerraste sin copiarla, crea otra igual. La llave solo deja instalar y cuidar tu buzón: no deja ver tu contraseña, ni pagar, ni tocar otras cosas de tu cuenta.",
            mock("dash.cloudflare.com/profile/api-tokens/create", '<b>CajitaRD API token summary</b><p class="mnote">Account · Workers Scripts · Edit<br>Account · Workers KV Storage · Edit<br>Account · Account Settings · Read</p>'
                 + button("Create Token", 9, "b") + '<hr style="border:none;border-top:1px solid #E6E8E3"><p class="mnote">Copy this token to access the Cloudflare API. For security, this will not be shown again.</p>'
                 + '<div class="mrow"><span class="mf" style="flex:1;margin:0"><span>' + tok + '</span></span><span class="mb w hl">Copy</span>' + tap(10) + '</div>'))
    h += st("5.9", "Pega la llave en CajitaRD", "En CajitaRD, el paso 4: una casilla <b>Pega tu llave (token)</b> y el botón <b>Conectar</b>.",
            "Vuelve a CajitaRD (toca <b>Ya copié la llave</b>). Mantén el dedo en la casilla, toca <b>Pegar</b> y luego <b>Conectar</b>. "
            "Sale en verde <b>Conectado a la cuenta …</b>. La llave se guarda cifrada en tu tableta.",
            shots("04-conectar") + shots("04c-conectado"))
    h += st("5.10", "Escoge tu dirección workers.dev", "Si tu cuenta todavía no tiene dirección, CajitaRD te pide un <b>Nombre</b>.",
            "Escribe el nombre de tu negocio sin espacios (por ejemplo <b>colmado-ejemplo</b>) y toca <b>Crear mi dirección</b>. Tu buzón queda en "
            "<b>https://cajitard-ecf.colmado-ejemplo.workers.dev</b>. Si el nombre ya lo tiene otra persona, prueba con otro, por ejemplo con tu RNC al final. "
            "Si ya habías escogido uno en Cloudflare, CajitaRD lo usa y este paso no sale.",
            shots("04b-escoger-direccion"))
    h += st("5.11", "Instala tu buzón (CajitaRD lo hace solo)", "En CajitaRD, el paso 5: escoger tu firma y su clave.",
            "<ol><li>Toca <b>Elegir archivo .p12</b> y escoge tu firma (la misma de la Etapa 4).</li><li>Escribe la clave de tu firma.</li><li>Toca <b>Instalar mi buzón</b> y espera los tres ✓: "
            "<b>Almacenamiento del buzón</b>, <b>Buzón y firma (cifrada)</b> y <b>Dirección en internet</b>.</li></ol>"
            "Tu firma se guarda cifrada como secreto en <b>tu</b> cuenta de Cloudflare, para que el buzón firme los acuses de recibo. La clave se usa solo en ese momento y no se guarda. Si se queda en un paso, revisa el internet y toca <b>Instalar otra vez</b>: no se duplica nada.",
            shots("05-instalar") + shots("05b-instalado"))
    h += st("5.12", "Prueba tu buzón: tiene que salir en verde", "En CajitaRD, el paso 6: el botón <b>Probar mi buzón</b>.",
            "Tócalo. CajitaRD le manda a tu buzón, por internet, lo mismo que le mandaría la DGII y revisa cada respuesta: en línea, autenticación, acuse firmado con tu firma, "
            "aprobación comercial y conexión privada con tu tableta. Cuando todo tiene ✓ sale <b>Tu buzón está listo y en línea</b>. "
            "Una dirección nueva puede tardar uno o dos minutos en prender: CajitaRD vuelve a probar sola.",
            shots("06-prueba-verde"))
    h += st("5.13", "¿Salió una ✕?", "<b>Algo no está bien todavía</b> y la lista con lo que falló.",
            "Toca <b>Necesito ayuda</b>. Si falla <i>firmado con tu firma</i>, vuelve atrás e instala otra vez con tu .p12. Si falla <i>en línea</i> después de 3 minutos, revisa el internet. Después toca <b>Probar mi buzón</b> otra vez.",
            shots("06b-prueba-falla"))
    h += st("5.14", "Copia tus direcciones para la DGII", "En CajitaRD, el paso 7: <b>Tus direcciones para la DGII</b>, con botones <b>Pruebas</b>, <b>Certificación</b> y <b>Producción</b>.",
            "Escoge el ambiente en el que estás con la DGII y toca <b>Copiar</b> al lado de cada dirección: <b>Recepción</b>, <b>Aprobación comercial</b> y <b>Autenticación</b>. "
            "Cada ambiente tiene las suyas; todas llegan al mismo buzón.",
            shots("07-direcciones-dgii"))
    cu = "https://cajitard-ecf.colmado-ejemplo.workers.dev/certecf/fe/"; pu = "https://cajitard-ecf.colmado-ejemplo.workers.dev/ecf/fe/"
    h += st("5.15", "Pégalas en la DGII, paso a paso", "En el paso 7 de CajitaRD, debajo de las direcciones: <b>Paso a paso: dónde pegarlas en la DGII</b>, con tres casos (A, B y C). Cada dirección dice en qué casilla de la DGII va.",
            "<b>A. Si te estás certificando (Portal de Certificación, postulación):</b><ol><li>Entra al <b>Portal de Certificación de Facturación Electrónica</b> con tu usuario y clave.</li>"
            "<li>En la opción <b>Emisor Electrónico</b>, toca <b>Crear Postulación</b>.</li><li>En el formulario, baja a la sección <b>Datos del software a utilizar</b>.</li>"
            "<li>En CajitaRD toca <b>Certificación</b>. Copia <b>Recepción</b> y pégala en <b>URL Recepción</b> ①.</li><li>Copia <b>Aprobación comercial</b> y pégala en <b>URL Aprobación</b> ②.</li>"
            "<li>Copia <b>Autenticación</b> y pégala en <b>URL Autenticación</b> ③.</li><li>Toca <b>Generar archivo</b>, firma el XML y súbelo (Etapa 6, paso 6.3).</li>"
            "<li>Si tus direcciones cambian durante la certificación, ponlas otra vez en el paso <b>URL Servicio de Prueba</b> (paso 6.9).</li></ol>",
            mock("Portal de Certificación · Formulario de postulación", '<p class="mnote"><b>Datos del software a utilizar</b></p>' + field("URL Recepción", cu + "recepcion/api/ecf", 1)
                 + field("URL Aprobación", cu + "aprobacioncomercial/api/ecf", 2) + field("URL Autenticación", cu + "autenticacion/api/semilla", 3) + button("Generar archivo", None, "b"),
                 cap="Dibujo hecho para esta guía (no es una pantalla real de la DGII). Los nombres de las casillas son los del documento oficial de la DGII «Proceso de Certificación para ser Emisor Electrónico».", title="DGII")
            + shots("07d-donde-pegar"))
    h += st("5.16", "Al final de la certificación: URL Servicios Producción", "En el Portal de Certificación, el paso <b>URL Servicios Producción</b> (Etapa 6, paso 6.11).",
            "<ol><li>En CajitaRD toca <b>Producción</b>.</li><li>Pega <b>Autenticación</b>, <b>Recepción</b> y <b>Aprobación comercial</b>, cada una en su casilla.</li></ol>"
            "Según la DGII, estas direcciones pasan solas a tu Oficina Virtual (Directorio FE) cuando te autorizan.", "")
    h += st("5.17", "Si ya eres emisor electrónico: Oficina Virtual → Mantenimiento Directorio FE", "En la Oficina Virtual, el menú <b>Facturación Electrónica</b> con la opción <b>Mantenimiento Directorio FE</b>.",
            "<ol><li>Entra a <b>dgii.gov.do/ofv</b> con tu usuario y clave.</li><li>Abre <b>Facturación Electrónica → Mantenimiento Directorio FE</b>.</li>"
            "<li>En CajitaRD toca <b>Producción</b>. Copia <b>Recepción</b> y pégala en <b>URL Recepción e-CF</b> ①.</li><li>Copia <b>Aprobación comercial</b> y pégala en <b>URL Aprobación Comercial</b> ②.</li>"
            "<li><b>URL autenticación (Opcional)</b> ③ no es obligatoria: si quieres, pega ahí la de <b>Autenticación</b>.</li><li>Guarda los cambios.</li>"
            "<li>En CajitaRD, en <b>Configurar DGII → Recibir facturas</b>, toca <b>Ya las puse en la DGII</b>.</li></ol>",
            mock("Oficina Virtual · Facturación Electrónica · Mantenimiento Directorio FE", field("URL Recepción e-CF", pu + "recepcion/api/ecf", 1) + field("URL Aprobación Comercial", pu + "aprobacioncomercial/api/ecf", 2)
                 + field("URL autenticación (Opcional)", pu + "autenticacion/api/semilla", 3),
                 cap="Dibujo hecho para esta guía (no es una pantalla real de la DGII). Nombres de las casillas según el Informe Técnico e-CF y las Preguntas Frecuentes e-CF de la DGII.", title="DGII")
            + shots("07e-oficina-virtual") + shots("dgii-recibir-pendiente") + shots("dgii-recibir-direcciones"))
    h += st("5.18", "Si la DGII no acepta tu dirección workers.dev", "En el paso 7 de CajitaRD, el botón <b>¿La DGII no aceptó tu dirección workers.dev?</b>.",
            "Puedes usar tu propio dominio. Solo pagas el dominio, directo al registrador que tú escojas y al precio que él cobre; Cloudflare sigue en Free."
            "<ol><li>Compra un dominio, por ejemplo <b>tunegocio.com</b>.</li><li>En Cloudflare toca <b>Add a domain</b>, escribe tu dominio, escoge <b>Free</b> y cambia los nameservers en tu registrador como te diga Cloudflare.</li>"
            "<li>Abre <b>Workers &amp; Pages → cajitard-ecf → Settings → Domains &amp; Routes → + Add → Custom domain</b> ①② y escribe <b>ecf.tunegocio.com</b> ③.</li>"
            "<li>En CajitaRD escribe esa dirección y toca <b>Usar este dominio</b>. CajitaRD la prueba y cambia tus direcciones. Ponlas otra vez en la DGII.</li></ol>",
            mock("dash.cloudflare.com · Workers & Pages · cajitard-ecf", '<p class="mnote">Workers &amp; Pages › <b>cajitard-ecf</b> › Settings</p>'
                 + '<div class="mlist"><div class="hl"><span><b>Domains &amp; Routes</b></span><span style="display:flex;gap:8px;align-items:center"><span class="mb w">+ Add</span>' + tap(1) + '</span></div></div>'
                 + button("Custom domain", 2, "w") + field("Domain", "ecf.tunegocio.com", 3) + button("Add domain", None, "b")) + shots("07b-dominio-propio"))
    h += st("5.19", "Tu buzón se cuida solo, y te avisa", "Si el buzón deja de contestar, en la pantalla de ventas sale <b>Tu buzón de facturas no responde</b> y el cuadro de Opciones dice <b>No responde</b>.",
            "Toca <b>Revisar</b>. CajitaRD revisa el buzón cada 10 minutos y cada vez que abres la app. Desde el paso 7 puedes tocar <b>Revisar ahora</b>.",
            shots("ventas-alerta-buzon") + shots("07c-buzon-no-responde"))
    h += st("5.20", "Tus facturas recibidas", "En <b>Opciones → Facturas recibidas</b>: las facturas que te mandaron tus suplidores, con el total del mes.",
            "No tienes que hacer nada: el buzón le contesta a la DGII por ti. Toca <b>Buscar nuevas</b> para bajarlas ahora; CajitaRD también las baja solo. Toca una para ver el detalle o <b>Compartir el XML</b> con tu contador. "
            "Se guardan en tu tableta por 10 años y CajitaRD las borra del buzón de Cloudflare cuando ya las tiene.",
            shots("recibidas-lista") + shots("recibidas-detalle"))
    h += ('<div class="chk"><h4>✔ Lista de esta etapa: Cloudflare</h4><ul><li>Tengo mi cuenta de Cloudflare (plan Free) y verifiqué el correo</li><li>Creé la llave CajitaRD con los 3 permisos y la pegué en CajitaRD</li>'
          '<li>Instalé el buzón con mi .p12</li><li>La prueba salió en verde</li><li>Copié las direcciones del ambiente correcto</li></ul></div>\n')
    return h
