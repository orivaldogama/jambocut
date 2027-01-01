#!/usr/bin/env python3
"""locales.py --check's missing-key rules, on a scratch locale set.

    python3 scripts/test_locales.py

A missing key fails unless it is a registered MISSING_OK exception,
and an exception no locale needs any more fails too, so the registry
only shrinks.
"""
import importlib.util
import json
import pathlib
import tempfile

spec = importlib.util.spec_from_file_location(
    "locales", pathlib.Path(__file__).with_name("locales.py"))
locales = importlib.util.module_from_spec(spec)
spec.loader.exec_module(locales)

with tempfile.TemporaryDirectory() as scratch:
    folder = pathlib.Path(scratch)
    (folder / "en.json").write_text(
        json.dumps({"_": {"name": "English"}, "a.b": "B", "c.d": "D"}))
    (folder / "xx.json").write_text(json.dumps({"_": {"name": "X"}, "a.b": "B"}))
    locales.LOCALES = folder
    wanted = {"a.b": "B", "c.d": "D"}

    locales.MISSING_OK = set()
    assert locales.check(wanted) == 1, "an unregistered missing key must fail"

    locales.MISSING_OK = {"c.d"}
    assert locales.check(wanted) == 0, "a registered missing key passes"

    (folder / "xx.json").write_text(
        json.dumps({"_": {"name": "X"}, "a.b": "B", "c.d": "D"}))
    assert locales.check(wanted) == 1, "a stale exception must fail"

print("locales check modes ok")
