"""Loopback-free tests using the real snapshot store. Never run as root."""
import asyncio
import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import socket
import sys
import tempfile
import threading
import unittest
from unittest.mock import patch
from types import SimpleNamespace

HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE))
sys.path.insert(0,str(HERE.parent/'updates'))
import bld_mcp as m
import bld_updates as up

POST={'id':'intro-1','kind':'news','title':'Версия для ПК','body':'Выберите версию.'}
FEED={'enabled':True,'items':[POST]}
REMOTE={'enabled':True,'items':[dict(POST,id='github-2')]}
BINARY=b'fixture apk'
TAG='v0.2.0.1-build19'
APK='YandexMusicBLD-0.2.0.1-arm64-v8a.apk'
ROW={'tag_name':TAG,'draft':False,'prerelease':False,'body':'test','html_url':up.GH+'/tag/'+TAG,
     'assets':[{'name':APK,'size':len(BINARY),'browser_download_url':up.GH+'/download/'+TAG+'/'+APK,
                'digest':'sha256:'+hashlib.sha256(BINARY).hexdigest()}]}


def remote(url,limit):
    if url==up.FEED and limit==up.MAX_NEWS:
        return REMOTE
    if url==up.API and limit==up.MAX_RELEASES:
        return [ROW]
    raise AssertionError('unexpected URL')


@contextlib.contextmanager
def sandbox():
    def fetch(url,size):
        assert url==ROW['assets'][0]['browser_download_url'] and size==len(BINARY)
        return io.BytesIO(BINARY)
    with tempfile.TemporaryDirectory(prefix='.test-',dir=HERE) as tmp,contextlib.ExitStack() as stack:
        root=Path(tmp)
        stack.enter_context(patch.object(up,'ROOT',root/'mirror'))
        stack.enter_context(patch.object(up,'remote_json',remote))
        stack.enter_context(patch.object(up,'fetch',fetch))
        stack.enter_context(patch.object(m,'SOCKET',root/'events.sock'))
        stack.enter_context(patch.object(m,'run',side_effect=AssertionError('unexpected system operation')))
        store=up.Store(up.ROOT)
        with store.lock():
            store.update([],up.EMPTY,False)
        yield root


def confirm(plan):
    return {'action':plan['action'],'plan_id':plan['plan_id'],'confirm':'ПОДТВЕРЖДАЮ'}


class Test(unittest.TestCase):
    def test_tunnel_reinitialization(self):
        session={}
        seen=[]
        def ask(method, params=None):
            def call(name,args):
                seen.append(name)
                return {'ok':True}
            return m.handle(dict(id=1,jsonrpc='2.0',method=method,params=params or {}),session,call)
        self.assertEqual(ask('tools/list')['error']['code'],-32002)
        names=('bld_system','bld_services','bld_status','bld_live_status','bld_verify','bld_reports')
        for index,name in enumerate(names):
            version=(m.VERSIONS[0],'2025-03-26','2026-07-28')[index%3]
            expected=version if version in m.VERSIONS else m.VERSIONS[0]
            for _ in range(2):
                reply=ask('initialize',{'protocolVersion':version,'capabilities':{}})
                self.assertEqual(reply['result']['protocolVersion'],expected)
            if index%2:
                m.handle({'jsonrpc':'2.0','method':'notifications/initialized'},session)
            self.assertIn('result',ask('tools/list'))
            self.assertFalse(ask('tools/call',{'name':name,'arguments':{}})['result']['isError'])
        self.assertEqual(seen,list(names))
        self.assertIn('result',ask('initialize'))
        self.assertEqual(ask('initialize',{'protocolVersion':5})['error']['code'],-32602)
        self.assertIn('error',ask('tools/call',{'name':'bld_apply','arguments':{}}))
        self.assertEqual(seen,list(names))

    def setUp(self):
        stack=contextlib.ExitStack()
        self.addCleanup(stack.close)
        self.root=stack.enter_context(sandbox())
        self.store=up.Store(up.ROOT)
        self.pending=self.root/'pending.json'

    def call(self,name,**kwargs):
        return m.admin(up,'bld_'+name,kwargs,self.pending)

    def test_installer(self):
        # Mock only the privileged host boundary. Files stay in this temporary
        # directory, including a real atomic copy and the exact sudoers rule.
        home=self.root/'home'
        home.mkdir(mode=0o700)
        exe=self.root/'lib'/'bld_mcp.py'
        rule=self.root/'rule'
        fake=SimpleNamespace(pw_uid=os.geteuid(),pw_gid=os.getegid(),pw_dir=str(home),pw_shell='/usr/sbin/nologin')
        with contextlib.ExitStack() as stack:
            for k,value in dict(EXE=exe,DATA=self.root/'private',RULE=rule,HOME=home).items():
                stack.enter_context(patch.object(m,k,value))
            stack.enter_context(patch.object(m,'existing'))
            stack.enter_context(patch.object(m,'system_binary'))
            stack.enter_context(patch.object(m,'probe_sudo'))
            stack.enter_context(patch.object(m,'trusted'))
            stack.enter_context(patch.object(m.os,'geteuid',return_value=0))
            stack.enter_context(patch.object(m.os,'getgrouplist',return_value=[fake.pw_gid]))
            stack.enter_context(patch.object(m.pwd,'getpwnam',return_value=fake))
            stack.enter_context(patch.object(m.sys,'flags',SimpleNamespace(isolated=True)))
            stack.enter_context(contextlib.redirect_stdout(io.StringIO()))
            calls=stack.enter_context(patch.object(m,'run',return_value=b''))
            prior=os.umask(0o022)
            try:
                m.install()
                m.install()
                self.assertEqual(exe.read_bytes(),(HERE/'bld_mcp.py').read_bytes())
                self.assertEqual(rule.stat().st_mode&0o777,0o440)
                self.assertEqual(rule.read_text().splitlines()[-1],f'bld-mcp ALL=(root) NOPASSWD: NOSETENV: {exe} --helper')
                self.assertTrue(all(c.args[0][0]=='/usr/sbin/visudo' for c in calls.call_args_list))
                rule.chmod(0o600)
                rule.write_text('foreign rule')
                with self.assertRaises(m.Refused):
                    m.install()
                self.assertEqual(rule.read_text(),'foreign rule')
            finally:
                os.umask(prior)

    def test_strict_schema(self):
        self.assertTrue(all(not t['inputSchema']['additionalProperties'] for t in m.TOOLS.values()))
        self.assertFalse(m.TOOLS['bld_apply']['annotations']['readOnlyHint'])
        self.assertTrue(m.TOOLS['bld_apply']['annotations']['destructiveHint'])
        self.assertTrue(m.TOOLS['bld_reports']['annotations']['readOnlyHint'])
        for name,params in [('shell',{}),('status',{'path':'/etc/passwd'}),('plan_rollback',{'snapshot':'../current'}),
                            ('plan_service',{'service':'nginx; echo forged'}),('apply',{'confirm':True}),
                            ('news',{'source':'http://localhost'}),('validate',{'feed_json':{}})]:
            with self.assertRaises(m.Refused):
                self.call(name,**params)
        with self.assertRaises(m.Refused):
            m.parse(b'{"id":1,"id":2}')
        with self.assertRaises(m.Refused):
            m.parse(b'{"id":NaN}')

    def test_reports(self):
        folder=self.root/'reports'
        folder.mkdir(mode=0o700)
        (folder/'1111111111111111.txt.gz').write_bytes(b'PRIVATE')
        (folder/'2222222222222222.txt.gz').symlink_to('/etc/passwd')
        (folder/'.incoming-12345').touch()
        self.assertEqual(m.reports(folder,os.geteuid()),{'count':1,'compressed_bytes':7})
        link=self.root/'link'
        link.symlink_to(folder)
        with self.assertRaises(OSError):
            m.reports(link,os.geteuid())
        with self.assertRaises(m.Refused):
            m.reports(folder,os.geteuid()+1)

    def test_announce(self):
        first=self.call('status')['active']
        for bad in ['{"enabled":true,"enabled":false}','/etc/passwd','[]',json.dumps({'enabled':True,'items':[POST]*2}),
                    json.dumps({'enabled':True,'items':[dict(POST,html='<script>x</script>')]}),
                    json.dumps({'enabled':True,'items':[dict(POST,action='windows',max_build=17)]})]:
            with self.assertRaises(m.Refused):
                self.call('plan_announce',feed_json=bad)
        self.assertFalse(self.pending.exists())
        self.call('validate',feed_json=json.dumps(FEED))
        self.assertFalse(self.pending.exists())
        plan=self.call('plan_announce',feed_json=json.dumps(FEED))
        self.assertFalse(self.call('status')['news_enabled'])
        self.assertEqual(plan['preview']['news']['items'],[POST])
        for bad in [dict(confirm(plan),plan_id='a'*32),dict(confirm(plan),confirm='yes'),dict(confirm(plan),action='disable')]:
            with self.assertRaises(m.Refused):
                self.call('apply',**bad)
        active=self.call('apply',**confirm(plan))['active']
        self.assertNotEqual(first,active)
        with self.assertRaises(m.Refused):
            self.call('apply',**confirm(plan))
        self.assertEqual(self.call('news',source='active')['items'],[POST])
        self.assertTrue(self.call('verify')['verified'])
        plan=self.call('plan_disable')
        self.call('apply',**confirm(plan))
        self.assertFalse(self.call('news',source='active')['enabled'])
        self.assertEqual(self.call('news',source='active')['items'],[POST])
        plan=self.call('plan_rollback',snapshot=active)
        self.assertEqual(self.call('apply',**confirm(plan))['active'],active)
        self.assertTrue(self.call('status')['news_enabled'])

    def test_plan_and_substitution(self):
        p=self.call('plan_disable')
        with patch.object(m.time,'time',return_value=p['expires']+1),self.assertRaises(m.Refused):
            self.call('apply',**confirm(p))
        self.store.update([],FEED,True)
        with self.assertRaises(m.Refused):
            self.call('apply',**confirm(p))
        p=self.call('plan_disable')
        self.pending.unlink()
        self.pending.symlink_to(self.root/'not-a-plan')
        with self.assertRaises(m.Refused):
            self.call('apply',**confirm(p))
        self.store.link.unlink()
        self.store.link.symlink_to('../other')
        with self.assertRaises(up.UpdateError):
            self.call('verify')

    def test_sync_and_pull(self):
        self.call('apply',**confirm(self.call('plan_announce',feed_json=json.dumps(FEED))))
        sync=self.call('plan_sync')
        self.assertEqual(sync['preview']['news_source'],'local')
        self.assertEqual(sync['preview']['releases'][0]['tag'],TAG)
        self.assertEqual(self.call('status')['releases'],[])
        self.call('apply',**confirm(sync))
        self.assertTrue(self.call('verify')['verified'])
        self.assertEqual(self.call('news',source='active')['items'],[POST])
        self.assertEqual(self.call('news',source='github')['items'],REMOTE['items'])
        self.call('apply',**confirm(self.call('plan_pull_news')))
        self.assertEqual(self.call('status')['news_source'],'github')
        self.assertEqual(self.call('news',source='active')['items'],REMOTE['items'])
        file=self.store.current()/up.PUBLIC/'files'/TAG/APK
        file.write_bytes(b'changed')
        with self.assertRaises(up.UpdateError):
            self.call('verify')

    def test_service(self):
        def command(args,timeout=0):
            if 'enable-live' in args:
                with self.store.lock():
                    pass
            return b'ActiveState=active\nEnvironment=private\n'
        with patch.object(m,'run',side_effect=command) as run:
            for operation in m.SERVICES:
                plan=self.call('plan_service',service=operation)
                self.assertEqual(run.call_count,0)
                data=self.call('apply',**confirm(plan))
                self.assertNotIn('private',str(data))
                if operation=='nginx_reload':
                    self.assertEqual(run.call_args_list[0].args[0],['/usr/sbin/nginx','-t'])
                run.reset_mock()

    def test_live(self):
        db=self.store.current().name
        content=up.encode(REMOTE,up.MAX_NEWS)
        data=dict(snapshot=db,sha256=m.digest(content),source='github',enabled=True,
                  commit='a'*40,ids=['github-2'],watchers=4,failures=0,checked_at=123,other='private')
        with socket.socket(socket.AF_UNIX,socket.SOCK_STREAM) as sock:
            sock.bind(str(m.SOCKET))
            sock.listen()
            sock.settimeout(4)
            def responder():
                for _ in range(5):
                    connection,_=sock.accept()
                    with connection:
                        req=connection.recv(4096)
                        raw=content if req.startswith(b'GET /v1/updates/announcement-v2.json ') else m.compact(data)
                        connection.sendall(('HTTP/1.1 200 OK\r\nContent-Length: %d\r\n\r\n'%len(raw)).encode()+raw)
            t=threading.Thread(target=responder,daemon=True)
            t.start()
            self.assertNotIn('other',self.call('live_status'))
            self.assertEqual(self.call('news',source='live')['items'],REMOTE['items'])
            p=self.call('plan_disable')
            self.assertFalse(p['preview']['live_matches_disk'])
            self.assertEqual(p['preview']['news']['items'],REMOTE['items'])
            data['sha256']='0'*64
            with self.assertRaises(m.Refused):
                self.call('apply',**confirm(p))
            t.join(5)
            self.assertFalse(t.is_alive())


async def sdk():
    from mcp import ClientSession,StdioServerParameters
    from mcp.client.stdio import stdio_client
    server=StdioServerParameters(command=sys.executable,args=['-B',str(Path(__file__).resolve()),'--fixture'])
    async with stdio_client(server) as (r,w), ClientSession(r,w) as client:
        initialized=await client.initialize()
        tools=await client.list_tools()
        assert len(tools.tools)==len(m.TOOLS)
        assert not (await client.send_ping()) is None
        async def call(name,args={}):
            result=await client.call_tool('bld_'+name,args)
            assert not result.isError,result
            return json.loads(result.content[0].text)
        p=await call('plan_announce',{'feed_json':json.dumps(FEED)})
        assert not (await call('status'))['news_enabled']
        await call('apply',confirm(p))
        assert (await call('news',{'source':'active'}))['items']==[POST]
        assert (await client.call_tool('bld_apply',confirm(p))).isError
        print('MCP SDK',initialized.protocolVersion,len(tools.tools),'tools OK')


if __name__=='__main__':
    if os.geteuid()==0:
        raise SystemExit('Запустите тесты от обычного пользователя')
    if sys.argv[1:]==['--fixture']:
        with sandbox() as root:
            m.invoke=lambda name,args:m.admin(up,name,args,root/'pending.json')
            m.stdio()
    elif sys.argv[1:]==['--sdk']:
        asyncio.run(sdk())
    else:
        unittest.main()
