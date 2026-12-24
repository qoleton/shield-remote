"""A stand-in for the Shield. Uses the androidtvremote2 package's message definitions, so mistakes in ours show up."""
import datetime, hashlib, os, socket, ssl, sys, threading, time
from androidtvremote2 import polo_pb2 as polo, remotemessage_pb2 as rm
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID

d = sys.argv[1]
client = x509.load_der_x509_certificate(open(f'{d}/client.der', 'rb').read())
open(f'{d}/client.pem', 'wb').write(client.public_bytes(serialization.Encoding.PEM))
key = rsa.generate_private_key(65537, 2048)
name = x509.Name([x509.NameAttribute(NameOID.DN_QUALIFIER, 'fake/fake/Fake TV'), x509.NameAttribute(NameOID.COMMON_NAME, 'atvremote/fake')])
now = datetime.datetime.now(datetime.timezone.utc)
cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key()).serial_number(1)
        .not_valid_before(now - datetime.timedelta(days=1)).not_valid_after(now + datetime.timedelta(days=9)).sign(key, hashes.SHA256()))
open(f'{d}/server.pem', 'wb').write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
                                   + cert.public_bytes(serialization.Encoding.PEM))
ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
ctx.load_cert_chain(f'{d}/server.pem')
ctx.load_verify_locations(f'{d}/client.pem')
ctx.verify_mode = ssl.CERT_REQUIRED
log = open(f'{d}/tv.log', 'w', buffering=1)

def send(c, m):
    b = m.SerializeToString(); n = len(b); h = b''
    while n > 127: h += bytes([n & 127 | 128]); n >>= 7
    c.sendall(h + bytes([n]) + b)
def exact(c, n):
    b = b''
    while len(b) < n:
        x = c.recv(n - len(b))
        if not x: raise EOFError
        b += x
    return b
def recv(c, kind):
    n = s = 0
    while True:
        x = exact(c, 1)[0]; n |= (x & 127) << s; s += 7
        if x < 128: break
    m = kind(); m.ParseFromString(exact(c, n)); return m
def nums(k): n = k.public_key().public_numbers(); return [n.n, n.e]
def big(v): return v.to_bytes((v.bit_length() + 7) // 8, 'big')

def pairing(c):
    def reply(**k): send(c, polo.OuterMessage(protocol_version=2, status=200, **k))
    m = recv(c, polo.OuterMessage); assert m.pairing_request.service_name == 'atvremote'; log.write(f'pair {m.pairing_request.client_name}\n')
    reply(pairing_request_ack=polo.PairingRequestAck(server_name='fake'))
    m = recv(c, polo.OuterMessage); assert m.options.input_encodings[0].symbol_length == 6 and m.options.preferred_role == 1
    enc = polo.Options.Encoding(type=3, symbol_length=6)
    reply(options=polo.Options(output_encodings=[enc]))
    m = recv(c, polo.OuterMessage); assert m.configuration.client_role == 1 and m.configuration.encoding.type == 3
    nonce = os.urandom(2)
    want = hashlib.sha256(b''.join(map(big, nums(client) + nums(cert))) + nonce).digest()
    open(f'{d}/code.txt', 'w').write((want[:1] + nonce).hex().upper())
    reply(configuration_ack=polo.ConfigurationAck())
    m = recv(c, polo.OuterMessage); assert m.secret.secret == want, 'bad secret'
    reply(secret_ack=polo.SecretAck(secret=want)); log.write('paired\n')

def remote(c):
    def say(**k): send(c, rm.RemoteMessage(**k))
    say(remote_configure=rm.RemoteConfigure(code1=639, device_info=rm.RemoteDeviceInfo(model='SHIELD', vendor='NVIDIA')))
    log.write(f'features {recv(c, rm.RemoteMessage).remote_configure.code1}\n')
    say(remote_set_active=rm.RemoteSetActive(active=639)); recv(c, rm.RemoteMessage)
    say(remote_start=rm.RemoteStart(started=True))
    say(remote_set_volume_level=rm.RemoteSetVolumeLevel(player_model='SHIELD', volume_max=100, volume_level=40))
    say(remote_ime_key_inject=rm.RemoteImeKeyInject(app_info=rm.RemoteAppInfo(counter=7, app_package='com.spotify.tv.android'), text_field_status=rm.RemoteTextFieldStatus(counter_field=3)))
    def pings():
        try:
            while True: say(remote_ping_request=rm.RemotePingRequest(val1=300, val2=1)); time.sleep(2)
        except Exception: pass
    threading.Thread(target=pings, daemon=True).start()
    while True:
        m = recv(c, rm.RemoteMessage)
        if m.HasField('remote_ping_response'): assert m.remote_ping_response.val1 == 300; log.write('pong\n'); continue
        log.write(' '.join(str(m).split()) + '\n')
        if m.remote_key_inject.key_code == 26: return

def serve(port, fn):
    s = socket.socket(); s.bind(('127.0.0.1', port)); s.listen(5)
    while True:
        raw, _ = s.accept()
        def one(raw=raw):
            try:
                with ctx.wrap_socket(raw, server_side=True) as c: fn(c)
            except (EOFError, OSError) as e: log.write(f'closed {e!r}\n')
            except Exception as e: log.write(f'ERROR {e!r}\n')
        threading.Thread(target=one, daemon=True).start()
threading.Thread(target=serve, args=(16467, pairing), daemon=True).start()
serve(16466, remote)
