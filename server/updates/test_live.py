"""Offline BLD Live tests. No root, real network, nginx or active VPS needed."""
import asyncio
import contextlib
import hashlib
import io
from email.message import Message
from pathlib import Path
import socket
import tempfile
import threading
import unittest
from unittest.mock import patch
import urllib.error

import bld_updates as b

FIRST = {'enabled':True,'items':[{'id':'one','title':'Первая'}]}
SECOND = {'enabled':True,'items':[{'id':'two','title':'Вторая 🎵'}]}
LOCAL = {'enabled':True,'items':[{'id':'local','title':'Локальная'}]}
COMMIT = 'af01'*10
ADV = 'application/x-git-upload-pack-advertisement'
ROUTE = '/v1/updates/announcement-v2.json'
ZERO = '0'*64


def packet(data):
    return f'{len(data)+4:04x}'.encode()+data


def advertisement(sha=COMMIT):
    raw=sha.encode()
    return (packet(b'# service=git-upload-pack\n')+b'0000'+
            packet(raw+b' HEAD\0multi_ack symref=HEAD:refs/heads/main\n')+
            packet(raw+b' refs/heads/main\n')+b'0000')


def reply(data,mime=ADV):
    response=io.BytesIO(data)
    response.headers=Message()
    response.headers['Content-Type']=mime
    response.status=200
    return response


def canonical(feed):
    return b.encode(feed,b.MAX_NEWS)


class Source(unittest.TestCase):
    def test_exact_main_ref(self):
        data=advertisement()
        self.assertEqual(b.reference(data),COMMIT)
        for broken in (b'',data[:-1],data[1:],advertisement(COMMIT.upper()),
                       data.replace(b'003d',b'003c'),data.replace(b'refs/heads/main',b'refs/tags/main'),
                       data[:-4]+b'00000000',data[:-4]+b'ffff0000',data[:-4]+b'gggg0000',
                       data[:-65]+packet(b'other\\n003d'+COMMIT.encode()+b' refs/heads/main\\n')+b'0000',
                       data[:-4]+packet(b'b'*40+b' refs/heads/main\n')+b'0000'):
            with self.subTest(length=len(broken)),self.assertRaises(b.UpdateError):
                b.reference(broken)

    def test_immutable_revision_and_no_redundant_download(self):
        raw=b.FEED.replace('/main/','/'+COMMIT+'/')
        with patch.object(b.urllib.request,'build_opener') as make:
            send=make.return_value.open
            send.side_effect=[reply(advertisement()),reply(canonical(SECOND),'application/json'),reply(advertisement())]
            self.assertEqual(b.latest_feed(''),(COMMIT,SECOND))
            self.assertEqual(b.latest_feed(COMMIT),(COMMIT,None))
            self.assertEqual([x.args[0].full_url for x in send.call_args_list],[b.GIT_REFS,raw,b.GIT_REFS])
            for call in send.call_args_list:
                req=call.args[0]
                self.assertEqual(req.get_method(),'GET')
                self.assertEqual({k.lower() for k,v in req.header_items()},{'user-agent','accept-encoding'})
            for bad in (raw+'?extra=1',raw.replace(COMMIT,COMMIT.upper()),raw.replace(COMMIT,'../main'),
                        raw.replace('raw.githubusercontent.com','example.invalid'),b.GIT_REFS+'#frag'):
                with self.assertRaises(b.UpdateError):
                    b.fetch(bad)
            self.assertEqual(send.call_count,3)

    def test_bad_upstream(self):
        for response in (reply(advertisement(),'application/json'),
                         reply(advertisement()+b'x'*262144),reply(b'<!doctype html>')):
            with patch.object(b,'fetch',return_value=response),self.assertRaises(b.UpdateError):
                b.latest_feed('')
        for data in (b'{"enabled":true,"enabled":false}',b'{"enabled":true}',b'{}',b'x'*(b.MAX_NEWS+1)):
            with patch.object(b,'fetch',side_effect=[reply(advertisement()),reply(data)]),self.assertRaises(ValueError):
                b.latest_feed('')

    def test_ingress(self):
        direct=b.nginx_config(False)
        enabled=b.nginx_config(True)
        self.assertNotIn(b.WATCH,direct)
        self.assertNotIn('proxy_pass ',direct)
        self.assertNotIn('/status',enabled)
        self.assertIn('location = '+ROUTE+' {',enabled)
        self.assertIn('location ~ "^'+b.WATCH+'[0-9a-f]{64}$"',enabled)
        for rule in ('proxy_pass_request_headers off;','proxy_pass_request_body off;',
                     'proxy_set_header Host localhost;','proxy_buffering off;',
                     'proxy_pass http://unix:/run/bld-live/events.sock;','proxy_read_timeout 30s;'):
            self.assertEqual(enabled.count(rule),2)
        self.assertIn('error_page 502 503 504 = @bld_news_backup;',enabled)
        self.assertEqual(enabled.count('proxy_intercept_errors on;'),1)
        self.assertIn('try_files '+ROUTE+' =404;',enabled)
        self.assertIn('if ($request_method != GET) { return 405; }',enabled)
        self.assertGreater(enabled.count('if ($request_uri != $uri) { return 404; }'),2)
        self.assertIn('DynamicUser=yes',b.LIVE_SERVICE)
        self.assertIn('NoNewPrivileges=yes',b.LIVE_SERVICE)


async def until(predicate,seconds=2):
    async def loop():
        while not predicate():
            await asyncio.sleep(.005)
    await asyncio.wait_for(loop(),seconds)


class Live(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.stack=contextlib.ExitStack()
        self.addCleanup(self.stack.close)
        self.root=Path(self.stack.enter_context(tempfile.TemporaryDirectory()))
        self.store=b.Store(self.root/'mirror')
        self.cache=self.root/'feed.json'
        self.file=self.root/'events.sock'
        self.stack.enter_context(patch.object(b,'fetch',side_effect=AssertionError('unexpected network request')))
        self.stack.enter_context(patch.object(b,'LIVE_SOCKET',self.file))
        self.snapshot=self.publish(FIRST,False)
        self.hub=b.FeedHub(self.store,self.cache)
        self.hub.refresh()

    def publish(self,feed,local):
        with self.store.lock():
            return self.store.update([],feed,local)

    async def start(self):
        server=await asyncio.start_unix_server(self.hub.handle,path=str(self.file),limit=4096)
        async def cleanup():
            server.close()
            await server.wait_closed()
            await until(lambda:self.hub.connections==0)
            self.assertEqual(self.hub.watchers,0)
        self.addAsyncCleanup(cleanup)

    async def send(self,path=None,method='GET',raw=None):
        reader,writer=await asyncio.open_unix_connection(str(self.file))
        self.addCleanup(writer.close)
        if path is not None or raw is not None:
            writer.write(raw if raw is not None else f'{method} {path} HTTP/1.1\r\nHost: localhost\r\n\r\n'.encode())
            await writer.drain()
        return reader,writer

    async def receive(self,stream):
        reader,writer=stream
        try:
            headers=await asyncio.wait_for(reader.readuntil(b'\r\n\r\n'),2)
            lines=headers[:-4].decode('ascii').split('\r\n')
            code=int(lines[0].split()[1])
            fields=dict(h.split(': ',1) for h in lines[1:])
            if code==503:
                # The overloaded listener can close before reading any
                # request. A complete zero-length 503 is sufficient.
                self.assertEqual(fields['Content-Length'],'0')
                return code,fields,b''
            return code,fields,await asyncio.wait_for(reader.read(),2)
        finally:
            writer.close()
            with contextlib.suppress(ConnectionResetError):
                await writer.wait_closed()

    async def request(self,*args,**kwargs):
        return await self.receive(await self.send(*args,**kwargs))

    async def test_feed_and_status(self):
        await self.start()
        self.assertEqual((self.snapshot/'news-source').read_bytes(),b'github\n')
        self.assertFalse((self.snapshot/b.PUBLIC/'news-source').exists())
        self.assertEqual((self.snapshot/'state.json').stat().st_mode&0o777,0o600)
        expected=canonical(FIRST)
        sha=hashlib.sha256(expected).hexdigest()
        self.assertEqual(self.hub.sha,sha)
        status=await asyncio.to_thread(b.local_status)
        self.assertEqual(status,dict(snapshot=self.snapshot.name,source='github',commit='',sha256=sha,
            enabled=True,ids=['one'],watchers=0,failures=0,checked_at=0))
        self.assertFalse(self.hub.requested.is_set())
        for path in (ROUTE,b.WATCH+ZERO):
            code,headers,body=await self.request(path)
            self.assertEqual((code,body),(200,expected))
            self.assertEqual(headers['Content-Type'],'application/json')
            self.assertEqual(int(headers['Content-Length']),len(expected))
        self.assertTrue(self.hub.requested.is_set())
        code,headers,body=await self.request(ROUTE,'HEAD')
        self.assertEqual((code,body),(200,b''))
        self.assertEqual(int(headers['Content-Length']),len(expected))
        with patch.object(b,'WAIT',.045):
            code,headers,body=await self.request(b.WATCH+sha)
        self.assertEqual((code,body),(204,b''))
        self.assertNotIn('Content-Length',headers)
        self.assertEqual(self.hub.watchers,0)

    async def test_methods_and_paths(self):
        await self.start()
        for path in ('/',b.WATCH,b.WATCH+'F'*64,b.WATCH+ZERO+'0',b.WATCH+ZERO[1:],
                     b.WATCH+ZERO+'?x=1',ROUTE+'?x=1','/v1/updates/status','/v1/diagnostics'):
            self.assertEqual((await self.request(path))[0],404)
        for method,path in [('HEAD',b.WATCH+ZERO),('PUT',ROUTE),('POST',ROUTE)]:
            self.assertEqual((await self.request(path,method))[0],405)
        for req in (b'not HTTP',b'GET / HTTP/2',b'\xff',b'A'*4200):
            self.assertEqual((await self.request(raw=req+b'\r\n\r\n'))[0],400)
        self.assertFalse(self.hub.requested.is_set())

    async def test_fanout_no_duplicate_and_cancel(self):
        await self.start()
        path=b.WATCH+self.hub.sha
        streams=[await self.send(path) for _ in range(3)]
        await until(lambda:self.hub.watchers==3)
        event=self.hub.changed
        self.hub.replace(dict(FIRST))
        self.assertIs(event,self.hub.changed)
        self.assertFalse(event.is_set())
        streams[-1][1].close()
        await until(lambda:self.hub.watchers==2)
        with self.assertRaises(ValueError):
            self.hub.replace({'enabled':True})
        self.assertEqual(self.hub.payload,canonical(FIRST))
        self.hub.replace(SECOND)
        self.assertTrue(event.is_set())
        for stream in streams[:2]:
            code,_,body=await self.receive(stream)
            self.assertEqual((code,body),(200,canonical(SECOND)))
        self.assertEqual(self.hub.watchers,0)
        self.assertFalse(self.hub.changed.is_set())

    async def test_limit_and_cleanup(self):
        await self.start()
        with patch.object(b,'MAX_WATCHERS',1):
            path=b.WATCH+self.hub.sha
            stream=await self.send(path)
            await until(lambda:self.hub.watchers==1)
            code,headers,_=await self.request(path)
            self.assertEqual((code,headers['Retry-After']),(429,'30'))
            self.assertEqual((await self.request(b.WATCH+ZERO))[0],200)
            self.assertEqual((await asyncio.to_thread(b.local_status))['watchers'],1)
            idle=[await self.send() for _ in range(24)]
            await until(lambda:self.hub.connections==25)
            code,headers,_=await self.request(ROUTE)
            self.assertEqual((code,headers['Retry-After']),(503,'30'))
            for _,writer in [stream,*idle]:
                writer.close()
            await until(lambda:self.hub.connections==0)
            self.assertEqual(self.hub.watchers,0)
            self.assertEqual((await self.request(ROUTE))[0],200)

    async def test_wait_cancellation(self):
        reader=asyncio.StreamReader()
        task=asyncio.create_task(self.hub.wait_change(reader))
        await until(lambda:self.hub.watchers==1)
        task.cancel()
        with self.assertRaises(asyncio.CancelledError):
            await task
        self.assertEqual(self.hub.watchers,0)
        reader.feed_eof()
        self.assertFalse(await self.hub.wait_change(reader))

    async def test_snapshot_bound_cache(self):
        with patch.object(b,'latest_feed',return_value=(COMMIT,SECOND)) as check:
            self.assertEqual(await self.hub.check_remote(),12)
            check.assert_called_once_with('')
        self.assertGreater(self.hub.checked_at,0)
        self.assertEqual(self.hub.revision,COMMIT)
        self.assertEqual(self.cache.stat().st_mode&0o777,0o600)
        self.assertEqual((self.snapshot/b.PUBLIC/b.NEWS).read_bytes(),canonical(FIRST))
        restart=b.FeedHub(self.store,self.cache)
        restart.refresh()
        self.assertEqual(restart.payload,canonical(SECOND))
        self.assertEqual(restart.revision,COMMIT)
        with patch.object(b,'latest_feed',side_effect=OSError('offline')):
            self.assertEqual(await restart.check_remote(),30)
            self.assertEqual(await restart.check_remote(),60)
        self.assertEqual(restart.payload,canonical(SECOND))
        with patch.object(b,'latest_feed',return_value=(COMMIT,None)) as check:
            self.assertEqual(await restart.check_remote(),12)
            check.assert_called_once_with(COMMIT)
        self.assertEqual(restart.failures,0)
        self.publish(LOCAL,True)
        restart.refresh()
        self.assertEqual((restart.payload,restart.source,restart.revision),(canonical(LOCAL),'local',''))
        self.publish(b.EMPTY,False)
        restart.refresh()
        self.assertEqual(restart.payload,canonical(b.EMPTY))
        with self.store.lock():
            self.store.rollback(self.snapshot.name)
        restart.refresh()
        self.assertEqual(restart.payload,canonical(SECOND))

    async def test_corrupt_cache_or_marker(self):
        for bad in (b'bad',b'{"snapshot":false}',b'x'*(b.MAX_NEWS+513),
                    b.encode(dict(snapshot=self.snapshot.name,commit=COMMIT,feed={'enabled':True}),4096),
                    b.encode(dict(snapshot=self.snapshot.name,commit='bad',feed=SECOND),4096)):
            self.cache.write_bytes(bad)
            h=b.FeedHub(self.store,self.cache)
            h.refresh()
            self.assertEqual((h.payload,h.revision),(canonical(FIRST),''))
        self.cache.unlink()
        self.cache.symlink_to(self.snapshot/'state.json')
        h=b.FeedHub(self.store,self.cache)
        h.refresh()
        self.assertEqual(h.payload,canonical(FIRST))
        next_path=self.publish(LOCAL,True)
        marker=next_path/'news-source'
        marker.write_bytes(b'unknown\n')
        with self.assertRaises(ValueError):
            h.refresh()
        self.assertEqual(h.payload,canonical(FIRST))
        b.source_marker(next_path)
        self.assertEqual(marker.read_bytes(),b'local\n')
        h.refresh()
        self.assertEqual(h.payload,canonical(LOCAL))

    async def test_offline_retry_and_recovery(self):
        for code,header,delay in [(429,'600',600),(503,'99999999',86400),(403,'later',120)]:
            self.hub.failures=0
            error=urllib.error.HTTPError(b.GIT_REFS,code,'test',{'Retry-After':header},None)
            with patch.object(b,'latest_feed',side_effect=error):
                self.assertEqual(await self.hub.check_remote(),delay)
                self.assertEqual(self.hub.payload,canonical(FIRST))
                self.assertEqual(self.hub.failures,1)
        self.hub.failures=1_000_000
        with patch.object(b,'latest_feed',side_effect=ValueError()):
            self.assertEqual(await self.hub.check_remote(),600)
            self.assertEqual(self.hub.failures,1_000_000)
        with patch.object(b,'latest_feed',return_value=(COMMIT,SECOND)),patch.object(b,'atomic',side_effect=OSError()):
            self.assertEqual(await self.hub.check_remote(),12)
        self.assertEqual((self.hub.payload,self.hub.failures),(canonical(SECOND),0))

    async def test_local_switch_during_remote_request(self):
        started=threading.Event()
        release=threading.Event()
        def stalled(known):
            started.set()
            if not release.wait(5):
                raise AssertionError('stalled test')
            return COMMIT,SECOND
        with patch.object(b,'latest_feed',side_effect=stalled):
            task=asyncio.create_task(self.hub.check_remote())
            try:
                await until(started.is_set)
                local=self.publish(LOCAL,True)
                self.hub.refresh()
                self.assertEqual(self.hub.payload,canonical(LOCAL))
            finally:
                release.set()
            self.assertEqual(await task,0)
        self.assertEqual((self.hub.snapshot,self.hub.source,self.hub.revision),(local.name,'local',''))
        self.assertFalse(self.cache.exists())

    async def test_shared_remote_worker_and_local_priority(self):
        await self.start()
        requested=threading.Event()
        release=threading.Event()
        def latest(_):
            requested.set()
            if not release.wait(5):
                raise AssertionError('stalled shared request')
            return COMMIT,SECOND
        with patch.object(b,'latest_feed',side_effect=latest) as check:
            follow=asyncio.create_task(self.hub.follow())
            try:
                await asyncio.sleep(.02)
                self.assertEqual(check.call_count,0)
                url=b.WATCH+self.hub.sha
                streams=[await self.send(url) for _ in range(6)]
                await until(lambda:requested.is_set() and self.hub.watchers==6)
                release.set()
                results=await asyncio.gather(*(self.receive(s) for s in streams))
                self.assertTrue(all(c==200 and data==canonical(SECOND) for c,_,data in results))
                for _ in range(3):
                    self.assertEqual((await self.request(ROUTE))[2],canonical(SECOND))
                self.assertEqual(check.call_count,1)
            finally:
                release.set()
                follow.cancel()
                with self.assertRaises(asyncio.CancelledError):
                    await follow
            self.publish(LOCAL,True)
            self.hub.refresh()
            self.hub.requested.clear()
            for _ in range(3):
                self.assertEqual((await self.request(ROUTE))[2],canonical(LOCAL))
            self.assertFalse(self.hub.requested.is_set())

    async def test_large_fanout_and_failed_writer(self):
        self.hub.replace(dict(enabled=True,items=[
            dict(id=str(i),title='Новость',html='<p>'+'я'*12000+'</p>') for i in range(5)]))
        await self.start()
        self.assertGreater(len(self.hub.payload),65536)
        results=await asyncio.gather(*(self.request(b.WATCH+ZERO) for _ in range(3)))
        for code,headers,data in results:
            self.assertEqual(code,200)
            self.assertEqual(len(data),int(headers['Content-Length']))
            self.assertEqual(hashlib.sha256(data).hexdigest(),self.hub.sha)

        class BrokenWriter:
            closed=False
            def write(self,chunk):
                if len(chunk)>32768:
                    raise AssertionError('unbounded chunk')
            async def drain(self):
                raise ConnectionResetError()
            def close(self):
                self.closed=True
            async def wait_closed(self):
                raise BrokenPipeError()
        reader=asyncio.StreamReader()
        reader.feed_data(('GET '+ROUTE+' HTTP/1.1\r\n\r\n').encode())
        w=BrokenWriter()
        await self.hub.handle(reader,w)
        self.assertTrue(w.closed)
        await until(lambda:self.hub.connections==0)

    async def test_real_hub_lifecycle(self):
        self.file.write_bytes(b'keep')
        with self.assertRaises(b.UpdateError):
            await self.hub.serve(self.file)
        self.assertEqual(self.file.read_bytes(),b'keep')
        self.file.unlink()
        with socket.socket(socket.AF_UNIX) as old:
            old.bind(str(self.file))
        self.file.chmod(0o600)
        with patch.object(b,'latest_feed',return_value=(COMMIT,SECOND)) as check:
            task=asyncio.create_task(self.hub.serve(self.file))
            try:
                await until(lambda:self.file.exists() and self.file.stat().st_mode&0o777==0o660)
                await asyncio.sleep(.02)
                self.assertEqual(check.call_count,0)
                path=b.WATCH+self.hub.sha
                first=await self.send(path)
                self.assertEqual((await self.receive(first))[2],canonical(SECOND))
                second=await self.send(b.WATCH+self.hub.sha)
                await until(lambda:self.hub.watchers==1)
                self.publish(LOCAL,True)
                self.assertEqual((await self.receive(second))[2],canonical(LOCAL))
                self.assertEqual(self.hub.source,'local')
                self.assertEqual(check.call_count,1)
                await until(lambda:self.hub.connections==0)
            finally:
                task.cancel()
                with self.assertRaises(asyncio.CancelledError):
                    await task
            self.assertEqual((self.hub.connections,self.hub.watchers),(0,0))


if __name__=='__main__':
    unittest.main()
