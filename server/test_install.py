"""Non-privileged tests. No changes to nginx, systemd or the package manager."""
import base64
import os
from pathlib import Path
import shutil
import ssl
import tempfile
import unittest
from unittest import mock

from . import install


class Installer(unittest.TestCase):
    def test_fresh_nginx_no_default_site(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work) / 'nginx'
            default = root / 'sites-enabled/default'
            install.guard_fresh_nginx(root)
            self.assertTrue(default.is_file())
            self.assertTrue(all(line.startswith('#') for line in default.read_text().splitlines()))
            default.write_text('existing-site')
            install.guard_fresh_nginx(root)
            self.assertEqual('existing-site', default.read_text())
            default.unlink()
            install.guard_fresh_nginx(root)
            self.assertFalse(default.exists())

    def test_every_service_must_be_active(self):
        with mock.patch.object(install, 'run') as command:
            install.check_services()
            self.assertEqual(command.call_args_list, [
                mock.call('systemctl', 'is-active', '--quiet', service)
                for service in ('bld-diagnostics.service', 'bld-diagnostics-clean.timer', 'nginx')
            ])
            command.side_effect = [None, OSError('inactive timer')]
            with self.assertRaises(OSError):
                install.check_services()

    def test_ip_selection_and_host_validation(self):
        for value in ('0.0.0.0','127.0.0.1','10.0.0.2','192.0.0.9','192.168.3.4','192.88.99.1',
                      '198.18.0.1','198.51.100.4','100.64.13.4','::1','169.254.1.1','8.8.8.8:8443',
                      '8.8.8.8;','024.1.1.1','2130706433','8.8.8.8\n','225.1.1.1','240.0.0.2'):
            self.assertFalse(install.public_ip(value), value)
        with mock.patch.dict(os.environ, {'SSH_CONNECTION':'1.1.1.1 3333 8.8.8.8 22'}):
            self.assertEqual('8.8.8.8',install.detect())
        with mock.patch.dict(os.environ, {'SSH_CONNECTION':''}), mock.patch.object(install,'run') as command:
            command.return_value='10.1.1.2 1.1.1.1'
            self.assertEqual('1.1.1.1',install.detect())
            for value in ('192.168.1.3','1.1.1.1 8.8.8.8'):
                command.return_value=value
                with self.assertRaises(ValueError):
                    install.detect()

    @unittest.skipUnless(shutil.which('openssl'),'OpenSSL not installed')
    def test_pair_is_only_public_certificate_and_ip(self):
        with tempfile.TemporaryDirectory() as work:
            folder=Path(work)
            install.make_cert('127.0.0.1',folder)
            self.assertEqual((folder/'server.key').stat().st_mode & 0o777,0o600)
            code=install.pairing('127.0.0.1',folder)
            self.assertEqual(code.split(':')[:2],['BLD1','127.0.0.1'])
            self.assertEqual(base64.b64decode(code.split(':')[2],validate=True),
                             ssl.PEM_cert_to_DER_cert((folder/'server.crt').read_text()))
            with self.assertRaises(ValueError):
                install.make_cert('127.0.0.1',folder)
            with self.assertRaises(ValueError):
                install.pairing('127.0.0.2',folder)
            self.assertEqual(install.pairing('127.0.0.1',folder), code)

    def test_nginx_bounds_and_private_data(self):
        config=install.nginx_config('127.0.0.1')
        for rule in ('listen 8443 ssl default_server;', 'client_max_body_size 100000000;',
                     'proxy_pass_request_headers off;', 'proxy_pass http://127.0.0.1:8765;',
                     'location = /v1/diagnostics', 'access_log off;', 'limit_conn bld_total 2;'):
            self.assertIn(rule,config)
        self.assertNotIn('/var/lib/bld-diagnostics',config)
        with self.assertRaises(ValueError):
            install.nginx_config('8.8.8.8; include /tmp/file')

    def test_atomic_install_does_not_follow_links(self):
        with tempfile.TemporaryDirectory() as work:
            destination=Path(work)/'target'
            alias=Path(work)/'alias'
            install.write(destination,b'first',0o600)
            alias.symlink_to(destination)
            with self.assertRaises(ValueError):
                install.write(alias,b'replaced')
            self.assertEqual(destination.read_bytes(),b'first')
            install.write(destination,b'second',0o600)
            self.assertEqual(destination.read_bytes(),b'second')
            self.assertEqual(destination.stat().st_mode&0o777,0o600)

    def test_nginx_rollback(self):
        with tempfile.TemporaryDirectory() as work:
            site=Path(work)/'test.conf'
            with mock.patch.object(install,'SITE',site), mock.patch.object(install,'run',side_effect=OSError):
                with self.assertRaises(OSError):
                    install.enable('error')
                self.assertFalse(site.exists())
                site.write_text('before')
                with self.assertRaises(OSError):
                    install.enable('error')
                self.assertEqual(site.read_text(),'before')

    def test_failed_probe_rolls_back_running_site(self):
        with tempfile.TemporaryDirectory() as work:
            site = Path(work)/'test.conf'
            probe = mock.Mock(side_effect=ValueError('bad receiver'))
            with mock.patch.object(install, 'SITE', site), mock.patch.object(install, 'run') as command:
                for before in (None, 'previous configuration'):
                    if before is not None:
                        site.write_text(before)
                    with self.assertRaisesRegex(ValueError, 'bad receiver'):
                        install.enable('test', probe)
                    self.assertEqual(before, site.read_text() if site.exists() else None)
                    self.assertEqual(command.call_args_list[-2:], [
                        mock.call('nginx', '-t'), mock.call('systemctl', 'reload', 'nginx')
                    ])
