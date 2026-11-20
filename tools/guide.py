from reportlab.lib.pagesizes import letter
from reportlab.platypus import SimpleDocTemplate, Paragraph, Spacer, ListFlowable
from reportlab.lib.styles import getSampleStyleSheet
st=getSampleStyleSheet(); H=lambda t:Paragraph(t,st['Heading2']); P=lambda t:Paragraph(t,st['BodyText'])
L=lambda xs:ListFlowable([P(x) for x in xs],bulletType='1')
doc=[Paragraph("CajitaRD — Guía de configuración DGII (e-CF)",st['Title']),
P("<b>Para el dueño del negocio.</b> Usted mismo hace esta configuración desde <b>Opciones → Configurar DGII</b>. Mientras no termine, el POS sigue vendiendo normalmente: las ventas quedan guardadas como <i>Pendiente de configuración</i> y se enviarán solas cuando termine."),
P("<b>Importante:</b> los detalles marcados <b>UNVERIFIED</b> (no verificados) deben confirmarse con la DGII o su proveedor. CajitaRD no trae certificados ni direcciones inventadas."),
H("Antes de empezar, tenga a mano"),
L(["RNC y razón social exactamente como aparecen en la DGII.","Su certificado digital (.p12/.pfx) y su contraseña, emitido por una entidad certificadora autorizada por INDOTEL — o, si usa un proveedor de facturación electrónica, la URL y clave API que le dio el proveedor.","Los rangos de e-NCF autorizados por la DGII (tipo, desde, hasta, fecha de vencimiento).","Las direcciones (URL) de los servicios DGII de su ambiente, tal como aparecen en la documentación oficial de la DGII (UNVERIFIED)."]),
H("Paso 1 — Datos del negocio"),P("Escriba RNC, razón social, dirección y si es contribuyente de ITBIS."),
H("Paso 2 — Certificado o proveedor"),
P("<b>Directo:</b> toque <i>Importar certificado</i>, elija el archivo .p12 y escriba la contraseña. La llave se guarda en el Android Keystore del equipo; no se copia a ningún otro lugar. <b>Proveedor:</b> escriba la URL y la clave API del proveedor (se guarda cifrada). <b>Demo:</b> solo para practicar; nada se envía y no tiene validez fiscal."),
H("Paso 3 — Rangos de e-NCF"),P("Agregue cada rango autorizado: tipo 32 (consumo), 31 (crédito fiscal), 34 (nota de crédito). La app avisa si un rango se solapa, está al 90% o vence en menos de 30 días."),
H("Paso 4 — Ambiente y direcciones"),P("Elija Pruebas (TESTECF), Certificación (CERTECF) o Producción (ECF). Revise cada URL contra la documentación oficial de la DGII; solo la de recepción viene sugerida y está marcada UNVERIFIED. La app nunca usa un servicio cuya URL usted no haya llenado."),
H("Paso 5 — Probar conexión"),P("Toque <i>Probar conexión</i>. Si todo sale bien, las ventas pendientes se firman y se envían automáticamente. Si falla, la pantalla le dice qué paso falló."),
H("Después"),L(["<b>Opciones → Cola e-CF</b> muestra cuántos comprobantes están pendientes, enviados, aceptados o rechazados, con botón Reintentar.","Sin internet, la app reintenta sola con espera progresiva. El plazo de contingencia (72 h) está marcado UNVERIFIED.","Las devoluciones generan nota de crédito (tipo 34) que referencia la factura original."]),
H("Preguntas frecuentes"),P("También en <b>Opciones → Ayuda</b> dentro de la app."),
]
SimpleDocTemplate("guia-configuracion-dgii.pdf",pagesize=letter,title="Guía de configuración DGII").build(doc)
