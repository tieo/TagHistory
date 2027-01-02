#!/usr/bin/env python3
"""Serve an inert NeuAuth test page through a private Neuland browser loopback.

Open the printed URL in the "accounts" browser: "render" sends loopback
requests through its SOCKS proxy, so the page does not load there.
"""

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import re
import select
import shlex
import subprocess
import sys
import threading
import uuid


REMOTE_RELAY = r"""
set -eu
socket=$1
port=$2
socat=$3
marker=$4
relay=
cleanup() {
    if test -n "$relay"; then
        kill "$relay" 2>/dev/null || true
        wait "$relay" 2>/dev/null || true
    fi
    if test -S "$socket"; then unlink "$socket"; fi
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM
pid=$(pgrep -x neuland-server)
case "$pid" in
    ''|*[!0-9]*) echo "Expected one Neuland server process" >&2; exit 1 ;;
esac
url="http://127.0.0.1:$port/$marker"
nsenter -t "$pid" -n "$socat" \
    "TCP4-LISTEN:$port,bind=127.0.0.1,reuseaddr,fork" "UNIX-CONNECT:$socket" &
relay=$!
body=$(nsenter -t "$pid" -n curl --noproxy '*' -fsS --max-time 2 \
    --retry 4 --retry-delay 1 --retry-connrefused "$url")
case "$body" in
    *"$marker"*) printf '%s\n' "$url" ;;
    *) echo "Neuland namespace preflight reached a different page" >&2; exit 1 ;;
esac
read -r -t 600 _ || true
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("browser_ssh", help="SSH destination with access to Neuland's network namespace")
    parser.add_argument("--remote-socat", default="socat", help="socat executable on the browser host")
    args = parser.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_][a-zA-Z0-9_.@:-]*", args.browser_ssh):
        parser.error("browser_ssh must be an SSH host or user@host")

    marker = f"taghistory-fixture-{uuid.uuid4().hex}"
    remote_socket = f"/tmp/{marker}.sock"
    page = f"<!doctype html><title>TagHistory NeuAuth fixture</title><h1>{marker}</h1>".encode()

    class FixtureHandler(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path != f"/{marker}":
                self.send_error(404)
                return
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(page)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(page)

        def log_message(self, *_):
            pass

    with ThreadingHTTPServer(("127.0.0.1", 0), FixtureHandler) as server:
        port = server.server_port
        serving = threading.Thread(target=server.serve_forever)
        serving.start()
        try:
            remote = shlex.join(["bash", "-c", REMOTE_RELAY, "relay", remote_socket, str(port), args.remote_socat, marker])
            with subprocess.Popen(
                [
                    "ssh", "-T", "-o", "BatchMode=yes", "-o", "ExitOnForwardFailure=yes",
                    "-o", "ConnectTimeout=5", "-o", "ServerAliveInterval=10",
                    "-o", "ServerAliveCountMax=2", "-o", "ControlMaster=no",
                    "-R", f"{remote_socket}:127.0.0.1:{port}", args.browser_ssh, remote,
                ],
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True,
            ) as relay:
                try:
                    url = relay.stdout.readline().strip()
                    if url != f"http://127.0.0.1:{port}/{marker}":
                        raise SystemExit("Neuland namespace preflight failed")
                    print(url, flush=True)
                    print('Open it in the "accounts" browser. Press Enter to close the fixture and relay.', flush=True)
                    if select.select([sys.stdin], [], [], 600)[0]:
                        sys.stdin.readline()
                finally:
                    relay.stdin.close()
                    try:
                        relay.wait(timeout=5)
                    except subprocess.TimeoutExpired:
                        relay.kill()
                        relay.wait()
                if relay.returncode:
                    raise SystemExit(relay.returncode)
        finally:
            server.shutdown()
            serving.join()


if __name__ == "__main__":
    main()
