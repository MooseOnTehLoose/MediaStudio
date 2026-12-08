"""Run the real Media Studio server (launchpad/image-ui/server.py) on port 8099 with a fake Kubernetes API and fake engines,
to try the Android app without the GPU node: python3 tools/dev_server.py <path to a launchpad checkout>
Sign in as admin / admin-pass-1; from the emulator the server is http://10.0.2.2:8099. FLUX.1 schnell (card 0) and Wan 2.1 1.3B (card 1)
start deployed; a model deployed from the app "downloads" for 20 s, loads for 10 s, then is ready. Results are dummy pictures, a test clip and a tone.
State lives in this folder (users.json, settings.json, clip.mp4); needs PyYAML, and ffmpeg for the video clip."""
import base64, io, json, math, os, struct, sys, time, wave, zlib
REPO = sys.argv[1]
HERE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "dev-state")
os.makedirs(HERE, exist_ok=True)
if not os.path.exists(os.path.join(HERE, "clip.mp4")):
    import subprocess
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=320x192:rate=24", "-t", "2", "-pix_fmt", "yuv420p", os.path.join(HERE, "clip.mp4")], check=True)
sys.path.insert(0, os.path.join(REPO, "image-ui"))
os.environ.update({"SITE_USER": "admin", "SITE_PASSWORD": "admin-pass-1", "USERS_FILE": HERE + "/users.json", "SETTINGS_FILE": HERE + "/settings.json",
                   "MEDIA_RECIPES": os.path.join(REPO, "media-recipes"), "PORT": "8099", "GPU_COUNT": "3"})
import server as S

DEPS = {}   # model id -> {"created": t, "cards": [...], "mode": m}
START = {"flux1-schnell": (0, None), "wan21-t2v-1.3b": (1, None)}   # pre-deployed
for mid, (card, mode) in START.items():
    DEPS[mid] = {"created": time.time() - 999, "cards": [card], "mode": mode}

def fake_k8s(method, path, body=None, text=False, ctype="application/json"):
    if "/log" in path:
        return "fake log line 1\nPROGRESS 1 2\nengine started\n" if text else {}
    if method == "GET" and "/deployments" in path and "image-engine" in path:
        return {"items": [{"metadata": {"name": "img-" + k, "labels": {"image-model": k}, "annotations": {"image-ui/card": ",".join(map(str, v["cards"])), "image-ui/mode": v["mode"] or "", "image-ui/deployed": "x"}}} for k, v in DEPS.items()]}
    if method == "GET" and "/pods" in path and "image-engine" in path:
        out = []
        for k, v in DEPS.items():
            age = time.time() - v["created"]
            md = {"name": "img-%s-pod" % k, "labels": {"image-model": k}, "creationTimestamp": "2026-12-08T00:00:00Z"}
            if age < 20:
                st = {"initContainerStatuses": [{"name": "fetch", "state": {"running": {}}}]}
            elif age < 30:
                st = {"containerStatuses": [{"ready": False, "state": {"running": {}}, "restartCount": 0}], "podIP": "10.0.0.1"}
            else:
                st = {"containerStatuses": [{"ready": True, "state": {"running": {}}, "restartCount": 0}], "podIP": "10.0.0.1"}
            out.append({"metadata": md, "status": st})
        return {"items": out}
    if method == "POST" and path.endswith("/deployments"):
        mid = body["metadata"]["labels"]["image-model"]
        ann = body["metadata"].get("annotations", {})
        DEPS[mid] = {"created": time.time(), "cards": [int(x) for x in ann.get("image-ui/card", "0").split(",") if x], "mode": ann.get("image-ui/mode")}
        return {}
    if method == "DELETE" and "/deployments/img-" in path:
        DEPS.pop(path.split("/deployments/img-")[1].split("?")[0], None)
        return {}
    return "" if text else {}

def png(w, h, seed=0):
    raw = b"".join(b"\x00" + bytes(v for x in range(w) for v in ((x * 255 // w + seed * 40) % 256, y * 255 // h, 160)) for y in range(h))
    def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")

def fake_engine(eng, payload, timeout=900):
    time.sleep(3)
    w, h = [int(x) // 4 for x in str(payload.get("size", "1024x1024")).split("x")]
    return 200, json.dumps({"data": [{"b64_json": base64.b64encode(png(w, h, int(payload.get("seed") or 0))).decode()}]}).encode()

def fake_edit(eng, fields, ref, timeout=900):
    return fake_engine(eng, {"size": fields.get("size") if "x" in str(fields.get("size")) else "512x512", "seed": 3})

def fake_video(eng, fields, timeout=3600):
    time.sleep(5)
    return 200, open(os.path.join(HERE, "clip.mp4"), "rb").read()

def fake_audio(eng, req, timeout=1800):
    time.sleep(2)
    b = io.BytesIO()
    with wave.open(b, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000)
        w.writeframes(b"".join(struct.pack("<h", int(8000 * math.sin(i * 2 * math.pi * 440 / 16000))) for i in range(16000 * 2)))
    return 200, b.getvalue()

S.k8s = fake_k8s
S.engine_call = fake_engine
S.edit_call = fake_edit
S.video_call = fake_video
S.audio_call = fake_audio
S.cards_in_use_elsewhere = lambda cards: []
S.warm = lambda eng: None
S.license_status = lambda m, t: {"accepted": True, "url": None}

import signal, threading
from http.server import ThreadingHTTPServer
S.settings_load()
threading.Thread(target=S.monitor, daemon=True).start()
print("serving on 8099", flush=True)
ThreadingHTTPServer(("0.0.0.0", 8099), S.H).serve_forever()
