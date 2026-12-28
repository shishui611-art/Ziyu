#!/usr/bin/env python3
"""Read NoMount's JSON rule list without assuming a particular field schema."""
from __future__ import annotations

import json
import os
import re
import sys
from pathlib import PurePosixPath
from typing import Any

DELETED_SUFFIX = " (deleted)"


def strip_deleted_suffix(value: str) -> tuple[str, bool]:
    """Strip Linux d_path's trailing ' (deleted)' marker after module replacement."""
    if value.endswith(DELETED_SUFFIX):
        return value[: -len(DELETED_SUFFIX)], True
    return value, False


def unquote(value: str) -> str:
    """Decode percent-encoded paths without the pruned urllib runtime."""
    encoded = value.encode("utf-8")
    decoded = bytearray()
    index = 0
    hex_digits = b"0123456789abcdefABCDEF"
    while index < len(encoded):
        if (
            encoded[index] == ord("%")
            and index + 2 < len(encoded)
            and encoded[index + 1] in hex_digits
            and encoded[index + 2] in hex_digits
        ):
            decoded.append(int(encoded[index + 1 : index + 3], 16))
            index += 3
        else:
            decoded.append(encoded[index])
            index += 1
    return decoded.decode("utf-8", errors="replace")


def inspect_rules(node: Any, target: str, source: str | None) -> tuple[bool, bool]:
    """Return (target_present, exact_pair_present) from nested JSON records."""
    target_present = False
    exact_pair_present = False
    clean_expected_source = strip_deleted_suffix(source)[0] if source is not None else None

    if isinstance(node, dict):
        scalar_values = set()
        for value in node.values():
            if isinstance(value, str):
                scalar_values.add(value)
                scalar_values.add(strip_deleted_suffix(value)[0])
        scalar_keys = {key for key in node if isinstance(key, str)}
        record_strings = scalar_values | scalar_keys
        if target in record_strings:
            target_present = True
            if (
                clean_expected_source is None
                or source in record_strings
                or clean_expected_source in record_strings
            ) and node.get("uid", 0) == 0:
                exact_pair_present = True
        for value in node.values():
            nested_target, nested_pair = inspect_rules(value, target, source)
            target_present |= nested_target
            exact_pair_present |= nested_pair
    elif isinstance(node, list):
        for value in node:
            nested_target, nested_pair = inspect_rules(value, target, source)
            target_present |= nested_target
            exact_pair_present |= nested_pair
    elif isinstance(node, str) and node == target:
        target_present = True
        exact_pair_present = source is None

    return target_present, exact_pair_present


def contains_path_under_root(node: Any, root: str) -> bool:
    """Return whether any rule path equals root or is inside that directory."""
    normalized_root = root.rstrip("/") or "/"

    def matches(value: str) -> bool:
        candidate, _ = strip_deleted_suffix(unquote(value).strip())
        if normalized_root == "/":
            return candidate.startswith("/")
        return candidate == normalized_root or candidate.startswith(normalized_root + "/")

    if isinstance(node, dict):
        return any(
            (isinstance(key, str) and matches(key))
            or (isinstance(value, str) and matches(value))
            or contains_path_under_root(value, normalized_root)
            for key, value in node.items()
        )
    if isinstance(node, list):
        return any(contains_path_under_root(value, normalized_root) for value in node)
    return isinstance(node, str) and matches(node)


def _validate_rule_path(path: str) -> None:
    if (
        not path.startswith("/")
        or any(ord(c) < 32 or c in "|\\" for c in path)
        or str(PurePosixPath(path)) != path
        or ".." in PurePosixPath(path).parts
    ):
        raise ValueError("unsafe-rule-path")


def owned_reload_entries(node: Any, root: str) -> list[tuple[str, str, str, bool]]:
    """Plan explicit NoMount file pairs owned by this module's published tree.

    KernelSU replaces the module directory before post-fs-data on updates,
    so the kernel driver reports unlinked real paths with a trailing ' (deleted)'
    marker. Strip and record that marker while preserving path validation.
    """
    root = root.rstrip("/")
    if not root or not root.startswith("/") or ".." in PurePosixPath(root).parts:
        raise ValueError("invalid-module-root")
    rows: dict[str, tuple[str, str, bool]] = {}

    def visit(value: Any) -> None:
        if isinstance(value, dict):
            target, raw_source = value.get("virtual"), value.get("real")
            if isinstance(raw_source, str):
                source, suffix_deleted = strip_deleted_suffix(raw_source)
                is_deleted = bool(value.get("deleted", False)) or suffix_deleted
                if source.startswith(root + "/"):
                    if not isinstance(target, str) or not target.startswith("/"):
                        raise ValueError("missing-virtual-path")
                    _validate_rule_path(target)
                    _validate_rule_path(source)
                    if value.get("uid", 0) != 0 or value.get("kind", "file") != "file":
                        raise ValueError("scoped-or-nonfile-rule")
                    scope = "public" if value.get("public", False) else "private"
                    existing = rows.get(target)
                    if existing is not None and (existing[0] != source or existing[1] != scope):
                        raise ValueError("duplicate-rule-target")
                    rows[target] = (source, scope, is_deleted)
            for child in value.values():
                if isinstance(child, (dict, list)):
                    visit(child)
        elif isinstance(value, list):
            for child in value:
                visit(child)

    visit(node)
    if len(rows) > 4096:
        raise ValueError("too-many-owned-rules")
    return [(target, src, scope, deleted) for target, (src, scope, deleted) in sorted(rows.items())]


def owned_reload_plan(node: Any, root: str) -> list[tuple[str, str]]:
    return [(target, source) for target, source, _scope, _deleted in owned_reload_entries(node, root)]


def suite_rules(text: str) -> list[dict]:
    """Prism nm list has no JSON switch; require its complete, exact row grammar."""
    rows = []
    for raw_line in text.splitlines():
        line = raw_line.rstrip("\r")
        stripped = line.strip()
        if not stripped:
            continue
        lowered = stripped.lower()
        if lowered in {"no rules", "no active rules", "no rules found", "no redirect rules", "(empty)", "none"}:
            continue
        deleted = False
        public = False
        uid = 0
        while True:
            if line.endswith(" (deleted)"):
                deleted = True
                line = line[: -len(" (deleted)")]
            elif line.endswith(" (public)"):
                public = True
                line = line[: -len(" (public)")]
            else:
                uid_match = re.search(r" \[UID: ([0-9]+)\]$", line)
                if not uid_match:
                    break
                uid = int(uid_match.group(1))
                line = line[: uid_match.start()]
        match = re.fullmatch(
            r"(/.+?)(?: -> (/.*)| \((whiteout|virtual dir)\))",
            line,
        )
        if not match:
            raise ValueError(f"unrecognized-suite-rule:{raw_line.strip()[:120]}")
        target, source, kind = match.groups()
        for path in (target, source):
            if path is not None and (
                str(PurePosixPath(path)) != path
                or ".." in PurePosixPath(path).parts
                or any(ord(c) < 32 or c in "|\\" for c in path)
            ):
                raise ValueError("unsafe-suite-rule")
        rows.append(
            {
                "virtual": target,
                "real": source,
                "deleted": deleted,
                "public": public,
                "kind": kind or "file",
                "uid": uid,
            }
        )
        if len(rows) > 16384:
            raise ValueError("too-many-suite-rules")
    return rows


def collect_targets(node: Any) -> set[str]:
    targets: set[str] = set()

    def visit(value: Any) -> None:
        if isinstance(value, dict):
            virtual = value.get("virtual")
            if isinstance(virtual, str):
                targets.add(virtual)
            for child in value.values():
                if isinstance(child, (dict, list)):
                    visit(child)
        elif isinstance(value, list):
            for child in value:
                visit(child)

    visit(node)
    return targets


_ALLOWED_PARTITIONS = frozenset({
    "system",
    "system_ext",
    "product",
    "vendor",
    "odm",
    "oem",
    "my_product",
    "my_engineering",
    "my_company",
    "my_preload",
    "my_region",
    "my_stock",
    "oplus_product",
    "oplus_engineering",
    "oplus_version",
    "oplus_region",
    "mi_ext",
    "cust",
    "hw_product",
    "oplus",
})
_SYSTEM_NESTED_PARTITIONS = frozenset({
    "vendor",
    "system_ext",
    "product",
    "odm",
    "apex",
    "oem",
    "optics",
    "prism",
    "mi_ext",
})


def _target_for_rel(rel: str) -> str | None:
    if (
        not rel
        or rel.startswith("/")
        or "|" in rel
        or "\\" in rel
        or "\n" in rel
        or "\r" in rel
    ):
        return None
    parts = rel.split("/")
    if len(parts) < 2 or any(part in ("", ".", "..") for part in parts):
        return None
    partition = parts[0]
    if partition not in _ALLOWED_PARTITIONS:
        return None
    rest = "/".join(parts[1:])
    if partition == "system" and len(parts) >= 3:
        first = parts[1]
        if first in _SYSTEM_NESTED_PARTITIONS or first.startswith("my_"):
            tail = "/".join(parts[2:])
            if tail:
                return f"/{first}/{tail}"
    return f"/{partition}/{rest}"


def _load_rules_payload() -> Any:
    raw = sys.stdin.read()
    if not raw.strip():
        return []
    input_format = os.environ.get("ZIYU_NOMOUNT_INPUT_FORMAT", "").strip().lower()
    if input_format == "suite":
        try:
            return suite_rules(raw)
        except ValueError:
            return None
    try:
        payload = json.loads(raw)
    except (json.JSONDecodeError, UnicodeDecodeError):
        return None
    return payload if isinstance(payload, (dict, list)) else None


def _index_rule_queries(
    node: Any, query_targets: set[str]
) -> tuple[set[str], dict[str, list[set[str]]]]:
    present_hits: set[str] = set()
    uid0_records: dict[str, list[set[str]]] = {}

    def visit(value: Any) -> None:
        if isinstance(value, dict):
            matched_targets: list[str] = []
            for k in value:
                if isinstance(k, str) and k in query_targets:
                    matched_targets.append(k)
            for v in value.values():
                if isinstance(v, str):
                    if v in query_targets:
                        matched_targets.append(v)
                    else:
                        stripped = strip_deleted_suffix(v)[0]
                        if stripped in query_targets:
                            matched_targets.append(stripped)
            if matched_targets:
                for t in matched_targets:
                    present_hits.add(t)
                if value.get("uid", 0) == 0:
                    rec_strings = {k for k in value if isinstance(k, str)}
                    for v in value.values():
                        if isinstance(v, str):
                            rec_strings.add(v)
                            rec_strings.add(strip_deleted_suffix(v)[0])
                    for t in set(matched_targets):
                        uid0_records.setdefault(t, []).append(rec_strings)
            for child in value.values():
                if isinstance(child, (dict, list)):
                    visit(child)
        elif isinstance(value, list):
            for child in value:
                visit(child)
        elif isinstance(value, str) and value in query_targets:
            present_hits.add(value)

    if query_targets:
        visit(node)
    return present_hits, uid0_records


def _query_pair_state(
    target: str,
    source: str,
    present_hits: set[str],
    uid0_records: dict[str, list[set[str]]],
) -> str:
    clean_source = strip_deleted_suffix(source)[0]
    for rec in uid0_records.get(target, ()):
        if source in rec or clean_source in rec:
            return "exact"
    if target in present_hits:
        return "conflict"
    return "absent"


def _verify_manifest(manifest_path: str, payload_dir: str) -> int:
    from font_digest_cache import FontDigestCache

    if not manifest_path or not payload_dir:
        return 1
    payload_real = os.path.realpath(payload_dir)
    if not os.path.isdir(payload_real):
        print("nomount_rule_json:verify-manifest:payload-dir-missing", file=sys.stderr)
        return 1
    try:
        with open(manifest_path, "r", encoding="utf-8") as stream:
            lines = stream.read().splitlines()
    except OSError as exc:
        print(f"nomount_rule_json:verify-manifest:{exc}", file=sys.stderr)
        return 1

    cache = FontDigestCache(path_scoped=False)
    seen_targets: set[str] = set()
    has_system_fonts = False
    plan_rows: list[str] = []
    hex_chars = frozenset("0123456789abcdefABCDEF")

    for raw_line in lines:
        line = raw_line.rstrip("\r")
        if not line:
            continue
        sep = line.find("|")
        if sep <= 0 or "|" in line[sep + 1 :]:
            print("nomount_rule_json:verify-manifest:malformed-row", file=sys.stderr)
            return 1
        rel = line[:sep]
        expected_hash = line[sep + 1 :]
        if len(expected_hash) != 64 or any(ch not in hex_chars for ch in expected_hash):
            print("nomount_rule_json:verify-manifest:invalid-hash", file=sys.stderr)
            return 1
        target = _target_for_rel(rel)
        if not target or not target.startswith("/"):
            print("nomount_rule_json:verify-manifest:invalid-rel", file=sys.stderr)
            return 1
        source = os.path.join(payload_dir, rel)
        if not os.path.isfile(source) or not os.access(source, os.R_OK):
            print("nomount_rule_json:verify-manifest:missing-source", file=sys.stderr)
            return 1
        source_real = os.path.realpath(source)
        if not source_real.startswith(payload_real + "/"):
            print("nomount_rule_json:verify-manifest:source-escape", file=sys.stderr)
            return 1
        try:
            actual_hash = cache.sha256(source_real)
        except OSError as exc:
            print(f"nomount_rule_json:verify-manifest:digest:{exc}", file=sys.stderr)
            return 1
        if actual_hash.lower() != expected_hash.lower():
            print(f"nomount_rule_json:verify-manifest:hash-mismatch:{rel}", file=sys.stderr)
            return 1
        if target in seen_targets:
            print(f"nomount_rule_json:verify-manifest:duplicate-target:{target}", file=sys.stderr)
            return 1
        seen_targets.add(target)
        if rel.startswith("system/fonts/"):
            has_system_fonts = True
        plan_rows.append(f"{target}|{source_real}\n")

    if not has_system_fonts or not plan_rows:
        print("nomount_rule_json:verify-manifest:empty-or-no-system-fonts", file=sys.stderr)
        return 1
    sys.stdout.buffer.write("".join(plan_rows).encode("utf-8"))
    return 0


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        return 2
    cmd = argv[1]
    if len(argv) == 2 and cmd == "normalize-suite":
        try:
            print(json.dumps(suite_rules(sys.stdin.read()), ensure_ascii=False))
            return 0
        except ValueError as exc:
            print(f"nomount_rule_json:{cmd}:{exc}", file=sys.stderr)
            return 2

    if cmd == "verify-manifest" and len(argv) in (2, 4):
        manifest_path = (
            argv[2] if len(argv) == 4 else unquote(os.environ.get("ZIYU_NOMOUNT_JSON_TARGET", ""))
        )
        payload_dir = (
            argv[3] if len(argv) == 4 else unquote(os.environ.get("ZIYU_NOMOUNT_JSON_SOURCE", ""))
        )
        return _verify_manifest(manifest_path, payload_dir)

    if cmd == "batch-check-targets" and len(argv) in (2, 3):
        plan_path = (
            argv[2] if len(argv) == 3 else unquote(os.environ.get("ZIYU_NOMOUNT_JSON_TARGET", ""))
        )
        if not plan_path:
            return 2
        payload = _load_rules_payload()
        if payload is None:
            print("invalid", end="")
            return 0
        try:
            plan_lines = open(plan_path, "r", encoding="utf-8").read().splitlines()
        except OSError:
            print("invalid", end="")
            return 0
        active_targets = collect_targets(payload)
        for line in plan_lines:
            if not line.strip():
                continue
            target = line.split("|", 1)[0]
            if target in active_targets:
                print(f"conflict|{target}", end="")
                return 0
        print("absent", end="")
        return 0

    if cmd in ("batch-verify-pairs", "batch-verify-pairs-not-exact") and len(argv) in (2, 3):
        plan_path = (
            argv[2] if len(argv) == 3 else unquote(os.environ.get("ZIYU_NOMOUNT_JSON_TARGET", ""))
        )
        if not plan_path:
            return 2
        payload = _load_rules_payload()
        if payload is None:
            print("invalid", end="")
            return 0
        pairs: list[tuple[str, str]] = []
        try:
            for line in open(plan_path, "r", encoding="utf-8").read().splitlines():
                if not line.strip():
                    continue
                if "|" not in line:
                    print("invalid", end="")
                    return 0
                target, source = line.split("|", 1)
                pairs.append((target, source))
        except OSError:
            print("invalid", end="")
            return 0
        present_hits, uid0_records = _index_rule_queries(payload, {t for t, _ in pairs})
        if cmd == "batch-verify-pairs":
            for target, source in pairs:
                if _query_pair_state(target, source, present_hits, uid0_records) != "exact":
                    print(f"missing|{target}", end="")
                    return 0
            print("exact", end="")
            return 0
        for target, source in pairs:
            if _query_pair_state(target, source, present_hits, uid0_records) == "exact":
                print("present", end="")
                return 0
        print("absent", end="")
        return 0

    if cmd == "batch-cleanup-plan" and len(argv) in (2, 4):
        if len(argv) == 4:
            ledger_path = argv[2]
            root_and_boot = argv[3]
        else:
            ledger_path = unquote(os.environ.get("ZIYU_NOMOUNT_JSON_TARGET", ""))
            root_and_boot = unquote(os.environ.get("ZIYU_NOMOUNT_JSON_SOURCE", ""))
        if not ledger_path or "|" not in root_and_boot:
            return 2
        module_root, boot_id = root_and_boot.split("|", 1)
        if not module_root or not boot_id:
            return 2
        payload = _load_rules_payload()
        if payload is None:
            return 1
        try:
            lines = open(ledger_path, "r", encoding="utf-8").read().splitlines()
        except OSError:
            return 1
        prefix = module_root + "/.ziyu-payload/"
        valid_rows: list[tuple[str, str]] = []
        for raw_line in lines:
            line = raw_line.rstrip("\r")
            if not line:
                continue
            if line.startswith(("schema=", "state=", "boot_id=", "payload_generation=")):
                continue
            parts = line.split("|")
            if len(parts) != 4:
                print("nomount_rule_json:batch-cleanup-plan:malformed-row", file=sys.stderr)
                return 2
            row_boot, generation, target, source = parts
            if (
                not row_boot
                or not generation
                or not target
                or not source
                or row_boot != boot_id
                or not target.startswith("/")
                or not source.startswith(prefix)
            ):
                print("nomount_rule_json:batch-cleanup-plan:invalid-row", file=sys.stderr)
                return 2
            valid_rows.append((target, source))
        present_hits, uid0_records = _index_rule_queries(payload, {t for t, _ in valid_rows})
        out_lines = [
            f"{target}|{source}\n"
            for target, source in valid_rows
            if _query_pair_state(target, source, present_hits, uid0_records) == "exact"
        ]
        sys.stdout.buffer.write("".join(out_lines).encode("utf-8"))
        return 0

    if cmd == "verify-targets-absent" and len(argv) in (2, 4):
        if len(argv) == 4:
            root = unquote(argv[2]) if "%" in argv[2] else argv[2]
            plan_path = argv[3]
        else:
            root = unquote(os.environ.get("ZIYU_NOMOUNT_JSON_ROOT", ""))
            plan_path = unquote(os.environ.get("ZIYU_NOMOUNT_JSON_SOURCE", ""))
        if not root or not plan_path:
            return 2
        payload = _load_rules_payload()
        if payload is None:
            print("invalid", end="")
            return 0
        try:
            plan_lines = open(plan_path, "r", encoding="utf-8").read().splitlines()
        except OSError:
            print("invalid", end="")
            return 0
        active_targets = collect_targets(payload)
        for line in plan_lines:
            if not line.strip():
                continue
            target = line.split("|", 1)[0]
            if target in active_targets:
                print("present", end="")
                return 0
        if contains_path_under_root(payload, root):
            print("present", end="")
            return 0
        print("absent", end="")
        return 0

    if len(argv) not in (2, 3, 4) or cmd not in {
        "target",
        "pair",
        "root",
        "owned-plan",
        "owned-plan-v2",
        "owned-plan-v3",
    }:
        print("usage: nomount_rule_json.py target | pair | root | owned-plan", file=sys.stderr)
        return 2
    if cmd in {"root", "owned-plan", "owned-plan-v2", "owned-plan-v3"} and len(argv) == 3:
        root = argv[2]
    elif cmd in {"root", "owned-plan", "owned-plan-v2", "owned-plan-v3"} and len(argv) == 2:
        root = unquote(os.environ.get("ZIYU_NOMOUNT_JSON_ROOT", ""))
    elif len(argv) == 2:
        target = unquote(os.environ.get("ZIYU_NOMOUNT_JSON_TARGET", ""))
        source_value = os.environ.get("ZIYU_NOMOUNT_JSON_SOURCE")
        source = unquote(source_value) if source_value is not None and cmd == "pair" else None
        if not target or (cmd == "pair" and source is None):
            return 2
    elif cmd == "target" and len(argv) == 3:
        target = argv[2]
        source = None
    elif cmd == "pair" and len(argv) == 4:
        target = argv[2]
        source = argv[3]
    else:
        return 2
    if cmd in {"root", "owned-plan", "owned-plan-v2", "owned-plan-v3"} and not root:
        return 2

    payload = _load_rules_payload()
    if payload is None:
        print("invalid", end="")
        return 0

    if cmd in {"owned-plan", "owned-plan-v2", "owned-plan-v3"}:
        try:
            entries = owned_reload_entries(payload, root)
        except ValueError as exc:
            print(f"nomount_rule_json:{cmd}:{exc}", file=sys.stderr)
            return 2
        if cmd == "owned-plan":
            output = "".join(f"{t}|{s}\n" for t, s, _sc, _d in entries)
        elif cmd == "owned-plan-v2":
            output = "".join(f"{t}|{s}|{sc}\n" for t, s, sc, _d in entries)
        else:
            output = "".join(f"{t}|{s}|{sc}|{1 if d else 0}\n" for t, s, sc, d in entries)
        sys.stdout.buffer.write(output.encode("utf-8"))
        return 0

    if cmd == "root":
        print("present" if contains_path_under_root(payload, root) else "absent", end="")
        return 0

    present, exact = inspect_rules(payload, target, source)
    if cmd == "target":
        state = "present" if present else "absent"
    elif exact:
        state = "exact"
    elif present:
        state = "conflict"
    else:
        state = "absent"
    print(state, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
