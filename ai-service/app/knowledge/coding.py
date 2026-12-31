"""Coding problems and debugging cases.

Programs read standard input and write standard output, so one set of tests serves every language. The expected
outputs come from the reference solutions below, and hidden tests never leave this service.
"""
import heapq
import random
from collections import deque
from dataclasses import dataclass, field
from functools import lru_cache
from typing import Callable, Dict, List, Optional, Tuple

from app.knowledge.competencies import (
    ADVANCED, APPLY, COMPLEXITY, DEBUG, EXPLAIN, FOUNDATIONAL, INTERMEDIATE, SOLVE, TRADE_OFF)


@dataclass(frozen=True)
class Criterion:
    """What a good answer shows, for tasks that have more than one right answer.

    anchors: sentences that would show it. They are compared by meaning, and are never shown to the student.
    """
    id: str
    dimension: str
    text: str
    probe: str
    anchors: Tuple[str, ...]
    core: bool = True


@dataclass(frozen=True)
class Test:
    name: str
    stdin: str
    expected: str
    hidden: bool
    edge: bool = False
    large: bool = False


@dataclass(frozen=True)
class Problem:
    """time and space: every complexity that is accepted as a correct statement about a good solution"""
    id: str
    title: str
    level: str
    concepts: Tuple[str, ...]
    statement: str
    examples: Tuple[str, ...]
    edge_cases: Tuple[Tuple[str, str], ...]
    large: Callable[[random.Random], str]
    solve: Callable[[str], str]
    time: Tuple[str, ...]
    space: Tuple[str, ...]
    approach: Criterion
    harder: str  # a follow-up once it is solved
    minutes: int = 25

    @property
    def tests(self) -> Tuple[Test, ...]:
        return _tests(self.id)


@lru_cache(maxsize=None)
def _tests(problem_id: str) -> Tuple[Test, ...]:
    p = PROBLEM_BY_ID[problem_id]
    return (*(Test(f"example {n}", i, p.solve(i), False) for n, i in enumerate(p.examples, 1)),
            *(Test(name, i, p.solve(i), True, edge=True) for name, i in p.edge_cases),
            *(Test("large input", i, p.solve(i), True, large=True) for i in [p.large(random.Random(7))]))


def _ints(line: str) -> List[int]:
    return [int(x) for x in line.split()]


# --- reference solutions --------------------------------------------------------------------------

def _pair_sum(s: str) -> str:
    lines = s.split("\n")
    target, seen = int(lines[1]), {}
    for j, x in enumerate(_ints(lines[0])):
        if target - x in seen:
            return f"{seen[target - x]} {j}"
        seen.setdefault(x, j)
    return "-1"


def _first_position(s: str) -> str:
    lines = s.split("\n")
    a, t = _ints(lines[0]), int(lines[1])
    return str(a.index(t)) if t in a else "-1"


def _brackets(s: str) -> str:
    stack, pairs = [], {")": "(", "]": "[", "}": "{"}
    for ch in s.strip():
        if ch in pairs.values():
            stack.append(ch)
        elif not stack or stack.pop() != pairs[ch]:
            return "NO"
    return "NO" if stack else "YES"


def _merge(s: str) -> str:
    rows = sorted(_ints(line) for line in s.strip().split("\n")[1:])
    out: List[List[int]] = []
    for a, b in rows:
        if out and a <= out[-1][1]:
            out[-1][1] = max(out[-1][1], b)
        else:
            out.append([a, b])
    return "\n".join(f"{a} {b}" for a, b in out)


def _distinct_window(s: str) -> str:
    last, start, best = {}, 0, 0
    for i, ch in enumerate(s.strip("\n")):
        if last.get(ch, -1) >= start:
            start = last[ch] + 1
        last[ch] = i
        best = max(best, i - start + 1)
    return str(best)


def _maze(s: str) -> str:
    grid = s.strip().split("\n")[1:]
    rows, cols = len(grid), len(grid[0])
    if grid[0][0] == "#" or grid[-1][-1] == "#":
        return "-1"
    seen, queue = {(0, 0)}, deque([(0, 0, 0)])
    while queue:
        r, c, d = queue.popleft()
        if (r, c) == (rows - 1, cols - 1):
            return str(d)
        for y, x in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
            if 0 <= y < rows and 0 <= x < cols and grid[y][x] == "." and (y, x) not in seen:
                seen.add((y, x))
                queue.append((y, x, d + 1))
    return "-1"


def _cheapest(s: str) -> str:
    lines = s.strip().split("\n")
    n, m = _ints(lines[0])
    edges: Dict[int, List[Tuple[int, int]]] = {}
    for line in lines[1:m + 1]:
        a, b, w = _ints(line)
        edges.setdefault(a, []).append((b, w))
    dist, heap = {}, [(0, 1)]
    while heap:
        d, v = heapq.heappop(heap)
        if v in dist:
            continue
        dist[v] = d
        for b, w in edges.get(v, []):
            if b not in dist:
                heapq.heappush(heap, (d + w, b))
    return str(dist.get(n, -1))


def _courses(s: str) -> str:
    lines = s.strip().split("\n")
    n, m = _ints(lines[0])
    after: Dict[int, List[int]] = {}
    open_ = [0] * (n + 1)
    for line in lines[1:m + 1]:
        a, b = _ints(line)
        after.setdefault(a, []).append(b)
        open_[b] += 1
    ready, done = [v for v in range(1, n + 1) if open_[v] == 0], 0
    while ready:
        v = ready.pop()
        done += 1
        for b in after.get(v, []):
            open_[b] -= 1
            if open_[b] == 0:
                ready.append(b)
    return "YES" if done == n else "NO"


def _coins(s: str) -> str:
    lines = s.split("\n")
    coins, amount = _ints(lines[0]), int(lines[1])
    best = [0] + [amount + 1] * amount
    for a in range(1, amount + 1):
        best[a] = min((best[a - c] + 1 for c in coins if c <= a), default=amount + 1)
    return str(best[amount]) if best[amount] <= amount else "-1"


# --- large inputs, on which a solution of the wrong order does not finish -------------------------

def _large_pair(r: random.Random) -> str:
    return " ".join(str(2 * x) for x in r.sample(range(10 ** 8), 60_000)) + "\n1\n"


def _large_sorted(r: random.Random) -> str:
    return " ".join(["1"] * 99_990 + ["2"] * 10) + "\n2\n"


def _large_intervals(r: random.Random) -> str:
    starts = [r.randrange(3_000_000) for _ in range(30_000)]  # dense, so that the output stays small
    return "30000\n" + "\n".join(f"{a} {a + r.randrange(1, 1000)}" for a in starts) + "\n"


def _large_maze(r: random.Random) -> str:
    return "300 300\n" + "\n".join("".join("." for _ in range(300)) for _ in range(300)) + "\n"


def _large_graph(r: random.Random) -> str:
    rows = [f"{v} {v + 1} {r.randrange(1, 50)}" for v in range(1, 8000)]
    rows += [f"{r.randrange(1, 8001)} {r.randrange(1, 8001)} {r.randrange(1, 10 ** 6)}" for _ in range(22_000)]
    return f"8000 {len(rows)}\n" + "\n".join(rows) + "\n"


def _large_courses(r: random.Random) -> str:
    rows = [f"{v} {v + 1}" for v in range(1, 30_000)]
    return f"30000 {len(rows)}\n" + "\n".join(rows) + "\n"


PROBLEMS: Tuple[Problem, ...] = (
    Problem("pair-sum", "Pair with a given sum", FOUNDATIONAL, ("Array", "Hash Table"),
            "The first line holds integers separated by spaces, the second line a target. Print the indices i j (counted from 0, "
            "i < j) of two numbers that add up to the target, or -1 if there are none. If there are several pairs, print the one "
            "with the smallest j, and for that j the smallest i. There are up to 100,000 numbers.",
            ("2 7 11 15\n9\n", "3 2 4\n6\n"),
            (("same number twice", "3 3\n6\n"), ("no pair", "1 2 3\n100\n"), ("a number must not be used twice", "5 1\n10\n"),
             ("negative numbers", "-4 1 9 4\n0\n"), ("single number", "5\n5\n")),
            _large_pair, _pair_sum, ("n",), ("n",),
            Criterion("approach", SOLVE, "Uses a hash table to look up the missing partner of each number",
                      "How can you find out whether the partner of a number has already been seen without going through the list again?",
                      ("I store each number with its index in a hash map and look up target minus the current number.",
                       "Use a dictionary of seen values to find the complement in constant time.")),
            "The numbers no longer fit into memory, but they are sorted on disk. How do you solve it now?", 15),
    Problem("first-position", "First position in a sorted list", FOUNDATIONAL, ("Binary Search", "Searching", "Array"),
            "The first line holds integers in ascending order, possibly with repetitions, the second line a target. Print the index "
            "(counted from 0) of the first occurrence of the target, or -1. Assume that the list is searched very often.",
            ("1 2 2 2 5\n2\n", "1 3 5\n4\n"),
            (("first element", "4 4 4\n4\n"), ("last element", "1 2 9\n9\n"), ("smaller than all", "5 6\n1\n"), ("single element", "7\n7\n")),
            _large_sorted, _first_position, ("logn",), ("1",),
            Criterion("approach", SOLVE, "Uses binary search and continues to the left after a match",
                      "The list is sorted. How do you use that, and what do you do when you hit the target in the middle of a run of equal values?",
                      ("I use binary search and keep searching in the left half when the middle equals the target.",
                       "Halve the search range each step and move the right end to the middle when the value is greater or equal.")),
            "The sorted list was rotated by an unknown number of places. Can you still find the target in logarithmic time?", 15),
    Problem("balanced-brackets", "Balanced brackets", FOUNDATIONAL, ("Stack",),
            "The input is one line of the characters ()[]{}. Print YES if every bracket is closed by the right kind in the right order, "
            "otherwise NO.",
            ("([]{})\n", "([)]\n"),
            (("closing first", ")(\n"), ("never closed", "(((\n"), ("single bracket", "}\n"), ("nested", "{[()()]}\n")),
            lambda r: "(" * 50_000 + ")" * 50_000 + "\n", _brackets, ("n",), ("n",),
            Criterion("approach", SOLVE, "Pushes opening brackets on a stack and compares each closing one with the top",
                      "Which bracket does a closing bracket have to match, and which data structure gives you exactly that one?",
                      ("I push opening brackets on a stack and pop when a closing bracket matches the top.",
                       "Use a stack because the last opened bracket has to be closed first.")),
            "Brackets may now be removed. How do you find the smallest number of removals that makes the line balanced?", 15),
    Problem("merge-intervals", "Merge overlapping intervals", INTERMEDIATE, ("Sorting", "Merge Sort", "Quick Sort", "Array"),
            "The first line holds n, each of the next n lines the start and end of an interval. Merge the intervals that overlap or touch, "
            "and print the result in ascending order, one interval per line.",
            ("3\n1 3\n2 6\n8 10\n", "2\n1 4\n4 5\n"),
            (("contained in another", "2\n1 10\n2 3\n"), ("not sorted", "3\n8 9\n1 2\n2 4\n"), ("single interval", "1\n5 5\n"),
             ("all overlap", "3\n1 9\n2 8\n3 12\n")),
            _large_intervals, _merge, ("nlogn",), ("n", "logn", "1"),
            Criterion("approach", SOLVE, "Sorts the intervals by start and merges each with the previous one",
                      "Which order of the intervals would make it enough to compare each one with its predecessor?",
                      ("I sort the intervals by their start and extend the last one when the next overlaps it.",
                       "After sorting by start time, only neighbouring intervals can overlap.")),
            "Intervals now arrive one at a time, and after each the merged list is needed. What do you change?", 25),
    Problem("distinct-window", "Longest stretch without repetition", INTERMEDIATE, ("Hash Table", "Array"),
            "The input is one line of text. Print the length of the longest contiguous part in which no character occurs twice.",
            ("abcabcbb\n", "bbbbb\n"),
            (("single character", "a\n"), ("repetition far back", "abba\n"), ("all different", "abcdef\n"), ("repetition at the end", "abcdea\n")),
            lambda r: "".join(chr(33 + (i % 90)) for i in range(100_000)) + "\n", _distinct_window, ("n",), ("1", "k", "n", "min(n,k)"),
            Criterion("approach", SOLVE, "Moves a window whose start jumps behind the previous occurrence of a character",
                      "When a character repeats, do you have to start over? What can you keep from the work done so far?",
                      ("I use a sliding window and move its start past the last occurrence of the repeated character.",
                       "Two pointers form a window without duplicates, and a map stores where each character was seen last.")),
            "Up to k characters may now repeat. How does your window change?", 25),
    Problem("maze-steps", "Shortest way through a maze", INTERMEDIATE, ("Graph", "Queue"),
            "The first line holds the number of rows and columns, then follows the maze: '.' is free, '#' is a wall. Print the smallest "
            "number of steps (up, down, left, right) from the top left to the bottom right corner, or -1 if there is no way.",
            ("3 3\n..#\n.#.\n...\n", "2 2\n.#\n#.\n"),
            (("single cell", "1 1\n.\n"), ("start is a wall", "2 2\n#.\n..\n"), ("detour", "3 4\n.#..\n.#.#\n....\n"), ("no way", "1 3\n.#.\n")),
            _large_maze, _maze, ("rc", "nm", "mn", "n", "v+e", "n*m", "r*c", "rows*cols"), ("rc", "nm", "mn", "n", "v", "n*m", "r*c", "rows*cols"),
            Criterion("approach", SOLVE, "Uses breadth-first search, which reaches each cell on a shortest way first",
                      "Which way of exploring guarantees that you reach the exit on a shortest way the first time?",
                      ("I run a breadth-first search from the start and stop when the exit is reached.",
                       "BFS visits cells in order of their distance, and a visited set keeps me from going in circles.")),
            "Some cells now cost more than others to enter. Why does your solution fail, and what do you use instead?", 30),
    Problem("cheapest-route", "Cheapest route", ADVANCED, ("Graph", "Heap"),
            "The first line holds the number of places n and of one-way roads m. Each of the next m lines holds a road: from, to, cost "
            "(not negative). Print the lowest cost from place 1 to place n, or -1 if it cannot be reached. n is up to 10,000, m up to 30,000.",
            ("4 5\n1 2 1\n2 3 2\n1 3 5\n3 4 1\n1 4 9\n", "3 1\n1 2 4\n"),
            (("already there", "1 0\n"), ("roads are one-way", "2 1\n2 1 3\n"), ("two roads between the same places", "2 2\n1 2 9\n1 2 3\n"),
             ("costs of zero and a circle", "3 4\n1 2 0\n2 1 0\n2 3 0\n1 3 1\n"), ("more roads but cheaper", "3 3\n1 3 10\n1 2 4\n2 3 5\n")),
            _large_graph, _cheapest, ("(v+e)logv", "elogv", "eloge", "mlogn", "(n+m)logn", "mlogm"), ("v+e", "n+m", "v", "n", "e", "m"),
            Criterion("approach", SOLVE, "Uses Dijkstra's algorithm with a priority queue",
                      "Fewest roads is not cheapest here. In which order do you have to settle the places, and what gives you the next one quickly?",
                      ("I use Dijkstra with a priority queue and always continue from the cheapest place that is not final yet.",
                       "A min heap returns the unvisited node with the smallest distance.")),
            "Some roads now have negative costs. What breaks, and which algorithm handles that?", 35),
    Problem("course-order", "Possible course order", ADVANCED, ("Graph",),
            "The first line holds the number of courses n and of rules m. Each of the next m lines holds a b: course a has to be taken before "
            "course b. Print YES if all courses can be taken, otherwise NO.",
            ("3 2\n1 2\n2 3\n", "2 2\n1 2\n2 1\n"),
            (("no rules", "4 0\n"), ("course requires itself", "2 1\n1 1\n"), ("circle beside a valid part", "5 4\n1 2\n3 4\n4 5\n5 3\n"),
             ("two ways to the same course", "4 4\n1 2\n1 3\n2 4\n3 4\n")),
            _large_courses, _courses, ("v+e", "n+m"), ("v+e", "n+m", "v", "n"),
            Criterion("approach", SOLVE, "Detects a cycle by topological sorting or depth-first search with three states",
                      "What property of the rules makes it impossible to take all courses, and how do you detect it?",
                      ("I do a topological sort and check whether every course was processed.",
                       "It is a directed graph, and the answer is no exactly when it contains a cycle, which depth-first search finds.")),
            "Now you may take several courses per term. How do you find the smallest number of terms?", 30),
    Problem("fewest-coins", "Fewest coins", INTERMEDIATE, ("Dynamic Programming",),
            "The first line holds the values of the coins, each of which can be used any number of times, the second line an amount. Print the "
            "smallest number of coins that add up to it, or -1 if that is impossible. The amount is up to 10,000.",
            ("1 2 5\n11\n", "2\n3\n"),
            (("nothing to pay", "1\n0\n"), ("largest coin first is wrong", "1 3 4\n6\n"), ("impossible", "5 10\n7\n"), ("exactly one coin", "7 9\n9\n")),
            lambda r: "3 7 11 19 23\n10000\n", _coins, ("n*a", "nk", "a*c", "ac", "n*amount", "amount*n", "amount*coins", "coins*amount", "nm", "n*m", "n*k"),
            ("a", "amount", "n", "k", "m"),
            Criterion("approach", SOLVE, "Uses dynamic programming over all smaller amounts",
                      "Taking the largest coin first does not always work. How does the best answer for an amount follow from smaller amounts?",
                      ("I use dynamic programming, where the best result for an amount is one plus the best result for the amount minus a coin.",
                       "I fill a table from zero up to the amount and reuse the results of the smaller amounts.")),
            "How do you also print which coins were used?", 30),
)
PROBLEM_BY_ID: Dict[str, Problem] = {p.id: p for p in PROBLEMS}


# --- debugging ------------------------------------------------------------------------------------

@dataclass(frozen=True)
class Case:
    """A program or a system that misbehaves. With `tests`, a corrected program can be sent in and is executed."""
    id: str
    title: str
    level: str
    competencies: Tuple[str, ...]
    situation: str
    language: str
    code: str
    log: str
    criteria: Tuple[Criterion, ...]
    tests: Tuple[Test, ...] = field(default=())
    minutes: int = 15


def _cause(text: str, probe: str, *anchors: str) -> Criterion:
    return Criterion("root-cause", DEBUG, text, probe, anchors)


def _why(text: str, probe: str, *anchors: str) -> Criterion:
    return Criterion("mechanism", EXPLAIN, text, probe, anchors)


def _fix(text: str, probe: str, *anchors: str) -> Criterion:
    return Criterion("fix", APPLY, text, probe, anchors)


def _strategy(probe: str, *anchors: str) -> Criterion:
    return Criterion("strategy", DEBUG, "Says how the suspicion would be confirmed", probe, anchors, core=False)


def _side_effects(text: str, probe: str, *anchors: str) -> Criterion:
    return Criterion("side-effects", TRADE_OFF, text, probe, anchors, core=False)


CASES: Tuple[Case, ...] = (
    Case("binary-search-hang", "A search that never returns", FOUNDATIONAL, ("python", "debugging"),
         "This function should print the index of the target in a sorted list, or -1. Most calls work, but some never return.", "python",
         "def find(items, target):\n    low, high = 0, len(items) - 1\n    while low <= high:\n        mid = (low + high) // 2\n"
         "        if items[mid] == target:\n            return mid\n        if items[mid] < target:\n            low = mid\n"
         "        else:\n            high = mid - 1\n    return -1\n\nitems = list(map(int, input().split()))\nprint(find(items, int(input())))\n",
         "find([1, 3, 5], 5)   # still running after 60 s, processor at 100 %",
         (_cause("The lower bound is set to mid instead of mid + 1", "Which variable stops changing while the loop runs?",
                 "low is set to mid instead of mid plus one, so the range does not shrink.", "The line low = mid is wrong."),
          _why("When two elements are left, mid equals low, so nothing changes any more",
               "Go through the call with 1 3 5 and target 5 step by step. What are the values of low, high and mid in each round?",
               "When low and high are neighbours, mid is equal to low and the loop repeats with the same values forever.",
               "The search range stays the same, so the loop never ends."),
          _fix("Continue with low = mid + 1", "Which change makes sure that the range gets smaller in every round?",
               "Set low to mid plus one, because the middle element was already checked."),
          _strategy("How would you confirm your suspicion without reading the code line by line?",
                    "I would print low, high and mid in every iteration.", "A debugger or a small test with two elements would show it.")),
         (Test("target at the end", "1 3 5\n5\n", "2", False), Test("not in the list", "1 3 5\n4\n", "-1", True, edge=True),
          Test("larger than all", "1 2\n9\n", "-1", True, edge=True), Test("single element", "4\n4\n", "0", True, edge=True),
          Test("first element", "1 3 5 7\n1\n", "0", True))),
    Case("shared-default", "Orders that remember each other", INTERMEDIATE, ("python", "debugging"),
         "Each input line is a customer with one product. Every customer should get an order with their product only, but later customers also "
         "get the products of earlier ones.", "python",
         "import sys\n\ndef add_product(product, order=[]):\n    order.append(product)\n    return order\n\nfor line in sys.stdin:\n"
         "    if line.strip():\n        customer, product = line.split()\n        print(customer, \",\".join(add_product(product)))\n",
         "ann pen\nbob ink        ->  ann pen\n                    bob pen,ink   (expected: bob ink)",
         (_cause("The default list is shared by all calls", "Where is the list created that bob's order ends up in?",
                 "The mutable default argument is shared between all calls of the function.", "The default list order=[] is reused."),
          _why("Default values are evaluated once, when the function is defined", "When, and how often, does Python evaluate the default value?",
               "The default value is created only once when the function is defined, not on every call."),
          _fix("Use None as the default and create a new list in the function", "How do you give each call a list of its own?",
               "Use None as the default value and create a new list inside the function."),
          _side_effects("Notes who may rely on the old behaviour or how to prevent it elsewhere", "How do you keep this mistake from coming back elsewhere in the code?",
                        "A linter warns about mutable default arguments.", "I would add a test that calls the function twice.")),
         (Test("two customers", "ann pen\nbob ink\n", "ann pen\nbob ink", False), Test("one customer", "eve cup\n", "eve cup", True, edge=True),
          Test("same product", "a x\nb x\nc x\n", "a x\nb x\nc x", True, edge=True))),
    Case("integer-identity", "Equal numbers that are not equal", INTERMEDIATE, ("java", "debugging"),
         "The program compares two account numbers. It worked in all tests with small numbers, but fails with real account numbers.", "java",
         "import java.util.*;\n\npublic class Main {\n    static boolean same(Integer a, Integer b) {\n        return a == b;\n    }\n\n"
         "    public static void main(String[] args) {\n        Scanner in = new Scanner(System.in);\n"
         "        System.out.println(same(in.nextInt(), in.nextInt()) ? \"SAME\" : \"DIFFERENT\");\n    }\n}\n",
         "7 7        -> SAME\n1000 1000  -> DIFFERENT",
         (_cause("== compares references of Integer objects, not their values", "What exactly does == compare when both sides are of the type Integer?",
                 "The operator == compares the references of the Integer objects instead of their values.", "Two different objects are compared by identity."),
          _why("Java caches Integer objects for small values, so they are the same object", "Why does it work for 7 but not for 1000?",
               "Integer values from minus 128 to 127 are cached, so small numbers are the same object.", "Autoboxing reuses cached objects for small values."),
          _fix("Compare with equals or with the primitive int", "How should two account numbers be compared?",
               "Use equals to compare the values, or use the primitive type int."),
          _side_effects("Considers null or how the tests missed it", "What happens with your fix if one of the numbers is null, and why did no test find the fault?",
                        "Unboxing or calling equals on null throws a NullPointerException, so Objects.equals is safer.",
                        "The tests only used small values, so I would add a test with large numbers.")),
         (Test("small numbers", "7 7\n", "SAME", False), Test("large numbers", "1000 1000\n", "SAME", True, edge=True),
          Test("different numbers", "1000 1001\n", "DIFFERENT", True), Test("boundary of the cache", "128 128\n", "SAME", True, edge=True))),
    Case("erase-while-iterating", "Numbers that survive", INTERMEDIATE, ("cpp", "debugging"),
         "The program should print the input without the zeros, but some zeros are still there.", "cpp",
         "#include <iostream>\n#include <vector>\n\nint main() {\n    std::vector<int> v;\n    for (int x; std::cin >> x;) v.push_back(x);\n"
         "    for (std::size_t i = 0; i < v.size(); i++) {\n        if (v[i] == 0) v.erase(v.begin() + i);\n    }\n"
         "    for (int x : v) std::cout << x << ' ';\n    std::cout << '\\n';\n}\n",
         "1 0 0 2   -> 1 0 2   (expected: 1 2)",
         (_cause("After erasing, the index still moves on and skips an element", "Which element does the loop look at after it has erased one?",
                 "After erase the following elements move forward, but i is still incremented, so the next element is skipped."),
          _why("Erasing shifts all later elements one place to the front", "What does erase do to the elements behind the one that is removed?",
               "Erasing shifts the remaining elements to the left by one position.", "Two zeros next to each other are the problem because the second one moves into the place of the first."),
          _fix("Only advance when nothing was erased, or use erase with remove", "How would you change the loop, or avoid it entirely?",
               "Only increase the index when nothing was erased.", "Use the erase remove idiom or std::erase."),
          _side_effects("Notes the cost of repeated erasing", "How does the running time of the loop grow when most of a long list is zeros?",
                        "Erasing in a loop takes quadratic time, while remove needs a single pass.")),
         (Test("neighbouring zeros", "1 0 0 2\n", "1 2", False), Test("only zeros", "0 0 0 0\n", "", True, edge=True),
          Test("no zeros", "3 4\n", "3 4", True, edge=True), Test("zero at the end", "5 0\n", "5", True, edge=True))),
    Case("overdrawn-account", "An account below zero", ADVANCED, ("concurrency", "java", "debugging"),
         "The balance must never be negative. Under load, a few accounts end up below zero. All tests with a single request pass.", "java",
         "class Account {\n    private int balance = 100;\n\n    boolean withdraw(int amount) {\n        if (balance >= amount) {\n"
         "            log(\"withdrawing \" + amount);\n            balance = balance - amount;\n            return true;\n        }\n"
         "        return false;\n    }\n}\n",
         "12:00:01.113 [pool-1] withdrawing 80\n12:00:01.113 [pool-7] withdrawing 80\n12:00:01.114 balance = -60",
         (_cause("The check and the change of the balance are not one atomic step", "Two requests arrive in the same millisecond. Which lines can both of them reach?",
                 "Two threads can both pass the check before either of them changes the balance, which is a race condition.",
                 "Checking and updating the balance is not atomic."),
          _why("Explains an interleaving of two threads", "Write down the order of the steps of both threads that leads to minus 60.",
               "Both threads read 100, both see that it is enough, and then both subtract 80.",
               "The second thread uses a value that the first one has already made out of date."),
          _fix("Makes check and update one critical section", "How do you make sure that nobody can get in between the check and the change?",
               "Make the method synchronized or hold a lock around the check and the update.", "Use compare and set on an AtomicInteger in a loop."),
          _strategy("The fault appears once in ten thousand requests. How do you show that it is there, and that it is gone?",
                    "I would write a test that starts many threads at the same time and checks the final balance."),
          _side_effects("Considers several servers or the cost of the lock", "The service runs on three servers. Does your fix still hold?",
                        "A lock in one process does not help with several servers, so the database has to check the balance in the update.",
                        "The lock makes withdrawals from one account wait for each other."))),
    Case("pool-exhausted", "A service that stops after an hour", ADVANCED, ("debugging", "performance", "backend", "java"),
         "The service works after every restart. After about an hour all requests fail, although the database is almost idle.", "java",
         "Report load(long id) throws SQLException {\n    Connection connection = pool.getConnection();\n"
         "    PreparedStatement query = connection.prepareStatement(\"SELECT * FROM report WHERE id = ?\");\n    query.setLong(1, id);\n"
         "    ResultSet rows = query.executeQuery();\n    if (!rows.next()) throw new NotFoundException(id);\n    Report report = map(rows);\n"
         "    connection.close();\n    return report;\n}\n",
         "10:02:11 WARN  NotFoundException: report 991\n10:40:57 WARN  NotFoundException: report 1204\n"
         "11:03:20 ERROR Connection is not available, request timed out after 30000ms (total=10, active=10, idle=0, waiting=42)",
         (_cause("The connection is not returned when an exception is thrown", "Ten connections are active although nothing is running. Who still holds them?",
                 "The connection is never closed when the exception is thrown, so it leaks from the pool.", "The connection pool runs out because connections leak."),
          _why("Each missing report costs one connection until the pool is empty", "Why does it take about an hour, and what does that depend on?",
               "Every NotFoundException loses one connection, until all ten of the pool are gone."),
          _fix("Closes the connection in every case with try-with-resources", "How do you make sure that the connection is given back on every path?",
               "Use try with resources or a finally block so that the connection is always closed."),
          _strategy("Which observation would confirm this before you change the code?",
                    "The number of active connections should rise by one with each NotFoundException in the log.", "Leak detection of the connection pool shows where the connection was taken."),
          _side_effects("Sees that a larger pool only delays the fault", "A colleague suggests raising the pool size to 100. What do you say?",
                        "A bigger pool only delays the failure and puts more load on the database."))),
    Case("n-plus-one", "A list that gets slower every week", INTERMEDIATE, ("performance", "debugging", "backend", "dbms"),
         "The page with all orders took 80 ms at first. Now there are 2,000 orders and it takes 9 seconds. Every single query is fast.", "python",
         "def order_list():\n    orders = db.query(\"SELECT id, customer_id, total FROM orders\")\n    for order in orders:\n"
         "        order.customer = db.query(\"SELECT name FROM customers WHERE id = %s\", order.customer_id)\n    return orders\n",
         "SELECT id, customer_id, total FROM orders            12 ms\nSELECT name FROM customers WHERE id = 17              4 ms\n"
         "SELECT name FROM customers WHERE id = 5               4 ms\n... (1998 more)",
         (_cause("One query per order is sent to load the customer", "How many queries does one call of the page send?",
                 "The code runs one additional query for every order, which is the N+1 query problem.", "There is a query inside the loop."),
          _why("The time for the round trips adds up with the number of orders", "Each query takes only 4 milliseconds. Where do 9 seconds come from?",
               "Two thousand round trips to the database of four milliseconds each add up to several seconds."),
          _fix("Loads all customers with a join or one query", "How do you get the same data with a constant number of queries?",
               "Use a join to load orders and customers in one query.", "Load all customers with a single query using IN and match them in memory."),
          _side_effects("Notes that the result keeps growing", "In a year there are 200,000 orders. Is your fix enough?",
                        "The list needs pagination, because loading all orders will become slow again."))),
    Case("missing-await", "A total that is always empty", FOUNDATIONAL, ("javascript", "debugging", "frontend"),
         "The function should return the sum of the prices of all products, but it always returns 0. There is no error message.", "javascript",
         "async function total(ids) {\n  let sum = 0;\n  ids.forEach(async (id) => {\n    const product = await fetchProduct(id);\n"
         "    sum += product.price;\n  });\n  return sum;\n}\n",
         "await total([1, 2, 3])   // 0",
         (_cause("forEach does not wait for the asynchronous callbacks", "In which order do the lines 'sum += product.price' and 'return sum' run?",
                 "forEach does not wait for the promises of the async callbacks, so the function returns before they finish."),
          _why("An async function returns a promise at the first await", "What does an async callback return, and what does forEach do with that?",
               "Each callback returns a promise at its first await, and forEach ignores it."),
          _fix("Waits for all requests with Promise.all or a for...of loop", "How do you make the function wait until all prices have arrived?",
               "Use Promise.all with map and await it before the sum is calculated.", "Use a for of loop with await."),
          _side_effects("Compares parallel and sequential loading or considers failures", "What is the difference in time between loading one after the other and all at once, and what if one request fails?",
                        "A loop with await is slower because the requests run one after the other, while Promise.all fails as soon as one request fails."))),
)
CASE_BY_ID: Dict[str, Case] = {c.id: c for c in CASES}


# --- the parts of a coding answer beside the program ----------------------------------------------

def coding_criteria(p: Problem) -> Tuple[Criterion, ...]:
    """`correctness`, `efficiency` and `edge-cases` are decided by running the program, the complexities by comparison."""
    return (
        p.approach,
        Criterion("correctness", SOLVE, "The program solves the examples and ordinary inputs",
                  "Your program does not produce the right output yet. Go through the first example by hand: where does it differ?", ()),
        Criterion("edge-cases", SOLVE, "The program handles unusual inputs", "Which unusual inputs could break your solution, and what does it do with them?",
                  ("It also works for empty input, a single element and duplicates.", "I have to handle the edge case that no solution exists.")),
        Criterion("efficiency", COMPLEXITY, "The program finishes for large inputs", "What happens to the running time when the input gets a hundred times larger?", ()),
        Criterion("time", COMPLEXITY, "States the time complexity correctly", "What is the time complexity of your solution, and which step causes it?", ()),
        Criterion("space", COMPLEXITY, "States the additional memory correctly", "How much additional memory does your solution need, and for what?", (), core=False),
    )


def find_criterion(task_id: str, criterion_id: str) -> Optional[Criterion]:
    if task_id in PROBLEM_BY_ID:
        criteria = coding_criteria(PROBLEM_BY_ID[task_id])
    elif task_id in CASE_BY_ID:
        criteria = CASE_BY_ID[task_id].criteria
    else:
        return None
    return next((c for c in criteria if c.id == criterion_id), None)
