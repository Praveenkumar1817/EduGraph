"""Runs programs of students in a throwaway container and compares what they print with what is expected.

The program is never executed in this process or on this machine's file system. The container has no network, a
read-only root, no capabilities, an unprivileged user, and limits for memory, processes, processor and time. It gets
the inputs of the tests but never the expected outputs, so nothing in it can tell a program what to print.
"""
import base64
import io
import logging
import subprocess
import tarfile
import threading
import time
import uuid
from typing import Dict, List, Optional, Sequence

from app import config
from app.knowledge.coding import Test

logger = logging.getLogger(__name__)

MAX_CODE_CHARS = 20_000
_MAX_OUTPUT = 65_536
_SHOWN = 400
_START_SECONDS = 20
_STATUS_TTL = 60.0

# file, how to compile (or None), how to run, seconds per test
LANGUAGES = {
    "python": ("main.py", None, "python3 -I -B main.py", 4),
    "java": ("Main.java", "javac -J-Xmx200m -J-XX:+UseSerialGC -encoding UTF-8 Main.java", "java -Xmx200m -Xss16m -XX:+UseSerialGC -cp . Main", 5),
    "cpp": ("main.cpp", "g++ -std=c++20 -O2 -o main main.cpp", "./main", 2),
}
STARTERS = {
    "python": "import sys\n\ndef solve(lines):\n    # return what has to be printed\n    return \"\"\n\nprint(solve(sys.stdin.read().split(\"\\n\")))\n",
    "java": "import java.io.*;\nimport java.util.*;\n\npublic class Main {\n    public static void main(String[] args) throws IOException {\n"
            "        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));\n        // read with in.readLine() and print the result\n    }\n}\n",
    "cpp": "#include <bits/stdc++.h>\nusing namespace std;\n\nint main() {\n    ios::sync_with_stdio(false);\n    cin.tie(nullptr);\n    // read from cin and print to cout\n}\n",
}

_slots = threading.BoundedSemaphore(config.CODE_SANDBOX_PARALLEL)


class Sandbox:
    def __init__(self):
        self._lock = threading.Lock()
        self._available: Optional[bool] = None
        self._checked_at = 0.0

    def is_available(self) -> bool:
        if not config.CODE_SANDBOX_ENABLED:
            return False
        with self._lock:
            if self._available is None or time.monotonic() - self._checked_at > _STATUS_TTL:
                self._available = self._probe()
                self._checked_at = time.monotonic()
            return self._available

    @staticmethod
    def _probe() -> bool:
        try:
            found = subprocess.run(["docker", "image", "inspect", "--format", "{{.Id}}", config.CODE_SANDBOX_IMAGE],
                                   capture_output=True, timeout=5)
            return found.returncode == 0
        except (OSError, subprocess.SubprocessError):
            return False

    def run(self, language: str, code: str, tests: Sequence[Test]) -> dict:
        """What each test led to. Raises ValueError if the language or the code cannot be accepted."""
        if language not in LANGUAGES:
            raise ValueError(f"Unsupported language. Use one of: {', '.join(LANGUAGES)}")
        if not code.strip() or len(code) > MAX_CODE_CHARS or "\0" in code:
            raise ValueError(f"The program has to have 1 to {MAX_CODE_CHARS} characters")
        if not self.is_available():
            return _result("NOT_EXECUTED", "The code was not executed, because no sandbox is available. Nothing is known about its correctness.")
        with _slots:
            return self._execute(language, code, tests)

    @staticmethod
    def _execute(language: str, code: str, tests: Sequence[Test]) -> dict:
        file, _, _, seconds = LANGUAGES[language]
        name = f"edugraph-run-{uuid.uuid4().hex[:12]}"
        memory = f"{config.CODE_SANDBOX_MEMORY_MB}m"
        command = [
            "docker", "run", "--rm", "-i", "--init", "--name", name, "--pull", "never", "--network", "none", "--read-only",
            "--tmpfs", "/work:rw,exec,nosuid,nodev,size=64m,mode=1777", "--tmpfs", "/tmp:rw,noexec,nosuid,nodev,size=16m",
            "--memory", memory, "--memory-swap", memory, "--cpus", "1", "--pids-limit", "64", "--cap-drop", "ALL",
            "--security-opt", "no-new-privileges", "--ulimit", "core=0", "--ulimit", "fsize=33554432", "--user", "65534:65534",
            "--workdir", "/work", config.CODE_SANDBOX_IMAGE, "sh", "-c", _script(language, len(tests))]
        try:
            done = subprocess.run(command, input=_archive(file, code, tests), capture_output=True,
                                  timeout=_START_SECONDS + (seconds + 1) * len(tests))
        except subprocess.TimeoutExpired:
            subprocess.run(["docker", "kill", name], capture_output=True, timeout=10)
            return _result("ERROR", "The program had to be stopped, because it kept the sandbox busy. No test result was recorded.")
        except OSError as exc:
            logger.error("The sandbox could not be started: %s", type(exc).__name__)
            return _result("NOT_EXECUTED", "The code was not executed, because the sandbox could not be started.")
        return _read(done.stdout.decode("utf-8", "replace"), done.returncode, tests, seconds)


def _script(language: str, count: int) -> str:
    _, compile_, run, seconds = LANGUAGES[language]
    build = (f"if ! timeout 15 {compile_} > /work/build.log 2>&1; then echo \"C $(head -c 4000 /work/build.log | base64 -w0)\"; exit 0; fi\n"
             if compile_ else "")
    return (
        "tar xf - -C /work || exit 90\n" + build +
        f"i=0; while [ $i -lt {count} ]; do\n"
        "s=$(date +%s%N)\n"
        f"timeout -k 0.5 {seconds} {run} < in.$i > /work/out 2> /work/err; r=$?\n"
        "e=$(date +%s%N)\n"
        f"echo \"T $i $r $(( (e-s)/1000000 )) $(head -c {_MAX_OUTPUT} /work/out | base64 -w0) . $(tail -c 1500 /work/err | base64 -w0)\"\n"
        "i=$((i+1)); done\n")


def _archive(file: str, code: str, tests: Sequence[Test]) -> bytes:
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w") as tar:
        for name, text in [(file, code), *((f"in.{n}", t.stdin) for n, t in enumerate(tests))]:
            data = text.encode("utf-8")
            info = tarfile.TarInfo(name)
            info.size, info.mode = len(data), 0o644
            tar.addfile(info, io.BytesIO(data))
    return buffer.getvalue()


def _text(encoded: str) -> str:
    try:
        return base64.b64decode(encoded).decode("utf-8", "replace")
    except ValueError:
        return ""


def _same(actual: str, expected: str) -> bool:
    def lines(text: str) -> List[str]:
        return [line.rstrip() for line in text.rstrip().split("\n")]
    return lines(actual) == lines(expected)


def _read(log: str, code: int, tests: Sequence[Test], seconds: int) -> dict:
    rows: Dict[int, List[str]] = {}
    for line in log.splitlines():
        parts = line.split(" ")
        if parts[0] == "C":
            return _result("COMPILE_ERROR", _text(parts[1])[:4000])
        if parts[0] == "T" and len(parts) >= 7 and parts[1].isdigit() and "." in parts:
            rows.setdefault(int(parts[1]), parts)
    if len(rows) != len(tests):
        logger.error("The sandbox ended with code %s after %d of %d tests", code, len(rows), len(tests))
        return _result("ERROR", "The sandbox stopped before all tests were finished. No test result was recorded.")
    outcomes = []
    for n, test in enumerate(tests):
        _, _, returned, ms, out, _, err = rows[n][:7]
        actual, error = _text(out), _text(err)
        if returned == "124" or (returned == "137" and int(ms) >= seconds * 1000):
            outcome = "TIME_LIMIT"
        elif returned == "137" or "MemoryError" in error or "OutOfMemoryError" in error or "bad_alloc" in error:
            outcome = "MEMORY_LIMIT"
        elif returned != "0":
            outcome = "RUNTIME_ERROR"
        else:
            outcome = "PASSED" if _same(actual, test.expected) else "WRONG_OUTPUT"
        shown = {} if test.hidden else {"stdin": test.stdin[:_SHOWN], "expected": test.expected[:_SHOWN], "actual": actual[:_SHOWN],
                                        "error": error[-_SHOWN:] if outcome == "RUNTIME_ERROR" else None}
        outcomes.append({"name": test.name if not test.hidden or outcome == "PASSED" else _hint(test), "hidden": test.hidden,
                         "kind": "LARGE" if test.large else "EDGE" if test.edge else "ORDINARY", "outcome": outcome, "ms": int(ms), **shown})
    return _result("EXECUTED", None, outcomes)


def _hint(test: Test) -> str:
    """What kind of hidden test failed. Its input stays hidden."""
    return "hidden test: " + test.name


def _result(status: str, message: Optional[str], tests: Sequence[dict] = ()) -> dict:
    return {"status": status, "message": message, "tests": list(tests),
            "passed": sum(t["outcome"] == "PASSED" for t in tests), "total": len(tests)}


sandbox = Sandbox()
