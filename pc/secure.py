"""The encrypted home connection.

This PC makes its own certificate on the first run. Phones don't trust it because of who signed it, but
because they remember its fingerprint from the day they were paired, and refuse any other.

A connection starts like this, inside TLS (both random numbers are 32 bytes, the phone commits to its own first,
so somebody in the middle can't try numbers until the short codes happen to match):

  phone  auth    v=2, kid (which phone), commit = sha256(phone's number), device, mode
  PC     nonce   its number, known: is this phone paired
  phone  reveal  its number
  paired:   PC and phone each prove that they know the shared key, for exactly this certificate. The key itself,
            and the token it comes from, never leave the phone.
  new:      both show the same six digits, the person compares them and says yes on both, and only then
            does the phone hand over its keys.

The pointer uses UDP. Each connection gets its own key for that, sent over TLS; every packet is encrypted,
authenticated, and accepted once.
"""
import datetime
import hashlib
import hmac
import json
import os
import secrets
import ssl
import struct

try:
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    AVAILABLE = True
except Exception:  # pragma: no cover
    AVAILABLE = False


# ---------------------------------------------------------------- the certificate

def _make(cert_path, key_path):
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "PC Ultimate Controller")])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
            .serial_number(x509.random_serial_number()).not_valid_before(now - datetime.timedelta(days=2))
            .not_valid_after(now + datetime.timedelta(days=365 * 50))
            .add_extension(x509.SubjectAlternativeName([x509.DNSName("pc-ultimate-controller")]), False)
            .sign(key, hashes.SHA256()))
    # the key first: a half finished pair is made again
    fd = os.open(key_path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    with open(cert_path, "wb") as f:
        f.write(cert.public_bytes(serialization.Encoding.PEM))


def identity(folder):
    """(TLS context, fingerprint as hex). The same ones every time, made on the first run."""
    cert_path, key_path = os.path.join(folder, "tls_cert.pem"), os.path.join(folder, "tls_key.pem")

    def load():
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.minimum_version = ssl.TLSVersion.TLSv1_2
        ctx.load_cert_chain(cert_path, key_path)
        with open(cert_path) as f:
            return ctx, hashlib.sha256(ssl.PEM_cert_to_DER_cert(f.read())).hexdigest()

    try:
        return load()
    except (OSError, ssl.SSLError, ValueError):
        _make(cert_path, key_path)
        return load()


# ---------------------------------------------------------------- who is there

def _sha(*parts):
    return hashlib.sha256(b"|".join(p.encode() if isinstance(p, str) else p for p in parts)).hexdigest()


def key_id(token_hash):
    """Tells the PC which phone this is, without anything that lets somebody in."""
    return _sha("puc-id", token_hash)


def lan_key(token):
    return _sha("puc-lan", token)


def code(fingerprint, phone, pc):
    """The six digits both sides show."""
    n = int(_sha("puc-code", fingerprint, phone, pc)[:15], 16) % 1_000_000
    return f"{n // 1000:03d} {n % 1000:03d}"


def proof(who, key, fingerprint, phone, pc):
    return hmac.new(bytes.fromhex(key), "|".join(("puc-" + who, fingerprint, phone, pc)).encode(), hashlib.sha256).hexdigest()


def offer_proof(key, room, offer):
    """From outside home: a paired phone signs its offer, so the relay in between never sees anything that lets somebody in."""
    return hmac.new(bytes.fromhex(key), f"puc-offer|{room}|{offer}".encode(), hashlib.sha256).hexdigest()


def answer_proof(key, offer, answer):
    """And the PC signs its answer: the phone knows the relay didn't put itself in the middle."""
    return hmac.new(bytes.fromhex(key), f"puc-answer|{offer}|{answer}".encode(), hashlib.sha256).hexdigest()


def _hex(v, size=64):
    v = str(v or "")
    return v if len(v) == size and all(c in "0123456789abcdef" for c in v) else ""


async def greet(ws, first, fingerprint, find, ask, add, remember):
    """The start of a connection, on the PC. Returns "" or why not.

    find(kid) -> the paired phone (a dict with "token", maybe "lan") or None; ask(code) -> "" when the person at the PC
    said yes, else the reason (async); add(token hash, lan key) and remember(phone, lan key) keep what the phone sent."""
    async def read(kind):
        m = json.loads(await ws.recv())
        if not isinstance(m, dict) or m.get("t") != kind:
            raise ValueError("unexpected answer")
        return m

    if first.get("t") != "auth" or first.get("v") != 2:
        return "bad_request"
    commit = _hex(first.get("commit"))
    if not commit:
        return "bad_request"
    phone = find(_hex(first.get("kid")))
    mine = secrets.token_hex(32)
    key = (phone.get("lan") or phone.get("token")) if phone else ""
    await ws.send(json.dumps({"t": "nonce", "n": mine, "known": phone is not None, "key": "lan" if phone and phone.get("lan") else "token"}))
    theirs = _hex((await read("reveal")).get("n"))
    if not theirs or hashlib.sha256(bytes.fromhex(theirs)).hexdigest() != commit:
        return "bad_request"
    if phone:
        await ws.send(json.dumps({"t": "prove", "p": proof("pc", key, fingerprint, theirs, mine)}))
        m = await read("prove")
        if not hmac.compare_digest(_hex(m.get("p")), proof("phone", key, fingerprint, theirs, mine)):
            return "not_paired"
        if not phone.get("lan") and _hex(m.get("lan")):
            remember(phone, m["lan"])
        return ""
    if first.get("mode"):
        return "not_paired"  # only the main connection asks for pairing
    await ws.send(json.dumps({"t": "pair_code"}))
    why = await ask(code(fingerprint, theirs, mine))
    if why:
        return why
    await ws.send(json.dumps({"t": "pair_yes"}))
    m = await read("pair")
    token, lan = _hex(m.get("token")), _hex(m.get("lan"))
    if not token or not lan:
        return "bad_request"
    add(token, lan)
    return ""


# ---------------------------------------------------------------- the pointer's packets

HEAD = struct.Struct(">BIQ")  # 2, connection, counter
WINDOW = 256


class PointerKeys:
    """One key per connection. Packet: head, then AES-GCM over the text with the head as its extra data."""

    def __init__(self):
        self.open_ones = {}  # connection -> [AESGCM, highest counter, bits of the ones before it]

    def new(self):
        """(connection number, key as hex) for a phone that just connected."""
        while True:
            n = secrets.randbits(32)
            if n not in self.open_ones:
                break
        key = secrets.token_bytes(32)
        self.open_ones[n] = [AESGCM(key), 0, 0]
        return n, key.hex()

    def drop(self, n):
        self.open_ones.pop(n, None)

    def read(self, data):
        """The text of a packet, or None when it isn't from a connected phone, was changed, or came before."""
        if len(data) < HEAD.size + 17 or data[0] != 2:
            return None
        _, n, count = HEAD.unpack_from(data)
        s = self.open_ones.get(n)
        if s is None or count == 0:
            return None
        behind = s[1] - count
        if behind >= WINDOW or (behind >= 0 and s[2] >> behind & 1):
            return None
        try:
            text = s[0].decrypt(data[1:HEAD.size], data[HEAD.size:], data[:HEAD.size])
        except Exception:
            return None
        if behind < 0:
            s[1] = count
            s[2] = (s[2] << -behind | 1) & ((1 << WINDOW) - 1) if -behind < WINDOW else 1
        else:
            s[2] |= 1 << behind
        return text.decode("ascii", "replace")


def seal(key, n, count, text):
    """What a phone does with one movement (used by the tests)."""
    head = HEAD.pack(2, n, count)
    return head + AESGCM(bytes.fromhex(key)).encrypt(head[1:], text.encode("ascii"), head)
