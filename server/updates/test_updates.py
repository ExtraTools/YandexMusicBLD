"""Offline checks. Optional BLD_NGINX=/path/to/nginx runs a loopback-only TLS test."""
import copy
import hashlib
import http.client
import io
import json
import os
from pathlib import Path
import shutil
import socket
import ssl
import subprocess
import tempfile
import time
import unittest
from unittest.mock import patch

import bld_updates as b


def fixture(code=17,desktop=False):
    ver = f'0.1.{code}'
    stem = f'YandexMusicBLD-{ver}'
    tag = f'v{ver}-build{code}'
    files = [stem+'-arm64-v8a.apk', f'YandexMusicBLD-{code-1}-to-{code}.ympatch']
    if desktop:
        files += [stem+'-Windows-x64-Setup.exe',stem+'-Windows-x64-Portable.zip',
                  stem+'-Linux-x86_64.tar.gz',f'yamusic-bld_{ver}-{code}_amd64.deb']
    assets = []
    for name in files:
        data = name.encode()
        assets.append(dict(name=name,size=len(data),digest='sha256:'+hashlib.sha256(data).hexdigest(),
                           browser_download_url=f'{b.GH}/download/{tag}/{name}',state='uploaded'))
    return dict(tag_name=tag,html_url=b.GH+'/tag/'+tag,draft=False,prerelease=False,body='Тест',assets=assets)


SITE = '''# Managed by BLD diagnostics
server {
    listen 8443 ssl default_server;
    server_name 127.0.0.1;
    ssl_certificate /etc/bld-diagnostics/server.crt;
    ssl_certificate_key /etc/bld-diagnostics/server.key;
    location = /v1/diagnostics {
        if ($request_method != POST) { return 405; }
        return 204;
    }
    location / { return 404; }
}
'''
FEED = dict(enabled=True,items=[dict(id='pc-1',kind='news',title='На ПК',action='windows',
                                    html='<p>Тест <a href="#updates">обновлений</a>.</p>')])


class Suite(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.work = Path(temp.name)
        self.store = b.Store(self.work/'store')
        lock = self.store.lock()
        lock.__enter__()
        self.addCleanup(lock.__exit__,None,None,None)
        self.source = self.work/'src'
        self.source.mkdir()
        self.meta = self.work/'release.json'
        self.news = self.work/'news.json'
        self.news.write_text(json.dumps(FEED))

    def stage(self,code=17,desktop=False):
        row = fixture(code,desktop)
        self.meta.write_text(json.dumps(row))
        for a in row['assets']:
            (self.source/a['name']).write_text(a['name'])
        return row

    def publish(self,code=17,desktop=False):
        self.stage(code,desktop)
        return self.store.publish(self.meta,self.source,self.news,desktop)

    def test_fix_tags_rank_and_keep_original_paths(self):
        for suffix,number in [('fix',1),('FiX1',1),('FIX2',2),('fix999',999)]:
            ver='0.2.1'+suffix
            self.assertEqual(b.version(ver), b.version('0.2.1.'+str(number)))
            self.assertNotEqual(b.version(ver), b.version('0.2.1f1'))
        for value in ('0.2.1fix0','0.2.1fix00','0.2.1fix1000','0.0.0fix','0.2.1.1fix','0.2.1fix/1'):
            with self.assertRaises(ValueError):
                b.version(value)
        row=self.stage(22,True)
        for a in row['assets']:
            name=a['name']
            (self.source/name).rename(self.source/name.replace('0.1.22','0.2.1FiX2'))
        self.meta.write_text(json.dumps(row).replace('0.1.22','0.2.1FiX2'))
        self.store.publish(self.meta,self.source,self.news,True)
        self.assertIn('v0.2.1FiX2-build22', (self.store.current()/b.PUBLIC/b.RELEASES).read_text())

    def test_full_install_on_managed_site(self):
        etc = self.work/'etc'
        etc.mkdir()
        (etc/'receiver-ip').write_text('127.0.0.1')
        (etc/'server.crt').write_text('test certificate')
        site, conf, cli = self.work/'nginx.conf',self.work/'include/static.conf',self.work/'bin'
        site.write_text(SITE)
        with patch.multiple(b,ETC=etc,SITE=site,CONF=conf,BIN=cli),patch.object(b,'run'),patch.object(b,'probe') as check:
            with patch('builtins.print'):
                b.install(self.store)
                a=self.publish()
                b.install(self.store)
            self.assertEqual(self.store.current(),a)
            self.assertEqual(2,check.call_count)
            self.assertEqual(check.call_args.args[2],(a/b.PUBLIC/b.RELEASES).read_bytes())
            self.assertEqual(cli.read_bytes(),Path(b.__file__).read_bytes())
            self.assertEqual(site.read_text().count(b.INCLUDE),1)
            self.assertEqual((etc/'server.crt').read_text(),'test certificate')
            (conf.parent/'unknown.conf').touch()
            with self.assertRaises(ValueError):
                b.install(self.store)

    def test_prevent_loss_of_desktop_assets(self):
        a=self.publish(desktop=True)
        with patch.object(b,'remote_json',return_value=[fixture(desktop=True)]), self.assertRaises(ValueError):
            self.store.sync(1)
        self.assertEqual(self.store.current(),a)
        with patch.object(b,'remote_json',return_value=b.EMPTY):
            self.store.pull_news()
        self.assertEqual(self.store.inspect(self.store.current(),True)[1],b.EMPTY)

    def test_compose_cli(self):
        target = self.work/'announcement-v2.json'
        args = ['bld-updates','compose','--id','new','--title','На ПК','--body','Доступно',
                '--output',str(target),'--action','windows','--platform','android',
                '--starts-at','2026-01-01T10:00:00Z','--expires-at','2027-01-01T10:00:00+03:00']
        def invoke(*more):
            with patch.object(b.sys,'argv',args+list(more)),patch('builtins.print'),patch.object(
                    b,'fetch',side_effect=AssertionError('network')),patch.object(
                    b.Store,'update',side_effect=AssertionError('publish')):
                b.main()
        invoke('--dry-run')
        self.assertFalse(target.exists())
        for params in [('--min-build','18','--max-build','17'),('--min-version','0.2.0','--max-version','0.1.0'),
                       ('--group','older'),('--group','older','--build','1'),
                       ('--group','exact','--build','5','--max-build','4')]:
            with self.assertRaises(ValueError):
                invoke(*params)
        invoke('--append',str(self.news),'--group','older','--build','18')
        rows=b.news(b.load(target,b.MAX_NEWS))['items']
        self.assertEqual(len(rows),2)
        self.assertEqual(rows[0]['max_build'],17)
        self.assertEqual(rows[0]['action'],'windows')
        with self.assertRaises(ValueError):
            invoke()
        target.unlink()
        target.symlink_to(self.news)
        with self.assertRaises(ValueError):
            invoke()

    def test_strict_release(self):
        row = fixture()
        b.release(row)
        for key,bad in [('draft',True),('prerelease',True),('tag_name','../../etc'),
                        ('html_url','https://github.com/x/y'),('assets',[])]:
            with self.assertRaises(ValueError):
                b.release({**row,key:bad})
        for key,bad in [('size',0),('size',True),('size',b.MAX_FILE+1),('digest','sha256:00'),
                        ('browser_download_url','https://github.com.example.com/x'),
                        ('name','../bld.apk'),('state','uploading')]:
            data = copy.deepcopy(row)
            data['assets'][0][key] = bad
            with self.assertRaises(ValueError):
                b.release(data)
        with self.assertRaises(ValueError):
            b.checked_rows([row,row])
        with self.assertRaises(ValueError):
            b.parse(b'{"x":true,"x":false}')

    def test_feed(self):
        self.assertEqual(FEED,b.news(FEED))
        b.news(dict(enabled=True,items=[dict(id='long',title='Тест',html='<p>'+'б'*8050+'</p>')]))
        with self.assertRaises(ValueError):
            b.news(dict(enabled=True,items=[dict(id='long',title='Тест',html='語'*11000)]))
        for platform in ('android','windows','linux','pc','desktop','all'):
            b.news(dict(enabled=True,items=[dict(id='n',title='Тест',platform=platform)]))
        for key,bad in [('platform','web'),('id','x/y'),('title','\x00'),('title','a'*65),('action','url'),
                        ('html','<img src="local">'),('html','<a href="x">x</a>'),
                        ('html','<p></h1>'),('html','<ul><ol></ol></ul>'),
                        ('body','a'*481),('body','\u202e'),('starts_at','2023-12-01'),
                        ('min_version','0.0.0'),('poster','YWJj'),('min_build',True)]:
            item = {**FEED['items'][0],key:bad}
            with self.assertRaises(ValueError,msg=key):
                b.news(dict(enabled=True,items=[item]))
        with self.assertRaises(ValueError):
            b.news(dict(enabled=True,items=FEED['items']*2))

    def test_pc_opt_in(self):
        self.stage(desktop=True)
        a = self.store.publish(self.meta,self.source)
        self.assertEqual(len(b.asset_map(self.store.inspect(a,True)[0])),2)
        c = self.store.publish(self.meta,self.source,desktop=True)
        self.assertEqual(len(b.asset_map(self.store.inspect(c,True)[0])),6)
        self.assertEqual(self.store.rollback(),a)
        self.assertEqual(self.store.rollback(c.name),c)

    def test_atomic_failure(self):
        original = self.publish()
        row = self.stage(18)
        bad = self.source/row['assets'][-1]['name']
        for value in (b'',b'wrong',b'x'*bad.stat().st_size):
            bad.write_bytes(value)
            with self.assertRaises(ValueError):
                self.store.publish(self.meta,self.source)
            self.assertEqual(self.store.current(),original)
        bad.unlink()
        bad.symlink_to(self.news)
        with self.assertRaises(OSError):
            self.store.publish(self.meta,self.source)
        self.store.inspect(original,True)
        self.assertEqual(list(self.store.revisions.iterdir()),[original])

    def test_abort_before_switch(self):
        a = self.publish()
        with patch.object(self.store,'activate',side_effect=OSError('full')):
            with self.assertRaises(OSError):
                self.publish(18)
        self.assertEqual(self.store.current(),a)
        self.store.inspect(a,True)
        with self.assertRaises(ValueError):
            self.store.rollback('../unsafe')

    def test_rollback_rejects_modified_file(self):
        older = self.publish()
        latest = self.publish(18)
        path = next((older/b.PUBLIC/'files').glob('*/*.apk'))
        path.unlink()
        path.write_bytes(b'changed')
        with self.assertRaises(ValueError):
            self.store.rollback()
        self.assertEqual(self.store.current(),latest)
        self.store.inspect(latest,True)

    def test_network_failure(self):
        a = self.publish()
        with patch.object(b,'remote_json',return_value=[fixture(18)]):
            for error in (OSError('offline'), io.BytesIO(b'')):
                with patch.object(b,'fetch',side_effect=[error]), self.assertRaises((ValueError,OSError)):
                    self.store.sync(1)
                self.assertEqual(self.store.current(),a)
        with patch.object(b,'remote_json',return_value=[fixture(16)]),self.assertRaises(ValueError):
            self.store.sync()
        with patch.object(b,'remote_json',return_value=[]),self.assertRaises(ValueError):
            self.store.sync()
        self.assertEqual(self.store.current(),a)

    def test_reuse_and_news_pin(self):
        saved = self.publish()
        with patch.object(b,'fetch',side_effect=AssertionError('unexpected download')):
            with patch.object(b,'remote_json',side_effect=[[fixture()]]):
                self.assertEqual(self.store.sync(),saved)
            with patch.object(b,'remote_json',side_effect=[[fixture()], b.EMPTY]):
                changed = self.store.sync(replace_news=True)
        self.assertEqual(self.store.inspect(changed,True)[1],b.EMPTY)
        self.assertEqual(self.store.rollback(),saved)

    def test_redirect(self):
        req = b.urllib.request.Request(fixture()['assets'][0]['browser_download_url'])
        handler = b.GitHubRedirect()
        for bad in ('http://release-assets.githubusercontent.com/file','https://github.com/elsewhere',
                    'https://release-assets.githubusercontent.com@example.com/file'):
            with self.assertRaises(ValueError):
                handler.redirect_request(req,None,302,'',{},bad)

    def test_exclusive_store(self):
        with self.assertRaises(BlockingIOError),self.store.lock():
            self.fail('unexpected second lock')

    def test_install_retry_and_rollback(self):
        site = self.work/'nginx.conf'
        conf, cli = self.work/'static.conf',self.work/'command'
        site.write_text(SITE)
        new = b.config_site(SITE,'127.0.0.1')
        self.assertEqual(b.config_site(new,'127.0.0.1'),new)
        with self.assertRaises(ValueError):
            b.config_site('foreign','127.0.0.1')
        with patch.multiple(b,SITE=site,CONF=conf,BIN=cli),patch.object(b,'run') as run:
            with self.assertRaises(ValueError):
                b.commit_site(new.encode(),b'program',lambda: b.require(False))
            self.assertEqual(site.read_text(),SITE)
            self.assertFalse(conf.exists() or cli.exists())
            b.commit_site(new.encode(),b'program',lambda: None)
            b.commit_site(new.encode(),b'program',lambda: None)
            self.assertEqual(site.read_text().count(b.INCLUDE),1)
            self.assertEqual(site.read_text().replace(b.INCLUDE,''),SITE)
            self.assertEqual(cli.read_bytes(),b'program')
            self.assertTrue(all(c.args in [('nginx','-t'),('systemctl','reload','nginx')] for c in run.call_args_list))

    @unittest.skipUnless(os.environ.get('BLD_NGINX') and shutil.which('openssl'),'optional loopback test')
    def test_nginx(self):
        nginx = str(Path(os.environ['BLD_NGINX']).resolve())
        current = self.publish(desktop=True)
        with socket.socket() as sock:
            sock.bind(('127.0.0.1',0))
            port = sock.getsockname()[1]
        cert = self.work/'server.crt'
        subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1',
                        '-keyout',str(self.work/'server.key'),'-out',str(cert),'-subj','/CN=localhost',
                        '-addext','subjectAltName=IP:127.0.0.1','-addext','basicConstraints=critical,CA:FALSE'],check=True,stderr=subprocess.DEVNULL)
        config = b.config_site(SITE,'127.0.0.1').replace(b.INCLUDE,b.nginx_config())
        config = config.replace('/etc/bld-diagnostics',str(self.work)).replace('/var/lib/bld-updates',str(self.store.path))
        config = config.replace('listen 8443',f'listen 127.0.0.1:{port}')
        extras = ''.join(f'{name}_temp_path {name};\n' for name in ('client_body','proxy','fastcgi','uwsgi','scgi'))
        (self.work/'nginx.conf').write_text('pid nginx.pid; error_log stderr; daemon off; master_process off; events{} http { access_log off;\n'+extras+config+'}\n')
        args = [nginx,'-p',str(self.work)+'/', '-e','stderr','-c','nginx.conf']
        subprocess.run(args+['-t'],check=True)
        with subprocess.Popen(args,stderr=subprocess.DEVNULL) as proc:
            try:
                for i in range(50):
                    try:
                        b.probe('127.0.0.1',cert,(current/b.PUBLIC/b.RELEASES).read_bytes(),port)
                        break
                    except ConnectionRefusedError:
                        if i==49:
                            raise
                        time.sleep(.04)
                ctx = ssl.create_default_context(cafile=str(cert))

                def get(path,status=200,method='GET'):
                    conn = http.client.HTTPSConnection('127.0.0.1',port,context=ctx,timeout=3)
                    try:
                        conn.request(method,path)
                        response = conn.getresponse()
                        data = response.read()
                        self.assertEqual(response.status,status,(method,path))
                        return data
                    finally:
                        conn.close()

                rows = self.store.inspect(current)[0]
                root = '/v1/updates/'
                for path in [Path(b.RELEASES), Path(b.NEWS), *b.asset_map(rows)]:
                    uri = root+str(path)
                    self.assertEqual(get(uri),(current/b.PUBLIC/path).read_bytes())
                    self.assertEqual(get(uri,200,'HEAD'),b'')
                    get(uri,405,'PUT')
                    get(uri,405,'POST')
                    get(uri+'?extra=1',404)
                get('/v1/diagnostics',204,'POST')
                for bad in ('','files/','state.json','../state.json','%72eleases.json','files/v0.1.1-build1/foo.zip'):
                    get(root+bad,404)
                first = next(iter(b.asset_map(rows)))
                file = current/b.PUBLIC/first
                original = file.read_bytes()
                file.unlink()
                file.symlink_to(self.news)
                get(root+str(first),404)
                file.unlink()
                file.write_bytes(original)
                self.publish(18)
                self.assertEqual(b.parse(get(root+b.RELEASES))[0]['tag_name'],'v0.1.18-build18')
                self.store.rollback()
                self.assertEqual(b.parse(get(root+b.RELEASES)),rows)
            finally:
                proc.terminate()


if __name__=='__main__':
    unittest.main()
