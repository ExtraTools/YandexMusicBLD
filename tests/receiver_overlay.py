"""Use only ephemeral public test certificates. No endpoint is contacted."""
import base64
from pathlib import Path
import sys
import tempfile
import unittest
import subprocess
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from server import install
from tools import diagnostics_pair


class Overlay(unittest.TestCase):
    def test_exact_installer_output_and_windows_line_endings(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            ip = '93.184.216.34'
            install.make_cert(ip, root)
            code = install.pairing(ip, root)
            source, out = root/'pair.txt', root/'diagnostics.xml'
            for ending in ('', '\n', '\r\n'):
                source.write_text(code+ending, encoding='ascii')
                diagnostics_pair.write_overlay(source, out)
                self.assertEqual({'diagnostics_host':'', 'diagnostics_pair':code}, {
                    item.get('name'):item.text or '' for item in ET.parse(out).getroot()
                })
                self.assertNotIn('KEY', out.read_text().split('BLD1:')[0])

    def test_no_wrong_receiver_or_unvalidated_data(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            ip = '93.184.216.34'
            install.make_cert(ip, root)
            code = install.pairing(ip, root)
            prefix, encoded = code.rsplit(':', 1)
            der = base64.b64decode(encoded)
            def changed(data):
                return (prefix+':').encode()+base64.b64encode(data)
            bad = [b'', b'X'*8195, b'\xff', (root/'server.key').read_bytes(), (root/'server.crt').read_bytes(),
                   changed(der+b'x'), changed(der[:-1]+bytes([der[-1]^1])), (code+'\n'+code).encode(),
                   code.replace('BLD1:', 'BLD2:').encode(), (code+'!').encode()]
            bad += [code.replace(ip, other).encode() for other in
                    ('93.184.216.35', '10.0.0.2', '127.0.0.1', '224.0.0.1', ip+':8443')]
            for raw in bad:
                with self.assertRaises((ValueError, subprocess.CalledProcessError)):
                    diagnostics_pair.validate(raw)


if __name__ == '__main__':
    unittest.main()
