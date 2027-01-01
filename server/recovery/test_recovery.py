"""Offline recovery tests. Every simulated system path is below a fresh private directory."""
import base64
import gzip
import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path
import select
import secrets
import shutil
import ssl
import subprocess
import sys
import tarfile
import tempfile
import unittest

spec = importlib.util.spec_from_file_location('rescue', Path(__file__).with_name('bld_recovery.py'))
bld = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bld)
SERVER = Path(__file__).resolve().parents[1]

IP = '192.0.2.5'
TAG = 'v0.2.0.1-build19'
ASSET = 'YandexMusicBLD-0.2.0.1-arm64-v8a.apk'
REPORT = '0123456789abcdef.txt.gz'
OLDER = '20270101T000000Z-000000000001'
NEWER = '20270102T000000Z-000000000002'


def put(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data if isinstance(data, bytes) else data.encode())


class Recovery(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory(prefix='test-bld-')
        self.addCleanup(work.cleanup)
        self.work = Path(work.name)
        self.root = self.work / 'fixture'
        self.archive = self.work / 'rescue.tar.gpg'
        self.dest = self.work / 'test'
        self.secret = secrets.token_hex(28).encode()
        tls = self.root / bld.TLS
        put(tls / 'receiver-ip', IP + '\n')
        subprocess.run(['/usr/bin/openssl', 'req', '-new', '-x509', '-newkey', 'ec', '-pkeyopt',
                        'ec_paramgen_curve:prime256v1', '-nodes', '-days', '1', '-subj', '/CN=' + IP,
                        '-addext', 'subjectAltName=IP:' + IP, '-keyout', str(tls / 'server.key'),
                        '-out', str(tls / 'server.crt')], stdout=subprocess.DEVNULL,
                       stderr=subprocess.DEVNULL, env=bld.ENV, check=True)
        der = ssl.PEM_cert_to_DER_cert((tls / 'server.crt').read_text())
        put(tls / 'pair.txt', 'BLD1:' + IP + ':' + base64.b64encode(der).decode() + '\n')
        put(self.root / bld.REPORTS / REPORT, gzip.compress(b'private diagnostic fixture'))
        put(self.root / bld.REPORTS / '.incoming-0123456789abcdef', 'partial')
        put(self.root / 'etc/systemd/system/bld-live.service', '[Service]\nDynamicUser=yes\n')
        put(self.root / 'var/lib/private/bld-live/feed.json', '{"enabled":false}')
        (self.root / bld.LIVE).symlink_to('private/bld-live')
        for other in ['etc/cloudflared/config.yml', 'var/lib/bld-mcp/key', 'etc/bld-diagnostics/tunnel.env',
                      'var/lib/private/bld-live/mcp-token', 'etc/systemd/system/bld-mcp.service']:
            put(self.root / other, 'must-be-excluded')
        source = None
        for snap in (OLDER, NEWER):
            base = self.root / bld.SNAPS / snap
            public = base / 'v1/updates'
            asset = public / 'files' / TAG / ASSET
            payload = b'APK-test-' * 20000
            if source:
                asset.parent.mkdir(parents=True)
                os.link(source, asset)
            else:
                put(asset, payload)
                source = asset
            entries = [{'tag_name': TAG, 'assets': [{'name': ASSET, 'size': len(payload),
                        'digest': 'sha256:' + hashlib.sha256(payload).hexdigest()}]}]
            put(public / 'releases.json', json.dumps(entries))
            put(public / 'announcement-v2.json', '{"enabled":true,"items":[]}')
            put(base / 'state.json', '{"local_news":true}')
        (self.root / bld.CURRENT).symlink_to('snapshots/' + NEWER)
        # Older snapshots lack the optional BLD Live file.
        put(self.root / bld.SNAPS / NEWER / 'news-source', 'local\n')

    def test_roundtrip(self):
        records = bld.backup(self.root, self.archive, self.secret)
        self.assertEqual(self.archive.stat().st_mode & 0o777, 0o600)
        self.assertNotIn(b'PRIVATE KEY', self.archive.read_bytes())
        self.assertEqual(bld.restore(self.archive, self.secret), records)
        self.assertEqual(bld.restore(self.archive, self.secret, self.dest), records)
        self.assertEqual(self.dest.stat().st_mode & 0o777, 0o700)
        self.assertEqual(os.readlink(self.dest / bld.CURRENT), 'snapshots/' + NEWER)
        for name in records:
            path = self.dest / name
            if path.is_file():
                self.assertEqual(path.read_bytes(), (self.root / name).read_bytes())
                self.assertNotIn(b'must-be-excluded', path.read_bytes())
        self.assertNotIn(bld.REPORTS + '/.incoming-0123456789abcdef', records)
        self.assertFalse((self.dest / bld.LIVE).is_symlink())
        self.assertIn(bld.LIVE + '/feed.json', records)
        files = [self.dest / bld.SNAPS / name / 'v1/updates/files' / TAG / ASSET for name in (OLDER, NEWER)]
        self.assertTrue(files[0].samefile(files[1]))
        self.assertLess(self.archive.stat().st_size, 2 * files[0].stat().st_size)
        self.assertEqual(gzip.decompress((self.dest / bld.REPORTS / REPORT).read_bytes()),
                         b'private diagnostic fixture')
        with self.assertRaises(bld.Failure):
            bld.backup(self.root, self.archive, self.secret)
        with self.assertRaises(bld.Failure):
            bld.restore(self.archive, self.secret, self.dest)

    def test_integrity(self):
        bld.backup(self.root, self.archive, self.secret)
        with self.assertRaises(bld.Failure):
            bld.restore(self.archive, secrets.token_hex(24).encode(), self.dest)
        data = bytearray(self.archive.read_bytes())
        data[len(data) // 2] ^= 1
        self.archive.write_bytes(data)
        with self.assertRaises(bld.Failure):
            bld.restore(self.archive, self.secret, self.dest)
        self.assertFalse(self.dest.exists())
        self.assertFalse(list(self.work.glob('.bld-*')))

    @unittest.skipUnless((SERVER / 'updates/bld_updates.py').is_file(), 'только из дерева проекта')
    def test_project_store(self):
        def module(path):
            spec = importlib.util.spec_from_file_location(path.stem, path)
            mod = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(mod)
            return mod

        updates = module(SERVER / 'updates/bld_updates.py')
        installer = module(SERVER / 'install.py')
        shutil.rmtree(self.root / bld.UPDATES)
        store = updates.Store(self.root / bld.UPDATES)
        with store.lock():
            store.update([], updates.EMPTY, False)
            with self.assertRaises(BlockingIOError):
                bld.inventory(self.root)
            store.update([], updates.EMPTY, True)
        put(self.root / 'etc/bld-updates.d/static.conf', updates.nginx_config(True))
        put(self.root / 'etc/nginx/conf.d/bld-diagnostics.conf',
            updates.config_site(installer.nginx_config(IP), IP))
        put(self.root / 'etc/systemd/system/bld-live.service', updates.LIVE_SERVICE)
        put(self.root / 'usr/local/sbin/bld-updates', (SERVER / 'updates/bld_updates.py').read_bytes())
        put(self.root / 'opt/bld-diagnostics/receive.py', (SERVER / 'receive.py').read_bytes())
        for unit in (SERVER / 'systemd').glob('bld-diagnostics*'):
            put(self.root / 'etc/systemd/system' / unit.name, unit.read_bytes())
        expected = bld.backup(self.root, self.archive, self.secret)
        self.assertTrue(bld.CONFIG <= expected.keys())
        bld.restore(self.archive, self.secret, self.dest)
        copy = updates.Store(self.dest / bld.UPDATES)
        with copy.lock():
            self.assertTrue(copy.inspect(copy.current(), True)[2]['local_news'])
            copy.rollback()
            self.assertFalse(copy.inspect(copy.current(), True)[2]['local_news'])
        self.assertTrue(installer.pairing(IP, self.dest / bld.TLS).startswith('BLD1:'))

    def test_terminal_only(self):
        shutil.rmtree(self.root / bld.UPDATES)
        (self.root / bld.LIVE).unlink()
        (self.root / bld.TLS / 'pair.txt').unlink()
        bld.backup(self.root, self.archive, self.secret)
        args = [sys.executable, '-I', '-B', bld.__file__, 'verify', str(self.archive)]
        p = subprocess.run(args, input=self.secret + b'\n', start_new_session=True,
                           capture_output=True, timeout=10)
        self.assertNotEqual(p.returncode, 0)
        self.assertTrue(self.secret not in p.stderr + p.stdout)
        pid, tty = os.forkpty()
        if not pid:
            os.execv(args[0], args)
        result = bytearray()
        try:
            while True:
                self.assertTrue(select.select([tty], [], [], 12)[0])
                try:
                    fragment = os.read(tty, 4096)
                except OSError:
                    break
                if not fragment:
                    break
                if b'GPG: ' not in result and b'GPG: ' in result + fragment:
                    os.write(tty, self.secret + b'\n')
                result.extend(fragment)
        finally:
            os.close(tty)
            code = os.waitpid(pid, 0)[1]
        self.assertTrue(self.secret not in result)
        self.assertEqual(code, 0)

    def test_intrusion(self):
        path = self.root / bld.SNAPS / NEWER / 'v1/updates/files' / TAG / ASSET
        os.link(path, self.root / 'elsewhere')
        with self.assertRaises(bld.Failure):
            bld.inventory(self.root)
        (self.root / 'elsewhere').unlink()
        put(self.root / 'etc/systemd/system/bld-live.service', '[Service]\nEnvironment=MCP_TOKEN=fake\n')
        with self.assertRaises(bld.Failure):
            bld.backup(self.root, self.archive, self.secret)
        self.assertFalse(self.archive.exists())

    def test_no_external_links(self):
        current = self.root / bld.CURRENT
        current.unlink()
        current.symlink_to('../../bld-mcp')
        with self.assertRaises(bld.Failure):
            bld.inventory(self.root)
        current.unlink()
        live = self.root / bld.LIVE
        live.unlink()
        live.symlink_to('/var/lib/private/bld-live')
        self.assertIn(bld.LIVE + '/feed.json', bld.inventory(self.root))
        live.unlink()
        live.symlink_to('private/other')
        with self.assertRaises(bld.Failure):
            bld.inventory(self.root)
        live.unlink()
        report = self.root / bld.REPORTS / REPORT
        report.unlink()
        report.symlink_to('../bld-mcp/key')
        with self.assertRaises(bld.Failure):
            bld.inventory(self.root)

    def test_bad_tar(self):
        for name, kind, link in [('../../escape', tarfile.REGTYPE, ''),
                                 ('etc/shadow', tarfile.REGTYPE, ''),
                                 (bld.CURRENT, tarfile.SYMTYPE, '/tmp'),
                                 (bld.REPORTS + '/' + REPORT, tarfile.LNKTYPE, 'etc/shadow'),
                                 (bld.REPORTS + '/' + REPORT, tarfile.FIFOTYPE, '')]:
            buf = io.BytesIO()
            with tarfile.open(fileobj=buf, mode='w') as archive:
                item = tarfile.TarInfo(name)
                item.type, item.linkname = kind, link
                archive.addfile(item)
            buf.seek(0)
            with self.assertRaises(bld.Failure):
                bld.unpack(buf)

    def test_bad_asset_and_tls(self):
        path = self.root / bld.SNAPS / OLDER / 'v1/updates/files' / TAG / ASSET
        path.write_bytes(b'wrong')
        buf = io.BytesIO()
        bld.pack(self.root, buf)
        buf.seek(0)
        with self.assertRaises(bld.Failure):
            bld.unpack(buf)
        put(self.root / bld.TLS / 'receiver-ip', '192.0.2.6')
        with self.assertRaises(bld.Failure):
            bld.backup(self.root, self.archive, self.secret)
        self.assertFalse(self.archive.exists())
        self.assertFalse(list(self.work.glob('.bld-*')))


if __name__ == '__main__':
    os.umask(0o077)
    unittest.main(verbosity=2)
