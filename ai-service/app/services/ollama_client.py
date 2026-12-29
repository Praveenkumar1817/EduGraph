"""Single entry point to the optional local Ollama server, guarded by a circuit breaker.

Ollama is an enhancement: every caller has a local fallback. So the rule here is that an
absent Ollama must never make a request wait. On Windows a refused loopback connection takes
about 2 seconds per address, which is why connecting has its own short timeout, separate from
the time a running model is given to answer.
"""
import http.client
import json
import logging
import select
import socket
import ssl
import threading
import time
from typing import Optional
from urllib.parse import urlsplit

from app import config

logger = logging.getLogger(__name__)

CONNECT_TIMEOUT_SECONDS = 0.3
STATUS_TTL_SECONDS = 60.0


def _connect(host: str, port: int, timeout: float) -> socket.socket:
    """Connect to whichever address of `host` answers first, within `timeout` overall.

    `localhost` resolves to ::1 and 127.0.0.1 while Ollama listens on only one of them. Trying
    them in turn would spend the whole timeout on the silent one, so they are tried together.
    """
    pending = []
    try:
        for family, kind, proto, _, address in socket.getaddrinfo(host, port, type=socket.SOCK_STREAM):
            try:
                sock = socket.socket(family, kind, proto)
            except OSError:
                continue  # Address family not supported on this machine
            pending.append(sock)
            sock.setblocking(False)
            sock.connect_ex(address)

        deadline = time.monotonic() + timeout
        while pending:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                break
            # Windows reports a failed connect in the third set, other systems in the second.
            _, writable, failed = select.select([], pending, pending, remaining)
            for sock in set(writable) | set(failed):
                pending.remove(sock)
                if sock.getsockopt(socket.SOL_SOCKET, socket.SO_ERROR) == 0 and sock not in failed:
                    return sock
                sock.close()
        raise ConnectionError(f"No connection to {host}:{port} within {timeout}s")
    finally:
        for sock in pending:
            sock.close()


class OllamaClient:
    def __init__(self, url: str, model: str, enabled: bool = True):
        parts = urlsplit(url)
        self.enabled = enabled
        self.model = model
        self._https = parts.scheme == "https"
        self._host = parts.hostname or "localhost"
        self._port = parts.port or (443 if self._https else 80)
        self._path = (parts.path or "/") + (f"?{parts.query}" if parts.query else "")
        self._lock = threading.Lock()
        self._available: Optional[bool] = None  # None until the first check
        self._checked_at = 0.0
        self._refreshing = False

    def is_available(self) -> bool:
        """Cached status. A known-absent Ollama is re-checked in the background, never by the caller."""
        if not self.enabled:
            return False
        with self._lock:
            if self._available is not None and time.monotonic() - self._checked_at < STATUS_TTL_SECONDS:
                return self._available
            if self._available is False:
                if not self._refreshing:
                    self._refreshing = True
                    threading.Thread(target=self._refresh, name="ollama-probe", daemon=True).start()
                return False
            # Unknown, or last seen running: worth one bounded wait.
            self._record(self._probe())
            return self._available

    def generate(self, prompt: str, timeout: float) -> str:
        """The model's reply, or "" if Ollama is disabled, absent, too slow or returns an error."""
        if not self.is_available():
            return ""
        try:
            conn = self._open(timeout)
            try:
                payload = json.dumps({"model": self.model, "prompt": prompt, "stream": False})
                conn.request("POST", self._path, payload.encode("utf-8"), {"Content-Type": "application/json"})
                response = conn.getresponse()
                body = response.read()
            finally:
                conn.close()
        except (OSError, http.client.HTTPException) as exc:
            logger.warning("Ollama call failed (%s); using local fallbacks for %ds", exc, STATUS_TTL_SECONDS)
            with self._lock:
                self._record(False)
            return ""

        # It answered, so an error here (such as a model that is not pulled) is not an outage.
        if response.status != 200:
            logger.warning("Ollama returned HTTP %d: %s", response.status, body[:200])
            return ""
        try:
            return (json.loads(body).get("response") or "").strip()
        except (ValueError, AttributeError):
            logger.warning("Ollama returned an unreadable reply")
            return ""

    def _open(self, timeout: float) -> http.client.HTTPConnection:
        sock = _connect(self._host, self._port, CONNECT_TIMEOUT_SECONDS)
        try:
            sock.settimeout(timeout)
            if self._https:
                sock = ssl.create_default_context().wrap_socket(sock, server_hostname=self._host)
        except Exception:
            sock.close()
            raise
        conn = http.client.HTTPConnection(self._host, self._port, timeout=timeout)
        conn.sock = sock
        return conn

    def _probe(self) -> bool:
        try:
            _connect(self._host, self._port, CONNECT_TIMEOUT_SECONDS).close()
            return True
        except OSError:
            return False

    def _refresh(self) -> None:
        available = False
        try:
            available = self._probe()
        finally:
            with self._lock:
                self._record(available)
                self._refreshing = False

    def _record(self, available: bool) -> None:
        """Caller holds the lock."""
        if available != self._available:
            logger.info("Ollama is %s", "available" if available else "unavailable; using local fallbacks")
        self._available = available
        self._checked_at = time.monotonic()


ollama_client = OllamaClient(config.OLLAMA_URL, config.OLLAMA_MODEL, config.OLLAMA_ENABLED)
