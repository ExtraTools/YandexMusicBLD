"""Verify the public VPS pairing file and generate an Android resource overlay."""
import argparse
import base64
import ipaddress
from pathlib import Path
import ssl
import subprocess
import tempfile
import xml.etree.ElementTree as ET


def openssl(*args, data=None):
    return subprocess.run(['openssl', *args], input=data, capture_output=True,
                          check=True, timeout=10).stdout


def validate(raw):
    if len(raw) > 8194:
        raise ValueError
    code = raw.decode('ascii').removesuffix('\n').removesuffix('\r')
    version, ip, encoded = code.split(':')
    addr = ipaddress.IPv4Address(ip)
    if (version != 'BLD1' or str(addr) != ip or not addr.is_global or addr.is_multicast
            or addr.is_reserved or ip.startswith(('192.0.0.', '192.88.99.'))):
        raise ValueError
    der = base64.b64decode(encoded, validate=True)
    if len(der) < 128 or len(code) > 8192 or base64.b64encode(der).decode('ascii') != encoded:
        raise ValueError
    if openssl('x509', '-inform', 'DER', '-outform', 'DER', data=der) != der:
        raise ValueError
    with tempfile.TemporaryDirectory() as work:
        path = Path(work)/'receiver.pem'
        path.write_text(ssl.DER_cert_to_PEM_cert(der), encoding='ascii')
        openssl('verify', '-trusted', str(path), '-check_ss_sig', '-purpose', 'sslserver',
                '-verify_ip', ip, str(path))
        public = openssl('x509', '-in', str(path), '-pubkey', '-noout')
        details = openssl('pkey', '-pubin', '-text', '-noout', data=public)
        constraints = openssl('x509', '-in', str(path), '-noout', '-ext', 'basicConstraints')
        if b'ASN1 OID: prime256v1' not in details.splitlines() or b'CA:FALSE' not in constraints:
            raise ValueError
    return code


def write_overlay(pair_file, output):
    with pair_file.open('rb') as source:
        code = validate(source.read(8195))
    resources = ET.Element('resources')
    ET.SubElement(resources, 'string', name='diagnostics_host', translatable='false')
    ET.SubElement(resources, 'string', name='diagnostics_pair', translatable='false').text = code
    ET.ElementTree(resources).write(output, encoding='utf-8', xml_declaration=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('pair_file', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    try:
        write_overlay(args.pair_file, args.output)
    except (OSError, ValueError, subprocess.SubprocessError):
        parser.exit(1, 'Проверьте файл pair.txt, срок сертификата и установку OpenSSL.\n')
