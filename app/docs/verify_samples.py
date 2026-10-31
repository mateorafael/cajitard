import sys, glob, os, xmlsec, re
from lxml import etree
d=sys.argv[1]; X='/workspace/listo-pos/app/app/src/test/resources/xsd/'
m={'E31':'e31','E32':'e32','E33':'e33','E34':'e34','RFCE32':'rfce32','ARECF':'arecf','Semilla':'semilla'}
ok=True
for f in sorted(glob.glob(d+'/*.xml')):
    n=os.path.basename(f)[:-4]; doc=etree.parse(f); root=doc.getroot()
    sig=xmlsec.tree.find_node(root, xmlsec.constants.NodeSignature)
    ctx=xmlsec.SignatureContext()
    cert=sig.find('.//{http://www.w3.org/2000/09/xmldsig#}X509Certificate').text
    pem='-----BEGIN CERTIFICATE-----\n'+cert.strip()+'\n-----END CERTIFICATE-----\n'
    ctx.key=xmlsec.Key.from_memory(pem.encode(), xmlsec.constants.KeyDataFormatCertPem)
    try: ctx.verify(sig); s='OK'
    except Exception as e: s='FAIL '+str(e); ok=False
    xs=open(X+m[n]+'.xsd',encoding='utf-8-sig').read().replace('(?:','(').replace('name=" ','name="')
    schema=etree.XMLSchema(etree.fromstring(xs.encode()))
    v=schema.validate(doc); ok&=v
    # tamper check
    t=etree.fromstring(etree.tostring(root)); el=t.find('.//MontoTotal') if t.find('.//MontoTotal') is not None else t.find('.//eNCF') if t.find('.//eNCF') is not None else t.find('.//valor')
    el.text=el.text+'9'; sg=xmlsec.tree.find_node(t, xmlsec.constants.NodeSignature); c2=xmlsec.SignatureContext(); c2.key=ctx.key
    try: c2.verify(sg); tam='NOT DETECTED'; ok=False
    except Exception: tam='detected'
    print(f'{n:8} xmlsec={s}  libxml2-xsd={"valid" if v else schema.error_log}  tamper={tam}')
print('ALL OK' if ok else 'PROBLEMS'); sys.exit(0 if ok else 1)
