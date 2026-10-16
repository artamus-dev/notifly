#!/usr/bin/env python3
"""Reject lossy money conversions and numeric money animation in production Kotlin.

This is a deliberately small lexical guard, not a Kotlin type checker. It follows
local aliases of the project's amount/balance/*Minor naming convention. Floating
point remains valid for geometry, classifier scores and dimensionless ratios.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re


ROOT = Path(__file__).resolve().parents[1]
NUMBER = r"[0-9][0-9_]*(?:\.[0-9_]+)?(?:[eE][+-]?[0-9_]+)?[fFL]?"

def floating_literal(value: str) -> bool:
    return bool(re.fullmatch(NUMBER, value)) and (value.lower().endswith("f") or "." in value or "e" in value.lower())


MONEY_WORDS = {"minor", "amount", "balance", "centavos", "cents"}
ANIMATIONS = {"Animatable", "animateFloatAsState", "animateDoubleAsState",
              "animateIntAsState", "animateLongAsState", "rememberCountUp"}


@dataclass(frozen=True)
class Token:
    value: str
    line: int


def tokens(source: str) -> list[Token]:
    """Skip comments/literals, but inspect code inside Kotlin string templates."""
    result: list[Token] = []
    pattern = re.compile(r"[A-Za-z_][A-Za-z_0-9]*|" + NUMBER + r"|->|\?\.|.")
    line = 1

    def scan(i: int, template: bool = False) -> int:
        nonlocal line
        depth = 0
        while i < len(source):
            if source.startswith("//", i):
                end = source.find("\n", i)
                i = len(source) if end < 0 else end
            elif source.startswith("/*", i):
                nesting = 1
                i += 2
                while i < len(source) and nesting:
                    if source.startswith("/*", i):
                        nesting += 1
                        i += 2
                    elif source.startswith("*/", i):
                        nesting -= 1
                        i += 2
                    else:
                        line += source[i] == "\n"
                        i += 1
            elif source[i] in "\"'":
                quote = '\"\"\"' if source.startswith('\"\"\"', i) else source[i]
                i += len(quote)
                while i < len(source) and not source.startswith(quote, i):
                    if len(quote) == 1 and source[i] == "\\":
                        i += 2
                    elif quote != "'" and source.startswith("${", i):
                        i = scan(i + 2, True)
                    else:
                        line += source[i] == "\n"
                        i += 1
                i += len(quote)
            elif source[i].isspace():
                line += source[i] == "\n"
                i += 1
            else:
                if template and source[i] == "}" and depth == 0:
                    return i + 1
                depth += (source[i] == "{") - (source[i] == "}")
                match = pattern.match(source, i)
                assert match is not None
                result.append(Token(match.group(), line))
                i = match.end()
        return i

    scan(0)
    return result


def money_name(name: str) -> bool:
    words = re.sub(r"([a-z0-9])([A-Z])", r"\1_\2", name).lower().split("_")
    return bool(set(words) & MONEY_WORDS)


def expression_before(ts: list[Token], end: int) -> list[Token]:
    depth = 0
    start = end
    while start > 0:
        token = ts[start - 1]
        if depth == 0 and (token.value in {"=", ",", ";", "{", "}", ":", "->", "return"}
                           or (start < end and token.line < ts[start].line)):
            break
        if token.value in {")", "]"}:
            depth += 1
        elif token.value in {"(", "["}:
            if depth == 0:
                break
            depth -= 1
        start -= 1
    return ts[start:end]


def expression_after(ts: list[Token], start: int) -> list[Token]:
    depth, stop = 0, start
    while stop < len(ts):
        token = ts[stop]
        if depth == 0 and (token.value in {",", ";", "}", "=", ")"}
                           or (stop > start and token.line > ts[stop - 1].line)):
            break
        depth += (token.value in {"(", "["}) - (token.value in {")", "]"})
        stop += 1
    return ts[start:stop]


def check_source(source: str) -> list[tuple[int, str]]:
    ts = tokens(source)
    aliases: set[str] = set()

    def monetary(items: list[Token]) -> bool:
        return any(money_name(t.value) or t.value in aliases for t in items)

    def ratio(items: list[Token]) -> bool:
        # Both sides must be money; dividing by 100 is still a money conversion.
        return any(t.value == "/" and monetary(items[:n]) and monetary(items[n + 1:])
                   for n, t in enumerate(items))

    # Follow direct references within lexical scopes. Derived values from calls
    # (for example utilizationPercent) need not have monetary units.
    scopes: list[set[str]] = [set()]
    at: list[set[str]] = []
    for i, token in enumerate(ts):
        if token.value == "{":
            scopes.append(set())
        elif token.value == "}" and len(scopes) > 1:
            scopes.pop()
        aliases = set().union(*scopes)
        if token.value in {"val", "var"} and i + 3 < len(ts) and ts[i + 2].value == "=":
            stop = i + 3
            while stop < len(ts) and ts[stop].line == token.line and ts[stop].value not in {";", "}"}:
                stop += 1
            rhs = ts[i + 3:stop]
            if rhs and all(re.fullmatch(r"[A-Za-z_][A-Za-z_0-9]*|\.", t.value) for t in rhs) and monetary(rhs):
                scopes[-1].add(ts[i + 1].value)
        at.append(set().union(*scopes))

    findings: set[tuple[int, str]] = set()
    for i, t in enumerate(ts):
        aliases = at[i]
        if t.value in {"toFloat", "toDouble"} and i > 0 and ts[i - 1].value == ".":
            receiver = expression_before(ts, i - 1)
            # An immediate money/money ratio is a dimensionless rendering input.
            after = ts[i + 3:i + 8] if [x.value for x in ts[i + 1:i + 3]] == ["(", ")"] else []
            denominator = after[1:] if after and after[0].value == "/" else []
            if monetary(receiver) and not ratio(receiver) and not monetary(denominator):
                findings.add((t.line, "money must stay in Long minor units; floating-point conversion loses precision"))
        if t.value in ANIMATIONS and i + 1 < len(ts) and ts[i + 1].value == "(":
            depth, stop = 1, i + 2
            while stop < len(ts) and depth:
                depth += (ts[stop].value == "(") - (ts[stop].value == ")")
                stop += 1
            args = ts[i + 2:stop - 1]
            if monetary(args) and not ratio(args):
                findings.add((t.line, "animate money presentation (scale/opacity), keeping the displayed Long exact"))
        if t.value in {"+", "-", "*", "/"} and i + 1 < len(ts):
            receiver = expression_before(ts, i)
            operand = i + 2 if ts[i + 1].value in {"+", "-"} else i + 1
            literal = ts[operand].value if operand < len(ts) else ""
            if (floating_literal(literal)
                    and monetary(receiver) and not ratio(receiver)):
                findings.add((t.line, "money arithmetic must retain Long minor units"))
        if floating_literal(t.value) and i + 2 < len(ts):
            if ts[i + 1].value in {"+", "-", "*", "/"} and monetary(expression_after(ts, i + 2)) and not ratio(expression_after(ts, i + 2)):
                findings.add((t.line, "money arithmetic must retain Long minor units"))
        if (t.value in {"val", "var"} and i + 3 < len(ts) and money_name(ts[i + 1].value)
                and ts[i + 2].value == "="
                and (floating_literal(ts[i + 3].value) or (ts[i + 3].value in {"+", "-"} and i + 4 < len(ts) and floating_literal(ts[i + 4].value)))):
            findings.add((t.line, "money declarations must use Long minor units"))
        if (money_name(t.value) and i + 2 < len(ts)
                and ts[i + 1].value == ":" and ts[i + 2].value in {"Float", "Double"}):
            findings.add((t.line, "money declarations must use Long minor units"))
    return sorted(findings)


def production_files(root: Path) -> list[Path]:
    return sorted(p for module in ("app", "shared") for p in (root / module / "src").rglob("*.kt")
                  if any(part == "main" or part.endswith("Main") for part in p.relative_to(root).parts))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    args = parser.parse_args()
    files = production_files(args.root)
    if not files:
        parser.error(f"no production Kotlin sources found under {args.root}")
    failed = False
    for path in files:
        for line, message in check_source(path.read_text(encoding="utf-8")):
            print(f"{path.relative_to(args.root)}:{line}: {message}")
            failed = True
    if not failed:
        print(f"Money guard passed ({len(files)} production Kotlin files).")
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
