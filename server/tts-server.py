#!/usr/bin/env python3
"""Jarvis voice server for the Mac.

Runs a tiny VITS (Piper) Russian voice and answers POST /tts {"text": "..."} with a WAV.
The phone keeps the model off its own storage and only plays what comes back.

Setup (Mac):

    brew install python@3.12
    python3 -m venv ~/.jarvis-tts && source ~/.jarvis-tts/bin/activate
    pip install sherpa-onnx numpy

    cd ~ && mkdir -p models && cd models
    # Piper Russian voice for sherpa-onnx (about 60 MB) and espeak-ng data
    curl -LO https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-ru_RU-irina-medium.tar.bz2
    tar xjf vits-piper-ru_RU-irina-medium.tar.bz2
    curl -LO https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/espeak-ng-data.tar.bz2
    tar xjf espeak-ng-data.tar.bz2

    python3 tts-server.py --model ~/models/vits-piper-ru_RU-irina-medium --data ~/models/espeak-ng-data

Then open http://<mac-ip>:8080 in a browser: you should see the status line.
In the app: Settings -> Jarvis voice -> http://<mac-ip>:8080
"""

import argparse
import glob
import io
import json
import os
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import numpy as np
import sherpa_onnx

TTS = None


def build_tts(model_dir: str, data_dir: str, threads: int):
    onnx = sorted(glob.glob(os.path.join(model_dir, "*.onnx")))
    if not onnx:
        raise SystemExit(f"no .onnx in {model_dir}")
    config = sherpa_onnx.OfflineTtsConfig(
        model=sherpa_onnx.OfflineTtsModelConfig(
            vits=sherpa_onnx.OfflineTtsVitsModelConfig(
                model=onnx[0],
                tokens=os.path.join(model_dir, "tokens.txt"),
                data_dir=data_dir,
            ),
            num_threads=threads,
        ),
        max_num_sentences=2,
    )
    return sherpa_onnx.OfflineTts(config)


def wav_bytes(samples: np.ndarray, sample_rate) -> bytes:
    rate = int(sample_rate or 0) or int(getattr(TTS, "sample_rate", 0) or 0) or 22050
    pcm = np.clip(samples, -1.0, 1.0)
    pcm = (pcm * 32767).astype(np.int16)
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(rate)
        out.writeframes(pcm.tobytes())
    return buffer.getvalue()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        print(fmt % args)

    def do_GET(self):
        body = b"jarvis-tts ok"
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        if not self.path.startswith("/tts"):
            self.send_error(404)
            return
        length = int(self.headers.get("Content-Length", "0"))
        try:
            payload = json.loads(self.rfile.read(length) or b"{}")
            text = str(payload.get("text", "")).strip()[:700]
        except Exception:
            self.send_error(400, "bad json")
            return
        if not text:
            self.send_error(400, "empty text")
            return
        audio = TTS.generate(text, sid=0, speed=1.0)
        data = wav_bytes(audio.samples, getattr(audio, "sample_rate", 0))
        self.send_response(200)
        self.send_header("Content-Type", "audio/wav")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--model", required=True, help="directory of the piper voice (onnx + tokens)")
    parser.add_argument("--data", required=True, help="path to espeak-ng-data")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--threads", type=int, default=2)
    args = parser.parse_args()

    global TTS
    TTS = build_tts(args.model, args.data, args.threads)
    print(f"jarvis-tts listening on :{args.port}, sample rate {TTS.sample_rate}")
    ThreadingHTTPServer(("0.0.0.0", args.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
