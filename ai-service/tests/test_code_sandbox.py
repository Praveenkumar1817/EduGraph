"""The sandbox itself, with real containers. Skipped where Docker or the image is missing."""
import inspect

import pytest

from app.knowledge import coding
from app.services import code_sandbox
from app.services.code_sandbox import Sandbox, sandbox

needs_docker = pytest.mark.skipif(not sandbox.is_available(), reason="Docker or the image edugraph-sandbox:1 is not available")
PAIR = coding.PROBLEM_BY_ID["pair-sum"].tests
SOLUTION = """
a = list(map(int, input().split())); t = int(input()); seen = {}; found = "-1"
for j, x in enumerate(a):
    if t - x in seen:
        found = f"{seen[t - x]} {j}"
        break
    seen.setdefault(x, j)
print(found)
"""


def outcomes(result):
    return {t["outcome"] for t in result["tests"]}


@needs_docker
def test_a_correct_program_passes_and_hidden_input_stays_hidden():
    r = sandbox.run("python", SOLUTION, PAIR)
    assert r["status"] == "EXECUTED" and r["passed"] == r["total"] == len(PAIR)
    assert all("stdin" not in t and "expected" not in t for t in r["tests"] if t["hidden"])
    assert all("stdin" in t for t in r["tests"] if not t["hidden"])


@needs_docker
@pytest.mark.parametrize("code, outcome", [
    ("print('nonsense')", "WRONG_OUTPUT"),
    ("raise SystemExit(3)", "RUNTIME_ERROR"),
    ("while True: pass", "TIME_LIMIT"),
    ("x = bytearray(2_000_000_000); x[::4096] = b'1' * len(x[::4096])", "MEMORY_LIMIT"),
    ("import socket; socket.create_connection(('1.1.1.1', 53), 2)", "RUNTIME_ERROR"),
    ("open('/etc/x', 'w')", "RUNTIME_ERROR"),
])
def test_what_goes_wrong_is_named(code, outcome):
    assert outcomes(sandbox.run("python", code, PAIR[:1])) == {outcome}


@needs_docker
def test_compile_errors_are_reported():
    r = sandbox.run("cpp", "int main() { return x; }", PAIR[:1])
    assert r["status"] == "COMPILE_ERROR" and "x" in r["message"] and not r["tests"]


@needs_docker
def test_a_java_program_runs():
    code = 'public class Main { public static void main(String[] a) { System.out.println("0 1"); } }'
    assert outcomes(sandbox.run("java", code, PAIR[:1])) == {"PASSED"}


def test_without_the_image_nothing_is_claimed(monkeypatch):
    monkeypatch.setattr(code_sandbox.config, "CODE_SANDBOX_IMAGE", "edugraph-no-such-image:0")
    r = Sandbox().run("python", SOLUTION, PAIR)
    assert r["status"] == "NOT_EXECUTED" and r["total"] == 0 and "not executed" in r["message"]


@pytest.mark.parametrize("language, code", [("bash", "ls"), ("python", " "), ("python", "x" * 20_001), ("python", "a\0b")])
def test_unacceptable_programs_are_refused(language, code):
    with pytest.raises(ValueError):
        sandbox.run(language, code, PAIR)


def test_what_a_program_has_to_print_fits_into_what_the_sandbox_keeps():
    cases = [*coding.PROBLEMS, *coding.CASES]
    assert all(len(t.expected) < code_sandbox._MAX_OUTPUT for c in cases for t in c.tests)


@needs_docker
@pytest.mark.parametrize("problem", coding.PROBLEMS, ids=lambda p: p.id)
def test_every_problem_can_be_solved_within_the_limits(problem):
    program = "\n".join(["import sys, heapq, bisect, collections", "from collections import *", "from typing import *", inspect.getsource(coding._ints),
                         inspect.getsource(problem.solve), f"print({problem.solve.__name__}(sys.stdin.read()))"])
    r = sandbox.run("python", program, problem.tests)
    assert r["status"] == "EXECUTED" and outcomes(r) == {"PASSED"}, [t for t in r["tests"] if t["outcome"] != "PASSED"]
