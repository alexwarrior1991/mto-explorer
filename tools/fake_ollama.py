"""Ollama falso para provocar fallos a mano (fase 7). Solo la biblioteca estándar de Python.

Contesta a POST /api/chat como Ollama, pero hace lo que diga el fichero de modo, que se relee en cada
petición (se cambia sin reiniciar):

    ok                  contesta "Hola, soy el Ollama falso."
    sleep:SEG           tarda SEG segundos y contesta
    err:CODIGO:TEXTO    responde con ese código HTTP y {"error": TEXTO}
    failfirst:N:CODIGO  las N primeras peticiones fallan con CODIGO; las siguientes, ok

Cada petición se escribe en la consola: número, modo, cuántos mensajes llevaba y la hora. Así se ve
cuántas veces llama la aplicación al modelo por cada pregunta.

Uso (con Ollama de verdad parado, o en otro puerto con OLLAMA_URL):
    echo ok > /tmp/modo.txt
    python3 tools/fake_ollama.py 11434 /tmp/modo.txt
    echo "err:500:roto" > /tmp/modo.txt     # en otra terminal
"""
import http.server
import json
import sys
import threading
import time

PORT = int(sys.argv[1])
MODE_FILE = sys.argv[2]
lock = threading.Lock()
count = 0


def reply(handler, code, body):
    out = json.dumps(body).encode()
    handler.send_response(code)
    handler.send_header("Content-Type", "application/json")
    handler.send_header("Content-Length", str(len(out)))
    handler.end_headers()
    handler.wfile.write(out)


def answer(handler, model, text):
    reply(handler, 200, {
        "model": model, "created_at": "2026-01-01T00:00:00Z",
        "message": {"role": "assistant", "content": text},
        "done": True, "done_reason": "stop", "prompt_eval_count": 10, "eval_count": 5,
    })


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        reply(self, 200, {"models": []})

    def do_POST(self):
        global count
        length = int(self.headers.get("Content-Length", 0))
        body = json.loads(self.rfile.read(length) or b"{}")
        with open(MODE_FILE) as f:
            mode = f.read().strip()
        with lock:
            count += 1
            n = count
        print(f"#{n} modo={mode} mensajes={len(body.get('messages', []))} {time.strftime('%H:%M:%S')}", flush=True)
        model = body.get("model", "falso")

        if mode.startswith("err:"):
            _, code, text = mode.split(":", 2)
            return reply(self, int(code), {"error": text})
        if mode.startswith("sleep:"):
            time.sleep(float(mode.split(":")[1]))
            return answer(self, model, "Tarde, pero contesto.")
        if mode.startswith("failfirst:"):
            _, failures, code = mode.split(":")
            if n <= int(failures):
                return reply(self, int(code), {"error": f"fallo {n}"})
            return answer(self, model, f"Contesto a la petición {n}.")
        return answer(self, model, "Hola, soy el Ollama falso.")


http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
