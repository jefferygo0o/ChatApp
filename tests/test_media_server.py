import importlib.util
import json
import pathlib
import struct
import tempfile
import threading
import unittest
from unittest.mock import patch
import urllib.error
import urllib.request

spec = importlib.util.spec_from_file_location('media_server', pathlib.Path(__file__).resolve().parents[1] / 'termux/media_server.py')
media = importlib.util.module_from_spec(spec)
spec.loader.exec_module(media)


class FakeGenerator:
    def image_quantization(self):
        return 'Q8_0'
    def video_ready(self):
        return True
    def generate_video(self, args):
        assert args[0] == "a red apple"
        return {"data": [{"b64_json": "video"}], "frames": 5}
    def generate(self, args):
        assert args[0] == 'a red apple'
        return {'data': [{'b64_json': 'test'}]}
    def cancel(self, request_id):
        return request_id == 'test-1'


class MediaTests(unittest.TestCase):
    def test_router_waits_for_unload(self):
        def state(value):
            return {'data': [{'id': 'liquid', 'status': {'value': value}}]}
        with patch.object(media, 'router_call', side_effect=[state('loaded'), {}, state('unloading'), state('unloaded')]) as router, patch.object(media.time, 'sleep'):
            media.release_chat_memory()
            self.assertEqual(router.call_count, 4)
            self.assertIn('/models/unload', router.call_args_list[1].args[0])

    def test_parse(self):
        result = media.parse_request({'prompt': 'a red apple', 'request_id': 'test-1'})
        self.assertEqual(result[0:3], ('a red apple', 512, 2))
        for key, value in [('size','2048x2048'), ('steps',5), ('seed',-1), ('prompt',''), ('request_id','../x'), ('path','/etc/passwd')]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                media.parse_request({'prompt':'a red apple','request_id':'test-1',key:value})

    def test_legacy_image_profile(self):
        args = media.parse_request({'prompt':'car','request_id':'legacy','size':'256x256','steps':1,'seed':42})
        self.assertEqual(args[:4], ('car',512,2,42))
        command = media.image_command(pathlib.Path('/models'), *args[:4], pathlib.Path('/tmp/test.png'))
        expected = {'--prediction':'eps','--sampling-method':'euler','--scheduler':'simple',
                    '-W':'512','-H':'512','--steps':'2','--cfg-scale':'1'}
        for flag, value in expected.items():
            self.assertEqual(command[command.index(flag)+1], value)

    def test_q8_preferred_only_when_complete(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            q4, q8 = root / 'sd-turbo.gguf', root / 'sd-turbo-q8.gguf'
            q4.touch()
            def command():
                return media.image_command(root, 'a car', 512, 2, 42, root / 'test.png')
            self.assertEqual(command()[2], str(q4))
            self.assertNotIn('--mmap', command())
            q8.write_bytes(b'partial')
            self.assertEqual(command()[2], str(q4))
            with q8.open('wb') as f:
                f.truncate(media.SD_TURBO_Q8_BYTES)
            self.assertEqual(command()[2], str(q8))
            self.assertIn('--mmap', command())
            self.assertEqual(media.Generator(root).image_quantization(), 'Q8_0')
            q8.unlink()
            self.assertEqual(media.Generator(root).image_quantization(), 'Q4_0')

    def test_video_parse(self):
        self.assertEqual(media.parse_video_request({'prompt':'a red apple','request_id':'test-1','seed':42}),
                         ('a red apple', 42, 'test-1'))
        for key, value in [('size','512x512'), ('frames',100), ('steps',20), ('path','/etc/passwd')]:
            with self.assertRaises(ValueError):
                media.parse_video_request({'prompt':'a red apple','request_id':'test-1',key:value})

    def test_video_memory_budget(self):
        with self.assertRaises(RuntimeError):
            media.video_memory_budget(2499 * 1024)
        self.assertEqual(media.video_memory_budget(2500 * 1024), '1.8')
        self.assertEqual(media.video_memory_budget(2776 * 1024), '2.0')
        self.assertEqual(media.video_memory_budget(4000 * 1024), '2.7')
        for mib in (2500, 2776, 3200, 4000):
            self.assertLessEqual(float(media.video_memory_budget(mib * 1024)) * 1024 + media.WAN_RESERVE_MIB, mib)

    def test_token(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / 'token'
            token = media.token_file(path)
            self.assertEqual(len(token), 43)
            self.assertEqual(path.stat().st_mode & 0o777, 0o600)
            self.assertEqual(media.token_file(path), token)

    def test_png_header(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / 'image.png'
            path.write_bytes(b'\x89PNG\r\n\x1a\n' + struct.pack('>I',13) + b'IHDR' + struct.pack('>II',256,256) + b'\x00'*9)
            self.assertEqual(len(media.check_png(path,256)),33)
            with self.assertRaises(RuntimeError):
                media.check_png(path,512)

    def test_loopback_api(self):
        server = media.ThreadingHTTPServer(('127.0.0.1', 0), media.Handler)
        server.generator, server.token = FakeGenerator(), 'example'
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            url = 'http://127.0.0.1:%d' % server.server_port
            request = {'prompt':'a red apple','request_id':'test-1'}
            def post(path, body, token='example', origin=None):
                headers = {'Content-Type':'application/json','Authorization':'Bearer '+token}
                if origin:
                    headers['Origin'] = origin
                return json.load(urllib.request.urlopen(urllib.request.Request(url+path,json.dumps(body).encode(),headers)))
            self.assertEqual(json.load(urllib.request.urlopen(url+'/health'))['status'],'ready')
            self.assertEqual(json.load(urllib.request.urlopen(url+'/health'))['quantization'],'Q8_0')
            self.assertEqual(post('/v1/images/generations',request)['data'][0]['b64_json'],'test')
            self.assertEqual(post('/v1/videos/generations',request)['frames'],5)
            self.assertTrue(post('/v1/videos/cancel',{'request_id':'test-1'})['cancelled'])
            self.assertTrue(json.load(urllib.request.urlopen(url+'/health'))['video'])
            self.assertTrue(post('/v1/images/cancel',{'request_id':'test-1'})['cancelled'])
            with self.assertRaises(urllib.error.HTTPError) as exc:
                post('/v1/images/generations',request,token='wrong')
            self.assertEqual(exc.exception.code,401)
            with self.assertRaises(urllib.error.HTTPError) as exc:
                post('/v1/images/generations',request,origin='https://external.example')
            self.assertEqual(exc.exception.code,401)
            with self.assertRaises(urllib.error.HTTPError) as exc:
                post('/v1/images/generations',{**request,'path':'/etc/passwd'})
            self.assertEqual(exc.exception.code,400)
        finally:
            server.shutdown()
            server.server_close()
            worker.join()

if __name__ == '__main__':
    unittest.main()
