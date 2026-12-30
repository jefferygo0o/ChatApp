#!/usr/bin/env python3
"""Local SD-Turbo and Wan video service for Termux. No network calls except the local model router.
Run on loopback only. Requires a per-install bearer token in ~/.lc8m/media.token.
"""
import argparse
import base64
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import struct
import subprocess
import tempfile
import threading
import time
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = Path.home() / 'lc8m'
MAX_BODY = 8192
MAX_PNG = 3 * 1024 * 1024
MAX_MP4 = 8 * 1024 * 1024
SD_TURBO_Q8_BYTES = 2149136352
WAN_MIN_AVAILABLE_MIB = 2500
WAN_RESERVE_MIB = 650
ROUTER = 'http://127.0.0.1:18088'
KNOWN_MODELS = {'liquid', 'qwen', 'vision', 'smol', 'coder', 'embedding', 'embed', 'nomic-embed', 'bge-small'}
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def token_file(path):
    if not path.exists():
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, 'w') as out:
            out.write(secrets.token_urlsafe(32) + '\n')
    token = path.read_text().strip()
    if not re.fullmatch(r'[A-Za-z0-9_-]{43}', token):
        raise ValueError('Invalid media token file')
    return token


def parse_request(body):
    if not isinstance(body, dict) or set(body) - {'prompt', 'size', 'steps', 'seed', 'request_id'}:
        raise ValueError('Unexpected generation arguments')
    prompt = body.get('prompt')
    if not isinstance(prompt, str) or not prompt.strip() or len(prompt) > 1000 or '\x00' in prompt:
        raise ValueError('Supply a prompt of 1–1000 characters')
    size = body.get('size', '512x512')
    if size not in ('256x256', '512x512'):
        raise ValueError('Supported sizes: 256x256 and 512x512')
    steps = body.get('steps', 2)
    if type(steps) is not int or not 1 <= steps <= 4:
        raise ValueError('Steps must be an integer from 1 to 4')
    seed = body.get('seed', secrets.randbelow(2**31))
    if type(seed) is not int or not 0 <= seed < 2**31:
        raise ValueError('Invalid seed')
    request_id = body.get('request_id')
    if not isinstance(request_id, str) or not re.fullmatch(r'[A-Za-z0-9_-]{1,80}', request_id):
        raise ValueError('Invalid request_id')
    # v16 still asks for 256x256. Treat it as a legacy speed preset, not
    # a native resolution: SD-Turbo's recommended native size is 512x512.
    return prompt.strip(), 512, max(2, steps), seed, request_id


def parse_video_request(body):
    if not isinstance(body, dict) or set(body) - {'prompt', 'seed', 'request_id'}:
        raise ValueError('Unexpected video arguments; only the tested preview profile is available')
    prompt, _, _, seed, request_id = parse_request(body)
    return prompt, seed, request_id


def router_call(path, data=None):
    # No caller-supplied URLs; never send the token to the router.
    request = urllib.request.Request(ROUTER + path, data=data,
                                     headers={'Content-Type': 'application/json'})
    with OPENER.open(request, timeout=8) as response:
        return json.loads(response.read(128 * 1024))


def release_chat_memory():
    try:
        models = router_call('/models').get('data', [])
    except urllib.error.URLError as exc:
        if isinstance(exc.reason, ConnectionRefusedError):
            return  # The chat server is not running.
        raise RuntimeError('Could not check local model memory') from exc
    for model in models:
        if model.get('status', {}).get('value') in ('loaded', 'loading'):
            name = model.get('id')
            if name not in KNOWN_MODELS:
                raise RuntimeError('Unknown loaded model; release it before media generation')
            router_call('/models/unload?wait=1', json.dumps({'model': name}).encode())
    # Unload is asynchronous in some llama.cpp builds despite wait=1.
    # Wait for the actual status; never run diffusion while a chat model is resident.
    deadline = time.monotonic() + 20
    while True:
        remaining = router_call('/models').get('data', [])
        if all(m.get('status', {}).get('value') == 'unloaded' for m in remaining):
            return
        if time.monotonic() >= deadline:
            raise RuntimeError('Chat model still active; try again after it finishes')
        time.sleep(0.4)


def check_png(path, size):
    if path.stat().st_size > MAX_PNG:
        raise RuntimeError('Generated image is too large')
    data = path.read_bytes()
    if len(data) > MAX_PNG or len(data) < 33 or data[:8] != b'\x89PNG\r\n\x1a\n' or data[12:16] != b'IHDR':
        raise RuntimeError('No valid PNG generated')
    if struct.unpack('>II', data[16:24]) != (size, size):
        raise RuntimeError('Generated image has unexpected dimensions')
    return data


def image_model(root):
    # The installer checks the published SHA-256 before enabling Q8. Do not
    # load a missing or truncated optional download; keep the older Q4 model.
    q8 = root / 'sd-turbo-q8.gguf'
    try:
        if q8.is_file() and q8.stat().st_size == SD_TURBO_Q8_BYTES:
            return q8
    except OSError:
        pass
    return root / 'sd-turbo.gguf'


def image_quantization(model):
    return 'Q8_0' if model.name == 'sd-turbo-q8.gguf' else 'Q4_0'


def video_memory_budget(free_kib):
    # --max-ram limits managed weights, not all runtime allocations. Reserve
    # memory for the activations and Android while using disk-backed weights.
    free_mib = free_kib // 1024
    if free_mib < WAN_MIN_AVAILABLE_MIB:
        raise RuntimeError('Not enough RAM for Wan; retry when more memory is available')
    tenths = min(27, (free_mib - WAN_RESERVE_MIB) * 10 // 1024)
    return '%d.%d' % divmod(tenths, 10)


def image_command(root, prompt, size, steps, seed, output):
    # SD-Turbo is an epsilon-prediction model (not SD2 v-prediction).
    # Its original recipe uses Euler with trailing timestep spacing.
    model = image_model(root)
    command = [str(root / 'sd/b/bin/sd-cli'), '-m', str(model),
            '-p', prompt, '-W', str(size), '-H', str(size), '--steps', str(steps),
            '--prediction', 'eps', '--sampling-method', 'euler', '--scheduler', 'simple',
            '--cfg-scale', '1', '-t', '4', '--seed', str(seed), '-o', str(output)]
    # Q8's tested on-device profile uses mmap to reduce peak model memory.
    if image_quantization(model) == 'Q8_0':
        command.append('--mmap')
    return command


class Generator:
    def __init__(self, root, release=release_chat_memory):
        self.root = root
        self.release = release
        self.lock = threading.Lock()
        self.state = threading.Lock()
        self.current = None
        self.process = None
        self.cancelled = False

    def cancel(self, request_id):
        with self.state:
            if request_id != self.current:
                return False
            self.cancelled = True
            if self.process is not None and self.process.poll() is None:
                self.process.terminate()
            return True

    def video_ready(self):
        return all((self.root / 'wan' / name).is_file()
                   for name in ('dit.gguf', 't5.gguf', 'vae.safetensors'))

    def image_quantization(self):
        return image_quantization(image_model(self.root))

    def generate_video(self, args):
        prompt, seed, request_id = args
        if not self.video_ready():
            raise RuntimeError('Wan video model is not installed')
        if not self.lock.acquire(blocking=False):
            raise RuntimeError('Another media job is running')
        start = time.monotonic()
        try:
            with self.state:
                self.current, self.cancelled = request_id, False
            self.release()
            free_kib = next(int(line.split()[1]) for line in Path('/proc/meminfo').read_text().splitlines()
                            if line.startswith('MemAvailable:'))
            ram_budget = video_memory_budget(free_kib)
            with tempfile.TemporaryDirectory(prefix='wan-', dir=self.root) as temp:
                output = Path(temp) / 'video.avi'
                mp4 = Path(temp) / 'video.mp4'
                wan = self.root / 'wan'
                command = [str(self.root / 'sd/b/bin/sd-cli'), '-M', 'vid_gen',
                           '--diffusion-model', str(wan / 'dit.gguf'),
                           '--t5xxl', str(wan / 't5.gguf'), '--vae', str(wan / 'vae.safetensors'),
                           '--mmap', '--params-backend', 'disk', '--max-ram', ram_budget, '--vae-tiling',
                           '-p', prompt, '-W', '128', '-H', '128', '--video-frames', '5',
                           '--steps', '4', '--cfg-scale', '1', '--sampling-method', 'euler',
                           '-t', '4', '--seed', str(seed), '-o', str(output)]
                self.run_video_process(command, temp, 600)
                self.run_video_process(['ffmpeg', '-y', '-loglevel', 'error', '-i', str(output),
                                        '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-movflags',
                                        '+faststart', str(mp4)], temp, 30)
                if not mp4.is_file() or not 20 < mp4.stat().st_size <= MAX_MP4:
                    raise RuntimeError('No valid MP4 was generated')
                information = subprocess.run(['ffprobe', '-v', 'error', '-select_streams', 'v:0',
                                              '-show_entries', 'stream=width,height,nb_frames',
                                              '-of', 'json', str(mp4)], capture_output=True, timeout=15, check=True)
                stream = json.loads(information.stdout)['streams'][0]
                if (stream.get('width'), stream.get('height'), int(stream.get('nb_frames', 0))) != (128,128,5):
                    raise RuntimeError('Generated video did not match the preview profile')
                data = mp4.read_bytes()
                if data[4:8] != b'ftyp':
                    raise RuntimeError('No valid MP4 was generated')
                with self.state:
                    if self.cancelled:
                        raise RuntimeError('Video generation cancelled')
            return {'created': int(time.time()), 'data': [{'b64_json': base64.b64encode(data).decode()}],
                    'mime': 'video/mp4', 'width': 128, 'height': 128, 'frames': 5,
                    'seed': seed, 'steps': 4, 'seconds': round(time.monotonic() - start, 1)}
        finally:
            with self.state:
                self.current, self.process = None, None
            self.lock.release()

    def run_video_process(self, command, temp, timeout):
        with self.state:
            if self.cancelled:
                raise RuntimeError('Video generation cancelled')
            self.process = subprocess.Popen(command, cwd=temp, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            result = self.process.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()
            raise RuntimeError('Video generation timed out')
        with self.state:
            if self.cancelled:
                raise RuntimeError('Video generation cancelled')
        if result != 0:
            raise RuntimeError('Wan or video conversion failed')

    def generate(self, args):
        prompt, size, steps, seed, request_id = args
        if not self.lock.acquire(blocking=False):
            raise RuntimeError('Another image is being generated')
        start = time.monotonic()
        try:
            with self.state:
                self.current, self.cancelled = request_id, False
            self.release()
            free_kib = next(int(line.split()[1]) for line in Path('/proc/meminfo').read_text().splitlines()
                            if line.startswith('MemAvailable:'))
            if free_kib < 2200 * 1024:
                raise RuntimeError('Not enough available RAM; close other apps and retry')
            with tempfile.TemporaryDirectory(prefix='sd-', dir=self.root) as temp:
                output = Path(temp) / 'image.png'
                args = image_command(self.root, prompt, size, steps, seed, output)
                with self.state:
                    if self.cancelled:
                        raise RuntimeError('Image generation cancelled')
                    self.process = subprocess.Popen(args, cwd=temp, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                try:
                    result = self.process.wait(timeout=600)
                except subprocess.TimeoutExpired:
                    self.process.kill()
                    self.process.wait()
                    raise RuntimeError('Image generation timed out')
                with self.state:
                    if self.cancelled:
                        raise RuntimeError('Image generation cancelled')
                if result != 0 or not output.exists():
                    raise RuntimeError('SD-Turbo could not generate an image')
                image = check_png(output, size)
            return {'created': int(time.time()), 'data': [{'b64_json': base64.b64encode(image).decode()}],
                    'width': size, 'height': size, 'seed': seed, 'steps': steps,
                    'quantization': image_quantization(Path(args[2])),
                    'seconds': round(time.monotonic() - start, 1)}
        finally:
            with self.state:
                self.current, self.process = None, None
            self.lock.release()


class Handler(BaseHTTPRequestHandler):
    server_version = 'LocalChatMedia/1'
    def log_message(self, *_):
        pass  # Don't log prompts, tokens or other data.

    def reply(self, code, data):
        content = json.dumps(data, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Cache-Control', 'no-store')
        self.send_header('Content-Length', str(len(content)))
        self.end_headers()
        try:
            self.wfile.write(content)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def authorized(self):
        return not self.headers.get('Origin') and hmac.compare_digest(
            self.headers.get('Authorization', ''), 'Bearer ' + self.server.token)

    def do_GET(self):
        if self.path == '/health':
            self.reply(200, {'status': 'ready', 'model': 'SD-Turbo',
                             'quantization': self.server.generator.image_quantization(),
                             'video': self.server.generator.video_ready()})
        else:
            self.reply(404, {'error': 'Not found'})

    def do_POST(self):
        if not self.authorized():
            self.reply(401, {'error': 'Local media token required'})
            return
        if self.path not in ('/v1/images/generations', '/v1/images/cancel', '/v1/videos/generations', '/v1/videos/cancel'):
            self.reply(404, {'error': 'Not found'})
            return
        try:
            if self.headers.get('Content-Type', '').split(';')[0] != 'application/json':
                raise ValueError('Expected JSON')
            size = int(self.headers.get('Content-Length', '0'))
            if not 0 < size <= MAX_BODY:
                raise ValueError('Request too large or empty')
            body = json.loads(self.rfile.read(size))
            if self.path.endswith('/cancel'):
                token = body.get('request_id') if isinstance(body, dict) else None
                if not isinstance(token, str) or not re.fullmatch(r'[A-Za-z0-9_-]{1,80}', token):
                    raise ValueError('Invalid request_id')
                self.reply(200, {'cancelled': self.server.generator.cancel(token)})
            elif self.path == '/v1/videos/generations':
                self.reply(200, self.server.generator.generate_video(parse_video_request(body)))
            else:
                self.reply(200, self.server.generator.generate(parse_request(body)))
        except (ValueError, UnicodeError) as exc:
            self.reply(400, {'error': str(exc)})
        except RuntimeError as exc:
            self.reply(409, {'error': str(exc)})
        except Exception:
            self.reply(500, {'error': 'Local media operation failed'})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=ROOT)
    args = parser.parse_args()
    root = args.root.expanduser().resolve()
    if not (root / 'sd/b/bin/sd-cli').is_file() or not image_model(root).is_file():
        raise SystemExit('Install the local SD-Turbo executable and model first')
    server = ThreadingHTTPServer(('127.0.0.1', 18089), Handler)
    server.token = token_file(root / 'media.token')
    server.generator = Generator(root)
    print('Local media service ready on 127.0.0.1:18089', flush=True)
    server.serve_forever()


if __name__ == '__main__':
    main()
