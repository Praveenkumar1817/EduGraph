"""Circuit breaker behaviour, against real sockets: a stub Ollama and a port nobody listens on."""
import json
import socket
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest

from app.services import ollama_client as module
from app.services.ollama_client import CONNECT_TIMEOUT_SECONDS, STATUS_TTL_SECONDS, OllamaClient

FAST = 0.1


@pytest.fixture
def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


@pytest.fixture
def ollama():
    """A stub that listens on 127.0.0.1 only, as Ollama does by default."""
    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            server.requests.append(json.loads(self.rfile.read(int(self.headers["Content-Length"]))))
            server.release.wait(5)
            body = server.reply
            self.send_response(server.status)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            try:
                self.wfile.write(body)
            except OSError:
                pass  # The client gave up waiting

        def log_message(self, *args):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    server.requests, server.status, server.reply = [], 200, json.dumps({"response": " hello "}).encode()
    server.release = threading.Event()
    server.release.set()
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield server
    server.release.set()
    server.shutdown()
    server.server_close()


def client_for(port, enabled=True):
    return OllamaClient(f"http://localhost:{port}/api/generate", "test-model", enabled)


def expire(client):
    client._checked_at -= STATUS_TTL_SECONDS + 1


def wait_for_refresh(client):
    deadline = time.monotonic() + 3
    while client._refreshing and time.monotonic() < deadline:
        time.sleep(0.01)
    assert not client._refreshing


def timed(call):
    start = time.perf_counter()
    result = call()
    return result, time.perf_counter() - start


def count_probes(client, monkeypatch):
    calls, probe = [], client._probe
    monkeypatch.setattr(client, "_probe", lambda: calls.append(1) or probe())
    return calls


def test_first_check_of_an_absent_ollama_is_bounded_by_the_connect_timeout(free_port):
    available, seconds = timed(client_for(free_port).is_available)
    assert available is False
    assert seconds < CONNECT_TIMEOUT_SECONDS + 0.2


def test_absent_ollama_costs_later_calls_nothing(free_port, monkeypatch):
    client = client_for(free_port)
    probes = count_probes(client, monkeypatch)
    client.is_available()
    for _ in range(5):
        reply, seconds = timed(lambda: client.generate("hi", timeout=10))
        assert reply == ""
        assert seconds < FAST
    assert len(probes) == 1


def test_recheck_after_expiry_does_not_make_the_caller_wait(free_port, monkeypatch):
    client = client_for(free_port)
    probes = count_probes(client, monkeypatch)
    client.is_available()
    expire(client)
    for _ in range(3):
        reply, seconds = timed(lambda: client.generate("hi", timeout=10))
        assert reply == ""
        assert seconds < FAST
    wait_for_refresh(client)
    assert len(probes) == 2


def test_ollama_started_later_is_picked_up_after_expiry(ollama):
    client = client_for(ollama.server_port)
    client._record(False)
    assert client.generate("hi", timeout=5) == ""
    expire(client)
    client.is_available()
    wait_for_refresh(client)
    assert client.generate("hi", timeout=5) == "hello"


def test_running_ollama_answers_without_waiting_for_the_unused_ipv6_address(ollama):
    client = client_for(ollama.server_port)
    reply, seconds = timed(lambda: client.generate("hi", timeout=5))
    assert reply == "hello"
    assert seconds < 0.5
    assert ollama.requests == [{"model": "test-model", "prompt": "hi", "stream": False}]


def test_disabled_client_never_touches_the_network(ollama, monkeypatch):
    monkeypatch.setattr(module, "_connect", lambda *args: pytest.fail("connected while disabled"))
    client = client_for(ollama.server_port, enabled=False)
    assert client.is_available() is False
    assert client.generate("hi", timeout=5) == ""


def test_a_hung_ollama_opens_the_circuit(ollama):
    ollama.release.clear()
    client = client_for(ollama.server_port)
    reply, seconds = timed(lambda: client.generate("hi", timeout=0.3))
    assert reply == ""
    assert seconds < 1
    reply, seconds = timed(lambda: client.generate("hi", timeout=10))
    assert reply == ""
    assert seconds < FAST
    assert len(ollama.requests) == 1


def test_ollama_that_dies_while_cached_as_available_opens_the_circuit(free_port):
    client = client_for(free_port)
    client._record(True)
    reply, seconds = timed(lambda: client.generate("hi", timeout=10))
    assert reply == ""
    assert seconds < CONNECT_TIMEOUT_SECONDS + 0.2
    assert client.is_available() is False


@pytest.mark.parametrize("status, reply", [
    (404, b'{"error":"model not found"}'),
    (200, b"not json"),
    (200, b"[]"),
    (200, b"{}"),
])
def test_an_error_reply_falls_back_but_keeps_the_circuit_closed(ollama, status, reply):
    ollama.status, ollama.reply = status, reply
    client = client_for(ollama.server_port)
    assert client.generate("hi", timeout=5) == ""
    assert client.is_available() is True


def test_concurrent_first_calls_share_one_probe(free_port, monkeypatch):
    client = client_for(free_port)
    probes = count_probes(client, monkeypatch)
    threads = [threading.Thread(target=client.is_available) for _ in range(8)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    assert len(probes) == 1


@pytest.mark.parametrize("value, expected", [("false", False), ("0", False), ("TRUE", True), (None, True)])
def test_enabled_flag_is_read_from_the_environment(monkeypatch, value, expected):
    import importlib
    from app import config

    # An empty value would count as "set", so the default case removes the variable instead.
    monkeypatch.delenv("OLLAMA_ENABLED", raising=False)
    monkeypatch.setattr("dotenv.load_dotenv", lambda *a, **k: False)
    if value is not None:
        monkeypatch.setenv("OLLAMA_ENABLED", value)
    try:
        assert importlib.reload(config).OLLAMA_ENABLED is expected
    finally:
        monkeypatch.undo()
        importlib.reload(config)
